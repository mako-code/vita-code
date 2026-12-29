package dev.mako.vita.code

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Send, picture by picture in the whole app, while the conversation changes above and below. Each scene has a class, because Compose draws once per process.

internal fun Phone.opens(host: EnvironmentConnection, last: String, id: String = "t") {
    graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
    until("Home") { sees("Smooth chats list") }; turn(600)
    follow("vitacode://threads/${host.id}/$id")
    until("the conversation", 12_000) { sees(last) }; turn(1_200)
}

/** Whatever the main button of the box is called now. */
internal fun Phone.sendNow() {
    val names = listOf("Send", "Steer the agent", "Queue", "Start now")
    until("the button") { names.any { it in spoken() } }
    tap(names.first { it in spoken() }, wait = 0)
}

/** Sends [mark] and looks at every picture until all is still. The message then has to be where it is read. */
internal fun Phone.sendsStill(still: Still, mark: String, name: String, during: (Int) -> Unit = {}) {
    type("$mark Now the same for the settings"); turn(300)
    val film = Film(this, name, columns = 10)
    still.doing = name; still.frame(); film.shot("before")
    sendNow()
    still.flying = mark; still.climbs = true
    repeat(200) { during(it); still.frame(); if (it < 60 && it % 2 == 0) film.shot("$it") }
    film.save()
    still.flying = null; still.climbs = false
}

internal fun Still.isCalm(where: String) = assertEquals("$where: ${jumps.size} jumps in $pictures pictures\n${jumps.take(6).joinToString("\n")}\n", 0, jumps.size)
internal fun Still.rests(mark: String) = now!!.let { look -> assertTrue("$mark rests at the top at ${look.top}: ${look.marks}", look.marks[mark]?.let { it - look.top in -5f..150f } == true) }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendOverHistoryTest {
    @Test fun `paging while a reply folds keeps earlier questions above later ones`() = StandInMac().use { mac ->
        val talk = LongTalk(mac, turns = 14, window = 4, page = 2, ago = 26 * 3_600_000L) { 2 }
        talk.begin("s1 Now the same for the settings", "new")
        repeat(5) { talk.runs("rg example$it") }
        talk.writes("a14x0 " + "The list keeps its place. ".repeat(6))
        // Hold history until the reader reaches the first available turn, then
        // deliver two pages while the commands are still folding into a summary.
        val pages = CountDownLatch(1)
        val history = "/api/orchestration/threads/t/history"
        val load = mac.pages.getValue(history)
        talk.slowHistory = 0
        mac.pages[history] = { request ->
            check(pages.await(30, TimeUnit.SECONDS))
            load(request)
        }
        Phone().use { phone ->
            val still = Still(phone)
            try {
                phone.opens(phone.join(mac), "a14x0")
                talk.ends()
                still.frames(28)
                phone.scroll(-9_000f)
                still.until("the top of the loaded history") { "q11" in still.now?.marks.orEmpty() }
                still.frames(26)
                pages.countDown()
                still.until("the previous question") { "q10" in still.now?.marks.orEmpty() }
                still.frames(60) { frame ->
                    val marks = still.now!!.marks
                    val earlier = marks["q10"]
                    val later = marks["q11"]
                    assertTrue("questions on frame $frame: $marks", earlier != null && later != null && earlier < later)
                }
                assertTrue("expected more than one page", talk.came.size >= 2)
            } finally {
                pages.countDown()
                still.close()
            }
        }
    }

    @Test fun `older turns that load just after Send take nobody back to them`() = StandInMac().use { mac ->
        val waits = listOf(1L, 60, 120, 240, 400, 700)
        val talks = waits.mapIndexed { at, wait -> LongTalk(mac, turns = 40, window = 3, page = 4, id = "t$at") { 3 }.apply { slowHistory = wait } }
        with(Phone()) {
            val host = join(mac)
            val wrong = talks.mapNotNull { talk ->
                talk.listens(); opens(host, "a39x2", talk.id)
                val still = Still(this)
                still.frame(); talk.picture = { still.pictures }
                sendsStill(still, "s1", "over-history-${talk.slowHistory}") { if (it == 60) talk.writes("a40x0 It is done. ") }
                println("history after ${talk.slowHistory} ms, came in picture ${talk.came}, asked for ${talk.asked}: ${still.jumps.size} jumps in ${still.pictures} pictures")
                still.close()
                val rests = runCatching { still.rests("s1") }.exceptionOrNull()?.message
                back(); turn(600)
                (still.jumps.take(2) + listOfNotNull(rests)).takeIf { it.isNotEmpty() }?.let { "history after ${talk.slowHistory} ms, ${still.jumps.size} jumps: ${it.joinToString("\n")}" }
            }
            assertEquals(wrong.joinToString("\n"), 0, wrong.size)
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendOverLongTurnTest {
    @Test fun `one long older turn that loads takes nobody back to it`() = StandInMac().use { mac ->
        val talk = LongTalk(mac, turns = 12, window = 3, page = 1) { if (it == 8) 220 else 3 }
        with(Phone()) {
            talk.slowHistory = 700
            val host = join(mac); opens(host, "a11x2")
            // Somebody has scrolled up a little, reads, and then writes.
            val still = Still(this)
            scroll(-500f); turn(120); still.frame()
            still.doing = "reading"
            still.frames(200)
            println("asked for ${talk.asked}")
            still.isCalm("a long turn that loads above")
            sendsStill(still, "s1", "over-long-turn")
            still.isCalm("Send from a little further up"); still.rests("s1"); still.close()
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendIntoWorkTest {
    @Test fun `a message into running work stays in sight until the computer says where it stands`() = StandInMac().use { mac ->
        val talk = LongTalk(mac, turns = 6, window = 6, page = 1) { 2 }
        with(Phone()) {
            val host = join(mac); opens(host, "a5x1")
            val still = Still(this)
            sendsStill(still, "s1", "into-work-1"); still.rests("s1")
            talk.writes("a6x0 I look at the list first."); still.frames(60)
            talk.placed = 250
            var gone = 0
            for (mark in listOf("s2", "s3")) {
                var seen = false
                sendsStill(still, mark, "into-work-$mark") { still.now!!.marks.let { marks -> if (mark in marks) seen = true else if (seen) gone++ } }
                still.rests(mark)
            }
            still.close()
            assertEquals("pictures without the message", 0, gone); still.isCalm("Send into running work")
            end()
        }
    }
}

/** Between the message on its last stretch and the one before it the line that says who works goes, and the one before it loses its last line. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendPlacedNearTheTopTest {
    @Test fun `the message before stays up when the computer says where the next one stands`() = StandInMac().use { mac ->
        val wrong = ArrayList<String>()
        with(Phone()) {
            val host = join(mac)
            // The one before is still in sight, or has just gone out at the top.
            for ((round, until) in listOf(140f, 0f).withIndex()) {
                val talk = LongTalk(mac, turns = 6, window = 6, page = 1, id = "t$round") { 2 }
                opens(host, "a5x1", talk.id)
                val still = Still(this)
                sendsStill(still, "s1", "placed-1")
                talk.writes("a6x0 I look at the list first."); still.frames(60)
                sendsStill(still, "s2", "placed-2")
                var told = false
                talk.places = { told }
                val tops = ArrayList<Float?>()
                sendsStill(still, "s3", "placed-3") {
                    val marks = still.now!!.marks
                    tops += marks["s2"]
                    if (!told && "s3" in marks && (marks["s2"] ?: 0f) <= until) { told = true; Thread.sleep(400) }
                }
                still.close()
                val falls = tops.zipWithNext().filter { (was, now) -> now != null && (was == null || now > was + 3) }
                if (!told || falls.isNotEmpty() || still.jumps.isNotEmpty()) wrong += "told at $until: $told, s2 came down $falls, ${still.jumps.take(2)}"
                back(); turn(400)
            }
            end()
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendQueuedTest {
    /** What happened to the user on a phone: the first message became a turn, the second went into the queue, and the page stood on empty room. */
    @Test fun `two messages without a connection, of which the computer queues the second`() = StandInMac().use { mac ->
        val talk = LongTalk(mac, turns = 30, window = 8, page = 4) { 1 }
        with(Phone()) {
            val host = join(mac); opens(host, "a29x0"); keyboard(1_000); turn(400)
            val still = Still(this)
            mac.away = true; still.until("it is gone") { host.link.value != Link.Online }
            sendsStill(still, "s1", "queued-1"); still.rests("s1")
            sendsStill(still, "s2", "queued-2"); still.rests("s2")
            assertTrue("${words()}", words().any { "Waiting for" in it })

            talk.queues = true; still.doing = "the computer is back"; still.goes = { it == "s2" }
            val film = Film(this, "queued-back", columns = 10)
            film.shot("before"); mac.away = false
            still.until("the computer has both") { talk.texts.toList() == listOf("s1", "s2") }
            still.until("the second is in the queue") { "s2" !in still.now!!.marks }
            film.shot("0"); repeat(90) { still.frame(); if (it % 5 == 4) film.shot("${it + 1}") }; film.save()
            assertTrue("its turn is what is in sight: ${still.now!!.marks}", "s1" in still.now!!.marks)

            still.doing = "the first is answered"; still.climbs = true
            repeat(12) { talk.writes("${if (it > 0) "\n\n" else ""}a30x$it The list keeps its place while rows change."); still.frames(20) }
            assertTrue("the end is followed: ${still.now!!.marks}", "a30x11" in still.now!!.marks); assertTrue("nothing leads there: ${spoken()}", spoken().none { "Jump to latest" in it })
            still.climbs = false; still.goes = { it.startsWith("a30x") }; talk.ends(); still.frames(90)

            still.doing = "the second begins"; still.climbs = true
            talk.begins(); still.frames(120); still.rests("s2")
            talk.writes("a31x0 That one is done, too."); still.frames(60); still.climbs = false; talk.ends(); still.frames(90)
            assertTrue("${still.now!!.marks}", still.now!!.marks.keys.containsAll(listOf("s2", "a31x0")))
            still.close(); still.isCalm("two messages of which one waits")
            end()
        }
    }
}

/** A page that gets taller once the message has landed: the answer has just filled it, and then the keyboard or lines of the message box go away. */
abstract class SendLands {
    internal fun lands(what: String, lower: Phone.(Still) -> Unit, taller: Phone.(Still) -> Unit) = StandInMac().use { mac ->
        val wrong = ArrayList<String>()
        with(Phone()) {
            val host = join(mac)
            // So many pictures after the answer has filled the page it gets taller.
            for ((round, wait) in listOf(1, 4, 30).withIndex()) {
                val talk = LongTalk(mac, turns = 6, window = 6, page = 1, id = "t$round") { 2 }
                opens(host, "a5x1", talk.id)
                val still = Still(this)
                lower(still)
                sendsStill(still, "s1", "lands-$what-$wait"); still.climbs = true; still.doing = "$what, taller $wait pictures after it is full"
                if (what == "box") { type("One\nTwo\nThree\nFour"); still.frames(60) }
                val at = still.now!!.marks.getValue("s1")
                var lines = 0
                while (still.now!!.marks["s1"].let { it != null && it > at - 4 } && lines < 60) { talk.writes("${if (lines == 0) "" else "\n\n"}a6x$lines goes on"); lines++; still.frames(14) }
                still.frames(wait)
                val before = still.now!!
                taller(still); still.frames(60)
                val after = still.now!!
                println("LANDS $what $wait: landed at $at, full after $lines lines at ${before.marks["s1"]} of ${before.height}, then ${after.marks["s1"]} of ${after.height}")
                if (after.height < before.height + 100) wrong += "$what $wait: the page did not get taller, ${before.height} and ${after.height}"
                repeat(24) { talk.writes("\n\na6x${lines++} goes on"); still.frames(6) }; still.frames(60)
                if ("s1" in still.now!!.marks) wrong += "$what $wait: the end is not followed, ${still.now!!.marks}"
                if (still.jumps.isNotEmpty()) wrong += "$what $wait: ${still.jumps.size} jumps, ${still.jumps.first()}"
                still.close(); keyboard(0); back(); turn(600)
            }
            end()
        }
        assertEquals(wrong.joinToString("\n", postfix = "\n"), 0, wrong.size)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendLandsKeyboardTest : SendLands() {
    @Test fun `the message stays when the keyboard goes just after the answer has filled the page`() =
        lands("keyboard", { keyboard(1_000); turn(400) }, { still -> for (step in 19 downTo 0) { keyboard(50 * step); still.frame() } })
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendLandsBoxTest : SendLands() {
    @Test fun `the message stays when the box gets lower just after the answer has filled the page`() = lands("box", { }, { type("One") })
}
