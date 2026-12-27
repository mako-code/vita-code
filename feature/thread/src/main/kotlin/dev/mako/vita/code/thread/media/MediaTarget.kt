package dev.mako.vita.code.thread

import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdImageSource
import dev.mako.vita.protocol.MdMediaKind
import dev.mako.vita.protocol.classifyImage
import dev.mako.vita.protocol.mediaMimeTypeFromExtension
import java.io.File
import java.net.URLDecoder
import java.util.Base64
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A file to show, save or share, wherever it is: on the machine, on the web or on this phone. */
internal data class MediaTarget(
    val name: String,
    val mimeType: String,
    val asset: AssetRef? = null,
    val url: String? = null,
    val file: File? = null,
    /** Where it is on the machine, when it is a file there. */
    val path: String? = null,
    val disposition: String? = null,
) {
    /** Names the file in caches. A picture inside its own address can be megabytes long, so that is only fingerprinted. */
    val key: String = asset?.toString() ?: file?.path ?: url.orEmpty().let { if (it.length > 2_048) "${it.take(32)}:${it.length}:${it.hashCode()}" else it }
}

private val SoundTypes = mapOf(
    "mp3" to "audio/mpeg", "wav" to "audio/wav", "ogg" to "audio/ogg", "oga" to "audio/ogg", "flac" to "audio/flac", "aac" to "audio/aac",
    "m4a" to "audio/mp4", "opus" to "audio/ogg", "aiff" to "audio/aiff", "weba" to "audio/webm",
)

internal fun mimeTypeOf(name: String, kind: MdMediaKind = MdMediaKind.Image): String {
    val extension = name.substringAfterLast('.', "").lowercase()
    return mediaMimeTypeFromExtension(".$extension") ?: SoundTypes[extension] ?: when (kind) {
        MdMediaKind.Image -> "image/png"
        MdMediaKind.Video -> "video/mp4"
        MdMediaKind.Audio -> "audio/mpeg"
    }
}

private val PathPosition = Regex(":[0-9]+(?::[0-9]+|-[0-9]+)?$")
private val DataType = Regex("^data:([^;,]*)", RegexOption.IGNORE_CASE)

private fun lastName(path: String): String = path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')

/** What a picture, video or sound in a text stands for. Null when this app may not load it. */
internal fun mediaTarget(media: MdBlock.Media, environmentId: String, threadId: String, workspace: String?): MediaTarget? {
    val fallback = media.alt.ifBlank { null } ?: when (media.kind) {
        MdMediaKind.Image -> say(R.string.thread_image)
        MdMediaKind.Video -> say(R.string.thread_video_2)
        MdMediaKind.Audio -> say(R.string.thread_sound)
    }
    return when (val source = classifyImage(media.url, workspace)) {
        is MdImageSource.Direct -> {
            val data = DataType.find(source.url)
            if (data != null) return MediaTarget(fallback, data.groupValues[1].lowercase().ifEmpty { mimeTypeOf("", media.kind) }, url = plainSvg(source.url))
            val path = source.url.substringBefore('#').substringBefore('?').substringAfter("://").substringAfter('/', "")
            val name = lastName(runCatching { URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrDefault(path)).ifEmpty { fallback }
            MediaTarget(name, mimeTypeOf(name, media.kind), url = source.url)
        }
        is MdImageSource.HostFile -> {
            val path = source.path.replace(PathPosition, "")
            val name = lastName(path).ifEmpty { fallback }
            MediaTarget(name, mimeTypeOf(name, media.kind), asset = AssetRef(environmentId, mediaFile(threadId, path, source.relative)), path = path)
        }
        MdImageSource.Blocked -> null
    }
}

/** A file of the machine. One written relative to the workspace can only mean this machine's. */
internal fun mediaFile(threadId: String, path: String, relative: Boolean): JsonObject = buildJsonObject {
    put("_tag", "media-file")
    put("threadId", threadId)
    put("path", path)
    if (relative) put("hostOnly", true)
}

private val InlineSvg = Regex("^data:image/svg\\+xml(?=[;,])[^,]*,", RegexOption.IGNORE_CASE)

/** The image loader reads data addresses in base64 only, and drawings are often written as text. */
internal fun plainSvg(url: String): String {
    val head = InlineSvg.find(url)?.value ?: return url
    if (head.dropLast(1).trimEnd().endsWith(";base64", ignoreCase = true)) return url
    return "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(percentBytes(url.substring(head.length)))
}

private val HexPair = Regex("[0-9a-fA-F]{2}")

/** Decodes what is escaped and keeps a stray percent sign, as browsers do. */
internal fun percentBytes(text: String): ByteArray {
    val out = java.io.ByteArrayOutputStream(text.length)
    var index = 0
    while (index < text.length) {
        val code = if (text[index] == '%' && index + 2 < text.length) text.substring(index + 1, index + 3).takeIf(HexPair::matches)?.toInt(16) else null
        if (code != null) {
            out.write(code)
            index += 3
        } else {
            val end = index + Character.charCount(text.codePointAt(index))
            out.write(text.substring(index, end).toByteArray())
            index = end
        }
    }
    return out.toByteArray()
}

internal fun attachmentRef(environmentId: String, id: String, name: String, mimeType: String): AssetRef = AssetRef(
    environmentId,
    JsonObject(
        mapOf(
            "_tag" to JsonPrimitive("attachment"),
            "attachmentId" to JsonPrimitive(id),
            "fileName" to JsonPrimitive(name.take(255)),
            "mimeType" to JsonPrimitive(mimeType.take(100)),
            "disposition" to JsonPrimitive("inline"),
        ),
    ),
)

internal fun outputImageRef(environmentId: String, threadId: String, itemId: String, index: Int): AssetRef = AssetRef(environmentId, buildJsonObject {
    put("_tag", "tool-output-image")
    put("threadId", threadId)
    put("itemId", itemId)
    put("index", index)
})
