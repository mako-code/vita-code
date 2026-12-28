package dev.mako.vita.code.ui.effort

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.WavePull
import dev.mako.vita.code.ui.WaveTouch
import dev.mako.vita.code.ui.kit.Follow
import dev.mako.vita.code.ui.motion.Cloth
import dev.mako.vita.code.ui.strand.Ribbon
import dev.mako.vita.code.ui.strand.flows
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.strand.rememberFlow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.theme.WaveLook
import dev.mako.vita.code.ui.theme.ink
import kotlin.math.abs
import kotlin.math.exp

/** Fit the same wave above the level name or beside it when more accounts share the keyboard space. */
enum class EffortLayout { Full, Compact, Inline }

/** The scene with its slider. It has no ground and no corners, which are those of the card it lies on. */
@Composable
fun EffortPanel(
    state: EffortState,
    label: String,
    modifier: Modifier = Modifier,
    awake: Boolean = true,
    enabled: Boolean = true,
    layout: EffortLayout = EffortLayout.Full,
) {
    if (state.levels.isEmpty()) return
    Column(modifier.fillMaxWidth()) {
        Scene(state, label, awake, layout)
        if (state.levels.size > 1) EffortSlider(state, label, Modifier.padding(bottom = if (layout == EffortLayout.Full) 8.dp else 4.dp), enabled)
    }
}

/** The wave of the app, with a level for its measure. It follows the bar with a little weight, so that it swings where the bar jumps. */
private class Swing(var state: EffortState, private val look: WaveLook, private val colors: VitaColors) {
    val cloth = Cloth(Moment)
    val ribbon = Ribbon()
    private val touch = WaveTouch()
    private val pull = WavePull()
    private var steps = state.steps
    private var worn = -1
    private var energy = 0f
    private var last = Float.NaN

    init {
        land()
    }

    private fun share() = if (state.levels.size < 2) 0.5f else state.place / state.levels.lastIndex

    /** The harder it thinks, the higher the wave stands, the quicker it flows and the more it carries. */
    private fun wear() {
        // In steps, so that not every frame makes a new one.
        val step = Math.round(energy * 24f)
        if (step == worn) return
        worn = step
        val much = step / 24f
        cloth.wear(look.copy(height = look.height * (0.42f + 0.98f * much), speed = look.speed * (0.55f + 1.1f * much * much), particles = look.particles * (0.15f + 1.35f * much), ribbon = look.ribbon * (0.7f + 0.4f * much)), colors)
        cloth.energy = much
    }

    private fun point() {
        touch.held = state.held
        // The wave rises over the bar. Its ends are too thin for that.
        touch.at = 0.1f + 0.8f * share()
        // What has no end has a light that never stops running along it.
        pull.busy = state.levels.endlessAt(state.place) > 0.5f
    }

    /** Everything where it belongs, without a way there. */
    fun land() {
        energy = state.levels.energyAt(state.place)
        wear()
        point()
        cloth.land(touch, pull)
    }

    fun go(seconds: Float) {
        energy += (state.levels.energyAt(state.place) - energy) * (1f - exp(-seconds * 9f))
        wear()
        point()
        val at = share()
        val speed = if (last.isNaN() || seconds <= 0f) 0f else ((at - last) / seconds).coerceIn(-3f, 3f)
        last = at
        if (state.steps != steps) {
            steps = state.steps
            cloth.step(1)
        }
        cloth.go(seconds, speed * 0.2f, touch, pull)
    }

    private companion object {
        /** Seconds into its way, where a wave stands well. */
        const val Moment = 5f
    }
}

/** What the level is said in: the ink of the page, that turns into the color of the wave. */
@Composable
internal fun waveInk(): Color {
    val colors = Vita.colors
    val light = Vita.light.body
    return remember(colors, light) { if (colors.dark) lerp(light, Color.White, 0.35f) else light.ink(0.09f) }
}

/**
 * The wave and the selected level share one animation, even when the keyboard changes the layout.
 * It sleeps while it is not [awake], out of sight or behind another app, and is a still picture without animations.
 */
@Composable
private fun Scene(state: EffortState, label: String, awake: Boolean, layout: EffortLayout) {
    val colors = Vita.colors
    val look = Vita.wave
    // Another model has levels of its own. The wave goes on from where it is.
    val swing = remember(look, colors) { Swing(state, look, colors) }
    swing.state = state
    val roll = remember(state) { Follow(state.index.toFloat()) }
    val awakeNow by rememberUpdatedState(awake)
    val flow = rememberFlow({ awakeNow && !state.motion.wavePaused }) { seconds ->
        val aim = state.index.toFloat()
        if (roll.at != aim || roll.speed != 0f) roll.step(aim, 27f, seconds, 0.002f)
        swing.go(seconds * state.motion.waveSpeed(quiet = !state.held))
        true
    }
    val ink = waveInk()
    val compact = layout != EffortLayout.Full
    val inline = layout == EffortLayout.Inline
    val compactTop = if (inline) 6.dp else 54.dp
    val top by animateDpAsState(
        if (compact) compactTop else WaveRoom,
        if (state.still) snap() else spring(1f, 520f), label = "effort wave room",
    )
    val width = if (inline) 0.4f else 1f
    val type = if (compact) Vita.type.title.copy(fontSize = 21.sp, lineHeight = 26.sp) else Vita.type.headline
    Column(
        Modifier.fillMaxWidth().flows(flow).drawWithCache {
            val rtl = layoutDirection == LayoutDirection.Rtl
            val shade = when {
                !inline -> null
                rtl -> Brush.horizontalGradient(0.52f to Color.Transparent, 0.73f to colors.sheet)
                else -> Brush.horizontalGradient(0.27f to colors.sheet, 0.48f to Color.Transparent)
            }
            onDrawBehind {
                flow.follow()
                if (state.still) swing.land()
                val stage = swing.cloth.stage
                stage.width = size.width
                // Keep the ribbon at its natural scale, even when only its centre fits above the slider.
                val folded = ((WaveRoom - top) / (WaveRoom - compactTop)).coerceIn(0f, 1f)
                stage.height = minOf(size.height, SceneHeight.toPx()) * (1f - folded) + 110.dp.toPx() * folded
                stage.dp = density
                stage.mirrored = rtl
                val center = if (inline) size.height / 2 else 27.dp.toPx()
                clipRect {
                    translate(top = (center - stage.height / 2) * folded) {
                        drawIntoCanvas { swing.ribbon.draw(it.nativeCanvas, swing.cloth.pose, stage) }
                    }
                    if (shade != null) drawRect(shade, alpha = folded)
                }
            }
        }.padding(start = 24.dp, top = top, end = 24.dp, bottom = if (compact) 2.dp else 10.dp)
            .clearAndSetSemantics {
                // With more than one choice the slider already announces its name and value.
                state.levels.singleOrNull()?.let { only ->
                    contentDescription = label
                    stateDescription = only.name
                }
            },
    ) {
        Text(label, Vita.type.small, Modifier.fillMaxWidth(width), color = colors.muted, maxLines = if (inline) 2 else 1)
        // Measure the names once. Crossing a level only moves the two visible labels. Their
        // shared height keeps the slider under the finger when a translation needs two lines.
        Layout(
            modifier = Modifier.fillMaxWidth(width).softEnds(),
            content = {
                state.levels.forEachIndexed { index, level ->
                    val energy = state.levels.energyAt(index.toFloat())
                    BasicText(
                        level.name, Modifier.fillMaxWidth(), maxLines = if (compact) 2 else 1, overflow = TextOverflow.Ellipsis,
                        style = type.copy(
                            brush = Brush.verticalGradient(listOf(colors.ink, lerp(colors.ink, ink, 0.25f + 0.75f * energy))),
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = if (compact) (-0.25).sp else (-0.9).sp,
                        ),
                    )
                }
            },
        ) { names, bounds ->
            val rows = names.map { it.measure(bounds) }
            val height = rows.maxOf { it.height }
            layout(rows.maxOf { it.width }, height) {
                val at = if (state.still || !awake) state.index.toFloat() else roll.at
                for (i in at.toInt()..minOf(at.toInt() + 1, rows.lastIndex)) {
                    val offset = i - at
                    if (abs(offset) >= 1f) continue
                    rows[i].placeWithLayer(0, 0) {
                        translationY = offset * height
                        alpha = 1f - abs(offset)
                    }
                }
            }
        }
    }
}

/** As high as the wave and the name are together, and where the words begin. The wave leaves them their room by itself. */
private val SceneHeight = 166.dp
private val WaveRoom = 90.dp

/** Names that roll by come out of nothing and go into nothing, without an edge that cuts them. */
private fun Modifier.softEnds(): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    drawRect(Ends, blendMode = BlendMode.DstIn)
}

private val Ends = Brush.verticalGradient(0f to Color.Transparent, 0.14f to Color.White, 0.9f to Color.White, 1f to Color.Transparent)
