package dev.mako.vita.code.settings

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.ui.play.FindPicture
import dev.mako.vita.code.ui.play.Look
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PetLife
import dev.mako.vita.code.ui.play.rememberShades
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.play.Finds
import dev.mako.vita.protocol.play.WearId
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PetPortraitTest {
    @Test
    fun `only the locally drawn picture goes to the chooser`() {
        lateinit var share: suspend () -> Intent
        val page = StrandPage {
            val colors = Vita.colors
            val wave = Vita.wave.colors
            val shades = rememberShades()
            val context = androidx.compose.ui.platform.LocalContext.current
            share = {
                portraitChooser(context) {
                    val room = RoomArt(Pet.Soot, Look(1), shades, wave, colors.muted.toArgb(), 0.67f, false)
                    portrait(context, room, colors, "Pebble", "Level 12")
                }
            }
        }
        page.ready()
        val chooser = runBlocking { share() }
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("image/png", send.type)
        assertNull(send.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags)
        val uri = send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!
        assertEquals("content", uri.scheme)
        val bytes = page.root.context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(1080, picture.width)
        assertEquals(1080, picture.height)
        System.getenv("VITA_PICTURES")?.let { File(it).mkdirs(); File(it, "portrait.png").writeBytes(bytes) }
        page.end()
    }

    @Test
    @Config(qualifiers = "w1050dp-h1500dp-mdpi")
    fun `every pet fits the shore`() {
        val page = StrandPage {
            val wave = Vita.wave.colors
            val colors = Vita.colors
            val shades = rememberShades()
            androidx.compose.foundation.layout.Column {
                Pet.entries.chunked(3).forEach { line ->
                    androidx.compose.foundation.layout.Row {
                        line.forEach { pet ->
                            val room = RoomArt(pet, Look(pet.ordinal % 4), shades, wave, colors.muted.toArgb(), (pet.ordinal % 7) / 6f, false)
                            val life = PetLife(true).apply { change { rise = 1f } }
                            Box(Modifier.size(350.dp, 214.dp).clipToBounds()) {
                                RoomFinds((0..3).associate { Finds.all[(pet.ordinal * 4 + it) % Finds.all.size].id to (10L - it) })
                                androidx.compose.foundation.layout.Spacer(Modifier.fillMaxSize().drawBehind {
                                    translate(0f, 151f) { room.draw(drawContext.canvas.nativeCanvas, life, size.width, density) }
                                })
                            }
                        }
                    }
                }
            }
        }
        page.ready()
        page.shot("pets")
        page.end()
    }

    private fun picture(file: String, name: String, pet: Pet, dark: Boolean, rtl: Boolean = false) {
        val folder = System.getenv("VITA_PICTURES") ?: return
        lateinit var draw: () -> Bitmap
        val page = StrandPage(font = 2f, dark = dark, rtl = rtl) {
            val context = androidx.compose.ui.platform.LocalContext.current
            val colors = Vita.colors
            val room = RoomArt(pet, Look(2, setOf(WearId("beanie"), WearId("glasses"))), rememberShades(), Vita.wave.colors, colors.muted.toArgb(), 0.44f, rtl)
            val detail = context.getString(CoreR.string.room_level, 25)
            draw = { portrait(context, room, colors, name, detail) }
        }
        page.ready()
        val picture = draw()
        File(folder).mkdirs()
        File(folder, "portrait-$file.png").outputStream().use { out -> picture.compress(Bitmap.CompressFormat.PNG, 100, out) }
        picture.recycle()
        page.end()
    }

    @Test @Config(qualifiers = "de-w320dp-h760dp-xhdpi")
    fun `a long name on paper`() = picture("de", "Kieselstein vom Strand", Pet.Kelp, dark = false)

    @Test @Config(qualifiers = "ja-w320dp-h760dp-xhdpi")
    fun `a Japanese name`() = picture("ja", "こもれび", Pet.Tod, dark = true)

    @Test @Config(qualifiers = "w320dp-h760dp-xhdpi")
    fun `a name from right to left`() = picture("rtl", "لوز", Pet.Soot, dark = false, rtl = true)

    @Test
    @Config(qualifiers = "w480dp-h768dp-xhdpi")
    fun `everything a pet brings home`() {
        val page = StrandPage {
            androidx.compose.foundation.layout.Column {
                Finds.all.chunked(5).forEach { group ->
                    androidx.compose.foundation.layout.Row {
                        group.forEach { find -> FindPicture(find.id, Modifier.size(96.dp)) }
                    }
                }
            }
        }
        page.ready()
        page.shot("collection")
        page.end()
    }
}
