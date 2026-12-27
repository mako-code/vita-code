package dev.mako.vita.code.ui.dock

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Squircle
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita

/**
 * Two things to do with what the page shows, and a line to say something about it. The line has the bar's
 * whole width above the buttons where its words would not fit beside them, as with large text.
 */
@Composable
internal fun DockActions(form: DockForm.Actions) {
    val colors = Vita.colors
    Layout(
        modifier = Modifier.fillMaxWidth().padding(9.dp),
        content = {
            form.field?.let { field ->
                Box(Modifier.layoutId(Field).acts(field).heightIn(min = 48.dp).padding(horizontal = 15.dp), contentAlignment = Alignment.CenterStart) {
                    Text(field.name, Vita.type.body, color = colors.muted, maxLines = 2)
                }
            }
            form.second?.let { Action(it, false) }
            form.main?.let { Action(it, true) }
        },
    ) { parts, constraints ->
        val gap = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val field = parts.find { it.layoutId == Field }
        val buttons = parts.filter { it !== field }
        val wants = buttons.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val gaps = gap * (buttons.size - 1).coerceAtLeast(0)
        val beside = field != null && field.maxIntrinsicWidth(Constraints.Infinity) + (if (buttons.isEmpty()) 0 else gap) + wants.sum() + gaps <= width
        // Beside words the buttons are as wide as their own, and else they share the bar. Too long for that, they stand below each other.
        val each = if (buttons.isEmpty()) 0 else (width - gaps) / buttons.size
        val apart = !beside && wants.any { it > each }
        val placed = buttons.mapIndexed { index, one -> one.measure(Constraints.fixedWidth(if (beside) wants[index] else if (apart) width else each)) }
        val taken = if (beside) placed.sumOf { it.width } + gaps + (if (buttons.isEmpty()) 0 else gap) else 0
        val words = field?.measure(Constraints.fixedWidth(width - taken))
        val low = if (apart) placed.sumOf { it.height } + gap * (placed.size - 1) else placed.maxOfOrNull { it.height } ?: 0
        val top = if (beside || words == null) 0 else words.height + if (placed.isEmpty()) 0 else gap / 2
        val height = maxOf(top + low, words?.height ?: 0)
        layout(width, height) {
            words?.placeRelative(0, if (beside) (height - words.height) / 2 else 0)
            var x = if (beside) taken.let { width - it + gap } else 0
            var y = top
            // The main one stands on top where they are below each other.
            for (one in if (apart) placed.reversed() else placed) {
                one.placeRelative(x, y)
                if (apart) y += one.height + gap else x += one.width + gap
            }
        }
    }
}

private const val Field = "field"
private val ActionShape = Squircle(21.dp)

@Composable
private fun Modifier.acts(act: DockAct): Modifier {
    val origin = rememberOrigin(21.dp, 0.dp)
    return menuOrigin(origin).press(act.enabled) { act.menu?.invoke(origin) ?: act.run() }
}

@Composable
private fun Action(act: DockAct, main: Boolean) {
    val colors = Vita.colors
    Box(
        Modifier.acts(act).heightIn(min = 48.dp).background(if (main && act.enabled) colors.accent else colors.lifted, ActionShape).padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) { Text(act.name, Vita.type.label.copy(textAlign = TextAlign.Center), color = if (!act.enabled) colors.faint else if (main) colors.onAccent else colors.ink, maxLines = 2) }
}
