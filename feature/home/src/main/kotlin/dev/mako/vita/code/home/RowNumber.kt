package dev.mako.vita.code.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import dev.mako.vita.code.ui.LocalScreenKeys
import dev.mako.vita.code.ui.theme.Vita

/** While Ctrl is held the number of a thread is drawn where its time stands. It takes no room of its own, so no row moves. */
@Composable
internal fun Modifier.numbered(row: ThreadRow): Modifier {
    val number = LocalScreenKeys.current.numbers.of(row.environmentId, row.threadId) ?: return this
    val measurer = rememberTextMeasurer(1)
    val style = Vita.type.value.copy(color = Vita.colors.ink, fontWeight = FontWeight(600))
    // With large text the time stands below the name, at the start of its line.
    val left = (LocalLayoutDirection.current == LayoutDirection.Ltr) == (LocalDensity.current.fontScale >= LargeText)
    return drawWithContent {
        val digit = measurer.measure("$number", style)
        drawText(digit, topLeft = Offset(if (left) 0f else size.width - digit.size.width, (size.height - digit.size.height) / 2))
    }
}
