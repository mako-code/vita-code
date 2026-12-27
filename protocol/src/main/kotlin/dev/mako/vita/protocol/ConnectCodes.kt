package dev.mako.vita.protocol

import java.security.MessageDigest
import java.util.Base64

private const val PairingAlphabet = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
private const val Base64UrlAlphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

// Crockford base32: no I, L, O or U.
private const val HostAlphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

/** The code a waiting device and the machine both show, read from the device key's thumbprint. */
fun deviceVerificationCode(thumbprint: String): String {
    val code = thumbprint.take(8).map { PairingAlphabet[Base64UrlAlphabet.indexOf(it).coerceAtLeast(0) % PairingAlphabet.length] }.joinToString("")
    return "${code.take(4)}-${code.drop(4)}"
}

/**
 * The code a machine that asks to join shows in its terminal. Worked out here so the relay cannot
 * choose it. Null when the key does not match the thumbprint an approval would send.
 */
fun hostRequestCode(requestId: String, publicKeyPem: String, thumbprint: String): String? {
    if (keyThumbprint(publicKeyPem) != thumbprint) return null
    return hostCode(requestId, thumbprint)
}

internal fun hostCode(requestId: String, thumbprint: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest("t3-host-request-code-v1:$requestId:$thumbprint".toByteArray())
    var bits = 0L
    for (index in 0 until 5) bits = (bits shl 8) or (digest[index].toLong() and 0xff)
    val code = (35 downTo 0 step 5).map { HostAlphabet[((bits shr it) and 31).toInt()] }.joinToString("")
    return "${code.take(4)}-${code.drop(4)}"
}

private fun keyThumbprint(pem: String): String? {
    val body = pem.replace("\\n", "\n").replace(Regex("-----(BEGIN|END) PUBLIC KEY-----"), "").replace(Regex("\\s+"), "")
    if (body.isEmpty()) return null
    val der = runCatching { Base64.getDecoder().decode(body) }.getOrNull() ?: return null
    return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(der))
}
