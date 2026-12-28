package dev.mako.vita.code.composer

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.namedPress
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ModelOption
import dev.mako.vita.protocol.RuntimeModeChoice
import kotlinx.serialization.json.JsonPrimitive

/** Keep permissions and planning together at the end. Large type can use a whole row. */
@Composable
internal fun RunButtons(content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 4.dp)) { children, bounds ->
        val gap = 8.dp.roundToPx()
        val minWidth = 128.dp.toPx() * fontScale
        val groups = when {
            bounds.maxWidth < 2 * minWidth + gap -> children.chunked(1)
            children.size == 3 && bounds.maxWidth >= 3 * minWidth + 2 * gap -> listOf(children)
            children.size % 2 == 1 -> listOf(children.take(1)) + children.drop(1).chunked(2)
            else -> children.chunked(2)
        }
        val rows = groups.map { group ->
            val width = (bounds.maxWidth - gap * (group.size - 1)) / group.size
            // A full-width button can put both labels on one line. Only siblings need a shared height.
            if (group.size == 1) listOf(group.single().measure(Constraints.fixedWidth(width)))
            else {
                val height = group.maxOf { it.minIntrinsicHeight(width) }
                group.map { it.measure(Constraints.fixed(width, height)) }
            }
        }
        val height = rows.sumOf { it.first().height } + gap * (rows.size - 1)
        layout(bounds.maxWidth, height) {
            var top = 0
            for (row in rows) {
                row.forEachIndexed { index, cell -> cell.placeRelative(index * (cell.width + gap), top) }
                top += row.first().height + gap
            }
        }
    }
}

@Composable
internal fun AccessButton(mode: String, was: String?, open: Boolean, onClick: () -> Unit) {
    val full = RuntimeModeChoice.of(mode).label
    val current = when (mode) {
        "approval-required" -> stringResource(R.string.composer_mode_asks)
        "auto-accept-edits" -> stringResource(R.string.composer_mode_edits)
        "auto" -> stringResource(R.string.composer_mode_auto)
        else -> full
    }
    val state = stringResource(if (open) R.string.composer_unfolded else R.string.composer_folded)
    RunButton(
        stringResource(R.string.composer_permissions), current, was,
        name = stringResource(R.string.composer_what_the_agent_may_do),
        state = listOfNotNull(full, was, state).joinToString(", "), expanded = open, onClick = onClick,
    )
}

@Composable
private fun switchText(on: Boolean) = stringResource(if (on) CoreR.string.core_on else CoreR.string.core_off)

@Composable
internal fun PlanButton(plan: Boolean, was: String?, onClick: () -> Unit) {
    val note = stringResource(R.string.composer_the_agent_proposes_a_plan_and_waits)
    val value = switchText(plan)
    RunButton(
        stringResource(R.string.composer_plan_first), value, was,
        state = listOfNotNull(value, was, note).joinToString(", "), switch = plan, onClick = onClick,
    )
}

@Composable
internal fun OptionButton(option: ModelOption, was: String?, onChange: (JsonPrimitive) -> Unit) {
    if (option.isSwitch && option.id == "fastMode") {
        RunButton(option.label, switchText(option.on), was, switch = option.on) { onChange(JsonPrimitive(!option.on)) }
        return
    }
    val menus = LocalMenus.current
    val origin = rememberOrigin(16.dp, 8.dp)
    val byDefault = stringResource(R.string.composer_default_2)
    val off = switchText(false)
    val on = switchText(true)
    val value = when {
        !option.isSwitch -> option.chosen?.label ?: byDefault
        option.on -> on
        else -> off
    }
    RunButton(option.label, value, was, Modifier.menuOrigin(origin)) {
        // Keep a deliberate second tap for provider permissions, including boolean options.
        val choices = if (option.isSwitch) listOf(
            Act(off, chosen = !option.on) { onChange(JsonPrimitive(false)) },
            Act(on, chosen = option.on) { onChange(JsonPrimitive(true)) },
        ) else option.choices.orEmpty().filter { it.id !in option.typedOnly }.map { choice ->
            val detail = choice.description ?: if (choice.default) byDefault else null
            Act(choice.label, detail, chosen = choice.id == option.chosen?.id) { onChange(JsonPrimitive(choice.id)) }
        }
        menus.open(Menu(MenuHead(option.label, option.description), groups = listOf(choices), hint = was), origin)
    }
}

/** The action, current value and previously selected value form one screen reader stop. */
@Composable
private fun RunButton(
    title: String, value: String, was: String?, modifier: Modifier = Modifier,
    name: String = title, state: String = listOfNotNull(value, was).joinToString(", "),
    switch: Boolean? = null, expanded: Boolean = false, onClick: () -> Unit,
) {
    val colors = Vita.colors
    val active = expanded || switch == true
    val accent = if (colors.dark) colors.teal else lerp(colors.teal, colors.ink, 0.32f)
    val background = if (active) accent.copy(alpha = 0.13f) else colors.ink.copy(alpha = 0.06f)
    Row(
        modifier.semantics {
            stateDescription = state
            if (switch != null) toggleableState = ToggleableState(switch)
        }.namedPress(name, role = if (switch == null) Role.Button else Role.Switch, onClick = onClick)
            .heightIn(min = 52.dp).background(background, Shapes.button).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Layout(modifier = Modifier.weight(1f).padding(end = 4.dp), content = {
            Text(title, Vita.type.tiny, color = colors.ink.copy(alpha = 0.74f))
            Text(value, Vita.type.label, color = if (was != null || active) accent else colors.ink)
        }) { (name, setting), bounds ->
            val room = bounds.copy(minWidth = 0, minHeight = 0)
            val label = name.measure(room)
            val detail = setting.measure(room)
            val inline = bounds.maxWidth >= 206.dp.roundToPx() && label.width + detail.width + 12.dp.roundToPx() <= bounds.maxWidth
            val height = if (inline) maxOf(label.height, detail.height) else label.height + detail.height
            layout(bounds.maxWidth, height) {
                if (inline) {
                    label.placeRelative(0, (height - label.height) / 2)
                    detail.placeRelative(bounds.maxWidth - detail.width, (height - detail.height) / 2)
                } else {
                    label.placeRelative(0, 0)
                    detail.placeRelative(0, label.height)
                }
            }
        }
        val progress by animateFloatAsState(if (active) 1f else 0f, Springs.quick(), label = "run control")
        if (switch == null) {
            Icon(Icons.Chevron, Modifier.graphicsLayer { rotationZ = 180f * progress }, size = 16.dp, color = colors.muted)
        } else {
            Box(Modifier.size(24.dp, 14.dp).drawBehind {
                val t = progress.coerceIn(0f, 1f)
                val radius = size.height / 2
                val x = radius + (size.width - size.height) * if (layoutDirection == LayoutDirection.Rtl) 1f - t else t
                drawRoundRect(lerp(colors.ink.copy(alpha = 0.2f), accent, t), cornerRadius = CornerRadius(radius))
                drawCircle(lerp(colors.ink, colors.sheet, t), radius - 2.dp.toPx(), Offset(x, radius))
            })
        }
    }
}
