package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ServerConfig
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Where a tap on a link in a conversation leads. One test, since Compose keeps one dispatcher for each process. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThreadLinksTest {
    @Test fun `only a page of the computer opens with a way into it`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val connection = stage.host.connection
            @Suppress("UNCHECKED_CAST")
            (connection.javaClass.getDeclaredField("_config").apply { isAccessible = true }.get(connection) as MutableStateFlow<ServerConfig?>).value = ServerConfig()
            val links = ThreadLinks(stage.host, FeedModel(stage.host))

            fun preview(path: String): String? {
                val url = "https://github.com/team/mobile/$path"
                return links.chip(url, url)?.label
            }
            assertEquals("team/mobile #78", preview("pull/78"))
            assertEquals("team/mobile #21", preview("issues/21"))
            assertEquals("team/mobile · abcdef12", preview("commit/abcdef12345"))
            assertEquals("team/mobile · intro.md", preview("blob/main/docs/intro.md"))
            assertEquals(null, preview("pull/78#discussion"))
            assertEquals(null, links.chip("https://github.com/team/mobile/pull/78", "read this"))
            assertEquals(null, githubChip("https://github.com.example/team/mobile/pull/1", "https://github.com.example/team/mobile/pull/1"))
            assertTrue(links.onLink("http://localhost:3000/x?y=1"))
            assertTrue(links.onLink("http://0.0.0.0:5173"))
            assertEquals(listOf<Route>(Route.LocalPreview(connection.id, "http://localhost:3000/x?y=1", stage.host.threadId), Route.LocalPreview(connection.id, "http://localhost:5173/", stage.host.threadId)), stage.opened)
            stage.opened.clear()

            val pdf = "https://docs.example/road%20map.PDF?version=1#page=2"
            assertTrue(links.onLink(pdf))
            assertTrue(links.onLink("http://localhost:3000/document.pdf"))
            assertEquals(
                listOf<Route>(Route.WebPdf(pdf), Route.LocalPreview(connection.id, "http://localhost:3000/document.pdf", stage.host.threadId)),
                stage.opened,
            )
            stage.opened.clear()
            assertFalse(links.onLink("https://docs.example/a?name=plan.pdf"))
            assertFalse(links.onLink("http://docs.example/manual.pdf"))

            // Each of these reads as local to a pattern and loads a stranger's page.
            for (trick in listOf(
                "http://evil.com\\@localhost:3000/", "http://evil.com\\\\@localhost:3000/", "http://localhost@evil.com/",
                "http://localhost.evil.com:3000/", "http://evil.com#@localhost:3000/", "HTTP://EVIL.COM\\@127.0.0.1/",
            )) {
                assertFalse(trick, links.onLink(trick))
                assertEquals(trick, emptyList<Route>(), stage.opened)
            }
        } finally {
            stage.end()
        }
    }
}
