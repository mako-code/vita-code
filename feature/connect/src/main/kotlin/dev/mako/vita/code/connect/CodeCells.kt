package dev.mako.vita.code.connect

import android.content.ClipDescription
import android.content.ClipboardManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita

/**
 * One field that looks like six cells. It is complete the moment the last digit lands, so there is
 * nothing to confirm. [refusal] changes when a code was turned down; the cells shake it off.
 */
@Composable
internal fun CodeCells(
    code: String,
    onCode: (String) -> Unit,
    label: String,
    enabled: Boolean,
    refusal: Int,
    problem: String?,
    since: Long,
    modifier: Modifier = Modifier,
) {
    val colors = Vita.colors
    val view = LocalView.current
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val shake = remember { Animatable(0f) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(refusal) {
        if (refusal == 0) return@LaunchedEffect
        Haptics.reject(view)
        shake.animateTo(0f, keyframes {
            durationMillis = 380
            -9f at 50
            8f at 120
            -6f at 200
            3f at 290
        })
    }
    ClipboardCode(since) { if (enabled && code.isEmpty()) onCode(it) }
    BasicTextField(
        value = TextFieldValue(code, TextRange(code.length)),
        onValueChange = { next -> onCode(next.text.filter(Char::isDigit).take(CodeLength)) },
        modifier = modifier.fillMaxWidth().widthIn(max = 400.dp).focusRequester(focus).onFocusChanged { focused = it.isFocused }
            .graphicsLayer { translationX = shake.value * density }
            .semantics {
                contentDescription = label
                contentType = ContentType.SmsOtpCode
                if (problem != null) error(problem)
            },
        enabled = enabled,
        singleLine = true,
        cursorBrush = SolidColor(Color.Transparent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        decorationBox = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(CodeLength) { index ->
                    val next = focused && enabled && index == code.length
                    Box(
                        Modifier.weight(1f).heightIn(min = 60.dp).background(colors.raised, Shapes.tile).drawBehind {
                            if (!next) return@drawBehind
                            val width = 14.dp.toPx()
                            val height = 2.dp.toPx()
                            drawRoundRect(colors.ink, Offset((size.width - width) / 2, size.height - 14.dp.toPx()), Size(width, height), CornerRadius(height))
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(code.getOrNull(index)?.toString().orEmpty(), Vita.type.headline.copy(fontFeatureSettings = "tnum"), color = if (enabled) colors.ink else colors.muted, maxLines = 1)
                    }
                }
            }
        },
    )
}

/**
 * Takes the code from the clipboard when the user comes back from their mail. The clip's age and
 * type are checked first, because only reading the text itself makes Android say so on screen.
 */
@Composable
private fun ClipboardCode(since: Long, onCode: (String) -> Unit) {
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    var seen by remember { mutableStateOf(0L) }
    fun look() {
        val about = clipboard.primaryClipDescription ?: return
        if (about.timestamp <= since || about.timestamp == seen) return
        if (!about.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) && !about.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)) return
        seen = about.timestamp
        codeIn(clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text)?.let(onCode)
    }
    // The clipboard only answers once the window has focus again, a moment after the app is resumed.
    val view = LocalView.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { view.postDelayed({ look() }, 250) }
}
