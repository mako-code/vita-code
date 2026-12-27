package dev.mako.vita.code

import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.FollowUp
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// A message on its way out of the box, frame by frame in the whole app. Each scene has a class, because Compose draws once per process.

private fun Talk.history(turns: Int = 6) = apply { repeat(turns) { turn("Question ${it + 1} about the list", "Answer ${it + 1}. " + "The list keeps its place while rows above it change their height. ".repeat(6)) } }

private fun Phone.chat(host: EnvironmentConnection, id: String, last: String = "Answer 6.") {
    graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
    until("Home") { sees("Smooth chats list") }; turn(800)
    follow("vitacode://threads/${host.id}/$id")
    until("the conversation", 12_000) { sees(last) }; turn(1_200)
}

/** Whatever the main button of the box is called now. */
private fun Phone.go() {
    val names = listOf("Send", "Steer the agent", "Queue", "Start thread", "Start now")
    until("the button") { names.any { it in spoken() } }
    tap(names.first { it in spoken() }, wait = 0)
}

/** Sends [text] and follows its bubble until all is still. It may only ever come nearer to where it stays. */
private fun Phone.sends(name: String, text: String, mark: String = text, frames: Int = 120, then: () -> Unit = {}, during: (Int) -> Unit = {}) {
    if (text.isNotEmpty()) type(text)
    turn(400)
    val film = Film(this, name)
    film.shot("before")
    go()
    then()
    val tops = ArrayList<Int>()
    film.roll(frames, each = 3) { during(it); places(mark).let { all -> assertTrue("$name, picture $it: $all", all.size < 2); all.singleOrNull()?.let { place -> tops += place.top.toInt() } } }
    film.save()
    println("$name: $tops")
    turn(700)
    val end = places(mark).single().top
    assertEquals("$name: it stays where it landed", end, tops.last().toFloat(), 2f)
    climbs(name, tops)
}

private fun climbs(name: String, tops: List<Int>) = assertTrue("$name: it goes back, $tops", tops.zipWithNext { one, next -> next - one }.none { it > 3 })

/** Sends two in a row, the second while the first is still on its way, and follows both. */
private fun Phone.sendsTwo(name: String, first: String, second: String, during: (Int) -> Unit = {}) {
    val tops = listOf(first, second).associateWith { ArrayList<Int>() }
    val film = Film(this, name)
    var picture = 0
    fun roll(frames: Int) = film.roll(frames, each = 3) {
        during(picture++)
        tops.forEach { (mark, seen) -> places(mark).let { all -> assertTrue("$name, picture $picture: $all", all.size < 2); all.singleOrNull()?.let { place -> seen += place.top.toInt() } } }
    }
    type(first); go()
    roll(18)
    type(second); go()
    roll(110); film.save()
    turn(900)
    // The second rests at the top, so the first has gone out of sight above it.
    assertTrue(places(first).size < 2); assertEquals(1, places(second).size)
    tops.forEach { (mark, seen) -> climbs("$name, $mark", seen) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SentPlainTest {
    @Test fun `short ones, with and without the keyboard, and twice`() = StandInMac().use { mac ->
        val talk = Talk(mac, "t").history().apply { tell() }
        withTestPhone {
            val host = join(mac); chat(host, talk.id)
            sends("sent-short", "Now the same for settings")
            talk.answers("Done. They keep their place now as well."); talk.ends(); talk.tell(); turn(900)
            keyboard(1_000); turn(500)
            sends("sent-keyboard", "And with the keyboard open")
            talk.answers("Yes, that too."); talk.ends(); talk.tell(); turn(900)
            sends("sent-keyboard-goes", "And while it goes away") { if (it < 20) keyboard(1_000 - 50 * (it + 1)) }
            talk.answers("Yes."); talk.ends(); talk.tell(); turn(900)
            sendsTwo("sent-twice", "The first of two", "The second of two")
            talk.answers("Both."); talk.ends(); talk.tell(); turn(900)
            keyboard(1_000); turn(500)
            sendsTwo("sent-twice-goes", "One more", "And the last one") { if (it < 40) keyboard(1_000 - 25 * (it + 1)) }
        }
    }
}

/** The computer shows a message only once it is well on its way up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SentLateTest {
    @Test fun `the lines that come meanwhile do not take it past its place`() = StandInMac().use { mac ->
        val talk = Talk(mac, "t").history().apply { tell() }
        val shows = CountDownLatch(1)
        val sent = CountDownLatch(1)
        val take = mac.answers.getValue("message.dispatch")
        mac.answers["message.dispatch"] = { asked ->
            check(shows.await(20, TimeUnit.SECONDS)) { "Animation never reached frame 12" }
            take(asked).also { sent.countDown() }
        }
        withTestPhone {
            val host = join(mac); chat(host, talk.id)
            keyboard(1_000); turn(500)
            // The phone hangs for as long as it takes to come, so it is there with the next picture.
            try {
                sends("sent-late", "And with the keyboard open") {
                    if (it == 12) {
                        shows.countDown()
                        assertTrue("The server did not send the message", sent.await(5, TimeUnit.SECONDS))
                    }
                }
            } finally {
                shows.countDown()
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SentMuchTest {
    @Test fun `twenty lines, and pictures`() = StandInMac().use { mac ->
        val talk = Talk(mac, "t").history().apply { tell() }
        withTestPhone {
            val host = join(mac); chat(host, talk.id)
            sends("sent-long", (1..20).joinToString("\n") { "Line $it of what has to be done" }, "Line 1 of")
            talk.answers("Done."); talk.ends(); talk.tell(); turn(900)
            // Robolectric looks its buffer classes up once, and only finds them from this thread.
            android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.ByteBuffer.allocate(4))
            val draft = graph.drafts.open(Drafts.thread(host.id, talk.id))
            draft.adopt(List(3) { at ->
                val image = android.graphics.Bitmap.createBitmap(900, 600, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(intArrayOf(0xFF1E6E8C.toInt(), 0xFF3C8D7E.toInt(), 0xFF8C5A1E.toInt())[at]) }
                val file = graph.drafts.files.create("png").also { out -> out.outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) } }
                DraftFile(name = "shot$at.png", mimeType = "image/png", sizeBytes = file.length(), file = file.name, image = true)
            })
            turn(900)
            sends("sent-pictures", "Look at these three")
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SentBusyTest {
    @Test fun `while the agent works, queued, offline, and from far up`() = StandInMac().use { mac ->
        val talk = Talk(mac, "t").history(30).apply { starts(); said("Go on"); answers("I look at the list first."); ran("rg stutter", "running"); tell() }
        withTestPhone {
            val host = join(mac); chat(host, talk.id, "I look at the list first.")
            sends("sent-steer", "Leave the header alone")
            graph.prefs[DevicePrefs.followUp] = FollowUp.Queue; turn(400)
            type("Then write the tests"); turn(300)
            val film = Film(this, "sent-queued"); film.shot("before")
            go()
            val still = places("Leave the header alone").single().top
            film.roll(90, each = 3) {
                assertTrue("picture $it: it waits in the box and not here", places("Then write the tests").isEmpty())
                assertEquals("picture $it: nothing moves for it", still, places("Leave the header alone").single().top, 1f)
            }
            film.save()
            until("the box says that it waits") { words().any { "1 queued" in it } }
            graph.prefs[DevicePrefs.followUp] = FollowUp.Steer
            talk.answers("Done."); talk.ends(); talk.tell(); turn(900)
            scroll(-6_000f); turn(900)
            sends("sent-far", "From far up")
            talk.answers("Done."); talk.ends(); talk.tell(); turn(900)
            mac.away = true; until("it is gone") { host.link.value != dev.mako.vita.code.data.Link.Online }; turn(500)
            sends("sent-offline", "Written without a connection")
            assertTrue("${words()}", words().any { "Waiting for" in it })
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SentNewTest {
    @Test fun `a new thread`() = StandInMac().use { mac ->
        Talk(mac, "t").history().apply { tell() }
        mac.answers["orchestration.launchThread"] = { asked ->
            val first = asked["initialMessage"].obj()!!
            Talk(mac, asked["threadId"].str()!!, "Movement check").apply { starts(); said(first["text"].str()!!, first["messageId"].str()!!); tell() }
            json("{}")
        }
        withTestPhone {
            join(mac); graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            until("Home") { sees("Smooth chats list") }; turn(800)
            tap("New thread"); until("the box") { hears("What should happen?") }; turn(900)
            keyboard(1_000); turn(300)
            type("Check that a new one moves well too"); turn(300)
            val film = Film(this, "sent-new"); film.shot("before")
            go()
            film.roll(180, each = 4) { if (it in 6..26) keyboard(1_000 - 50 * (it - 6)) }; film.save()
            until("the chat") { places("Check that a new one moves well too").size == 1 }
        }
    }
}
