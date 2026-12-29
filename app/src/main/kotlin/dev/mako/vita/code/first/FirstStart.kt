package dev.mako.vita.code.first

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.settings.PhoneSection
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A review can be reached from any step. Editing one section always leads back to that review. */
@Serializable
internal data class SetupPosition(
    val section: PhoneSection = PhoneSection.Appearance,
    private val reviewFrom: PhoneSection? = null,
) : java.io.Serializable {
    val reviewing get() = section == PhoneSection.Review
    val editing get() = !reviewing && reviewFrom != null

    fun review() = SetupPosition(PhoneSection.Review, reviewFrom ?: section)

    fun edit(page: PhoneSection) = copy(section = page)

    fun back(): SetupPosition? = when {
        editing -> review()
        reviewing -> SetupPosition(reviewFrom ?: PhoneSection.Helpers)
        else -> PhoneSection.entries.getOrNull(section.ordinal - 1)?.let { SetupPosition(it) }
    }

    fun next(): SetupPosition = when {
        editing || section == PhoneSection.Helpers -> review()
        reviewing -> this
        else -> SetupPosition(PhoneSection.entries[section.ordinal + 1])
    }
}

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

    // Persist only the first-run position. Replaying from Settings is a separate, temporary visit.
    internal val setup = pref<SetupPosition?>("firstPhoneSetup", null)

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

    internal var setup by mutableStateOf(if (fresh) prefs[FirstPrefs.setup] else null)
        private set

    init { go(step) }

    internal fun show(next: SetupPosition?) {
        if (setup == next) return
        setup = next
        prefs[FirstPrefs.setup] = next
    }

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
        show(null)
        go(Step.Done)
        page = FirstPage.App
    }
}
