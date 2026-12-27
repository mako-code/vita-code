package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws rows of Home under a finger, and the way of a menu out of one and back, into VITA_PICTURES. */
abstract class HoldRowPictures(private val light: Boolean) {
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)
    private val tail = if (light) "-light" else ""

    @Before fun wanted() = assumeTrue(folder != null)

    private fun Phone.look(): Bitmap = activity.window.decorView.let { root -> Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) } }
    private fun Phone.row(title: String) = stops().last { title in it.says() }.boundsInRoot

    /** The pictures below each other, [across] beside each other. */
    private fun save(name: String, all: List<Bitmap>, across: Int = 1) {
        val gap = 24
        val wide = all.maxOf { it.width }
        val lines = all.chunked(across)
        val sheet = Bitmap.createBitmap((wide + gap) * across, lines.sumOf { line -> line.maxOf { it.height } + gap }, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(if (light) Color.WHITE else Color.BLACK) }
        var y = 0f
        for (line in lines) {
            line.forEachIndexed { index, one -> canvas.drawBitmap(one, (index * (wide + gap)).toFloat(), y, null) }
            y += line.maxOf { it.height } + gap
        }
        folder!!.mkdirs()
        File(folder, "$name$tail.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun with(set: Day.() -> Unit, last: String, look: Phone.() -> Unit) = Day().use { day ->
        day.set()
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = if (light) ThemeMode.Light else ThemeMode.Dark
            join(day.mac)
            until("the threads") { sees(last) }
            turn(2_500)
            look()
            end()
        }
    }

    /** The row with this title under a finger, and what is around it. */
    private fun Phone.held(title: String, more: Int = 90): Bitmap {
        val row = row(title)
        val at = Offset(row.center.x, row.top + 60f)
        val hand = Hand(this)
        hand.down(at)
        repeat(42) { frame() }
        val picture = look()
        hand.cancel(at)
        turn(700)
        val top = (row.top - 90).toInt().coerceAtLeast(0)
        return Bitmap.createBitmap(picture, 0, top, picture.width, (row.bottom + more).toInt().coerceAtMost(picture.height) - top)
    }

    protected fun rows() = with({
        first(); second(); works("c", "Shipping for islands", "p", 1, "Reading the price list"); asks("d", "Emails in dark mode", "w", 2, "npm run emails"); results(read = false)
        rests("e", "Search by colour", "w", 3 * 1_440, "It is done"); rests("f", "Colours of the footer", "w", 3 * 1_440 + 9, "It is done"); rests("g", "Checkout plan", "s", 3 * 1_440 + 20, "It is done")
    }, "Receipt as PDF") {
        save("held-lit", listOf("Emails in dark mode", "Faster settings page", "Shipping for islands", "Receipt as PDF", "Round the tax once").map { held(it, if (it.startsWith("Emails")) 440 else if (it.startsWith("Receipt")) 260 else 90) })
        follow("vitacode://threads"); turn(900)
        save("held-older", listOf("Search by colour", "Colours of the footer", "Checkout plan").map { held(it) })
    }

    protected fun way() = with({ first(); results() }, "Receipt as PDF") {
        save("held-alone", listOf(held("Faster settings page")))
        val row = row("Faster settings page")
        val at = Offset(row.center.x, row.top + 60f)
        fun part() = look().let { Bitmap.createBitmap(it, 0, (row.top - 40).toInt(), it.width, 460) }
        val hand = Hand(this)
        hand.down(at)
        val way = ArrayList<Bitmap>()
        while (!sees("Rename")) { frame(); way += part(); if (way.size > 2) way.removeAt(0) }
        repeat(14) { frame(); way += part() }
        hand.up(at); turn(700)
        activity.onBackPressedDispatcher.onBackPressed()
        repeat(20) { way += part(); repeat(2) { frame() } }
        save("menu-way", way, across = 4)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HoldRowsDarkPictures : HoldRowPictures(light = false) {
    @Test fun pictures() = rows()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HoldRowsLightPictures : HoldRowPictures(light = true) {
    @Test fun pictures() = rows()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HoldWayDarkPictures : HoldRowPictures(light = false) {
    @Test fun pictures() = way()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HoldWayLightPictures : HoldRowPictures(light = true) {
    @Test fun pictures() = way()
}
