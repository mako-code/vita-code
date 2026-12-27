package dev.mako.vita.code.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.play.grow.LevelMoment
import dev.mako.vita.protocol.play.BadgeId
import dev.mako.vita.protocol.play.FindId
import dev.mako.vita.protocol.play.News
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h440dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LevelMomentTest {
    private fun StrandPage.lines() = semantics.semanticsOwner.getAllSemanticsNodes(true).flatMap { node -> node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }

    /** All that is said until nothing is left, each once. */
    private fun StrandPage.told(): List<String> {
        val all = ArrayList<String>()
        repeat(120) {
            turn(4)
            lines().singleOrNull()?.let { if (all.lastOrNull() != it) all += it }
        }
        assertEquals("nothing stays", emptyList<String>(), lines())
        return all
    }

    private fun strip(name: String, high: Int, frames: Int, page: StrandPage) {
        val strip = Bitmap.createBitmap(page.root.width, frames * high, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(strip)
        repeat(frames) {
            page.turn(14)
            canvas.save()
            canvas.clipRect(0, it * high, strip.width, (it + 1) * high)
            canvas.drawBitmap(page.picture(), 0f, it * high.toFloat(), null)
            canvas.restore()
        }
        System.getenv("VITA_PICTURES")?.let {
            File(it).mkdirs()
            File(it, "$name.png").outputStream().use { out -> strip.compress(Bitmap.CompressFormat.PNG, 100, out) }
        }
    }

    private fun page(news: MutableSharedFlow<News>, wide: Int, font: Float = 1f, dark: Boolean = true, rtl: Boolean = false) =
        StrandPage(font = font, dark = dark, rtl = rtl) { Box(Modifier.padding(16.dp)) { LevelMoment(news, Modifier.width(wide.dp)) } }.also { it.ready() }

    private fun MutableSharedFlow<News>.much() {
        for (one in listOf(News.Level("soot", 9), News.Level("soot", 10), News.Form("soot", 1), News.Found(FindId("sock")), News.Earned(BadgeId("grownups"), 1), News.Earned(BadgeId("grown"), 1))) tryEmit(one)
    }

    @Test
    fun `one line says what is new in whole words, and what does not fit is not counted`() {
        val news = MutableSharedFlow<News>(extraBufferCapacity = 8)
        val page = page(news, 176)
        news.much()
        assertEquals(listOf("Level 10 · Soot has grown · 2 achievements"), page.told())
        news.tryEmit(News.Earned(BadgeId("firstwords"), 1))
        assertEquals(listOf("Achievement: First words"), page.told())
        news.tryEmit(News.Level("soot", 11))
        news.tryEmit(News.Earned(BadgeId("firstwords"), 1))
        assertEquals(listOf("Level 11 · Achievement: First words"), page.told())
        news.much()
        strip("moment", 64, 12, page)
        page.end()
    }

    @Test
    @Config(qualifiers = "de-w320dp-h160dp-xhdpi")
    fun `a narrow gap still announces the whole line`() {
        val news = MutableSharedFlow<News>(extraBufferCapacity = 8)
        val page = page(news, 128, 2f, dark = false, rtl = true)
        news.tryEmit(News.Earned(BadgeId("firstwords"), 1))
        page.turn(32)
        assertEquals(listOf("Erfolg: Erste Worte"), page.lines())
        page.turn(140)
        news.much()
        strip("moment-large", 160, 12, page)
        page.end()
    }
}
