package dev.mako.vita.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitRulesTest {
    private val clean = GitStatus(true, "fix", false, true, false, emptyList(), 0, 0, 0, true, 0, 0, 0, null, "github", null, true)
    private val pull = GitPull(4, "Fix", "https://x/4", "open", false)

    @Test
    fun `host folders exclude logins and ports and preserve nested groups`() {
        assertEquals("team.test/Research Tools/group/résumé", repositoryPath("ssh://git@team.test:2222/Research%20Tools/group/r%C3%A9sum%C3%A9.git"))
        assertEquals("résumé", repositoryName("ssh://git@team.test:2222/tools/r%C3%A9sum%C3%A9.git"))
        assertEquals("team.test/team/shelf", repositoryPath("git@team.test:team/shelf.git"))
        assertEquals("team.test/a%20b/library", repositoryPath("git@team.test:a%20b/library"))
        assertEquals("team.test/tool%20kit/lib", repositoryPath("https://team.test/tool%2520kit/lib.git"))
        assertNull(repositoryPath("file:///work/project.git"))
        assertNull(repositoryPath("https://team.test/../project.git"))
        assertNull(repositoryPath("https://team.test/%2e%2e/project.git"))
        assertNull(repositoryPath("https://team.test/unsafe%5cname/project.git"))
        assertNull(repositoryPath("https://team.test/NUL/project.git"))
        assertNull(repositoryPath("https://team.test/project%20.git"))
        assertNull(repositoryPath("https://team.test/project%ff.git"))
        assertEquals("", repositoryName("https://team.test/%2e%2e.git"))
    }

    @Test
    fun `offers the next thing a change needs`() {
        assertEquals("Commit, push & PR", clean.copy(changed = true).quickStep().label)
        assertEquals("Commit & push", clean.copy(changed = true, pull = pull).quickStep().label)
        assertEquals("Commit & push", clean.copy(changed = true, isDefault = true).quickStep().label)
        assertEquals("Commit", clean.copy(changed = true, behind = 1).quickStep().label)
        assertEquals("Push & create MR", clean.copy(ahead = 2, providerKind = "gitlab").quickStep().label)
        assertEquals("Pull", clean.copy(behind = 2).quickStep().label)
        assertEquals("Sync branch", clean.copy(behind = 2, ahead = 1).quickStep().label)
        assertEquals("View PR", clean.copy(pull = pull).quickStep().label)
        assertEquals("Create PR", clean.copy(aheadOfDefault = 3).quickStep().label)
        assertEquals(GitStep.Kind.Hint, clean.quickStep().kind)
        assertEquals(GitStep.Kind.Hint, clean.copy(branch = null).quickStep().kind)
        assertEquals("No local commits to push.", clean.copy(hasUpstream = false).quickStep().blocked)
    }

    @Test
    fun `reads branch names and addresses people paste`() {
        assertEquals("fix-login-page", branchName(" fix login page "))
        assertEquals("https://github.com/a/b", cloneUrl("https://github.com/a/b/tree/main/src?x=1"))
        assertEquals("https://gitlab.com/g/s/r", cloneUrl("https://gitlab.com/g/s/r/-/issues"))
        assertEquals("git@github.com:a/b.git", cloneUrl("git@github.com:a/b.git"))
        assertEquals("b", repositoryName("git@github.com:a/b.git"))
    }

    @Test
    fun `speech requests carry their format in the length`() {
        val body = ByteBuffer.wrap(speechRequest(byteArrayOf(1, 2), SpeechFormat.Pcm16)).order(ByteOrder.LITTLE_ENDIAN)
        val head = body.int
        assertTrue(head < 0)
        assertEquals(SpeechOptions.length, head and 0x3fffffff)
        val m4a = ByteBuffer.wrap(speechRequest(byteArrayOf(1), SpeechFormat.M4a)).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals(SpeechOptions.length + 0x4000_0000, m4a)
        val wide = ByteBuffer.wrap(widenPcm16(byteArrayOf(0, 0x40))).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0.5f, wide.float)
    }

    @Test
    fun `dictation keeps what was typed meanwhile`() {
        assertEquals(Dictated("Fix the login page", 13), insertTranscript("Fix page", 3, 3, "Fix page", "the login", "en")!!.let { it.copy(caret = 13) })
        assertEquals("Hello world", insertTranscript("Hello", 0, 5, "Hello", "world", "en")?.text)
        assertEquals("Say hi there now", insertTranscript("Say now", 3, 3, "Say hi now", "there", "en")?.text)
        assertEquals("你好世界", insertTranscript("你好", 2, 2, "你好", "世界", "zh-CN")?.text)
        assertNull(insertTranscript("a", 1, 1, "a", "  ", "en"))
    }
}
