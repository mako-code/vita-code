package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLinksTest {
    @Test
    fun `a link to a relay brings its address and nothing else`() {
        val address = "https://relay.example.com:8443/push"
        assertEquals("vitacode://push?relay=https%3A%2F%2Frelay.example.com%3A8443%2Fpush", relayLink(address))
        assertEquals(LinkTarget.Relay(address), readLink(relayLink(address)))
        val link = relayLink(address, "p&ss=w%rd+1234")
        assertEquals(LinkTarget.Relay(address, "p&ss=w%rd+1234"), readLink(link))
        assertEquals(LinkTarget.Relay(address, "p&ss=w%rd+1234"), readRelay(link))
        assertTrue("it is not written anywhere by chance", "1234" !in readLink(link).toString())
        assertEquals("the page says what is wrong with it", LinkTarget.Relay("http://relay.example.com"), readLink("vitacode://push?relay=http%3A%2F%2Frelay.example.com"))
        for (none in listOf("vitacode://push", "vitacode://push?relay=", "vitacode://push?relay=javascript%3Aalert(1)", "vitacode://push?relay=vitacode%3A%2F%2Fpush", "https://app.t3.codes/push?relay=https%3A%2F%2Frelay.example.com")) {
            assertTrue(none, readLink(none) is LinkTarget.Refused)
        }
    }

    @Test
    fun `an address in a link to the page of the relay is read as any other`() {
        for (start in listOf("vitacode://settings/push-relay", "https://app.t3.codes/settings/push-relay", "t3code://settings/push-relay")) {
            for (address in listOf("https://Relay.example.com/", "https%3A%2F%2Frelay.example.com", "relay.example.com")) assertEquals("$start/$address", LinkTarget.Relay("https://relay.example.com"), readLink("$start/$address"))
            for (none in listOf("javascript:alert(1)", "https://me:secret@relay.example.com", "https%3A%2F%2Frelay.example.com%3Fa%3Db", "relay.example.com/" + "a".repeat(300), "two%20words")) assertTrue("$start/$none", readLink("$start/$none") is LinkTarget.Refused)
            assertEquals(LinkTarget.Settings("push-relay"), readLink(start))
        }
    }

    @Test
    fun `the address of a relay is read as people write it`() {
        val same = listOf("https://relay.example.com", " relay.example.com ", "https://relay.example.com/", "HTTPS://Relay.Example.com", relayLink("https://relay.example.com"))
        for (one in same) assertEquals(one, "https://relay.example.com", relayAddress(one))
        assertEquals("http://relay.example.com", relayAddress("http://relay.example.com"))
        for (none in listOf("", "two words", "ftp://relay.example.com", "https://me:secret@relay.example.com", "https://relay.example.com/?a=b", "https://relay.example.com/#a", "https://relay.example.com/" + "a".repeat(300), "vitacode://threads")) {
            assertEquals(none, null, relayAddress(none))
        }
    }

    @Test
    fun `every form of a thread link leads to the same place`() {
        val thread = LinkTarget.Thread("e 1", "t")
        assertEquals(thread, readLink(threadLink("e 1", "t")))
        val helper = "thread:helper:a%3Ab"
        assertEquals("/api/orchestration/threads/thread%3Ahelper%3Aa%253Ab/bounded", threadPath(helper, "bounded"))
        assertEquals(helper, parseThreadLink(hostedThreadLink("e", helper))!!.threadId)
        assertEquals(thread, readLink("t3code-dev://threads/e%201/t"))
        assertEquals(thread, readLink("https://app.t3.codes/threads/e%201/t"))
        assertEquals(LinkTarget.Thread("e", "t", listOf("files", "src", "a.kt")), readLink("vitacode://threads/e/t/files/src/a.kt"))
        assertNull(readLink("https://example.com/threads/e/t"))
        assertNull(readLink("just some words"))
    }

    @Test
    fun `terminal, browser, preview and device links carry what they name`() {
        assertEquals(LinkTarget.Thread("e", "t", listOf("terminal"), item = "term-2"), readLink("vitacode://threads/e/t/terminal?terminalId=term-2"))
        assertEquals(LinkTarget.Thread("e", "t", listOf("browser")), readLink("t3code://threads/e/t/browser"))
        assertEquals(LinkTarget.Thread("e", "t", listOf("devices")), readLink("https://app.t3.codes/threads/e/t/devices"))
        assertEquals(LinkTarget.LocalPreview("e", "http://localhost:3000/a?b=1"), readLink("vitacode://environments/e/local-preview?url=http%3A%2F%2Flocalhost%3A3000%2Fa%3Fb%3D1"))
        assertEquals("a blank thread leads home", LinkTarget.Home, readLink("vitacode://threads/e//devices"))
        assertEquals(LinkTarget.PullRequest("e", "p", "o/r", 4, "gitlab.com", "https://gitlab.com/o/r"), readLink("vitacode://pull-requests/e/p/o%2Fr/4?host=gitlab.com&url=https%3A%2F%2Fgitlab.com%2Fo%2Fr"))
        assertEquals("gitlab.com", (readLink("vitacode://issues/e/p/gitlab/o%2Fr/9?host=gitlab.com") as LinkTarget.Issue).host)
    }

    @Test
    fun `a preview link opens a page of the computer and nothing else`() {
        fun preview(url: String) = readLink("vitacode://environments/e/local-preview?url=" + java.net.URLEncoder.encode(url, "UTF-8"))
        assertEquals(LinkTarget.LocalPreview("e", "http://localhost:3000/"), preview("http://0.0.0.0:3000"))
        assertEquals(LinkTarget.LocalPreview("e", "http://app.localhost:5173/"), preview("http://app.localhost:5173"))
        // Through the tunnel such a page could reach every port of the computer.
        for (elsewhere in listOf("https://attacker.example", "http://localhost.attacker.example:3000", "http://localhost:3000@attacker.example/", "http://192.168.1.4:3000", "file:///etc/passwd", "javascript:alert(1)")) {
            assertTrue(elsewhere, preview(elsewhere) is LinkTarget.Refused)
        }
    }

    @Test
    fun `a list's own address opens its tab`() {
        assertEquals(LinkTarget.Home, readLink("vitacode://home"))
        assertEquals(LinkTarget.Tab(LinkedTab.Threads), readLink("vitacode://threads"))
        assertEquals(LinkTarget.Tab(LinkedTab.Gallery), readLink("vitacode://gallery"))
        assertEquals(LinkTarget.Tab(LinkedTab.PullRequests), readLink("t3code://pull-requests"))
        assertEquals(LinkTarget.Tab(LinkedTab.Issues), readLink("https://app.t3.codes/issues"))
        assertTrue(readLink("vitacode://issues/e/p") is LinkTarget.Refused)
    }

    @Test
    fun `both app links open the year in review without interpreting additional paths`() {
        assertEquals(LinkTarget.Settings("wrapped"), readLink("t3code://wrapped"))
        assertEquals(LinkTarget.Settings("wrapped"), readLink("vitacode://settings/wrapped"))
        assertTrue(readLink("vitacode://wrapped/junk") is LinkTarget.Refused)
    }

    @Test
    fun `a usage link opens costs only when it says usage`() {
        assertEquals(LinkTarget.Settings("usage?tab=usage"), readLink("vitacode://settings/usage?tab=usage"))
        assertEquals(LinkTarget.Settings("usage"), readLink("vitacode://settings/usage?tab=limits"))
        assertEquals(LinkTarget.Settings("usage"), readLink("t3code://settings/usage"))
        assertEquals(LinkTarget.Settings("scheduled-tasks"), readLink("vitacode://settings/scheduled-tasks"))
    }

    @Test
    fun `the web app's own thread address needs a prompt to count`() {
        assertTrue(readLink("https://app.t3.codes/e/t") is LinkTarget.Refused)
        assertEquals("hi", (readLink("https://app.t3.codes/e/t?prompt=hi") as LinkTarget.Thread).prompt!!.text)
    }

    @Test
    fun `prompts lose what nobody can see`() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69"
        assertEquals(LinkedPrompt("ab $family", 2), visiblePrompt("a\u200Bb $family\u200D"))
        assertTrue(readLink("vitacode://new?prompt=%E2%80%8B") is LinkTarget.Refused)
        assertTrue(readLink("vitacode://new?prompt=" + "a".repeat(8_001)) is LinkTarget.Refused)
        assertEquals("two words + more", (readLink(promptLink("two words + more")) as LinkTarget.NewTask).prompt!!.text)
    }

    @Test
    fun `repositories and pull requests are read from both forms`() {
        val repo = LinkedRepository("github.com", "owner/name")
        assertEquals(repo, readRepository("owner/name.git"))
        assertEquals(repo, readRepository("https://www.github.com/owner/name/tree/main"))
        assertEquals(LinkedRepository("gitlab.com", "a/b/c"), readRepository("https://gitlab.com/a/b/c/-/issues"))
        assertNull(readRepository("https://evil.example/owner/name"))
        assertEquals(LinkTarget.PullRequestTask(repo, 12), readLink("vitacode://new?pr=owner/name%2312"))
        assertEquals(LinkTarget.PullRequestTask(repo, 12), readLink("vitacode://new?pr=https%3A%2F%2Fgithub.com%2Fowner%2Fname%2Fpull%2F12%2Ffiles"))
        assertTrue(readLink("vitacode://new?prompt=x&repo=nonsense") is LinkTarget.Refused)
    }

    @Test
    fun `a draft link cannot choose a branch and a pairing link only asks`() {
        assertEquals(LinkTarget.NewTask(), readLink("vitacode://new/draft?branch=main&worktreePath=%2Ftmp"))
        assertTrue(readLink("vitacode://connections/new?pairingUrl=http%3A%2F%2F10.0.0.2%2Fpair%23token%3DA") is LinkTarget.Pair)
        assertTrue(readLink("vitacode://nowhere/at/all") is LinkTarget.Refused)
    }
}
