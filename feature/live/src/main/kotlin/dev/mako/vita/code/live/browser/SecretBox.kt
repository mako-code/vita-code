package dev.mako.vita.code.live.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita

/** A field whose content stays hidden, for passwords a page asks for. */
@Composable
internal fun SecretBox(value: String, onChange: (String) -> Unit, label: String) = BasicTextField(
    value, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label },
    textStyle = Vita.type.body.copy(color = Vita.colors.ink), cursorBrush = SolidColor(Vita.colors.accent), singleLine = true,
    visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
    decorationBox = { field ->
        Box(Modifier.heightIn(min = 52.dp).background(Vita.colors.lifted, Shapes.field).padding(horizontal = 16.dp, vertical = 13.dp), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(label, Vita.type.body, color = Vita.colors.faint)
            field()
        }
    },
)
