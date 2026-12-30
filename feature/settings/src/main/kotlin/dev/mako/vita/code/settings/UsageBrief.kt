package dev.mako.vita.code.settings

import dev.mako.vita.code.data.UsageStore
import dev.mako.vita.code.data.UsageAsk
import dev.mako.vita.code.data.MachineUsage
import android.content.res.Resources
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.name
import dev.mako.vita.protocol.LimitMember
import dev.mako.vita.protocol.LimitNotice
import dev.mako.vita.protocol.LimitReading
import dev.mako.vita.protocol.LimitSource
import dev.mako.vita.protocol.LimitWindow
import dev.mako.vita.protocol.limitNotices
import dev.mako.vita.protocol.usageBook
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.Serializable

/**
 * What the Usage page says first, for a place that stands for hours without the app: the widget. It keeps facts and no
 * words, so that it can be said again in another language, and says it with the functions of the page. It outlives the
 * process in a plain file, so it holds the names the page gives to accounts and never a whole address.
 */
@Serializable
data class UsageBrief(val accounts: List<Account> = emptyList(), val silent: List<Silent> = emptyList()) {
    /** When the newest of its numbers were read. */
    val readAt: Long get() = accounts.maxOfOrNull { it.readAt } ?: 0

    /** [limits] are in the order of the page: the one that ends first is on top. [computers] are those that are signed in to it. */
    @Serializable
    data class Account(override val name: String, val readAt: Long, val limits: List<Limit>, val computers: List<String> = emptyList()) : SaidAccount {
        override val tightest: Limit get() = limits.first()

        /** The line below its name. The sentence above may have told already that it is the [front] one that ends early. */
        fun note(now: Long, front: Boolean, resources: Resources): String = (if (front) null else tightest.emptyThenBack(now, resources)) ?: tightest.about(now, resources)
    }

    @Serializable
    data class Limit(val kind: String, val label: String, override val left: Int, val resetsAt: Long? = null, val minutes: Long? = null, override val runsOut: Long? = null) : SaidLimit {
        override fun resetsAt(now: Long) = resetsAt
        override fun name(resources: Resources) = LimitWindow("", kind, label).name(resources)

        /** What even use would have left by [now], in percent. */
        fun even(now: Long): Int? = LimitWindow("", kind, label, resetsAt = resetsAt?.let { Instant.ofEpochMilli(it).toString() }, windowDurationMins = minutes).evenRemainingPercent(now)

        fun tight(now: Long): Boolean = (this as SaidLimit).tight(now)
        fun said(showUsed: Boolean, resources: Resources): String = leftOf(left, showUsed, resources)
        fun note(now: Long, front: Boolean, resources: Resources): String = (if (front) null else emptyThenBack(now, resources)) ?: resetsShortly(now, resources).orEmpty()
    }

    /** An agent whose limits nobody knows, and why. What the server says in its own words is for the page, which has room for it. */
    @Serializable
    data class Silent(val name: String, val reason: LimitNotice.Reason)

    /** What still holds at [now]. A limit that was given back since is as good as unknown, and its number would be wrong. */
    fun at(now: Long): UsageBrief {
        val kept = accounts.mapNotNull { one -> one.copy(limits = one.limits.filter { it.resetsAt == null || it.resetsAt > now }).takeIf { it.limits.isNotEmpty() } }
        return UsageBrief(kept.sortedWith(compareBy({ if (it.tightest.left <= 0) 0L else it.tightest.runsOut ?: Long.MAX_VALUE }, { it.tightest.left })), silent)
    }

    /** Whoever has no number now, in a sentence each: what was given back and not read since, and what nobody could read. */
    fun missing(now: Long, resources: Resources): List<String> =
        accounts.filter { one -> one.limits.all { it.resetsAt != null && it.resetsAt <= now } }.map { resources.getString(R.string.usage_since_reset, it.name) } + silent.map { LimitNotice(it.name, it.reason).text(resources) }

    /** When something in it stops being true. */
    fun nextChange(now: Long): Long? = accounts.flatMap { it.limits }.mapNotNull { it.resetsAt }.filter { it > now }.minOrNull()

    /** The sentence about all of them, in words that stay true until [nextChange]. Null where nothing is known. */
    fun head(showUsed: Boolean, now: Long, resources: Resources): UsageHead? = if (accounts.isEmpty()) null else headOfAll(accounts, showUsed, now, resources, still = true)

    /** The least that has to be said beside [head], the longer one first, for where its line has no room. */
    fun shorter(showUsed: Boolean, resources: Resources): List<String> = accounts.first().let { first ->
        val left = leftOf(first.tightest.left, showUsed, resources)
        listOfNotNull(resources.getString(R.string.usage_join, first.name, left).takeIf { accounts.size > 1 }, left)
    }

    /** With what [before] knew of computers that have not said anything yet. They are not gone, only quiet. */
    fun with(before: UsageBrief?, quiet: Set<String>): UsageBrief {
        if (before == null || quiet.isEmpty()) return this
        val names = accounts.mapTo(HashSet()) { it.name }
        return copy(accounts = accounts + before.accounts.filter { it.name !in names && it.computers.isNotEmpty() && quiet.containsAll(it.computers) })
    }

    companion object {
        /** What [graph] knows now, worked out as for the page. */
        fun of(graph: Graph, sources: List<LimitSource>, now: Long): UsageBrief = of(sources, UsageStore.of(graph).answers.value, now, graph.limits::of)

        internal fun of(sources: List<LimitSource>, answers: Map<Pair<String, UsageAsk>, MachineUsage>, now: Long, readings: (LimitMember) -> List<LimitReading>): UsageBrief {
            val places = sources.associate { it.environmentId to it.label }
            val scene = limitScene(sources, usageBook(reports(places, answers, UsageAsk.Recent, UsageAsk.Ever)), hoursOf(places, answers), ZoneId.systemDefault(), now, readings)
            return UsageBrief(
                scene.limits.map { one ->
                    Account(
                        one.name, one.account.limits?.limits?.checkedMillis ?: 0,
                        one.limits.map { Limit(it.window.kind, it.window.label, it.left, it.resetsAt(now), it.window.members.firstOrNull()?.window?.windowDurationMins, it.runsOut) },
                        one.account.limits?.environments.orEmpty().map { it.environmentId },
                    )
                },
                // What a hub skips or lacks is no agent of the user's. The page tells it, where something can be done about it.
                limitNotices(sources).filter { it.reason != LimitNotice.Reason.Skipped && it.reason != LimitNotice.Reason.NoAccounts }.map { Silent(it.subject, if (it.reason == LimitNotice.Reason.Said) LimitNotice.Reason.Unread else it.reason) }.distinct(),
            )
        }
    }
}

/** The time numbers were read, with the day once that is not plain. */
fun readTime(at: Long, now: Long): String = if (now - at < 20 * 3_600_000L) shortly(at, at) else moment(at)
