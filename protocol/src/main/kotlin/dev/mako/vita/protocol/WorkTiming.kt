package dev.mako.vita.protocol

import java.text.DecimalFormat
import java.text.NumberFormat
import java.time.Instant
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlinx.serialization.json.JsonObject

/** How long something took: "800ms", "4.2s", "3m 5s" or "1h 2m 3s". */
fun formatWorkDuration(durationMs: Long): String {
    if (durationMs <= 0) return threadWords.milliseconds(if (durationMs < 0) 0 else 1)
    if (durationMs < 1_000) return threadWords.milliseconds(durationMs)
    if (durationMs < 10_000) {
        val tenths = (durationMs + 50) / 100
        return threadWords.seconds(tenths / 10.0, if (tenths % 10 == 0L) 0 else 1)
    }
    // The unit is chosen after rounding, so 59.5 seconds never reads as "60s".
    val total = (durationMs + 500) / 1_000
    if (total < 60) return threadWords.time(null, null, total)
    val hours = total / 3_600
    val minutes = total % 3_600 / 60
    val seconds = total % 60
    return when {
        hours == 0L -> threadWords.time(null, minutes, seconds)
        minutes > 0 -> threadWords.time(hours, minutes, seconds)
        seconds > 0 -> threadWords.time(hours, null, seconds)
        else -> threadWords.time(hours, null, null)
    }
}

/** A length of time in at most two units: "5s", "3m 5s" or "1h 2m". */
fun formatDuration(ms: Long, ticking: Boolean = false): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return when {
        seconds < 60 -> threadWords.time(null, null, seconds, ticking)
        seconds < 3600 -> threadWords.time(null, seconds / 60, seconds % 60, ticking)
        else -> threadWords.time(seconds / 3600, seconds % 3600 / 60, null, ticking)
    }
}

/** A duration that is still counting. It keeps one decimal below ten seconds, so its width is steady. */
fun formatLiveDuration(elapsedMs: Long): String =
    if (elapsedMs >= 10_000) formatWorkDuration(elapsedMs) else threadWords.seconds((elapsedMs / 100).coerceAtLeast(0) / 10.0, 1)

internal fun decimal(value: Double, minDigits: Int, maxDigits: Int): String =
    NumberFormat.getNumberInstance().apply {
        isGroupingUsed = false
        minimumFractionDigits = minDigits
        maximumFractionDigits = maxDigits
        (this as? DecimalFormat)?.roundingMode = java.math.RoundingMode.HALF_UP
    }.format(value)

private val TokenSuffixes = listOf("K", "M", "B", "T")

/** A token count in three digits: "950", "1.50K", "45.6K" or "1M". */
fun formatWorkTokens(tokens: Long): String = threadWords.tokens(tokens)

internal fun englishTokens(tokens: Long): String {
    val size = abs(tokens).toDouble()
    if (size < 1_000) return tokens.toString()
    var unit = 0
    // The unit is chosen after rounding, so 999,999 reads 1M rather than 1000K.
    while (size / 1_000.0.pow(unit + 1) >= 999.5 && unit < TokenSuffixes.lastIndex) unit++
    val scaled = size / 1_000.0.pow(unit + 1)
    val digits = if (scaled >= 100) 0 else if (scaled >= 10) 1 else 2
    val rounded = floor(size / 10.0.pow(3 * (unit + 1) - digits) + 0.5) / 10.0.pow(digits)
    val shown = if (rounded == floor(rounded)) 0 else digits
    return (if (tokens < 0) "-" else "") + decimal(rounded, shown, shown) + TokenSuffixes[unit]
}

/** ISO-8601 with milliseconds, as the server's own clients write it. */
internal fun isoMillis(at: Long): String = Instant.ofEpochMilli(at).toString().let { if ('.' in it) it else it.dropLast(1) + ".000Z" }

// Compacting a Claude session that was picked up again

const val CLAUDE_RESUME_COMPACTION_NEVER_ANSWER = "Don't ask again"
const val CLAUDE_RESUME_COMPACTION_COMPACT_ANSWER = "Compact and continue"

private val ResumeQuestion = Regex(
    "This session is ([0-9]+h [0-9]+m|[0-9]+m) old and uses [0-9]{1,3}(?:,[0-9]{3})* tokens\\. Compact it before continuing\\?",
)

fun isClaudeResumeCompactionQuestion(question: String): Boolean = ResumeQuestion.matches(question)

/** The session's age from an answered resume question whose answer was to compact, or null. */
fun claudeResumeCompactionAge(questionAnswer: JsonObject): String? {
    val questions = questionAnswer["questionTextById"].obj()
    for ((id, answer) in questionAnswer["answers"].obj().orEmpty()) {
        // The id may itself be the question's text.
        val age = ResumeQuestion.matchEntire(questions?.get(id).str() ?: id)?.groupValues?.get(1) ?: continue
        val chosen = answer.arr() ?: listOf(answer)
        if (chosen.any { it.str() == CLAUDE_RESUME_COMPACTION_COMPACT_ANSWER }) return age
    }
    return null
}
