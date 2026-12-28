package dev.mako.vita.code.live

import dev.mako.vita.code.data.outsideIntent
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A name that a page or a computer gave a download never decides where on this phone it is written. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveFilesTest {
    @Test fun `a download stays in the folder for shared files`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "outgoing")
        val prefs = File(context.filesDir, "prefs.json").apply { writeText("{}") }
        val names = listOf("../../files/prefs.json", "..\\..\\files\\prefs.json", "/etc/hosts", "..", ".", "", "a/../../b.txt",
            "report\u0000.pdf", "x".repeat(400) + ".zip", "report.pdf", "Q3 report (final).pdf")
        for (name in names) {
            val chooser = context.outsideIntent(name, "application/octet-stream", share = true) { file ->
                assertEquals(name, root.canonicalFile, file.canonicalFile.parentFile!!.parentFile)
                assertTrue(name, file.name.length <= 120 && file.name.isNotEmpty())
                if (name.startsWith("report.") || name.startsWith("Q3")) assertEquals(name, file.name)
                file.writeText("downloaded")
            }
            assertEquals(android.content.Intent.ACTION_CHOOSER, chooser?.action)
            assertEquals("The app’s own file is as it was after “$name”", "{}", prefs.readText())
        }
    }
}
