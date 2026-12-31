package dev.mako.vita.code

import androidx.activity.BackEventCompat
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.motion.PageTrail
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.protocol.FoldTurns
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

private const val Command = ""","pendingBackgroundTasks":[{"taskId":"b1","kind":"command","command":"npm run dev","description":"npm run dev"}]"""
private const val Agent = ""","pendingBackgroundTasks":[{"taskId":"a1","kind":"subagent","description":"Look through the tests"}]"""

/** The picture after Send in which something happens, or none. */
private fun Random.at(one: Int, of: Int, within: Int = 120): Int = if (nextInt(of) < one) nextInt(within) else -1

/**
 * Where somebody is after Send, in every single picture for three seconds: in the chat it went to, and nowhere else. New
 * threads and open chats, opened in each way there is, with work that runs on, goes on or is over. Meanwhile the line comes and goes,
 * the list comes anew or lacks the thread for a moment, turns end and fold, a pet grows, Back is begun and let go, a thumb
 * comes down twice, and Android makes the screen anew or ends the app. VITA_SEED tries other chances than the usual ones, and more than three times as many.
 */
abstract class SendInFront(one: Int) : SendStays() {
    private val seed = one + 4 * ((System.getenv("VITA_SEED")?.toInt() ?: 1) - 1)

    protected fun inFront(rounds: Int = if (System.getenv("VITA_SEED") == null) 12 else 40) = phone { mac, talks ->
        val dice = Random(seed)
        val trail = ArrayDeque<String>()
        PageTrail.out = { trail += it; while (trail.size > 14) trail.removeFirst() }
        val host = graph.environments.connections.value!!.first()
        graph.prefs[PlayPrefs.pet] = Pet.Nook
        talks.talk("command", "A command runs on").apply { beside = Command; turn("Start it", "It runs."); tell() }
        talks.talk("agent", "An agent runs on").apply { beside = Agent; turn("Look at it", "It looks."); tell() }
        talks.talk("settled", "It is settled").apply { turn("Is it done?", "It is."); tell() }
        talks.goesOn = true
        val chats = mutableListOf("t", "command", "agent", "settled")
        val sent = LinkedHashMap<String, String>()
        val met = HashMap<String, AtomicInteger>()
        fun count(what: String) { met.getOrPut(what) { AtomicInteger() }.incrementAndGet() }
        fun drawn() = runCatching { workspace }.isSuccess
        fun front(): Route? = workspace.front
        fun line(back: Boolean) { mac.away = !back; if (back) host.wake() }
        var pictures = 0

        repeat(rounds) { round ->
            talks.slow = dice.nextLong(10, 900)
            graph.prefs[DevicePrefs.foldTurns] = listOf(FoldTurns.Next, FoldTurns.Never, FoldTurns.Hour).random(dice)
            val text = "Message ${seed * 1000 + round}"
            val fresh = dice.nextInt(3) == 0
            val id = chats.random(dice)
            if (!fresh && dice.nextBoolean()) talks.ends(id)
            keyboard(0)
            // The way in.
            val way = when {
                fresh -> if (dice.nextBoolean()) "new" else "new over a chat"
                app.watch.openThread?.second == id && dice.nextBoolean() -> "stays"
                else -> listOf("row", "alert", "alert from away", "search", "link after the end").random(dice)
            }
            fun home() { while (front() != null) back(600) }
            when (way) {
                "new" -> { home(); workspace.fromList.open(Route.NewThread()) }
                "new over a chat" -> workspace.fromOutside.open(Route.NewThread())
                "row" -> { home(); workspace.fromList.open(Route.Thread(host.id, id, "Chat")) }
                "alert" -> follow("vitacode://threads/${host.id}/$id")
                "alert from away" -> { leave(); receive(view("vitacode://threads/${host.id}/$id")); come() }
                "search" -> { home(); workspace.fromList.open(Route.Thread(host.id, id, "Chat", itemId = "i1")) }
                "link after the end" -> { kill(); follow("vitacode://threads/${host.id}/$id") }
            }
            until("the box, $way") { sendOr() }; turn(500)
            val before = dice.nextInt(12)
            if (before < 2) {
                if (before == 0) { remakes = true; activity.recreate() } else kill()
                turn(500)
                // What is written for a new thread is found again among the drafts.
                if (fresh) { workspace.fromOutside.open(Route.NewThread()); turn(500) }
                until("the box after a new screen, $before") { sendOr() }
                remakes = false
            }
            val keys = dice.nextInt(3)
            if (keys > 0) { keyboard(1_000); turn(200) }
            type(text)
            if (dice.nextInt(8) == 0) {
                line(back = mac.away)
                // Let the pre-send disconnect reach the phone before locating Send.
                // The separate cuts during the gesture still happen at the chosen frame.
                until("line before sending $text") { (host.link.value == Link.Online) == !mac.away }
            }
            turn(150)
            until("Send can be pressed for $text, $way") { button()?.clicks == true }

            // What happens when, in pictures after the thumb has come down.
            val cut = dice.at(1, 4); val back = if (cut >= 0 || mac.away) maxOf(cut, 0) + dice.nextInt(5, 90) else -1
            val anew = dice.at(1, 6); val gone = dice.at(1, 6); val there = gone + dice.nextInt(1, 30)
            val settles = dice.at(1, 8); val ends = dice.at(1, 2, 170); val held = dice.at(1, 6)
            val remade = dice.at(1, 6); val killed = if (remade < 0) dice.at(1, 8) else -1
            val again = dice.at(1, 2, 40)
            val how = dice.nextInt(5)
            val plan = "seed $seed, round $round, ${if (fresh) "new" else id}, $way, keyboard $keys, touch $how, away ${mac.away}, slow ${talks.slow}, cut $cut to $back, list anew $anew, gone $gone to $there, settled $settles, ends $ends, Back held $held, remade $remade, killed $killed, second tap $again"
            val at = button()!!.boundsInRoot.center; val hand = Hand(this)
            val was = this.remade
            var asked = 0
            when (how) {
                0 -> hand.swipe(at, at + Offset(0f, 40f), steps = 3)
                // Without a finger, as Enter on a keyboard and TalkBack do it.
                1 -> { button()!!.config[SemanticsActions.OnClick].action!!(); frame(16); count("no finger") }
                else -> hand.tap(at)
            }
            var seen: Route.Thread? = null
            var blind = 0
            repeat(190) { picture ->
                if (picture == again) { hand.tap(at, frames = 1); count("second tap") }
                if (keys == 1 && picture < 12) keyboard(1_000 - 1_000 * (picture + 1) / 12)
                if (picture == cut) { line(back = false); count("cut") }
                if (picture == back) line(back = true)
                if (picture == anew && !mac.away) { mac.away = true; mac.away = false; host.wake(); count("list anew") }
                val open = seen?.threadId ?: id.takeIf { !fresh }
                val listed = open?.let { runCatching { talks.of(it) }.getOrNull() }
                if (picture == gone && listed != null) { mac.remove(open); count("gone from the list") }
                if (picture == there && listed != null && gone >= 0) synchronized(listed) { listed.tell() }
                if (picture == settles && listed != null) synchronized(listed) { listed.beside = ""","settledOverride":"settled""""; listed.tell(); count("settled") }
                if (picture == ends && listed != null) { talks.ends(open); count("ends") }
                if (picture == held) { activity.onBackPressedDispatcher.dispatchOnBackStarted(BackEventCompat(0f, 900f, 0f, 0)); count("Back begun") }
                if (picture == held + 4 && held >= 0) activity.onBackPressedDispatcher.dispatchOnBackProgressed(BackEventCompat(200f, 900f, 0.4f, 0))
                if (picture == held + 9 && held >= 0) activity.onBackPressedDispatcher.dispatchOnBackCancelled()
                if (picture == remade) { remakes = true; activity.recreate(); asked++; count("remade") }
                if (picture == killed) { kill(); count("killed") }
                frame(16); remakes = false; pictures++
                // A new screen has nothing to show before its first picture.
                if (!drawn() && blind++ < 5) return@repeat
                val now = front()
                fun wrong(what: String): Nothing = throw AssertionError("$plan\npicture $picture: $what. In front $now, before $seen\n${trail.joinToString("\n")}")
                if (this.remade != was + asked) wrong("the app had its screen made anew by itself")
                when {
                    now is Route.Thread -> { if (seen != null && seen!!.threadId != now.threadId || !fresh && now.threadId != id) wrong("another chat"); seen = now }
                    now is Route.NewThread && fresh && seen == null -> Unit
                    else -> wrong(if (now == null) "Home" else "another page")
                }
            }
            line(back = true)
            val chat = seen?.threadId ?: throw AssertionError("$plan: no chat came of it\n${trail.joinToString("\n")}")
            until("$text has gone out ($plan)\n${trail.joinToString("\n")}", 20_000) { graph.outbox.entries.value.isEmpty() }
            sent[text] = chat
            if (fresh) chats += chat
            talks.of(chat).run { synchronized(this) { if (beside.isNotEmpty() && "settled" in beside) beside = ""; tell() } }
            if (dice.nextBoolean()) talks.ends(chat)
        }
        val arrived = mac.asked("orchestration.launchThread").distinctBy { it["commandId"].str() }.map { it["initialMessage"].obj()!!["text"].str()!! to it["threadId"].str()!! } +
            mac.asked("message.dispatch").distinctBy { it["commandId"].str() }.map { it["text"].str()!! to it["threadId"].str()!! }
        println("IN FRONT seed $seed: $rounds sent, $pictures pictures, $met, pet at ${graph.growth.growth.value.today}")
        assertEquals("each once, and where it was sent (seed $seed)", sent.toList().sortedBy { it.first }, arrived.sortedBy { it.first })
    }

    private fun Phone.sendOr() = runCatching { button() != null || hears("Add photos or files") }.getOrDefault(false)

    /** What sends now. Into a turn that goes on it has another name. */
    private fun Phone.button() = stops().lastOrNull { it.says() in setOf("Send", "Queue", "Steer the agent") }
}

class SendInFrontOneTest : SendInFront(1) { @Test fun `whoever sends is in that chat in every picture, first chances`() = inFront() }
class SendInFrontTwoTest : SendInFront(2) { @Test fun `whoever sends is in that chat in every picture, second chances`() = inFront() }
class SendInFrontThreeTest : SendInFront(3) { @Test fun `whoever sends is in that chat in every picture, third chances`() = inFront() }
class SendInFrontFourTest : SendInFront(4) { @Test fun `whoever sends is in that chat in every picture, fourth chances`() = inFront() }
