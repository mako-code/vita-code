package dev.mako.vita.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class SpeechFormat(internal val flag: Int) { Float32(0), Pcm16(Int.MIN_VALUE), M4a(0x4000_0000) }

const val SpeechOptions =
    """{"speechLanguage":"auto","speechTranslateToEnglish":false,"speechCustomWords":[],"speechRemoveFillerWords":true,"speechSilenceFiltering":true}"""

/** The options' length with the format in its top bits, the options, then the sound. */
fun speechRequest(audio: ByteArray, format: SpeechFormat): ByteArray {
    val options = SpeechOptions.toByteArray()
    return ByteBuffer.allocate(4 + options.size + audio.size).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(options.size or format.flag).put(options).put(audio).array()
}

/** Older machines read only 32-bit floats. */
fun widenPcm16(bytes: ByteArray): ByteArray {
    val samples = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val wide = ByteBuffer.allocate(bytes.size / 2 * 4).order(ByteOrder.LITTLE_ENDIAN)
    repeat(bytes.size / 2) { wide.putFloat(samples.short / 32768f) }
    return wide.array()
}

data class Dictated(val text: String, val caret: Int)

private val spaceless = setOf("zh", "ja", "th", "lo", "km", "my", "cmn", "yue")

/**
 * Puts a transcript where the caret was when recording began. What was typed meanwhile stays, and
 * selecting everything before speaking never erases the draft.
 */
fun insertTranscript(before: String, start: Int, end: Int, now: String, transcript: String, language: String): Dictated? {
    val spoken = transcript.trim()
    if (spoken.isEmpty()) return null
    val same = before == now
    val all = before.isNotEmpty() && start == 0 && end == before.length
    var from = start
    var to = end
    if (!same || all) {
        // Everything after the caret is what still sits at the end, however the text before it changed.
        val tail = before.substring(end)
        to = when {
            same -> end
            now.startsWith(before.take(end)) && !now.endsWith(tail) -> end
            now.endsWith(tail) -> now.length - tail.length
            else -> now.length
        }
        from = to
    }
    var insert = spoken
    if (from == to && language.substringBefore('-').lowercase() !in spaceless) {
        val left = now.getOrNull(from - 1)
        val right = now.getOrNull(to)
        if (left != null && !left.isWhitespace() && left !in "([{\"'“‘«¿¡/-") insert = " $insert"
        if (right != null && (right.isLetterOrDigit() || right in "([{\"'“‘«")) insert = "$insert "
    }
    return Dictated(now.replaceRange(from, to, insert), from + insert.trimEnd().length)
}
