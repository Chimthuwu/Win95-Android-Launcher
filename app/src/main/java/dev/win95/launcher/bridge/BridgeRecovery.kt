package dev.win95.launcher.bridge

/** How the PC connection stands. The server is only ever open in [ON]. */
enum class BridgeState {
    /** Switched off, by the user or by a safety rule. */
    OFF,
    ON,
    /** The trusted network is gone; waiting for it to come back. */
    WAITING,
    /** On some other network, where the connection isn't allowed. */
    OTHER_NETWORK,
    /** Back on the trusted network, making sure of it and opening again. */
    RECONNECTING,
    /** Gave up for now: the paired PC didn't answer, or no port was free. */
    STOPPED,
    /** The network looks like the trusted one, but nothing can prove it: the user has to say so. */
    UNSURE,
}

/**
 * One connection to one local network. [config] is its addresses and DNS, which another router can
 * have as well. [session] names the connection itself: Android keeps it while the phone stays
 * connected, also when roaming between access points, and never gives it to a later connection.
 */
data class LocalNetwork(val session: String, val config: String) {
    fun encode(): String = "$session\n$config"

    companion object {
        /** Null for anything else, such as what development builds saved before there was a session. */
        fun decode(text: String?): LocalNetwork? {
            val parts = text?.split('\n') ?: return null
            return if (parts.size == 2 && parts.none { it.isEmpty() }) LocalNetwork(parts[0], parts[1]) else null
        }
    }
}

/**
 * Decides when the PC connection's server may be open. The connection isn't encrypted, so:
 *  - it closes the moment the phone leaves the connection it was switched on for;
 *  - it opens again by itself on that very same connection (say, after mobile data took over for a
 *    moment). A new connection to a network that looks the same proves nothing, however soon it
 *    comes: the paired PC has to answer over it, signed with the pairing code, or the user has to
 *    say so;
 *  - it goes off after [IDLE_MS] with no PC connected.
 * The PC's answer shows that somebody who knows the pairing code is reachable there right now. It
 * doesn't identify the network itself: a device on the PC's network that passes messages on could
 * still stand in between.
 * No Android classes, so it's unit-tested. Everything runs on one (the main) thread.
 */
class BridgeRecovery(private val env: Env) {

    enum class Proof { CONFIRMED, NO_ANSWER, REFUSED }

    interface Env {
        /** Opens the server; false if there's no free port. */
        fun open(): Boolean
        fun close()
        /** Whether there is a paired PC that [prove] can ask. */
        fun canProve(): Boolean
        /** Asks the paired PC to identify itself. [done] is called once, later, on this thread. */
        fun prove(done: (Proof) -> Unit)
        /** Runs [run] after [ms]; the returned function cancels it. */
        fun after(ms: Long, run: () -> Unit): () -> Unit
        fun now(): Long
        fun onState(state: BridgeState)
        /** A safety rule switched the connection off (the state is [BridgeState.OFF] already). */
        fun onSwitchedOff(why: String)
    }

    companion object {
        const val IDLE_MS = 30 * 60 * 1000L
        /** Waits before each attempt; after the last one it's [BridgeState.STOPPED]. */
        val BACKOFF_MS = listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L)
        /** [nudge] starts a new round at most this often. */
        const val NUDGE_MS = 60 * 1000L
    }

    var state = BridgeState.OFF
        private set
    /** The connection that is trusted; null if it was switched on without Wi-Fi or Ethernet. */
    var home: LocalNetwork? = null
        private set
    private var current: LocalNetwork? = null
    private var clients = 0

    private var attempt = 0
    private var closedAt = 0L
    private var roundEnded = 0L
    private var idleSince = 0L
    private var cancelTimer: (() -> Unit)? = null
    private var cancelIdle: (() -> Unit)? = null
    /** Goes up whenever pending work is dropped, so a late [Env.prove] answer is recognised. */
    private var epoch = 0

    /** The user switched it on: trust the network the phone is on now. False if no port is free. */
    fun enableHere(network: LocalNetwork?): Boolean {
        if (state == BridgeState.ON) return true
        drop()
        if (!env.open()) {
            home = null
            set(BridgeState.OFF)
            return false
        }
        home = network
        current = network
        idleSince = env.now()
        opened()
        return true
    }

    /** The launcher started with the connection switched on, last trusting [trusted]. */
    fun resume(trusted: LocalNetwork, network: LocalNetwork?) {
        if (state != BridgeState.OFF) return
        home = trusted
        current = null
        closedAt = env.now()
        idleSince = closedAt
        set(BridgeState.WAITING)
        network(network)
    }

    /** The user switched it off, or a safety rule did. Drops any recovery in progress. */
    fun disable() {
        if (state == BridgeState.OFF) return
        val wasOpen = state == BridgeState.ON
        drop()
        home = null
        if (wasOpen) env.close()
        set(BridgeState.OFF)
    }

    /** Drops all pending work without touching the state: the launcher is closing. */
    fun release() = drop()

    /** The phone's connection now ([BridgeGuard.pick]); repeats of the same one are ignored. */
    fun network(now: LocalNetwork?) {
        if (state == BridgeState.OFF || now == current) return
        current = now
        val trusted = home
        if (trusted == null) {
            disable()
            env.onSwitchedOff("Turned off because the phone joined a network. Turn it on again to use it here.")
            return
        }
        val wasOpen = state == BridgeState.ON
        drop()
        if (wasOpen) {
            closedAt = env.now()
            if (clients > 0) idleSince = closedAt
            clients = 0
            env.close()
        }
        when {
            now == null -> set(BridgeState.WAITING)
            now.config == trusted.config -> startRound()
            else -> set(BridgeState.OTHER_NETWORK)
        }
    }

    /** The launcher came to the front: a good moment to try again after giving up. */
    fun nudge() {
        if (state == BridgeState.STOPPED && env.now() - roundEnded >= NUDGE_MS) startRound()
    }

    /** The user asked to try again. */
    fun tryAgain() {
        if (state == BridgeState.STOPPED) startRound()
    }

    /** Restarts the idle clock whenever the last PC disconnects; stops it while one is connected. */
    fun clientsChanged(count: Int) {
        if (state != BridgeState.ON) return
        if (count == 0) idleSince = env.now()
        clients = count
        watchIdle()
    }

    private fun startRound() {
        drop()
        attempt = 0
        set(BridgeState.RECONNECTING)
        schedule()
    }

    private fun schedule() {
        cancelTimer = env.after(BACKOFF_MS[attempt]) {
            cancelTimer = null
            step()
        }
    }

    private fun step() {
        val here = current
        if (here != null && here == home) return openAgain()
        if (!env.canProve()) return set(BridgeState.UNSURE)
        val asked = ++epoch
        env.prove { proof ->
            if (asked == epoch) when (proof) {
                Proof.CONFIRMED -> {
                    home = here
                    openAgain()
                }
                Proof.NO_ANSWER -> failed()
                Proof.REFUSED -> giveUp() // asking again can't help, and would lock us out
            }
        }
    }

    private fun openAgain() {
        if (!env.open()) return failed()
        // The idle clock stands still while the connection is closed.
        val away = env.now() - closedAt
        idleSince = if (away >= IDLE_MS) env.now() else idleSince + away
        opened()
    }

    private fun failed() {
        attempt++
        if (attempt < BACKOFF_MS.size) schedule() else giveUp()
    }

    private fun giveUp() {
        roundEnded = env.now()
        set(BridgeState.STOPPED)
    }

    private fun opened() {
        clients = 0
        set(BridgeState.ON)
        watchIdle()
    }

    private fun watchIdle() {
        cancelIdle?.invoke()
        cancelIdle = null
        if (state != BridgeState.ON || clients > 0) return
        cancelIdle = env.after((idleSince + IDLE_MS - env.now()).coerceAtLeast(0)) {
            cancelIdle = null
            disable()
            env.onSwitchedOff("Turned off after 30 minutes with no PC connected.")
        }
    }

    private fun drop() {
        epoch++
        cancelTimer?.invoke()
        cancelTimer = null
        cancelIdle?.invoke()
        cancelIdle = null
    }

    private fun set(next: BridgeState) {
        if (state == next) return
        state = next
        env.onState(next)
    }
}
