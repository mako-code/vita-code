package dev.mako.vita.code.settings

import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.obj
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskDraftTest {
    private val model = ModelSelection("codex", "small")

    @Test fun `changing computers carries the schedule and can only reduce access`() {
        val timing = TaskSchedule(TaskWhen.Once, "05:57", setOf(0, 3), Instant.parse("2032-03-04T05:57:00Z"), "15,5")
        val original = TaskDraft(
            title = "Run on Tuesday", prompt = "Review ".repeat(1200), schedule = timing, enabled = false,
            model = model, projectId = "p", threadId = "previous", thread = TaskThread.Continue,
            place = TaskPlaceKind.Checkout, checkoutPath = "/previous", fromRemote = false,
            baseRef = "other", sendMode = "auto", gate = "do something", runtimeMode = "auto",
        )
        val there = original.portable("auto-accept-edits")
        val back = there.portable(null)
        assertEquals(TaskDraft(
            title = original.title, prompt = original.prompt, schedule = timing,
            enabled = false, runtimeMode = "auto-accept-edits",
        ), back)
        assertEquals("approval-required", original.copy(runtimeMode = "approval-required").portable("full-access").runtimeMode)
        assertNull(original.copy(runtimeMode = "unknown").allowedMode("auto"))
        assertNull(original.allowedMode("new policy"))
        assertEquals("approval-required", original.copy(runtimeMode = "approval-required").allowedMode("new policy"))
    }

    @Test fun `the request type can move but no signing options, deduplication keys or filters do`() {
        val task = TaskDraft.of(hook)
        val moved = task.portable(null)
        assertEquals(TaskSchedule(kind = TaskWhen.Webhook), moved.schedule)
        assertEquals(task.prompt, moved.prompt)
        assertNull(moved.projectId)
        assertNull(moved.model)
        val restored = task.local("machine/pair", "retry").reopen()
        assertEquals(moved, restored)
        val later = Instant.parse("2032-03-04T05:57:00Z")
        val timed = moved.copy(schedule = TaskSchedule(TaskWhen.Once, "05:57", setOf(4), later, "33"))
        assertEquals(timed, timed.local("a", "retry").reopen())
        assertNull(timed.local("a", "retry").copy(kind = "unsupported").reopen())
        assertThrows(TaskProblemException::class.java) { request(moved) }
    }

    private val hook = json(
        """{"id":"t","title":"Hook","prompt":"Do","enabled":true,"projectId":"p","threadId":"th","threadMode":"fresh_session","runtimeMode":"auto","interactionMode":"plan","creationSource":"web",
        "workspaceStrategy":{"type":"root"},"schedule":{"type":"webhook","signature":{"header":"x-sig","encoding":"hex","prefix":""},"maxDeliveryAgeMinutes":5,
        "dedupe":{"replayKey":"{{body.id}}"},"filters":[{"path":"body.action","op":"in","value":["a","b"]}]}}""",
    )

    private fun request(draft: TaskDraft, task: JsonObject? = null, live: JsonObject? = task, modes: Boolean = true, gates: Boolean = false) =
        taskRequest(draft, task, live, model, draft.runtimeMode, "main", modes, gates, "c")

    private fun problem(schedule: TaskSchedule): TaskProblem = assertThrows(TaskProblemException::class.java) { schedule.wire(null, true) }.problem

    @Test
    fun `clock times`() {
        assertEquals(json("""{"type":"fixed_time","timeOfDay":"09:00","weekdays":[1,2,3,4,5]}"""), TaskSchedule().wire(null, false))
        assertEquals("every day has no list", json("""{"type":"fixed_time","timeOfDay":"02:00"}"""), TaskSchedule(time = "02:00", days = (0..6).toSet()).wire(null, false))
        assertEquals((0..6).toSet(), TaskSchedule.of(json("""{"type":"fixed_time","timeOfDay":"02:00"}""")).days)
        assertEquals(TaskProblem.Incomplete, problem(TaskSchedule(time = "24:00")))
    }

    @Test
    fun `intervals accept a comma and at least a minute`() {
        assertEquals(json("""{"type":"interval","everyMs":90000}"""), TaskSchedule(TaskWhen.Interval, minutes = "1,5").wire(null, false))
        assertEquals("1.5", TaskSchedule.of(json("""{"type":"interval","everyMs":90000}""")).minutes)
        assertEquals("15", TaskSchedule.of(json("""{"type":"interval","everyMs":900000}""")).minutes)
        listOf("0.5", "", "x", "NaN", "1e300").forEach { assertEquals(it, TaskProblem.Interval, problem(TaskSchedule(TaskWhen.Interval, minutes = it))) }
    }

    @Test
    fun `an untouched webhook sends no conditions and no secret`() {
        val sent = request(TaskDraft.of(hook).copy(title = "New"), hook)
        assertEquals(json("""{"type":"webhook","signature":{"header":"x-sig","encoding":"hex","prefix":""},"maxDeliveryAgeMinutes":5}"""), sent["schedule"])
        assertEquals(JsonPrimitive(true), sent["requireExisting"])
        assertEquals(JsonPrimitive("fresh_session"), sent["threadMode"])
        assertEquals(JsonPrimitive("plan"), sent["interactionMode"])
        assertEquals(JsonPrimitive("web"), sent["creationSource"])
        assertFalse("sendMode" in sent)
    }

    @Test
    fun `a webhook that changed kind elsewhere is sent whole`() {
        val live = JsonObject(hook + ("schedule" to json("""{"type":"interval","everyMs":60000}""")))
        val sent = request(TaskDraft.of(hook), hook, live)["schedule"].obj()!!
        assertEquals(json("""{"replayKey":"{{body.id}}"}"""), sent["dedupe"])
        assertTrue("filters" in sent)
    }

    @Test
    fun `conditions and keys are checked`() {
        val base = TaskSchedule(TaskWhen.Webhook)
        assertEquals(TaskProblem.Filter, problem(base.copy(filters = listOf(WebhookFilter("cookies.a")))))
        assertEquals(TaskProblem.Filter, problem(base.copy(filters = listOf(WebhookFilter("body.a", FilterTest.OneOf, " , ")))))
        assertEquals(TaskProblem.Keys, problem(base.copy(replayKey = "plain")))
        assertEquals(TaskProblem.Keys, problem(base.copy(coalesceWindow = "5")))
        assertEquals(TaskProblem.Age, problem(base.copy(maxAge = "1441")))
        assertTrue(TaskSchedule.isKeyTemplate("a-{{ body.pull_request.id }}-{{request}}"))
        assertFalse(TaskSchedule.isKeyTemplate("{{body.id}} {{oops"))
        assertFalse(TaskSchedule.isKeyTemplate("{{body..id}}"))
        assertEquals(json("""{"path":"body.a","op":"exists"}"""), (base.copy(filters = listOf(WebhookFilter("body.a", FilterTest.Exists, "left over"))).wire(null, true)["filters"] as List<*>).single())
    }

    @Test
    fun `leaving a thread also leaves the shared folder`() {
        val sent = request(TaskDraft.of(hook).unbound().copy(thread = TaskThread.New), hook)
        assertEquals(JsonNull, sent["threadId"])
        assertEquals(JsonPrimitive(true), sent["unbindThread"])
        assertEquals(json("""{"type":"worktree","baseRef":"main","startFromOrigin":true}"""), sent["workspaceStrategy"])
    }

    @Test
    fun `going to another project and back restores the thread`() {
        val saved = TaskDraft.of(hook)
        val away = saved.inProject("other", saved)
        assertNull(away.threadId)
        assertEquals(saved, away.inProject("p", saved))
    }

    @Test
    fun `an older server gets no field it does not know`() {
        val sent = request(TaskDraft(title = " A ", prompt = "B", projectId = "p", gate = "true"), modes = false)
        assertEquals(setOf("commandId", "title", "prompt", "projectId", "modelSelection", "schedule", "enabled", "threadId", "workspaceStrategy", "runtimeMode", "interactionMode", "creationSource"), sent.keys)
        assertEquals(JsonPrimitive("A"), sent["title"])
        assertEquals(JsonPrimitive("mobile"), sent["creationSource"])
    }

    @Test
    fun `a new one-time task starts at the next full hour`() {
        val zone = ZoneId.of("Asia/Kolkata")
        assertEquals(Instant.parse("2026-12-22T10:30:00Z"), nextFullHour(Instant.parse("2026-12-22T09:45:10Z"), zone))
        assertEquals(Instant.parse("2026-12-22T10:30:00Z"), nextFullHour(Instant.parse("2026-12-22T09:30:00Z"), zone))
    }

    @Test
    fun `a task tells which thread planned it, where that is known`() {
        assertNull(TaskOrigin.of(json("""{"id":"t"}"""), "mac"))
        assertNull(TaskOrigin.of(json("""{"createdFrom":{"title":"No thread"}}"""), "mac"))
        assertEquals(TaskOrigin("mac", "a", null), TaskOrigin.of(json("""{"createdFrom":{"threadId":"a"}}"""), "mac"))
        assertEquals(TaskOrigin("vps", "a", "Plan it"), TaskOrigin.of(json("""{"createdFrom":{"threadId":"a","environmentId":"vps","title":"Plan it"}}"""), "mac"))
    }
}
