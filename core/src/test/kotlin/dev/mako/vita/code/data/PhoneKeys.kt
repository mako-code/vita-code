package dev.mako.vita.code.data

import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyPairGeneratorSpi
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.security.spec.ECGenParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.spec.SecretKeySpec

/** Takes the place of the phone's key store, which the JVM does not have: one key for files, one pair for proofs. */
internal object PhoneKeys : Provider("AndroidKeyStore", 1.0, "for tests") {
    private fun readResolve(): Any = PhoneKeys

    // Security is process-wide. A provider from another Robolectric sandbox would
    // keep reading that sandbox's trouble and replaced flags, even after teardown.
    fun install() = synchronized(Security::class.java) {
        val current = Security.getProvider(name)
        if (current === this) return@synchronized
        if (current != null) {
            check(current.javaClass.name == javaClass.name)
            Security.removeProvider(name)
        }
        check(Security.addProvider(this) > 0)
    }

    private val secret = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val other = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")

    /** What the key store does before it hands out the key for files. One that throws is a key store that does not answer. */
    @Volatile var trouble: (() -> Unit)? = null

    /** Android gave up the key for files, and the app got a new one. */
    @Volatile var replaced = false
    private val pair: KeyPair by lazy { KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair() }

    init {
        put("KeyStore.AndroidKeyStore", Keys::class.java.name)
        put("KeyPairGenerator.EC", Pairs::class.java.name)
    }

    class Pairs : KeyPairGeneratorSpi() {
        override fun initialize(size: Int, random: SecureRandom?) = Unit
        override fun initialize(spec: AlgorithmParameterSpec?, random: SecureRandom?) = Unit
        override fun generateKeyPair(): KeyPair = pair
    }

    class Keys : KeyStoreSpi() {
        private fun proof(alias: String?) = alias.orEmpty().contains("dpop")
        override fun engineGetKey(alias: String?, password: CharArray?): Key = if (proof(alias)) pair.private else {
            trouble?.invoke()
            if (replaced) other else secret
        }
        override fun engineGetCertificate(alias: String?): Certificate? = if (proof(alias)) Holder(pair.public) else null
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        override fun engineGetCertificateChain(alias: String?): Array<Certificate> = emptyArray()
        override fun engineGetCreationDate(alias: String?): Date = Date(0)
        override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit
        override fun engineDeleteEntry(alias: String?) = Unit
        override fun engineAliases(): Enumeration<String> = Collections.emptyEnumeration()
        override fun engineContainsAlias(alias: String?) = true
        override fun engineSize() = 2
        override fun engineIsKeyEntry(alias: String?) = true
        override fun engineIsCertificateEntry(alias: String?) = false
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
    }

    /** Only carries the public key. */
    private class Holder(private val key: PublicKey) : Certificate("X.509") {
        override fun getEncoded() = ByteArray(0)
        override fun verify(key: PublicKey?) = Unit
        override fun verify(key: PublicKey?, provider: String?) = Unit
        override fun toString() = "test"
        override fun getPublicKey() = key
    }
}
