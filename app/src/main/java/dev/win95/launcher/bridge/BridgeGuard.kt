package dev.win95.launcher.bridge

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import java.net.Inet4Address
import java.util.UUID

/**
 * Watches which network the phone is on and tells [recovery], which closes and reopens the PC
 * connection. All callbacks arrive on the main thread; there is one set of registrations at a time.
 *
 * It needs no location permission: the Wi-Fi's name isn't used. Android's own handle for a
 * connection tells "still connected" from "connected again", which a name couldn't.
 */
class BridgeGuard(private val ctx: Context, env: BridgeRecovery.Env) {

    /** A network as Android describes it. [config] is null unless it's Wi-Fi, Ethernet or a VPN with an address. */
    data class Link(val handle: Long, val config: String?, val vpn: Boolean = false)

    companion object {
        /**
         * The one Wi-Fi or Ethernet connection the phone is using, or null. A VPN keeps its own handle
         * while the Wi-Fi below it changes, so then it's the Wi-Fi that counts, if there's just one.
         * The VPN is part of the config: switching it on or off changes who can reach the server.
         */
        fun pick(default: Link?, locals: Collection<Link>): Link? {
            if (default?.config == null) return null
            if (!default.vpn) return default
            val below = locals.singleOrNull() ?: return null
            return if (below.config == null) null else below.copy(config = "${below.config}|vpn|${default.config}")
        }

        /** The router address, the subnet and the DNS servers; null without an IPv4 address or router. */
        private fun configOf(lp: LinkProperties): String? {
            val gateway = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
            val subnets = lp.linkAddresses.filter { it.address is Inet4Address }
                .map { subnetOf(it.address.address, it.prefixLength) }.sorted()
            if (gateway == null && subnets.isEmpty()) return null
            val dns = lp.dnsServers.filterIsInstance<Inet4Address>().map { it.hostAddress }.sorted()
            return listOf(gateway.orEmpty(), subnets.joinToString(","), dns.joinToString(",")).joinToString("|")
        }

        private fun linkOf(network: Network, lp: LinkProperties, caps: NetworkCapabilities): Link {
            val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            val local = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            return Link(network.networkHandle, if (vpn || local) configOf(lp) else null, vpn)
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

    /** Handles start over when the phone restarts, so the boot is part of a session's name. */
    private val boot = Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1)
        .let { if (it < 0) UUID.randomUUID().toString() else it.toString() }

    private class Entry(val network: Network) {
        var lp: LinkProperties? = null
        var caps: NetworkCapabilities? = null
        val link: Link? get() = lp?.let { l -> caps?.let { c -> linkOf(network, l, c) } }
    }

    /** One set of callbacks: the network apps use, and every Wi-Fi or Ethernet there is. */
    private inner class Watch(var default: Entry?, val locals: HashMap<Network, Entry>) {
        val onDefault = Callback(true)
        val onLocal = Callback(false)

        inner class Callback(private val forDefault: Boolean) : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = change {
                if (forDefault) default = Entry(network) else locals[network] = Entry(network)
            }

            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = change { entry(network)?.lp = lp }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = change { entry(network)?.caps = caps }

            override fun onLost(network: Network) = change {
                if (!forDefault) locals.remove(network) else if (default?.network == network) default = null
            }

            private fun entry(network: Network): Entry? =
                if (forDefault) default?.takeIf { it.network == network } else locals[network]
        }

        private fun change(what: () -> Unit) {
            // (An unregistered callback can still be in the queue.)
            if (watching !== this) return
            what()
            // A network is only judged once Android has described it in full, which follows at once.
            if (default.let { it != null && it.link == null } || locals.values.any { it.link == null }) return
            recovery.network(picked()?.let(::named))
        }

        fun picked(): Link? = pick(default?.link, locals.values.mapNotNull { it.link })
    }

    private var watching: Watch? = null

    private fun named(link: Link) = LocalNetwork("$boot:${link.handle}", link.config.orEmpty())

    /** The Wi-Fi or Ethernet connection in use, to send something over that and nothing else. */
    fun localNetwork(): Network? {
        val w = watching ?: return null
        val handle = w.picked()?.handle ?: return null
        return (w.locals.keys + listOfNotNull(w.default?.network)).firstOrNull { it.networkHandle == handle }
    }

    /** The user switched the connection on: trust the network the phone is on. False if no port is free. */
    fun enableHere(): Boolean {
        unwatch()
        val now = snapshot()
        watching = now // [localNetwork] is asked for while opening
        val ok = recovery.enableHere(now.picked()?.let(::named))
        if (ok) watch(now) else watching = null
        return ok
    }

    /** Picks up a connection that was on when the launcher last ran. */
    fun resume(trusted: LocalNetwork) {
        val now = snapshot()
        recovery.resume(trusted, now.picked()?.let(::named))
        watch(now)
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
        for (callback in listOf(old.onLocal, old.onDefault)) {
            try {
                cm.unregisterNetworkCallback(callback)
            } catch (e: IllegalArgumentException) {
                // not registered
            }
        }
    }

    private fun watch(now: Watch) {
        watching = now
        val local = NetworkRequest.Builder() // (leaves VPNs out by itself)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()
        try {
            cm.registerNetworkCallback(local, now.onLocal, main)
            cm.registerDefaultNetworkCallback(now.onDefault, main)
        } catch (e: RuntimeException) {
            // Unable to notice the phone leaving: don't leave the server open.
            unwatch()
            recovery.network(null)
        }
    }

    @Suppress("DEPRECATION") // allNetworks: the callbacks take over from here
    private fun snapshot(): Watch {
        fun entry(network: Network) = Entry(network).apply {
            lp = cm.getLinkProperties(network)
            caps = cm.getNetworkCapabilities(network)
        }
        return try {
            val locals = HashMap<Network, Entry>()
            for (network in cm.allNetworks) {
                val e = entry(network)
                val link = e.link ?: continue
                if (!link.vpn && link.config != null) locals[network] = e
            }
            Watch(cm.activeNetwork?.let(::entry)?.takeIf { it.link != null }, locals)
        } catch (e: RuntimeException) {
            Watch(null, HashMap())
        }
    }
}
