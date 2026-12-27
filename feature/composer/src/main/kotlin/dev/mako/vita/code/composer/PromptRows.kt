package dev.mako.vita.code.composer

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.SavedPrompt
import dev.mako.vita.code.data.SavedPrompts
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import kotlinx.coroutines.launch

/** One of the user's own prompts in the list that `/` opens. A touch puts it into the message, its dots or holding it lead to the rest. */
@Composable
internal fun PromptRow(row: MenuRow, prompt: SavedPrompt, modifier: Modifier, onPick: () -> Unit) {
    val colors = Vita.colors
    val prefs = LocalGraph.current.prefs
    val navigator = LocalNavigator.current
    val menus = LocalMenus.current
    val origin = rememberOrigin(16.dp, 6.dp)
    fun more() {
        fun say(id: Int) = Language.resources.getString(id)
        menus.open(
            Menu(
                MenuHead(row.title),
                groups = listOf(
                    listOf(
                        Act(say(if (prompt.pinned) CoreR.string.core_menu_unpin else CoreR.string.core_menu_pin),
                            icon = if (prompt.pinned) Icons.Unpin else Icons.Pin) {
                            SavedPrompts.pin(prefs, prompt.id, !prompt.pinned)
                        },
                        Act(say(R.string.composer_edit), icon = Icons.Pencil) { navigator.editPrompt(prompt) },
                    ),
                    listOf(Ask(say(R.string.composer_remove_4), say(R.string.composer_prompt_remove), say(R.string.composer_remove_4), icon = Icons.Trash) { SavedPrompts.remove(prefs, prompt.id) }),
                ),
            ),
            origin,
        )
    }
    Row(
        modifier.fillMaxWidth().menuOrigin(origin).touchRow(inset = 6.dp, onLongPress = { more() }, onClick = onPick).heightIn(min = 48.dp).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(row.icon, size = 19.dp, color = colors.muted)
        Column(Modifier.weight(1f).padding(vertical = 7.dp)) {
            Text(row.title, Vita.type.label, maxLines = 1)
            if (row.detail.isNotBlank()) Text(row.detail, Vita.type.small, color = colors.muted, maxLines = 1)
        }
        IconButton(Icons.More, stringResource(R.string.composer_prompt_more, row.title), tint = colors.muted) { more() }
    }
}

/** The name and the words of a prompt. */
private fun Navigator.editPrompt(prompt: SavedPrompt) = sheet { close ->
    val prefs = LocalGraph.current.prefs
    val name = rememberTextFieldState(prompt.name)
    val text = rememberTextFieldState(prompt.text)
    SheetBody(stringResource(R.string.composer_edit_prompt)) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            PromptField(name, stringResource(R.string.composer_name), 1)
            PromptField(text, stringResource(R.string.composer_prompt_words), 8)
            Text(stringResource(R.string.composer_variable_hint), Vita.type.small, color = Vita.colors.muted)
            Button(stringResource(R.string.composer_save), Modifier.fillMaxWidth().padding(top = 4.dp), enabled = text.text.isNotBlank()) {
                SavedPrompts.change(prefs, prompt.id, name.text.toString(), text.text.toString())
                close()
            }
        }
    }
}

/** What became of a filled prompt: it is in the message, the message is another one by now, or there is no message to put it in. */
internal enum class PromptLanding { Landed, Changed, Gone }

/** The sheet stays until [insert] has put the words somewhere. With `anyway` they go where the caret is. */
internal fun Navigator.fillPrompt(template: PromptTemplate, onCancel: () -> Unit, insert: (words: String, anyway: Boolean) -> PromptLanding) = sheet { close ->
    val fields = template.fields.associateWith { rememberTextFieldState() }
    var landing by remember { mutableStateOf<PromptLanding?>(null) }
    DisposableEffect(Unit) { onDispose { if (landing != PromptLanding.Landed) onCancel() } }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    fun words() = template.fill(fields.mapValues { it.value.text.toString() })
    fun put(anyway: Boolean) {
        val next = insert(words(), anyway)
        landing = next
        if (next == PromptLanding.Landed) close()
    }
    SheetBody(stringResource(R.string.composer_prompt_words)) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(template.source, Vita.type.body, maxLines = 4, color = Vita.colors.muted)
            fields.forEach { (name, state) -> PromptField(state, name, 3) }
            val filled = fields.values.all { it.text.isNotBlank() }
            val moved = landing == PromptLanding.Changed || landing == PromptLanding.Gone
            if (moved) Text(stringResource(R.string.composer_changed_meanwhile), Vita.type.small, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.rose)
            if (landing != PromptLanding.Gone) Button(stringResource(if (moved) R.string.composer_insert_at_cursor else R.string.composer_insert_prompt), Modifier.fillMaxWidth(), enabled = filled) { put(anyway = moved) }
            if (moved) Button(stringResource(R.string.composer_copy), Modifier.fillMaxWidth(), Tone.Quiet, filled) {
                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Prompt", words()))); close() }
            }
        }
    }
}

@Composable
private fun PromptField(state: TextFieldState, label: String, lines: Int) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val colors = Vita.colors
    Text(label, Vita.type.label, Modifier.padding(start = 4.dp), color = colors.muted)
    BasicTextField(
        state, Modifier.fillMaxWidth().background(colors.lifted, Shapes.field).padding(14.dp).semantics { contentDescription = label },
        textStyle = Vita.type.body.copy(color = colors.ink), cursorBrush = SolidColor(colors.accent),
        lineLimits = if (lines == 1) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(2, lines),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = true),
    )
}
