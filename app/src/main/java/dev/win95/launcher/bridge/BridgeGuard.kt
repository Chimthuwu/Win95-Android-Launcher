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
 * Watches which network the phone is on and tells [recovery], which closes and reopens the PC
 * connection. All callbacks arrive on the main thread; there is one registration at a time.
 */
class BridgeGuard(ctx: Context, env: BridgeRecovery.Env) {

    companion object {
        /**
         * What identifies "this network" well enough to notice a different one: the router address,
         * the subnet and the DNS servers. Null when the network isn't Wi-Fi or Ethernet, or has no
         * IPv4 address to tell it by. Two routers with the same settings look the same here: a
         * match alone is not proof of being home (see [BridgeRecovery]).
         */
        fun identity(lp: LinkProperties?, caps: NetworkCapabilities?): String? {
            if (lp == null || caps == null) return null
            val local = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            if (!local) return null
            val gateway = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
            val subnets = lp.linkAddresses.filter { it.address is Inet4Address }
                .map { subnetOf(it.address.address, it.prefixLength) }.sorted()
            if (gateway == null && subnets.isEmpty()) return null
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
    val recovery = BridgeRecovery(env)
    private var watching: Watcher? = null

    /** Puts one network's two halves together; it's only judged once both are known. */
    private inner class Watcher : ConnectivityManager.NetworkCallback() {
        private var lp: LinkProperties? = null
        private var caps: NetworkCapabilities? = null

        override fun onAvailable(network: Network) {
            lp = null
            caps = null
        }

        override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
            this.lp = lp
            report()
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            this.caps = caps
            report()
        }

        override fun onLost(network: Network) {
            lp = null
            caps = null
            if (watching === this) recovery.network(null)
        }

        private fun report() {
            // (An unregistered watcher can still have a callback in the queue.)
            if (watching === this && lp != null && caps != null) recovery.network(identity(lp, caps))
        }
    }

    /** The user switched the connection on: trust the network the phone is on. False if no port is free. */
    fun enableHere(): Boolean {
        val ok = recovery.enableHere(currentNetwork())
        if (ok) watch() else unwatch()
        return ok
    }

    /** Picks up a connection that was on when the launcher last ran. */
    fun resume(trusted: String, wasAway: Boolean) {
        recovery.resume(trusted, wasAway, currentNetwork())
        watch()
    }

    fun disable() {
        unwatch()
        recovery.disable()
    }

    /** The launcher is closing: drops everything without switching the connection off. */
    fun release() {
        unwatch()
        recovery.release()
    }

    /** Stops listening; call when the connection has gone off by itself. */
    fun unwatch() {
        val old = watching ?: return
        watching = null
        try {
            cm.unregisterNetworkCallback(old)
        } catch (e: IllegalArgumentException) {
            // not registered
        }
    }

    private fun watch() {
        if (watching != null) return
        val w = Watcher()
        watching = w
        // Watching the network is a safety extra: if Android refuses, the idle timer still applies.
        try {
            cm.registerDefaultNetworkCallback(w, main)
        } catch (e: RuntimeException) {
            watching = null
        }
    }

    private fun currentNetwork(): String? = try {
        cm.activeNetwork?.let { identity(cm.getLinkProperties(it), cm.getNetworkCapabilities(it)) }
    } catch (e: RuntimeException) {
        null
    }
}
