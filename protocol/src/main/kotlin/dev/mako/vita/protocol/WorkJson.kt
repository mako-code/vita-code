package dev.mako.vita.protocol

import java.math.BigDecimal
import kotlin.math.abs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val MaxSafeInteger = 9_007_199_254_740_991L
private const val MaxJsonDepth = 400

/** The field, or null when it is missing or null on the wire. */
internal fun JsonObject.present(key: String): JsonElement? = this[key]?.takeIf { it !is JsonNull }

/** A JSON number. [long] would also accept a string that holds digits. */
internal fun JsonElement?.number(): Double? =
    (this as? JsonPrimitive)?.takeIf { !it.isString && it !is JsonNull }?.content?.toDoubleOrNull()?.takeIf { it.isFinite() }

/** A JSON number that is a whole number JavaScript can hold exactly. */
internal fun JsonElement?.safeInteger(): Long? =
    number()?.takeIf { it == Math.rint(it) && abs(it) <= MaxSafeInteger }?.toLong()

internal fun isSafeInteger(value: Long): Boolean = value in -MaxSafeInteger..MaxSafeInteger

/** The document in [text], or null when it is not JSON. Unlike the wire decoder this accepts nothing else. */
internal fun parseWorkJson(text: String): JsonElement? = WorkJsonParser(text).document()

/**
 * A strict JSON parser. [lossy] is set when showing the parsed value instead of the text would drop
 * a repeated key, move a key or change a number.
 */
internal class WorkJsonParser(private val text: String) {
    var lossy = false
        private set
    private var at = 0
    private var depth = 0

    fun document(): JsonElement? {
        val value = value() ?: return null
        skipSpace()
        return value.takeIf { at == text.length }
    }

    private fun skipSpace() {
        while (at < text.length && (text[at] == ' ' || text[at] == '\n' || text[at] == '\r' || text[at] == '\t')) at++
    }

    private fun take(char: Char): Boolean {
        skipSpace()
        if (text.getOrNull(at) != char) return false
        at++
        return true
    }

    private fun value(): JsonElement? {
        skipSpace()
        return when (text.getOrNull(at)) {
            '{' -> nested(::readObject)
            '[' -> nested(::readArray)
            '"' -> string()?.let(::JsonPrimitive)
            't' -> word("true", JsonPrimitive(true))
            'f' -> word("false", JsonPrimitive(false))
            'n' -> word("null", JsonNull)
            else -> readNumber()
        }
    }

    private fun nested(read: () -> JsonElement?): JsonElement? {
        if (++depth > MaxJsonDepth) return null
        at++
        return read().also { depth-- }
    }

    private fun word(word: String, value: JsonElement): JsonElement? {
        if (!text.startsWith(word, at)) return null
        at += word.length
        return value
    }

    private fun readObject(): JsonElement? {
        val fields = LinkedHashMap<String, JsonElement>()
        if (take('}')) return JsonObject(fields)
        var lastIndex = -1L
        do {
            skipSpace()
            if (text.getOrNull(at) != '"') return null
            val key = string() ?: return null
            if (!take(':')) return null
            val value = value() ?: return null
            // JavaScript moves keys that look like array indexes to the front, in ascending order.
            val index = arrayIndex(key)
            if (index < lastIndex) lossy = true
            lastIndex = index
            if (fields.put(key, value) != null) lossy = true
        } while (take(','))
        return if (take('}')) JsonObject(fields) else null
    }

    private fun arrayIndex(key: String): Long {
        val plain = key.length in 1..10 && key.all { it in '0'..'9' } && (key.length == 1 || key[0] != '0')
        return if (plain) key.toLong().takeIf { it < 4_294_967_295L } ?: Long.MAX_VALUE else Long.MAX_VALUE
    }

    private fun readArray(): JsonElement? {
        val entries = ArrayList<JsonElement>()
        if (take(']')) return JsonArray(entries)
        do entries += value() ?: return null while (take(','))
        return if (take(']')) JsonArray(entries) else null
    }

    private fun string(): String? {
        val start = ++at
        while (at < text.length) {
            val char = text[at]
            if (char == '"') return text.substring(start, at++)
            if (char == '\\') return escapedString(start)
            if (char < ' ') return null
            at++
        }
        return null
    }

    private fun escapedString(start: Int): String? {
        val out = StringBuilder().append(text, start, at)
        while (at < text.length) {
            val char = text[at++]
            when {
                char == '"' -> return out.toString()
                char < ' ' -> return null
                char != '\\' -> out.append(char)
                else -> when (val escape = text.getOrNull(at++)) {
                    '"', '\\', '/' -> out.append(escape)
                    'b' -> out.append('\b')
                    'f' -> out.append('\u000C')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    'u' -> {
                        if (at + 4 > text.length) return null
                        var code = 0
                        repeat(4) {
                            val digit = when (val hex = text[at++]) {
                                in '0'..'9' -> hex - '0'
                                in 'a'..'f' -> hex - 'a' + 10
                                in 'A'..'F' -> hex - 'A' + 10
                                else -> return null
                            }
                            code = code * 16 + digit
                        }
                        out.append(code.toChar())
                    }
                    else -> return null
                }
            }
        }
        return null
    }

    private fun digits(): Int {
        val start = at
        while (at < text.length && text[at] in '0'..'9') at++
        return at - start
    }

    private fun readNumber(): JsonElement? {
        val start = at
        if (text.getOrNull(at) == '-') at++
        val zero = text.getOrNull(at) == '0'
        val whole = digits()
        if (whole == 0 || (zero && whole > 1)) return null
        if (text.getOrNull(at) == '.') {
            at++
            if (digits() == 0) return null
        }
        if (text.getOrNull(at) == 'e' || text.getOrNull(at) == 'E') {
            at++
            if (text.getOrNull(at) == '+' || text.getOrNull(at) == '-') at++
            if (digits() == 0) return null
        }
        val raw = text.substring(start, at)
        if (!lossy && changesNumber(raw)) lossy = true
        return rawNumber(raw)
    }
}

private fun rawNumber(raw: String): JsonPrimitive = raw.toLongOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(raw.toDouble())

private fun changesNumber(raw: String): Boolean {
    if (raw.length <= 15 && raw != "-0" && raw.all { it in '0'..'9' || it == '-' }) return false
    val value = raw.toDoubleOrNull() ?: return true
    if (!value.isFinite() || (value == 0.0 && raw.startsWith('-'))) return true
    if (value == Math.rint(value) && abs(value) > MaxSafeInteger) return true
    return runCatching { BigDecimal(raw).compareTo(BigDecimal(jsNumber(value))) != 0 }.getOrDefault(true)
}

/** A number as JavaScript prints it. */
internal fun jsNumber(value: Double): String {
    if (value == 0.0) return "0"
    if (value == Math.rint(value) && abs(value) <= MaxSafeInteger) return value.toLong().toString()
    val decimal = BigDecimal(value.toString()).stripTrailingZeros()
    val digits = decimal.unscaledValue().abs().toString()
    val sign = if (decimal.signum() < 0) "-" else ""
    // The position of the decimal point, counted from the first digit.
    val point = digits.length - decimal.scale()
    if (point in -5..21) return sign + decimal.abs().toPlainString()
    val exponent = point - 1
    val fraction = if (digits.length > 1) ".${digits.substring(1)}" else ""
    return "$sign${digits[0]}${fraction}e${if (exponent > 0) "+" else "-"}${abs(exponent)}"
}

/** The value as `JSON.stringify` writes it, indented by two spaces when [pretty]. */
internal fun JsonElement.toWorkJson(pretty: Boolean): String = StringBuilder().also { it.write(this, pretty, 0) }.toString()

private fun StringBuilder.write(value: JsonElement, pretty: Boolean, depth: Int) {
    when (value) {
        is JsonObject -> writeAll(value.entries, '{', '}', pretty, depth) { (key, field) ->
            append(JsonPrimitive(key).toString()).append(if (pretty) ": " else ":")
            write(field, pretty, depth + 1)
        }
        is JsonArray -> writeAll(value, '[', ']', pretty, depth) { write(it, pretty, depth + 1) }
        is JsonPrimitive -> append(value.number()?.let(::jsNumber) ?: value.toString())
    }
}

private inline fun <T> StringBuilder.writeAll(
    entries: Collection<T>,
    open: Char,
    close: Char,
    pretty: Boolean,
    depth: Int,
    entry: (T) -> Unit,
) {
    append(open)
    if (entries.isNotEmpty()) {
        var first = true
        for (item in entries) {
            if (!first) append(',')
            first = false
            if (pretty) line(depth + 1)
            entry(item)
        }
        if (pretty) line(depth)
    }
    append(close)
}

private fun StringBuilder.line(depth: Int) {
    append('\n')
    repeat(depth) { append("  ") }
}
