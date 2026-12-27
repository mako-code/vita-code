package dev.mako.vita.code.ui.play.grow

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.rememberStill
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.play.BadgeId
import dev.mako.vita.protocol.play.Badges
import dev.mako.vita.protocol.play.News
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** What came at once, to be said in one line: the level, that the pet has grown, and the achievements. */
private data class Told(val level: Int? = null, val grown: String? = null, val earned: Set<BadgeId> = emptySet()) {
    fun with(news: News): Told = when (news) {
        is News.Level -> copy(level = news.level)
        is News.Form -> copy(grown = news.pet)
        is News.Earned -> copy(earned = earned + news.badge)
        else -> this
    }
}

/** Long enough for everything that one deed brings. */
private const val GatherMs = 60L
private const val ReadMs = 2_400L

/** Place in the free strip beside the pet. The host removes it when writing starts or the gap closes. */
@Composable
fun LevelMoment(news: Flow<News>, modifier: Modifier = Modifier) {
    var shown by remember(news) { mutableStateOf<Told?>(null) }
    LaunchedEffect(news) {
        var next = Told()
        val bell = Channel<Unit>(Channel.CONFLATED)
        launch { news.collect { one -> next.with(one).let { if (it != next) { next = it; bell.trySend(Unit) } } } }
        while (true) {
            bell.receive()
            delay(GatherMs)
            shown = next
            next = Told()
            // What the gathering has taken along already.
            bell.tryReceive()
            delay(ReadMs)
            shown = null
        }
    }
    val told = shown ?: return
    val still = rememberStill()
    val light = remember(still) { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(light) { if (!still) light.animateTo(1f, Springs.settle()) }
    Column(modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        OneLine(told.words())
        GrowthLight { light.value }
    }
}

/** All of it, and then less and less for a narrow gap. What is left out stands in the pet's room, so it is not counted here. */
@Composable
private fun Told.words(): List<String> {
    val growth = LocalGraph.current.growth
    val level = level?.let { stringResource(R.string.room_level, it) }
    val grown = grown?.let { pet -> stringResource(R.string.room_has_grown, remember(pet) { petOf(pet)?.let(growth.growth.value::nameOf) ?: pet }) }
    val one = earned.singleOrNull()?.let(Badges::of)?.let { stringResource(it.title) }
    val achieved = when {
        earned.isEmpty() -> null
        one != null -> stringResource(R.string.room_achievement, one)
        else -> pluralStringResource(R.plurals.room_achieved, earned.size, earned.size)
    }
    fun line(vararg parts: String?) = parts.filterNotNull().joinToString(" · ")
    return listOfNotNull(line(level, grown, achieved), line(level, grown), grown, level, achieved, one).filter { it.isNotEmpty() }.distinct()
}

/** The longest of [words] that fits. When none does the shortest gets smaller, down to the smallest type there is. */
@Composable
private fun OneLine(words: List<String>) = BoxWithConstraints {
    val measure = rememberTextMeasurer()
    val style = Vita.type.label
    fun fits(one: String, style: TextStyle) = measure.measure("\u2068$one\u2069", style, softWrap = false).size.width <= constraints.maxWidth
    val said = words.firstOrNull { fits(it, style) } ?: words.minBy { it.length }
    val least = 13f / LocalDensity.current.fontScale
    val small = generateSequence(style) { it.copy(fontSize = it.fontSize * 0.96f, letterSpacing = it.letterSpacing * 0.96f) }.takeWhile { it === style || it.fontSize.value >= least }.let { all -> all.firstOrNull { fits(said, it) } ?: all.last() }
    Text("\u2068$said\u2069", small, Modifier.clearAndSetSemantics { contentDescription = words.first() }, maxLines = 1)
}

@Composable
fun GrowthLight(modifier: Modifier = Modifier, progress: () -> Float) {
    val wave = Vita.wave.colors
    val quiet = Vita.colors.muted.toArgb()
    val shore = remember(wave, quiet) { Shore(wave, quiet) }
    Spacer(modifier.fillMaxWidth().height(16.dp).drawBehind {
        translate(0f, size.height / 2f) {
            shore.draw(drawContext.canvas.nativeCanvas, size.width, size.height, progress(), layoutDirection == LayoutDirection.Rtl)
        }
    })
}
