package dev.mako.vita.code.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.icon.IconPlay
import dev.mako.vita.code.ui.icon.Moves
import dev.mako.vita.code.ui.icon.MovingIcon
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w420dp-h900dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MovingIconTest {
    private val signs = Moves.keys.toList()

    /** How many points of two pictures are clearly not the same. */
    private fun apart(a: Bitmap, b: Bitmap): Int {
        val one = IntArray(a.width * a.height).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        val two = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return one.indices.count { abs((one[it] shr 8 and 255) - (two[it] shr 8 and 255)) > 24 }
    }

    @Composable
    private fun Grid(cell: @Composable (String) -> Unit) = Stand(true) { Column { signs.chunked(8).forEach { some -> Row { some.forEach { cell(it) } } } } }

    @Test fun `every sign that moves stands as it is drawn, moves, and stands so again`() {
        val play = IconPlay()
        val plain = Showroom { Grid { Icon(it, Modifier.padding(8.dp), 32.dp, Color.White) } }
        val rest = plain.picture()
        plain.end()
        val room = Showroom { Grid { MovingIcon(it, play, Modifier.padding(8.dp), 32.dp) { Color.White } } }
        assertEquals("at rest", 0, apart(rest, room.picture()))
        play.play()
        room.millis(90)
        val moved = room.picture()
        signs.forEachIndexed { index, _ ->
            val x = index % 8 * 96
            val y = index / 8 * 96
            fun cell(of: Bitmap) = Bitmap.createBitmap(of, x, y, 96, 96)
            assertTrue("sign $index moves", apart(cell(rest), cell(moved)) > 6)
        }
        room.millis(1_400)
        assertEquals("afterwards", 0, apart(rest, room.picture()))
        room.end()
    }

    @Test fun `with animations off nothing moves and a new sign is there at once`() {
        val play = IconPlay()
        var copied by mutableStateOf(false)
        val room = Showroom(still = true) { Stand(true) { MovingIcon(if (copied) Icons.Check else Icons.Copy, play, size = 48.dp) { Color.White } } }
        val rest = room.picture()
        play.play()
        repeat(4) { room.frames(); assertEquals(0, apart(rest, room.picture())) }
        copied = true
        room.frames(4)
        val check = Showroom { Stand(true) { Icon(Icons.Check, size = 48.dp, color = Color.White) } }
        assertEquals(0, apart(check.picture(), room.picture()))
        check.end()
        room.end()
    }

    @Test fun `a change taken back half way ends where it was, without a leap`() {
        var on by mutableStateOf(false)
        val room = Showroom { Stand(true) { MovingIcon(if (on) Icons.Pause else Icons.Play, size = 96.dp) { Color.White } } }
        val rest = room.picture()
        on = true
        room.millis(110)
        val half = room.picture()
        assertTrue(apart(rest, half) > 100)
        on = false
        room.frames(2)
        assertTrue("goes on from there", apart(half, room.picture()) < apart(rest, half))
        room.millis(1_200)
        assertEquals(0, apart(rest, room.picture()))
        room.end()
    }

    @Test fun `a new color and a movement compose nothing`() {
        val play = IconPlay()
        var ink by mutableStateOf(Color.White)
        var composed = 0
        val room = Showroom { Stand(true) { SideEffect { composed++ }; MovingIcon(Icons.Trash, play, size = 48.dp) { ink } } }
        val before = composed
        val rest = room.picture()
        play.play()
        ink = Color.Red
        room.millis(200)
        assertTrue(apart(rest, room.picture()) > 20)
        assertEquals(before, composed)
        room.end()
    }

    @Test fun `what goes on moves until it is done and then finishes its round`() {
        var busy by mutableStateOf(false)
        val room = Showroom { Stand(true) { MovingIcon(Icons.Refresh, busy = busy, size = 48.dp) { Color.White } } }
        val rest = room.picture()
        busy = true
        room.millis(2_000)
        val one = room.picture()
        room.millis(200)
        assertTrue(apart(one, room.picture()) > 20)
        busy = false
        room.millis(1_600)
        assertEquals(0, apart(rest, room.picture()))
        room.end()
    }

    @Test fun `a direction turns round where people read from the right, and a check does not`() {
        fun picture(sign: String, direction: LayoutDirection): Bitmap {
            val room = Showroom { CompositionLocalProvider(LocalLayoutDirection provides direction) { Column { Icon(sign, size = 420.dp, color = Color.White) } } }
            return room.picture().also { room.end() }
        }
        fun Bitmap.turned() = Bitmap.createBitmap(this, 0, 0, width, width, android.graphics.Matrix().apply { setScale(-1f, 1f) }, true)
        fun Bitmap.field() = Bitmap.createBitmap(this, 0, 0, width, width)
        val back = picture(Icons.Back, LayoutDirection.Ltr)
        assertTrue(apart(back.turned(), picture(Icons.Back, LayoutDirection.Rtl).field()) < 400)
        assertFalse(apart(back.field(), picture(Icons.Back, LayoutDirection.Rtl).field()) < 400)
        assertEquals(0, apart(picture(Icons.Check, LayoutDirection.Ltr), picture(Icons.Check, LayoutDirection.Rtl)))
    }

    /** Each movement as a line of moments, to look at when VITA_PICTURES names a folder. */
    @Test fun film() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val changes = listOf(Icons.Copy to Icons.Check, Icons.Play to Icons.Pause, Icons.Pin to Icons.Unpin, Icons.Eye to Icons.EyeOff, Icons.Folder to Icons.FolderOpen)
        val rows = signs.map { it to null } + changes
        rows.chunked(17).forEachIndexed { sheet, some ->
            val play = IconPlay()
            var on by mutableStateOf(false)
            val room = Showroom { Stand(true) { Column(Modifier.background(Vita.colors.sheet)) { some.forEach { (sign, next) -> MovingIcon(if (on && next != null) next else sign, play, Modifier.padding(8.dp), 36.dp) { Color.White } } } } }
            val moments = listOf(0, 30, 60, 90, 130, 180, 240, 310, 400, 520, 800)
            val strip = Bitmap.createBitmap(104 * moments.size, 900 * 2, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(strip)
            var now = 0
            moments.forEachIndexed { index, at ->
                if (index == 1) { play.play(); on = true }
                room.millis(at - now); now = at
                canvas.drawBitmap(Bitmap.createBitmap(room.picture(), 0, 0, 104, 1800), 104f * index, 0f, null)
            }
            java.io.File(System.getenv("VITA_PICTURES")!!, "moving-$sheet.png").outputStream().use { strip.compress(Bitmap.CompressFormat.PNG, 100, it) }
            room.end()
        }
    }

    /** The signs of the menus at the sizes they are used in, on every ground and for both directions of reading. */
    @Test fun sizes() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val some = listOf(
            Icons.Settle, Icons.Archive, Icons.Check, Icons.Read, Icons.Unread, Icons.Snooze, Icons.Wake, Icons.Pin, Icons.Unpin, Icons.Rename, Icons.NewTitle, Icons.MoveComputer, Icons.Organize, Icons.Group, Icons.Share,
            Icons.Guest, Icons.Changes, Icons.Terminal, Icons.Now, Icons.Agents, Icons.PullRequest, Icons.FromHere, Icons.ReportBack, Icons.CatchUp, Icons.DraftReply, Icons.Help, Icons.Queue, Icons.Reply, Icons.Back, Icons.Trash,
        )
        val room = Showroom {
            Column {
                for (dark in listOf(true, false)) dev.mako.vita.code.ui.theme.VitaTheme(dark) {
                    @Composable fun Grid(ground: Color, ink: Color, size: Int) = Column(Modifier.background(ground).padding(horizontal = 6.dp, vertical = 4.dp)) {
                        some.chunked(15).forEach { line -> Row { line.forEach { Icon(it, Modifier.padding(horizontal = (27 - size).dp / 2, vertical = 4.dp), size.dp, ink) } } }
                    }
                    val colors = Vita.colors
                    for (size in listOf(17, 20, 22, 24)) Grid(colors.sheet, colors.ink, size)
                    Grid(colors.sheet, colors.muted, 20)
                    Grid(colors.accent, colors.onAccent, 20)
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { Grid(colors.sheet, colors.ink, 20) }
                }
            }
        }
        room.shot("sizes")
        room.end()
    }
}
