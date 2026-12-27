package dev.mako.vita.code

import androidx.compose.ui.geometry.Offset
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ToolCalls
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.protocol.FoldTurns
import kotlin.random.Random
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

private const val Filler = "The list keeps its place while rows above it change their height. "

/** An agent at work in a [talk], as chance has it: words, thoughts, calls that begin and end, other agents, plans, pictures. */
private class AgentAtWork(private val dice: Random) {
    lateinit var talk: LongTalk
    /** Calls that go on, and other agents, by their entry. */
    private val calls = ArrayList<Pair<String, String>>()
    private val agents = ArrayList<String>()
    private var made = 0

    private fun text(value: String): JsonElement = JsonPrimitive(value)
    private fun key(of: String) = "$of${++made}-${talk.ordinal}"

    fun about(type: String): Map<String, JsonElement> = when (type) {
        "command_execution" -> mapOf("input" to text(listOf("rg -n row${dice.nextInt()}", "./gradlew test", "git status --short", "npm run build && npm test").random(dice)), "output" to text("line\n".repeat(dice.nextInt(1, 30))), "exitCode" to JsonPrimitive(if (dice.nextInt(6) == 0) 1 else 0))
        "dynamic_tool" -> if (dice.nextInt(4) == 0) mapOf("toolName" to text("Read"), "viewedImagePath" to text("/Users/sam/shop/shot$made.png"), "viewedImageDimensions" to json("""{"width":900,"height":600}"""), "outputOmitted" to JsonPrimitive(true))
        else mapOf("toolName" to text(listOf("Read", "Grep", "mcp__browser__open").random(dice)), "input" to json("""{"file_path":"/Users/sam/shop/Row$made.kt"}"""))
        "file_change" -> mapOf("fileName" to text("Row$made.kt"), "additions" to JsonPrimitive(dice.nextInt(90)), "deletions" to JsonPrimitive(dice.nextInt(40)), "diffStr" to text("@@ -1 +1 @@\n-a\n+b\n"), "changes" to dev.mako.vita.protocol.WireJson.parseToJsonElement("""[{"operation":"edit","path":"Row$made.kt"}]"""))
        "web_search" -> mapOf("patterns" to dev.mako.vita.protocol.WireJson.parseToJsonElement("""["compose lazy list"]"""))
        "reasoning" -> mapOf("text" to text("**Looking at the rows**\n\n" + Filler.repeat(dice.nextInt(1, 4))))
        "proposed_plan" -> mapOf("markdown" to text("# Plan\n\n1. Look\n2. Change\n\n" + Filler))
        "todo_list" -> mapOf("steps" to dev.mako.vita.protocol.WireJson.parseToJsonElement("""[{"id":"p1","text":"Look","status":"completed"},{"id":"p2","text":"Change","status":"running"}]"""))
        "compaction" -> mapOf("beforeTokenCount" to JsonPrimitive(190_000), "afterTokenCount" to JsonPrimitive(30_000))
        "error" -> mapOf("message" to text("The disk is full"))
        "notification" -> mapOf("summary" to text("Subagent ${dice.nextInt(99)} finished"), "outcome" to text("completed"), "source" to json("""{"kind":"${if (dice.nextInt(3) == 0) "background" else "subagent"}"}"""))
        else -> emptyMap()
    }

    fun words(): String = when (dice.nextInt(9)) {
        0 -> "\n\n![A shot of the list](https://example.com/shot${dice.nextInt(9)}.png)\n\n"
        1 -> "\n\n![](https://example.com/a.png)\n![](https://example.com/b.png)\n\n"
        2 -> "\n\n```kotlin\nval rows = list.map { it.key }\n```\n\n"
        3 -> "\n\n| Row | Height |\n| --- | --- |\n| one | 48 |\n\n"
        4 -> "\n\n- One\n- Two\n  - Three\n\n"
        5 -> "\n\n## Part ${dice.nextInt(9)}\n\n"
        6 -> "\n\n![The film](https://example.com/film.mp4)\n\n"
        else -> Filler.repeat(dice.nextInt(1, 5)) + if (dice.nextBoolean()) "\n\n" else ""
    }

    /** What was done in a turn that is long over. */
    fun past() = repeat(dice.nextInt(0, 18)) { listOf("command_execution", "command_execution", "dynamic_tool", "file_change", "reasoning", "web_search", "notification", "todo_list", "error").random(dice).let { talk.item(it, "completed", about(it), key("p")) } }

    /** One thing more. */
    fun step() = synchronized(talk) {
        if (!talk.works) return@synchronized
        when (dice.nextInt(24)) {
            in 0..6 -> talk.writes(words())
            in 7..11 -> { val type = listOf("command_execution", "command_execution", "dynamic_tool", "file_change", "web_search", "reasoning").random(dice); val one = key("c"); calls += one to type; talk.tell(talk.stops() + talk.item(type, "running", about(type), one)) }
            in 12..16 -> if (calls.isNotEmpty()) calls.removeAt(dice.nextInt(calls.size)).let { (one, type) -> talk.tell(listOf(talk.item(type, if (dice.nextInt(8) == 0) "failed" else "completed", about(type), one))) }
            17 -> { val one = key("a"); agents += one; talk.tell(talk.stops() + talk.item("subagent", "running", mapOf("title" to text("Look at part $made"), "subagentId" to text(one), "childThreadId" to text("child$one"), "origin" to text(if (dice.nextBoolean()) "app_owned" else "provider_native")), one)) }
            18 -> if (agents.isNotEmpty()) talk.tell(listOf(talk.item("subagent", "completed", mapOf("result" to text("It is done.")), agents.removeAt(dice.nextInt(agents.size)))))
            19 -> talk.tell(talk.stops() + talk.item("notification", "completed", about("notification")))
            20 -> talk.tell(talk.stops() + listOf("proposed_plan", "todo_list", "compaction", "error").random(dice).let { talk.item(it, "completed", about(it)) })
            21 -> { calls.clear(); talk.tell(talk.stops() + talk.end()) }
            else -> talk.writes(words())
        }
    }

    /** Agents that were started run on after the turn, and the lists say so. */
    fun lists() { talk.beside = if (agents.isEmpty()) "" else ""","pendingBackgroundTasks":[${agents.joinToString(",") { """{"taskId":"$it","kind":"subagent","description":"Look at $it"}""" }}]""" }

    /** An agent that has come back begins a turn by itself. */
    fun wakes() = synchronized(talk) { if (!talk.works) talk.tell(talk.wakes() + talk.item("notification", "completed", about("notification"))) }
}

/**
 * Messages into the longest chat there is, with a real finger: hundreds of turns, thousands of entries of every kind, an agent that
 * writes, calls tools and starts others all the while, turns that end, fold and begin by themselves, a list at its end or on its way.
 * Nothing on the main thread may fail, not even what the conversation would get over. VITA_SEED tries other chances, and three times as many.
 */
private fun intoWork(seed: Int, sends: Int = if (System.getenv("VITA_SEED") == null) 10 else 30) = StandInMac().use { mac ->
    val dice = Random(seed)
    val works = AgentAtWork(dice)
    val talk = LongTalk(mac, turns = 260, window = dice.nextInt(3, 12), page = dice.nextInt(1, 6), ago = 40 * 3_600_000L, also = { works.talk = this; works.past() })
    val trail = ArrayDeque<String>()
    with(Phone()) {
        graph.prefs[PlayPrefs.pet] = Pet.entries.random(dice)
        graph.prefs[DevicePrefs.foldTurns] = FoldTurns.entries.random(dice)
        graph.prefs[DevicePrefs.toolCalls] = ToolCalls.entries.random(dice)
        val host = join(mac); opens(host, "a259x1")
        val hand = Hand(this)
        var pictures = 0
        fun picture(ms: Long = 16) {
            frame(ms); pictures++
            val failed = ShadowLog.getLogsForTag("Vita").filter { it.type >= android.util.Log.ERROR }
            if (failed.isNotEmpty()) throw AssertionError("seed $seed, picture $pictures: ${failed.last().msg}\n${trail.joinToString("\n")}", failed.last().throwable)
        }
        fun tell(what: String) { trail += "$pictures $what"; while (trail.size > 12) trail.removeFirst() }
        try {
            repeat(sends) { round ->
                talk.slow = dice.nextLong(5, 300); talk.slowHistory = dice.nextLong(5, 500); talk.placed = if (dice.nextInt(3) == 0) dice.nextLong(20, 160) else 0; talk.queues = dice.nextInt(4) == 0
                val pace = dice.nextInt(2, 20)
                repeat(dice.nextInt(0, 90)) { if (it % pace == 0) { works.step(); works.lists() }; picture() }
                if (dice.nextInt(4) == 0) { works.wakes(); tell("a turn begins by itself") }
                // Somebody reads further up, or the list still glides as the thumb comes down on Send.
                val glides = dice.nextInt(3)
                val keys = dice.nextInt(3)
                if (keys > 0) for (step in 1..8) { keyboard(125 * step); picture() }
                type("s$round Now the same for the settings"); picture()
                if (glides > 0) { hand.swipe(Offset(500f, 700f), Offset(500f, if (glides == 1) 1_250f else 250f), steps = dice.nextInt(2, 8)); repeat(dice.nextInt(0, 14)) { picture() } }
                val at = stops().lastOrNull { it.says() in setOf("Send", "Steer the agent", "Queue") }?.boundsInRoot?.center
                tell("message $round, ${if (talk.works) "into a turn" else "begins a turn"}, queue ${talk.queues}, behind ${talk.beside.length > 1}, list $glides, keyboard $keys, slow ${talk.slow}, placed ${talk.placed}, at $at")
                if (at == null) return@repeat
                hand.tap(at)
                val again = if (dice.nextInt(4) == 0) dice.nextInt(1, 30) else -1
                val cut = if (dice.nextInt(7) == 0) dice.nextInt(40) else -1
                val scrolls = if (dice.nextInt(5) == 0) dice.nextInt(60) else -1
                val quick = dice.nextInt(1, 12)
                repeat(dice.nextInt(60, 190)) { after ->
                    if (after % quick == 0) { works.step(); works.lists() }
                    if (after == again) { hand.tap(at, frames = 1); tell("second tap") }
                    if (keys == 1 && after < 10) keyboard(1_000 - 100 * (after + 1))
                    if (after == cut) { mac.away = true; tell("cut") }
                    if (after == cut + 30 && cut >= 0) { mac.away = false; host.wake() }
                    if (after == scrolls) { hand.swipe(Offset(500f, 600f), Offset(500f, 1_300f), steps = 4); tell("scrolls") }
                    picture(if (dice.nextInt(9) == 0) 50 else 16)
                }
                mac.away = false; host.wake()
                if (!talk.works) return@repeat
                if (dice.nextInt(3) == 0) { talk.ends(); tell("the turn ends"); repeat(dice.nextInt(1, 40)) { picture() } }
                while (talk.waits > 0 && !talk.works) { talk.begins(); picture() }
            }
        } catch (error: AssertionError) {
            throw if ("seed" in error.message.orEmpty()) error else AssertionError("seed $seed, picture $pictures: ${error.message}\n${trail.joinToString("\n")}", error.cause ?: error)
        }
        until("it is connected") { host.link.value == Link.Online }
        println("LONG WORK seed $seed: $sends sent, ${talk.texts.size} came in, $pictures pictures, ${talk.ordinal} entries, older pages ${talk.asked.size}, ${graph.prefs[DevicePrefs.foldTurns]}, ${graph.prefs[DevicePrefs.toolCalls]}")
        assertEquals("nothing had its screen made anew", 0, remade)
        end()
    }
}

private val first = ((System.getenv("VITA_SEED")?.toInt() ?: 1) - 1) * 4

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendIntoLongWorkOneTest { @Test fun `nothing fails under a message into the longest chat`() = intoWork(first + 1) }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendIntoLongWorkTwoTest { @Test fun `nothing fails under a message into the longest chat`() = intoWork(first + 2) }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendIntoLongWorkThreeTest { @Test fun `nothing fails under a message into the longest chat`() = intoWork(first + 3) }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendIntoLongWorkFourTest { @Test fun `nothing fails under a message into the longest chat`() = intoWork(first + 4) }
