package dev.mako.vita.code.testing

import android.security.keystore.KeyGenParameterSpec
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
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.KeyGenerator
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey

/** In-memory Android keystore for Home and Settings tests. Each Robolectric sandbox owns its keys. */
internal class SoftKeyStore private constructor() : Provider("AndroidKeyStore", 1.0, "keys in memory") {
    init {
        put("KeyStore.AndroidKeyStore", Store::class.java.name)
        put("KeyGenerator.AES", Secrets::class.java.name)
        put("KeyPairGenerator.EC", Pairs::class.java.name)
    }

    class Secrets : KeyGeneratorSpi() {
        private var alias = ""
        override fun engineInit(random: SecureRandom?) = Unit
        override fun engineInit(size: Int, random: SecureRandom?) = Unit
        override fun engineInit(spec: AlgorithmParameterSpec, random: SecureRandom?) {
            alias = (spec as KeyGenParameterSpec).keystoreAlias
        }
        override fun engineGenerateKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also { keys[alias] = it }
    }

    class Pairs : KeyPairGeneratorSpi() {
        private var alias = ""
        override fun initialize(size: Int, random: SecureRandom?) = Unit
        override fun initialize(spec: AlgorithmParameterSpec, random: SecureRandom?) {
            alias = (spec as KeyGenParameterSpec).keystoreAlias
        }
        override fun generateKeyPair(): KeyPair {
            val real = Security.getProviders("KeyPairGenerator.EC").first { it.name != "AndroidKeyStore" }
            return KeyPairGenerator.getInstance("EC", real).apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().also {
                keys[alias] = it.private
                publics[alias] = it.public
            }
        }
    }

    private class Holder(private val key: PublicKey) : Certificate("X.509") {
        override fun getPublicKey() = key
        override fun getEncoded(): ByteArray = key.encoded
        override fun verify(key: PublicKey) = Unit
        override fun verify(key: PublicKey, provider: String) = Unit
        override fun toString() = "key only"
    }

    class Store : KeyStoreSpi() {
        override fun engineGetKey(alias: String, password: CharArray?): Key? = keys[alias]
        override fun engineGetCertificate(alias: String): Certificate? = publics[alias]?.let(::Holder)
        override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null
        override fun engineGetCreationDate(alias: String) = Date()
        override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<out Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String, certificate: Certificate?) = Unit
        override fun engineDeleteEntry(alias: String) = Unit
        override fun engineAliases() = Collections.enumeration(keys.keys)
        override fun engineContainsAlias(alias: String) = keys.containsKey(alias)
        override fun engineSize() = keys.size
        override fun engineIsKeyEntry(alias: String) = keys.containsKey(alias)
        override fun engineIsCertificateEntry(alias: String) = false
        override fun engineGetCertificateAlias(certificate: Certificate?): String? = null
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
    }

    companion object {
        private val keys = ConcurrentHashMap<String, Key>()
        private val publics = ConcurrentHashMap<String, PublicKey>()

        fun install() = synchronized(Security::class.java) {
            // The JVM shares providers across sandboxes. A preceding SDK or graphics mode may
            // have installed a provider whose KeyGenParameterSpec is a different JVM class.
            val current = Security.getProvider("AndroidKeyStore")
            if (current is SoftKeyStore) return@synchronized
            if (current != null) {
                check(current.javaClass.name == SoftKeyStore::class.java.name)
                Security.removeProvider(current.name)
            }
            check(Security.addProvider(SoftKeyStore()) > 0)
        }
    }
}
