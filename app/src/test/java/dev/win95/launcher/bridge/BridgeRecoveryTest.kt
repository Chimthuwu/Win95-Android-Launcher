package dev.win95.launcher.bridge

import dev.win95.launcher.bridge.BridgeRecovery.Proof
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

private const val STOCK_ROUTER = "192.168.1.1|192.168.1.0/24|192.168.1.1"
private val HOME = LocalNetwork("7:100", STOCK_ROUTER)
/** The same settings on another connection: home again, or somebody else's router. */
private val LOOK_ALIKE = LocalNetwork("7:101", STOCK_ROUTER)
private val CAFE = LocalNetwork("7:102", "10.0.0.1|10.0.0.0/24|10.0.0.1")

class BridgeRecoveryTest {

    /** A phone with a clock that only moves when told, and a server that notices being opened twice. */
    private class Phone(var paired: Boolean = true) : BridgeRecovery.Env {
        private class Timer(val at: Long, val run: () -> Unit)

        private var time = 1_000_000L
        private val timers = ArrayList<Timer>()
        var isOpen = false
        var opens = 0
        var portFree = true
        /** What the PC says; null: the question stays unanswered (see [asked]). */
        var pc: Proof? = Proof.CONFIRMED
        val asked = ArrayList<(Proof) -> Unit>()
        val states = ArrayList<BridgeState>()
        var switchedOff: String? = null
        val pending get() = timers.size

        override fun open(): Boolean {
            assertFalse("opened twice", isOpen)
            if (!portFree) return false
            isOpen = true
            opens++
            return true
        }

        override fun close() {
            assertTrue("closed twice", isOpen)
            isOpen = false
        }

        override fun canProve() = paired
        override fun prove(done: (Proof) -> Unit) {
            asked += done
            pc?.let(done)
        }

        override fun after(ms: Long, run: () -> Unit): () -> Unit {
            val t = Timer(time + ms, run)
            timers += t
            return { timers.remove(t) }
        }

        override fun now() = time
        override fun onState(state: BridgeState) { states += state }
        override fun onSwitchedOff(why: String) { switchedOff = why }

        fun pass(ms: Long) {
            val end = time + ms
            while (true) {
                val next = timers.filter { it.at <= end }.minByOrNull { it.at } ?: break
                timers.remove(next)
                time = next.at
                next.run()
            }
            time = end
        }
    }

    private val phone = Phone()
    private val link = BridgeRecovery(phone)
    private val allAttempts = BridgeRecovery.BACKOFF_MS.sum()

    private fun on() = assertTrue(link.enableHere(HOME))

    private fun check(state: BridgeState) {
        assertEquals(state, link.state)
        assertEquals("the server is only open when ON", state == BridgeState.ON, phone.isOpen)
    }

    @Test fun theSameConnectionComesBackWithoutThePc() {
        // Mobile data takes over for a moment; the Wi-Fi itself never disconnects.
        on()
        phone.pc = Proof.NO_ANSWER
        link.network(null)
        check(BridgeState.WAITING)
        phone.pass(10_000)
        link.network(HOME)
        check(BridgeState.RECONNECTING)
        phone.pass(1_000)
        check(BridgeState.ON)
        assertTrue(phone.asked.isEmpty())
    }

    @Test fun manyDropsNeverNeedTheUser() {
        on()
        repeat(100) {
            link.network(null)
            phone.pass(5_000)
            link.network(HOME)
            phone.pass(1_000)
            check(BridgeState.ON)
            link.clientsChanged(1)
        }
        assertEquals(101, phone.opens)
        assertEquals(null, phone.switchedOff)
    }

    @Test fun flappingLeavesOneAttemptPending() {
        on()
        repeat(20) {
            link.network(null)
            link.network(HOME)
        }
        assertEquals(1, phone.pending)
        phone.pass(1_000)
        check(BridgeState.ON)
        assertEquals(2, phone.opens)
    }

    @Test fun repeatedCallbacksChangeNothing() {
        on()
        repeat(10) { link.network(HOME) }
        assertEquals(listOf(BridgeState.ON), phone.states)
        repeat(10) { link.network(null) }
        repeat(10) { link.network(HOME) }
        assertEquals(1, phone.pending)
        phone.pass(1_000)
        repeat(10) { link.network(HOME) }
        assertEquals(2, phone.opens)
        assertTrue(link.enableHere(HOME)) // switched on while on: still one server
        assertEquals(2, phone.opens)
    }

    @Test fun anotherNetworkClosesItForAsLongAsItLasts() {
        on()
        link.network(CAFE)
        check(BridgeState.OTHER_NETWORK)
        phone.pass(24 * 3_600_000L)
        link.nudge()
        link.tryAgain()
        check(BridgeState.OTHER_NETWORK)
        assertEquals(1, phone.opens)
        assertTrue(phone.asked.isEmpty())
    }

    @Test fun comingHomeOpensOnceThePcHasProvedItself() {
        on()
        link.network(CAFE)
        phone.pass(3_600_000)
        link.network(null)
        link.network(LOOK_ALIKE)
        phone.pass(1_000)
        assertEquals(1, phone.asked.size)
        check(BridgeState.ON)
        // From then on that connection is the trusted one.
        assertEquals(LOOK_ALIKE, link.home)
        link.network(null)
        link.network(LOOK_ALIKE)
        phone.pass(1_000)
        assertEquals(1, phone.asked.size)
        check(BridgeState.ON)
    }

    @Test fun aLookAlikeStaysClosedHoweverSoonItComes() {
        for (gone in listOf(0L, 1L, 5_000L, 3_600_000L)) for (answer in listOf(Proof.NO_ANSWER, Proof.REFUSED)) {
            val p = Phone().apply { pc = answer }
            val l = BridgeRecovery(p)
            l.enableHere(HOME)
            l.network(null)
            p.pass(gone)
            l.network(LOOK_ALIKE)
            assertFalse(p.isOpen)
            p.pass(allAttempts)
            assertEquals(BridgeState.STOPPED, l.state)
            assertEquals(1, p.opens)
            assertEquals(HOME, l.home)
        }
    }

    @Test fun switchingStraightToALookAlikeClosesAtOnce() {
        on()
        phone.pc = null
        link.network(LOOK_ALIKE)
        check(BridgeState.RECONNECTING)
        phone.pass(allAttempts)
        assertEquals(1, phone.asked.size)
        check(BridgeState.RECONNECTING)
    }

    @Test fun rapidSwitchingNeverOpensOnTheWrongNetwork() {
        on()
        phone.pc = null
        repeat(10) {
            link.network(LOOK_ALIKE)
            phone.pass(1_000)
            link.network(CAFE)
            phone.pass(1_000)
        }
        // Every answer comes too late: the phone has moved on.
        phone.asked.forEach { it(Proof.CONFIRMED) }
        check(BridgeState.OTHER_NETWORK)
        assertEquals(1, phone.opens)
        assertEquals(HOME, link.home)
    }

    @Test fun anAnswerCountsOnce() {
        on()
        phone.pc = null
        link.network(LOOK_ALIKE)
        phone.pass(1_000)
        phone.asked[0](Proof.NO_ANSWER)
        phone.asked[0](Proof.NO_ANSWER)
        phone.pass(2_000)
        assertEquals(2, phone.asked.size)
        phone.asked[0](Proof.CONFIRMED) // the first question is over
        check(BridgeState.RECONNECTING)
        phone.asked[1](Proof.CONFIRMED)
        check(BridgeState.ON)
    }

    @Test fun theSameConnectionWithOtherSettingsIsNotTrusted() {
        on()
        link.network(HOME.copy(config = CAFE.config))
        phone.pass(allAttempts)
        check(BridgeState.OTHER_NETWORK)
    }

    @Test fun withoutAPairedPcTheUserDecides() {
        phone.paired = false
        on()
        link.network(null)
        link.network(LOOK_ALIKE)
        phone.pass(24 * 3_600_000L)
        check(BridgeState.UNSURE)
        assertTrue(link.enableHere(LOOK_ALIKE))
        check(BridgeState.ON)
        assertEquals(LOOK_ALIKE, link.home)
    }

    @Test fun aVpnIsNotMistakenForTheNetworkBelowIt() {
        val wifi = BridgeGuard.Link(100, STOCK_ROUTER)
        val otherWifi = BridgeGuard.Link(101, STOCK_ROUTER)
        val vpn = BridgeGuard.Link(200, "10.8.0.0/24", vpn = true)
        val mobile = BridgeGuard.Link(300, null)
        assertEquals(wifi, BridgeGuard.pick(wifi, listOf(wifi)))
        assertEquals(null, BridgeGuard.pick(mobile, listOf(wifi)))
        assertEquals(null, BridgeGuard.pick(null, listOf(wifi)))
        // The VPN stays up while the Wi-Fi below it changes: the pick changes too.
        assertEquals(100L, BridgeGuard.pick(vpn, listOf(wifi))!!.handle)
        assertEquals(101L, BridgeGuard.pick(vpn, listOf(otherWifi))!!.handle)
        assertFalse(BridgeGuard.pick(vpn, listOf(wifi)) == wifi)
        assertEquals(null, BridgeGuard.pick(vpn, listOf(wifi, otherWifi)))
        assertEquals(null, BridgeGuard.pick(vpn, emptyList()))
    }

    @Test fun trustedNetworksAreSavedWhole() {
        assertEquals(HOME, LocalNetwork.decode(HOME.encode()))
        for (old in listOf(null, "", STOCK_ROUTER, "\n$STOCK_ROUTER")) assertEquals(null, LocalNetwork.decode(old))
    }

    @Test fun attemptsBackOffAndEnd() {
        on()
        phone.pc = Proof.NO_ANSWER
        link.network(LOOK_ALIKE)
        phone.pass(allAttempts - 1)
        check(BridgeState.RECONNECTING)
        phone.pass(24 * 3_600_000L)
        check(BridgeState.STOPPED)
        assertEquals(BridgeRecovery.BACKOFF_MS.size, phone.asked.size)
        assertEquals(0, phone.pending)
        // Opening the launcher later tries again, and finds the PC switched on.
        phone.pc = Proof.CONFIRMED
        link.nudge()
        phone.pass(1_000)
        check(BridgeState.ON)
    }

    @Test fun nudgesAreLimited() {
        on()
        phone.pc = Proof.REFUSED
        link.network(LOOK_ALIKE)
        phone.pass(1_000)
        check(BridgeState.STOPPED)
        repeat(50) { link.nudge() }
        phone.pass(10_000)
        assertEquals(1, phone.asked.size)
    }

    @Test fun aBusyPortIsTriedAgain() {
        on()
        link.network(null)
        link.network(HOME)
        phone.portFree = false
        phone.pass(1_000)
        check(BridgeState.RECONNECTING)
        phone.portFree = true
        phone.pass(2_000)
        check(BridgeState.ON)
    }

    @Test fun switchingOffCancelsAWaitingAttempt() {
        on()
        link.network(null)
        link.network(HOME)
        link.disable()
        assertEquals(0, phone.pending)
        phone.pass(allAttempts)
        link.network(null)
        link.network(HOME)
        phone.pass(allAttempts)
        check(BridgeState.OFF)
        assertEquals(1, phone.opens)
    }

    @Test fun aLateAnswerAfterSwitchingOffOrLeavingIsIgnored() {
        on()
        phone.pc = null
        link.network(LOOK_ALIKE)
        phone.pass(1_000)
        link.network(CAFE)
        phone.asked[0](Proof.CONFIRMED)
        check(BridgeState.OTHER_NETWORK)
        link.network(LOOK_ALIKE)
        phone.pass(1_000)
        link.disable()
        phone.asked[1](Proof.CONFIRMED)
        check(BridgeState.OFF)
    }

    @Test fun losingTheNetworkKeepsItSwitchedOn() {
        // OFF is what clears the user's switch and the trusted network, so it must not come up.
        on()
        phone.pc = Proof.NO_ANSWER
        link.network(null)
        link.network(CAFE)
        link.network(LOOK_ALIKE)
        phone.pass(allAttempts)
        assertFalse(BridgeState.OFF in phone.states)
        assertEquals(HOME, link.home)
    }

    @Test fun aRestartOnTheSameConnectionJustOpens() {
        for (paired in listOf(true, false)) {
            val p = Phone(paired)
            val l = BridgeRecovery(p)
            l.resume(HOME, HOME)
            p.pass(1_000)
            assertEquals(BridgeState.ON, l.state)
            assertTrue(p.asked.isEmpty())
        }
    }

    @Test fun aRestartElsewhereDoesNot() {
        link.resume(HOME, CAFE)
        phone.pass(allAttempts)
        check(BridgeState.OTHER_NETWORK)
        phone.pc = Proof.NO_ANSWER
        link.network(LOOK_ALIKE)
        phone.pass(allAttempts)
        check(BridgeState.STOPPED)
        val browserOnly = Phone(paired = false)
        val l = BridgeRecovery(browserOnly)
        l.resume(HOME, LOOK_ALIKE)
        browserOnly.pass(allAttempts)
        assertEquals(BridgeState.UNSURE, l.state)
        assertEquals(0, browserOnly.opens)
    }

    @Test fun switchedOnWithoutWifiGoesOffOnTheFirstNetwork() {
        assertTrue(link.enableHere(null))
        link.network(null)
        check(BridgeState.ON)
        link.network(CAFE)
        check(BridgeState.OFF)
        assertTrue(phone.switchedOff != null)
    }

    @Test fun theIdleLimitStillHoldsAcrossDrops() {
        on()
        repeat(29) {
            phone.pass(59_000)
            link.network(null)
            link.network(HOME)
            phone.pass(1_000)
        }
        check(BridgeState.ON)
        phone.pass(90_000) // 29 times 59 seconds open, and the rest
        check(BridgeState.OFF)
        assertTrue(phone.switchedOff!!.contains("30 minutes"))
    }

    @Test fun aConnectedPcStopsTheIdleClock() {
        on()
        link.clientsChanged(1)
        phone.pass(2 * BridgeRecovery.IDLE_MS)
        check(BridgeState.ON)
        link.clientsChanged(0)
        phone.pass(BridgeRecovery.IDLE_MS)
        check(BridgeState.OFF)
    }

    @Test fun theRealServerReopensOnTheSamePort() {
        val server = MiniWebSocketServer(object : MiniWebSocketServer.Listener {
            override fun onOpen(c: MiniWebSocketServer.Connection) {}
            override fun onText(c: MiniWebSocketServer.Connection, text: String) {}
            override fun onClose(c: MiniWebSocketServer.Connection) {}
        })
        server.start(0)
        val port = server.port
        fun reachable() = try {
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 2000) }
            true
        } catch (_: IOException) {
            false
        }
        try {
            repeat(50) {
                assertTrue(reachable())
                server.stop()
                assertFalse(reachable())
                server.start(port)
                assertEquals(port, server.port)
            }
        } finally {
            server.stop()
        }
    }
}
