package dev.win95.launcher

import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.URL
import java.security.MessageDigest

/** What the website says about its newest APK (tools/make-site.mjs writes version.json). */
data class UpdateInfo(val versionCode: Int, val sha256: String, val size: Long)

/** What an APK, or the installed app, says about itself. */
data class ApkFacts(
    val packageName: String,
    val versionCode: Long,
    /** SHA-256 of each certificate that signs it now. */
    val signers: Set<String>,
    /** Every certificate it has had, the current one included (Android's signing-key rotation). */
    val history: Set<String> = signers,
)

/**
 * Gets update files from the website and decides whether they may go to Android's installer. The
 * checksum comes from the same website as the APK: it catches broken and mixed-up downloads, not a
 * website that has been taken over. What stops a stranger's APK is its signature, which is compared
 * here for a clear message and enforced by Android when installing.
 * No Android classes, so it's unit-tested. Blocks: call off the main thread.
 */
class UpdateDownload(
    private val now: () -> Long = System::currentTimeMillis,
    private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    /** The message is for the user. */
    class Refused(message: String) : IOException(message)

    companion object {
        /** Far above any build so far (2 MB), far below what would fill a phone. */
        const val MAX_APK = 100L * 1024 * 1024
        private const val MAX_INFO = 64 * 1024
        private const val MAX_REDIRECTS = 3
        private const val MAX_TIME_MS = 15 * 60 * 1000L
        private val SHA256 = Regex("[0-9a-f]{64}")

        /**
         * Only [versionCode][UpdateInfo.versionCode] is needed to know there's nothing new: the site
         * at build 134 and before gave no checksum. [UpdateInfo.sha256] is empty then, and [apk]
         * refuses to download on it.
         */
        fun parse(text: String): UpdateInfo {
            val j = try {
                JSONObject(text)
            } catch (e: JSONException) {
                throw Refused("The update server gave an unexpected answer.")
            }
            val code = j.optInt("versionCode", 0)
            if (code <= 0) throw Refused("The update server gave an unexpected answer.")
            return UpdateInfo(code, j.optString("sha256"), j.optLong("size", 0))
        }

        /** Null if [apk] may replace [installed]; otherwise why not. */
        fun problem(apk: ApkFacts, installed: ApkFacts, info: UpdateInfo): String? = when {
            apk.packageName != installed.packageName -> "The downloaded file is a different app."
            apk.versionCode <= installed.versionCode -> "The downloaded file is not newer than this version."
            apk.versionCode != info.versionCode.toLong() -> "The downloaded file is not the version that was announced."
            !signedBySameKey(apk, installed) -> "The downloaded file was not signed by the maker of this app."
            else -> null
        }

        /** Android's own rule: the same signers, or a newer key that the installed one handed over to. */
        private fun signedBySameKey(apk: ApkFacts, installed: ApkFacts): Boolean = when {
            apk.signers.isEmpty() || installed.signers.isEmpty() -> false
            apk.signers == installed.signers -> true
            else -> apk.signers.size == 1 && installed.signers.size == 1 && apk.history.containsAll(installed.signers)
        }
    }

    fun info(url: String): UpdateInfo {
        val conn = open(url)
        try {
            val out = ByteArrayOutputStream()
            conn.inputStream.use { copy(it, MAX_INFO.toLong(), { false }) { buf, n -> out.write(buf, 0, n) } }
            return parse(out.toString("UTF-8"))
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Downloads the APK that [info] describes into [dir] and returns it, complete and checked. Until
     * then it has another name of its own, and nothing is left behind if it doesn't get that far.
     */
    fun apk(url: String, info: UpdateInfo, dir: File, cancelled: () -> Boolean = { false }, progress: (Int) -> Unit = {}): File {
        if (!SHA256.matches(info.sha256) || info.size <= 0) {
            throw Refused("The update server didn't say how to check the download. Try again later.")
        }
        if (info.size > MAX_APK) throw Refused("The update is too big to be right.")
        if (!dir.isDirectory && !dir.mkdirs()) throw Refused("There's no room to download the update.")
        val part = File.createTempFile("update-", ".part", dir)
        try {
            val conn = open(url)
            try {
                val announced = conn.contentLengthLong
                if (announced >= 0 && announced != info.size) throw Refused(MIXED_UP)
                val digest = MessageDigest.getInstance("SHA-256")
                var last = -1
                val done = conn.inputStream.use { input ->
                    part.outputStream().use { output ->
                        var soFar = 0L
                        copy(input, info.size, cancelled) { buf, n ->
                            output.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            soFar += n
                            val pct = (soFar * 100 / info.size).toInt()
                            if (pct != last) {
                                last = pct
                                progress(pct)
                            }
                        }.also { output.fd.sync() }
                    }
                }
                if (done != info.size) throw Refused("The download was cut short. Try again.")
                if (digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) } != info.sha256) throw Refused(MIXED_UP)
            } finally {
                conn.disconnect()
            }
            val apk = File(dir, part.name.removeSuffix(".part") + ".apk")
            if (!part.renameTo(apk)) throw Refused("The update could not be saved.")
            return apk
        } finally {
            part.delete() // (gone already when all went well)
        }
    }

    /** Passes everything in [input] to [write]; more than [limit] bytes is refused. */
    private fun copy(input: InputStream, limit: Long, cancelled: () -> Boolean, write: (ByteArray, Int) -> Unit): Long {
        val buf = ByteArray(64 * 1024)
        val end = now() + MAX_TIME_MS
        var done = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) return done
            done += n
            if (done > limit) throw Refused(MIXED_UP)
            if (cancelled()) throw Refused("The download was stopped.")
            if (now() > end) throw Refused("The download took too long. Try again on a faster connection.")
            write(buf, n)
        }
    }

    /** A connection that answered 200. Redirects are followed by hand: only https, only on the same server. */
    private fun open(address: String): HttpURLConnection {
        var url = URL(address)
        val host = url.host
        repeat(MAX_REDIRECTS + 1) {
            if (url.protocol != "https" || !url.host.equals(host, ignoreCase = true) || url.port !in listOf(-1, 443)) {
                throw Refused("The update server pointed to an address that isn't safe.")
            }
            val conn = connect(url)
            var keep = false
            try {
                conn.connectTimeout = 10_000
                conn.readTimeout = 20_000
                conn.useCaches = false
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("Cache-Control", "no-cache")
                conn.setRequestProperty("Accept-Encoding", "identity") // so the length is the file's own
                when (val code = conn.responseCode) {
                    200 -> {
                        keep = true
                        return conn
                    }
                    301, 302, 303, 307, 308 -> {
                        val to = conn.getHeaderField("Location") ?: throw Refused("The update server gave an unexpected answer.")
                        url = try {
                            URL(url, to)
                        } catch (e: MalformedURLException) {
                            throw Refused("The update server pointed to an address that isn't safe.")
                        }
                    }
                    else -> throw Refused("The update server answered $code.")
                }
            } finally {
                if (!keep) conn.disconnect()
            }
        }
        throw Refused("The update server kept redirecting.")
    }
}

private const val MIXED_UP = "The download doesn't match what the update server announced. Try again in a few minutes."
