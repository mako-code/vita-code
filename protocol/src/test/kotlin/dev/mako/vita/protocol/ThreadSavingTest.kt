package dev.mako.vita.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.random.Random
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalSerializationApi::class)
class ThreadSavingTest {
    @Test fun `a short chat with thousands of updates saves only recent metadata`() {
        val updates = List(10_000) { index -> buildJsonObject { put("n", index) } }
        val state = day(2).copy(providerTurns = updates, plans = updates, historyCursor = "older")
        val kept = state.forNextTime()
        assertEquals(updates.takeLast(300), kept.providerTurns)
        assertEquals(kept.providerTurns, kept.plans)
        assertSame(state.messages, kept.messages)
        assertSame(state.rows, kept.rows)
        assertEquals("older", kept.historyCursor)
        assertTrue(!kept.resumes)
        assertSame(kept, kept.forNextTime())
        assertEquals(kept, read(kept.saved()))
    }

    /** As versions up to 0.6.1 wrote a conversation, which phones have now. */
    private fun ThreadState.asBefore() = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { WireJson.encodeToStream(ThreadState.serializer(), this, it) } }.toByteArray()
    private fun ThreadState.saved() = ByteArrayOutputStream().also(::saveTo).toByteArray()
    private fun read(bytes: ByteArray) = savedThread(ByteArrayInputStream(bytes))
    private fun packed(text: String) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()
    private fun json(text: String) = WireJson.parseToJsonElement(text).obj()!!

    /** A conversation of [turns] turns as a working day leaves it, in words that don't repeat more than words do. */
    private fun day(turns: Int, random: Random = Random(7)): ThreadState {
        val syllables = listOf("ka", "ter", "mo", "lin", "ser", "va", "pro", "con", "de", "ri", "sta", "un", "gle", "for", "tion", "ing", "per", "al")
        val vocabulary = List(2_500) { List(1 + random.nextInt(4)) { syllables.random(random) }.joinToString("") }
        fun words(count: Int) = List(count) { vocabulary[(random.nextDouble() * random.nextDouble() * vocabulary.size).toInt()] }.joinToString(" ")
        fun id() = UUID(random.nextLong(), random.nextLong()).toString()
        val start = 1_798_000_000_000
        var ordinal = 0L
        val items = ArrayList<TurnItem>()
        val messages = ArrayList<Message>()
        val nodes = ArrayList<ExecutionNode>()
        val runs = List(turns) { turn ->
            val run = "run:${id()}"
            val at = start + turn * 600_000L
            fun item(type: String, make: (TurnItem) -> TurnItem) {
                val node = "node:${id()}"
                nodes += ExecutionNode(node, run, null, node, type, "completed", at, at + 4_000)
                items += make(TurnItem("turn-item:${id()}", type, "t", run, node, ordinal = ordinal++, status = "completed", startedAt = at, completedAt = at + 4_000, updatedAt = at + 4_000))
            }
            fun message(type: String, role: String, text: String) = "message:${id()}".let { message ->
                messages += Message(message, role, text, run, createdAt = at, updatedAt = at)
                item(type) { it.copy(messageId = message, text = text) }
            }
            message("user_message", "user", words(40))
            item("reasoning") { it.copy(text = words(25), textOmitted = true) }
            repeat(3) { item("command_execution") { it.copy(input = JsonPrimitive("rg -n '${words(2)}' src/${words(1)} && ./gradlew ${words(1)}"), outputOmitted = true, exitCode = 0) } }
            repeat(2) { item("file_change") { it.copy(fileName = "src/${words(1)}/${words(1)}.kt", additions = random.nextInt(80), deletions = random.nextInt(30)) } }
            message("assistant_message", "assistant", words(220))
            Run(run, turn + 1L, "completed", requestedAt = at, startedAt = at, completedAt = at + 500_000)
        }
        return ThreadState(
            sequence = 90_210, thread = buildJsonObject { put("id", "t"); put("title", "A long day") }, runs = runs,
            attempts = runs.map { RunAttempt("attempt:${id()}", it.id, status = "completed", startedAt = it.startedAt, completedAt = it.completedAt) },
            messages = messages, items = items, nodes = nodes,
            rows = items.mapIndexed { at, item -> TimelineRow(at.toLong(), "local", "t", item.id, item) },
        )
    }

    @Test
    fun `a saved conversation is smaller than before and says the same`() {
        for ((name, state) in listOf("short" to day(5), "usual" to day(37), "long" to day(200).forNextTime())) {
            val before = state.asBefore()
            val now = state.saved()
            assertEquals(name, state, read(now))
            assertEquals("a file from before ($name)", state, read(before))
            assertTrue("${now.size} of ${before.size}", now.size < before.size)
        }
    }

    @Test
    fun `what a phone has now is still read`() {
        val state = day(12)
        assertEquals(state, read(state.asBefore()))
        // Literally, so that a change to the classes can't quietly change what counts as an old file.
        val old = read(packed("""{"sequence":41,"thread":{"id":"t"},"messages":[{"id":"m","role":"user","text":"Hello","createdAt":"2026-12-01T09:00:00Z","updatedAt":"2026-12-01T09:00:00Z"}],"items":[{"id":"i","type":"user_message","threadId":"t","ordinal":1,"status":"completed","updatedAt":"2026-12-01T09:00:00Z","messageId":"m","text":"Hello"}],"rows":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"i","item":{"id":"i","type":"user_message","threadId":"t","ordinal":1,"status":"completed","updatedAt":"2026-12-01T09:00:00Z","messageId":"m","text":"Hello"}}]}"""))
        assertEquals(41, old.sequence)
        assertEquals("Hello", old.rows.single().item.text)
    }

    @Test
    fun `every kind of conversation comes back as it was`() {
        GZIPInputStream(javaClass.getResourceAsStream("/feed-cases.ndjson.gz")!!).bufferedReader().useLines { lines ->
            lines.forEach { line ->
                val state = threadStateOf(buildJsonObject { put("snapshotSequence", 5); put("projection", json(line)["projection"]!!) })
                assertEquals(state, read(state.saved()))
            }
        }
    }

    @Test
    fun `rows that show something else than the entries come back too`() {
        val state = day(1)
        val item = state.items.first()
        val foreign = item.copy(id = "elsewhere", threadId = "parent", text = "From the thread before")
        val newer = item.copy(text = "What the message said later")
        val odd = state.copy(
            items = state.items + state.items.last() + newer.copy(id = "said-differently") + item.copy(id = "left-out", messageId = "unknown", text = null, textOmitted = true),
            rows = listOf(TimelineRow(1, "inherited", "parent", "elsewhere", foreign, "anchor"), TimelineRow(2, "local", "t", item.id, newer)) + state.rows,
        )
        val read = read(odd.saved())
        assertEquals(odd, read)
        assertSame("an entry and its row are one object", read.items[1], read.rows[3].item)
    }

    @Test
    fun `streaming a conversation keeps the file handles open for their owners`() {
        val state = day(2).copy(messages = listOf(Message("mixed", "assistant", "水 🐱 café".repeat(12_000), createdAt = 1, updatedAt = 1)))
        val out = object : ByteArrayOutputStream() {
            override fun close() = error("the atomic file still needs to sync")
        }
        state.saveTo(out)
        val input = object : ByteArrayInputStream(out.toByteArray()) {
            override fun close() = error("the caller owns this stream")
        }
        assertEquals(state, savedThread(input))
    }

    @Test
    fun `a damaged or unknown file is refused and nothing else`() {
        val whole = day(3).saved()
        val broken = listOf(
            whole.copyOf(whole.size - 1), whole.copyOf().also { it[it.lastIndex - 4] = (it[it.lastIndex - 4].toInt() xor 1).toByte() },
            ByteArray(0), whole.copyOf(whole.size / 2), whole.copyOf().also { it.fill(7, 40, 90) }, "plain words".toByteArray(), packed(""), packed("[]"), packed("""{"saved":3,"state":{},"rows":[]}"""),
            packed("""{"saved":2,"state":{},"rows":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"i","at":4}]}"""),
            packed("""{"saved":2,"state":{},"rows":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"i"}]}"""),
        )
        broken.forEachIndexed { at, bytes -> assertTrue("file $at", runCatching { read(bytes) }.exceptionOrNull() is Exception) }
    }
}
