package dev.win95.launcher.remote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec

class AnywhereTest {
    @Test fun signaturesConvertBothWays() {
        val keys = KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }
        // Many, so that numbers with leading zeros and high bits both come up.
        repeat(300) { n ->
            val data = "message $n".toByteArray()
            val der = Signature.getInstance("SHA256withECDSA").run {
                initSign(keys.private)
                update(data)
                sign()
            }
            val raw = Anywhere.derToRaw(der)
            assertEquals(64, raw.size)
            val back = Anywhere.rawToDer(raw)
            assertArrayEquals(der, back)
        }
    }

    @Test(expected = IllegalArgumentException::class) fun theServiceMustBeHttps() {
        Anywhere("http://example.com", "AAAA", object : Device {
            override val publicKey = "AAAA"
            override fun sign(data: ByteArray) = data
        })
    }
}
