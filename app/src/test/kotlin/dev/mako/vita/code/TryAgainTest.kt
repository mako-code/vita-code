package dev.mako.vita.code

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Second = "Make the second one faster"
private const val Doc = "[notes.txt](t3-context:file/file_doc)"

/** A chat whose last message came with a picture and a document, on a computer that can go back. */
internal class Again(private val mac: StandInMac, private val failed: Boolean = false, private val changed: Boolean = false, private val saved: Boolean = true) {
    private val began = Instant.now().minusSeconds(1_200)
    private fun at(second: Long) = began.plusSeconds(second).toString()
    private val turns = ArrayList<Triple<String, String, String>>()
    @Volatile var refuses = false
    @Volatile var gone = false

    init {
        mac.stored["pic"] = StandInMac.Stored("shot.png", byteArrayOf(1, 2, 3)); mac.stored["doc"] = StandInMac.Stored("notes.txt", "what I noted".toByteArray())
        mac.answers["checkpoint.rollback"] = { asked ->
            if (refuses) throw Refusal("OrchestrationDispatchError", "The files are in use.")
            Thread { Thread.sleep(250); gone = true; mac.stored.remove("pic"); mac.stored.remove("doc"); tell(asked["restoreFiles"].bool() == true) }.start()
            json("""{"sequence":1}""")
        }
        mac.answers["message.dispatch"] = { asked ->
            turns += Triple(asked["messageId"].str()!!, asked["text"].str()!!, (asked["attachments"] ?: json("{}")).toString())
            tell(); json("""{"sequence":1}""")
        }
    }

    fun tell(restored: Boolean = false) {
        fun run(at: Int, status: String) = """{"id":"r$at","ordinal":$at,"status":"$status","userMessageId":"u$at","requestedAt":"${at(at * 100L)}","startedAt":"${at(at * 100L)}","completedAt":"${at(at * 100L + 50)}","providerInstanceId":"codex"}"""
        fun item(id: String, run: Int, order: Int, more: String) = """{"visibility":"local","sourceThreadId":"a","sourceItemId":"$id","item":{"id":"$id","threadId":"a","runId":"r$run","ordinal":$order,"status":"completed","startedAt":"${at(run * 100L + order)}","updatedAt":"${at(run * 100L + order)}","completedAt":"${at(run * 100L + order)}",$more}}"""
        fun said(id: String, run: Int, order: Int, text: String, more: String = "") = item("i$id", run, order, """"type":"user_message","messageId":"$id","text":${JsonPrimitive(text)},"createdBy":"user","inputIntent":"turn_start"$more""")
        fun answer(run: Int, order: Int, text: String) = item("a$run", run, order, """"type":"assistant_message","messageId":"ma$run","text":"$text"""")
        val files = ""","attachments":[{"type":"image","id":"pic","name":"shot.png","mimeType":"image/png","sizeBytes":3},{"type":"file","id":"doc","name":"notes.txt","mimeType":"text/plain","sizeBytes":12}],"context":{"version":1,"records":[{"version":1,"kind":"file","contextId":"file_doc","label":"notes.txt","attachmentId":"doc","name":"notes.txt","mimeType":"text/plain","sizeBytes":12}]}"""
        val runs = listOf(run(1, "completed"), run(2, if (gone) "rolled_back" else if (failed) "failed" else "completed")) + turns.indices.map { run(it + 3, "completed") }
        val items = listOf(said("u1", 1, 1, "Make the first one faster"), answer(1, 2, "The first is faster.")) +
            (if (gone) emptyList() else listOf(said("u2", 2, 3, "$Second $Doc", files)) + if (failed) emptyList() else listOf(answer(2, 4, "The second is not faster."))) +
            turns.flatMapIndexed { index, (id, text, sent) -> listOf(said(id, index + 3, index * 2 + 5, text, ""","attachments":$sent"""), answer(index + 3, index * 2 + 6, "Now it is.")) }
        val checkpoint = """{"id":"c1","scopeId":"s","runId":"r1","appRunOrdinal":1,"ordinalWithinScope":1,"status":"ready","capturedAt":"${at(190)}"}"""
        val after = """{"id":"c2","scopeId":"s","runId":"r2","appRunOrdinal":2,"ordinalWithinScope":2,"status":"ready","capturedAt":"${at(290)}","files":[${if (changed) """{"path":"src/Fast.kt","kind":"modified","additions":4,"deletions":1}""" else ""}]}"""
        mac.thread(
            "a", """{"title":"Two of them","status":"${if (failed && !gone) "failed" else "completed"}","latestRunId":"r${runs.size}","worktreePath":"/Users/sam/tree","modelSelection":{"instanceId":"codex","model":"quick"}}""",
            """{"runs":[${runs.joinToString()}],"visibleTurnItems":[${items.joinToString()}],"checkpoints":[${listOfNotNull(checkpoint.takeIf { saved }, after.takeIf { saved && !gone }).joinToString()}],"checkpointScopes":[{"id":"s"}]}""",
        )
    }
}

abstract class TryAgain : SendStays() {
    internal fun chat(failed: Boolean = false, changed: Boolean = false, saved: Boolean = true, use: Phone.(StandInMac, Again) -> Unit) = phone { mac, _ ->
        val model = { slug: String, name: String -> """{"slug":"$slug","name":"$name","isCustom":false,"capabilities":{"optionDescriptors":[]}}""" }
        mac.config = json("""{"settings":{},"providers":[{"instanceId":"codex","driver":"codex","displayName":"Codex","enabled":true,"installed":true,"status":"ready","auth":{"status":"authenticated"},"checkedAt":"${StandInMac.Then}","version":"1","slashCommands":[],"skills":[],"models":[${model("quick", "Quick")},${model("deep", "Deep")}]}]}""")
        val again = Again(mac, failed, changed, saved).also { it.tell() }
        follow("vitacode://threads/${mac.id}/a"); until("the chat") { sees(if (failed) Second else "The second is not faster.") }; turn(1_200)
        type("Half a thought"); turn(300)
        use(mac, again)
    }

    internal fun Phone.box() = graph.drafts.open(Drafts.thread(graph.environments.connections.value!!.first().id, "a"))
    internal fun StandInMac.order() = calls.map { it.method }.filter { it == "checkpoint.rollback" || it == "message.dispatch" }

    /** The message arrived once more as it was, with files that are the computer's own again. */
    internal fun Phone.wentAgain(mac: StandInMac) {
        until("it is sent again") { mac.asked("message.dispatch").size == 1 }; turn(1_500)
        val sent = mac.asked("message.dispatch").single()
        assertTrue(sent["text"].str()!!, sent["text"].str()!!.startsWith(Second))
        val files = sent["attachments"].arr()!!.map { it.obj()!! }
        assertEquals(listOf("shot.png", "notes.txt"), files.map { it["name"].str() })
        assertNotEquals("each has a name of its own", files[0]["id"], files[1]["id"])
        files.forEach { assertTrue("$it is there", mac.stored.containsKey(it["id"].str()!!)) }
        assertEquals("what I noted", String(mac.stored.getValue(files[1]["id"].str()!!).bytes))
        val record = sent["context"].obj()!!["records"].arr()!!.map { it.obj()!! }.single { it["name"].str() == "notes.txt" }
        assertEquals("the chip leads to the new file", files[1]["id"].str(), record["attachmentId"].str())
        assertTrue(sent["text"].str()!!, record["contextId"].str()!! in sent["text"].str()!!)
        assertEquals("what was being written stays", "Half a thought", box().string)
        assertFalse("the old answer is gone", sees("The second is not faster.")); assertEquals("a", (workspace.front as? dev.mako.vita.code.ui.Route.Thread)?.threadId)
    }
}

class TryAgainPlainTest : TryAgain() {
    @Test fun `the last answer gives way to a new one, with the files and without a question where no files were changed`() = chat { mac, _ ->
        tap("More about this answer", 900)
        val again = stops().last { it.says().startsWith("Try again") && "another" !in it.says() }.config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action!!
        again(); again(); turn(300)
        wentAgain(mac); turn(1_500); assertEquals("once, however often it is touched", listOf("checkpoint.rollback", "message.dispatch"), mac.order())
        assertEquals("quick", mac.asked("message.dispatch").single()["modelSelection"].obj()?.get("model").str())
        until("the new answer") { sees("Now it is.") }
        // The picture and document can put the first reply just above the viewport.
        scroll(-1_800f)
        until("the first reply is still in the conversation") { sees("The first is faster.") }
    }
}

class TryAgainOtherModelTest : TryAgain() {
    @Test fun `with another model it says first what happens to the files`() = chat(changed = true) { mac, _ ->
        tap("More about this answer", 900); tap("Try again with another model", 900); assertFalse("the one in use is no other", hears("Quick, "))
        tap("Deep", 1_200)
        assertTrue("${spoken()}", hears("Try again with another model?") && hears("Also restore the files")); assertEquals(emptyList<String>(), mac.order())
        tap("Also restore the files"); assertTrue(sees("src/Fast.kt")); tap("Restore files and try again", 300)
        wentAgain(mac)
        assertEquals(true, mac.asked("checkpoint.rollback").single()["restoreFiles"].bool()); assertEquals("deep", mac.asked("message.dispatch").single()["modelSelection"].obj()?.get("model").str())
    }
}

class TryAgainFailedTest : TryAgain() {
    @Test fun `a turn that failed has the way below it, also where nothing was saved`() = chat(failed = true, saved = false) { mac, _ ->
        assertTrue("${spoken()}", sees("Try again with another model"))
        tap("Try again", 300)
        until("it is sent again") { mac.asked("message.dispatch").size == 1 }; turn(1_500)
        assertEquals("there is nothing to go back to", listOf("message.dispatch"), mac.order()); assertEquals("Half a thought", box().string)
        assertEquals(2, mac.asked("message.dispatch").single()["attachments"].arr()!!.size); assertFalse("it went well now", sees("Try again with another model"))
    }
}

class TryAgainRefusedTest : TryAgain() {
    @Test fun `a computer that can't go back leaves all as it was`() = chat { mac, again ->
        again.refuses = true
        tap("More about this answer", 900); tap("Try again", 300)
        until("it says so") { sees("The files are in use.") }; turn(900)
        assertEquals(listOf("checkpoint.rollback"), mac.order()); assertTrue(sees("The second is not faster."))
        assertEquals(1, bubbles("$Second notes.txt")); assertEquals("Half a thought", box().string); assertTrue(box().files.isEmpty()); assertTrue(graph.outbox.entries.value.isEmpty())
    }
}

class RewindKeepsFilesTest : TryAgain() {
    @Test fun `going back brings the message into the box with its files, before what is written there`() = chat { mac, _ ->
        tap("More about this message", 900); tap("Go back to before this", 900); tap("Go back", 300)
        until("the message is in the box") { box().files.size == 2 }; turn(900)
        assertEquals(listOf("checkpoint.rollback"), mac.order())
        val words = box().string; assertTrue(words, words.startsWith(Second) && words.endsWith("\n\nHalf a thought"))
        assertEquals(listOf("shot.png", "notes.txt"), box().liveFiles().map { it.name })
        box().liveFiles().forEach { assertTrue(it.name, graph.drafts.files.of(it).length() > 0) }
        assertNotEquals("a new name for a new file", "doc", box().files[1].id)
    }
}
