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

/** Notifications come first. The review remembers which section opened it, even while editing. */
@Serializable
internal data class SetupPosition(
    /** Null is the Android permission step. It has its own consent controls. */
    val section: PhoneSection? = null,
    private val reviewFrom: PhoneSection? = null,
) : java.io.Serializable {
    val reviewing get() = section == PhoneSection.Review
    val editing get() = !reviewing && reviewFrom != null

    fun review() = SetupPosition(PhoneSection.Review, reviewFrom ?: section)

    fun edit(page: PhoneSection?) = copy(section = page)

    fun back(): SetupPosition? = when {
        editing -> review()
        reviewing -> SetupPosition(reviewFrom ?: Personal.last())
        section == null -> null
        else -> SetupPosition(if (section == PhoneSection.Helpers) null else Personal.getOrNull(Personal.indexOf(section) - 1) ?: PhoneSection.Helpers)
    }

    fun next(): SetupPosition = when {
        editing -> review()
        reviewing -> this
        section == null -> SetupPosition(PhoneSection.Helpers)
        else -> Personal.getOrNull(Personal.indexOf(section) + 1)?.let { SetupPosition(it) } ?: review()
    }
}

/**
 * What setup offers and never asks for. Notifications need a yes and helpers cost tokens, so only those two stand between
 * a new computer and Home.
 */
internal val Personal = listOf(PhoneSection.Appearance, PhoneSection.Style, PhoneSection.Home, PhoneSection.Chat, PhoneSection.Writing)

/** How far somebody has come with their first start. Kept, so that an app Android ended goes on where it was. */
@Serializable
enum class Step {
    @SerialName("welcome") Welcome,
    /** Looking around among the examples. */
    @SerialName("look") Look,
    @SerialName("connect") Connect,
    /** Keep the existing on-disk name for upgrades interrupted at the notification step. */
    @SerialName("notices") Setup,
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
    Setup,
    App,
}

/** Restores setup after pairing. Previously configured phones go straight to Home. */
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
            else -> FirstPage.Setup
        },
    )
        private set

    internal var setup by mutableStateOf(
        prefs[FirstPrefs.setup]?.takeIf { step == Step.Setup }
            ?: SetupPosition(if (prefs[AlertPrefs.alerts]) PhoneSection.Helpers else null),
    )
        private set

    init { go(if (page == FirstPage.Setup) Step.Setup else step) }

    internal fun show(next: SetupPosition) {
        if (page != FirstPage.Setup || setup == next) return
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
            else -> { page = FirstPage.Met; go(Step.Setup) }
        }
    }

    /** The connection animation may finish after a disconnect. Never move past pairing in that case. */
    fun met() {
        if (page == FirstPage.Met) page = FirstPage.Setup
    }

    fun done() {
        if (page != FirstPage.Setup) return
        go(Step.Done)
        prefs[FirstPrefs.setup] = null
        page = FirstPage.App
    }
}
