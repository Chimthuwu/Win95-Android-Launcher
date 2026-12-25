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
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The phone's half of remote control's set-up (the PC's half is desktop/remote/): find PCs on the
 * Wi-Fi, and swap the WebRTC offer for the PC's answer. Both are signed with the pairing code, so
 * nothing else on the network can put itself in the middle. No Android classes, so it's unit-tested.
 */
object PcLink {
    const val PORT = 8195
    const val CODE_LENGTH = 16
    /**
     * Sends a question over one particular network. Otherwise a VPN back home could carry it to the
     * PC from anywhere, and the answer would say nothing about the network the phone is on.
     */
    interface Via {
        /** Not connected yet. */
        fun socket(): Socket
        fun resolve(host: String): InetAddress
    }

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

    /** What the QR code in the PC app holds. */
    data class Invite(val name: String, val host: String, val port: Int, val code: String)

    private val HOME_ADDRESS = Regex("""(10|127)(\.\d{1,3}){3}|(192\.168|169\.254|172\.(1[6-9]|2\d|3[01]))(\.\d{1,3}){2}""")

    /**
     * Reads the PC app's QR code (desktop/remote/protocol.js, pairLink); null for any other code.
     * Only home-network addresses: pairing hands the PC a password for this phone, so a code on a
     * poster must not be able to send it off to the internet.
     */
    fun parseInvite(text: String): Invite? = runCatching {
        val uri = URI(text.trim())
        require(uri.scheme == "win95pc" && uri.host == "pair")
        val query = uri.rawQuery.split('&').associate {
            it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
        }
        val host = query.getValue("host")
        val port = query.getValue("port").toInt()
        val code = normalizeCode(query.getValue("code"))
        require(HOME_ADDRESS.matches(host) && port in 1..65535 && code.length == CODE_LENGTH)
        Invite(query["name"]?.takeIf { it.isNotBlank() }?.take(60) ?: host, host, port, code)
    }.getOrNull()

    /** Wake-on-LAN's "magic packet": six FF bytes, then the card's address sixteen times. Null if [mac] isn't one. */
    fun magicPacket(mac: String): ByteArray? {
        val parts = mac.split(':', '-')
        val bytes = parts.mapNotNull { part -> part.takeIf { it.length == 2 }?.toIntOrNull(16)?.toByte() }
        if (parts.size != 6 || bytes.size != 6) return null
        return ByteArray(102) { if (it < 6) 0xFF.toByte() else bytes[it % 6] }
    }

    /**
     * Shouts the wake-up across the Wi-Fi for each of the PC's network cards. Nothing answers, so
     * true only means it was sent. Blocks: call off the main thread.
     */
    fun wake(macs: List<String>, targets: List<InetAddress> = broadcastAddresses(), ports: List<Int> = listOf(9, 7)): Boolean {
        var sent = false
        DatagramSocket().use { socket ->
            socket.broadcast = true
            repeat(3) {
                for (packet in macs.mapNotNull(::magicPacket)) for (target in targets) for (port in ports) {
                    try {
                        socket.send(DatagramPacket(packet, packet.size, target, port))
                        sent = true
                    } catch (_: IOException) {
                        // that interface can't broadcast; the others may
                    }
                }
            }
        }
        return sent
    }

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

    /** A bridge login, encrypted for the PC: iv(12) + data + tag(16) as hex (see protocol.js). */
    fun seal(code: String, text: String): String {
        val key = MessageDigest.getInstance("SHA-256").digest("win95-link\n${normalizeCode(code)}".toByteArray())
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return (iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8))).hex()
    }

    /** What [seal] made, from the PC this time. Throws if it wasn't sealed with this code. */
    fun unseal(code: String, box: String): String {
        val all = ByteArray(box.length / 2) { box.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        val key = MessageDigest.getInstance("SHA-256").digest("win95-link\n${normalizeCode(code)}".toByteArray())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, all, 0, 12))
        return String(cipher.doFinal(all, 12, all.size - 12), Charsets.UTF_8)
    }

    /** What the PC told us about itself: for Win95 Anywhere ([cloud] is empty if it has no service) and to wake it. */
    data class Paired(val pcKey: String, val cloud: String, val macs: List<String> = emptyList())

    /**
     * Pairs with the PC and tells it how to reach this phone's bridge, so it can edit the phone.
     * With a [deviceKey] the two also swap permanent keys; an older PC app gives back null.
     */
    fun link(
        host: String,
        port: Int,
        code: String,
        bridgePort: Int,
        bridgeToken: String,
        deviceKey: String? = null,
        deviceName: String = "",
        via: Via? = null,
    ): Paired? {
        val message = JSONObject().put("port", bridgePort).put("token", bridgeToken)
        if (deviceKey != null) message.put("device", JSONObject().put("key", deviceKey).put("name", deviceName))
        val (nonce, reply) = ask(host, port, code, "link", "box", seal(code, message.toString()), expect = "linked", via = via)
        val box = reply.optString("box")
        if (box.isEmpty()) return null
        return try {
            val info = JSONObject(unseal(code, box))
            if (info.getString("nonce") != nonce) return null
            val macs = info.optJSONArray("macs")
            Paired(info.getString("pcKey"), info.optString("cloud"), List(macs?.length() ?: 0) { macs!!.getString(it) })
        } catch (_: Exception) {
            throw Refused("Something answered that doesn't know the pairing code.", retry = false)
        }
    }

    /** Sends our WebRTC offer to the PC and returns its answer. */
    fun offer(host: String, port: Int, code: String, sdp: String): String =
        ask(host, port, code, "offer", "sdp", sdp, expect = "answer").second.optString("sdp")

    /**
     * One signed question and answer. The PC's reply is signed over the SDP it sends back, or over
     * what we sent if it sends none. Blocks: call off the main thread.
     */
    private fun ask(host: String, port: Int, code: String, kind: String, field: String, value: String, expect: String, via: Via? = null): Pair<String, JSONObject> {
        val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }.hex()
        val request = JSONObject()
            .put("t", kind)
            .put("nonce", nonce)
            .put(field, value)
            .put("mac", mac(code, kind, nonce, value))
        val address = if (via == null) InetSocketAddress(host, port) else {
            val ip = via.resolve(host)
            if (!HOME_ADDRESS.matches(ip.hostAddress.orEmpty())) throw IOException("The PC's address isn't on a home network.")
            InetSocketAddress(ip, port)
        }
        val line = (via?.socket() ?: Socket()).use { socket ->
            socket.connect(address, 4000)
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
        if (reply.optString("t") != expect) {
            throw Refused(reply.optString("message", "The PC refused the connection."), retry = false)
        }
        val signed = if (expect == "answer") reply.optString("sdp") else value
        val expected = mac(code, expect, nonce, signed)
        if (!MessageDigest.isEqual(expected.toByteArray(), reply.optString("mac").toByteArray())) {
            throw Refused("Something answered that doesn't know the pairing code.", retry = false)
        }
        return nonce to reply
    }
}
