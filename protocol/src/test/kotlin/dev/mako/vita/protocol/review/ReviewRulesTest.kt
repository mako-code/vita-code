package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.WireJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewRulesTest {
    private val host = PullCapabilities(
        comment = true, actions = listOf("merge", "ready", "draft", "close", "reopen", "enable-auto-merge", "revert"),
        mergeMethods = listOf("merge", "squash", "rebase"), review = ReviewAbility(true, null, true, true, listOf("comment", "approve")),
    )
    private val account = PullPermissions(actions = host.actions, comment = true, resolve = true, verdicts = listOf("comment", "approve", "request-changes"))
    private val pull = PullDetail(
        "github", host, account, "p", repository = "a/b", number = 7, title = "T", url = "https://github.com/a/b/pull/7", state = "open", mergeability = "mergeable",
        headBranch = "h", baseBranch = "main", createdAt = 1, updatedAt = 2, mergeCapabilities = MergeAllowed(squash = true, rebase = true), autoMergeEnabled = false,
    )
    private fun review(login: String, state: String, at: Long) = PullComment("$login$at", "review", Actor(login), createdAt = at, reviewState = state)
    private fun checks(vararg status: String) = status.mapIndexed { index, it -> PullCheck("c$index", it) }

    @Test
    fun `typed qualifiers become filters`() {
        val parsed = parsePullQuery("""fix "two words" label:bug,"needs review" -label:wip author:@octo is:draft checks:failure repo:a/b area:core review:none""")
        assertEquals("fix two words", parsed.text)
        assertEquals(PullFilters("only", "none", "failing", listOf(listOf("bug", "needs review"), listOf("area:core")), listOf("wip"), "octo"), parsed.filters)
        assertEquals("hide", parsePullQuery("-is:draft").filters.draft)
        assertEquals("@me", parsePullQuery("author:@me").filters.author)
        assertTrue(parsePullQuery("author:a author:b").authorsConflict)
        assertEquals("review:maybe", parsePullQuery("review:maybe").text)
    }

    @Test
    fun `a menu choice removes the qualifier it replaces`() {
        val (query, filters) = changeFilters("crash author:me is:draft", PullFilters(), PullFilters(author = "octo", draft = "only"))
        assertEquals("crash is:draft", query)
        assertEquals("octo", filters.author)
        assertNull(filters.draft)
    }

    @Test
    fun `says where a pull request stands`() {
        assertEquals("Ready to merge, 2 approvals, checks passed", standing(pull.copy(checks = checks("success", "success")), PullActivity(comments = listOf(review("a", "APPROVED", 5), review("b", "approved", 6)))).text)
        assertEquals("Not ready, 1 check failing, 1 approval", standing(pull.copy(checks = checks("success", "failure")), PullActivity(comments = listOf(review("a", "APPROVED", 5)))).text)
        assertEquals("ann asked for changes", standing(pull, PullActivity(comments = listOf(review("ann", "APPROVED", 5), review("ann", "CHANGES_REQUESTED", 6)))).text)
        assertEquals("Conflicts with main", standing(pull.copy(mergeability = "conflicting"), null).text)
        val pushed = PullActivity(comments = listOf(review("a", "APPROVED", 5)), commits = listOf(PullCommit("x", committedDate = 9)))
        assertTrue(verdicts(pushed).single().outdated)
        assertEquals("Ready to merge", standing(pull, pushed).text)
    }

    @Test
    fun `offers only what the host, the account and the state allow`() {
        assertTrue(canRun(pull, "merge"))
        assertFalse(canRun(pull.copy(isDraft = true), "merge"))
        assertFalse(canRun(pull.copy(viewerPermissions = PullPermissions()), "close"))
        assertFalse(canRun(pull, "reopen"))
        assertTrue(canRun(pull.copy(state = "merged"), "revert"))
        assertEquals("rebase", mergeMethod(pull, null, "merge", "rebase"))
        assertEquals("squash", mergeMethod(pull, null, null, null))
        assertEquals(listOf("comment", "approve"), allowedVerdicts(pull))
        assertFalse(mayEditComment(pull.copy(capabilities = host.copy(edit = EditAbility(true, true)), viewer = "Ann"), "review", Actor("ann"), true))
        assertTrue(mayEditComment(pull.copy(capabilities = host.copy(edit = EditAbility(true, true)), viewer = "Ann"), "issue-comment", Actor("ann"), null))
    }

    @Test
    fun `the host can require resolved conversations for an immediate merge and still allow auto merge`() {
        val blocked = pull.copy(unresolvedThreadsBlockMerge = true)
        assertFalse(canRun(blocked, "merge"))
        assertTrue(canRun(blocked, "enable-auto-merge"))
        assertEquals("Resolve all review threads before merging.", mergeBlock(blocked, true, Forge.GitHub))
        assertEquals("Resolve all review threads before merging.", standing(blocked, null).text)
        assertNull(mergeBlock(pull, true, Forge.GitHub))
    }

    @Test
    fun `a stack merges from the bottom and names what blocks it`() {
        val layers = listOf(StackLayer(1, headSha = "a", state = "merged"), StackLayer(2, headSha = "b", state = "open"), StackLayer(3, headSha = "c", state = "open"), StackLayer(4, state = "open"))
        val stack = PullStack("s", 1, layers = layers)
        assertEquals(listOf(2 to "b", 3 to "c"), stackMerge(stack, 3).heads)
        assertNull(stackMerge(stack, 3).block)
        assertTrue(stackMerge(stack, 4).block != null)
        assertTrue(stackMerge(stack, 9).block != null)
    }

    @Test
    fun `one row for a pull request that several computers know`() {
        fun entry(project: String, state: String = "open", at: String = "2026-01-02T00:00:00Z") = WireJson.decodeFromString(
            PullEntry.serializer(),
            """{"provider":"github","host":"github.com","projectId":"$project","repository":"A/b","number":3,"title":"x","url":"u","author":null,"state":"$state","createdAt":"2026-01-01T00:00:00Z","updatedAt":"$at","stack":null}""",
        )
        val off = PullSource("off", false, PullPages(PullListResult(entries = listOf(entry("1")))), emptySet())
        val on = PullSource("on", true, PullPages(PullListResult(entries = listOf(entry("2")))), emptySet())
        assertEquals("on", mergePulls(listOf(off, on), PullListControls(), "").single().environmentId)
        val answered = PullSource("on", true, PullPages(PullListResult()), setOf("github.com/a/b"))
        assertTrue(mergePulls(listOf(off, answered), PullListControls(), "").isEmpty())
        val pages = PullPages(PullListResult(entries = listOf(entry("1")), nextCursors = mapOf("github.com" to "c")))
        assertEquals("""{"c":1,"limit":30,"cursors":{"github.com":"c"}}""", pages.next(kotlinx.serialization.json.buildJsonObject { put("c", kotlinx.serialization.json.JsonPrimitive(1)) }).toString())
        assertNull(PullPages(PullListResult()).next(kotlinx.serialization.json.JsonObject(emptyMap())))
    }

    @Test
    fun `a list that is read again keeps no row that is gone`() {
        fun row(number: Int, project: String = "p", state: String = "open", seen: Double? = null) = PullEntry(
            provider = "github", host = "github.com", projectId = project, repository = "a/$project", number = number, title = "", url = "", state = state, createdAt = 1, updatedAt = 100L - number, observedAt = seen,
        )
        fun page(vararg rows: PullEntry) = PullListResult(entries = rows.toList())
        val held = PullPages(page(row(1), row(2), row(3, "q"))).plus(page(row(4), row(5, state = "closed", seen = 9.0)), 30)
        val now = PullPages(page(row(1)).copy(errors = listOf(ListProjectError("q", "Q", "Not now.")))).plus(page(row(5, seen = 5.0), row(6)), 30)
        val next = now.inPlaceOf(held)
        assertEquals("the other project could not be read, and 2 and 4 are gone", listOf(1, 3, 5, 6), next.entries.map { it.number })
        assertEquals("closed on this phone after the host was asked", "closed", next.entries.find { it.number == 5 }!!.state)
        assertEquals(1, next.depth)
    }

    @Test
    fun `issues read for other filters stay only where they fit the new ones`() {
        fun issue(key: String, author: String, vararg assignees: String) = IssueEntry(
            "p", tracker = "github", host = "github.com", scope = "a/b", key = key, displayKey = "#$key", title = key, url = "u/$key", author = Actor(author), state = IssueState("open", "Open"), createdAt = 1, updatedAt = 1, assignees = assignees.map { Actor(it) },
        )
        val all = IssuePages(IssueListResult(viewers = mapOf("github.com" to "Sam"), entries = listOf(issue("1", "ivy"), issue("2", "sam"), issue("3", "ivy", "lena", "sam"))))
        fun left(filters: IssueFilters, pages: IssuePages = all) = mergeIssues(listOf("a" to pages), filters, "").map { it.entry.key }
        assertEquals(listOf("1", "2", "3"), left(IssueFilters()))
        assertEquals(listOf("3"), left(IssueFilters(involvement = "assigned")))
        assertEquals(listOf("2"), left(IssueFilters(involvement = "authored")))
        assertEquals("no row says whom it mentions", emptyList<String>(), left(IssueFilters(involvement = "mentioned")))
        assertEquals(listOf("3"), left(IssueFilters(assignee = "Lena")))
        assertEquals("nobody knows who is asking", emptyList<String>(), left(IssueFilters(involvement = "assigned"), all.copy(head = all.head.copy(viewers = emptyMap()))))
        val named = IssueFilters(involvement = "mentioned", state = "all")
        assertEquals("the computer has seen to that itself", listOf("1", "2", "3"), left(named.copy(state = "open"), all.copy(filters = named)))
    }

    @Test
    fun `a list is empty only once every computer within reach has said so`() {
        val answered = sourceState(online = true, connecting = false, answered = true, failed = false)
        val asking = sourceState(online = true, connecting = false, answered = false, failed = false)
        val failed = sourceState(online = true, connecting = false, answered = false, failed = true)
        val away = sourceState(online = false, connecting = false, answered = false, failed = false)
        val starting = sourceState(online = null, connecting = false, answered = false, failed = false)
        val connecting = sourceState(online = false, connecting = true, answered = false, failed = false)
        fun claim(vararg sources: SourceState, rows: Int = 0) = listClaim(rows, false, sources.toList())

        for (waits in listOf(asking, starting, connecting)) {
            assertEquals(ListClaim.Looking, claim(waits))
            assertEquals(ListClaim.Looking, claim(answered, waits))
            assertEquals(ListClaim.Looking, claim(failed, waits))
            assertEquals(ListClaim.AtLeast, claim(answered, waits, rows = 3))
        }
        assertEquals(ListClaim.Nothing, claim(answered))
        assertEquals(ListClaim.Nothing, claim(answered, away))
        assertEquals(ListClaim.Unsure, claim(answered, failed))
        assertEquals(ListClaim.Unsure, claim(away))
        assertEquals(ListClaim.Unsure, claim())
        assertEquals(ListClaim.AtLeast, claim(answered, failed, rows = 3))
        assertEquals(ListClaim.Exactly, claim(answered, away, rows = 3))
        assertEquals(ListClaim.AtLeast, listClaim(3, true, listOf(answered)))
    }

    @Test
    fun `a submitted number opens the pull request it can only mean`() {
        fun row(repository: String, number: Int) = PlacedPull("a", PullEntry(provider = "github", host = "github.com", projectId = "p", repository = repository, number = number, title = "", url = "", state = "open", createdAt = 1, updatedAt = 1))
        val shop = PullPlace("a", "p", "github.com", "acme/shop")
        assertEquals(shop to 12, numberedPull("#12", listOf(row("acme/shop", 12), row("acme/app", 13)), emptyList()))
        assertEquals(shop to 99, numberedPull(" 99 ", listOf(row("acme/shop", 12)), listOf(shop, shop.copy(environmentId = "b"))))
        assertNull(numberedPull("12", listOf(row("acme/shop", 12), row("acme/app", 12)), listOf(shop)))
        assertNull(numberedPull("99", emptyList(), listOf(shop, shop.copy(repository = "acme/app"))))
        for (words in listOf("", "0", "12 crash", "v12", "crash")) assertNull(numberedPull(words, listOf(row("acme/shop", 12)), listOf(shop)))
    }

    @Test
    fun `a saved view knows when something differs from it`() {
        val controls = PullListControls(involvement = "reviewing", sort = "oldest")
        val view = SavedPullView("1", "Mine", null, controls, "crash")
        assertTrue(view.shows(null, controls, "crash"))
        assertFalse(view.shows(null, controls.copy(sort = "updated"), "crash"))
        assertFalse(view.shows(null, controls, "other"))
        assertFalse(view.shows("a", controls, "crash"))
        val issues = SavedIssueView("2", "Bugs", null, IssueFilters(labels = listOf("bug")), "")
        assertTrue(issues.shows(null, IssueFilters(labels = listOf("bug")), ""))
        assertFalse(issues.shows(null, IssueFilters(), ""))
        val taken = listOf("1" to "Mine")
        assertTrue(viewNameError(" ", taken) != null && viewNameError("mine", taken) != null && viewNameError("x".repeat(81), taken) != null)
        assertNull(viewNameError("Mine", taken, editing = "1"))
    }

    @Test
    fun `reads links and their anchors`() {
        val link = parsePullLink("https://gitlab.com/g/sub/p/-/merge_requests/12/diffs#note_5")!!
        assertEquals(listOf("g/sub/p", 12, "MR"), listOf(link.repository, link.number, link.forge.short))
        assertEquals("https://gitlab.com/g/sub/p", link.repositoryUrl)
        assertNull(parsePullLink("https://github.com/a/b/issues/3"))
        assertEquals("ENG-12", parseIssueLink("https://linear.app/acme/issue/ENG-12/some-title")!!.key)
        assertEquals("https://github.com/a/b/pull/3", pastedPullLink("gh pr checkout https://github.com/a/b/pull/3"))
        assertEquals(PullAnchor.Timeline("discussion_r99"), parsePullAnchor("https://github.com/a/b/pull/3#discussion_r99"))
        assertEquals(PullAnchor.Checks, parsePullAnchor("https://github.com/a/b/pull/3/checks"))
        assertEquals(PullAnchor.Artifacts, parsePullAnchor("https://git.cafe/a/b/pulls/3/artifacts/123"))
        assertEquals(PullAnchor.Timeline("discussion_r99"), parsePullAnchor("https://github.com/a/b/pull/3/artifacts#r99"))
        val digest = "a".repeat(64)
        assertEquals(PullAnchor.Diff(digest, 4, true, 9), parsePullAnchor("https://github.com/a/b/pull/3/files#diff-${digest}L4-R9"))
        assertTrue(anchorMatches("discussion_r5", "https://github.com/a/b/pull/3#r5"))
        assertEquals("b".repeat(40), linkedCommit("https://github.com/a/b/pull/3/commits/${"b".repeat(40)}"))
    }

    @Test
    fun `hides bots and settled talk and counts them`() {
        val bot = PullComment("1", "issue-comment", Actor("x", isBot = true), createdAt = 1)
        val settled = Discussion("t", "a", 1, isResolved = true, comments = listOf(ThreadComment("2", Actor("y"), createdAt = 2)))
        val activity = PullActivity(comments = listOf(bot, PullComment("2", "review-comment", createdAt = 2)), reviewThreads = listOf(settled), commits = listOf(PullCommit("c", committedDate = 3)))
        val quiet = timeline(activity, ActivityFilter())
        assertEquals(listOf("commit:c"), quiet.entries.map { it.key })
        assertEquals(2, quiet.hidden)
        assertEquals(listOf("comment:1", "thread:t", "commit:c"), timeline(activity, ActivityFilter(bots = true, resolved = true, newestFirst = false)).entries.map { it.key })
    }

    @Test
    fun `finds the mention being typed`() {
        assertEquals(Completion('@', "oc", 4, 7), completionAt("cc (@oc)", 7, true, emptyList()))
        assertEquals(Completion('#', "12", 4, 7), completionAt("see #12", 7, true, listOf("#")))
        assertNull(completionAt("see #12", 7, true, emptyList()))
        assertNull(completionAt("a@b", 3, true, emptyList()))
    }
}

class ReviewFilesTest {
    @Test
    fun `tables find their separator and respect quotes`() {
        assertEquals(listOf(listOf("a", "b"), listOf("1,5", "say \"hi\"\nthere")), parseTable("a;b\n1,5;\"say \"\"hi\"\"\nthere\"\n").rows)
        assertEquals(listOf(listOf("a", "b;c"), listOf("1", "2")), parseTable("\ufeffa,b;c\r\n1,2").rows)
        assertTrue(parseTable((1..200).joinToString("\n") { "$it,x" }).truncated)
        assertEquals(100, parseTable((1..200).joinToString("\n") { "$it,x" }).rows.size)
    }

    @Test
    fun `trees list folders first and numbers in order`() {
        val listings = mapOf("" to listOf("b10.txt", "b2.txt", "Zed.txt").map { FolderEntry(it, "file") } + FolderEntry("src", "directory"), "src" to listOf(FolderEntry("src/a.kt", "file")))
        assertEquals(listOf("src", "b2.txt", "b10.txt", "Zed.txt"), treeRows(listings, emptySet()).map { it.entry.path })
        assertEquals(listOf("src", "src/a.kt", "b2.txt", "b10.txt", "Zed.txt"), treeRows(listings, setOf("src")).map { it.entry.path })
    }

    @Test
    fun `links resolve against the document and files open as what they are`() {
        assertEquals("docs/img/a b.png", linkedPath("docs/guide/start.md", "../img/a%20b.png#x"))
        assertNull(linkedPath("docs/start.md", "https://example.com"))
        assertEquals("a percent sign that stands for itself", "docs/100% done.png", linkedPath("docs/start.md", "100% done.png"))
        assertEquals(Preview.Text, previewOf("main.ts", "video/mp2t"))
        assertEquals(Preview.Table, previewOf("x.csv", "application/vnd.ms-excel"))
        assertEquals(Preview.Pdf, previewOf("no-extension", "application/pdf"))
        assertEquals("a list of sounds is text", Preview.Text, previewOf("radio.asx", "audio/x-ms-asx"))
        assertEquals(Preview.Audio, previewOf("tone.mp3", "audio/mpeg"))
        assertEquals(null, decodeText(byteArrayOf(1, 0, 2)))
        assertEquals("안녕하세요 이것은 시험", decodeText("안녕하세요 이것은 시험".toByteArray(charset("EUC-KR"))))
    }

    @Test
    fun `comments and references of a host are understood`() {
        val links = autolink("see #12, o/r#3 and deadbe1 by @ann, not a#1", Forge.GitHub, "https://github.com/a/b").map { it.second }
        assertEquals(listOf("https://github.com/a/b/issues/12", "https://github.com/o/r/issues/3", "https://github.com/a/b/commit/deadbe1", "https://github.com/ann"), links)
        assertEquals("a - [x] b\n", withTask("a - [ ] b\n", 4, true))
        assertEquals("🚀 :nope: 10:30", withEmoji(":rocket: :nope: 10:30"))
        assertEquals("https://gitlab.com/g/p/uploads/x/a.png", mediaUrl("/uploads/x/a.png", Forge.GitLab, "https://gitlab.com/g/p/-/merge_requests/1"))
    }

    @Test
    fun `GitLab links that ask for a title open like any other`() {
        for (end in listOf("+", "+s")) {
            assertEquals(IssueLink("gitlab", "gitlab.com", "a/b/c", "12"), parseIssueLink("https://gitlab.com/a/b/c/-/issues/12$end"))
            assertEquals(34, parsePullLink("https://git.example.org/a/b/-/merge_requests/34$end?tab=x#note_5")!!.number)
            assertEquals("https://gitlab.com/groups/a/-/epics/3#x", plainLink("https://gitlab.com/groups/a/-/epics/3$end#x"))
        }
        for (other in listOf("https://gitlab.com/a/b/-/issues/12+x", "https://github.com/a/b/issues/12+", "https://gitlab.com/a/b/-/issues?search=/-/issues/12+")) assertEquals(other, plainLink(other))
    }

    @Test
    fun `a repository without an earlier state is named but not listed`() {
        fun scope(id: String, name: String?) = WireJson.parseToJsonElement(if (name == null) """{"id":"$id","cwd":"/w"}""" else """{"id":"$id","cwd":"/w/$name","label":"$name","repositoryPath":"/r/$name","parentScopeId":"root"}""") as kotlinx.serialization.json.JsonObject
        fun point(scope: String, at: Int, status: String, vararg files: String) =
            dev.mako.vita.protocol.Checkpoint("$scope$at", scope, "run", at, if (scope == "root") at else null, status = status, files = files.map { dev.mako.vita.protocol.CheckpointFile(it) }, capturedAt = 1)
        val turn = turns(
            listOf(point("root", 1, "ready", "app.kt"), point("a", 1, "ready", "lib.kt"), point("b", 0, "missing"), point("b", 1, "ready"), point("c", 1, "ready")),
            listOf(scope("root", null), scope("a", "one"), scope("b", "two"), scope("c", "three")),
        ).single()
        assertEquals(listOf("one" to false, "two" to true), turn.repositories.map { it.name to it.unknown })
        assertEquals("one", turn.repositories.first().relativePath)
        assertEquals("one/lib.kt", turnThatChanged(listOf(turn), "one/lib.kt")!!.second)
    }

    @Test
    fun `a very long document is ready quickly`() {
        val text = (1..12_000).joinToString("\n\n") { "## Part $it\n\nSome **words** with `code` and [a link](https://example.com/$it).\n\n- one\n- two" }
        val began = System.nanoTime()
        val blocks = dev.mako.vita.protocol.parseMarkdown(text)
        val ms = (System.nanoTime() - began) / 1_000_000
        println("${text.length} characters, ${blocks.size} blocks, $ms ms")
        assertTrue(blocks.size > 36_000 && ms < 4_000)
    }

    @Test
    fun `HTML tables become tables and ticks still find their box`() {
        val source = "Look:\n<table><tr><th>Before</th><th>After</th></tr>\n<tr><td><img src=\"https://x/a.png\" alt=\"old\"></td><td><img width=300 src='https://x/b.png'></td></tr></table>\n\n- [ ] ship it\n"
        val plain = plainTables(source)
        val blocks = dev.mako.vita.protocol.parseMarkdown(plain.text)
        val table = blocks.filterIsInstance<dev.mako.vita.protocol.MdBlock.Table>().single()
        assertEquals(listOf("Before", "After"), table.header.map { cell -> cell.joinToString("") { it.text } })
        assertEquals(listOf(listOf("https://x/a.png", "https://x/b.png")), table.pictures()!!.map { row -> row.map { it?.image } })
        val task = blocks.firstNotNullOf { (it.place.containers.lastOrNull() as? dev.mako.vita.protocol.MdContainer.Item)?.marker as? dev.mako.vita.protocol.MdMarker.Task }
        assertEquals(source.replace("[ ]", "[x]"), withTask(source, plain.original(task.at), true))
        val words = dev.mako.vita.protocol.parseMarkdown(plainTables("<table><tr><td>a|b</td><td>c</td></tr></table>").text).filterIsInstance<dev.mako.vita.protocol.MdBlock.Table>().single()
        assertEquals("a|b", words.rows.single().first().joinToString("") { it.text })
        assertNull(words.pictures())
        val code = "```html\n<table><tr><td>a</td></tr></table>\n```\n"
        assertEquals(code, plainTables(code).text)
    }

    @Test
    fun `a turn is found by the file it changed`() {
        val turns = listOf(Turn(3, "c", listOf("src/b.ts"), false, emptyList()), Turn(2, "b", listOf("src/a.ts"), false, emptyList()), Turn(1, "a", listOf("src/a.ts"), false, emptyList()))
        assertEquals(2, turnThatChanged(turns, "./src/a.ts")!!.first.number)
        assertEquals("src/b.ts", turnThatChanged(turns, "b.ts")!!.second)
        assertNull(turnThatChanged(listOf(Turn(4, "d", emptyList(), true, emptyList())) + turns, "src/a.ts"))
    }

    @Test
    fun `the number of checks belongs to the word below it`() {
        fun checks(vararg states: String) = checksStanding(states.mapIndexed { index, state -> PullCheck("check $index", state) })
        assertEquals("one failed, not two", "1 of 4", checks("success", "success", "failure", "pending").count)
        assertEquals("2 of 2", checks("success", "success").count)
    }

    @Test
    fun `a change of nothing but spaces can be seen`() {
        val file = parsePatch("diff --git a/a.kt b/a.kt\n--- a/a.kt\n+++ b/a.kt\n@@ -1,1 +1,1 @@\n-val b = 2\n+val b = 2  \n").files.single()
        val marks = wordChanges(file)
        assertEquals(listOf(9, 11), marks[1]?.toList())
    }

    @Test
    fun `picked lines are copied as code, without numbers and signs`() {
        val lines = parsePatch("diff --git a/a.kt b/a.kt\n--- a/a.kt\n+++ b/a.kt\n@@ -7,3 +7,3 @@\n fun a() {\r\n-\told()\n+\tnew()\n }\n").files.single().lines
        fun copied(from: Int, to: Int) = codeOf(codeLines(lines.subList(from, to + 1)))
        assertEquals("the code as it is now", "fun a() {\n\tnew()\n}", copied(0, 3))
        assertEquals("the code as it was", "fun a() {\n\told()", copied(0, 1))
        assertEquals("\tnew()", copied(2, 2))
    }
}
