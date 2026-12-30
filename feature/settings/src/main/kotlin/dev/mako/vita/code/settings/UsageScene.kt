package dev.mako.vita.code.settings

import dev.mako.vita.code.data.UsageAsk
import dev.mako.vita.code.data.MachineUsage
import dev.mako.vita.code.data.MachineTurns
import dev.mako.vita.code.data.ask
import dev.mako.vita.code.data.sessions
import android.content.res.Resources
import dev.mako.vita.code.ui.name
import dev.mako.vita.protocol.LimitAccount
import dev.mako.vita.protocol.LimitMember
import dev.mako.vita.protocol.LimitPool
import dev.mako.vita.protocol.LimitPoolWindow
import dev.mako.vita.protocol.LimitReading
import dev.mako.vita.protocol.LimitReport
import dev.mako.vita.protocol.LimitSource
import dev.mako.vita.protocol.LimitStory
import dev.mako.vita.protocol.ModelUsage
import dev.mako.vita.protocol.PlacedTurn
import dev.mako.vita.protocol.ProjectGroup
import dev.mako.vita.protocol.ProjectUse
import dev.mako.vita.protocol.Spent
import dev.mako.vita.protocol.SpentShare
import dev.mako.vita.protocol.ThreadUse
import dev.mako.vita.protocol.TokenPrices
import dev.mako.vita.protocol.TokenSlot
import dev.mako.vita.protocol.TurnFacts
import dev.mako.vita.protocol.UsageAccount
import dev.mako.vita.protocol.UsageBook
import dev.mako.vita.protocol.UsageOwner
import dev.mako.vita.protocol.UsageReport
import dev.mako.vita.protocol.UsageSpan
import dev.mako.vita.protocol.UsageStretch
import dev.mako.vita.protocol.UsageSummary
import dev.mako.vita.protocol.UsageTotals
import dev.mako.vita.protocol.before
import dev.mako.vita.protocol.collectLimitAccounts
import dev.mako.vita.protocol.collectLimitPools
import dev.mako.vita.protocol.collectQuotaSources
import dev.mako.vita.protocol.first
import dev.mako.vita.protocol.formatModelSlugName
import dev.mako.vita.protocol.inside
import dev.mako.vita.protocol.usageAccounts
import dev.mako.vita.protocol.usageBook
import dev.mako.vita.protocol.usageOwners
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What the numbers of the page count. */
enum class UsageMeasure { Tokens, Worth }

fun Spent.of(measure: UsageMeasure): Double = if (measure == UsageMeasure.Tokens) tokens.toDouble() else cost

/** When nothing will be left at this pace, if that is before the reset. Minutes before it are no difference to anybody: it lasts. */
internal val LimitStory.runsOut: Long? get() = forecast?.runsOut?.takeIf { until - it > (until - from) / 50 }

/** One limit of one account, and where it is going. A [short] one is a matter of hours. */
class UsageLimit(val key: String, val window: LimitPoolWindow, val story: LimitStory?, val short: Boolean) : SaidLimit {
    override val left: Int get() = window.remainingPercent
    fun reset(now: Long) = window.resets.firstOrNull { it.at > now } ?: window.resets.lastOrNull()

    override val runsOut: Long? get() = story?.runsOut
    override fun resetsAt(now: Long) = reset(now)?.at
    override fun name(resources: Resources) = window.name(resources)
}

/** Keep the pool's order for comparing [windows] across accounts. Only the forecast and widget need urgency order. */
class AccountLimits(val account: UsageAccount, val windows: List<UsageLimit>, now: Long) : SaidAccount {
    val limits = windows.sortedWith(compareBy({ if (it.left <= 0) 0L else it.runsOut ?: Long.MAX_VALUE }, { it.left }, { it.reset(now)?.at ?: Long.MAX_VALUE }))
    override val name: String get() = account.name
    override val tightest: UsageLimit get() = limits.first()
}

/** The limits of every account, those that end first on top. */
class LimitScene(val accounts: List<UsageAccount>, val limits: List<AccountLimits>, /** Agents with several accounts, taken together. */ val pools: List<LimitPool>, val book: UsageBook)

/** Everything the page says about what was used in one period. */
class UseScene(
    val stretch: UsageStretch, val book: UsageBook, val totals: UsageTotals, val before: SpentShare?,
    val owners: List<Pair<UsageOwner, Spent>>, val models: List<ModelUsage>,
    /** How much of it went when. */
    val bars: List<Spent>,
    val facts: TurnFacts, val projects: List<ProjectUse>, val busiest: Int?, val active: Int, /** Null while not every computer has said. */ val sessions: Long?,
) {
    val threads: List<ThreadUse> get() = facts.threads

    /** What no thread on the list accounts for. */
    val elsewhere: Spent get() = facts.threads.fold(Spent()) { sum, it -> sum + it.spent }.let { Spent((totals.spent.cost - it.cost).coerceAtLeast(0.0), (totals.spent.tokens - it.tokens).coerceAtLeast(0)) }
}

fun reports(machines: List<Machine>, answers: Map<Pair<String, UsageAsk>, MachineUsage>, vararg asks: UsageAsk): List<UsageReport> = reports(machines.associate { it.id to it.label }, answers, *asks)

/** The same for computers by their id and name. */
internal fun reports(places: Map<String, String>, answers: Map<Pair<String, UsageAsk>, MachineUsage>, vararg asks: UsageAsk): List<UsageReport> = places.mapNotNull { (id, label) ->
    val summary = asks.firstNotNullOfOrNull { answers[id to it]?.summary } ?: return@mapNotNull null
    UsageReport(id, label, summary)
}

/** Today and yesterday by the hour, since a limit of a few hours may have begun before midnight. */
internal fun hoursOf(places: Map<String, String>, answers: Map<Pair<String, UsageAsk>, MachineUsage>): UsageBook {
    val today = usageBook(reports(places, answers, UsageAsk.Today))
    val before = usageBook(reports(places, answers, UsageAsk.Yesterday))
    return UsageBook(before.entries + today.entries, before.folders + today.folders)
}

/** The sessions of [span], once every computer whose use is shown has counted them. */
fun sessionBook(machines: List<Machine>, answers: Map<Pair<String, UsageAsk>, MachineUsage>, span: UsageSpan): UsageBook? {
    val used = machines.filter { answers[it.id to span.ask]?.summary != null }
    return if (used.isEmpty() || used.any { answers[it.id to span.sessions]?.summary == null }) null else usageBook(reports(used, answers, span.sessions))
}

/** [hours] and [days] tell when the drops of a limit happened. */
fun limitScene(sources: List<LimitSource>, days: UsageBook, hours: UsageBook, zone: ZoneId, now: Long, readings: (LimitMember) -> List<LimitReading>): LimitScene {
    val accounts = usageAccounts(sources, days)
    val quotas = collectQuotaSources(sources).flatMap { source ->
        source.accounts.map { account ->
            val checked = Instant.ofEpochMilli(source.checkedAt).toString()
            UsageAccount("quota:${source.key}:${account.id}", "", account.label, LimitAccount(source.key + account.id, "", account.label, null, null, null, emptyList(), null, null, LimitReport(checked, account.windows)))
        }
    }
    val limits = (accounts + quotas).mapNotNull { account ->
        val pool = collectLimitPools(listOf(account.limits ?: return@mapNotNull null), now).firstOrNull() ?: return@mapNotNull null
        val windows = pool.shown.map { window ->
            val length = window.members.maxOf { it.window.windowDurationMins ?: if (it.window.kind == "session") 300 else 10_080 }
            val short = length <= 1_440
            val book = if (short) hours else days
            UsageLimit("${window.id}:${window.label}", window, LimitStory.of(window, now, readings, book.slots(account.folders, zone)), short)
        }
        if (windows.isEmpty()) null else AccountLimits(account, windows, now)
    }.sortedWith(compareBy({ if (it.tightest.left <= 0) 0L else it.tightest.runsOut ?: Long.MAX_VALUE }, { it.tightest.left }, { it.account.name }))
    return LimitScene(accounts + quotas, limits, collectLimitPools(collectLimitAccounts(sources), now).filter { it.accounts.size > 1 && it.shown.isNotEmpty() }, days)
}

private fun UsageBook.slots(folders: Set<String>, zone: ZoneId): List<TokenSlot> = entries.filter { it.folder in folders }.groupBy { it.slot }.mapNotNull { (slot, all) ->
    val hour = runCatching { Instant.parse(slot).toEpochMilli() }.getOrNull()
    val from = hour ?: runCatching { LocalDate.parse(slot).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull() ?: return@mapNotNull null
    val to = if (hour != null) hour + 3_600_000 else LocalDate.parse(slot).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    TokenSlot(from, to, all.sumOf { it.spent.tokens })
}.sortedBy { it.from }

/**
 * Cuts one period out of what the computers told. [wide] is the longest stretch of days there is: prices and accounts
 * come from it, so they stay the same when the period changes. [today] and [yesterday] are by the hour.
 */
fun useScene(
    span: UsageSpan, account: UsageAccount?, measure: UsageMeasure, accounts: List<UsageAccount>, wide: UsageBook, today: UsageBook, yesterday: UsageBook,
    turns: Map<String, MachineTurns>, groups: List<ProjectGroup>, now: Instant, zone: ZoneId, sessions: UsageBook? = null,
): UseScene {
    fun UsageBook.mine() = if (account == null) this else only({ true }) { it.key in account.folders }
    val days = wide.mine()
    val stretch = UsageStretch.of(span, now, zone, days.first)
    val book = (if (stretch.hourly) today.mine() else days).only({ it.slot in stretch.keys })
    val totals = book.totals
    val prices = TokenPrices.of(wide.entries)

    val owners = usageOwners(accounts, days)
    val bySlot = book.entries.groupBy { it.slot }
    val bars = stretch.slots.map { slot -> slot.keys.flatMap { bySlot[it].orEmpty() }.fold(Spent()) { sum, it -> sum + it.spent } }

    val until = now.toEpochMilli()
    val placed = turns.flatMap { (machine, read) ->
        read.threads.flatMap { (id, thread) ->
            thread.turns.filter { it.inside(stretch.from, until) > 0 && (account == null || (machine to it.instanceId) in account.logins) }.map { turn ->
                val model = turn.model?.let { if (it in prices) it else it.substringBefore('[') }
                PlacedTurn(machine, thread.root, thread.projectId, turn.copy(model = model), turn.tokens?.let { tokens -> prices[model]?.worth(tokens) }, thread.helps(id), turn.inside(stretch.from, until), turn.startedAt >= stretch.from)
            }
        }
    }
    val facts = TurnFacts.of(placed).let { it.copy(threads = it.threads.sortedByDescending { thread -> thread.spent.of(measure) }) }
    val groupOf = groups.flatMap { group -> group.members.map { (it.environmentId to it.project.id) to group.key } }.toMap()
    val projects = facts.threads.groupBy { groupOf[it.environmentId to it.projectId].orEmpty() }
        .map { (key, all) -> ProjectUse(key, all.fold(Spent()) { sum, it -> sum + it.spent }, all.size) }.sortedByDescending { it.spent.of(measure) }

    val sums = bars.map { it.of(measure) }
    return UseScene(
        stretch, book, totals, if (stretch.hourly) yesterday.mine().before(stretch) else days.before(stretch),
        owners.map { owner -> owner to book.entries.filter { it.folder in owner.folders }.fold(Spent()) { sum, it -> sum + it.spent } }.filter { it.second.tokens > 0 || it.second.cost > 0 }.sortedByDescending { it.second.of(measure) },
        totals.models.sortedWith(compareByDescending<ModelUsage> { it.spent.of(measure) }.thenByDescending { it.spent.tokens }),
        bars, facts, projects, sums.indices.maxByOrNull { sums[it] }?.takeIf { sums[it] > 0 }, sums.count { it > 0 }, sessions?.mine()?.totals?.sessions,
    )
}

/** One account has its name. Several that nobody can tell apart have the agent's. */
val UsageOwner.title: String get() = accounts.singleOrNull()?.name ?: dev.mako.vita.protocol.providerName(driver)

/** The names agents give their models, by what they are called in a log. */
fun modelNames(machines: List<Machine>): Map<String, String> = machines.flatMap { machine -> machine.config?.providers.orEmpty().flatMap { it.models } }.filter { it.name != it.slug }.associate { it.slug to it.name }

/** Its name as in the card of models. One that no computer names is its id in words. A log may add the day a model is from. */
fun Map<String, String>.model(slug: String): String = get(slug) ?: slug.replace(ModelDay, "").let { get(it) ?: formatModelSlugName(it) }

private val ModelDay = Regex("-20\\d{6}$")

/** When the numbers of [summary] were true. */
val UsageSummary.at: Long? get() = runCatching { Instant.parse(readAt).toEpochMilli() }.getOrNull()
