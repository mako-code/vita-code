package dev.mako.vita.code.review

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.rowText
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.protocol.Quote
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.review.Actor
import dev.mako.vita.protocol.review.ForgeLabel
import dev.mako.vita.protocol.review.Tone
import dev.mako.vita.protocol.take
import kotlinx.coroutines.delay

internal object Glyphs {
    const val Merged = Icons.Merged
    const val Lock = Icons.Lock
    const val Eye = Icons.Eye
    const val Smile = Icons.Smile
    const val Tag = Icons.Tag
    const val Person = Icons.Person
    const val Quote = Icons.Quote
    const val Comment = Icons.Comment
    const val Save = Icons.Save
    const val Camera = Icons.Camera
    const val Play = Icons.Play
    const val Pause = Icons.Pause
    const val Eject = Icons.OpenIn
}

fun VitaColors.of(tone: Tone): Color = when (tone) {
    Tone.Good -> mint
    Tone.Bad -> rose
    Tone.Wait -> teal
    Tone.Work -> iris
    Tone.Plain -> muted
}

@Composable
fun Avatar(actor: Actor?, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    val name = actor?.login ?: "?"
    Box(modifier.size(size).clip(CircleShape).background(Vita.colors.lifted).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), Vita.type.small.copy(fontSize = with(LocalDensity.current) { (size * 0.5f).toSp() }), color = Vita.colors.muted, maxLines = 1)
        val url = actor?.avatarUrl
        if (url != null) {
            AsyncImage(
                ImageRequest.Builder(LocalContext.current).data(url).size((size.value * 3).toInt()).crossfade(150).build(), null,
                Modifier.matchParentSize(),
            )
        }
    }
}

fun labelColor(hex: String?): Color? = hex?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { Color(0xFF000000 or it) }

/** A label keeps its host's color as a dot, and has no ground of its own. */
@Composable
fun LabelPill(label: ForgeLabel, modifier: Modifier = Modifier) {
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(labelColor(label.color) ?: Vita.colors.faint))
        Text(label.name, Vita.type.small, Modifier.widthIn(max = 180.dp), color = Vita.colors.muted, maxLines = 1)
    }
}

/** `+12 −3` in the colors of what they count, and nothing where no line changed. */
@Composable
fun LineCounts(additions: Int, deletions: Int, modifier: Modifier = Modifier, style: TextStyle = Vita.type.small) {
    if (additions == 0 && deletions == 0) return
    val colors = Vita.colors
    BasicText(
        remember(additions, deletions, colors) {
            buildAnnotatedString {
                if (additions > 0) withStyle(SpanStyle(colors.mint)) { append("+${grouped(additions)}") }
                if (additions > 0 && deletions > 0) append(" ")
                if (deletions > 0) withStyle(SpanStyle(colors.rose)) { append("−${grouped(deletions)}") }
            }
        },
        modifier.semantics { contentDescription = say(R.string.review_spoken_lines, grouped(additions), grouped(deletions)) }, style.copy(fontFeatureSettings = "tnum"), maxLines = 1,
    )
}


/** A host's state for a pull request, in words. */
internal fun pullState(state: String, isDraft: Boolean? = false): String = when {
    state == "open" && isDraft == true -> say(R.string.review_draft)
    state == "open" -> say(R.string.review_open)
    state == "merged" -> say(R.string.review_merged)
    state == "closed" -> say(R.string.review_closed)
    else -> state
}

/** The name of a group of rows. It starts on the same line as the rows themselves. */
@Composable
fun SectionName(text: String, modifier: Modifier = Modifier, trailing: (@Composable RowScope.() -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 32.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text, Vita.type.label, Modifier.weight(1f), color = Vita.colors.muted)
        trailing?.invoke(this)
    }
}

/** An empty circle that fills with a check. */
@Composable
fun Tick(on: Boolean, label: String, modifier: Modifier = Modifier, onChange: ((Boolean) -> Unit)? = null) {
    val fill by animateFloatAsState(if (on) 1f else 0f, Springs.bouncy(), label = "tick")
    val colors = Vita.colors
    Box(
        modifier.size(48.dp).semantics { contentDescription = label; stateDescription = if (on) say(R.string.review_ticked) else say(R.string.review_unticked) }
            .then(if (onChange != null) Modifier.press { onChange(!on) } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(22.dp).drawBehind {
                drawCircle(colors.faint, radius = size.minDimension / 2 - 0.8.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx()), alpha = 1f - fill.coerceIn(0f, 1f))
                drawCircle(colors.ink, radius = size.minDimension / 2 * fill.coerceAtLeast(0f))
            },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Check, Modifier.graphicsLayer { alpha = fill.coerceIn(0f, 1f) }, 14.dp, colors.ground, 2.6f) }
    }
}

/** True once [waiting] has lasted long enough to be worth showing. */
@Composable
fun lasting(waiting: Boolean): Boolean {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(waiting) {
        shown = false
        if (waiting) {
            delay(150)
            shown = true
        }
    }
    return shown && waiting
}

/** Said next to the thing it is about, with the way out. */
@Composable
fun Trouble(message: String, modifier: Modifier = Modifier, action: String? = say(R.string.review_try_again), onAction: () -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(message, Vita.type.small, Modifier.weight(1f).padding(vertical = 8.dp), color = Vita.colors.rose)
        if (action != null) QuietAction(action, onClick = onAction)
    }
}

/** A word that does something, at full touch size. */
@Composable
fun QuietAction(text: String, modifier: Modifier = Modifier, color: Color = Vita.colors.ink, enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 48.dp).press(enabled, onClick = onClick).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(text, Vita.type.label, color = if (enabled) color else Vita.colors.faint, maxLines = 1)
    }
}

/** Remembers where a row is, so the screen it opens can grow out of it. */
class Spot {
    var bounds: Rect = Rect.Zero
}

@Composable
fun rememberSpot(): Spot = remember { Spot() }

/** Marks the row whose screen is open beside the list. */
fun Modifier.markOpen(color: Color, open: () -> Boolean): Modifier = drawBehind {
    val inset = 12.dp.toPx()
    if (open()) drawRoundRect(color, Offset(inset, 1.dp.toPx()), Size(size.width - inset * 2, size.height - 2.dp.toPx()), CornerRadius(18.dp.toPx()))
}

fun Modifier.spot(spot: Spot): Modifier = onGloballyPositioned { spot.bounds = it.boundsInRoot() }

@Composable
fun PathText(path: String, modifier: Modifier = Modifier, style: TextStyle = Vita.type.small, color: Color = Vita.colors.muted) =
    BasicText(path, modifier.rowText(), style.copy(color = color), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)

@Composable
fun Stack(modifier: Modifier = Modifier, gap: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) = Column(modifier, Arrangement.spacedBy(gap), content = content)

/** Opens what narrows a list. It is filled while something is held back. */
@Composable
internal fun FilterButton(filtered: Boolean, onClick: () -> Unit) {
    val colors = Vita.colors
    IconButton(Icons.Filter, say(R.string.review_filters), fill = if (filtered) colors.ink else Color.Transparent, tint = if (filtered) colors.ground else colors.muted, onClick = onClick)
}
