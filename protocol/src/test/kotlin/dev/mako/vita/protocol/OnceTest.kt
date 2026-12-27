package dev.mako.vita.protocol

import dev.mako.vita.protocol.review.Artifacts
import dev.mako.vita.protocol.review.FolderListing
import dev.mako.vita.protocol.review.IssueCandidates
import dev.mako.vita.protocol.review.IssueDetail
import dev.mako.vita.protocol.review.IssueListResult
import dev.mako.vita.protocol.review.IssuePages
import dev.mako.vita.protocol.review.LabelCandidates
import dev.mako.vita.protocol.review.LinkedThreads
import dev.mako.vita.protocol.review.PullActivity
import dev.mako.vita.protocol.review.PullListResult
import dev.mako.vita.protocol.review.PullPages
import dev.mako.vita.protocol.review.ReviewerCandidates
import dev.mako.vita.protocol.review.WorkSource
import dev.mako.vita.protocol.review.parsePatch
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

/** A computer says something twice. Each list shows it once, and somebody hears of it. The keys here are those the lists use. */
class OnceTest {
    private val heard = ArrayList<String>()
    private val at = "2026-12-24T09:00:00.000Z"

    @Before fun listen() { Twice.heard = { heard += it } }
    @After fun rest() { Twice.heard = null }

    private fun json(text: String) = WireJson.parseToJsonElement(text) as JsonObject
    private fun <T> read(serializer: DeserializationStrategy<T>, text: String): T = WireJson.decodeFromString(serializer, text)

    /** [row] twice and another one, as a list on the wire. */
    private fun twice(row: String, other: String) = "[$row,$other,$row]"

    /** That what came of it has two, each with a key of its own, and that it was heard once. */
    private fun <T> two(what: String, list: List<T>, key: (T) -> Any?) {
        assertEquals("$what: $list", 2 to 2, list.size to list.map(key).toSet().size)
        assertEquals(listOf(what), heard.distinct()); heard.clear()
    }

    @Test fun `what is there once stays as it is, and nobody hears of it`() {
        val list = listOf(1, 2, 3)
        assertSame(list, list.once("numbers") { it }); assertEquals(emptyList<String>(), heard)
    }

    @Test fun `pull requests and what belongs to them`() {
        fun pull(number: Int, host: String = "github.com") = """{"provider":"github","projectId":"p","host":"$host","repository":"sam/shop","number":$number,"title":"One","url":"u$number","state":"open","headBranch":"a","baseBranch":"b","createdAt":"$at","updatedAt":"$at"}"""
        // The same one, though the host is written otherwise.
        val page = read(PullListResult.serializer(), """{"entries":[${pull(1)},${pull(2)},${pull(1, "GitHub.com")}]}""")
        two("pull requests", PullPages(page).entries) { it.key }
        fun comment(id: String) = """{"id":"$id","kind":"comment","createdAt":"$at"}"""
        fun talk(id: String) = """{"id":"$id","comments":${twice("""{"id":"a","createdAt":"$at"}""", """{"id":"b","createdAt":"$at"}""")}}"""
        val activity = read(PullActivity.serializer(), """{"comments":${twice(comment("c1"), comment("c2"))}}"""); two("comments", activity.comments) { it.id }
        read(PullActivity.serializer(), """{"reviewThreads":[${talk("t1")}]}""").let { two("comments", it.reviewThreads.single().comments) { one -> one.id } }
        read(PullActivity.serializer(), """{"reviewThreads":${twice("""{"id":"t1"}""", """{"id":"t2"}""")}}""").let { two("discussions", it.reviewThreads) { one -> one.id } }
        read(PullActivity.serializer(), """{"commits":${twice("""{"oid":"1","committedDate":"$at"}""", """{"oid":"2","committedDate":"$at"}""")}}""").let { two("commits", it.commits) { one -> one.oid } }
        two("labels", read(LabelCandidates.serializer(), """{"candidates":[{"name":"Bug"},{"name":"idea"},{"name":"bug"}]}""").candidates) { it.name.lowercase() }
        two("reviewers", read(ReviewerCandidates.serializer(), """{"candidates":${twice("""{"id":"1","kind":"user","login":"sam"}""", """{"id":"1","kind":"team","login":"all"}""")}}""").candidates) { "${it.kind}:${it.id}" }
        two("artifacts", read(Artifacts.serializer(), """{"items":${twice("""{"number":1,"name":"a"}""", """{"number":2,"name":"b"}""")}}""").items) { it.number }
        two("linked threads", read(LinkedThreads.serializer(), """{"threads":${twice("""{"id":"a","projectId":"p","title":"A"}""", """{"id":"b","projectId":"p","title":"B"}""")}}""").threads) { it.id }
    }

    @Test fun `issues and what belongs to them, also over two pages`() {
        fun issue(key: String, url: String) = """{"projectId":"p","tracker":"github","host":"github.com","scope":"sam/shop","key":"$key","displayKey":"#$key","title":"One","url":"$url","state":{"category":"open","name":"Open"},"createdAt":"$at","updatedAt":"$at"}"""
        fun page(vararg rows: String) = runCatching { read(IssueListResult.serializer(), """{"entries":[${rows.joinToString(",")}]}""") }.getOrElse { throw AssertionError("the shape of an issue has changed: ${it.message}") }
        two("issues", page(issue("1", "a"), issue("2", "b"), issue("1", "a")).entries) { it.identity }
        // Its address has changed between two pages. It is the same issue, and so the same row.
        val pages = IssuePages(page(issue("1", "https://github.com/sam/shop/issues/1"), issue("2", "b"))).plus(page(issue("1", "https://github.com/Sam/Shop/issues/1")))
        assertEquals(2 to 2, pages.entries.size to pages.entries.map { it.identity }.toSet().size)
        two("assignees", read(IssueCandidates.serializer(), """{"assignees":${twice("""{"id":"1","login":"sam"}""", """{"id":"2","login":"kim"}""")}}""").assignees) { it.id }
        fun detail(more: String) = read(IssueDetail.serializer(), issue("1", "a").dropLast(1) + ",$more}")
        two("comments", detail(""""comments":${twice("""{"id":"a","createdAt":"$at"}""", """{"id":"b","createdAt":"$at"}""")}""").comments) { it.id }
        two("events", detail(""""events":${twice("""{"id":"a","kind":"closed","createdAt":"$at"}""", """{"id":"b","kind":"closed","createdAt":"$at"}""")}""").events) { it.id }
        two("linked pull requests", detail(""""linkedPullRequests":${twice("""{"repository":"r","number":1,"title":"A","url":"a","state":"open"}""", """{"repository":"r","number":2,"title":"B","url":"b","state":"open"}""")}""").linkedPullRequests) { it.url }
    }

    @Test fun `files, folders and changes`() {
        two("files", read(FolderListing.serializer(), """{"entries":${twice("""{"path":"a","kind":"file"}""", """{"path":"b","kind":"file"}""")}}""").entries) { it.path }
        two("changed files", gitStatus(json("""{"workingTree":{"files":${twice("""{"path":"a"}""", """{"path":"b"}""")}}}""")).files) { it.path }
        // A file that became a link is there twice under one path, and stays so.
        val source = read(WorkSource.serializer(), """{"id":"s","kind":"branch","title":"t","files":[{"path":"a","changeType":"deleted"},{"path":"a","changeType":"new"},{"path":"a","changeType":"new"}]}""")
        two("changed files", source.files!!) { "${it.path}:${it.changeType}" }
        fun patch(name: String) = "diff --git a/$name b/$name\n--- a/$name\n+++ b/$name\n@@ -1 +1 @@\n-a\n+b\n"
        two("files of a change", parsePatch(patch("a") + patch("b") + patch("a")).files) { "${it.path}:${it.change}" }
    }

    @Test fun `agents, models, commands and skills`() {
        fun agent(id: String, more: String = "") = """{"instanceId":"$id","driver":"codex"$more}"""
        fun config(providers: String) = applyConfigEvent(null, json("""{"type":"snapshot","config":{"settings":{},"providers":$providers}}"""))!!
        two("agents", config(twice(agent("a"), agent("b"))).providers) { it.instanceId }
        fun one(more: String) = config("[${agent("a", ",$more")}]").providers.single()
        two("models", one(""""models":${twice("""{"slug":"m1"}""", """{"slug":"m2"}""")}""").models) { it.slug }
        two("commands", one(""""slashCommands":${twice("""{"name":"review"}""", """{"name":"test"}""")}""").commands) { it.name }
        two("skills", one(""""skills":${twice("""{"name":"s1"}""", """{"name":"s2"}""")}""").skills) { it.name }
        two("agents under strain", HostPressure.of(json("""{"heaviestAgents":${twice("""{"agent":"codex","threadId":"t"}""", """{"agent":"claude","threadId":"u"}""")}}"""))!!.heaviestAgents) { it.threadId!! }
        two("disks", HostResources.of(json("""{"sampledAt":1,"totalMemoryBytes":2,"disks":${twice("""{"mount":"/","freeBytes":1,"totalBytes":2}""", """{"mount":"/work","freeBytes":1,"totalBytes":2}""")}}"""))!!.disks) { it.mount }
        assertEquals("shared processes of one agent are not the same", 2, HostPressure.of(json("""{"heaviestAgents":[{"agent":"codex"},{"agent":"codex"}]}"""))!!.heaviestAgents.size)
    }

    @Test fun `threads and what they are made of`() {
        fun thread(id: String, more: String = "") = """{"id":"$id","projectId":"p","title":"T","modelSelection":{"instanceId":"codex","model":"m"},"createdAt":"$at","updatedAt":"$at"$more}"""
        val list = ShellReducer().apply { replace(json("""{"snapshotSequence":1,"projects":${twice("""{"id":"p","title":"P","workspaceRoot":"/p","createdAt":"$at"}""", """{"id":"q","title":"Q","workspaceRoot":"/q","createdAt":"$at"}""")},"threads":${twice(thread("a", ""","pendingBackgroundTasks":${twice("""{"taskId":"1"}""", """{"taskId":"2"}""")}"""), thread("b"))}}""")) }.shell
        assertEquals(setOf("a", "b"), list.threads.keys); assertEquals(setOf("p", "q"), list.projects.keys)
        two("background tasks", list.threads.getValue("a").pendingBackgroundTasks) { it.taskId }
        fun item(id: String) = """{"visibility":"local","sourceThreadId":"t","sourceItemId":"$id","item":{"id":"$id","type":"error","threadId":"t","ordinal":1,"status":"failed","updatedAt":"$at"}}"""
        fun state(parts: String) = threadStateOf(json("""{"snapshotSequence":1,"projection":{"thread":{"id":"t"},$parts}}"""))
        two("entries", state(""""visibleTurnItems":${twice(item("a"), item("b"))}""").rows) { it.sourceItemId }
        fun run(id: String) = """{"id":"$id","ordinal":1,"status":"completed","requestedAt":"$at"}"""
        two("turns", state(""""runs":${twice(run("a"), run("b"))}""").runs) { it.id }
        fun message(id: String) = """{"id":"$id","role":"user","text":"x","createdAt":"$at","updatedAt":"$at"}"""
        two("messages", state(""""messages":${twice(message("a"), message("b"))}""").messages) { it.id }
        two("agents of a thread", state(""""subagents":${twice("""{"id":"a","status":"running"}""", """{"id":"b","status":"running"}""")}""").subagents) { it.id }
        fun workflow(id: String) = """{"runId":"$id","workflow":"w","title":"W","status":"running","startedAt":"$at","updatedAt":"$at"}"""
        fun step(name: String) = """{"name":"$name","kind":"step","status":"completed","startedAt":"$at"}"""
        two("steps of a run", read(WorkflowRunDetail.serializer(), """{"run":${workflow("a")},"steps":${twice(step("build"), step("test"))}}""").steps) { it.name }
        two("runs of workflows", (null as WorkflowSnapshot?).applying(json("""{"runs":${twice(workflow("a"), workflow("b"))}}""")).runs) { it.runId }
    }
}
