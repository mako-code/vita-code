package dev.mako.vita.protocol

import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private fun at(minute: Int, second: Int = 0) = Instant.parse("2026-11-01T00:%02d:%02d.000Z".format(minute, second)).toEpochMilli()

private fun json(text: String): JsonElement = WireJson.parseToJsonElement(text)

private fun run(
    id: String, workflow: String = "release", title: String = id, status: String = "running", detail: String? = null, result: JsonElement? = null,
    parent: String? = null, parentStep: String? = null, started: Long = at(0), updated: Long = at(0), ended: Long? = null,
) = WorkflowRun(
    id, workflow, title = title, status = status, detail = detail, result = result, parentRunId = parent, parentStep = parentStep,
    startedAt = started, updatedAt = updated, endedAt = ended,
)

private fun step(name: String, kind: String, from: Long, to: Long?, status: String = if (to == null) "running" else "completed", detail: String? = null, thread: String? = null) =
    WorkflowStep(name, kind, status, detail = detail, threadId = thread, startedAt = from, endedAt = to)

private fun question(run: String, request: String = """{"title":"Ship?"}""", kind: String? = null, asked: Long = at(1)) =
    WorkflowQuestion(run, "approve", json(request), kind, asked)

private fun List<WorkflowNode>.ids() = map { it.run.runId }

class WorkflowRunsTest {
    @Test
    fun `puts what waits on a person first, then each workflow with its own runs`() {
        val groups = groupWorkflowRuns(
            listOf(WorkflowSummary("release", triggers = listOf("webhook tags")), WorkflowSummary("check"), WorkflowSummary("report", 2)),
            listOf(
                run("done", status = "completed", ended = at(9)),
                run("busy"),
                run("parent", status = "waiting", detail = "check"),
                run("child", workflow = "check", status = "paused", parent = "parent", parentStep = "check"),
                run("asks", workflow = "old", status = "waiting", detail = "approve"),
                run("orphan", workflow = "old", status = "completed", ended = at(8), parent = "x"),
            ),
            listOf(question("asks")),
        )
        assertEquals(listOf("parent", "asks"), groups.needsYou.ids())
        assertEquals(listOf("child"), groups.needsYou[0].children.ids())
        assertEquals(listOf("release", "old", "check", "report"), groups.workflows.map { it.name })
        assertEquals(listOf("busy", "done"), groups.workflows[0].let { it.active + it.finished }.ids())
        assertEquals(listOf("parent", "child", "asks", "busy", "done", "orphan"), groups.all().ids())
    }

    private fun told(run: WorkflowRun, vararg questions: WorkflowQuestion) =
        groupWorkflowRuns(emptyList(), listOf(run), questions.toList()).all().first().let { "${it.standing().word}: ${it.now()}" }

    @Test
    fun `says how a run stands and what it is at`() {
        assertEquals("Working: review is working", told(run("a", status = "waiting", detail = "agent review")))
        assertEquals("Sleeping: Sleeping at night", told(run("a", status = "waiting", detail = "sleep night")))
        assertEquals("Waiting: Waiting for ci", told(run("a", status = "waiting", detail = "ci")))
        assertEquals("Needs you: Asks: Ship?", told(run("a", status = "waiting", detail = "approve"), question("a")))
        assertEquals("Paused: build: exit 1", told(run("a", status = "paused", detail = "build: exit 1\n  at build.ts")))
        assertEquals("Done: merged: ba6ac73", told(run("a", status = "completed", ended = at(1), result = json("""{"merged":"ba6ac73"}"""))))
        assertEquals("Cancelled: superseded", told(run("a", status = "cancelled", ended = at(1), detail = "superseded")))
    }

    @Test
    fun `a run needs you while one it invoked asks`() {
        for ((status, detail) in listOf("waiting" to "agent review", "waiting" to "sleep night", "waiting" to "queue builders", "running" to null)) {
            val runs = listOf(run("parent", status = status, detail = detail), run("child", workflow = "check", status = "waiting", parent = "parent"))
            val parent = groupWorkflowRuns(emptyList(), runs, listOf(question("child"))).needsYou.first()
            assertEquals("Needs you: child: Asks: Ship?", "${parent.standing().word}: ${parent.now()}")
        }
    }

    @Test
    fun `sorts runs into three lists and opens on the most pressing`() {
        val groups = groupWorkflowRuns(
            emptyList(),
            listOf(
                run("old", status = "completed", ended = at(1), updated = at(1)), run("busy", updated = at(2)),
                run("stuck", status = "paused", updated = at(3)), run("new", status = "completed", ended = at(4), updated = at(4)),
            ),
            emptyList(),
        )
        assertEquals(listOf("stuck"), groups.lists().getValue(WorkflowTab.NeedsYou).ids())
        assertEquals(listOf("busy"), groups.lists().getValue(WorkflowTab.Running).ids())
        assertEquals(listOf("stuck", "busy", "new", "old"), groups.lists().getValue(WorkflowTab.All).ids())
        assertEquals(WorkflowTab.NeedsYou, groups.openingTab())
        assertEquals(WorkflowTab.Running, groupWorkflowRuns(emptyList(), listOf(run("busy")), emptyList()).openingTab())
        assertEquals(WorkflowTab.All, groupWorkflowRuns(emptyList(), listOf(run("old", status = "completed", ended = at(1))), emptyList()).openingTab())
    }

    @Test
    fun `skipped runs are listed only when asked for, except as a step of another run`() {
        val runs = listOf(run("a", status = "skipped"), run("b"), run("c", status = "skipped", parent = "b"))
        assertEquals(listOf("b", "c") to 1, listedWorkflowRuns(runs, false).let { listed -> listed.runs.map { it.runId } to listed.skipped })
        assertEquals(3, listedWorkflowRuns(runs, true).runs.size)
    }

    @Test
    fun `counts questions by declared kind and keeps the picked one`() {
        val workflows = listOf(WorkflowSummary("release", asks = listOf(WorkflowAsk("ship", "Ship it"), WorkflowAsk("name", "Naming"))))
        val nodes = groupWorkflowRuns(workflows, listOf(run("a"), run("b")), listOf(question("a", kind = "ship"), question("b", kind = "odd"))).needsYou
        assertEquals(listOf(WorkflowKind("ship", "Ship it", 1), WorkflowKind("", null, 1)), workflowKinds(listOf(workflows to nodes)))
        assertEquals(
            listOf(WorkflowKind("ship", "Ship it", 1), WorkflowKind("name", "Naming", 0), WorkflowKind("", null, 1)),
            workflowKinds(listOf(workflows to nodes), "name"),
        )
        assertEquals(emptyList<WorkflowKind>(), workflowKinds(listOf(emptyList<WorkflowSummary>() to nodes)))
        assertEquals(listOf("a"), nodes.filter { it.asksKind(workflows, "ship") }.ids())
    }

    @Test
    fun `changes keep the list a fresh snapshot would show`() {
        fun wire(id: String, minute: Int, status: String = "running") =
            """{"runId":"$id","workflow":"release","version":1,"title":"$id","status":"$status","detail":null,"result":null,"pauses":0,"retired":false,"resumesAt":null,
               "parentRunId":null,"parentStep":null,"startedAt":"2026-11-01T00:0$minute:00.000Z","updatedAt":"2026-11-01T00:00:00.000Z","endedAt":null}"""
        fun asks(id: String, title: String = "Ship?", minute: Int = 1) =
            """{"runId":"$id","name":"approve","request":{"title":"$title"},"askedAt":"2026-11-01T00:0$minute:00.000Z","thread":null}"""
        val first = (null as WorkflowSnapshot?).applying(
            json("""{"workflows":[],"runs":[${wire("c", 3)},${wire("b", 2)},${wire("a", 0)}],"questions":[${asks("b")},${asks("c")}]}""").obj()!!,
        )
        val next = first.applying(
            json(
                """{"_tag":"changed","runs":[${wire("b", 2, "completed")},${wire("d", 4)}],"removed":["a"],
                "questions":[${asks("d", minute = 2)},${asks("c", "Ship now?")}],"closed":[{"runId":"b","name":"approve"}]}""",
            ).obj()!!,
        )
        assertEquals(listOf("d" to "running", "c" to "running", "b" to "completed"), next.runs.map { it.runId to it.status })
        assertEquals(listOf("Ship now?", "Ship?"), next.questions.map { it.view.title })
        assertNull(next.runs[0].result)
    }

    @Test
    fun `a mark keeps whole characters and reads only a bounded start`() {
        assertEquals("E\u0301B", workflowMark("e\u0301clair build").letters)
        assertEquals("\uD83D\uDC69\u200D\uD83D\uDCBB", workflowMark("\uD83D\uDC69\u200D\uD83D\uDCBB").letters)
        assertEquals(32, workflowMark("a" + "\u0301".repeat(12_000) + "!").letters.length)
    }

    @Test
    fun `reads a question and drops parts of another shape`() {
        assertEquals(
            WorkflowQuestionView("Ship it?", listOf(WorkflowChoice("yes")), "Diff is small.", emptyList()),
            question("r", """{"title":"Ship it?","choices":["yes",2],"data":{"body":"Diff is small."}}""").view,
        )
        assertEquals(WorkflowQuestionView("approve", emptyList(), null, emptyList()), question("r", "null").view)
        assertEquals(
            WorkflowQuestionView(
                "Build this?", listOf(WorkflowChoice("Yes"), WorkflowChoice("No", "It is closed", true)), null,
                listOf(WorkflowLink("The request", "https://example.com/1")),
            ),
            question(
                "r",
                """{"title":"Build this?","choices":["Yes","No"],"choiceDetails":[{"value":"No","description":"It is closed","requireReason":true}],
                "links":[{"label":"The request","url":"https://example.com/1"},{"label":"Script","url":"javascript:alert(1)"},{"label":"Broken","url":"not a url"},
                {"label":" ","url":"https://example.com/2"}]}""",
            ).view,
        )
    }

    @Test
    fun `names what a run is about`() {
        fun subject(kind: String, address: String, title: String = "", url: String? = null) = WorkflowSubject(kind, "k", json(address), title, url).line
        assertEquals("#7 Fix login", subject("pullRequest", """{"projectId":"p","repository":"a/b","number":7}""", "Fix login"))
        assertEquals("ENG-12", subject("issue", """{"projectId":"p","tracker":"linear","scope":"eng","key":"ENG-12"}"""))
        assertEquals("#9", subject("issue", """{"projectId":"p","tracker":"github","scope":"a/b","key":"9"}"""))
        assertEquals("example.com:80", subject("url", """{"url":"x"}""", url = "https://example.com:80/a"))
        assertEquals("future", subject("future", "{}"))
    }

    // Steps

    private fun names(rows: List<WorkflowRow>) = rows.map { row ->
        when (row) {
            is WorkflowRow.Quick -> "quick:" + row.steps.joinToString(",") { it.name }
            is WorkflowRow.Together -> row.beats.joinToString("+") { it.name }
            is WorkflowRow.Beat -> "${row.kind}:${row.name}" + if (row.parallel) ":parallel" else ""
        }
    }

    @Test
    fun `keeps the beats of a run and folds the bookkeeping between them`() {
        val timeline = workflowTimeline(
            run("r", started = at(0), ended = at(10)),
            listOf(
                step("load", "step", at(0), at(0)), step("switch", "step", at(0), at(0)),
                step("triage", "agent", at(0), at(3), thread = "t1"),
                step("review-a", "agent", at(3), at(5)), step("review-b", "agent", at(3), at(6)),
                step("record", "step", at(6), at(6)), step("check/start", "step", at(6), at(6)), step("check", "wait", at(6), at(8)),
                step("build", "step", at(8), at(9)), step("publish", "step", at(9), at(9), "failed", "503"),
            ),
            listOf(run("c", title = "Check web", parent = "r", parentStep = "check")), at(10),
        )
        assertEquals(
            listOf("quick:load,switch", "agent:triage", "agent:review-a:parallel", "agent:review-b:parallel", "quick:record", "run:check", "step:build", "step:publish"),
            names(timeline),
        )
        val feed = workflowFeed(timeline)
        assertEquals(listOf("quick:load,switch", "agent:triage", "review-a+review-b", "quick:record", "run:check", "step:build", "step:publish"), names(feed))
        assertEquals("Check web", feed.beats().first { it.kind == "run" }.child?.title)
        assertEquals("publish", feed.pausedAt("paused")?.name)
        assertNull(feed.pausedAt("running"))
    }

    @Test
    fun `a failure the workflow caught is not where it paused`() {
        val feed = workflowFeed(
            workflowTimeline(run("r"), listOf(step("lint", "agent", at(0), at(2), "failed", "timed out"), step("build", "agent", at(2), at(4))), emptyList(), at(10)),
        )
        assertNull(feed.pausedAt("paused"))
    }

    @Test
    fun `keeps invoked runs the list has dropped and prefers live copies`() {
        val stale = run("now", parent = "r", parentStep = "b")
        val detail = WorkflowRunDetail(run("r"), children = listOf(run("old", parent = "r", parentStep = "a", status = "completed"), stale))
        val node = groupWorkflowRuns(emptyList(), listOf(run("r", status = "completed", ended = at(5)), stale.copy(status = "completed")), emptyList()).find("r")!!
        assertEquals(listOf("old" to "completed", "now" to "completed"), workflowChildren(node, detail).map { it.runId to it.status })
    }

    @Test
    fun `tells an agent's words apart from the facts of its result`() {
        fun of(result: JsonElement?, said: String?) = step("a", "agent", 0, 1).copy(result = result, said = said).summary()
        assertEquals(WorkflowSummaryText("Fixed in one line.", emptyList()), of(JsonPrimitive("Fixed in one line."), null))
        assertEquals(
            WorkflowSummaryText("Reproduced on main.", listOf(WorkflowFact("kind", "bug"), WorkflowFact("reproduced", "yes"), WorkflowFact("surfaces", "web, desktop"))),
            of(json("""{"kind":"bug","reproduced":true,"surfaces":["web","desktop"],"prUrl":null}"""), "Reproduced on main."),
        )
    }

    @Test
    fun `reads answers and withdrawals`() {
        val answered = step("q", "ask", 0, 1).copy(result = json("""{"choice":"Yes","answeredBy":"Pixel","answeredBySession":"s1","answeredAt":"2026-11-01T00:01:00Z"}"""))
        assertEquals(WorkflowAnswer("Yes", null, "Pixel", "s1", at(1)), answered.answer)
        assertEquals(WorkflowWithdrawal("release", "Too late"), step("q", "ask", 0, 1).copy(result = json("""{"withdrawn":{"by":"release","reason":"Too late"}}""")).withdrawal)
    }

    @Test
    fun `step times keep one shape`() {
        assertEquals(listOf("0.1s", "0.3s", "1.4s", "9.7s", "2s", "12s", "1m 1s"), listOf(3L, 300, 1_450, 9_700, 2_000, 12_300, 61_000).map(::workflowStepTime))
    }

    @Test
    fun `reads a reply's first sentence as plain words`() {
        for ((text, line) in listOf(
            "## Done\n\nI added `clamp` next to **sum**. Tests pass." to "I added clamp next to sum.",
            "- See [the issue](https://x.test/2) first" to "See the issue first",
            "See [the issue](https://example.com/file(test)). Fixed." to "See the issue.",
            "Check [docs](<https://example.com/a(b)>) and [fn](https://example.com/foo(bar(1)) \"title\"). Next." to "Check docs and fn.",
            "_italic_ __bold__ *italic* **bold** (_nested_) **yes**_now_." to "italic bold italic bold (nested) yesnow.",
            "Fixed **`foo_bar`** and _see `x`_ now." to "Fixed foo_bar and see x now.",
            "#4512 is merged.\nTests pass." to "#4512 is merged.",
            "Ran `vp test run a.ts b.ts` and `echo hi! done` once. More." to "Ran vp test run a.ts b.ts and echo hi! done once.",
            "> ## Summary\n\nAll good." to "All good.",
            "####### Seven hashes.\nok." to "####### Seven hashes.",
            "我修复了这个错误。测试全部通过。" to "我修复了这个错误。",
            "「修正しました。」テストも通ります。" to "「修正しました。」",
            "I set the flag to \"on.\" Tests pass." to "I set the flag to \"on.\"",
            "He asked “Why?” She smiled." to "He asked “Why?”",
            "Split on \".\" and \"?\" only. Tests pass." to "Split on \".\" and \"?\" only.",
            "Skip `src/**/*.ts` but match src/**/*.ts and *.ts,*.tsx now." to "Skip src/**/*.ts but match src/**/*.ts and *.ts,*.tsx now.",
            "```\ncode\n```\nAfter it." to "After it.",
        )) assertEquals(line, workflowOneLine(text))
    }
}
