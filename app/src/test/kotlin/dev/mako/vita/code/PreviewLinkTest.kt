package dev.mako.vita.code

import android.net.Uri
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A link to a page of a computer, followed from outside the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PreviewLinkTest {
    @Test fun `a completion opens only the last page of its chat or falls back to the chat`() = workday().use { mac ->
        withTestPhone {
            val host = join(mac)
            val thread = host.shell.value.threads.values.first { it.archivedAt == null && it.deletedAt == null }.id
            val url = "http://localhost:3000/"
            graph.previewReturns.remember(host, thread, url)
            val token = requireNotNull(graph.previewReturns.token(host, thread))
            fun open() = receive(android.content.Intent("dev.mako.vita.code.OPEN_PREVIEW",
                Uri.parse(dev.mako.vita.protocol.threadLink(host.id, thread))).putExtra("page", token))
            open()
            until("preview") { workspace.front == Route.LocalPreview(host.id, url, thread) }
            graph.previewReturns.remember(host, thread, "http://localhost:4000/")
            open()
            until("chat after the shortcut expires") { (workspace.front as? Route.Thread)?.threadId == thread }
        }
    }

    @Test
    fun `a link opens only a page of the computer, and asks first`() = workday().use { mac ->
        with(Phone()) {
            val host = join(mac)
            fun link(url: String) = "vitacode://environments/${host.id}/local-preview?url=${Uri.encode(url)}"
            fun previews() = listOfNotNull(workspace.front as? Route.LocalPreview)

            // Such a page would run with a way into every port of the computer.
            follow(link("https://attacker.example/"))
            until("the refusal") { sees("Can’t open this link") }
            assertEquals(emptyList<Route.LocalPreview>(), previews())
            assertFalse("nothing to choose, so one button: ${words()}", sees("Cancel"))
            tap("Close")
            turn(400)
            assertFalse(sees("Can’t open this link"))

            follow(link("http://0.0.0.0:3000/app"))
            until("the question") { sees("Open a page on ${StandInMac.Label}?") && sees("port 3000") }
            assertTrue("it shows where on that port: ${words()}", sees("http://localhost:3000/app"))
            assertEquals("nothing is open before the answer", emptyList<Route.LocalPreview>(), previews())
            tap("Cancel")
            turn(400)
            assertFalse(sees("Open a page on ${StandInMac.Label}?"))
            assertEquals(emptyList<Route.LocalPreview>(), previews())

            // A long address keeps its beginning and its end.
            follow(link("http://localhost:3000/admin/" + "a".repeat(400) + "/delete?all=1"))
            until("the question") { sees("Open a page on ${StandInMac.Label}?") }
            assertTrue("${words()}", sees("http://localhost:3000/admin/aaa") && sees("aaa/delete?all=1") && words().none { "a".repeat(200) in it })
            tap("Cancel")
            turn(400)

            follow(link("http://0.0.0.0:3000/app"))
            until("the question") { sees("Open a page on ${StandInMac.Label}?") }
            tap("Open")
            until("the page") { previews() == listOf(Route.LocalPreview(host.id, "http://localhost:3000/app")) }
            end()
        }
    }
}
