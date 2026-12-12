package dev.win95.launcher.remote

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The phone's half of remote control's set-up (the PC's half is desktop/remote/): find PCs on the
 * Wi-Fi, and swap the WebRTC offer for the PC's answer. Both are signed with the pairing code, so
 * nothing else on the network can put itself in the middle. No Android classes, so it's unit-tested.
 */
object PcLink {
    const val PORT = 8195
    const val CODE_LENGTH = 16
    private const val DISCOVERY = "WIN95-PC?1"
    private const val MAX_REPLY = 256 * 1024

    data class Pc(val name: String, val host: String, val port: Int)

    /** [retry] false: trying again won't help until the user changes something. */
    class Refused(message: String, val retry: Boolean) : IOException(message)

    fun normalizeCode(code: String): String = code.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }

    /** What the pairing code box holds: capitals and digits only, no longer than a code. */
    fun typedCode(text: String): String = normalizeCode(text).take(CODE_LENGTH)

    /** As the PC shows it: ABCD-EFGH-JKMN-PQRS. */
    fun groupCode(code: String): String = code.chunked(4).joinToString("-")

    fun mac(code: String, kind: String, nonce: String, sdp: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(normalizeCode(code).toByteArray(), "HmacSHA256"))
        return mac.doFinal("$kind\n$nonce\n$sdp".toByteArray(Charsets.UTF_8)).hex()
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** "192.168.1.5" or "192.168.1.5:8195" -> host and port; null if it isn't an address. */
    fun parseAddress(text: String): Pair<String, Int>? {
        val parts = text.trim().split(":")
        if (parts.size > 2 || parts[0].isEmpty() || parts[0].any { it.isWhitespace() || it == '/' }) return null
        val port = if (parts.size == 2) parts[1].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null else PORT
        return parts[0] to port
    }

    /** Asks the whole network "is there a PC here?" and collects answers for [millis]. */
    fun discover(millis: Int = 1500, port: Int = PORT, targets: List<InetAddress> = broadcastAddresses()): List<Pc> {
        val found = LinkedHashMap<String, Pc>()
        DatagramSocket().use { socket ->
            socket.broadcast = true
            val ask = DISCOVERY.toByteArray()
            for (target in targets) {
                try {
                    socket.send(DatagramPacket(ask, ask.size, target, port))
                } catch (_: IOException) {
                    // that interface can't broadcast; the others may
                }
            }
            val end = System.currentTimeMillis() + millis
            val buffer = ByteArray(1024)
            while (true) {
                val left = (end - System.currentTimeMillis()).toInt()
                if (left <= 0) break
                socket.soTimeout = left
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    break
                }
                val reply = try {
                    JSONObject(String(packet.data, 0, packet.length, Charsets.UTF_8))
                } catch (_: Exception) {
                    continue
                }
                if (reply.optString("app") != "win95-pc") continue
                val host = packet.address.hostAddress ?: continue
                found[host] = Pc(reply.optString("name", host).take(60), host, reply.optInt("port", port))
            }
        }
        return found.values.toList()
    }

    private fun broadcastAddresses(): List<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        out.add(InetAddress.getByName("255.255.255.255"))
        try {
            for (i in NetworkInterface.getNetworkInterfaces()) {
                if (!i.isUp || i.isLoopback) continue
                i.interfaceAddresses.mapNotNullTo(out) { it.broadcast }
            }
        } catch (_: IOException) {
        }
        return out.toList()
    }

    /** Sends our WebRTC offer to the PC and returns its answer. Blocks: call off the main thread. */
    fun offer(host: String, port: Int, code: String, sdp: String): String {
        val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }.hex()
        val request = JSONObject()
            .put("t", "offer")
            .put("nonce", nonce)
            .put("sdp", sdp)
            .put("mac", mac(code, "offer", nonce, sdp))
        val line = Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), 4000)
            socket.soTimeout = 15000
            socket.getOutputStream().apply {
                write((request.toString() + "\n").toByteArray(Charsets.UTF_8))
                flush()
            }
            val out = ByteArrayOutputStream()
            val input = socket.getInputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > MAX_REPLY) throw IOException("The PC's reply was too long.")
                if (buffer[n - 1] == '\n'.code.toByte()) break
            }
            out.toString("UTF-8").trim()
        }
        val reply = try {
            JSONObject(line)
        } catch (_: Exception) {
            throw IOException("The PC didn't reply properly.")
        }
        if (reply.optString("t") != "answer") {
            throw Refused(reply.optString("message", "The PC refused the connection."), retry = false)
        }
        val answer = reply.optString("sdp")
        val expected = mac(code, "answer", nonce, answer)
        if (!MessageDigest.isEqual(expected.toByteArray(), reply.optString("mac").toByteArray())) {
            throw Refused("Something answered that doesn't know the pairing code.", retry = false)
        }
        return answer
    }
}
