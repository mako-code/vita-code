package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.File
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.robolectric.shadows.ShadowChoreographer

/** A conversation on a computer that takes what is sent to it and shows it, as the real one does. */
internal class Talk(private val mac: StandInMac, val id: String, private val title: String = "Smooth chats list", /** How long ago it began. After an hour a turn folds. */ ago: Long = 1_800_000) {
    private val items = ArrayList<JsonObject>()
    private val runs = ArrayList<JsonObject>()
    private val waiting = ArrayList<Pair<JsonObject, String>>()
    private val began = System.currentTimeMillis() - ago
    private fun time(at: Long) = JsonPrimitive(Instant.ofEpochMilli(began + at * 1_000).toString())
    private val run get() = "r${runs.size}"
    val works get() = runs.lastOrNull()?.get("status").str() == "running"

    /** What this thread may do, as it was started. */
    var mode = "full-access"

    /** In no list any more, but still there for whoever knows it. */
    var archived = false

    /** What the lists know of it beside its turns, with a comma before it: what runs on after a turn, or that it is settled. */
    @Volatile var beside = ""

    /** How long the computer takes to show a message after it was sent. */
    @Volatile var slow = 60L

    init {
        mac.answers["message.dispatch"] = { asked ->
            Thread.sleep(slow)
            synchronized(this) {
                val steers = works
                if (asked["dispatchMode"].obj()?.get("type").str() == "queue_after_active") {
                    waiting += JsonObject(runs.last() + mapOf("id" to JsonPrimitive("q${waiting.size + 1}"), "ordinal" to JsonPrimitive(runs.size + waiting.size + 1), "status" to JsonPrimitive("queued"), "userMessageId" to asked["messageId"]!!, "startedAt" to kotlinx.serialization.json.JsonNull)) to asked["text"].str().orEmpty()
                    tell()
                    return@synchronized
                }
                if (!steers) starts()
                said(asked["text"].str().orEmpty(), asked["messageId"].str()!!, if (steers) "steer" else "turn_start", asked["attachments"] ?: JsonArray(emptyList()))
                tell()
            }
            JsonObject(mapOf("sequence" to JsonPrimitive(1)))
        }
    }

    fun starts() { runs += buildJsonObject { put("id", "r${runs.size + 1}"); put("ordinal", runs.size + 1); put("status", "running"); put("requestedAt", time(items.size.toLong())); put("startedAt", time(items.size.toLong())); put("providerInstanceId", "codex"); put("activeAttemptId", "a${runs.size + 1}") } }
    fun ends() { runs[runs.lastIndex] = JsonObject(runs.last() + mapOf("status" to JsonPrimitive("completed"), "completedAt" to time(items.size.toLong()))) }

    fun add(type: String, status: String = "completed", more: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(), key: String = "i${items.size + 1}") {
        val at = items.indexOfFirst { it["id"].str() == key }
        val item = JsonObject(
            mapOf("id" to JsonPrimitive(key), "type" to JsonPrimitive(type), "threadId" to JsonPrimitive(id), "runId" to JsonPrimitive(run), "ordinal" to JsonPrimitive(if (at >= 0) at + 1 else items.size + 1), "status" to JsonPrimitive(status), "startedAt" to time(items.size.toLong()), "updatedAt" to time(items.size.toLong())) +
                (if (status == "completed") mapOf("completedAt" to time(items.size + 1L)) else emptyMap()) + more,
        )
        if (at >= 0) items[at] = item else items += item
    }

    fun said(text: String, message: String = "u${items.size}", intent: String = "turn_start", files: kotlinx.serialization.json.JsonElement = JsonArray(emptyList())) = add("user_message", more = mapOf("messageId" to JsonPrimitive(message), "text" to JsonPrimitive(text), "createdBy" to JsonPrimitive("user"), "inputIntent" to JsonPrimitive(intent), "attachments" to files))
    fun answers(text: String, streaming: Boolean = false, key: String = "i${items.size + 1}") = add("assistant_message", if (streaming) "running" else "completed", mapOf("messageId" to JsonPrimitive("m$key"), "text" to JsonPrimitive(text), "streaming" to JsonPrimitive(streaming)), key)
    fun ran(command: String, status: String = "completed", key: String = "i${items.size + 1}") = add("command_execution", status, mapOf("input" to JsonPrimitive(command)), key)

    fun turn(question: String, answer: String) { starts(); said(question); answers(answer); ends() }

    /** Every message is in the list of messages as well as among the entries, as by the real one. */
    private fun sentOnes() = items.filter { it["type"].str() == "user_message" }.map { item -> buildJsonObject { put("id", item["messageId"].str()); put("role", "user"); put("text", item["text"].str()); put("runId", item["runId"].str()); put("createdAt", item["startedAt"].str()); put("updatedAt", item["updatedAt"].str()) } }

    fun tell(extra: String = "{}", /** More of what the lists know, each part with a comma before it. */ row: String = beside) = mac.thread(
        id, """{"title":${JsonPrimitive(title)},"runtimeMode":"$mode","status":"${if (works) "running" else "completed"}"${if (archived) ""","archivedAt":"${StandInMac.Then}"""" else ""}${if (works) ""","activeRunId":"$run","activityRunStatus":"running"""" else ""}${if (runs.isEmpty()) "" else ""","latestRunId":"$run""""}$row}""",
        JsonObject(mapOf("providerSessions" to JsonArray(listOf(Session)), "providerTurns" to JsonArray(if (works) listOf(buildJsonObject { put("runAttemptId", "a${runs.size}"); put("status", "running"); put("ordinal", 1) }) else emptyList()), "runs" to JsonArray(runs + waiting.map { it.first }), "messages" to JsonArray(sentOnes() + waiting.map { (run, text) -> buildJsonObject { put("id", run["userMessageId"].str()); put("role", "user"); put("text", text); put("runId", run["id"].str()); put("createdAt", StandInMac.Then); put("updatedAt", StandInMac.Then) } }), "visibleTurnItems" to JsonArray(items.map { JsonObject(mapOf("visibility" to JsonPrimitive("local"), "sourceThreadId" to JsonPrimitive(id), "sourceItemId" to it["id"]!!, "item" to it)) })) + (dev.mako.vita.protocol.WireJson.parseToJsonElement(extra) as JsonObject)).toString(),
    )

    private companion object {
        val Session = dev.mako.vita.code.testing.json("""{"id":"s","providerInstanceId":"codex","driver":"codex","status":"running","capabilities":{"turns":{"supportsActiveSteering":true}}}""")
    }
}

/** Exactly one picture of [ms], with a little real time for what is worked out on other threads. */
internal fun Phone.frame(ms: Long = 8, pause: Boolean = true) {
    ShadowChoreographer.setFrameDelay(Duration.ofMillis(ms))
    Snapshot.sendApplyNotifications()
    idle(ms)
    views().forEach { it.measureAndLayoutForTest() }
    if (pause) Thread.sleep(3)
}

/** Advance a known UI transition frame by frame. Use until() for asynchronous
 * results, and turn() when elapsed wall time is itself part of the test. */
internal fun Phone.animate(ms: Int) {
    repeat((ms + 15) / 16) { frame(16, pause = it % 4 == 3) }
}

/** The keyboard takes [tall] pixels of the lower edge. */
internal fun Phone.keyboard(tall: Int) {
    val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 63, 0, 0)).setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 63))
        .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, tall)).setVisible(WindowInsetsCompat.Type.ime(), tall > 0).build()
    ViewCompat.dispatchApplyWindowInsets(activity.window.decorView, insets)
}

/** Where everything that says [text] is drawn now, from the top of the screen. */
internal fun Phone.places(text: String): List<Rect> = views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
    .filter { node -> node.layoutInfo.isPlaced && node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text in it.text } }.map(SemanticsNode::boundsInRoot).filter { it.height > 0f }

/** Moves what is read by [pixels], as a screen reader would. */
internal fun Phone.scroll(pixels: Float) {
    val list = views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.last { it.layoutInfo.isPlaced && it.config.getOrNull(SemanticsActions.ScrollBy) != null && it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null && it.size.height > 900 }
    list.config[SemanticsActions.ScrollBy].action!!(0f, pixels)
}

/** Each frame is saved before the next draw, so a recording needs just one full-size bitmap. */
internal class PngFrames(private val root: View, private val even: Boolean = false) : AutoCloseable {
    private fun size(pixels: Int) = if (even) pixels / 2 * 2 else pixels
    private val image = Bitmap.createBitmap(size(root.width), size(root.height), Bitmap.Config.ARGB_8888)

    fun save(file: File) {
        image.eraseColor(0)
        root.draw(Canvas(image))
        file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 90, it)) }
    }

    override fun close() = image.recycle()
}

/** Pictures side by side, for something that moves. Only when somebody wants to look. */
internal class Film(private val phone: Phone, private val name: String, private val columns: Int = 8, private val scale: Float = 0.3f, private val from: Float = 0f, private val to: Float = 1f) {
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)
    private val shots = ArrayList<Pair<String, Bitmap>>()

    fun shot(label: String) {
        folder ?: return
        val root = phone.activity.window.decorView
        val high = root.height * (to - from)
        val one = Bitmap.createBitmap((root.width * scale).toInt(), (high * scale).toInt(), Bitmap.Config.ARGB_8888)
        root.draw(Canvas(one).apply { scale(scale, scale); translate(0f, -root.height * from) })
        shots += label to one
    }

    /** Lets [frames] pass and keeps every [each]th. */
    fun roll(frames: Int, each: Int = 2, ms: Long = 8, during: (Int) -> Unit = {}) = repeat(frames) {
        during(it)
        phone.frame(ms)
        if (it % each == 0) shot("$it")
    }

    fun save() {
        folder ?: return
        if (shots.isEmpty()) return
        folder.mkdirs()
        val wide = shots[0].second.width + 6
        val high = shots[0].second.height + 26
        val rows = (shots.size + columns - 1) / columns
        val sheet = Bitmap.createBitmap(wide * columns, high * rows, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(0xFF000000.toInt()) }
        val ink = Paint().apply { color = 0xFFFFCC00.toInt(); textSize = 20f }
        shots.forEachIndexed { at, (label, one) ->
            canvas.drawText(label, (at % columns) * wide + 4f, (at / columns) * high + 20f, ink)
            canvas.drawBitmap(one, (at % columns) * wide.toFloat(), (at / columns) * high + 26f, null)
        }
        File(folder, "$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
        shots.clear()
    }
}
