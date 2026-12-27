package dev.mako.vita.code.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dev.mako.vita.protocol.DpopKey
import dev.mako.vita.protocol.coordinates
import dev.mako.vita.protocol.derToRawSignature
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec

/**
 * This installation's proof key. The private half is made inside the Android Keystore and cannot
 * leave it, so a copied token is useless on any other device.
 */
class KeystoreDpopKey private constructor(private val key: PrivateKey, public: ECPublicKey) : DpopKey {
    private val point = public.coordinates()
    override val x get() = point.first
    override val y get() = point.second

    override fun sign(input: ByteArray): ByteArray = derToRawSignature(
        Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update(input)
            sign()
        },
    )

    companion object {
        private const val Alias = "vita.dpop"

        fun loadOrCreate(): KeystoreDpopKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!store.containsAlias(Alias)) {
                KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").run {
                    initialize(
                        KeyGenParameterSpec.Builder(Alias, KeyProperties.PURPOSE_SIGN)
                            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                            .setDigests(KeyProperties.DIGEST_SHA256)
                            .build(),
                    )
                    generateKeyPair()
                }
            }
            return KeystoreDpopKey(
                store.getKey(Alias, null) as PrivateKey,
                store.getCertificate(Alias).publicKey as ECPublicKey,
            )
        }
    }
}
