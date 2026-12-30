package dev.mako.vita.code

import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Messages one after the other in long conversations of the whole app, while older turns load, answers stream in, turns end and
 * fold, the keyboard comes and goes and the connection breaks, all of it by chance. VITA_SEED tries other chances than the usual ones.
 */
private fun fifty(seed: Int, chats: Int = 3, sends: Int = 5) = StandInMac().use { mac ->
    val wrong = ArrayList<String>()
    var pictures = 0
    var sent = 1_000
    with(Phone()) {
        val host = join(mac)
        repeat(chats) { chat ->
            val chance = Random(seed * 100 + chat)
            val longs = chance.nextInt(6, 10)
            val window = chance.nextInt(2, 5)
            // Of yesterday, so that they are folded, or of this hour. One of the older ones is very long.
            val talk = LongTalk(mac, turns = 14, window = window, page = chance.nextInt(1, 4), ago = if (chat % 2 == 0) 26 * 3_600_000L else 1_200_000L, id = "t$chat") { if (it == longs) 180 else chance.nextInt(1, 5) }
            talk.listens(); opens(host, "a13x0", talk.id)
            val still = Still(this)
            repeat(sends) {
                val mark = "s${++sent}"
                val told = ArrayList<String>()
                talk.slowHistory = chance.nextLong(10, 700); talk.slow = chance.nextLong(10, 400); talk.placed = chance.nextLong(0, 3) * 40
                val up = when (chance.nextInt(5)) { 0 -> chance.nextInt(200, 900); 1 -> chance.nextInt(2_000, 9_000); else -> 0 }
                if (up > 0) {
                    told += "from $up up"
                    still.led = true; scroll(-up.toFloat()); still.frames(70); still.led = false
                }
                val keys = chance.nextInt(3)
                if (keys > 0) { told += "keyboard ${if (keys == 1) "goes" else "stays"}"; for (step in 1..10) { keyboard(100 * step); still.frame() } }
                still.doing = "chat $chat, $mark, writing, ${told.joinToString()}"
                type("$mark Now the same for the settings"); still.frames(chance.nextInt(2, 20))
                val cut = if (chance.nextInt(4) == 0) chance.nextInt(0, 60) else -1
                val back = cut + chance.nextInt(20, 90)
                val words = List(chance.nextInt(0, 14)) { chance.nextInt(20, 180) }.groupingBy { it }.eachCount()
                val end = if (chance.nextInt(3) == 0) chance.nextInt(60, 180) else -1
                if (cut >= 0) told += "no connection from $cut to $back"
                if (end >= 0) told += "ends at $end"
                still.doing = "chat $chat, $mark, sent, ${told.joinToString()}"
                sendNow()
                still.flying = mark; still.climbs = true; still.hop = up > 0
                var part = 0
                repeat(220) { at ->
                    if (keys == 1 && at < 20) keyboard(1_000 - 50 * (at + 1))
                    if (at == cut) mac.away = true
                    if (at == back) mac.away = false
                    // What the agent does, once it has the message.
                    if (talk.taken.isNotEmpty() && talk.works) {
                        repeat(words[at] ?: 0) { if (chance.nextInt(5) == 0) talk.runs("rg row${chance.nextInt()}") else talk.writes("${if (part > 0) "\n\n" else ""}a${sent}x${part++} " + "The list keeps its place while rows change. ".repeat(chance.nextInt(1, 9))) }
                        if (at == end) { still.climbs = false; still.goes = { it.startsWith("a${sent}x") }; talk.ends() }
                    }
                    still.frame()
                    if (at == 130) still.flying = null
                }
                still.climbs = false
                still.until("the computer is there and has the message") { host.link.value == Link.Online && mark in talk.texts }
                still.frames(60)
                val look = still.now!!
                // It is at the top, or what came after it has filled the page and the end is followed.
                val top = look.marks[mark]
                if (top == null && look.marks.keys.none { it.startsWith("a${sent}x") } || top != null && top - look.top > 160 && !look.ends) still.jumps += "${still.doing}: the message is not where it is read, ${look.marks}"
                if (keys == 2) for (step in 9 downTo 0) { keyboard(100 * step); still.frame() }
                still.doing = "chat $chat, after $mark"
                if (chance.nextBoolean()) { still.goes = { it.startsWith("a${sent}x") }; talk.ends(); still.frames(40) }
                still.goes = { false }
            }
            still.close()
            pictures += still.pictures
            println("seed $seed, chat $chat: $sends sent, ${still.pictures} pictures, ${still.jumps.size} jumps, older turns came at ${talk.came}")
            wrong += still.jumps
            back(); turn(700)
        }
        end()
    }
    println("seed $seed: ${sent - 1_000} sent, $pictures pictures, ${wrong.size} jumps")
    System.getenv("VITA_PICTURES")?.let { File(it).mkdirs(); File(it, "jumps-$seed.txt").writeText(wrong.joinToString("\n")) }
    assertEquals("seed $seed, ${wrong.size} jumps in $pictures pictures:\n${wrong.take(10).joinToString("\n") { it.take(700) }}\n", 0, wrong.size)
}

class SendFoldFrameTest {
    @Test fun `a prompt leaving the top as work folds needs a measured exit`() {
        // At the last visible frame only 11 pixels of the prompt are below the header.
        val before = Still.Look(222f, 803f, mapOf("s1" to 179f, "a1x0" to 416f), mapOf("s1" to 233f, "a1x0" to 602f), false)
        fun folded(prompt: Pair<String, Float>?, workEnded: Boolean = true): Boolean {
            val next = Still.Look(222f, 809f, mapOf("a1x1" to 591f), mapOf("a1x1" to 1004f), false, prompt)
            return next.replacesWork(before) { workEnded && it == "a1x0" }
        }
        assertTrue(folded("s1" to 218f))
        assertFalse(folded(null))
        assertFalse(folded("s2" to 218f))
        assertFalse(folded("s1" to -100f))
        assertFalse(folded("s1" to 218f, workEnded = false))
    }
}

private val first = System.getenv("VITA_SEED")?.toInt() ?: 1

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendFiftyOneTest { @Test fun `nothing jumps, whatever happens around Send`() = fifty(first) }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendFiftyTwoTest { @Test fun `nothing jumps, whatever happens around Send`() = fifty(first + 1) }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendFiftyThreeTest { @Test fun `nothing jumps, whatever happens around Send`() = fifty(first + 2) }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendFiftyFourTest { @Test fun `nothing jumps, whatever happens around Send`() = fifty(first + 3) }
