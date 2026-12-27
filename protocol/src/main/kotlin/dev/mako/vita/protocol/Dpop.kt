package dev.mako.vita.protocol

import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl

private val base64Url = Base64.getUrlEncoder().withoutPadding()

internal fun ByteArray.toBase64Url(): String = base64Url.encodeToString(this)

private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

/** A P-256 key that can sign, whose private half may live in secure hardware. */
interface DpopKey {
    val x: String
    val y: String

    /** ES256 over [input] as the raw 64-byte `r‖s` pair. */
    fun sign(input: ByteArray): ByteArray
}

/** RFC 7638 thumbprint: the required members in lexicographic order. */
fun DpopKey.thumbprint(): String =
    sha256("""{"crv":"P-256","kty":"EC","x":"$x","y":"$y"}""".toByteArray()).toBase64Url()

/** RFC 9449 proof for one request. [accessToken] is hashed in when the request carries one. */
fun DpopKey.proof(
    method: String,
    url: String,
    accessToken: String? = null,
    nowSeconds: Long = System.currentTimeMillis() / 1000,
    id: String = UUID.randomUUID().toString(),
): String {
    val header = buildJsonObject {
        put("typ", "dpop+jwt")
        put("alg", "ES256")
        put("jwk", buildJsonObject {
            put("kty", "EC")
            put("crv", "P-256")
            put("x", x)
            put("y", y)
        })
    }
    val payload = buildJsonObject {
        put("htm", method.uppercase())
        put("htu", dpopHtu(url))
        put("jti", id)
        put("iat", JsonPrimitive(nowSeconds))
        if (accessToken != null) put("ath", sha256(accessToken.toByteArray()).toBase64Url())
    }
    val input = "${header.toString().toByteArray().toBase64Url()}.${payload.toString().toByteArray().toBase64Url()}"
    return "$input.${sign(input.toByteArray()).toBase64Url()}"
}

/** The URL a proof names: no query, no fragment, and the default port left out as WHATWG URLs do. */
fun dpopHtu(url: String): String {
    // Use the same host and encoded path as the request. URI.host can be null for
    // a valid LAN address such as dev_box, even after pairing has accepted it.
    val scheme = url.substringBefore(':').lowercase()
    val target = when (scheme) {
        "ws" -> "http:" + url.substringAfter(':')
        "wss" -> "https:" + url.substringAfter(':')
        else -> url
    }.toHttpUrl()
    val host = if (':' in target.host) "[${target.host}]" else target.host
    val port = if (target.port == (if (target.isHttps) 443 else 80)) "" else ":${target.port}"
    return "$scheme://$host$port${target.encodedPath}"
}

fun ECPublicKey.coordinates(): Pair<String, String> =
    w.affineX.toFixed32().toBase64Url() to w.affineY.toFixed32().toBase64Url()

private fun BigInteger.toFixed32(): ByteArray {
    val raw = toByteArray()
    val out = ByteArray(32)
    val from = maxOf(0, raw.size - 32)
    raw.copyInto(out, 32 - (raw.size - from), from)
    return out
}

/** JCA signs in ASN.1 DER. JOSE wants the two integers side by side. */
fun derToRawSignature(der: ByteArray): ByteArray {
    require(der.size > 8 && der[0] == 0x30.toByte()) { "Not a DER signature" }
    var at = if (der[1].toInt() and 0x80 != 0) 2 + (der[1].toInt() and 0x7f) else 2
    val out = ByteArray(64)
    for (part in 0..1) {
        require(der[at] == 0x02.toByte()) { "Not a DER integer" }
        val length = der[at + 1].toInt()
        BigInteger(der.copyOfRange(at + 2, at + 2 + length)).toFixed32().copyInto(out, part * 32)
        at += 2 + length
    }
    return out
}

/** A key held in memory, for tests and tools. The app keeps its key in the Android Keystore. */
class SoftwareDpopKey private constructor(
    private val privateKey: PrivateKey,
    override val x: String,
    override val y: String,
) : DpopKey {
    override fun sign(input: ByteArray): ByteArray =
        derToRawSignature(Signature.getInstance("SHA256withECDSA").run {
            initSign(privateKey)
            update(input)
            sign()
        })

    companion object {
        fun generate(): SoftwareDpopKey {
            val pair = KeyPairGenerator.getInstance("EC").run {
                initialize(ECGenParameterSpec("secp256r1"))
                generateKeyPair()
            }
            val (x, y) = (pair.public as ECPublicKey).coordinates()
            return SoftwareDpopKey(pair.private, x, y)
        }
    }
}
