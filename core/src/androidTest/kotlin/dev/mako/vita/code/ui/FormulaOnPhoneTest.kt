package dev.mako.vita.code.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdOptions
import dev.mako.vita.protocol.parseMarkdown
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The engine for formulas is native, so only a phone can say whether it draws. */
@RunWith(AndroidJUnit4::class)
class FormulaOnPhoneTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun language() = Language.start(context, Prefs(File(context.cacheDir, "prefs.json"), CoroutineScope(Dispatchers.Unconfined)))

    private fun inked(tex: String, display: Boolean): Int = runBlocking {
        val formula = Formulas.load(context, tex, display, Color.BLACK)
        assertNull("$tex: ${formula.problem}", formula.problem)
        assertNotNull(formula.layout)
        val renderer = Formulas.renderer(formula.layout!!, 60f)
        val picture = Bitmap.createBitmap(renderer.widthPx.toInt() + 2, renderer.totalHeightPx.toInt() + 2, Bitmap.Config.ARGB_8888)
        renderer.draw(Canvas(picture))
        val pixels = IntArray(picture.width * picture.height).also { picture.getPixels(it, 0, picture.width, 0, 0, picture.width, picture.height) }
        pixels.count { Color.alpha(it) > 128 }
    }

    @Test
    fun aFormulaInALineIsDrawn() {
        val words = parseMarkdown("So \$E = mc^2\$", MdOptions(math = true)).single() as MdBlock.Paragraph
        val formula = words.text.single { it.math }
        assertEquals("E = mc^2", formula.text.trim())
        assertTrue(inked(formula.text, formula.display) > 200)
    }

    @Test
    fun aFormulaOnItsOwnLinesIsDrawn() {
        val block = parseMarkdown("\$\$\n\\frac{a}{\\sqrt{b}} + \\sum_{i=0}^{n} x_i\n\$\$", MdOptions(math = true)).single() as MdBlock.Math
        assertTrue(inked(block.tex, true) > 400)
    }

    @Test
    fun aBrokenFormulaSaysWhy() = runBlocking {
        val formula = Formulas.load(context, "\\frac{a", true, Color.BLACK)
        assertNull(formula.layout)
        assertTrue(formula.problem!!.isNotEmpty())
    }
}
