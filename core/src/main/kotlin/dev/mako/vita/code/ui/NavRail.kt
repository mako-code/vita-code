package dev.mako.vita.code.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.motion.Passage
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.tour.LightShape
import dev.mako.vita.code.ui.tour.TourSpot
import dev.mako.vita.code.ui.tour.tourSpot
import kotlinx.coroutines.launch

/** A place of the app. One that is [apart] stands below a line of its own among the others. A [Passage] knows it by its [number], which is its index if it has none. */
data class Tab(val name: String, val icon: String, val apart: Boolean = false, val number: Int? = null)

/**
 * The label style of all tabs, small enough that no word of [names] breaks in a cell of [width]. They all
 * get the same size, so one long word in one language does not leave them uneven.
 */
@Composable
internal fun tabLabels(names: List<String>, width: Dp, density: Density): TextStyle {
    val style = Vita.type.small.copy(fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight(500), textAlign = TextAlign.Center)
    val measurer = rememberTextMeasurer()
    return remember(names, width, density, style) {
        val room = with(density) { width.toPx() }
        val widest = names.flatMap { it.split(' ') }.maxOfOrNull { measurer.measure(it, style, maxLines = 1, density = density).size.width } ?: 0
        val fit = if (widest > room) (room / widest).coerceAtLeast(LeastLabel) else 1f
        style.copy(fontSize = style.fontSize * fit, lineHeight = style.lineHeight * fit)
    }
}

/** Below this a label is no longer worth reading, and a word may break instead. */
private const val LeastLabel = 0.7f

val RailWidth = 88.dp
private val Cell = 84.dp

/** The places of the app in a wide window, with an indicator that stretches towards the one that was touched. While the settings are open beside it, they are marked instead. */
@Composable
fun NavRail(tabs: List<Tab>, current: Int, inSettings: Boolean, onNew: (Rect) -> Unit, onSettings: () -> Unit, modifier: Modifier = Modifier, foot: @Composable () -> Unit = {}, onSelect: (Int) -> Unit) {
    val colors = Vita.colors
    val top = remember { Animatable(current.toFloat()) }
    val bottom = remember { Animatable(current.toFloat()) }
    LaunchedEffect(current) {
        val lead = spring<Float>(dampingRatio = 0.85f, stiffness = 900f)
        val follow = spring<Float>(dampingRatio = 0.85f, stiffness = 330f)
        val down = current > top.value
        launch { top.animateTo(current.toFloat(), if (down) follow else lead) }
        launch { bottom.animateTo(current.toFloat(), if (down) lead else follow) }
    }
    val away by animateFloatAsState(if (inSettings) 1f else 0f, Springs.quick(), label = "settings")
    val plus = remember { arrayOf(Rect.Zero) }
    val new = stringResource(R.string.core_new_thread)
    val settings = stringResource(R.string.core_settings)
    // The rail keeps its width, so its labels grow less than the text people read.
    val density = LocalDensity.current
    val calm = Density(density.density, density.fontScale.coerceAtMost(1.15f))
    val style = tabLabels(tabs.map { it.name } + settings, RailWidth - 8.dp, calm)
    Column(
        modifier.width(RailWidth).fillMaxHeight().tourSpot(TourSpot.Bar, LightShape(0.dp)).statusBarsPadding().navigationBarsPadding().padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(56.dp).semantics { contentDescription = new }.onGloballyPositioned { plus[0] = it.boundsInRoot() }
                .press { onNew(plus[0]) }.background(colors.accent, Shapes.button),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Plus, size = 24.dp, color = colors.onAccent, stroke = 2.1f) }
        Spacer(Modifier.height(24.dp))
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).selectableGroup().drawBehind {
                val cell = Cell.toPx()
                val width = 56.dp.toPx()
                val height = 32.dp.toPx()
                val from = cell * top.value + 8.dp.toPx()
                val to = cell * bottom.value + 8.dp.toPx() + height
                drawRoundRect(colors.lifted, Offset((size.width - width) / 2, from), Size(width, to - from), CornerRadius(height / 2), alpha = 1f - away)
            },
        ) {
            tabs.forEachIndexed { index, tab ->
                RailItem(tab, index == current && !inSettings, Role.Tab, style, calm, { onSelect(index) }) {}
            }
        }
        foot()
        RailItem(Tab(settings, Icons.Gear), inSettings, Role.Button, style, calm, onSettings) {
            val width = 56.dp.toPx()
            val height = 32.dp.toPx()
            drawRoundRect(colors.lifted, Offset((size.width - width) / 2, 8.dp.toPx()), Size(width, height), CornerRadius(height / 2), alpha = away)
        }
    }
}

@Composable
private fun RailItem(tab: Tab, on: Boolean, kind: Role, style: TextStyle, calm: Density, onClick: () -> Unit, mark: DrawScope.() -> Unit) {
    val colors = Vita.colors
    val tint by animateColorAsState(if (on) colors.ink else colors.muted, label = "tab")
    Column(
        Modifier.fillMaxWidth().height(Cell).semantics(mergeDescendants = true) { role = kind; if (kind == Role.Tab || on) selected = on }.drawBehind(mark).press(onClick = onClick).padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.padding(top = 8.dp).height(32.dp), contentAlignment = Alignment.Center) { Icon(tab.icon, size = 23.dp, color = tint, stroke = if (on) 2f else 1.7f) }
        CompositionLocalProvider(LocalDensity provides calm) { Text(tab.name, style, color = tint, maxLines = 2) }
    }
}
