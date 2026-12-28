package dev.mako.vita.code.home

import dev.mako.vita.code.ui.thread.anHourOn
import android.app.Application
import android.os.LocaleList
import dev.mako.vita.code.data.Glimpse
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkPart
import dev.mako.vita.code.data.LinkProblem
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.code.data.RowItem
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.protocol.LatestMessage
import dev.mako.vita.protocol.ChildRequest
import dev.mako.vita.protocol.GroupDifferences
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.code.ui.chats.asked
import dev.mako.vita.protocol.PendingRequest
import dev.mako.vita.protocol.ProjectIcon
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.PlanStep
import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.ThreadGroup
import dev.mako.vita.protocol.ThreadSection
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.taskList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HomeRowsTest {
    @Test fun homeNeverRestoresAnotherRunsChecklist() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val graph = Graph(RuntimeEnvironment.getApplication(), scope)
            val before = KeptDoing("old", "Old request", PlanProgress(2, 5, "Checking the keyboard"), "pair-1")
            graph.prefs[HomePrefs.doing] = mapOf("a:t" to before, "a:legacy" to before.copy(runId = null))
            val history = HomeProgress(graph.prefs)
            assertEquals(before, history["a:t", "old"])
            assertEquals(null, history["a:t", "next"])
            assertEquals(null, history["a:legacy", "next"])
            assertEquals("Two missing timestamps cannot identify the same request", null, history["a:t", null])
            val shell = archived("t", "Example", 1).copy(activeRunId = "old")
            val threads = mapOf("a:t" to HomeThread("a", shell))
            val cleared = before.copy(said = null, plan = null)
            history.show("a:t", cleared)
            history.save("a:t", "old", threads)
            assertEquals(cleared, HomeProgress(graph.prefs)["a:t", "old"])
            history.show("a:t", before)
            history.save("a:t", "old", mapOf("a:t" to HomeThread("a", shell.copy(activeRunId = "next"))))
            assertEquals("a late save cannot undo the clear", cleared, HomeProgress(graph.prefs)["a:t", "old"])
            history.retain(setOf("pair-2"))
            assertEquals(null, history["a:t", "old"])
            assertTrue(graph.prefs[HomePrefs.doing].isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test fun anOlderGlanceCannotGiveItsPlanOrWordsToAnotherRun() {
        val run = Run("first", 1, "running", requestedAt = 1)
        val steps = listOf(PlanStep("a", "Collect reports", "completed"), PlanStep("b", "Compare results", "in_progress"))
        val item = TurnItem("plan", "todo_list", "t", run.id, ordinal = 2, status = "running", updatedAt = 5, steps = steps)
        val state = ThreadState(runs = listOf(run), items = listOf(item))
        val first = Glimpse(state, "Reading reports")
        assertEquals(KeptDoing(run.id, "Reading reports", PlanProgress(1, 2, "Compare results", item.updatedAt, item.ordinal), "pair"), first.forRun(run.id, "pair"))
        assertEquals(state.taskList()!!.position, first.forRun(run.id, "pair")?.plan?.position)
        assertEquals(null, first.forRun("next", "pair"))
        val cleared = state.copy(items = listOf(item.copy(steps = emptyList())))
        assertEquals(KeptDoing(run.id, null, pairing = "pair"), Glimpse(cleared, null).forRun(run.id, "pair"))
        val next = state.copy(runs = listOf(run.copy(id = "next", ordinal = 3, requestedAt = item.updatedAt)))
        assertEquals(KeptDoing("next", null, pairing = "pair"), Glimpse(next, null).forRun("next", "pair"))
    }

    private fun row(machine: String? = null, providers: List<String> = listOf("Codex"), section: ThreadSection = ThreadSection.Active, note: String? = null) = ThreadRow(
        key = "a:t", environmentId = "a", threadId = "t", section = section, title = "Title", status = null, time = "2m", note = note, messageId = null,
        mark = ProjectMark("S"), project = "Shop", machine = machine, branch = null, worktree = false, pull = null, issues = emptyList(), providers = providers, subagents = 0,
        pinned = false, queued = false, pending = false, pressure = null, unread = false, stale = false, retitling = false, group = null, lastOfGroup = false, swipe = null, launching = false,
    )

    private fun lines(row: ThreadRow, stored: Map<String, List<String>> = emptyMap()) = rowLines(row, ThreadRowLayout.resolve(stored)).map { line -> line.map { it.item } }

    @Test
    fun `facts a thread lacks take no room`() {
        assertEquals(listOf(listOf(RowItem.ProjectIcon, RowItem.Title, RowItem.Time), listOf(RowItem.ProjectName, RowItem.Spacer)), lines(row(providers = emptyList())))
        assertEquals(listOf(RowItem.ProjectIcon, RowItem.Title, RowItem.Time), lines(row())[0])
        assertEquals(listOf(RowItem.ProjectName, RowItem.Environment, RowItem.Spacer, RowItem.Provider), lines(row(machine = "Mac"))[1])
    }

    @Test
    fun `a line with only the agent folds into the title's line`() {
        val stored = mapOf("top" to listOf("title", "time"), "bottom" to listOf("spacer", "agents"), "hidden" to listOf("projectIcon", "projectName"))
        assertEquals(listOf(listOf(RowItem.Title, RowItem.Provider, RowItem.Time)), lines(row(), stored))
    }

    @Test
    fun `the standard row identifies a detached worktree even without a branch label`() {
        assertTrue(RowItem.Branch in lines(row().copy(worktree = true)).flatten())
        assertFalse(RowItem.Branch in lines(row()).flatten())
    }

    @Test
    fun `settled rows are one line whatever the layout`() {
        assertEquals(listOf(listOf(RowItem.ProjectIcon, RowItem.Title, RowItem.Time)), lines(row(machine = "Mac", section = ThreadSection.Settled)))
    }

    @Test
    fun `without a tile the words and the lines between rows begin at the edge`() {
        val here = row()
        fun tiled(row: ThreadRow, bare: Boolean, selecting: Boolean = false, stored: Map<String, List<String>> = emptyMap()) = row.tiled(ThreadRowLayout.resolve(stored), selecting, bare)
        assertEquals(true, tiled(here, bare = false))
        assertEquals(false, tiled(here, bare = true))
        assertEquals("the ring to choose it needs the room", true, tiled(here, bare = true, selecting = true))
        assertEquals("below its folder a name stays where it was", true, tiled(here.copy(inFolder = true), bare = true))
        assertEquals("also in lines of one's own", false, tiled(here.copy(ownLayout = true), bare = true))
        assertEquals(false, tiled(here.copy(ownLayout = true), bare = false, stored = mapOf("top" to listOf("title", "projectIcon"))))
    }

    @Test
    fun `how far an agent is can be heard, once`() {
        val works = row().copy(status = status(ThreadStatus.Working, "Working"))
        assertEquals("Title, Working, ${say(R.string.home_spoken_steps, 5, 8)}, Shop, Codex", works.spoken(PlanProgress(5, 8, null)))
        assertEquals("Title, Working, Shop, Codex", works.spoken())
        val draft = say(R.string.home_unsent_draft) + Between + "Try the smaller screen"
        assertEquals("Title, Working, Shop, Codex, $draft", works.copy(draft = "Try the smaller screen").spoken())
        assertEquals("a question matters more", "Title, Asks, Shop, Codex", works.copy(status = status(ThreadStatus.Approval, "Asks")).spoken(PlanProgress(5, 8, null)))
    }

    private fun status(kind: ThreadStatus, text: String = "status", running: Int = R.string.home_status_working_for) = RowStatus(text, kind, 1, running = running)

    @Test
    fun `the line under a name says the one thing that matters now`() {
        val calm = row(machine = "Mac")
        assertEquals(Word("Shop", place = true), calm.word())
        val ended = calm.copy(said = "All tests pass.")
        assertEquals("read, so it is only a place again", "Shop", ended.word()?.text)
        assertEquals("All tests pass.", ended.copy(unread = true, status = status(ThreadStatus.Done)).word()?.text)
        assertEquals("a page about results always tells them", "All tests pass.", ended.word(tells = true)?.text)
        assertEquals(Word("Asks", ThreadStatus.Approval, after = "Shop${Between}Mac"), ended.copy(status = status(ThreadStatus.Approval, "Asks")).word())
        val works = ended.copy(status = status(ThreadStatus.Working))
        assertEquals("Editing Cart.kt", works.word("Editing Cart.kt")?.text)
        assertEquals("nobody knows what it does", "Shop", works.word()?.text)
        assertEquals("Goal", works.copy(status = status(ThreadStatus.Working, "Goal", R.string.home_status_goal_for)).word()?.text)
        assertEquals("Out of memory", row(note = "Out of memory").copy(status = status(ThreadStatus.Failed, "Failed")).word()?.text)
        assertEquals("Failed", calm.copy(status = status(ThreadStatus.Failed, "Failed")).word()?.text)
        assertEquals("the message that was found goes first", "a refund", row(note = "a refund").copy(messageId = "m", status = status(ThreadStatus.Working)).word("Editing")?.text)
        assertEquals(say(R.string.home_status_pending), works.copy(pending = true).word("Editing")?.text)
    }

    @Test
    fun `a group and a folder are not told again under each name`() {
        val here = row(machine = "Mac").copy(branch = "fix")
        assertEquals("the computer goes without saying", "Shop\u00A0· fix", here.place())
        assertEquals("unless the project is on two of them", "Shop\u00A0· Mac\u00A0· fix", here.copy(twofold = true).place())
        assertEquals("fix", here.copy(inFolder = true).place())
        assertEquals("Mac", here.copy(group = GroupDifferences(machine = true, model = false, pull = false, project = false)).place())
        assertEquals("the field over the list names the project", "fix", here.copy(narrowed = true).place())
        assertEquals("nothing is left to say but what came out", "Done.", here.copy(narrowed = true, branch = null, said = "Done.", section = ThreadSection.Settled).word()?.text)
        assertEquals("nothing differs, so it says what came out", "Done.", here.copy(group = GroupDifferences(false, false, false, false), said = "Done.").word()?.text)
    }

    @Test
    fun `without times of its own snoozing starts an hour on, at a quarter`() {
        fun at(time: String) = java.time.Instant.parse(time).toEpochMilli()
        assertEquals(at("2026-12-22T17:15:00Z"), anHourOn(at("2026-12-22T16:14:07Z")))
        assertEquals(at("2026-12-22T17:15:00Z"), anHourOn(at("2026-12-22T16:15:00Z")))
        assertEquals("over midnight", at("2026-12-23T00:45:00Z"), anHourOn(at("2026-12-22T23:30:01Z")))
    }

    @Test
    fun `requests are told in plain words`() {
        val app = RuntimeEnvironment.getApplication()
        fun thread(request: String?, child: ChildRequest? = null) =
            HomeThread("a", archived("1", "t", 1).copy(pendingRuntimeRequest = request?.let { PendingRequest("q", it, 1) }), child)
        fun ask(kind: ThreadStatus, request: String?, child: ChildRequest? = null) = app.getString(asked(kind, thread(request, child))!!)
        fun heading(kind: ThreadStatus, request: String? = null) = app.getString(requestHeadline(kind, thread(request)))
        assertEquals("Approval requested", heading(ThreadStatus.Approval, "command"))
        assertEquals("Input requested", heading(ThreadStatus.Approval, "mcp-elicitation"))
        assertEquals("Input requested", heading(ThreadStatus.Input, "user_input"))
        assertEquals("Action needed", heading(ThreadStatus.Action))
        assertEquals("A guest wrote a message", heading(ThreadStatus.Request))
        assertEquals("Asks to run a command", ask(ThreadStatus.Approval, "command"))
        assertEquals("Asks for your approval", ask(ThreadStatus.Approval, "something-new"))
        assertEquals("A subagent asks for approval", ask(ThreadStatus.Approval, null, ChildRequest.Approval))
        assertEquals("Has a question", ask(ThreadStatus.Input, "user_input"))
        assertEquals("A subagent has a question", ask(ThreadStatus.Input, null, ChildRequest.Input))
    }

    private fun archived(id: String, title: String, at: Long, project: String = "p") =
        ThreadShell(id = id, projectId = project, title = title, modelSelection = ModelSelection("codex", "m"), createdAt = 1, archivedAt = at)

    private val page = ArchivePage(
        "a", "Mac",
        listOf(ProjectShell("p", "Shop", workspaceRoot = "/code/shop", createdAt = 1), ProjectShell("q", "Blog", workspaceRoot = "/code/blog", createdAt = 1)),
        listOf(archived("1", "Fix login", 10), archived("2", "Add cart", 30), archived("3", "Write post", 20, "q")),
    )

    private fun titles(query: String = "", oldest: Boolean = false, only: String? = null) =
        archiveGroups(listOf(page), only, query, oldest, several = false, now = 100).map { group -> group.title to group.rows.map { it.title } }

    @Test
    fun `the archive groups by project and orders both ways`() {
        assertEquals(listOf("Shop" to listOf("Add cart", "Fix login"), "Blog" to listOf("Write post")), titles())
        assertEquals(listOf("Shop" to listOf("Fix login", "Add cart"), "Blog" to listOf("Write post")), titles(oldest = true))
        assertEquals(emptyList<Any>(), titles(only = "b"))
    }

    @Test
    fun `searching the archive finds threads, and whole projects by name or folder`() {
        assertEquals(listOf("Shop" to listOf("Fix login")), titles("login"))
        assertEquals(listOf("Shop" to listOf("Add cart", "Fix login")), titles("shop"))
        assertEquals(listOf("Blog" to listOf("Write post")), titles("code/blog"))
    }

    @Test
    fun `an archived thread says only what its heading does not`() {
        val said = archived("4", "Prompt polish", 40, "q").copy(latestVisibleMessage = LatestMessage("m", "assistant", "All done.\n\nThe **draft** is shorter now.", 1))
        val branch = archived("5", "Reply draft", 50, "q").copy(branch = "t3/reply")
        val here = ArchivePage("a", "Mac", page.projects, page.threads.filter { it.projectId == "q" } + said + branch)
        val group = archiveGroups(listOf(here), null, "", oldestFirst = false, several = true, now = 100).single()
        assertEquals("Blog" to "Mac", group.title to group.machine)
        assertEquals(listOf("reply", "The draft is shorter now.", ""), group.rows.map { it.facts })
    }

    @Test fun `a group's color covers its heading and its rows and nothing after them`() {
        fun heading(id: String, icon: ProjectIcon?) = HomeItem.Heading(HeadingRow(id, ThreadGroup(id, id), ThreadSection.Active, emptyList(), "2", true, null, 0, null, true, true, true, true).let { it.copy(group = it.group.copy(icon = icon)) })
        fun line(key: String, grouped: Boolean = true) = HomeItem.Row(row().copy(key = key, group = GroupDifferences(false, false, false, false).takeIf { grouped }))
        val tints = groupTints(
            listOf(
                heading("letters", ProjectIcon("monogram", text = "A", color = "teal")), line("1"), line("2"), line("alone", grouped = false),
                heading("closed", ProjectIcon("lucide", name = "star", color = "rose")),
                heading("emoji", ProjectIcon("emoji", emoji = "x")), line("3"),
                heading("plain", null), line("4"),
            ),
        )
        assertEquals(
            mapOf(
                "group:letters" to "teal", "1" to "teal", "2" to "teal", "group:closed" to "rose",
            ),
            tints,
        )
    }

    @Test fun `a computer that keeps failing stays out of reach until it answers`() {
        val reach = OutOfReach()
        val lost = Link.Retrying(1, LinkProblem({ "lost" }, LinkPart.Machine, LinkTrouble.Network))
        fun look(link: Link, at: Long) = reach.observe(mapOf("a" to link), at)
        assertEquals(emptySet<String>(), look(Link.Connecting, 100_000).found.keys)
        // Nothing is said in the first seconds, and the list knows when to look again.
        assertEquals(105_000L, look(Link.Connecting, 102_000).nextAt)
        assertEquals(setOf("a"), look(Link.Connecting, 105_000).found.keys)
        look(Link.Online, 106_000)
        assertEquals(emptySet<String>(), look(Link.Connecting, 107_000).found.keys)
        assertEquals(setOf("a"), look(lost, 108_000).found.keys)
        // The next attempt does not bring "Connecting" back.
        assertEquals(setOf("a"), look(Link.Connecting, 110_000).found.keys)
        assertEquals(emptySet<String>(), look(Link.Off, 111_000).found.keys)
        // After a long time away it starts over.
        look(lost, 112_000)
        assertEquals(emptySet<String>(), look(Link.Connecting, 300_000).found.keys)
    }

    @Test fun `a list that is kept follows a new language`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val store = HomeStore.of(Graph(RuntimeEnvironment.getApplication(), scope))
        val watching = scope.launch { store.state.collect { } }
        suspend fun told(right: (String) -> Boolean) = withTimeout(10_000) { store.state.first { it.empty != null && right(it.empty.message) }.empty!!.message }
        try {
            val initial = told { it.isNotEmpty() }
            assertEquals(say(R.string.home_empty_no_computer), initial)
            RuntimeEnvironment.setQualifiers("+en-rXA")
            store.locales.value = LocaleList.forLanguageTags("en-XA")
            val translated = told { it != initial }
            assertTrue(translated.startsWith("["))
            assertEquals(say(R.string.home_empty_no_computer), translated)
        } finally {
            watching.cancel()
            scope.cancel()
        }
    }

    @Test fun `a new row fades in only where nothing solid uncovers it`() {
        val rows = listOf("1", "2", "3").map { HomeItem.Row(row().copy(key = it)) }
        val label = HomeItem.Label("label", "Recent")
        fun fades(before: Set<String>?, items: List<HomeItem>) = fading(before, items.map { it.key }, dev.mako.vita.code.ui.cardPlaces(items) { it.inCard })
        assertEquals(emptySet<String>(), fades(null, rows))
        // The old row below slides away and shows it, and at the end the edge of the card does.
        assertEquals(emptySet<String>(), fades(setOf("2", "3"), rows))
        assertEquals(emptySet<String>(), fades(setOf("1", "label"), rows + label))
        // A card that was not there has nothing that could uncover it, and a heading lets everything through.
        assertEquals(setOf("label", "1", "2", "3"), fades(setOf("other"), listOf(label) + rows))
    }

    @Test
    fun `a long name keeps its beginning in the headline`() {
        assertEquals("Release build", shortName(" Release build "))
        assertEquals("Fix the race between saving a draft…", shortName("Fix the race between saving a draft and sending it when the phone comes back online"))
        assertTrue(shortName("a".repeat(80)).length <= 37)
    }
}
