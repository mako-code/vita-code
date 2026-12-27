package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.StandInMac
import org.junit.Assert.assertEquals
import org.junit.Test

/** What `#` offers for a thread that knows one pull request under two addresses. */
internal class SamePullTwiceTest : WritingTest({
    StandInMac().apply { projects = listOf("""{"id":"p","title":"Shop","workspaceRoot":"/Users/sam/shop","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}","repositoryIdentity":{"canonicalKey":"github.com/o/r","owner":"o","name":"r"}}""") }
}) {
    @Test
    fun `it stands there once`() = with(stage) {
        fun pull(url: String) = """{"projectId":"p","repository":"o/r","number":12,"url":"$url"}"""
        mac.thread("t", """{"pullRequests":[${pull("https://github.com/o/r/pull/12/files")}],"branchPullRequest":${pull("https://github.com/o/r/pull/12")}}""", "{${StandInMac.Finished}}")
        thread(host, "t"); until("the box") { sees("Reply") }
        type("#"); until("the pull request") { words().any { it.startsWith("#12") } }
        assertEquals(1, words().count { it.startsWith("#12") })
        until("the computer has answered") { mac.asked("pullRequests.list").isNotEmpty() }; turn(300)
        assertEquals(1, words().count { it.startsWith("#12") })
    }
}
