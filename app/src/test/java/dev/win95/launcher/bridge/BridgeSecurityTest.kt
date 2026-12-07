package dev.win95.launcher.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class BridgeSecurityTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun onlyAddressesAndTheAliasAreAccepted() {
        assertTrue(MiniWebSocketServer.hostAllowed("192.168.0.81:8095"))
        assertTrue(MiniWebSocketServer.hostAllowed("localhost:8095"))
        // A website's own name (DNS rebinding) must not get in.
        assertFalse(MiniWebSocketServer.hostAllowed("evil.example:8095"))
        assertFalse(MiniWebSocketServer.hostAllowed(null))
    }

    @Test fun otherSitesCantOpenTheSocket() {
        assertTrue(MiniWebSocketServer.originAllowed("http://192.168.0.81:8095", "192.168.0.81:8095"))
        assertTrue(MiniWebSocketServer.originAllowed(null, "192.168.0.81:8095")) // desktop app / no browser
        assertFalse(MiniWebSocketServer.originAllowed("https://evil.example", "192.168.0.81:8095"))
    }

    @Test fun lockoutIsPerDevice() {
        assertEquals("192.168.0.5", Bridge.remoteHost("/192.168.0.5:51234"))
        assertEquals("192.168.0.5", Bridge.remoteHost("phone.lan/192.168.0.5:51234"))
    }

    private val ft = FileTransfer(root = { tmp.root }, onChanged = {})

    @Test fun pathsStayInsideStorage() {
        val root = tmp.root.canonicalFile
        assertEquals(File(root, "Download"), ft.resolve(tmp.root, "Download"))
        assertEquals(root, ft.resolve(tmp.root, ""))
    }

    @Test(expected = IOException::class)
    fun dotDotIsRefused() {
        ft.resolve(tmp.root, "../outside")
    }

    @Test(expected = IOException::class)
    fun backslashDotDotIsRefused() {
        ft.resolve(tmp.root, "Download\\..\\..\\outside")
    }

    @Test fun subnets() {
        assertEquals("192.168.0.0/24", BridgeGuard.subnetOf(byteArrayOf(192.toByte(), 168.toByte(), 0, 81), 24))
        assertEquals("10.1.0.0/16", BridgeGuard.subnetOf(byteArrayOf(10, 1, 2, 3), 16))
    }
}
