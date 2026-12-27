package dev.mako.vita.protocol

import java.util.Locale
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkPresentationTest {
    @Test
    fun `token counts follow the device's language`() {
        val before = Locale.getDefault()
        try {
            val item = workItem("compaction").copy(beforeTokenCount = 45_600, afterTokenCount = 12_500)
            Locale.setDefault(Locale.GERMANY)
            assertEquals(CompactionTokenCounts("45,6K", "12,5K"), contextCompactionTokenCounts(item))
            Locale.setDefault(Locale.US)
            assertEquals("Summarized, 45.6K → 12.5K tokens", contextCompactionLabel(item))
            assertEquals(listOf("950", "1.50K", "1K", "1M", "200K"), listOf(950L, 1_500, 1_000, 999_999, 200_000).map(::formatWorkTokens))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `a thought keeps literal double asterisks and loses bold ones`() {
        val cases = listOf(
            "Use **bold**, ***both***, 这是**重点**内容 and **Read**/**Write**." to "Use bold, both, 这是重点内容 and Read/Write.",
            "Use foo**bar**baz now." to "Use foobarbaz now.",
            "Use **API**s, (**a note**) and **npm test**(ci) now." to "Use APIs, (a note) and npm test(ci) now.",
            "Check **/usr/bin/** now." to "Check /usr/bin/ now.",
            "Check **/usr/bin** now." to "Check /usr/bin now.",
            "Check **/path with spaces/** now, then **/my dir/**." to "Check /path with spaces/ now, then /my dir/.",
            "**Exploring apps/web/**\n\nI need to look at the rows." to "Exploring apps/web/",
            "Use **multiple\nlines** now." to "Use multiple lines now.",
            "**Inspecting the repo\n\nCheck packages/**" to "Inspecting the repo Check packages/**",
            "Compare **/*.ts, packages/**/src/**/*.ts, and dist/**." to "Compare **/*.ts, packages/**/src/**/*.ts, and dist/**.",
            "Compare **/*.ts, **/foo/**, and dist/**, then verify **bold**/path and (a+b)**2 = 4." to
                "Compare **/*.ts, **/foo/**, and dist/**, then verify bold/path and (a+b)**2 = 4.",
            "Ignore **\\node_modules and build\\** here." to "Ignore **\\node_modules and build\\** here.",
            "Compute 2**3 = 8, (a+b)**(n-1), arr[i]**2, and 2 ** 3." to "Compute 2**3 = 8, (a+b)**(n-1), arr[i]**2, and 2 ** 3.",
            "Square (a+b)**2 and (c)**(d), then f(**opts)." to "Square (a+b)**2 and (c)**(d), then f(**opts).",
            "Redacted ****1234 here." to "Redacted ****1234 here.",
            "Search `**/foo/**` and `2**3` next." to "Search **/foo/** and 2**3 next.",
            "Check **the `**/*.ts` glob** in dist/** now." to "Check the **/*.ts glob in dist/** now.",
            "See [Foo](https://en.wikipedia.org/wiki/Foo_(bar)) now." to "See Foo now.",
            "See [Foo](https://example.com/a\\)b) now." to "See Foo now.",
            "See ![diagram](img_(1).png) and [docs](https://x.dev)." to "See diagram and docs.",
        )
        for ((thought, expected) in cases) assertEquals(thought, expected, liveThoughtLine(thought))
    }

    @Test
    fun `a long thought is read quickly and without running out of stack`() {
        val started = System.nanoTime()
        for (part in listOf("_word ", "[label](", "**bold ", "`tick ", "*a ", "text without an end ", "(a [b ", "\n \n")) {
            liveThoughtLine(part.repeat(40_000))
            subagentCardDetail(part.repeat(10_000))
        }
        assertTrue("took too long", System.nanoTime() - started < 20_000_000_000)
    }

    @Test
    fun `a command's failure survives leaving out its output`() {
        for (item in listOf(
            workItem("command_execution").copy(input = workText("rg x"), exitCode = 2),
            workItem("command_execution").copy(input = workText("rg x"), output = workText("sh: missing-command: command not found")),
        )) {
            assertTrue(workEntryDisplayIndicatesToolFailure(workEntry(item)))
            assertNull(toolItemForDisplay(item).output)
        }
    }

    @Test
    fun `a zero exit code outranks failure text`() {
        val item = workItem("command_execution").copy(
            output = workText("logs/app.log:12: Error: ENOENT: no such file or directory"), exitCode = 0, outputIndicatesFailure = true,
        )
        val entry = workEntry(item, command = "rg -n \"ENOENT|exit code\" logs fixtures")
        assertFalse(workEntryIndicatesToolFailure(entry))
        assertFalse(workEntryDisplayIndicatesToolFailure(entry))
    }

    @Test
    fun `words that were searched for are no failure`() {
        fun status(item: TurnItem) = activityOf(TimelineRow(1, "local", "t", "x", item), null).status
        for (words in listOf("ENOENT", "command not found", "no such file or directory", "exit code 1")) {
            for (item in listOf(
                workItem("file_search").copy(pattern = words),
                workItem("web_search").copy(patterns = listOf(words)),
                workItem("approval_request").copy(prompt = "grep -r '$words' .", requestKind = "command"),
                workItem("subagent").copy(result = "The log said \"$words\", which is mended now."),
            )) {
                assertFalse("${item.type}: $words", status(item) == FeedStatus.Failure)
                assertEquals("${item.type}: $words", FeedStatus.Failure, status(item.copy(status = "failed")))
            }
        }
    }

    @Test
    fun `an error a tool returned as data reads as a failure`() {
        val failing = toolItem(workJson("""{"isError":true}"""), "T3-code.t3_project_clone")
        val entry = workEntry(failing, WorkStatus.InProgress, label = "T3-code.t3_project_clone")
        assertEquals("Failed to clone a repository", resolveWorkEntryToolPresentation(entry)?.displayName)
        assertTrue(workEntryDisplayIndicatesToolFailure(entry))
        val child = toolItem(workJson("""{"taskId":"child","status":"failed","summary":"command not found"}"""), "T3-code.task_status")
        assertFalse(workEntryDisplayIndicatesToolFailure(workEntry(child, label = "T3-code.task_status")))
    }

    @Test
    fun `browser tools are recognized whatever the provider calls them`() {
        for (name in listOf("mcp__t3-code__preview_click", "T3-code.preview_click")) {
            val entry = workEntry(toolItem(null, name), status = null, label = name)
            assertEquals(WorkToolPresentation("Clicking in the preview browser", "browser"), resolveWorkEntryToolPresentation(entry))
            assertEquals(WorkEntryIconName.Browser, workEntryIconName(entry))
        }
    }

    @Test
    fun `an image is pending until a read of it finishes`() {
        fun read(path: String, status: WorkStatus) = workEntry(toolItem(null, "Read"), status, viewedImagePath = path)
        assertEquals(
            listOf(ViewedImage("/repo/a.png", false), ViewedImage("/repo/b.png", true)),
            workEntriesViewedImages(
                listOf(
                    read("/repo/a.png", WorkStatus.Completed), read("/repo/b.png", WorkStatus.InProgress),
                    read("/repo/c.png", WorkStatus.Failed), read("/repo/a.png", WorkStatus.InProgress),
                ),
            ),
        )
        assertEquals(
            listOf(ViewedImage("/repo/b.png", false)),
            workEntriesViewedImages(listOf(read("/repo/b.png", WorkStatus.InProgress), read("/repo/b.png", WorkStatus.Completed))),
        )
    }

    @Test
    fun `a file read in several parts counts once`() {
        fun read(input: String) = workEntry(toolItem(null, "Read", input), toolTitle = "Read")
        val entries = listOf(
            read("""{"file_path":"/repo/src/a.ts"}"""), read("""{"file_path":"/repo/src/a.ts","offset":200}"""), read("""{"file_path":"/repo/src/b.ts"}"""),
        )
        assertEquals(ToolGroupSummary("Read 2 files", false), summarizeToolGroup(entries))
        assertEquals(ToolGroupSummaryKind.Action(ToolGroupAction.Read), toolGroupSummaryKind(entries))
    }

    @Test
    fun `a group names its two leading actions and counts the rest`() {
        val command = workEntry(workItem("command_execution"), label = "ls", toolTitle = "ls")
        val search = workEntry(workItem("file_search"), label = "Searched files", toolTitle = "Searched files")
        assertEquals("Ran 1 command and searched code 1 time", summarizeToolGroup(listOf(command, search)).summary)
        val edit = workEntry(workItem("file_change"))
        assertEquals("Ran 1 command, changed 1 file, and performed 1 other action", summarizeToolGroup(listOf(command, search, edit)).summary)
        val thought = workEntry(workItem("reasoning"))
        assertEquals("Thought (×2)", summarizeToolGroup(listOf(thought, thought)).summary)
        assertEquals("Ran 1 command", summarizeToolGroup(listOf(thought, command, workEntry(workItem("notification")))).summary)
    }

    @Test
    fun `hidden tool calls stay visible while they run or when they failed`() {
        val done = workEntry(workItem("command_execution"))
        val failed = workEntry(workItem("command_execution").copy(exitCode = 1))
        val running = workEntry(workItem("command_execution"), WorkStatus.InProgress)
        val hidden = { visibility: ToolCallVisibility -> listOf(done, failed, running).map { workEntryHiddenByToolCallVisibility(it, visibility) } }
        assertEquals(listOf(false, false, false), hidden(ToolCallVisibility.showAll))
        assertEquals(listOf(true, false, false), hidden(ToolCallVisibility.hideSuccessful))
        assertEquals(listOf(true, true, true), hidden(ToolCallVisibility.zen))
    }

    @Test
    fun `a provider error says how often it was tried`() {
        val item = workItem("error", "running").copy(
            failure = workJson("""{"class":"overloaded","message":"Busy."}"""),
            retry = workJson("""{"attempt":2,"maxAttempts":10,"retryDelayMs":1500}""").obj(),
        )
        assertEquals("Retrying provider (2/10)", providerErrorPresentation(item).label)
        assertTrue(providerErrorPresentation(item).detail.matches(Regex("Busy\\. Retrying in 1[.,]5s\\.")))
        assertEquals("Provider error after 2/10 retries", providerErrorPresentation(item.copy(status = "failed")).label)
        val once = item.copy(status = "completed", retry = workJson("""{"attempt":1,"maxAttempts":null,"retryDelayMs":null}""").obj())
        assertEquals(ProviderErrorPresentation("Provider recovered (1 retry)", "Busy."), providerErrorPresentation(once))
    }

    @Test
    fun `an opened image resolves to a file on the machine`() {
        fun path(source: String, root: String? = "/repo") = resolveViewedImageAsset(source, "thread", root)?.path
        assertEquals("/a/%2FUsers#1.png", path("/a/%2FUsers#1.png"))
        assertEquals("/repo/img/a.png", path("img/a.png"))
        assertEquals("img/a.png", path("img/a.png", null))
        assertEquals("/a b.png", path("file:///a%20b.png"))
        assertEquals("C:\\pics\\a.png", path("C:\\pics\\a.png"))
        assertNull(path("\\\\server\\share\\a.png"))
        assertNull(path("https://example.com/a.png"))
        assertNull(path("~/a.png"))
        assertEquals("a.png", resolveViewedImageAsset("/repo/a.png", "thread", null)?.alt)
    }

    @Test
    fun `durations choose their unit after rounding`() {
        val cases = mapOf(0L to "1ms", 800L to "800ms", 1_500L to "1.5s", 2_000L to "2s", 59_500L to "1m 0s", 3_600_000L to "1h", 3_725_000L to "1h 2m 5s")
        for ((ms, expected) in cases) assertEquals(expected, formatWorkDuration(ms))
    }

    @Test
    fun `an icon with an unsafe address is dropped`() {
        fun icon(url: String) = extractToolActivityPresentation(
            toolItem(null).copy(toolIcon = workJson("""{"_tag":"themed-logo","logoUrl":"$url"}""")),
        ).toolIcon?.get("logoUrl")
        assertEquals(JsonPrimitive("https://example.com/"), icon("https://example.com"))
        assertNull(icon("javascript:alert(1)"))
        assertEquals("computer", extractToolActivityPresentation(toolItem(null, "cua_repl.js")).toolSource?.get("kind").str())
    }

    @Test
    fun `a thought is shown by its newest heading outside of code`() {
        for ((thought, expected) in listOf(
            "**First**\n\nBody.\n\n**Second**\n\nMore.\n\n**Third**\n" to "Third",
            "**First**\r\n\r\nBody.\r\n\r\n**Second**\r\n" to "Second",
            // The last line can still grow into "**Note:** and more".
            "**First**\n\n**Note:**" to "First",
            "**First**\n\n```md\n**Not a heading**\n```\n" to "First",
            "**First**\n\n````\n```\n**Still code**\n````\n\n**Second**\n" to "Second",
            "**First**\n\n```inline```\n\n**Second**\n" to "Second",
            "**First**\n\n- ```\n  **Code**\n\n**Second**\n" to "Second",
        )) assertEquals(thought, expected, liveThoughtLine(thought))
    }
}
