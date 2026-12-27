package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// T3 returns at most 24 KiB per image. Accept only inline icons. Even a well-formed remote
// address here would tell its owner which phones open a particular chat.
private const val MaxIconBase64 = 32 * 1024
private const val MaxLogos = 16
private val media = setOf("png", "jpeg", "webp", "svg+xml", "gif", "ico", "x-icon", "vnd.microsoft.icon")

fun mcpServerIcon(value: JsonElement?): String? {
    val raw = value.str() ?: return null
    if (raw.length > MaxIconBase64 + 48 || !raw.startsWith("data:image/")) return null
    val comma = raw.indexOf(',')
    if (comma !in 19..47 || !raw.regionMatches(comma - 7, ";base64", 0, 7)) return null
    if (raw.substring(11, comma - 7) !in media) return null
    val size = raw.length - comma - 1
    if (size !in 4..MaxIconBase64 || size % 4 != 0) return null
    return raw
}

/** Limit retained image data for a feed, even when the host has many unrelated tools. */
fun mcpServerIcons(answer: JsonObject, configured: Set<String>): Map<String, String> {
    val icons = answer["icons"].obj() ?: return emptyMap()
    return buildMap {
        for ((name, value) in icons) {
            if (size >= MaxLogos) break
            if (name.length !in 1..160 || name !in configured) continue
            put(name.lowercase(), mcpServerIcon(value) ?: continue)
        }
    }
}
