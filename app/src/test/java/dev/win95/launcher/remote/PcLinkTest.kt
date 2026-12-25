package dev.win95.launcher.remote

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

private const val CODE = "ABCD-EFGH-JKMN-PQRS"

class PcLinkTest {

    // The same vector is checked by desktop/test/remote.test.js, so the two sides can't drift apart.
    @Test fun macMatchesThePc() {
        assertEquals(
            "bd78dde8",
            PcLink.mac("abcd efgh jkmn pqrs", "offer", "00112233445566778899aabbccddeeff", "v=0\r\n").take(8),
        )
    }

    @Test fun theCodeBoxCapitalisesAndGroups() {
        assertEquals("ABCDEFGHJKMNPQRS", PcLink.typedCode("abcd-efgh jkmn pqrs extra"))
        assertEquals("ABCD-EFGH-JK", PcLink.groupCode("ABCDEFGHJK"))
        assertEquals("", PcLink.groupCode(""))
    }

    @Test fun addresses() {
        assertEquals("192.168.1.5" to PcLink.PORT, PcLink.parseAddress(" 192.168.1.5 "))
        assertEquals("pc.local" to 9000, PcLink.parseAddress("pc.local:9000"))
        for (bad in listOf("", "a b", "http://pc", "1.2.3.4:x", "1.2.3.4:99999")) assertNull(bad, PcLink.parseAddress(bad))
    }

    /** A one-shot PC that answers with whatever [reply] makes of the request. */
    private fun fakePc(reply: (JSONObject) -> JSONObject, run: (port: Int) -> Unit) {
        ServerSocket(0).use { server ->
            val t = thread {
                server.accept().use { s ->
                    val request = JSONObject(s.getInputStream().bufferedReader().readLine())
                    s.getOutputStream().write((reply(request).toString() + "\n").toByteArray())
                }
            }
            run(server.localPort)
            t.join()
        }
    }

    private fun answer(request: JSONObject, code: String) = JSONObject()
        .put("t", "answer")
        .put("sdp", "ANSWER")
        .put("mac", PcLink.mac(code, "answer", request.getString("nonce"), "ANSWER"))

    @Test fun aSignedAnswerIsAccepted() = fakePc({ answer(it, CODE) }) { port ->
        assertEquals("ANSWER", PcLink.offer("127.0.0.1", port, CODE, "OFFER"))
    }

    @Test fun anImpostorIsNot() = fakePc({ answer(it, "ZZZZZZZZZZZZZZZZ") }) { port ->
        assertThrows(PcLink.Refused::class.java) { PcLink.offer("127.0.0.1", port, CODE, "OFFER") }
    }

    @Test fun linkingSendsTheBridgeLoginEncrypted() {
        var box = ""
        fakePc({
            box = it.getString("box")
            JSONObject().put("t", "linked").put("mac", PcLink.mac(CODE, "linked", it.getString("nonce"), box))
        }) { port -> PcLink.link("127.0.0.1", port, CODE, 8095, "WXYZ-2345") }
        assertFalse(box.contains("WXYZ".toByteArray().joinToString("") { "%02x".format(it.toInt()) }))
    }

    private fun linked(request: JSONObject, code: String = CODE) = JSONObject()
        .put("t", "linked")
        .put("mac", PcLink.mac(code, "linked", request.getString("nonce"), request.getString("box")))

    @Test fun aRecordedAnswerDoesNotWorkTwice() {
        var recorded = JSONObject()
        fakePc({ linked(it).also { r -> recorded = r } }) { port -> PcLink.link("127.0.0.1", port, CODE, 8095, "WXYZ-2345") }
        fakePc({ recorded }) { port ->
            assertThrows(PcLink.Refused::class.java) { PcLink.link("127.0.0.1", port, CODE, 8095, "WXYZ-2345") }
        }
    }

    @Test fun ourOwnQuestionSentBackIsNoAnswer() = fakePc({ JSONObject().put("t", "linked").put("mac", it.getString("mac")) }) { port ->
        assertThrows(PcLink.Refused::class.java) { PcLink.link("127.0.0.1", port, CODE, 8095, "WXYZ-2345") }
    }

    @Test fun aProofIsNotAcceptedFromADifferentCode() = fakePc({ linked(it, "ZZZZZZZZZZZZZZZZ") }) { port ->
        assertThrows(PcLink.Refused::class.java) { PcLink.link("127.0.0.1", port, CODE, 8095, "WXYZ-2345") }
    }

    private class OnlyVia(val address: String) : PcLink.Via {
        var sockets = 0
        override fun socket() = java.net.Socket().also { sockets++ }
        override fun resolve(host: String): java.net.InetAddress = java.net.InetAddress.getByName(address)
    }

    @Test fun aProofUsesTheGivenNetworkOnly() {
        val via = OnlyVia("127.0.0.1")
        fakePc({ linked(it) }) { port -> PcLink.link("pc.local", port, CODE, 8095, "WXYZ-2345", via = via) }
        assertEquals(1, via.sockets)
    }

    @Test fun aProofIsNeverAskedForOutsideAHomeNetwork() {
        for (address in listOf("203.0.113.5", "100.101.1.2", "2001:db8::1")) {
            val via = OnlyVia(address)
            assertThrows(java.io.IOException::class.java) { PcLink.link("pc", 8195, CODE, 8095, "WXYZ-2345", via = via) }
            assertEquals(0, via.sockets)
        }
    }

    @Test fun aRefusalCarriesThePcsReason() = fakePc({ JSONObject().put("t", "error").put("message", "Wrong pairing code.") }) { port ->
        val e = assertThrows(PcLink.Refused::class.java) { PcLink.offer("127.0.0.1", port, CODE, "OFFER") }
        assertEquals("Wrong pairing code.", e.message)
    }

    // The same link is built in desktop/test/remote.test.js.
    @Test
    fun `reads the QR code the PC shows`() {
        val link = "win95pc://pair?host=192.168.1.20&port=8195&code=ABCDEFGHJKMNPQRS&name=My%20PC%20%26%20co"
        assertEquals(PcLink.Invite("My PC & co", "192.168.1.20", 8195, "ABCDEFGHJKMNPQRS"), PcLink.parseInvite(link))
    }

    @Test
    fun `ignores other QR codes, and addresses off the home network`() {
        assertNull(PcLink.parseInvite("https://windows-95.pages.dev/win95-launcher.apk"))
        assertNull(PcLink.parseInvite("win95pc://pair?host=203.0.113.5&port=8195&code=ABCDEFGHJKMNPQRS"))
        assertNull(PcLink.parseInvite("win95pc://pair?host=10.evil.example&port=8195&code=ABCDEFGHJKMNPQRS"))
        assertNull(PcLink.parseInvite("win95pc://pair?host=192.168.1.20&port=8195&code=SHORT"))
    }

    @Test
    fun `builds the wake-on-LAN magic packet`() {
        val packet = PcLink.magicPacket("AA:BB:CC:DD:EE:0F")!!
        assertEquals(102, packet.size)
        assertEquals(List(6) { -1 }, packet.take(6).map { it.toInt() })
        assertEquals(listOf(-86, -69, -52, -35, -18, 15), packet.takeLast(6).map { it.toInt() })
        assertNull(PcLink.magicPacket("AA:BB:CC:DD:EE"))
        assertNull(PcLink.magicPacket("not:a:mac:at:all:!!"))
    }
}
