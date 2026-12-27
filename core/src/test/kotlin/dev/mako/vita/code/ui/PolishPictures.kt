package dev.mako.vita.code.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.launch
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Each phase of the polish on two sheets, dark and light, when VITA_PICTURES names a folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h260dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PolishPictures {
    private val old = "can u make the settings page also fast like the list and check it on the phone pls"
    private val new = "Make the settings page scroll as smoothly as the chats list now does. Use the same approach, one state per row, and measure it on the Pixel."

    @Test
    fun phases() {
        val folder = File(System.getenv("VITA_PICTURES").also { assumeTrue(it != null) }!!)
        val field = TextFieldState(old)
        val state = PolishState { field.text.toString() }
        var dark by mutableStateOf(true)
        val room = Showroom { Stand(dark) { Box(Modifier.fillMaxSize().padding(horizontal = 12.dp), contentAlignment = Alignment.BottomCenter) { PolishBox(field, state, Modifier.padding(bottom = 24.dp)) } } }
        for (name in listOf("dark", "light")) {
            dark = name == "dark"
            room.frames(4)
            val strip = mutableListOf(room.picture())
            fun after(millis: Int) { room.millis(millis); strip += room.picture() }
            state.start()
            after(170); after(350); after(400); after(400); after(500); after(900); after(1_300)
            room.scope.launch { state.arrive { field.setTextAndPlaceCursorAtEnd(new) } }
            after(80); after(130); after(130); after(130); after(130); after(130); after(130); after(90); after(150); after(700)
            room.scope.launch { state.undo { field.setTextAndPlaceCursorAtEnd(old) } }
            after(80); after(130); after(600)
            sheet(File(folder.apply { mkdirs() }, "polish-$name.png"), strip, 3)
        }
        room.end()
    }

    private fun sheet(file: File, strip: List<Bitmap>, columns: Int) {
        val one = strip[0]
        val picture = Bitmap.createBitmap((one.width + 8) * columns, (one.height + 8) * ((strip.size + columns - 1) / columns), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture).apply { drawColor(Color.GRAY) }
        strip.forEachIndexed { index, it -> canvas.drawBitmap(it, (index % columns * (it.width + 8)).toFloat(), (index / columns * (it.height + 8)).toFloat(), null) }
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }
}
