package dev.mako.vita.code.review

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import dev.mako.vita.code.review.code.CodeActions
import dev.mako.vita.code.review.code.CodeInk
import dev.mako.vita.code.review.code.CodeState
import dev.mako.vita.code.review.code.CodeSurface
import dev.mako.vita.code.review.code.FindInCode
import dev.mako.vita.code.review.code.PageFind
import dev.mako.vita.code.review.code.rememberCodeInk
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.review.sourceFile
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The hit that is shown can be seen, however long the lines before it and its own line are. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoundInSightTest {
    private val words = "one two three four five six seven eight nine ten ".repeat(12)

    /** Many wide lines, one with a hit far aside behind tabs, and one that is as long as a packed script. */
    private val text = (1..400).joinToString("\n") {
        when (it) {
            250 -> "\t\t$words marmot"
            300 -> "x".repeat(60_000) + "marmot" + "y".repeat(60_000)
            else -> "$it $words"
        }
    }

    @Test
    fun `whether lines go on aside or wrap`() = OnePage().use { page ->
        val state = CodeState()
        val find = PageFind()
        lateinit var ink: CodeInk
        page.show {
            val files = remember { listOf(sourceFile("a.txt", text)) }
            ink = rememberCodeInk()
            FindInCode(find, files, state, ink)
            Box(Modifier.background(Vita.colors.ground)) { CodeSurface(files, state, remember { CodeActions() }, plain = true) }
        }
        /** How many points of the screen have the color of the hit that is shown. */
        fun seen(): Int {
            val root = page.views().first()
            val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(picture))
            System.getenv("VITA_PICTURES")?.let { File(it, "found-${page.graph.prefs[AppearancePrefs.codeWordBreak]}-${find.index}.png").outputStream().use { out -> picture.compress(Bitmap.CompressFormat.PNG, 90, out) } }
            val want = Color(ink.foundHere).compositeOver(ink.ground).toArgb()
            val points = IntArray(root.width * root.height).also { picture.getPixels(it, 0, root.width, 0, 0, root.width, root.height) }
            return points.count { point -> listOf(0, 8, 16).all { abs((point shr it and 255) - (want shr it and 255)) <= 3 } }
        }
        page.until { state.sections.isNotEmpty() }
        for (wrap in listOf(false, true)) {
            page.graph.prefs[AppearancePrefs.codeWordBreak] = wrap; page.turn(20)
            find.start()
            find.query = "marmot"
            page.until { find.total != null }; page.turn(60)
            assertEquals(2, find.total)
            for (which in listOf("one of them", "the other", "the first again")) {
                assertTrue("$which, lines ${if (wrap) "wrap" else "go on aside"}: ${seen()} points", seen() > 500)
                find.step(1); page.turn(60)
            }
            find.stop(); page.turn(20)
            assertEquals("nothing is marked any more", 0, seen())
        }
    }
}
