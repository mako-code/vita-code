package dev.mako.vita.code.home

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.namedPress
import dev.mako.vita.code.ui.sign.fewLetters
import dev.mako.vita.code.ui.sign.oneEmoji
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.IssueLink
import dev.mako.vita.protocol.ProjectIcon
import dev.mako.vita.protocol.PullRequestLink
import dev.mako.vita.protocol.ThreadGroup
import dev.mako.vita.protocol.groupName
import dev.mako.vita.protocol.keyAmong
import dev.mako.vita.protocol.shownState

/** Asks before something is lost, and always tells how it ended, also when the sheet is swiped away. */
internal fun Navigator.ask(title: String, message: String, action: String, onClosed: (Boolean) -> Unit) = sheet { close ->
    val answer = remember { booleanArrayOf(false) }
    DisposableEffect(Unit) { onDispose { onClosed(answer[0]) } }
    SheetBody(title) {
        Text(message, Vita.type.body, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(start = 4.dp, end = 4.dp, bottom = 20.dp), color = Vita.colors.muted)
        Button(action, Modifier.fillMaxWidth(), tone = Tone.Danger) {
            answer[0] = true
            close()
        }
        Button(stringResource(R.string.home_cancel), Modifier.fillMaxWidth().padding(top = 8.dp), tone = Tone.Quiet, onClick = close)
    }
}

internal fun Navigator.explain(title: String, message: String) = sheet {
    SheetBody(title) { Text(message, Vita.type.body, Modifier.padding(horizontal = 4.dp).padding(bottom = 12.dp), color = Vita.colors.muted) }
}

internal fun Navigator.choosePull(title: String, pulls: List<PullRequestLink>, onOpen: (PullRequestLink) -> Unit) = sheet { close ->
    SheetBody(title) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).widened()) {
            pulls.forEach { pull ->
                ValueRow(pull.snapshot?.title?.ifEmpty { null } ?: stringResource(R.string.home_menu_pull, pull.number), stringResource(pullState(pull.shownState))) {
                    close()
                    onOpen(pull)
                }
            }
        }
    }
}

internal fun Navigator.chooseIssue(title: String, issues: List<IssueLink>, onOpen: (IssueLink) -> Unit) = sheet { close ->
    SheetBody(title) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).widened()) {
            issues.forEach { issue ->
                val key = issue.keyAmong(issues)
                ValueRow(issue.title.ifBlank { key }, key.takeIf { issue.title.isNotBlank() }) {
                    close()
                    onOpen(issue)
                }
            }
        }
    }
}

/** Rows bring their own room at the sides, so in a sheet they reach beyond what it keeps free. */
internal fun Modifier.widened(by: Dp = 16.dp) = layout { measurable, constraints ->
    val more = by.roundToPx()
    val placed = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + more * 2, maxWidth = constraints.maxWidth + more * 2))
    layout(constraints.maxWidth, placed.height) { placed.place(-more, 0) }
}

@StringRes
internal fun pullState(state: String) = when (state) {
    "draft" -> R.string.home_pull_draft
    "merged" -> R.string.home_pull_merged
    "closed" -> R.string.home_pull_closed
    else -> R.string.home_pull_open
}

private class GroupColor(val id: String, val argb: Long, @param:StringRes val label: Int)

private val groupColors = listOf(
    GroupColor("gray", 0xFF8E8E94, R.string.home_color_gray),
    GroupColor("red", 0xFFE5484D, R.string.home_color_red),
    GroupColor("orange", 0xFFF76B15, R.string.home_color_orange),
    GroupColor("amber", 0xFFFFB224, R.string.home_color_amber),
    GroupColor("yellow", 0xFFF0D000, R.string.home_color_yellow),
    GroupColor("lime", 0xFF99D52A, R.string.home_color_lime),
    GroupColor("green", 0xFF30A46C, R.string.home_color_green),
    GroupColor("emerald", 0xFF29A383, R.string.home_color_emerald),
    GroupColor("teal", 0xFF12A594, R.string.home_color_teal),
    GroupColor("cyan", 0xFF00A2C7, R.string.home_color_cyan),
    GroupColor("sky", 0xFF4CB8E8, R.string.home_color_sky),
    GroupColor("blue", 0xFF3E8BFF, R.string.home_color_blue),
    GroupColor("indigo", 0xFF5B5BD6, R.string.home_color_indigo),
    GroupColor("violet", 0xFF6E56CF, R.string.home_color_violet),
    GroupColor("purple", 0xFF8E4EC6, R.string.home_color_purple),
    GroupColor("fuchsia", 0xFFAB4ABA, R.string.home_color_fuchsia),
    GroupColor("pink", 0xFFD6409F, R.string.home_color_pink),
    GroupColor("rose", 0xFFE54666, R.string.home_color_rose),
)

/** The color a person gave a project or group, which is the one place where color is theirs to choose. */
internal fun chosenColor(name: String?): androidx.compose.ui.graphics.Color? = groupColors.find { it.id == name }?.let { androidx.compose.ui.graphics.Color(it.argb) }

/** Colors to look at instead of their names. The chosen one has a ring. */
@Composable
private fun ColorChoice(chosen: String, modifier: Modifier, onChoose: (String) -> Unit) {
    val ring = Vita.colors.ink
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, maxItemsInEachRow = 6) {
        groupColors.forEach { one ->
            val fill = checkNotNull(chosenColor(one.id))
            val round by animateFloatAsState(if (chosen == one.id) 1f else 0f, Springs.bouncy(), label = "color")
            Spacer(
                Modifier.namedPress(stringResource(one.label), role = Role.RadioButton, selected = chosen == one.id) { onChoose(one.id) }.size(48.dp).drawBehind {
                    drawCircle(fill, 14.dp.toPx())
                    if (round > 0f) drawCircle(ring, 14.dp.toPx() + 4.dp.toPx() * round, style = Stroke(2.dp.toPx()), alpha = round.coerceAtMost(1f))
                },
            )
        }
    }
}

internal fun Navigator.editGroup(group: ThreadGroup, onSave: (ThreadGroup) -> Unit) = sheet { close ->
    var name by remember { mutableStateOf(group.name) }
    var kind by remember { mutableStateOf(if (group.icon?.kind == "emoji") 1 else if (group.icon?.kind == "monogram") 2 else 0) }
    var emoji by remember { mutableStateOf(group.icon?.emoji.orEmpty()) }
    var text by remember { mutableStateOf(group.icon?.text ?: group.name.filter(Char::isLetterOrDigit).take(1).uppercase()) }
    var color by remember { mutableStateOf(group.icon?.color ?: "blue") }
    val icon = when (kind) {
        1 -> oneEmoji(emoji)?.let { ProjectIcon("emoji", emoji = it) }
        2 -> fewLetters(text)?.let { ProjectIcon("monogram", text = it, color = color) }
        // An icon chosen on a computer stays, since this phone has no pictures to choose from.
        else -> group.icon?.takeIf { it.kind == "lucide" }
    }
    val wanted = groupName(name)
    SheetBody(stringResource(R.string.home_group_edit)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            TextBox(name, { name = it }, stringResource(R.string.home_group_name))
            Segments(listOf(stringResource(R.string.home_group_plain), stringResource(R.string.home_group_emoji), stringResource(R.string.home_group_letters)), kind, Modifier.padding(vertical = 16.dp)) { kind = it }
            if (kind == 1) TextBox(emoji, { emoji = it }, stringResource(R.string.home_one_emoji))
            if (kind == 2) {
                TextBox(text, { text = it }, stringResource(R.string.home_two_letters))
                ColorChoice(color, Modifier.padding(top = 12.dp)) { color = it }
            }
        }
        Button(stringResource(R.string.home_save), Modifier.fillMaxWidth().padding(top = 20.dp), enabled = wanted != null && (kind == 0 || icon != null)) {
            close()
            onSave(group.copy(name = checkNotNull(wanted), icon = icon))
        }
    }
}
