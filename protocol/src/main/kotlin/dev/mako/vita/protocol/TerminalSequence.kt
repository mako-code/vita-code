package dev.mako.vita.protocol

/**
 * Where a terminal's parser stands when output was cut inside a control sequence. The server sends
 * this number with a trimmed history, so its values and layout are part of the wire format: the low
 * three bits are the mode, and the bits above hold a high surrogate until its other half arrives.
 */
object TerminalSequence {
    const val Ground = 0
    private const val Escape = 1
    private const val EscapeIntermediate = 2
    private const val Csi = 3
    private const val Dcs = 4
    private const val SosPmApc = 5
    private const val Osc = 6
    private const val Esc = '\u001b'

    data class Rest(val state: Int, val data: String)

    private class Scan(val state: Int, val end: Int, val control: String, val replacements: Int)

    private fun next(state: Int, char: Char, onC1: ((byte: Int, remaining: Int) -> Unit)? = null): Int {
        val unit = char.code
        if (unit == 0x1b) return Escape
        if (state == Ground || unit == 0x18 || unit == 0x1a) return Ground
        var mode = state and 7
        if (unit < 0x80) {
            return when (mode) {
                Escape -> when {
                    unit < 0x20 || unit == 0x7f -> mode
                    unit < 0x30 -> EscapeIntermediate
                    unit == 0x5b -> Csi
                    unit == 0x5d -> Osc
                    unit == 0x50 -> Dcs
                    unit == 0x58 || unit == 0x5e || unit == 0x5f -> SosPmApc
                    else -> Ground
                }
                EscapeIntermediate -> if (unit >= 0x30 && unit != 0x7f) Ground else mode
                Csi -> if (unit >= 0x40 && unit != 0x7f) Ground else mode
                Osc -> if (unit == 0x07) Ground else mode
                else -> mode
            }
        }
        if (mode == Osc) return mode
        if (char.isHighSurrogate()) return mode or (unit shl 3)
        var codePoint = unit
        if (char.isLowSurrogate()) {
            if (state < 8) return mode
            codePoint = 0x10000 + (((state shr 3) - 0xd800) shl 10) + (unit - 0xdc00)
        }
        // Outside ground and OSC the parser reads UTF-8 a byte at a time, so a continuation byte in
        // 0x80-0x9F acts as a C1 control: most end the sequence, five start another.
        var shift = if (codePoint > 0xffff) 12 else if (codePoint > 0x7ff) 6 else 0
        while (shift >= 0) {
            val byte = 0x80 or ((codePoint shr shift) and 0x3f)
            when {
                byte >= 0xa0 -> Unit
                byte == 0x9d -> return Osc
                byte == 0x90 -> mode = Dcs
                byte == 0x9b -> mode = Csi
                byte == 0x98 || byte >= 0x9e -> mode = SosPmApc
                else -> {
                    onC1?.invoke(byte, shift / 6)
                    return Ground
                }
            }
            shift -= 6
        }
        return mode
    }

    /** The state after [text], for a parser that entered it in [state]. */
    fun after(state: Int, text: String, start: Int = 0, end: Int = text.length): Int {
        if (end <= start) return state
        var now = state
        var from = start
        // An escape leads to the same state from everywhere, so only what follows the last one matters.
        val escape = text.lastIndexOf(Esc, end - 1)
        if (escape >= start) {
            now = Escape
            from = escape + 1
        }
        while (from < end && now != Ground) now = next(now, text[from++])
        return now
    }

    private fun scan(from: Int, data: String, limit: Int): Scan {
        var control = ""
        var replacements = 0
        val executed = StringBuilder()
        var state = from
        var end = 0
        while (state != Ground && end < limit) {
            val char = data[end]
            // Inside a CSI the low controls run as they arrive, so dropping the CSI keeps them.
            if ((state and 7) == Csi && char.code < 0x10) executed.append(char)
            state = next(state, char) { byte, remaining ->
                if (byte == 0x84 || byte == 0x85 || byte == 0x88 || byte == 0x8d) control = "$Esc${(byte - 0x40).toChar()}"
                replacements = remaining
            }
            end++
        }
        return Scan(state, end, executed.toString() + control, replacements)
    }

    /** Drops the rest of a sequence whose start was trimmed away, and keeps any sequence that begins after it. */
    fun skipContinuation(state: Int, data: String): Rest {
        if (data.isEmpty() || state == Ground) return Rest(state, data)
        if (state == Escape) return Rest(Ground, if (data[0] == '\\') data.substring(1) else "$Esc$data")
        val escape = data.indexOf(Esc)
        val scan = scan(state, data, if (escape < 0) data.length else escape)
        if (scan.state == Ground || scan.end == data.length) {
            return Rest(scan.state, scan.control + "\ufffd".repeat(scan.replacements) + data.substring(scan.end))
        }
        // A last escape is held until it is clear whether it starts something new or ends this.
        if (scan.end + 1 == data.length) return Rest(Escape, scan.control)
        return Rest(Ground, scan.control + data.substring(if (data[scan.end + 1] == '\\') scan.end + 2 else scan.end))
    }

    /** The last [maxBytes] of UTF-8, starting on a whole character and outside any sequence the cut went through. */
    fun retained(history: String, maxBytes: Int): String {
        if (maxBytes <= 0) return ""
        val suffix = if (history.length > maxBytes + 1) history.substring(history.length - maxBytes - 1) else history
        val encoded = suffix.toByteArray()
        if (suffix.length == history.length && encoded.size <= maxBytes) return history
        var start = (encoded.size - maxBytes).coerceAtLeast(0)
        while (start < encoded.size && (encoded[start].toInt() and 0xc0) == 0x80) start++
        val kept = String(encoded, start, encoded.size - start)
        val state = after(Ground, history, 0, history.length - kept.length)
        if (state == Ground) return kept
        val escape = kept.indexOf(Esc)
        val scan = scan(state, kept, if (escape < 0) kept.length else escape)
        val ends = scan.state != Ground && kept.getOrNull(scan.end + 1) == '\\'
        val tail = kept.substring((if (ends) scan.end + 2 else scan.end).coerceAtMost(kept.length))
        if (scan.replacements == 0) return scan.control + tail
        val room = maxBytes - tail.toByteArray().size - scan.control.length
        return scan.control + "\ufffd".repeat(minOf(scan.replacements, room / 3)) + tail
    }

    /** [retained], with the state of a sequence that began in the part left out and has not ended. */
    fun retain(history: String, maxBytes: Int): Rest {
        val kept = retained(history, maxBytes)
        val start = history.lastIndexOf(Esc)
        if (start < 0 || Esc in kept) return Rest(Ground, kept)
        return Rest(after(Ground, history, start), kept)
    }
}
