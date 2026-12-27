package dev.mako.vita.code.composer

import android.app.Application
import android.net.Uri
import dev.mako.vita.code.data.AttachmentFiles
import dev.mako.vita.code.data.UploadLimit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PickedTypeTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `TypeScript picked on the phone is a file and a film stays a film`() {
        val app = RuntimeEnvironment.getApplication()
        fun picked(name: String) = runBlocking {
            val uri = Uri.parse("content://phone/$name")
            shadowOf(app.contentResolver).registerInputStream(uri, "words".byteInputStream())
            importUri(app, AttachmentFiles(folder.root), uri, false, UploadLimit(1_000))
        }
        for (name in listOf("App.ts", "vite.config.mts")) assertEquals(name, "application/octet-stream", picked(name).mimeType)
        assertEquals("video/mp4", picked("a.mp4").mimeType)
    }
}
