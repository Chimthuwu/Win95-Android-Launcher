package dev.win95.launcher.bridge

import dev.win95.launcher.Transfer
import dev.win95.launcher.TransferKind
import dev.win95.launcher.TransferPhase
import dev.win95.launcher.Transfers
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Follows what each connected PC copies, for the Copying... window.
 *
 *  - Files copied in the PC's Explorer are counted here as they pass. Newer PCs add the file's size and
 *    the batch it belongs to; for older ones the total stays unknown.
 *  - A My Briefcase sync is planned on the PC, which reports how far it is ("briefcase.progress"). An
 *    older PC app doesn't; then only the files that pass can be shown.
 *
 * It only watches: what is copied, and when a sync counts as agreed, is decided where it always was.
 */
class TransferTracker(private val transfers: Transfers) {
    companion object {
        const val CANCELLED = "Cancelled on the phone."
        private const val LOST = "The connection to the PC was lost."
        private val ids = AtomicInteger()
        private fun isApp(name: String) = name.substringAfterLast('.', "").lowercase() == "apk"
    }

    class Peer {
        internal val n = ids.incrementAndGet()
        /** The PC app's My Briefcase connection. */
        @Volatile var briefcase = false
        /** It says itself how a sync is going. */
        @Volatile var reports = false
        val syncId get() = Transfers.SYNC + n
        internal var oldPcHalfDone = false
        internal var oldPcError = false
    }

    private val peers = ConcurrentHashMap<Any, Peer>()
    /** Copies that were cancelled here: whatever the PC still sends of them is refused. */
    private val refused = ArrayDeque<String>()

    fun peer(who: Any): Peer = peers.getOrPut(who) { Peer() }
    fun ownerOf(id: String): Any? = peers.entries.firstOrNull { id == it.value.syncId || id.startsWith("${Transfers.FILES}${it.value.n}:") }?.key
    /** The PC to ask for a sync: one that says how it goes, if there is one. */
    fun briefcasePeer(): Peer? = peers.values.filter { it.briefcase }.maxByOrNull { it.reports }

    /** A file message from [who] is about to be carried out. Throws if that copy was cancelled. */
    fun before(who: Any, type: String, msg: JSONObject): String? {
        val peer = peers[who] ?: return null // it has just left
        if (msg.optBoolean("briefcase")) {
            if (peer.reports) return null
            if (type == "fs.scan") oldPcPassed(peer)
            if (type != "fs.write" && type != "fs.read") return null
            transfers.begin(Transfer(peer.syncId, TransferKind.Sync, toPhone = type == "fs.write"))
            return peer.syncId
        }
        if (type != "fs.write" && type != "fs.read") return null
        val path = msg.optString("path")
        val name = path.substringAfterLast('/')
        val batch = msg.optJSONObject("batch")
        val id = "${Transfers.FILES}${peer.n}:" + (batch?.optString("id")?.take(60) ?: "$type:$path")
        if (id in refused) {
            if (batch != null || msg.optLong("offset") > 0) throw IOException(CANCELLED)
            refused.remove(id) // an older PC starts the same file again
        }
        val files = batch?.optInt("files")?.takeIf { it > 0 } ?: 1
        transfers.begin(
            Transfer(
                id, if (files == 1 && isApp(name)) TransferKind.App else TransferKind.Files,
                name = name, toPhone = type == "fs.write",
                place = path.substringBeforeLast('/', "").ifEmpty { "this phone" },
                totalBytes = (batch ?: msg).opt("bytes".takeIf { batch != null } ?: "size").let { (it as? Number)?.toLong()?.takeIf { n -> n >= 0 } },
                totalFiles = files, canCancel = true,
            )
        )
        return id
    }

    /** It was carried out, and the PC has the [reply]. */
    fun after(id: String, who: Any, type: String, msg: JSONObject, reply: JSONObject) {
        val peer = peers[who] ?: return
        val name = msg.optString("path").substringAfterLast('/')
        val write = type == "fs.write"
        val end = if (write) msg.optBoolean("last") else reply.optBoolean("eof")
        // fs.ok says how far the file is now; fs.data where its piece began.
        val at = if (write) reply.optLong("offset") else (reply.optLong("offset") + reply.optInt("bytes"))
        val sync = id == peer.syncId
        if (sync) peer.oldPcHalfDone = !end
        val before = if (sync) null else msg.optJSONObject("batch")?.optLong("done") ?: 0L
        transfers.update(id) {
            it.copy(
                phase = TransferPhase.Transferring, name = name, toPhone = write,
                bytes = if (before != null) before + at else it.bytes + if (write) at - msg.optLong("offset") else reply.optLong("bytes"),
                totalBytes = if (sync) null else it.totalBytes ?: if (write) null else reply.optLong("size"),
                files = it.files + if (end) 1 else 0,
            )
        }
        val t = transfers[id] ?: return
        if (sync || !t.active || t.files < (t.totalFiles ?: 1)) return
        val what = if (t.totalFiles == 1) t.name else "${t.totalFiles} files"
        transfers.finish(
            id, TransferPhase.Done,
            when {
                !write -> "$what was sent to the PC."
                t.kind == TransferKind.App -> "$what is on the phone now, in ${t.place}. It is not installed: open it in My Documents to do that."
                t.totalFiles == 1 -> "$what was copied to ${t.place}."
                else -> "$what were copied to ${t.place}."
            },
        )
    }

    fun failed(id: String, who: Any, why: String) {
        val peer = peers[who] ?: return
        if (id == peer.syncId) peer.oldPcError = true // the PC goes on with its other files
        else if (transfers[id]?.active == true) {
            // Copying stops at the first problem, on every version of the PC's Explorer.
            transfers.finish(id, TransferPhase.Failed, why)
        }
    }

    /** An older PC app looks at the whole folder again: the sync before that has ended. */
    private fun oldPcPassed(peer: Peer) {
        val t = transfers[peer.syncId]
        if (t != null && t.active) {
            if (peer.oldPcHalfDone || peer.oldPcError) transfers.finish(t.id, TransferPhase.Failed, "Not everything could be copied. The PC tries again by itself.")
            else transfers.finish(t.id, TransferPhase.Done, "${t.files} file(s) copied.")
        }
        peer.oldPcHalfDone = false
        peer.oldPcError = false
    }

    /** The user cancelled a copy; nothing more of it is let in. */
    fun cancelled(id: String) {
        if (transfers[id]?.active != true) return
        if (refused.size > 50) refused.removeFirst()
        refused.addLast(id)
        transfers.finish(id, TransferPhase.Cancelled, "Copying was cancelled. The unfinished file is not on the ${if (transfers[id]?.toPhone == false) "PC" else "phone"}.")
    }

    /** "briefcase.progress": how the PC's sync is going. Returns true if it was stopped halfway. */
    fun report(who: Any, msg: JSONObject): Boolean {
        val peer = peer(who)
        peer.briefcase = true
        peer.reports = true
        val id = peer.syncId
        val run = msg.optString("id").take(60)
        val state = msg.optString("phase")
        if (state == "paused") return false
        val old = transfers[id]
        // A sync that is only just being asked for has no run yet: this is the answer.
        if (old == null || !old.active || (old.run.isNotEmpty() && old.run != run)) {
            if (old != null && old.run == run) return false // late news of one that has ended
            if (old?.active == true) transfers.finish(id, TransferPhase.Failed, "The PC started again.")
            transfers.begin(Transfer(id, TransferKind.Sync, run = run, canCancel = true))
        }
        fun count(key: String) = (msg.opt(key) as? Number)?.toLong()?.takeIf { it >= 0 }
        transfers.update(id) {
            it.copy(
                run = run, canCancel = true,
                phase = when (state) {
                    "copy" -> TransferPhase.Transferring
                    "verify" -> TransferPhase.Verifying
                    "apply" -> TransferPhase.Finalizing
                    "scan" -> TransferPhase.Preparing
                    else -> it.phase
                },
                name = msg.optString("name").take(300),
                toPhone = msg.optString("to") != "pc",
                conflict = msg.optBoolean("conflict"),
                bytes = count("bytes") ?: it.bytes,
                totalBytes = count("totalBytes") ?: it.totalBytes,
                files = count("files")?.toInt() ?: it.files,
                totalFiles = count("totalFiles")?.toInt() ?: it.totalFiles,
            )
        }
        when (state) {
            "done" -> {
                val n = msg.optInt("files")
                val kept = msg.optInt("conflicts")
                transfers.finish(
                    id, TransferPhase.Done,
                    "My Briefcase is up to date." + (if (n > 0) " $n file(s) copied." else "") +
                        if (kept > 0) "\n\n$kept file(s) had changed on both sides. Both versions are there: look for \"(conflict ...)\"." else "",
                )
            }
            "failed" -> transfers.finish(id, TransferPhase.Failed, msg.optString("text").take(400).ifEmpty { "Not everything could be copied. The PC tries again by itself." })
            "cancelled" -> {
                transfers.finish(id, TransferPhase.Cancelled, "Stopped. Files that were not finished are unchanged. My Briefcase stays paused until you press Update All.")
                return true
            }
        }
        return false
    }

    /** The connection is gone. */
    fun closed(who: Any) {
        val peer = peers.remove(who) ?: return
        transfers.all.value.filter { it.active && (it.id == peer.syncId || it.id.startsWith("${Transfers.FILES}${peer.n}:")) }.forEach {
            transfers.finish(
                it.id, TransferPhase.Failed,
                if (it.kind == TransferKind.Sync) "$LOST Files that were not finished are unchanged; the PC goes on when it is connected again."
                else "$LOST The unfinished file was not kept. Copy it again when the PC is connected.",
            )
        }
    }

    fun closeAll() = peers.keys.toList().forEach(::closed)
}
