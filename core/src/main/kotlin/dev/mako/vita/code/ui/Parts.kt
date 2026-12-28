package dev.mako.vita.code.ui

import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.clearAndSetSemantics
import dev.mako.vita.code.data.Language
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.platform.LocalConfiguration
import dev.mako.vita.code.ui.menu.givesKeys
import dev.mako.vita.protocol.ConnectWords
import dev.mako.vita.protocol.lately
import java.util.Locale
import android.icu.util.MeasureUnit
import android.icu.util.Measure
import android.icu.text.MeasureFormat
import android.icu.text.RelativeDateTimeFormatter
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.icon.IconCap
import dev.mako.vita.code.ui.icon.IconJoin
import dev.mako.vita.code.ui.icon.IconLines
import dev.mako.vita.code.ui.icon.MovingIcon
import dev.mako.vita.code.ui.icon.iconLine
import dev.mako.vita.code.ui.icon.onGrid
import dev.mako.vita.code.ui.icon.rememberIconPlay
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita

@Composable
fun Text(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Vita.colors.ink,
    maxLines: Int = Int.MAX_VALUE,
) = BasicText(text, modifier.rowText(), style.copy(color = color), maxLines = maxLines, overflow = TextOverflow.Ellipsis)

/**
 * For words that may meet a narrow place, such as the name of a row in large text. One that is longer than
 * its whole line is parted by the rules of the app's language. Any other still moves to the next line whole.
 */
@Composable
fun TextStyle.hyphenated(): TextStyle {
    val locale = LocalConfiguration.current.locales[0]
    return remember(this, locale) {
        // A language the app has no words for shows English.
        val tag = if (Language.Tags.any { it.substringBefore('-') == locale.language }) locale.toLanguageTag() else "en"
        copy(hyphens = Hyphens.Auto, localeList = LocaleList(tag))
    }
}

/** A press gives way under the finger and springs back, in place of a ripple. */
fun Modifier.press(enabled: Boolean = true, label: String? = null, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale = remember { Animatable(1f) }
    val view = LocalView.current
    LaunchedEffect(pressed) { scale.animateTo(if (pressed) 0.965f else 1f, if (pressed) Springs.quick() else Springs.bouncy()) }
    graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }.keyRing(source).givesKeys().clickable(source, indication = null, enabled = enabled, onClickLabel = label, role = Role.Button) {
        Haptics.press(view)
        onClick()
    }
}

/**
 * [press] for a control that says [name] in place of whatever is drawn in it. It is a single thing for a
 * screen reader: anything inside that still had a node, even an empty one, would take the name away from
 * the button and leave that without any.
 */
fun Modifier.namedPress(name: String, enabled: Boolean = true, role: Role = Role.Button, selected: Boolean? = null, onClick: () -> Unit): Modifier =
    semantics { contentDescription = name; this.role = role; if (selected != null) this.selected = selected }.press(enabled, onClick = onClick).clearAndSetSemantics { }

/** A line icon from [Icons]. One that shows a direction in reading turns round where people read from the right. */
@Composable
fun Icon(path: String, modifier: Modifier = Modifier, size: Dp = 22.dp, color: Color = Vita.colors.ink, stroke: Float = iconLine(size)) {
    val lines = remember(path) { IconLines.of(path) }
    Spacer(modifier.size(size).drawBehind { onGrid(path) { drawPath(lines.path, color, style = Stroke(stroke, cap = IconCap, join = IconJoin)) } })
}

/** A round button with an icon, which makes its movement when it is touched. While [busy], one that goes round goes on. */
@Composable
fun IconButton(path: String, label: String, modifier: Modifier = Modifier, fill: Color = Color.Transparent, tint: Color = Vita.colors.ink, enabled: Boolean = true, busy: Boolean = false, onClick: () -> Unit) {
    val play = rememberIconPlay()
    val ink = if (enabled) tint else Vita.colors.faint
    Box(
        modifier.size(48.dp).semantics { contentDescription = label }.press(enabled) { play.play(); onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) { MovingIcon(path, play, busy = busy) { ink } }
    }
}

enum class Tone { Primary, Quiet, Danger }

@Composable
fun Button(text: String, modifier: Modifier = Modifier, tone: Tone = Tone.Primary, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = Vita.colors
    val fill = when {
        !enabled || tone == Tone.Quiet -> colors.lifted
        tone == Tone.Danger -> colors.rose
        else -> colors.accent
    }
    Row(
        modifier
            .press(enabled, onClick = onClick)
            .background(fill, Shapes.button)
            .padding(horizontal = 20.dp, vertical = 15.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text, Vita.type.label.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center),
            color = if (!enabled) colors.faint else if (tone == Tone.Quiet) colors.ink else colors.onAccent, maxLines = 2,
        )
    }
}

/** Only the currently visible value belongs to a running clock. */
@Composable
fun tickingTime(elapsedMs: Long): String {
    val seconds = elapsedMs.coerceAtLeast(0) / 1_000
    return remember(seconds, LocalConfiguration.current) {
        dev.mako.vita.protocol.formatDuration(seconds * 1_000, ticking = true)
    }
}

@Composable
fun Ticking(since: Long, color: Color = Vita.colors.iris, clock: () -> Long = System::currentTimeMillis) {
    var now by remember(since) { androidx.compose.runtime.mutableLongStateOf(clock()) }
    WhileSeen(since) {
        while (true) {
            now = onward(now, clock())
            val interval = if (now - since < 3_600_000) 1_000L else 60_000L
            kotlinx.coroutines.delay(interval - (now - since).mod(interval))
        }
    }
    Text(tickingTime(now - since), Vita.type.small.copy(fontFeatureSettings = "tnum"), color = color, maxLines = 1)
}

/** Lists ask for the same few spans again with every update, and Android builds a whole formatter for each. */
private class Spans(val locale: Locale) {
    private val known = lately<Pair<Long, MeasureUnit>, String>(300)
    fun of(count: Long, unit: MeasureUnit): String = known.getOrPut(count to unit) { MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.NARROW).format(Measure(count, unit)) }
}

@Volatile private var spans = Spans(Locale.getDefault())

/** How long ago, as short as the language allows: "12m" or "3h" in English. */
fun ago(at: Long, now: Long = System.currentTimeMillis()): String {
    val minutes = (now - at) / 60_000
    val locale = Locale.getDefault()
    val spans = spans.takeIf { it.locale == locale } ?: Spans(locale).also { spans = it }
    fun of(count: Long, unit: MeasureUnit) = spans.of(count, unit)
    return when {
        minutes < 1 -> ConnectWords.current.justNow()
        minutes < 60 -> of(minutes, MeasureUnit.MINUTE)
        minutes < 60 * 24 -> of(minutes / 60, MeasureUnit.HOUR)
        minutes < 60 * 24 * 7 -> of(minutes / (60 * 24), MeasureUnit.DAY)
        else -> of(minutes / (60 * 24 * 7), MeasureUnit.WEEK)
    }
}

/** How long ago as part of a sentence: "5 min. ago", "vor 5 Min.". Less than a minute counts as one. */
fun agoInWords(at: Long, now: Long = System.currentTimeMillis()): String {
    val minutes = ((now - at) / 60_000).coerceAtLeast(1)
    val (count, unit) = when {
        minutes < 60 -> minutes to RelativeDateTimeFormatter.RelativeUnit.MINUTES
        minutes < 60 * 24 -> minutes / 60 to RelativeDateTimeFormatter.RelativeUnit.HOURS
        minutes < 60 * 24 * 7 -> minutes / (60 * 24) to RelativeDateTimeFormatter.RelativeUnit.DAYS
        else -> minutes / (60 * 24 * 7) to RelativeDateTimeFormatter.RelativeUnit.WEEKS
    }
    return RelativeDateTimeFormatter.getInstance(android.icu.util.ULocale.forLocale(Locale.getDefault()), null, RelativeDateTimeFormatter.Style.SHORT, android.icu.text.DisplayContext.CAPITALIZATION_NONE)
        .format(count.toDouble(), RelativeDateTimeFormatter.Direction.LAST, unit)
}

/** A star that is filled when it is given and an outline when not. */
@Composable
fun Star(on: Boolean, modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = Vita.colors.ink) {
    val star = remember { IconLines.of(Icons.Star).path }
    val stroke = iconLine(size)
    Spacer(
        modifier.size(size).drawBehind {
            scale(this.size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
                if (on) drawPath(star, color)
                drawPath(star, color, style = Stroke(stroke, cap = IconCap, join = IconJoin))
            }
        },
    )
}
