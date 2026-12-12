package dev.win95.launcher.remote

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** This phone's permanent key (DeviceKey.kt keeps it in Android's keystore). */
interface Device {
    /** SPKI, base64. */
    val publicKey: String

    /** ECDSA P-256 / SHA-256, as Java gives it (DER). */
    fun sign(data: ByteArray): ByteArray
}

/**
 * The phone's half of Win95 Anywhere (the service is cloud/worker.js): ask after the PC, then swap
 * the WebRTC offer for its answer through the service. Every request is signed with this phone's key,
 * and the answer must be signed with [pcKey], which we were given on Wi-Fi: the service can't stand
 * in for the PC. No Android classes, so it's unit-tested. Blocks: call off the main thread.
 */
class Anywhere(url: String, private val pcKey: String, private val device: Device) {

    /** [iceServers] is the JSON array WebRTC takes, [challenge] is good for one request. */
    data class Status(val online: Boolean, val challenge: String, val iceServers: String)

    private val pcId = sha256(Base64.getDecoder().decode(pcKey))
    private val base = url.trimEnd('/') + "/v1/pc/" + pcId

    init {
        // Plain http only ever for a test server on this machine.
        require(url.startsWith("https://") || url.startsWith("http://127.0.0.1")) { "The service address must be https." }
    }

    fun status(): Status {
        val challenge = post("challenge", JSONObject()).getString("challenge")
        val reply = post("status", signed(challenge, "status", pcId, challenge))
        return Status(reply.optBoolean("online"), reply.optString("challenge"), reply.optJSONArray("iceServers")?.toString() ?: "[]")
    }

    /** Sends our WebRTC offer through the service and returns the PC's answer. */
    fun connect(sdp: String): String {
        val s = status()
        if (!s.online) throw PcLink.Refused("The PC is offline. It needs to be on, with the desktop app running.", retry = true)
        val time = System.currentTimeMillis()
        val body = signed(s.challenge, "offer", pcId, s.challenge, time.toString(), sha256(sdp.toByteArray()))
            .put("time", time)
            .put("sdp", sdp)
        val reply = post("connect", body)
        val answer = reply.optString("sdp")
        val words = listOf("answer", pcId, sha256(Base64.getDecoder().decode(device.publicKey)), s.challenge, sha256(answer.toByteArray()))
        if (!verify(reply.optString("sig"), words)) {
            throw PcLink.Refused("The answer didn't come from your PC.", retry = false)
        }
        return answer
    }

    private fun message(words: List<String>) = (listOf("w95a1") + words).joinToString("\n").toByteArray(Charsets.UTF_8)

    private fun signed(challenge: String, vararg words: String): JSONObject = JSONObject()
        .put("key", device.publicKey)
        .put("challenge", challenge)
        .put("sig", Base64.getEncoder().encodeToString(derToRaw(device.sign(message(words.toList())))))

    private fun verify(signature: String, words: List<String>): Boolean = try {
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(pcKey)))
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(key)
            update(message(words))
            verify(rawToDer(Base64.getDecoder().decode(signature)))
        }
    } catch (_: Exception) {
        false
    }

    private fun post(action: String, body: JSONObject): JSONObject {
        val c = URL("$base/$action").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 6000
            c.readTimeout = 20000
            c.doOutput = true
            c.instanceFollowRedirects = false
            c.setRequestProperty("content-type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            val reply = try {
                JSONObject(text)
            } catch (_: Exception) {
                throw IOException("The service didn't reply properly ($code).")
            }
            // Not allowed or badly signed: only pairing again will help.
            if (code != 200) throw PcLink.Refused(reply.optString("error", "Refused ($code)."), retry = code != 403)
            return reply
        } finally {
            c.disconnect()
        }
    }

    companion object {
        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

        /** DER SEQUENCE { INTEGER r, INTEGER s } -> the 64 bytes r||s the service and PC expect. */
        fun derToRaw(der: ByteArray): ByteArray {
            val out = ByteArray(64)
            var at = 2 // past SEQUENCE and its length (always one byte for P-256)
            for (half in 0..1) {
                val length = der[at + 1].toInt()
                var from = at + 2
                val end = from + length
                while (end - from > 32) from++ // the leading zero that keeps a number positive
                der.copyInto(out, half * 32 + 32 - (end - from), from, end)
                at = end
            }
            return out
        }

        /** The other way, for checking the PC's signature. */
        fun rawToDer(raw: ByteArray): ByteArray {
            require(raw.size == 64)
            fun integer(bytes: ByteArray): ByteArray {
                var from = 0
                while (from < bytes.size - 1 && bytes[from] == 0.toByte()) from++
                var v = bytes.copyOfRange(from, bytes.size)
                if (v[0] < 0) v = byteArrayOf(0) + v
                return byteArrayOf(2, v.size.toByte()) + v
            }
            val body = integer(raw.copyOfRange(0, 32)) + integer(raw.copyOfRange(32, 64))
            return byteArrayOf(0x30, body.size.toByte()) + body
        }
    }
}
