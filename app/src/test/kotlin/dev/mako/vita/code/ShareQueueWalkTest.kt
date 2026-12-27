package dev.mako.vita.code

import android.content.Intent
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val Then = StandInMac.Then

/** Sharing, the queue and the branch of a new task in the whole app, one after the other. `VITA_PICTURES` keeps what it looks like. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class ShareQueueWalk {
    private val waiting = listOf("r2" to "Use the new icons in the menu", "r3" to "Then run all tests once more", "r4" to "Write down what has changed", "r5" to "Open a pull request")

    /** A chat whose agent works, with these messages behind it. */
    private fun queue(vararg runs: Pair<String, String>, message: String? = null) = """{"runs":[{"id":"r1","ordinal":1,"status":"running","userMessageId":"u1","activeAttemptId":"a1","requestedAt":"$Then","startedAt":"$Then"},
        ${runs.withIndex().joinToString(",") { (at, one) -> """{"id":"${one.first}","ordinal":${at + 2},"status":"queued","userMessageId":"${if (one.first == "r6") message else "m-${one.first}"}","queuePosition":${at + 1},"requestedAt":"$Then"}""" }}],
        "messages":[{"id":"u1","role":"user","text":"Clean up the menu","createdAt":"$Then","updatedAt":"$Then"},${runs.joinToString(",") { """{"id":"${if (it.first == "r6") message else "m-${it.first}"}","role":"user","createdBy":"user","text":"${it.second}","createdAt":"$Then","updatedAt":"$Then"}""" }}],
        "providerSessions":[{"id":"s","status":"running","capabilities":{"turns":{"supportsActiveSteering":true}}}],"providerTurns":[{"id":"pt","runAttemptId":"a1","status":"running"}]}"""

    private fun stopped(vararg runs: Pair<String, String>) = queue(*runs).replace(""""status":"running","userMessageId":"u1"""", """"status":"interrupted","completedAt":"$Then","userMessageId":"u1"""").replace(""""status":"queued"""", """"status":"queued","queueHeld":true""")

    protected fun walk(mode: ThemeMode, look: String) = StandInMac().use { mac ->
        fun project(id: String, title: String) = """{"id":"$id","title":"$title","workspaceRoot":"/Users/sam/$id","createdAt":"$Then","updatedAt":"$Then","repositoryIdentity":{"canonicalKey":"github.com/o/$id"}}"""
        mac.projects = listOf(project("shop", "Shop"), project("site", "Site"))
        mac.answers["subscribeVcsStatus"] = { json("""{"_tag":"snapshot","local":{"isRepo":true,"refName":"main","isDefaultRef":true,"hasPrimaryRemote":true,"hasWorkingTreeChanges":false,"workingTree":{"files":[],"insertions":0,"deletions":0}},"remote":null}""") }
        mac.answers["vcs.listRefs"] = { asked ->
            val all = (if (asked["cwd"].str() == "/Users/sam/shop") listOf("main", "payments", "new-menu") else listOf("main")).filter { asked["query"].str().orEmpty() in it }
            json("""{"isRepo":true,"isAtRepositoryRoot":true,"totalCount":${all.size},"nextCursor":null,"refs":[${all.joinToString(",") { """{"name":"$it","current":${it == "main"},"isDefault":${it == "main"},"isRemote":false,"worktreePath":null}""" }}]}""")
        }
        val names = listOf("Clean up the menu", "Fix the login page", "Update the packages", "Write the release notes", "Tidy the settings", "Speed up the tests", "Explain the crash", "Sort the pictures", "Check the backups")
        names.forEachIndexed { at, name -> mac.thread("t$at", """{"title":"$name","projectId":"${if (at % 3 == 1) "site" else "shop"}","lastVisitedAt":"2026-12-0${9 - at}T09:00:00.000Z"}""", "{${StandInMac.Finished}}") }
        val working = """{"title":"${names[0]}","projectId":"shop","status":"running","activityRunStatus":"running","activeRunId":"r1","latestRunId":"r1","lastVisitedAt":"2026-12-09T09:00:00.000Z"}"""
        mac.thread("t0", working, queue(*waiting.toTypedArray()))
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = mode
            val host = join(mac); turn(500)
            fun keep(name: String) { turn(900); shot("$name-$look") }

            // Sharing: the question, a search, and what was written before stays in front.
            follow("vitacode://threads/${host.id}/t2"); until("the chat") { app.watch.openThread?.second == "t2" }; turn(700)
            val draft = graph.drafts.open(Drafts.thread(host.id, "t2")); draft.setText("Look at this")
            fun share(text: String) { receive(Intent(Intent.ACTION_SEND).setClass(app, MainActivity::class.java).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)); until("the question") { sees("Where should this go?") } }
            share("https://example.org/release-notes"); keep("1-share-where"); type("menu"); until("found") { hears(names[0]) && !hears(names[8]) }; keep("2-share-search"); back(900)
            share("https://example.org/release-notes"); turn(500); tap(names[2]); until("the last question") { sees("Add it here?") }; keep("2b-share-confirm"); tap("Add to message"); until("it is there") { "example.org" in draft.string }; keep("3-share-landed"); back(900)

            // The queue: the arrow, the menu, and taking a removal back while the queue is still open.
            follow("vitacode://threads/${host.id}/t0"); until("the queue") { sees("4 queued") }; turn(700); tap("4 queued"); until("the sheet") { sees(waiting[1].second) }; keep("4-queue-steer")
            hold(waiting[2].second); until("its menu") { sees("Move to front") }; keep("5-queue-menu"); back(900)
            hold(waiting[1].second); until("its menu") { sees("Remove") }; turn(700)
            mac.answers["queued-run.cancel"] = { mac.thread("t0", working, queue(waiting[0], waiting[2], waiting[3])); json("{}") }
            mac.answers["message.dispatch"] = { asked -> mac.thread("t0", working, queue(waiting[0], waiting[2], waiting[3], "r6" to waiting[1].second, message = asked["messageId"].str())); json("{}") }
            mac.answers["queued-run.reorder"] = { mac.thread("t0", working, queue(waiting[0], "r6" to waiting[1].second, waiting[2], waiting[3], message = mac.asked("message.dispatch").single()["messageId"].str())); json("{}") }
            tap("Remove"); until("its line") { hears("Removed") }; keep("6-queue-removed"); assertTrue("the queue is still open", sees(waiting[2].second))
            tap("Undo"); until("it has its place") { mac.asked("queued-run.reorder").isNotEmpty() }; turn(300)
            assertEquals("r4", mac.asked("queued-run.reorder").single()["beforeRunId"].str())
            // Stopped meanwhile, the queue takes nothing back without going on. The words go into the message box.
            mac.answers["queued-run.cancel"] = { mac.thread("t0", working, stopped(waiting[0], waiting[2])); json("{}") }
            hold(waiting[3].second); until("its menu") { sees("Remove") }; turn(700); tap("Remove"); until("its line") { hears("Removed") }; until("it stands still") { sees("Queue paused") }
            tap("Undo"); until("it is in the box") { waiting[3].second in graph.drafts.open(Drafts.thread(host.id, "t0")).string }; until("it is said") { hears("so it is in the message box") }; keep("7-queue-to-box")
            // Two in a row, and then none is left.
            until("that was said") { !hears("so it is in the message box") }
            mac.answers["queued-run.cancel"] = { asked -> mac.thread("t0", working, if (asked["runId"].str() == "r4") stopped(waiting[0]) else "{${StandInMac.Finished}}"); json("{}") }
            fun out(text: String) { hold(text); until("its menu") { sees("Remove") }; turn(300); tap("Remove"); until("its line") { !hears(text) } }
            out(waiting[2].second); out(waiting[0].second); keep("12-queue-removed-all")
            assertEquals(2, words().count { it == "Removed" }); until("the sheet closes with the last one") { !workspace.sheets.open }
            turn(600); back(900)

            // A branch for the project's own folder, where an agent works already.
            val task = graph.drafts.open("task:walk"); graph.prefs[dev.mako.vita.code.first.FirstPrefs.tourGone] = true
            workspace.fromOutside.open(dev.mako.vita.code.ui.Route.NewThread(host.id, "shop", draftId = "task:walk")); until("the page") { sees("Branch: ") }; turn(600)
            tap("Branch: The project folder, on main"); until("the branches") { sees("payments") }; turn(700); tap("payments"); until("it says so") { sees("switched to payments") }; keep("8-branch-chosen")
            tap("Branch: The project folder, switched to payments"); until("why") { sees("not before") }; keep("9-branch-sheet"); back(900)
            task.setText("Fix the payments page"); turn(400); tap("Send"); until("the question") { sees("Switch to payments?") }; keep("10-branch-ask"); assertTrue(mac.asked("vcs.switchRef").isEmpty()); back(900)

            // From the remote, and to a project that has no such branch.
            tap("Branch: The project folder, switched to payments"); until("the branches") { sees("New worktree") }; turn(500); tap("New worktree"); until("its choices") { sees("Start from the remote") }; turn(400)
            tap("Start from the remote"); turn(400); tap("payments"); until("it says so") { sees("New worktree from payments on the remote") }; turn(700)
            tap("Project: Shop"); until("the projects") { sees("Where should it happen?") }; turn(700); tap("Site"); until("it is said") { hears("Site has no branch payments") }; keep("11-remote-kept")
            assertTrue(sees("New worktree from main on the remote"))
            end()
        }
    }
}

class ShareQueueDarkTest : ShareQueueWalk() {
    @Test fun `all of it in the dark`() = walk(ThemeMode.Dark, "dark")
}

class ShareQueueLightTest : ShareQueueWalk() {
    @Test fun `all of it in the light`() = walk(ThemeMode.Light, "light")
}
