package dev.win95.launcher.remote

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/** The phone's key pair. The private half is made inside Android's keystore and can't be read out. */
object DeviceKey : Device {
    private const val ALIAS = "win95-device"

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun ensure(): KeyStore {
        val store = store()
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").run {
                initialize(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .build()
                )
                generateKeyPair()
            }
        }
        return store
    }

    override val publicKey: String
        get() = Base64.getEncoder().encodeToString(ensure().getCertificate(ALIAS).publicKey.encoded)

    override fun sign(data: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run {
        initSign(ensure().getKey(ALIAS, null) as PrivateKey)
        update(data)
        sign()
    }
}
