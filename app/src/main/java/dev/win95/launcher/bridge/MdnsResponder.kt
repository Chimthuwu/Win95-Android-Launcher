package dev.win95.launcher.bridge

import android.content.Context
import android.net.wifi.WifiManager
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface

/**
 * Answers multicast DNS (mDNS) questions for [hostName] (a name the user picks, e.g. "myphone.local")
 * with the phone's Wi-Fi address, so the PC can open http://myphone.local:8095 instead of an IP that changes. Windows 10+, macOS, iOS and most
 * Linux desktops look up *.local names this way. Only IPv4 ("A") questions for that exact name are
 * answered; everything else on the network is ignored.
 */
class MdnsResponder(context: Context, private val hostName: String) {
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var lock: WifiManager.MulticastLock? = null
    @Volatile private var socket: MulticastSocket? = null

    /** Starts answering. Returns false if the phone isn't on Wi-Fi or the mDNS port can't be opened. */
    fun start(): Boolean {
        if (socket != null) return true
        val ip = currentIp() ?: return false
        val iface = NetworkInterface.getByInetAddress(ip) ?: return false
        lock = wifi.createMulticastLock("win95-mdns").apply {
            setReferenceCounted(false)
            acquire()
        }
        val s = try {
            MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(PORT))
                networkInterface = iface
                joinGroup(InetSocketAddress(GROUP, PORT), iface)
            }
        } catch (e: Exception) {
            stop()
            return false
        }
        socket = s
        Thread({ loop(s) }, "win95-mdns").apply { isDaemon = true }.start()
        return true
    }

    fun stop() {
        socket?.close()
        socket = null
        lock?.let { if (it.isHeld) it.release() }
        lock = null
    }

    private fun currentIp(): Inet4Address? =
        Bridge.localAddresses().firstOrNull()?.let { InetAddress.getByName(it) as? Inet4Address }

    private fun loop(s: MulticastSocket) {
        val buf = ByteArray(1500)
        while (!s.isClosed) {
            val packet = DatagramPacket(buf, buf.size)
            try {
                s.receive(packet)
            } catch (e: Exception) {
                break
            }
            val q = try {
                parse(buf, packet.length)
            } catch (e: Exception) {
                null
            } ?: continue
            val ip = currentIp() ?: continue
            // Queries from a port other than 5353 are "legacy unicast" (one-shot resolvers): they need a
            // direct reply that echoes their ID and question. Otherwise answer to the multicast group,
            // or directly if the asker set the "unicast response" bit.
            val legacy = packet.port != PORT
            val reply = answer(ip, q.id, legacy)
            val dest = if (legacy || q.unicast) InetSocketAddress(packet.address, packet.port) else InetSocketAddress(GROUP, PORT)
            try {
                s.send(DatagramPacket(reply, reply.size, dest))
            } catch (_: Exception) {
            }
        }
    }

    private class Query(val id: Int, val unicast: Boolean)

    /** The query, if [b] asks for our name's IPv4 address; null for anything else. */
    private fun parse(b: ByteArray, len: Int): Query? {
        if (len < 12) return null
        val id = u16(b, 0)
        if (u16(b, 2) and 0x8000 != 0) return null // a response, not a question
        var off = 12
        repeat(u16(b, 4)) {
            val (name, next) = readName(b, len, off)
            if (next + 4 > len) return null
            val type = u16(b, next)
            val cls = u16(b, next + 2)
            off = next + 4
            if (name.equals(hostName, ignoreCase = true) && (type == TYPE_A || type == TYPE_ANY)) {
                return Query(id, cls and 0x8000 != 0)
            }
        }
        return null
    }

    /** Reads a DNS name at [start], following compression pointers. Returns the name and the offset after it. */
    private fun readName(b: ByteArray, len: Int, start: Int): Pair<String, Int> {
        val labels = mutableListOf<String>()
        var off = start
        var after = -1
        var jumps = 0
        while (true) {
            require(off < len)
            val l = b[off].toInt() and 0xFF
            when {
                l == 0 -> {
                    off++
                    break
                }
                l and 0xC0 == 0xC0 -> {
                    require(off + 1 < len && ++jumps <= 16)
                    if (after < 0) after = off + 2
                    off = ((l and 0x3F) shl 8) or (b[off + 1].toInt() and 0xFF)
                }
                else -> {
                    require(off + 1 + l <= len)
                    labels += String(b, off + 1, l, Charsets.UTF_8)
                    off += 1 + l
                }
            }
        }
        return labels.joinToString(".") to (if (after >= 0) after else off)
    }

    private fun answer(ip: Inet4Address, id: Int, legacy: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        fun u16(v: Int) {
            out.write((v shr 8) and 0xFF)
            out.write(v and 0xFF)
        }
        val name = ByteArrayOutputStream().apply {
            hostName.split('.').forEach { label ->
                val bytes = label.toByteArray(Charsets.UTF_8)
                write(bytes.size)
                write(bytes, 0, bytes.size)
            }
            write(0)
        }.toByteArray()

        u16(if (legacy) id else 0)
        u16(0x8400) // response, authoritative
        u16(if (legacy) 1 else 0) // questions
        u16(1) // answers
        u16(0)
        u16(0)
        if (legacy) {
            out.write(name, 0, name.size)
            u16(TYPE_A)
            u16(1)
        }
        out.write(name, 0, name.size)
        u16(TYPE_A)
        u16(if (legacy) 1 else 0x8001) // class IN, plus "cache flush" for multicast replies
        u16(0)
        u16(TTL_SECONDS)
        val addr = ip.address
        u16(addr.size)
        out.write(addr, 0, addr.size)
        return out.toByteArray()
    }

    private fun u16(b: ByteArray, at: Int) = ((b[at].toInt() and 0xFF) shl 8) or (b[at + 1].toInt() and 0xFF)

    companion object {
        /** Turns what the user typed into a valid single-label name (without ".local"), or null. */
        fun cleanName(raw: String): String? {
            val n = raw.trim().lowercase().removeSuffix(".local").filter { it in 'a'..'z' || it in '0'..'9' || it == '-' }.trim('-')
            return n.take(63).ifEmpty { null }
        }

        private const val PORT = 5353
        private val GROUP: InetAddress = InetAddress.getByName("224.0.0.251")
        private const val TYPE_A = 1
        private const val TYPE_ANY = 255
        private const val TTL_SECONDS = 120
    }
}
