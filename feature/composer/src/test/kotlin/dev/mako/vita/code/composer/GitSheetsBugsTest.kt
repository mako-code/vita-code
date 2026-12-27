package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.gitStatus
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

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
