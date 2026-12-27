package dev.mako.vita.code.ui.thread

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.theme.Vita

internal fun say(@StringRes id: Int, vararg details: Any): String = if (details.isEmpty()) Language.resources.getString(id) else Language.resources.getString(id, *details)

/** Asks for one line of text. An empty answer cannot be given. */
fun Navigator.askText(title: String, label: String, value: String, action: String, message: String? = null, onDone: (String) -> Unit) = sheet { close ->
    var text by remember { mutableStateOf(value) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    SheetBody(title, scrolls = true) {
        if (message != null) Text(message, Vita.type.small, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 16.dp), color = Vita.colors.muted)
        TextBox(text, { text = it }, label, Modifier.focusRequester(focus), keyboard = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done))
        Button(action, Modifier.fillMaxWidth().padding(top = 16.dp), enabled = text.isNotBlank()) {
            close()
            onDone(text.trim())
        }
    }
}

internal fun Context.copy(clip: ClipData) = getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)

/** Suppress the system clipboard preview for anything that could grant access. */
fun secretClip(text: String): ClipData = ClipData.newPlainText(null, text).apply {
    if (Build.VERSION.SDK_INT >= 33) description.extras = PersistableBundle().apply {
        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
    }
}

internal fun Context.copySecret(text: String) = copy(secretClip(text))
