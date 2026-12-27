package dev.mako.vita.code.push

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What the relay has to know to wake this phone, and all it ever learns from it. */
data class Place(
    /** This phone's name at Firebase. */
    val installation: String,
    /** Base64 of what the computer signs with. */
    val secret: String,
    /** The phone's own name for the computer, which nobody else can read anything from. */
    val word: String,
    /** Whether it may wake a phone that sleeps. */
    val urgent: Boolean,
    /** When the relay takes nothing for this address any more, in milliseconds since 1970. */
    val until: Long,
    /** The relay's, which lets nobody in without it. */
    val password: String = "",
)

private const val Version: Byte = 1
private const val PointBytes = 65

/** The longest password a relay takes. */
const val LongestPassword = 64

/** Its name in the text and each sign of it, which may need two. */
private const val PasswordRoom = 32 + 2 * LongestPassword
private val info = "vita-push-v1".toByteArray()

/**
 * The address a computer sends its news to: [place] sealed so that only the relay with [relayKey] can open it. The
 * relay therefore keeps no list of phones. `relay/src/seal.js` is the other half, and a change here is one there.
 */
fun pushAddress(relay: String, relayKey: ByteArray, place: Place, oneTime: KeyPair = newPair()): String {
    fun text(password: String) = buildJsonObject {
        put("fid", place.installation)
        put("secret", place.secret)
        put("word", place.word)
        put("urgent", place.urgent)
        put("until", place.until)
        if (password.isNotEmpty()) put("password", password)
    }.toString()
    // As long with any password as with none, since everybody on the way sees how long the address is.
    val text = text(place.password).padEnd(text("").length + PasswordRoom).toByteArray()
    val sender = (oneTime.public as ECPublicKey).point()
    val shared = KeyAgreement.getInstance("ECDH").run {
        init(oneTime.private)
        doPhase(relayKey.publicKey(), true)
        generateSecret()
    }
    // Every address has a key of its own, so a nonce made with it is used once.
    val bits = hkdf(shared, sender + relayKey, 44)
    val sealed = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(bits, 0, 32, "AES"), GCMParameterSpec(128, bits, 32, 12))
        updateAAD(byteArrayOf(Version))
        doFinal(text)
    }
    return "${relay.trimEnd('/')}/v1/" + Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(Version) + sender + sealed)
}

/** The relay's public key as it says it, or null when it is none. */
fun relayKey(text: String): ByteArray? =
    runCatching { Base64.getUrlDecoder().decode(text) }.getOrNull()?.takeIf { it.size == PointBytes && it[0] == 4.toByte() && it.isOnCurve() }

/** Anybody can put up a relay, and Android ends the app over a point that lies beside the curve. */
private fun ByteArray.isOnCurve(): Boolean {
    val curve = p256().curve
    val p = (curve.field as ECFieldFp).p
    val (x, y) = BigInteger(1, copyOfRange(1, 33)) to BigInteger(1, copyOfRange(33, 65))
    return x < p && y < p && (y * y).mod(p) == (x * x * x + curve.a * x + curve.b).mod(p)
}

private fun p256(): ECParameterSpec = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)

private fun newPair(): KeyPair = KeyPairGenerator.getInstance("EC").run {
    initialize(ECGenParameterSpec("secp256r1"))
    generateKeyPair()
}

private fun hkdf(secret: ByteArray, salt: ByteArray, size: Int): ByteArray {
    fun mac(key: ByteArray, vararg parts: ByteArray) = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach(::update)
        doFinal()
    }
    val key = mac(salt, secret)
    var block = ByteArray(0)
    var out = ByteArray(0)
    var count: Byte = 1
    while (out.size < size) {
        block = mac(key, block, info, byteArrayOf(count++))
        out += block
    }
    return out.copyOf(size)
}

private fun ECPublicKey.point(): ByteArray = byteArrayOf(4) + w.affineX.fixed() + w.affineY.fixed()

private fun BigInteger.fixed(): ByteArray =
    toByteArray().let { raw -> if (raw.size >= 32) raw.copyOfRange(raw.size - 32, raw.size) else ByteArray(32 - raw.size) + raw }

private fun ByteArray.publicKey() = KeyFactory.getInstance("EC").generatePublic(
    ECPublicKeySpec(
        ECPoint(BigInteger(1, copyOfRange(1, 33)), BigInteger(1, copyOfRange(33, 65))),
        p256(),
    ),
)
