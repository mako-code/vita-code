package dev.mako.vita.code.composer.play

import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.play.FindHigh
import dev.mako.vita.code.ui.play.PetLife
import dev.mako.vita.code.ui.play.care.Errand
import dev.mako.vita.code.ui.play.care.CarePrefs
import dev.mako.vita.code.ui.play.care.Grows
import dev.mako.vita.code.ui.play.care.Habits
import dev.mako.vita.code.ui.play.care.Homecoming
import dev.mako.vita.code.ui.play.care.Homeward
import dev.mako.vita.code.ui.play.care.Laid
import dev.mako.vita.code.ui.play.care.Occasion
import dev.mako.vita.code.ui.play.care.Toss
import dev.mako.vita.code.ui.play.care.nature
import dev.mako.vita.code.ui.play.care.occasionsAt
import dev.mako.vita.code.ui.play.care.running
import dev.mako.vita.code.ui.play.peeking
import dev.mako.vita.code.ui.play.stroked
import dev.mako.vita.protocol.play.Deed
import dev.mako.vita.protocol.play.FindId
import dev.mako.vita.protocol.play.Finds
import dev.mako.vita.protocol.play.How
import java.time.LocalDateTime
import kotlin.math.abs

/** What somebody does with the pet that is out. All of it gives way at once to whoever writes and to an agent that asks. */
internal class PlayTime(private val graph: Graph, private val play: EdgePlay, private val life: PetLife, private val view: View) {
    /** Nobody writes, nothing waits for the user, and the page is in front. */
    var quiet by mutableStateOf(false)
        private set
    /** The pet is on its seat with nothing in hand. Only then something is offered. */
    val free: Boolean get() = quiet && play.up && life.going == null
    private val prefs = graph.prefs
    private val rtl get() = play.rtl

    /** The far end of the edge, seen from the seat. */
    private val far: Float get() = play.seat?.let { if (rtl) play.wide - End - it.x else End - it.x } ?: 0f

    /** There is room for the pet all along the edge, as high as it gets when it runs. */
    private val open: Boolean get() = play.air >= runs
    private val runs: Float get() = play.pet?.let { pet -> play.room?.let(pet::running) } ?: Float.MAX_VALUE

    fun hush(quiet: Boolean) {
        this.quiet = quiet
        if (quiet) return
        play.news = emptyList()
        play.laid = null
        life.change { drop() }
        (life.going as? Grows)?.hurry()
        // Thrown is given, also when the pet is called away from it.
        if ((life.going as? Toss)?.caught == false) cared(How.Treat)
        if (life.going is Errand && life.going !is Homeward) life.begin(Homeward(life))
    }

    private fun cared(how: How) = graph.growth.did(Deed.Care, "${System.currentTimeMillis()}", how)

    fun treat() {
        val pet = play.pet ?: return
        val has = prefs[CarePrefs.treats]
        if (!free || has.left == 0) return
        prefs[CarePrefs.treats] = has.copy(left = has.left - 1)
        fun eaten() {
            Haptics.tick(view)
            cared(How.Treat)
        }
        // It would run through what lies there, and the treat flies through what stands there.
        play.laid = null
        if (life.still) return eaten()
        life.begin(Toss(life, pet.nature.treat, far, play.air, if (open) 34f else 0f, jumps = play.room?.let { it.high <= play.above } == true) { eaten() })
    }

    fun stroked(seconds: Float) {
        if (graph.growth.stroked(seconds)) habit()
    }

    /** One of its habits, if this is the time for it. [now] is what has just happened. */
    fun habit(now: Occasion? = null, long: Boolean = false): Boolean {
        val pet = play.pet ?: return false
        if (life.still || !free || (play.seat?.rise ?: 0f) < 1f) return false
        val all = if (now != null) listOf(now) else listOfNotNull(Occasion.Long.takeIf { long }) + occasionsAt(LocalDateTime.now())
        val room = play.room ?: return false
        val habit = Regular.next(pet, all, System.currentTimeMillis()) { it.high(room) <= play.above } ?: return false
        life.change { begin(habit) }
        return true
    }

    /** The pet comes home with [find]. False while there is no room for that. */
    fun home(find: FindId): Boolean {
        // One that a later version of the app has found.
        if (Finds.of(find) == null) return false
        if (!free || play.air < FindHigh || play.seat?.away != false) return false
        val beside = if (rtl) play.rightward + Apart else -play.leftward - Apart
        // One that turns goes with its face ahead, and its tail is where the find is.
        val turns = play.pet?.turns == true
        val behind = (if (turns != rtl) play.room?.right ?: 0f else play.room?.left ?: 0f) + Apart
        val from = far - (if (far < 0f) -1f else 1f) * (behind - End + Corner).coerceAtLeast(0f)
        if (abs(from) < Walk) return false
        fun lies() { play.seat?.let { play.laid = Laid(find, it.x + beside) } }
        if (life.still) lies() else life.begin(Homecoming(life, from, find, behind, beside, if (open) 1f else peeking(runs)) { lies() })
        return true
    }

    /** The pet takes the form it has reached. */
    fun grow() {
        val from = play.stage
        val to = play.look.stage
        play.stage = to
        if (from < to && !life.still) life.begin(Grows(life, from.toFloat(), to.toFloat()))
    }

    private companion object {
        const val End = 40f

        /** Between the pet and the middle of what it has found. */
        const val Apart = FindHigh / 2 + 2f

        /** Whatever is nearer to the end of the bar would hang over its round corner. */
        const val Corner = 26f

        /** Whatever is shorter is no walk. */
        const val Walk = 60f

        /** The pet has the same habits in every chat. */
        val Regular = Habits()
    }
}
