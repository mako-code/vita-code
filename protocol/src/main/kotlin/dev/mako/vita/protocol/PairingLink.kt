package dev.mako.vita.protocol

import java.net.URI
import java.net.URLDecoder
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Where a pairing link points and the one-time code it carries. */
data class PairingTarget(val httpBaseUrl: HttpUrl, val code: String)

class PairingLinkException(val reason: Reason) : Exception(reason.name) {
    enum class Reason { MissingAddress, InvalidAddress, MissingCode }
}

private val appLinkScheme = Regex("^(t3code|t3nitro|vitacode)(-[a-z]+)?$")

/**
 * Reads what a QR code, a pasted link or a typed address can hold: a server URL with `#token=`,
 * a hosted link that names the server in `host`, or an app link that wraps either in `pairingUrl`.
 */
fun parsePairingLink(input: String): PairingTarget {
    val text = unwrapAppLink(input.trim())
    if (text.isEmpty()) throw PairingLinkException(PairingLinkException.Reason.MissingAddress)
    val url = httpUrl(text)
    val code = url.param("token") ?: throw PairingLinkException(PairingLinkException.Reason.MissingCode)
    val host = url.queryParameter("host")?.trim().orEmpty()
    return PairingTarget(if (host.isEmpty()) url.origin() else httpUrl(host).origin(), code)
}

/** Joins an address typed by hand with a separately typed code. */
fun pairingTarget(address: String, code: String): PairingTarget {
    if (address.isBlank()) throw PairingLinkException(PairingLinkException.Reason.MissingAddress)
    if (code.isBlank()) throw PairingLinkException(PairingLinkException.Reason.MissingCode)
    return PairingTarget(httpUrl(address.trim()).origin(), code.trim())
}

/** The address a typed text names so far, to say how it will be reached before anything connects. */
fun pairingAddress(typed: String): HttpUrl? = runCatching { httpUrl(unwrapAppLink(typed.trim()).ifEmpty { return null }).origin() }.getOrNull()

private fun unwrapAppLink(text: String): String {
    val uri = runCatching { URI(text) }.getOrNull() ?: return text
    if (uri.scheme?.lowercase()?.matches(appLinkScheme) != true) return text
    return uri.rawQuery.orEmpty().split('&')
        .firstOrNull { it.startsWith("pairingUrl=") }
        ?.substringAfter('=')
        ?.let { URLDecoder.decode(it, "UTF-8").trim() }
        .orEmpty()
}

/** Plain numbers mean a machine on the local network, which rarely has a certificate. */
private fun httpUrl(text: String): HttpUrl {
    val trimmed = text.trimStart('/')
    val absolute = when {
        "://" !in trimmed -> (if (isIpLiteral(trimmed)) "http://" else "https://") + trimmed
        trimmed.startsWith("ws://", ignoreCase = true) -> "http" + trimmed.substring(2)
        trimmed.startsWith("wss://", ignoreCase = true) -> "https" + trimmed.substring(3)
        else -> trimmed
    }
    return absolute.toHttpUrlOrNull() ?: throw PairingLinkException(PairingLinkException.Reason.InvalidAddress)
}

private fun isIpLiteral(address: String): Boolean {
    val host = "http://$address".toHttpUrlOrNull()?.host ?: return false
    return ':' in host || Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(host)
}

private fun HttpUrl.param(name: String): String? {
    val inFragment = encodedFragment.orEmpty().split('&')
        .firstOrNull { it.startsWith("$name=") }
        ?.let { URLDecoder.decode(it.substringAfter('='), "UTF-8").trim() }
    return inFragment?.takeIf { it.isNotEmpty() } ?: queryParameter(name)?.trim()?.takeIf { it.isNotEmpty() }
}

fun HttpUrl.origin(): HttpUrl = newBuilder().encodedPath("/").query(null).fragment(null).build()
