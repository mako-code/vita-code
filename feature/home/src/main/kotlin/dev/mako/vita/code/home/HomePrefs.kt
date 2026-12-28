package dev.mako.vita.code.home

import dev.mako.vita.code.data.asksForUser
import dev.mako.vita.code.data.busy
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.pref
import dev.mako.vita.protocol.HiddenPressure
import dev.mako.vita.protocol.ThreadSection
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class HomeFilter(val environmentId: String? = null, val projectKey: String? = null, val status: StatusFilter? = null)

@Serializable
internal enum class StatusFilter(val words: Int) {
    Inbox(R.string.home_inbox),
    Unread(R.string.home_board_unread),
    @SerialName("NeedsMe") NeedsYou(R.string.home_board_waiting),
    Working(R.string.home_board_working), Failed(R.string.home_status_failed);

    /** A task that could not be sent has no status of its own, but it failed all the same. */
    val failures: Boolean get() = this == Inbox || this == Failed

    fun includes(status: ThreadStatus, woke: Boolean): Boolean = when (this) {
        Inbox -> NeedsYou.includes(status, woke) || Failed.includes(status, woke) || Unread.includes(status, woke)
        Unread -> status == ThreadStatus.Done || woke
        NeedsYou -> status.asksForUser
        Working -> status.busy
        Failed -> status == ThreadStatus.Failed || status == ThreadStatus.Limited
    }
}

/** Whether a thread holds the place the user gives it. By project they stand as they were written in. */
internal val Prefs.arranges: Boolean get() = !this[DevicePrefs.groupByProject]

/** A cached Home row without a run ID is from an older version and cannot identify the task. */
@Serializable
internal data class KeptDoing(val runId: String? = null, val said: String?, val plan: PlanProgress? = null, val pairing: String? = null)

/** So much [used] of the limit of an [account] until it begins anew at [resetsAt], as one computer said. */
@Serializable
internal data class KeptLimit(val environmentId: String, val account: String, val used: Int, val resetsAt: Long)

/** What the thread list remembers on this phone. */
internal object HomePrefs {
    val filter = pref("homeFilter", HomeFilter())
    val sections = pref<HomeSections?>("homeSections", null)
    val openShelves = pref("homeOpenShelves", emptySet<ThreadSection>())
    val toggledGroups = pref("threadListToggledGroups", emptyList<String>())
    /** Those who worked when the user last put them in order. No server knows an order for them. */
    val workingOrder = pref("workingOrder", emptyList<String>())
    val closedFolders = pref("threadListCollapsedProjectFolders", emptySet<String>())
    /** Computers that said they are often off, so their silence is no news even before they answer again. */
    val oftenAway = pref("oftenOfflineComputers", emptySet<String>())
    /** When each computer was last connected, to say since when it is silent. */
    val lastOnline = pref("computersLastOnline", emptyMap<String, Long>())
    val searches = pref("threadSearchHistory", emptyList<String>())
    /** What each computer said of itself the last time. */
    val machines = pref("knownMachines", emptyMap<String, KnownMachine>())

    /** What the agents did when somebody last looked, by thread. */
    val doing = pref("lastDoing", emptyMap<String, KeptDoing>())

    /** The limit with the least left, as a computer last said. */
    val tightLimit = pref<KeptLimit?>("tightLimit", null)
    val hiddenPressure = pref("hostPressureDismissals", emptyList<HiddenPressure>())
}
