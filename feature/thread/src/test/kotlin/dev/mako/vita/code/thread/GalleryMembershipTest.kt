package dev.mako.vita.code.thread

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.KnownPictures
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.PictureFiles
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.PictureSource
import dev.mako.vita.protocol.SeenPicture
import dev.mako.vita.protocol.Shell
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryMembershipTest : GalleryScene() {
    private fun ThreadStage.cached(shell: Shell, days: Int = 1, child: Boolean = false) {
        show(shell, Script().apply { turn("Hello"); done() }.state())
        link(Link.Connecting)
        val key = ThreadKey(host.environmentId, if (child) "child" else "u")
        val today = LocalDate.now().atTime(12, 0).atZone(ZoneId.systemDefault())
        val file = Shots.page("cached-gallery", 320, 240, false, 120f)
        val pictures = List(days) { day ->
            val name = "cached-$day.png"
            val picture = SeenPicture(
                PictureSource.File(key.threadId, "/$name"), name, "p$day", (days - day).toLong(),
                today.minusDays(day.toLong()).toInstant().toEpochMilli(), "m$day", size = MediaSize(320, 240), shown = true,
            )
            file.copyTo(PictureFiles.copy(graph.context, key, picture.id), overwrite = true)
            picture
        }
        runBlocking {
            graph.environments.pictures.update(key) {
                KnownPictures(key.threadId, parent = if (child) "u" else null, pictures = pictures.reversed())
            }
        }
    }

    @Test fun `a saved wall waits for the cached thread list and restores the same day`() = with(stage()) {
        val saved = shells().copy(live = false)
        cached(saved, days = 8, child = true)
        var showing by mutableStateOf(true)
        over = {
            val pages = rememberSaveableStateHolder()
            if (showing) pages.SaveableStateProvider("gallery") { PicturesScreen(Route.Pictures()) }
        }
        fun days() = words().filter { it.startsWith("cached-") }
        until { all -> all.any { it.startsWith("cached-0.png") } }
        scroll(root.height * 1.6f)
        val before = days()
        assertTrue(before.toString(), before.isNotEmpty() && before.none { it.startsWith("cached-0.png") })
        showing = false
        turn(200)
        val index = graph.environments.pictures.known.value
        set(Shell())
        showing = true
        turn(800)
        assertTrue(days().isEmpty())
        assertFalse("No pictures yet" in words())
        set(saved)
        until { all -> all.any { it.startsWith("cached-") } }
        assertEquals(before, days())
        assertSame(index, graph.environments.pictures.known.value)
    }

    @Test fun `a child picture follows its root through removal and archival without an index update`() = with(stage()) {
        val shell = shells()
        val root = shell.threads.getValue("u")
        val without = shell.copy(threads = shell.threads - "u")
        cached(without, child = true)
        over = { PicturesScreen(Route.Pictures()) }
        until { "No pictures yet" in it }
        val index = graph.environments.pictures.known.value
        fun shown() = until { all -> all.any { it.startsWith("cached-0.png") } }
        fun hidden() = until { all -> "No pictures yet" in all && all.none { it.startsWith("cached-") } }
        set(shell)
        shown()
        set(shell.copy(threads = shell.threads + ("u" to root.copy(archivedAt = 1))))
        hidden()
        set(shell)
        shown()
        set(without)
        hidden()
        assertSame(index, graph.environments.pictures.known.value)
    }

    /** Tap as soon as the tile is offered, without waiting for another refresh of the gallery. */
    private fun ThreadStage.openCached() {
        until { all -> all.any { it.startsWith("cached-0.png") } }
        tap(words().first { it.startsWith("cached-0.png") }, wait = 0)
        until { "Save" in it }
    }

    @Test fun `the first tap in a chat gallery opens the displayed set of pictures`() = with(stage()) {
        cached(shells().copy(live = false), days = 2)
        link(Link.Off)
        val key = ThreadKey(host.environmentId, "u")
        over = { PicturesScreen(Route.Pictures(key.environmentId, key.threadId, "")) }
        openCached()
        assertTrue("1 of 2" in words())
        goBack()
        until { all -> "Save" !in all && all.any { it.startsWith("cached-1.png") } }
        runBlocking {
            graph.environments.pictures.update(key) { before ->
                before?.copy(pictures = before.pictures.takeLast(1))
            }
        }
        until { all -> all.none { it.startsWith("cached-1.png") } }
        openCached()
        assertFalse("1 of 2" in words())
    }

    @Test fun `disabling a computer closes the viewer and hides its cached pictures in both galleries`() = with(stage()) {
        val saved = shells().copy(live = false)
        cached(saved)
        link(Link.Off)
        val computers = graph.environments.connections.value
        over = { PicturesScreen(Route.Pictures()) }
        openCached()
        runBlocking { graph.environments.setEnabled(host.environmentId, false) }
        // The stage supplies the cached shell directly, bypassing the connection's reducer.
        set(saved)
        assertSame(computers, graph.environments.connections.value)
        until { all -> "Save" !in all && "No pictures yet" in all && all.none { it.startsWith("cached-") } }
        over = { PicturesScreen(Route.Pictures(host.environmentId, "u", "")) }
        until { all -> "This phone can’t reach the computer this thread is on." in all && all.none { it.startsWith("cached-") } }
    }
}
