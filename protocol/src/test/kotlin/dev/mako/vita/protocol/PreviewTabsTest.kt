package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewTabsTest {
    private fun json(text: String) = WireJson.parseToJsonElement(text) as JsonObject

    private fun tab(id: String, url: String, runtime: String = "server") =
        """{"threadId":"t","tabId":"$id","navStatus":{"_tag":"Success","url":"$url","title":""},"canGoBack":false,"canGoForward":false,"runtime":"$runtime","updatedAt":"2026-12-22T00:00:0$id.000Z"}"""

    private fun event(type: String, revision: Int, id: String, more: String = "", epoch: String = "e") =
        json("""{"type":"$type","threadId":"t","tabId":"$id","createdAt":"x","serverEpoch":"$epoch","revision":$revision$more}""")

    @Test
    fun `an event that beat the list is kept`() {
        val tabs = PreviewTabs("t")
        tabs.event(event("opened", 5, "2", ""","snapshot":${tab("2", "http://b/")}"""))
        tabs.list(json("""{"serverEpoch":"e","revision":4,"sessions":[${tab("1", "http://a:8080/x")},${tab("3", "http://c/", "desktop")}]}"""))
        assertEquals(listOf("1", "2"), tabs.state.tabs.map { it.tabId })
        assertEquals("a:8080", tabs.state.tabs[0].title)
        assertEquals("2", tabs.state.latest?.tabId)
        tabs.event(event("closed", 6, "1"))
        tabs.event(event("closed", 6, "2"))
        assertEquals(listOf("2"), tabs.state.tabs.map { it.tabId })
        assertTrue(tabs.event(event("closed", 1, "2", epoch = "other")))
    }

    @Test
    fun `reads typed addresses`() {
        assertEquals("https://example.com/", webAddress("example.com"))
        assertEquals("http://localhost:5173/a", webAddress(" localhost:5173/a"))
        assertEquals("https://example.com:8080/", webAddress("example.com:8080"))
        assertNull(webAddress("mailto:a@b.c"))
        assertNull(webAddress("javascript:alert(1)"))
        assertNull(webAddress(""))
    }

    @Test
    fun `knows the machine's own pages`() {
        assertEquals("http://localhost:3000/x?y=1", loopbackAddress("http://0.0.0.0:3000/x?y=1"))
        assertEquals("http://localhost:3000/", loopbackAddress("http://[::]:3000"))
        assertEquals("http://app.localhost:5173/", loopbackAddress("http://app.localhost:5173"))
        assertEquals("http://127.0.0.2:8080/", loopbackAddress("http://127.0.0.2:8080"))
        assertNull(loopbackAddress("https://example.com"))
        assertNull(loopbackAddress("file:///etc/passwd"))
        assertEquals("http://localhost:3000/", localPreviewAddress("http://0.0.0.0:3000"))
        assertNull("a preview is never a page of the open web", localPreviewAddress("https://example.com"))
        assertNull(localPreviewAddress("http://example.com\\@localhost:3000/"))
    }

    @Test
    fun `only the machine's own pages stay in the view that reaches its localhost`() {
        for (own in listOf("http://localhost:3000/", "https://localhost/", "http://app.localhost:5173/a", "http://127.0.0.1:8080/", "http://127.9.9.9/", "http://[::1]:3000/")) assertTrue(own, isLocalPage(own))
        val elsewhere = listOf(
            "https://example.com/", "http://localhost.example.com/", "http://localhost:3000@example.com/", "http://example.com\\@localhost/", "http://127.0.0.1.nip.io/",
            "http://127.1/", "http://127.0.0.256/", "http://192.168.1.4:3000/", "http://0.0.0.0:3000/", "http://[::]:3000/", "about:blank", "data:text/html,x", "file:///etc/passwd", "",
        )
        for (other in elsewhere) assertFalse(other, isLocalPage(other))
    }

    @Test
    fun `opens only this environment's own documents`() {
        val base = "https://mac.example:4000/"
        assertEquals("https://mac.example:4000/api/assets/a.pdf?s=1", previewPdf("http://127.0.0.1:4773/api/assets/a.pdf?s=1", base))
        assertNull(previewPdf("https://evil.example/api/assets/a.pdf", base))
        assertNull(previewPdf("http://127.0.0.1/api/assets/a.png", base))
    }

    @Test
    fun `follows the tunnel setting and the policy`() {
        assertTrue(allowsPreviewTunnel(ServerConfig.of(json("""{"settings":{"enablePreviewTunnel":true}}"""))))
        assertFalse(allowsPreviewTunnel(ServerConfig.of(json("""{"settings":{"enablePreviewTunnel":false}}"""))))
        assertFalse(allowsPreviewTunnel(ServerConfig.of(json("""{"settings":{"enablePreviewTunnel":true},"managedPolicy":{"limits":{"previewTunnel":false}}}"""))))
    }

    @Test
    fun `names a download without letting it leave its folder`() {
        assertEquals("a b.csv", downloadName("http://x/y", "attachment; filename*=UTF-8''a%20b.csv"))
        assertEquals("r.txt", downloadName("http://x/y", "attachment; filename=\"r.txt\""))
        assertEquals("report.pdf", downloadName("http://x/files/report.pdf?z=1", null))
        assertEquals("_.._etc", downloadName("http://x/", "attachment; filename=\"/../etc\""))
        assertEquals("download", downloadName("http://x/", null))
    }

    @Test
    fun `a long download keeps its ending and whole characters`() {
        fun named(name: String) = downloadName("http://x/y", "attachment; filename=\"$name\"")
        val fits = "a".repeat(116) + ".pdf"
        assertEquals(fits, named(fits))
        assertEquals(fits, named("a".repeat(117) + ".pdf"))
        assertEquals("a".repeat(116) + ".PDF", downloadName("http://x/files/${"a".repeat(300)}.PDF?z=1", null))
        // The picture takes two characters, and the cut would fall between them.
        assertEquals("a".repeat(115) + ".pdf", named("a".repeat(115) + "😀b.pdf"))
        assertEquals("a".repeat(114) + "😀.pdf", named("a".repeat(114) + "😀b.pdf"))
        assertEquals("a".repeat(119), named("a".repeat(119) + "😀b"))
        assertEquals("資".repeat(116) + ".pdf", downloadName("http://x/y", "attachment; filename*=UTF-8''${"%E8%B3%87".repeat(200)}.pdf"))
        assertEquals("no space or dot is left before the ending", "a".repeat(114) + ".pdf", named("a".repeat(114) + " .bcd.pdf"))
        assertEquals("what is too long for an ending is cut", "a." + "b".repeat(118), named("a." + "b".repeat(200)))
    }
}
