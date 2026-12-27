package dev.mako.vita.code.ui

import android.app.Application
import coil3.decode.DecodeResult
import coil3.decode.ImageSource
import coil3.request.Options
import coil3.svg.SvgDecoder
import coil3.toBitmap
import kotlinx.coroutines.runBlocking
import okio.Buffer
import okio.FileSystem
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The library that draws SVG pictures has to apply their own style sheets, which many diagrams are colored by. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SvgStyleTest {
    private fun color(style: String, body: String): String = runBlocking {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="20" height="20" viewBox="0 0 20 20"><style>$style</style>$body</svg>"""
        val source = ImageSource(Buffer().writeUtf8(svg), FileSystem.SYSTEM)
        val drawn: DecodeResult = SvgDecoder(source, Options(RuntimeEnvironment.getApplication())).decode()!!
        val picture = drawn.image.toBitmap()
        "%08x".format(picture.getPixel(picture.width / 2, picture.height / 2))
    }

    @Test
    fun `colors come from the style block`() {
        val box = """<rect class="box" id="one" width="20" height="20"/>"""
        assertEquals("ffff0000", color(".box { fill: #ff0000 }", box))
        assertEquals("ff00ff00", color("rect { fill: red } #one { fill: #00ff00 }", box))
        assertEquals("ff0000ff", color("<![CDATA[ .a, .box { fill: rgb(0 0 255) !important; stroke: none } ]]>", "<g>$box</g>"))
    }

    @Test
    fun `a style that is not understood leaves the picture there`() {
        assertEquals("ff123456", color("@namespace svg \"http://www.w3.org/2000/svg\"; svg|rect { stroke: red }", """<rect fill="#123456" width="20" height="20"/>"""))
        assertEquals("ff123456", color("@media (prefers-color-scheme: dark) { rect { fill: white } } :root { --a: red }", """<rect fill="#123456" width="20" height="20"/>"""))
    }

    @Test
    fun `words take their color from the style block too`() {
        fun words(style: String, attributes: String) = color(style, """<text x="-6" y="26" font-size="44" font-weight="900" $attributes>█</text>""")
        assertEquals("fff2f3f5", words(".name { fill: #f2f3f5; font-family: sans-serif }", "class=\"name\""))
        assertEquals("fff2f3f5", words("text { fill: #f2f3f5 }", ""))
        // Without a color of its own a word is black, here as in a browser, which puts nothing behind it either.
        assertEquals("ff000000", words("circle { fill: red }", ""))
    }
}
