package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalServersTest {
    private val found = localServers(WireJson.parseToJsonElement("""{"servers":[
        {"url":"http://localhost:9229/","processName":"node"},
        {"url":"http://localhost:5173/","processName":"vite","terminal":{"threadId":"t","terminalId":"one"}},
        {"url":"http://127.0.0.1:5173/","processName":"vite"},
        {"url":"http://localhost:8080/","agent":{"threadId":"other"}},
        {"url":"https://evil.example:3000/"}, {"url":7}, "nothing"
    ]}"""))

    @Test fun onlyPagesOfTheComputerItselfAreServersAndEachPortOnce() {
        assertEquals(listOf(9229, 5173, 8080), found.map { it.port })
        assertEquals("t" to "one", found[1].threadId to found[1].terminalId)
        assertEquals("other", found[2].threadId)
        assertEquals(emptyList<LocalServer>(), localServers(null))
    }

    @Test fun whatThisChatHasStartedComesFirst() = assertEquals(listOf(5173, 8080, 9229), found.nearest("t").map { it.port })

    @Test fun onlyChatOwnedServersWithMatchingPortsAndRealProcessIdsCanStop() {
        fun pid(details: String) = localServers(WireJson.parseToJsonElement("""{"servers":[{"url":"http://localhost:3000/", $details}]}""")).single().stopPid
        assertEquals(123, pid(""""port":3000,"pid":123,"terminal":{"threadId":"t","terminalId":"one"}"""))
        assertEquals(456, pid(""""port":3000,"pid":456,"agent":{"threadId":"t"}"""))
        assertNull(pid(""""port":3000,"pid":123"""))
        assertNull(pid(""""port":3001,"pid":123,"agent":{"threadId":"t"}"""))
        for (invalid in listOf("0", "-1", "null", "2147483648")) {
            assertNull(pid(""""port":3000,"pid":$invalid,"agent":{"threadId":"t"}"""))
        }
    }

    @Test fun aScriptGetsItsOwnPageOnceItsPortAnswers() {
        assertEquals("http://localhost:8080/admin", found.pageOf("t", "one", "http://localhost:8080/admin"))
        // Nothing listens there yet. What the terminal itself has started is still a page to offer.
        assertEquals("http://localhost:5173/", found.pageOf("t", "one", "http://localhost:4000/"))
        assertNull(found.pageOf("t", "two", "http://localhost:4000/"))
        assertNull(found.pageOf("t", "two", "https://evil.example/"))
    }

    @Test fun aPortOrAnAddressCanBeTyped() {
        for (typed in listOf("3000", ":3000", " localhost:3000 ", "http://localhost:3000", "127.0.0.1:3000")) assertEquals(typed, 3000, typedLocalPage(typed)?.let(::portOf))
        assertTrue(typedLocalPage("localhost:3000/shop?x=1")!!.endsWith(":3000/shop?x=1"))
        for (typed in listOf("", "0", "70000", "example.com", "http://localhost@evil.com/", "javascript:alert(1)")) assertNull(typed, typedLocalPage(typed))
    }

    @Test fun aScriptSaysWhichPageItBringsUp() {
        fun launch(url: String?, opens: Boolean?) = scriptLaunch(ProjectScript(id = "dev", name = "Dev", command = "npm run dev", previewUrl = url, autoOpenPreview = opens), "/w", null)
        launch("http://localhost:5173", true).let { assertEquals(5173, portOf(it.preview!!)); assertTrue(it.opensPreview) }
        launch("http://localhost:5173", null).let { assertEquals(5173, portOf(it.preview!!)); assertFalse(it.opensPreview) }
        launch("https://evil.example", true).let { assertNull(it.preview); assertFalse(it.opensPreview) }
        launch(null, true).let { assertNull(it.preview); assertFalse(it.opensPreview) }
    }
}
