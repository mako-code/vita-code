package dev.mako.vita.code.ui.kit

import android.content.Context
import android.icu.text.DisplayContext
import android.icu.text.MeasureFormat
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.icu.util.ULocale
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchWords
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.roundToInt

private const val Quarter = 15 * 60_000L

/** How the phone writes a time: with 12 or 24 hours, and with the half of the day before or after it. */
internal class ClockWords(context: Context, val locale: Locale) {
    val full = DateFormat.is24HourFormat(context)
    private val pattern = DateFormat.getBestDateTimePattern(locale, if (full) "Hmm" else "hmm")
    private val half = pattern.indexOfFirst { it in "abB" }
    private val digits = DateTimeFormatter.ofPattern(pattern.filter { it !in "abB" }.trim { it.isWhitespace() || it == '\u202F' || it == '\u00A0' }, locale)
    private val halves = DateTimeFormatter.ofPattern("a", locale)
    private val whole = DateTimeFormatter.ofPattern(pattern, locale)
    private val hour = DateTimeFormatter.ofPattern(if (full) "H" else "h", locale)

    val tonight: String = context.getString(R.string.core_dial_tonight)

    /** Whether "AM" stands before the time, as in Korean. */
    val halfFirst = half == 0

    fun digits(time: LocalTime): String = digits.format(time)
    fun half(time: LocalTime): String? = if (full || half < 0) null else halves.format(time)
    fun whole(time: LocalTime): String = whole.format(time)
    fun hour(time: LocalTime): String = hour.format(time)
}

@Composable
internal fun rememberClockWords(): ClockWords {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    return remember(context, locale) { ClockWords(context, locale) }
}

/**
 * Chooses a moment ahead: large figures, the day in words, and a ruler of quarters of an hour. A touch on the
 * figures types a time to the minute, and one on the day turns the ruler into one of [days] days. What has
 * passed is not on the ruler. With [idle] words, such as for no end at all, they stand in place of the moment.
 */
@Composable
fun TimeDial(at: Long, modifier: Modifier = Modifier, days: Int = 366, idle: String? = null, onChange: (Long) -> Unit) {
    val words = rememberClockWords()
    val zone = remember { ZoneId.systemDefault() }
    val now = remember { System.currentTimeMillis() }
    val first = remember { firstQuarter(now, zone) }
    val moment = Instant.ofEpochMilli(at).atZone(zone)
    var byDay by remember { mutableStateOf(false) }
    val today = remember { Instant.ofEpochMilli(now).atZone(zone).toLocalDate() }
    val quarters = remember(words) {
        val start = Instant.ofEpochMilli(first).atZone(zone).minute / 15
        fun time(index: Int) = Instant.ofEpochMilli(first + index * Quarter).atZone(zone)
        Scale(days * 96, { time(it) }, { if ((it + start) % 4 == 0) Mark.Whole else Mark.Quarter }) { index ->
            // The day begins where its name stands.
            if ((index + start) % 4 != 0) null else time(index).let { if (it.hour == 0) it.dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, words.locale) else words.hour(it.toLocalTime()) }
        }
    }
    val dates = remember(words) {
        val week = WeekFields.of(words.locale).firstDayOfWeek
        val format = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(words.locale, "dMMM"), words.locale)
        Scale(days, { today.plusDays(it.toLong()) }, { if (today.plusDays(it.toLong()).dayOfWeek == week) Mark.Whole else Mark.Quarter }) { index -> today.plusDays(index.toLong()).takeIf { it.dayOfWeek == week }?.format(format) }
    }
    fun ahead(next: ZonedDateTime) = onChange(next.toInstant().toEpochMilli().coerceIn(minOf(first, System.currentTimeMillis() + 60_000), first + (days * 96L - 1) * Quarter))
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        ClockFigures(moment.toLocalTime(), at, words, idle != null) { time ->
            // A time that has passed today is meant for tomorrow.
            val next = moment.toLocalDate().atTime(time).atZone(zone)
            ahead(if (next.toInstant().toEpochMilli() <= System.currentTimeMillis()) next.plusDays(1) else next)
        }
        val about = idle ?: dayWords(moment, today, words).let { day -> ahead(at - System.currentTimeMillis(), words.locale)?.let { stringResource(R.string.core_dial_when, day, it) } ?: day }
        val turn = stringResource(if (byDay) R.string.core_dial_time else R.string.core_dial_day)
        Box(
            Modifier.touchWords(label = turn) { byDay = !byDay }.heightIn(min = 40.dp).padding(horizontal = 16.dp),
            contentAlignment = Alignment.TopCenter,
        ) { Text(about, Vita.type.value.copy(textAlign = TextAlign.Center), Modifier.padding(top = 2.dp), color = if (byDay) Vita.colors.ink else Vita.colors.muted) }
        Box(Modifier.padding(top = 6.dp).graphicsLayer { alpha = if (idle != null) 0.35f else 1f }) {
            if (byDay) {
                Ruler(dates, ChronoUnit.DAYS.between(today, moment.toLocalDate()).toInt(), Modifier.semantics { contentDescription = turn }, describe = { dayWords(it.atTime(LocalTime.NOON).atZone(zone), today, words) }) {
                    ahead(today.plusDays(it.toLong()).atTime(moment.toLocalTime()).atZone(zone))
                }
            } else {
                val exact = (at - first) / Quarter.toFloat()
                val index = exact.roundToInt().coerceIn(0, quarters.size - 1)
                Ruler(quarters, index, Modifier.semantics { contentDescription = turn }, between = (exact - index).coerceIn(-0.5f, 0.5f), describe = { words.whole(it.toLocalTime()) + ", " + dayWords(it, today, words) }) { onChange(first + it * Quarter) }
            }
        }
    }
}

/** Chooses a time of any day, on a ruler from midnight to midnight. */
@Composable
fun ClockDial(time: LocalTime, modifier: Modifier = Modifier, onChange: (LocalTime) -> Unit) {
    val words = rememberClockWords()
    val scale = remember(words) {
        Scale(96, { LocalTime.ofSecondOfDay(it * 900L) }, { if (it % 4 == 0) Mark.Whole else Mark.Quarter }) { if (it % 4 == 0) words.hour(LocalTime.ofSecondOfDay(it * 900L)) else null }
    }
    val exact = time.toSecondOfDay() / 900f
    val index = exact.roundToInt().coerceIn(0, 95)
    val label = stringResource(R.string.core_dial_time)
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        ClockFigures(time, time.toSecondOfDay().toLong(), words, false, onChange)
        Ruler(scale, index, Modifier.padding(top = 20.dp).semantics { contentDescription = label }, between = (exact - index).coerceIn(-0.5f, 0.5f), describe = words::whole) { onChange(LocalTime.ofSecondOfDay(it * 900L)) }
    }
}

/** The time in figures that roll. A touch turns them into a field, and one on AM or PM changes that. */
@Composable
private fun ClockFigures(time: LocalTime, order: Long, words: ClockWords, idle: Boolean, onTime: (LocalTime) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    val view = LocalView.current
    val before = remember { longArrayOf(order) }
    val up = order >= before[0]
    SideEffect { before[0] = order }
    if (typing) return TypedTime(words.digits(time)) { typed ->
        typing = false
        if (typed != null) typedTime(typed, words.full, time)?.let(onTime) ?: Haptics.reject(view)
    }
    val type = stringResource(R.string.core_dial_type)
    val now = words.whole(time)
    Row(Modifier.heightIn(min = 78.dp)) {
        val half = if (idle) null else words.half(time)
        @Composable fun Half() = half?.let {
            Figures(
                it, Vita.type.unit, Modifier.alignByBaseline().touchWords { onTime(time.plusHours(12)) }.padding(horizontal = 8.dp),
                up = up, color = Vita.colors.muted, align = Alignment.Start,
            )
        }
        if (words.halfFirst) Half()
        Figures(
            if (idle) "∞" else words.digits(time), Vita.type.figure,
            Modifier.alignByBaseline().touchWords(!idle, type) { typing = true }.clearAndSetSemantics {
                contentDescription = type
                stateDescription = now
                role = Role.Button
                if (!idle) onClick(type) { typing = true; true }
            },
            up = up, align = Alignment.CenterHorizontally,
        )
        if (!words.halfFirst) Half()
    }
}

@Composable
private fun TypedTime(now: String, onDone: (String?) -> Unit) {
    var typed by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val seen = remember { booleanArrayOf(false) }
    val label = stringResource(R.string.core_dial_type)
    val told = remember { booleanArrayOf(false) }
    // The key on the keyboard takes the field away, which then loses its focus, too.
    fun done() { if (!told[0]) { told[0] = true; onDone(typed.ifEmpty { null }) } }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        typed, { next -> next.filter(Char::isDigit).take(4).let { typed = it } },
        Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { if (it.isFocused) seen[0] = true else if (seen[0]) done() }.semantics { contentDescription = label },
        textStyle = Vita.type.figure.copy(color = Vita.colors.ink, textAlign = TextAlign.Center), singleLine = true, cursorBrush = SolidColor(Vita.colors.teal),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { done() },
        visualTransformation = { text ->
            val cut = text.length - 2
            if (cut < 1) TransformedText(text, OffsetMapping.Identity) else TransformedText(AnnotatedString(text.text.take(cut) + ":" + text.text.drop(cut)), object : OffsetMapping {
                override fun originalToTransformed(offset: Int) = if (offset > cut) offset + 1 else offset
                override fun transformedToOriginal(offset: Int) = if (offset > cut) offset - 1 else offset
            })
        },
        decorationBox = { field ->
            Box(contentAlignment = Alignment.Center) {
                if (typed.isEmpty()) Text(now, Vita.type.figure.copy(textAlign = TextAlign.Center), Modifier.clearAndSetSemantics { }, color = Vita.colors.faint, maxLines = 1)
                field()
            }
        },
    )
}

/** "830" is half past eight and "20" is eight in the evening. With 12 hours the half of the day stays as it was. */
internal fun typedTime(digits: String, full: Boolean, now: LocalTime): LocalTime? {
    val hour = (if (digits.length <= 2) digits else digits.dropLast(2)).toIntOrNull() ?: return null
    val minute = if (digits.length <= 2) 0 else digits.takeLast(2).toInt()
    if (hour > 23 || minute > 59) return null
    return LocalTime.of(if (full || hour > 12 || hour == 0) hour else hour % 12 + if (now.hour >= 12) 12 else 0, minute)
}

/** The first quarter of an hour that is at least a minute away. */
internal fun firstQuarter(now: Long, zone: ZoneId): Long {
    val soon = Instant.ofEpochMilli(now + 60_000).atZone(zone)
    val start = soon.truncatedTo(ChronoUnit.HOURS).toInstant().toEpochMilli()
    val past = soon.toInstant().toEpochMilli() - start
    return start + (past + Quarter - 1) / Quarter * Quarter
}

/** From this hour on it is "tonight". */
private const val Evening = 18

internal fun dayWords(moment: ZonedDateTime, today: LocalDate, words: ClockWords): String {
    val locale = words.locale
    val date = moment.toLocalDate()
    val direction = when (ChronoUnit.DAYS.between(today, date)) {
        0L -> if (moment.hour >= Evening) return words.tonight else RelativeDateTimeFormatter.Direction.THIS
        1L -> RelativeDateTimeFormatter.Direction.NEXT
        else -> return date.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (date.year == today.year) "EEEEdMMMM" else "EEEdMMMyyyy"), locale))
    }
    return RelativeDateTimeFormatter.getInstance(ULocale.forLocale(locale), null, RelativeDateTimeFormatter.Style.LONG, DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE).format(direction, RelativeDateTimeFormatter.AbsoluteUnit.DAY)
}

/** "6h 26m", and whole days once it is more than two of them. */
private fun ahead(millis: Long, locale: Locale): String? {
    val minutes = (millis + 59_999) / 60_000
    if (minutes < 1) return null
    val parts = when {
        minutes < 60 -> listOf(Measure(minutes, MeasureUnit.MINUTE))
        minutes < 48 * 60 -> listOfNotNull(Measure(minutes / 60, MeasureUnit.HOUR), Measure(minutes % 60, MeasureUnit.MINUTE).takeIf { minutes % 60 > 0 })
        else -> return MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.WIDE).format(Measure((minutes + 12 * 60) / (24 * 60), MeasureUnit.DAY))
    }
    return MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.NARROW).formatMeasures(*parts.toTypedArray())
}
