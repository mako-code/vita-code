package dev.mako.vita.code.review

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.os.TransactionTooLargeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowClipboardManager

/** Refuses what a real phone can't hand over in one piece, in the way it does. */
@Implements(ClipboardManager::class)
class NarrowClipboard : ShadowClipboardManager() {
    @Implementation
    public override fun setPrimaryClip(clip: ClipData) {
        val text = clip.getItemAt(0).text
        if (text == "broken") throw RuntimeException(IllegalStateException())
        if (text.length > 1024 * 1024 - 8 * 1024) throw RuntimeException(TransactionTooLargeException())
        super.setPrimaryClip(clip)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, shadows = [NarrowClipboard::class])
class CopyContentsTest {
    @Test
    fun `a file too long for the clipboard says so and leaves what was copied before`() = OnePage().use { page ->
        val clipboard = page.app.getSystemService(ClipboardManager::class.java)
        Links.copyContents(page.app, page, "words")
        assertEquals("words", clipboard.primaryClip!!.getItemAt(0).text.toString())
        Links.copyContents(page.app, page, "x".repeat(1024 * 1024))
        assertEquals("words", clipboard.primaryClip!!.getItemAt(0).text.toString())
        assertEquals(2, page.toasts.distinct().size)
        assertEquals(say(R.string.review_contents_copied), page.toasts.first())
        assertThrows("anything else is not about the length", RuntimeException::class.java) { Links.copyContents(page.app, page, "broken") }
        Unit
    }
}
