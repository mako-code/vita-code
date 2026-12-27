package dev.mako.vita.code.composer

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.toArgb
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ApprovalOption
import dev.mako.vita.protocol.TurnItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun Stage.hasInk(text: String, ink: Int): Boolean {
    val bounds = place(text)
    val pixels = Bitmap.createBitmap(bounds.width.toInt(), bounds.height.toInt(), Bitmap.Config.ARGB_8888)
    window().draw(Canvas(pixels).apply { translate(-bounds.left, -bounds.top) })
    return (0 until pixels.height).any { y -> (0 until pixels.width).any { x -> pixels.getPixel(x, y) == ink } }
}

internal class ApprovalInkBugsTest : WritingTest() {
    @Test
    fun `lasting approvals and warnings are dim until the command is read`() = with(stage) {
        val option = ApprovalOption("acceptAlways", "Allow every time", "Applies to future requests")
        val item = TurnItem("a", "approval_request", "t", ordinal = 1, status = "in_progress", updatedAt = 0,
            requestKind = "command", prompt = "echo step\n".repeat(40), options = listOf(option))
        val answering = Answering(scope, "Office")
        var faint = 0
        show {
            faint = Vita.colors.faint.toArgb()
            ApprovalCard(item, null, 1, true, answering) {}
        }
        shot("approval-unread")
        assertFalse(canTap(option.label))
        assertTrue(hasInk(option.label, faint))
        assertTrue(hasInk(option.warning!!, faint))
    }
}
