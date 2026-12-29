package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import dev.mako.vita.protocol.gitStatus
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

internal class LinkedPullActionsTest : StandInTest(make = { StandInMac("""{"threadPullRequestWatch":true}""") }) {
    private val pull = """"projectId":"p","repository":"o/r","host":"github.com","number":12,"url":"https://github.com/o/r/pull/12""""

    @Test fun `watch is a server operation scoped to this link`() = with(stage) {
        mac.thread("t", """{"pullRequests":[{$pull}]}""")
        show { }; sheet { close -> GitSheet(GitTarget(host, "/repo", "t", "p"), close) }
        until("the link") { sees("#12") }
        tap("More for #12"); tap("Watch for changes")
        until("watch dispatch") { mac.asked("thread.pull-request.watch").isNotEmpty() }
        val request = mac.asked("thread.pull-request.watch").single()
        assertEquals("t", request["threadId"].str())
        assertEquals("o/r", request["repository"].str())
        assertEquals("github.com", request["host"].str())
        assertEquals("12", request["number"].toString())
        assertEquals("true", request["watching"].toString())
    }

    @Test fun `a watch can be stopped after settling without unlinking`() = with(stage) {
        mac.thread("t", """{"settledOverride":"settled","pullRequests":[{$pull,"watch":{"until":"merged"}}]}""")
        show { }; sheet { close -> GitSheet(GitTarget(host, "/repo", "t", "p"), close) }
        until("watch state") { sees("Watching") }
        tap("More for #12"); tap("Stop watching")
        until("stop dispatch") { mac.asked("thread.pull-request.watch").isNotEmpty() }
        assertEquals("false", mac.asked("thread.pull-request.watch").single()["watching"].toString())
        assertTrue(mac.asked("thread.pull-request.unlink").isEmpty())
    }

    @Test fun `no new watch on a settled thread and no actions for dismissed links`() = with(stage) {
        val dismissed = pull.replace("12", "23") + ""","source":"stack-dismissed""""
        mac.thread("t", """{"settledOverride":"settled","pullRequests":[{$pull},{$dismissed}],"branchPullRequest":{$dismissed}}""")
        show { }; sheet { close -> GitSheet(GitTarget(host, "/repo", "t", "p"), close) }
        until("linked pull") { sees("#12") }
        assertFalse(sees("#23"))
        tap("More for #12")
        assertFalse(sees("Watch for changes"))
        tap("Unlink from chat")
        until("unlink") { mac.asked("thread.pull-request.unlink").isNotEmpty() }
        assertEquals("12", mac.asked("thread.pull-request.unlink").single()["number"].toString())
    }
}

@Config(qualifiers = "w891dp-h411dp-land-420dpi")
internal class GitSheetsBugsTest : StandInTest() {
    @Test
    fun `both commit buttons can be reached after a long file list`() = with(stage) {
        val files = (1..12).joinToString { """{"path":"file-$it"}""" }
        val local = """{"isRepo":true,"refName":"main","hasWorkingTreeChanges":true,"workingTree":{"files":[$files]}}"""
        mac.answers["subscribeVcsStatus"] = { json("""{"_tag":"snapshot","local":$local}""") }
        show { }
        gitQuickStep(GitTarget(host, "/repo", "t", "p"), gitStatus(json(local)), graph, this)
        until("the files") { sees("Select none") }; turn(600)
        readCard()
        for (label in listOf("Commit changes", "Commit on a new branch")) {
            assertTrue(label, whole(label) && place(label).height > 0)
        }
    }
}

internal class BranchKeysBugsTest : StandInTest() {
    @Test
    fun `a branch called more can appear beside the next page`() = with(stage) {
        mac.answers["subscribeVcsStatus"] = { json("""{"_tag":"snapshot","local":{"isRepo":true,"refName":"main"}}""") }
        mac.answers["vcs.listRefs"] = { request ->
            if (request["cursor"] == null) json("""{"refs":[{"name":"more"}],"nextCursor":1}""")
            else json("""{"refs":[{"name":"next"}]}""")
        }
        show { }; sheet { close -> GitSheet(GitTarget(host, "/repo", "t", "p"), close) }
        until("the sheet") { sees("Branches and worktrees") }; turn(600); tap("Branches and worktrees")
        until("both pages") { sees("more") && sees("next") }
        assertTrue(canTap("more"))
    }
}

@Config(qualifiers = "w320dp-h568dp-420dpi")
internal class PushGitSheetsBugsTest : StandInTest() {
    @Test
    fun `a long default branch leaves both push choices reachable`() = with(stage) {
        val branch = "release-".repeat(26)
        val status = gitStatus(json("""{"refName":"$branch","isDefaultRef":true,"hasPrimaryRemote":true,"hasWorkingTreeChanges":true}"""))
        show { }
        gitQuickStep(GitTarget(host, "/repo", "t", "p"), status, graph, this)
        until("the warning") { sees("Use a new branch") }; turn(600); readCard()
        for (label in listOf("Use a new branch", "Go on with $branch")) {
            assertTrue(label, whole(label) && place(label).height > 0)
        }
    }
}

@Config(qualifiers = "w640dp-h320dp-land-420dpi")
internal class ShortGitSheetsBugsTest : StandInTest() {
    @Test
    fun `the branch list and link button can be reached above the keyboard`() = with(stage) {
        mac.answers["subscribeVcsStatus"] = { json("""{"_tag":"snapshot","local":{"isRepo":true,"refName":"main"}}""") }
        mac.answers["vcs.listRefs"] = { json("""{"refs":[{"name":"release"}]}""") }
        show { }; sheet { close -> GitSheet(GitTarget(host, "/repo", "t", "p"), close) }
        until("the status") { sees("main") }; turn(600); readCard(); tap("Branches and worktrees")
        until("the branches") { sees("New branch") }; turn(600); type("rel"); keyboard(true); readCard()
        assertTrue(words().toString(), whole("release") && place("release").height > 0)
        keyboard(false); pressBack(); readCard(); tap("Link a pull request")
        type("https://example.org/o/r/pull/42"); keyboard(true); readCard()
        assertTrue(words().toString(), whole("Link") && place("Link").height > 0)
    }
}
