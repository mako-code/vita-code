package dev.mako.vita.code.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import coil3.SingletonImageLoader
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.sign.PictureNote
import dev.mako.vita.code.ui.sign.SignChoice
import dev.mako.vita.code.ui.sign.SignKind
import dev.mako.vita.code.ui.sign.TileProject
import dev.mako.vita.code.ui.sign.keptPicture
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The tile of a project outside of the app, where nobody may be asked for its picture. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeptPictureTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val ref = AssetRef.projectIcon("mac", "/work/shop", null)
    private val project = TileProject("mac/shop", "Shop", null, ref)

    /** The cache of pictures outlives a run of the test. */
    private val revision = java.util.UUID.randomUUID().toString()

    private fun file(color: Int) = ByteArrayOutputStream().also { Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    private fun saved(revision: String, bytes: ByteArray) = SingletonImageLoader.get(app).diskCache!!.run {
        openEditor(imageKey(ref, revision))!!.run { fileSystem.write(data) { write(bytes) }; commit() }
    }

    @Test
    fun `a file this phone has is shown, and otherwise the stream`() = runBlocking {
        val graph = Graph(app, CoroutineScope(Dispatchers.Default))
        assertNull("never seen", graph.keptPicture(project))
        graph.tiles.keep(project.key, PictureNote(revision))
        assertNull("seen, but its file is gone", graph.keptPicture(project))
        saved(revision, file(Color.RED))
        val kept = graph.keptPicture(project)
        assertNotNull(kept)
        fun middle(picture: dev.mako.vita.code.ui.sign.KeptPicture?) = graph.tiles.still(app, project, "k", null, 98, true, picture).getPixel(49, 49)
        assertEquals(Color.RED, middle(kept))
        assert(middle(null) != Color.RED)
        graph.tiles.choose(listOf(project), SignChoice(SignKind.Wave))
        kotlinx.coroutines.delay(200)
        assertNull("the user chose the stream", graph.keptPicture(project))
    }
}
