package dev.win95.launcher.bridge

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Base64
import dev.win95.launcher.LauncherConfig
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/** One thing the PC can show: a built-in icon or an installed app. */
class BridgeItem(val id: String, val label: String, val icon: Bitmap, val kind: String)

/** What the bridge needs from the launcher. Every method is called on the MAIN thread. */
interface BridgeHost {
    fun welcome(): JSONObject
    fun layout(): JSONObject?
    fun items(): List<BridgeItem>
    fun config(): LauncherConfig
    fun applyRemote(config: LauncherConfig)
    fun launch(id: String)
    fun onClientCount(count: Int)
    /** The PC app's My Briefcase is connected; sync [id] is its. */
    fun onBriefcaseConnected(id: String, reports: Boolean)
    fun onBriefcasePaused(paused: Boolean)
}

/**
 * Lets the desktop app talk to the launcher over the local network.
 *
 * Protocol: JSON text messages over a WebSocket at ws://<phone-ip>:<port>/ . The first message
 * must be {"type":"hello","token":"..."}; until it succeeds nothing else is processed and frames
 * are capped at 4 KB. See desktop/README.md for the full message list.
 *
 * Threading: socket callbacks arrive on connection threads; anything that touches launcher state
 * is posted to the main thread, and all writes go through a single background sender.
 */
class Bridge(private val host: BridgeHost, private val assets: AssetManager, private val token: () -> String) {

    private val main = Handler(Looper.getMainLooper())
    private val sender = Executors.newSingleThreadExecutor { r -> Thread(r, "win95-bridge-send").apply { isDaemon = true } }
    private val authed = CopyOnWriteArrayList<MiniWebSocketServer.Connection>()
    private val server = MiniWebSocketServer(object : MiniWebSocketServer.Listener {
        override fun onOpen(c: MiniWebSocketServer.Connection) {}
        override fun onText(c: MiniWebSocketServer.Connection, text: String) = handleText(c, text)
        override fun onClose(c: MiniWebSocketServer.Connection) {
            if (authed.remove(c)) notifyCount()
            files?.closed(c)
        }
    })

    init {
        // Lets a PC browser open http://<phone-ip>:<port>/ and get the editor. Runs on connection threads.
        server.setHttpHandler { path -> staticFile(path) }
    }

    private fun staticFile(path: String): MiniWebSocketServer.Resource? {
        val name = if (path == "/") "index.html" else path.removePrefix("/")
        val type = STATIC_FILES[name] ?: return null
        return try {
            assets.open(name).use { MiniWebSocketServer.Resource(type, it.readBytes()) }
        } catch (e: IOException) {
            null
        }
    }

    private val lock = Any()

    /** Wrong pairing codes, per device: one device typing wrong codes doesn't lock the others out. */
    private class Attempts(var failed: Int = 0, var lockedUntil: Long = 0L)
    private val attempts = HashMap<String, Attempts>()

    /** PC <-> phone file transfer; set before start(). */
    var files: FileTransfer? = null

    /** Watches My Briefcase for changes made on the phone; set before start(). */
    var briefcase: BriefcaseWatcher? = null

    var port: Int = -1
        private set

    /** Tries [preferred] and the few ports after it. */
    fun start(preferred: Int): Boolean {
        for (p in preferred..preferred + 5) {
            try {
                server.start(p)
                port = server.port
                briefcase?.start()
                return true
            } catch (e: IOException) {
                // port busy, try the next
            }
        }
        return false
    }

    /** Tells every connected PC its My Briefcase folder changed on the phone. */
    fun broadcastBriefcaseChanged() = broadcast("{\"type\":\"briefcase.changed\"}")

    /** Asks the PC behind sync [id] to synchronize now. An older PC app takes it for an ordinary change. */
    fun askSync(id: String) = tell(id, "{\"type\":\"briefcase.changed\",\"user\":true}")

    /** Asks that PC to stop sync [run]; it answers with a last "briefcase.progress". */
    fun cancelSync(id: String, run: String) =
        tell(id, JSONObject().put("type", "briefcase.cancel").put("id", run).toString())

    private fun tell(id: String, text: String) {
        val c = files?.tracker?.ownerOf(id) as? MiniWebSocketServer.Connection ?: return
        submit { sendNow(c, text) }
    }

    fun stop() {
        briefcase?.stop()
        server.stop()
        files?.stop()
        authed.clear()
        sender.shutdownNow()
        port = -1
    }

    /** Disconnects everyone (used when the pairing code is regenerated). */
    fun kickAll() {
        authed.forEach { it.close() }
    }

    // ------------------------------------------------------------------ outgoing

    /** Safe to call from the main thread. */
    fun broadcastConfig(config: LauncherConfig) {
        val msg = JSONObject().put("type", "config").put("config", config.toJson()).toString()
        broadcast(msg)
    }

    fun broadcastLayout(layout: JSONObject) = broadcast(layout.toString())

    fun broadcastItems(items: List<BridgeItem>) {
        if (authed.isEmpty()) return
        submit { broadcastNow(encodeItems(items)) }
    }

    private fun broadcast(text: String) {
        if (authed.isEmpty()) return
        submit { broadcastNow(text) }
    }

    /** Queue work on the sender thread; quietly ignore it if the bridge was stopped meanwhile. */
    private fun submit(block: () -> Unit) {
        try {
            sender.execute(block)
        } catch (e: RejectedExecutionException) {
            // stopped
        }
    }

    private fun broadcastNow(text: String) {
        for (c in authed) sendNow(c, text)
    }

    private fun sendNow(c: MiniWebSocketServer.Connection, text: String) {
        try {
            c.send(text)
        } catch (e: IOException) {
            c.close()
        }
    }

    private fun encodeItems(items: List<BridgeItem>): String {
        val arr = JSONArray()
        val buf = ByteArrayOutputStream()
        for (item in items) {
            buf.reset()
            item.icon.compress(Bitmap.CompressFormat.PNG, 100, buf)
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("label", item.label)
                    .put("kind", item.kind)
                    .put("icon", Base64.encodeToString(buf.toByteArray(), Base64.NO_WRAP))
            )
        }
        return JSONObject().put("type", "items").put("items", arr).toString()
    }

    private fun notifyCount() {
        val n = authed.size
        main.post { host.onClientCount(n) }
    }

    // ------------------------------------------------------------------ incoming

    private fun handleText(c: MiniWebSocketServer.Connection, text: String) {
        val msg = try {
            JSONObject(text)
        } catch (e: JSONException) {
            if (!c.isAuthenticated) c.close()
            return
        }
        val type = msg.optString("type")

        if (!c.isAuthenticated) {
            if (type == "hello") handleHello(c, msg) else c.close()
            return
        }

        if (files?.handle(c, type, msg) == true) return

        when (type) {
            "setConfig" -> {
                val obj = msg.optJSONObject("config") ?: return
                // Parse here (cheap, off the UI thread); the launcher applies it on main.
                main.post {
                    val cfg = LauncherConfig.fromJson(obj, host.config())
                    host.applyRemote(cfg)
                }
            }
            "getConfig" -> main.post { broadcastConfig(host.config()) }
            "getItems" -> main.post { broadcastItems(host.items()) }
            "launch" -> {
                val id = msg.optString("id")
                if (id.isNotEmpty() && id.length <= 300) main.post { host.launch(id) }
            }
            "briefcase.progress" -> {
                files?.report(c, msg)
                val paused = msg.optString("phase").let { it == "paused" || it == "cancelled" }
                main.post { host.onBriefcasePaused(paused) }
            }
            "ping" -> submit { sendNow(c, "{\"type\":\"pong\"}") }
        }
    }

    private fun handleHello(c: MiniWebSocketServer.Connection, msg: JSONObject) {
        val now = System.currentTimeMillis()
        val who = remoteHost(c.remoteAddress())
        synchronized(lock) {
            if (now < (attempts[who]?.lockedUntil ?: 0L)) {
                refuse(c, "Too many wrong codes. Wait a minute.")
                return
            }
        }
        if (!tokenMatches(msg.optString("token"))) {
            synchronized(lock) {
                // Bounded, so a flood of made-up addresses can't grow it without limit.
                if (attempts.size > 256) attempts.entries.removeAll { it.value.lockedUntil < now }
                val a = attempts.getOrPut(who) { Attempts() }
                a.failed++
                if (a.failed >= 5) {
                    a.failed = 0
                    a.lockedUntil = now + 60_000
                }
            }
            refuse(c, "Wrong pairing code.")
            return
        }
        synchronized(lock) { attempts.remove(who) }

        c.setAuthenticated()
        authed.add(c)
        notifyCount()
        val peer = files?.tracker?.peer(c)
        if (peer != null && msg.optString("client") == "win95-briefcase") {
            peer.briefcase = true
            peer.reports = msg.optBoolean("progress")
        }

        // Build the snapshot on the main thread, send it from the background one.
        main.post {
            val welcome = host.welcome().toString()
            val layout = host.layout()?.toString()
            val items = host.items()
            val config = JSONObject().put("type", "config").put("config", host.config().toJson()).toString()
            submit {
                sendNow(c, welcome)
                if (layout != null) sendNow(c, layout)
                sendNow(c, encodeItems(items))
                sendNow(c, config)
                // Only now: the PC doesn't listen before its welcome.
                if (peer?.briefcase == true) main.post { host.onBriefcaseConnected(peer.syncId, peer.reports) }
            }
        }
    }

    private fun refuse(c: MiniWebSocketServer.Connection, why: String) {
        try {
            c.send(JSONObject().put("type", "error").put("message", why).toString())
        } catch (e: IOException) {
            // ignore
        }
        c.close()
    }

    private fun tokenMatches(given: String): Boolean {
        val a = normalize(given).toByteArray()
        val b = normalize(token()).toByteArray()
        return MessageDigest.isEqual(a, b)
    }

    companion object {
        const val DEFAULT_PORT = 8095

        /** "192.168.0.5" from a socket address like "/192.168.0.5:51234" (IPv6 kept in brackets). */
        fun remoteHost(address: String): String {
            val a = address.trimStart('/').substringAfter('/')
            return if (a.startsWith("[")) a.substringBefore(']') + "]" else a.substringBeforeLast(':')
        }
        /** The only files served over HTTP (exact names; nothing else in assets is reachable). */
        private val STATIC_FILES = mapOf(
            "index.html" to "text/html; charset=utf-8",
            "app.js" to "text/javascript; charset=utf-8",
            "style.css" to "text/css; charset=utf-8",
            "vendor/qrcode.js" to "text/javascript; charset=utf-8",
            "favicon.png" to "image/png",
            "icons/folder.png" to "image/png",
            "icons/drive.png" to "image/png",
            "icons/file_image.png" to "image/png",
            "icons/file_video.png" to "image/png",
            "icons/file_audio.png" to "image/png",
            "icons/file_text.png" to "image/png",
            "icons/file_zip.png" to "image/png",
            "icons/file_apk.png" to "image/png",
            "icons/file_blank.png" to "image/png",
        )

        private const val TOKEN_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

        fun normalize(code: String): String = code.filter { it.isLetterOrDigit() }.uppercase()

        /** 8 characters from an alphabet without look-alikes, shown as XXXX-XXXX (~40 bits). */
        fun newToken(): String {
            val rnd = java.security.SecureRandom()
            val raw = (1..8).map { TOKEN_ALPHABET[rnd.nextInt(TOKEN_ALPHABET.length)] }.joinToString("")
            return raw.substring(0, 4) + "-" + raw.substring(4)
        }

        /** The phone's LAN addresses (private IPv4 only), e.g. "192.168.1.23". */
        fun localAddresses(): List<String> {
            return try {
                (NetworkInterface.getNetworkInterfaces()?.toList() ?: emptyList())
                    .filter { it.isUp && !it.isLoopback }
                    .flatMap { it.inetAddresses.toList() }
                    .filterIsInstance<Inet4Address>()
                    .filter { it.isSiteLocalAddress }
                    .mapNotNull { it.hostAddress }
            } catch (e: java.net.SocketException) {
                emptyList()
            }
        }
    }
}
