package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Then = StandInMac.Then
private const val Launch = "orchestration.launchThread"
private const val Switch = "vcs.switchRef"

private fun project(id: String, title: String) = """{"id":"$id","title":"$title","workspaceRoot":"/Users/sam/$id","createdAt":"$Then","updatedAt":"$Then","repositoryIdentity":{"canonicalKey":"github.com/o/$id"}}"""

/** Two projects under Git. Their branches are what [branches] says for each folder. */
internal abstract class TaskStartTest : WritingTest({ StandInMac("""{"oneTimeSchedules":true}""").apply { projects = listOf(project("shop", "Shop"), project("site", "Site")) } }) {
    protected val branches = java.util.concurrent.ConcurrentHashMap(mapOf("shop" to listOf("main", "payments", "origin/main"), "site" to listOf("main", "origin/main")))
    protected val key = "task:start"
    protected val task get() = stage.graph.drafts.open(key)

    protected fun prepare(folder: String = "shop") = with(stage) {
        mac.config = json("""{"settings":{"favorites":[{"provider":"claude","model":"opus"},{"provider":"claude","model":"haiku"}]},"providers":[${StandInMac.provider("claude", "claudeAgent", "Claude", """"models":[{"slug":"opus","name":"Claude Opus 5.6","isDefault":true,"isCustom":false},{"slug":"haiku","name":"Claude Haiku 5.5","isCustom":false}]""")}]}""")
        mac.answers["subscribeVcsStatus"] = { json("""{"_tag":"snapshot","local":{"isRepo":true,"refName":"main","isDefaultRef":true,"hasPrimaryRemote":true,"hasWorkingTreeChanges":false,"workingTree":{"files":[],"insertions":0,"deletions":0}},"remote":null}""") }
        mac.answers["vcs.listRefs"] = { asked ->
            val wanted = asked["query"].str().orEmpty()
            val all = branches.getValue(asked["cwd"].str()!!.substringAfterLast('/')).filter { wanted in it }
            json("""{"isRepo":true,"isAtRepositoryRoot":true,"totalCount":${all.size},"nextCursor":null,"refs":[${all.joinToString(",") { """{"name":"$it","current":${it == "main"},"isDefault":${it == "main"},"isRemote":${it.startsWith("origin/")},"worktreePath":null}""" }}]}""")
        }
        mac.answers[Switch] = { json("""{"refName":"payments"}""") }
        mac.answers[Launch] = { json("{}") }
        open(folder)
    }

    protected fun open(folder: String = "shop") = with(stage) {
        show { NewThreadScreen(Route.NewThread(host.id, folder, draftId = key)) }
        until("the page") { sees("Branch: ") && words().any { it.startsWith("Model: Claude") } }; turn(600)
    }

    protected fun choose(branch: String) = with(stage) {
        tap("Branch: ", exact = false); until("the branches") { canTap(branch) }; turn(500); tap(branch); until("the sheet is gone") { !sheets.open }; turn(400)
    }
}

/** Another branch for the project's own folder. */
internal class BranchWaitsTest : TaskStartTest() {
    @Test
    fun `the folder stays as it is until the task is sent`() = with(stage) {
        prepare(); choose("payments")
        assertTrue("it says what it will do: ${words()}", sees("The project folder, switched to payments")); shot("branch-chosen")
        tap("Branch: ", exact = false); until("why") { sees("The folder switches to payments when the task starts, not before.") }; turn(700); shot("branch-sheet"); closeSheets()
        assertTrue("nobody has touched it", mac.asked(Switch).isEmpty())
        // Closed without being sent, and opened again.
        show { }; turn(300); open(); assertTrue(sees("switched to payments")); assertTrue(mac.asked(Switch).isEmpty())

        type("Fix the payments page"); tap("Send"); until("it starts") { mac.asked(Launch).size == 1 }
        val switched = mac.asked(Switch).single()
        assertEquals("/Users/sam/shop", switched["cwd"].str()); assertEquals("payments", switched["refName"].str())
        assertTrue("first the branch, then the agent", mac.calls.indexOfFirst { it.method == Switch } < mac.calls.indexOfFirst { it.method == Launch })
        assertEquals("""{"type":"root"}""", mac.asked(Launch).single()["workspaceStrategy"].toString())
    }
}

internal class BranchRefusedTest : TaskStartTest() {
    @Test
    fun `a computer that can't switch starts nothing, and the task comes back with the reason`() = with(stage) {
        prepare(); choose("payments"); mac.answers[Switch] = { throw Refusal("GitCommandError", "Your changes to pay.kt would be lost.") }
        type("Fix the payments page"); tap("Send")
        until("it comes back") { graph.outbox.entries.value.isEmpty() && mac.asked(Switch).isNotEmpty() }; turn(500)
        assertTrue("on the wrong branch nothing may start", mac.asked(Launch).isEmpty())
        val back = graph.drafts.open(Drafts.task(dev.mako.vita.code.data.firstMessageId((opened.last() as Route.Thread).threadId)))
        assertEquals("Fix the payments page", back.string); assertTrue("it still asks for that branch", "payments" in back.place.toString())
        assertEquals("Could not switch to payments. Your changes to pay.kt would be lost.", back.notice)
    }
}

internal class BranchAsksTest : TaskStartTest() {
    @Test
    fun `where another agent works it asks first, with the computer, the folder and the branch`() = with(stage) {
        prepare(); choose("payments")
        mac.thread("busy", """{"projectId":"shop","status":"running","activityRunStatus":"running","latestRunId":"r","activeRunId":"r"}"""); until("it is known") { host.shell.value.threads.containsKey("busy") }
        type("Fix the payments page"); tap("Send"); until("the question") { sees("Switch to payments?") }; turn(700); shot("branch-ask")
        assertTrue(words().toString(), sees("This switches ~/shop on ${host.saved.label} to the branch payments. Another agent is working in this folder."))
        tap("Cancel"); turn(700); assertTrue(mac.asked(Switch).isEmpty() && mac.asked(Launch).isEmpty()); assertEquals("Fix the payments page", task.string)
        tap("Send"); until("asked again") { canTap("Switch and start") }; turn(500); tap("Switch and start")
        until("it starts") { mac.asked(Launch).size == 1 }; assertEquals(1, mac.asked(Switch).size)
    }
}

internal class BranchLaterTest : TaskStartTest() {
    @Test
    fun `a time for later does not go with it, and it says so`() = with(stage) {
        prepare(); choose("payments"); tap("Start: ", exact = false)
        until("why") { sees("A planned task can’t switch the folder to another branch.") }; assertFalse(canTap("Tomorrow"))
    }
}

/** A task that starts from the remote and then goes to another project. */
internal abstract class RemoteStaysBase : TaskStartTest() {
    protected fun fromRemote(branch: String?) = with(stage) {
        prepare(); tap("Branch: ", exact = false); until("the branches") { canTap("main") }; turn(500)
        tap("New worktree"); until("its choices") { sees("Start from the remote") }; tap("Start from the remote"); until("chosen") { task.place?.fromRemote == true }; turn(300)
        if (branch != null) tap(branch) else closeSheets()
        until("the sheet is gone") { !sheets.open }; turn(400)
    }
    protected fun toSite() = with(stage) { tap("Project: ", exact = false); until("the projects") { canTap("Site") }; turn(500); tap("Site"); until("the other project") { task.place?.projectId == "site" }; turn(900) }
}

internal class RemoteStaysTest : RemoteStaysBase() {
    @Test
    fun `another project keeps it`() = with(stage) {
        fromRemote(null); assertTrue(words().toString(), sees("New worktree from main on the remote"))
        toSite(); assertTrue(words().toString(), sees("New worktree from main on the remote")); shot("remote-kept"); assertTrue("nothing to say: $toasts", toasts.isEmpty())
        type("Tidy up"); tap("Send"); until("it starts") { mac.asked(Launch).size == 1 }
        assertEquals("""{"type":"worktree","baseRef":"main","startFromOrigin":true}""", mac.asked(Launch).single()["workspaceStrategy"].toString())
    }
}

internal class RemoteOtherBranchTest : RemoteStaysBase() {
    @Test
    fun `a branch that is not there falls back and says so, and the rest stays`() = with(stage) {
        fromRemote("payments"); assertTrue(sees("New worktree from payments on the remote"))
        toSite(); until("it is said") { "Site has no branch payments, so the worktree starts from its default branch." in toasts }
        turn(500); assertTrue(words().toString(), sees("New worktree from main on the remote"))
    }
}

internal class RemoteMissingTest : RemoteStaysBase() {
    @Test
    fun `a project without a remote says so`() = with(stage) {
        fromRemote(null)
        mac.answers["subscribeVcsStatus"] = { json("""{"_tag":"snapshot","local":{"isRepo":true,"refName":"main","isDefaultRef":true,"hasPrimaryRemote":false,"hasWorkingTreeChanges":false,"workingTree":{"files":[],"insertions":0,"deletions":0}},"remote":null}""") }
        toSite(); until("it is said") { "Site has no remote, so the worktree starts from the branch on the computer." in toasts }
        turn(500); assertFalse(sees("on the remote")); assertTrue("it is still a worktree", sees("New worktree from main"))
    }
}
