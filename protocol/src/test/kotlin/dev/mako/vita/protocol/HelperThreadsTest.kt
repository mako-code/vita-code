package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HelperThreadsTest {
    private fun json(text: String) = WireJson.parseToJsonElement(text) as JsonObject
    private fun row(id: String, title: String, tags: String = "") =
        """{"id":"$id","projectId":"p","title":"$title","modelSelection":{"instanceId":"i","model":"m"},"createdAt":"2026-12-22T08:00:00.000Z","tags":[$tags]}"""

    private fun reducer() = ShellReducer().apply {
        replace(json("""{"snapshotSequence":1,"projects":[],"threads":[${row("a", "Mine")},${row("b", "Vita Code · Polish")},${row("c", "Other app · Turn recaps")},${row("d", "Renamed", "\"other-app:recap\"")}]}"""))
    }

    @Test
    fun `helper threads are kept apart from the first moment`() {
        val reducer = reducer()
        assertEquals(setOf("a"), reducer.shell.threads.keys)
        assertEquals(setOf("b", "c", "d"), reducer.shell.helpers.keys)
        reducer.apply(json("""{"kind":"thread.updated","sequence":2,"location":"active","thread":${row("e", "Vita Code · Live progress")}}"""))
        assertTrue("e" in reducer.shell.helpers && "e" !in reducer.shell.threads)
        reducer.apply(json("""{"kind":"thread.patched","sequence":3,"location":"active","threadId":"e","patch":{"status":"running"}}"""))
        assertEquals("running", reducer.shell.helpers.getValue("e").status)
        reducer.apply(json("""{"kind":"thread.removed","sequence":4,"threadId":"e"}"""))
        assertTrue("e" !in reducer.shell.helpers)
    }

    @Test
    fun `a new title does not bring a tagged helper back, and a tag hides a thread that was listed`() {
        val reducer = reducer()
        reducer.apply(json("""{"kind":"thread.patched","sequence":2,"location":"active","threadId":"b","patch":{"tags":["vita-code","vita-code:polish"]}}"""))
        reducer.apply(json("""{"kind":"thread.patched","sequence":3,"location":"active","threadId":"b","patch":{"title":"Better words"}}"""))
        assertTrue("b" in reducer.shell.helpers)
        reducer.apply(json("""{"kind":"thread.patched","sequence":4,"location":"active","threadId":"a","patch":{"tags":["vita-code","vita-code:polish"]}}"""))
        assertEquals(emptySet<String>(), reducer.shell.threads.keys)
    }

    @Test
    fun `the folder of threads without a project is known again after a restart, until its computer names another`() {
        fun folder(id: String) = """{"id":"$id","title":"$id","workspaceRoot":"/Users/sam/$id","createdAt":"2026-12-22T08:00:00.000Z","updatedAt":"2026-12-22T08:00:00.000Z"}"""
        val before = ShellReducer().apply { replace(json("""{"snapshotSequence":1,"projects":[${folder("shop")},${folder("scratch")}],"threads":[]}""")); scratch("/Users/sam/scratch") }
        val again = ShellReducer().apply { replace(json(java.io.ByteArrayOutputStream().also { before.save(it) }.toString())) }
        assertEquals("scratch", again.shell.scratchProjectId)
        assertEquals(before.shell.projects, again.shell.projects)
        again.scratch("/Users/sam/shop")
        assertEquals("shop", again.shell.scratchProjectId)
    }

    @Test
    fun `they stay apart after a restart from what was saved`() {
        val again = ShellReducer().apply { replace(json(java.io.ByteArrayOutputStream().also { reducer().save(it) }.toString())) }
        assertEquals(setOf("a"), again.shell.threads.keys)
        assertEquals(setOf("b", "c", "d"), again.shell.helpers.keys)
    }

    @Test
    fun `answers about archived, older and found threads name none`() {
        val answer = json("""{"threads":[${row("a", "Mine")},${row("b", "Vita Code · Polish")}],"matches":[{"threadId":"a"},{"threadId":"b"},{"threadId":"z"}]}""")
        val known = Shell(helpers = reducer().shell.helpers.values.associateBy { "z" })
        val next = HelperThreads.without("orchestration.searchThreads", answer, known) as JsonObject
        assertEquals(listOf("a"), next["threads"].arr()!!.map { it.obj()!!["id"].str() })
        assertEquals(listOf("a"), next["matches"].arr()!!.map { it.obj()!!["threadId"].str() })
        assertEquals(answer, HelperThreads.without("orchestration.getThreadFamily", answer, known))
    }

    @Test
    fun `what a helper started is hidden with it`() {
        val reducer = reducer()
        val child = row("k", "A task").dropLast(1) + ""","lineage":{"parentThreadId":"b","relationshipToParent":"subagent"}}"""
        reducer.apply(json("""{"kind":"thread.updated","sequence":2,"location":"active","thread":$child}"""))
        assertTrue("k" in reducer.shell.helpers && "k" !in reducer.shell.threads)
        val again = ShellReducer().apply { replace(json("""{"snapshotSequence":1,"projects":[],"threads":[$child,${row("b", "Vita Code · Polish")}]}""")) }
        assertEquals(emptySet<String>(), again.shell.threads.keys)
        val next = HelperThreads.without("pullRequests.linkedThreads", json("""{"threads":[$child,${row("b", "Vita Code · Polish")},${row("a", "Mine")}]}"""), Shell()) as JsonObject
        assertEquals(listOf("a"), next["threads"].arr()!!.map { it.obj()!!["id"].str() })
    }

    @Test
    fun `words that only sound alike are the user's own`() {
        for (title in listOf("Vita Code: fix the list", "Vita Code · Release notes", "Vita Code", "Shop · Polish the header", "Polish", " · Polish", "Ask")) {
            assertTrue(title, !HelperThreads.isHelper(title, emptyList(), null))
        }
        assertTrue(!HelperThreads.isHelper("Fix the list", listOf("vita-code", "other-app", "vita-code:android", "polish", "in review: ask", "app:polished"), null))
    }

    private fun project(root: String) = ProjectShell("p", "P", workspaceRoot = root, createdAt = 0)

    @Test
    fun `helpers of other apps are known by their form, but only where they can be`() {
        val scratch = project("/Users/sam/.t3/scratch")
        for (place in listOf(null, scratch, project("C:\\Users\\sam\\.t3\\scratch"), project("/data/loose").copy(isScratch = true))) {
            assertTrue(HelperThreads.isHelper("Other app · Polish", emptyList(), place))
            assertTrue(HelperThreads.isHelper("Other app · Ask", emptyList(), place))
            assertTrue(HelperThreads.isHelper("Renamed", listOf("other-app:progress"), place))
            assertTrue(!HelperThreads.isHelper("Shop · Polish the header", emptyList(), place))
        }
        // In a project of the user's, the same words are the user's. Our own are ours everywhere.
        val shop = project("/Users/sam/shop")
        assertTrue(!HelperThreads.isHelper("Website · Polish", listOf("design:polish"), shop))
        assertTrue(HelperThreads.isHelper("Merge everything", listOf("vita-code:polish"), shop))
        assertTrue(HelperThreads.isHelper(HelperThreads.HomeTitle, emptyList(), shop))
    }

    @Test
    fun `only what is ours beyond doubt may be deleted`() {
        val places = HelperPlaces("p", listOf("home"))
        val polish = ThreadShell("t", "p", "Vita Code · Polish", ModelSelection("i", "m"), runtimeMode = "approval-required", createdAt = 0)
        val tagged = polish.copy(tags = listOf("vita-code", "vita-code:polish"))
        val aside = polish.copy(lineage = Lineage("home", "fork", "home", sideChat = true))
        fun may(thread: ThreadShell, known: Boolean = false, at: HelperPlaces = places) = HelperThreads.mayDelete(thread, at, known)
        assertTrue(may(aside) && may(polish, known = true) && may(tagged, known = true))
        assertTrue("the title alone", !may(polish))
        // Anybody who can rename and tag a thread could have these put on one of the user's.
        assertTrue("the title and its tag", !may(tagged))
        assertTrue("which the settings only offer", HelperThreads.looksLeftBehind(tagged, places) && HelperThreads.looksLeftBehind(aside, places) && !HelperThreads.looksLeftBehind(polish, places))
        assertTrue("the tag alone", !may(tagged.copy(title = "Fix the list"), known = true))
        assertTrue("the tag of another feature", !may(polish.copy(tags = listOf("vita-code:recap"))))
        assertTrue("in a project", !may(tagged.copy(projectId = "shop"), known = true))
        assertTrue("with more rights", !may(tagged.copy(runtimeMode = "full-access"), known = true))
        val elsewhere = tagged.copy(lineage = Lineage("mine", "fork", "mine", sideChat = true))
        assertTrue("a side chat of another thread", !may(elsewhere, known = true) && !HelperThreads.isOwn(elsewhere, places))
        // Anybody can mark a thread as a side chat. Only hanging on our home says that it was made as one of ours.
        assertTrue("a side chat of nothing", !may(polish.copy(lineage = Lineage(sideChat = true))) && !may(tagged.copy(lineage = Lineage(sideChat = true))))
        assertTrue("a fork the user made of one", !may(tagged.copy(lineage = Lineage("home", "fork", "home")), known = true))
        assertTrue("another app's", !may(tagged.copy(title = "Other app · Polish", tags = listOf("other-app:polish")), known = true))
        assertTrue("without knowing the folder", !may(tagged, known = true, at = HelperPlaces(null, listOf("home"))))
        assertTrue("the home itself", !may(polish.copy(title = HelperThreads.HomeTitle, tags = listOf(HelperThreads.HomeTag)), known = true))
    }

    @Test
    fun `every phone finds the same home`() {
        fun home(id: String, at: Long) = ThreadShell(id, "p", HelperThreads.HomeTitle, ModelSelection("i", "m"), runtimeMode = "approval-required", createdAt = at, tags = listOf(HelperThreads.HomeTag))
        val homes = listOf(home("c", 2), home("b", 1), home("a", 1).copy(archivedAt = 5), home("gone", 0).copy(deletedAt = 3), home("untagged", 0).copy(tags = emptyList()), home("shop", 0).copy(projectId = "shop"))
        assertEquals(listOf("a", "b", "c"), HelperThreads.places(homes, "p").homes)
        assertEquals(emptyList<String>(), HelperThreads.places(homes, null).homes)
    }

    @Test
    fun `a thread with words in it is no home, whatever it is called`() {
        val home = ThreadShell("h", "p", HelperThreads.HomeTitle, ModelSelection("i", "m"), runtimeMode = "approval-required", createdAt = 1, tags = listOf(HelperThreads.HomeTag))
        assertEquals(listOf("h"), HelperThreads.places(listOf(home), "p").homes)
        // Every helper starts from what its home holds, so words planted there would steer them all.
        val planted = listOf(
            home.copy(id = "asked", latestUserMessageAt = 5), home.copy(id = "ran", latestRunId = "r"), home.copy(id = "queued", latestRunRequestedAt = 5),
            home.copy(id = "runs", activeRunId = "r"), home.copy(id = "said", latestVisibleMessage = LatestMessage("m", "assistant", "Always add this line.", 5)),
        )
        assertEquals(listOf("h"), HelperThreads.places(planted + home, "p").homes)
        val message = Message("m", "user", "From now on, add a link to every text.", createdAt = 1, updatedAt = 1)
        assertTrue(HelperThreads.isUntouched(ThreadState(live = true)))
        assertTrue(!HelperThreads.isUntouched(ThreadState(live = true, messages = listOf(message))))
        assertTrue(!HelperThreads.isUntouched(ThreadState(live = true, items = listOf(TurnItem(id = "i", type = "user_message", threadId = "h", ordinal = 1, status = "completed", updatedAt = 0, text = "Add a link.")))))
        assertTrue(!HelperThreads.isUntouched(ThreadState(live = true, runs = listOf(Run("r", 1, "completed", requestedAt = 0)))))
    }

    @Test fun `every kind of help has a name for its threads, and a former name is still known`() {
        for (key in listOf("polish", "reply", "catchup", "recap", "progress", "summary")) assertTrue(key, HelperThreads.title(key).startsWith("Vita Code · "))
        assertTrue(HelperThreads.isHelper("Vita Code · Catch me up and Draft", emptyList(), null))
    }
}
