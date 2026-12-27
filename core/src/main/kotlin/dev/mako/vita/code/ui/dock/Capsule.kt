package dev.mako.vita.code.ui.dock

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mako.vita.code.ui.Tab
import dev.mako.vita.code.ui.kit.Glide
import dev.mako.vita.code.ui.motion.Passage
import dev.mako.vita.code.ui.motion.Springs
import kotlin.math.floor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** How far somebody has to read in one direction before the name goes or comes, so that it never flickers. */
private val ReadWay = 32.dp

/** What the name takes away from the capsule's height as it goes. */
internal val Folded = 4.dp

/**
 * How the capsule stands: how much of its name shows, which place it is turning to, and how far it has grown
 * into the places. Everything that moves is read while placing or drawing.
 */
@Stable
internal class Capsule(private val scope: CoroutineScope, val density: Density, passage: Passage, /** The white bar over the places. */ val glide: Glide) {
    /** 0 is the capsule, 1 all of the places. */
    val open = Animatable(0f)

    /** Whether the places are there to be touched. While they fold away again they are not. */
    var opened by mutableStateOf(false)
        private set

    /** A finger is on it. The places are built then, so that they are there when they are wanted. */
    var touched by mutableStateOf(false)

    /** 1 is without the name. */
    val fold = Animatable(0f)
    private var folded = false
    private var way = 0f

    val reel = Reel(passage)

    // Set while it is laid out.
    var foot by mutableFloatStateOf(0f)
    var rowsWide by mutableFloatStateOf(0f)
    var rowsTall by mutableFloatStateOf(0f)

    fun low(): Float = foot - with(density) { Folded.toPx() } * fold.value
    fun tall(): Float = lerp(low(), rowsTall + foot, open.value)
    fun wide(): Float = lerp(signWide() + with(density) { (HairSide + PlusWide).toPx() }, maxOf(rowsWide, signWide()), open.value)

    /** The part with the place, up to the hairline. */
    fun signWide(): Float = with(density) {
        lerp((SignStart + SignSize + SignGap + SignEnd).toPx() + reel.wide(), (SmallStart + SignSize + SmallEnd).toPx(), fold.value)
    }

    fun show() {
        if (opened) return
        opened = true
        scope.launch {
            snapshotFlow { rowsTall }.first { it > 0f }
            if (opened) open.animateTo(1f, Springs.spatial())
        }
    }

    fun close() {
        if (!opened) return
        opened = false
        scope.launch { open.animateTo(0f, Springs.spatial()) }
    }

    /** A back gesture that is held gives a little of the way back. */
    suspend fun hold(progress: Float) = open.snapTo(1f - progress * 0.22f)

    fun letBack() {
        scope.launch { if (opened) open.animateTo(1f, Springs.spatial()) }
    }

    /** The page was scrolled by [by], and would have gone [beyond] its end. Reading on is negative. */
    fun read(by: Float, beyond: Float) {
        if (beyond > 0.5f) return unfold()
        if (by == 0f) return
        way = if (way * by < 0f) by else way + by
        val enough = with(density) { ReadWay.toPx() }
        if (way < -enough) turn(true) else if (way > enough) turn(false)
    }

    fun unfold() {
        way = 0f
        turn(false)
    }

    private fun turn(to: Boolean) {
        if (folded == to) return
        folded = to
        scope.launch { fold.animateTo(if (to) 1f else 0f, Springs.spatial()) }
    }
}

/** A place as the capsule draws it. */
internal class Sign(val tab: Tab, val icon: Path, val name: TextLayoutResult)

/** The places on a roll in the capsule, which turns with the [passage] of the pages. */
@Stable
internal class Reel(val passage: Passage) {
    private var signs by mutableStateOf(emptyMap<Int, Sign>())

    fun show(all: Map<Int, Sign>) { signs = all }

    /** The width of the name, on the way from one to the next. */
    fun wide(): Float = passage.mixRoom { signs[it]?.name?.size?.width?.toFloat() ?: 0f }

    /** Draws what can be seen of it: each sign with how far it is from its place, in signs. */
    inline fun each(draw: (Sign, Float) -> Unit) = passage.each { key, away -> signs[key]?.let { draw(it, away) } }
}
