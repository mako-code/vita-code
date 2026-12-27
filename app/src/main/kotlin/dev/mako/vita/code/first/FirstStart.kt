package dev.mako.vita.code.first

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.pref
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** How far somebody has come with their first start. Kept, so that an app Android ended goes on where it was. */
@Serializable
enum class Step {
    @SerialName("welcome") Welcome,
    /** Looking around among the examples. */
    @SerialName("look") Look,
    @SerialName("connect") Connect,
    @SerialName("notices") Notices,
    @SerialName("done") Done,
}

object FirstPrefs {
    /** Null until the app has run once with this in it. */
    val step = pref<Step?>("firstStep", null)

    /** Whether the tour was taken or turned down. It is offered once. */
    val tourGone = pref("tourOffered", false)
}

/** What the window shows. */
enum class FirstPage {
    /** Welcome, or the page to connect a computer once somebody has been through all of this. */
    Start,
    /** The moment the first computer is there. */
    Met,
    Notices,
    App,
}

/**
 * Leads from the first start to Home. [begin] and [computers] say what is true, and [page] follows from it. Whoever has
 * a computer already sees none of it, and nobody sees any of it twice.
 */
@Stable
class FirstStart(private val prefs: Prefs, some: Boolean) {
    /** The first start is still going on. */
    val fresh: Boolean get() = step != Step.Done
    var step by mutableStateOf(prefs[FirstPrefs.step] ?: if (some) Step.Done else Step.Welcome)
        private set
    var page by mutableStateOf(
        when {
            !some -> FirstPage.Start
            step == Step.Done -> FirstPage.App
            // Ended between the moment a computer was there and the question after it.
            else -> FirstPage.Notices
        },
    )
        private set

    init { go(step) }

    private fun go(next: Step) {
        step = next
        if (prefs[FirstPrefs.step] != next) prefs[FirstPrefs.step] = next
    }

    /** Which of the pages before a computer is in front. */
    fun at(next: Step) { if (page == FirstPage.Start && fresh) go(next) }

    /** There are computers now, or none any more. */
    fun computers(some: Boolean) {
        when {
            !some -> page = FirstPage.Start
            page != FirstPage.Start -> Unit
            // Read anew, since somebody who has been through it only connects another one.
            prefs[FirstPrefs.step] == Step.Done -> { step = Step.Done; page = FirstPage.App }
            else -> { page = FirstPage.Met; go(Step.Notices) }
        }
    }

    /** The moment is over. The question is left out for whoever has answered it before. */
    fun met() {
        if (page != FirstPage.Met) return
        if (prefs[AlertPrefs.alerts]) done() else page = FirstPage.Notices
    }

    /** Asked once, whatever the answer was. */
    fun done() {
        go(Step.Done)
        page = FirstPage.App
    }
}
