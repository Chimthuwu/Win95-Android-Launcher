package dev.win95.launcher.bridge

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address

/**
 * Switches the PC connection off by itself when it's no longer safe or needed. The connection isn't
 * encrypted, which is fine on your own Wi-Fi but not on someone else's, so it turns off:
 *  - when the phone moves to a different network (another Wi-Fi, or mobile data), and
 *  - after [IDLE_MS] with no PC connected.
 * A brief drop and reconnect to the same Wi-Fi doesn't count as a different network.
 * [onTrip] runs on the main thread with the reason, for the Network window.
 */
class BridgeGuard(private val ctx: Context, private val onTrip: (String) -> Unit) {

    companion object {
        const val IDLE_MS = 30 * 60 * 1000L

        /**
         * What identifies "this network" well enough to notice a different one: the router address,
         * the subnet and the DNS servers. Null when the network isn't Wi-Fi or Ethernet.
         */
        fun identity(lp: LinkProperties?, caps: NetworkCapabilities?): String? {
            if (lp == null || caps == null) return null
            val local = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            if (!local) return null
            val gateway = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
            val subnets = lp.linkAddresses.filter { it.address is Inet4Address }
                .map { subnetOf(it.address.address, it.prefixLength) }.sorted()
            val dns = lp.dnsServers.filterIsInstance<Inet4Address>().map { it.hostAddress }.sorted()
            return listOf(gateway.orEmpty(), subnets.joinToString(","), dns.joinToString(",")).joinToString("|")
        }

        /** "192.168.0.0/24" for 192.168.0.81 with a 24-bit prefix. */
        fun subnetOf(addr: ByteArray, prefix: Int): String {
            val out = addr.copyOf()
            for (i in out.indices) {
                val keep = (prefix - i * 8).coerceIn(0, 8)
                out[i] = (out[i].toInt() and (0xFF shl (8 - keep)) and 0xFF).toByte()
            }
            return out.joinToString(".") { (it.toInt() and 0xFF).toString() } + "/" + prefix
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val cm = ctx.getSystemService(ConnectivityManager::class.java)
    private var home: String? = null
    private var running = false

    private val idle = Runnable { trip("Turned off after 30 minutes with no PC connected.") }

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = check(network, lp)
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val lp = try {
                cm.getLinkProperties(network)
            } catch (e: RuntimeException) {
                return
            }
            check(network, lp)
        }
    }

    private fun check(network: Network, lp: LinkProperties?) {
        val id = try {
            identity(lp, cm.getNetworkCapabilities(network))
        } catch (e: RuntimeException) {
            return
        }
        main.post {
            if (!running) return@post
            when {
                // (Switched on while not on Wi-Fi: nothing to leave yet.)
                id == null -> if (home != null) trip("Turned off because the phone left the Wi-Fi network.")
                home == null -> home = id
                id != home -> trip("Turned off because the phone joined a different network.")
            }
        }
    }

    private fun trip(why: String) {
        if (!running) return
        stop()
        onTrip(why)
    }

    fun start() {
        if (running) return
        running = true
        // Watching the network is a safety extra: if Android refuses, the idle timer still applies.
        try {
            home = cm.activeNetwork?.let { identity(cm.getLinkProperties(it), cm.getNetworkCapabilities(it)) }
            cm.registerDefaultNetworkCallback(callback)
        } catch (e: RuntimeException) {
            home = null
        }
        clientsChanged(0)
    }

    fun stop() {
        if (!running) return
        running = false
        main.removeCallbacks(idle)
        try {
            cm.unregisterNetworkCallback(callback)
        } catch (e: IllegalArgumentException) {
            // not registered
        }
    }

    /** Restarts the idle clock whenever the last PC disconnects; stops it while one is connected. */
    fun clientsChanged(count: Int) {
        main.removeCallbacks(idle)
        if (running && count == 0) main.postDelayed(idle, IDLE_MS)
    }
}
