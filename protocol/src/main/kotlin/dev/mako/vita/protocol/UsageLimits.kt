package dev.mako.vita.protocol

import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/** One allowance of an account, such as its five hours or its week. */
@Serializable
data class LimitWindow(
    val id: String,
    /** session, weekly, monthly or other. */
    val kind: String = "other",
    val label: String = id,
    val usedPercent: Double = 0.0,
    val resetsAt: String? = null,
    val windowDurationMins: Long? = null,
    /** The models and the backends it counts for. Null when it counts for all. */
    val modelIds: List<String>? = null,
    val providerIds: List<String>? = null,
) {
    val resetMillis: Long? get() = millis(resetsAt)
    val remainingPercent: Int get() = (100 - usedPercent.coerceIn(0.0, 100.0)).roundToInt()

    /** How much of the window's time has passed, from 0 to 1. */
    fun elapsed(now: Long): Double? {
        val resets = resetMillis ?: return null
        val length = (windowDurationMins ?: return null) * 60_000.0
        return if (length <= 0) null else ((length - (resets - now)) / length).coerceIn(0.0, 1.0)
    }

    /** What would remain now if the allowance were spent evenly. */
    fun evenRemainingPercent(now: Long): Int? = elapsed(now)?.let { ((1 - it) * 100).roundToInt() }

    fun pace(now: Long): LimitPace? = elapsed(now)?.let { paceOf(usedPercent, it) }
}

@Serializable
data class ResetCreditOption(val creditId: String, val label: String, val description: String, val availableCount: Int = 0, val expiresAt: String? = null)

/** Resets an account has saved up and can spend early. */
@Serializable
data class ResetCredits(val availableCount: Int = 0, val nextExpiresAt: String? = null, val nextCreditId: String? = null, val options: List<ResetCreditOption>? = null)

@Serializable
data class LimitReport(
    val checkedAt: String = "",
    val windows: List<LimitWindow> = emptyList(),
    val zeroSpendCap: Boolean = false,
    val credentialFingerprint: String? = null,
    val resetCredits: ResetCredits? = null,
    val externalUsage: ExternalUsage? = null,
    val needsUsageAccess: Boolean = false,
    val unavailable: Unavailable? = null,
) {
    @Serializable
    data class ExternalUsage(val label: String, val url: String)

    @Serializable
    data class Unavailable(val reason: String = "probeFailed", val message: String? = null)

    val checkedMillis: Long get() = millis(checkedAt) ?: 0

    /** Whether there is anything to show. After a failed read the last windows are kept but not shown as current. */
    val readable: Boolean get() = unavailable?.reason != "unsupported" && unavailable?.reason != "probeFailed" && windows.isNotEmpty()
}

enum class LimitPace { Ahead, On, Under }

private fun paceOf(used: Double, elapsed: Double): LimitPace = when {
    used - elapsed * 100 > 5 -> LimitPace.Ahead
    used - elapsed * 100 < -5 -> LimitPace.Under
    else -> LimitPace.On
}

private fun millis(iso: String?): Long? = iso?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

/** One computer, and what its accounts are read from. Null until it has said. */
data class LimitSource(val environmentId: String, val label: String, val facts: LimitFacts?)

data class LimitEnvironment(val environmentId: String, val label: String)

/** One subscription, however many computers are signed in to it. */
data class LimitAccount(
    val key: String,
    val driver: String,
    val displayName: String?,
    val email: String?,
    val plan: String?,
    val accentColor: String?,
    val environments: List<LimitEnvironment>,
    /** The hub that reported it, when no computer is signed in itself. */
    val sourceLabel: String?,
    /** Where and with what input a saved reset is spent. */
    val redeem: Redeem?,
    val limits: LimitReport,
) {
    data class Redeem(val environmentId: String, val input: Map<String, String>)

    val name: String get() = displayName ?: email ?: providerName(driver)
}

/** An account's part in a pooled window. [refillPercent] is what its reset gives back, [share] how much of the pool it is. */
data class LimitMember(val account: LimitAccount, val window: LimitWindow, val refillPercent: Double, val share: Double = 1.0)

data class LimitReset(val member: LimitMember, val at: Long, /** Of the whole pool. */ val restoresPercent: Int)

/** The same allowance of all accounts of one agent, added up. */
data class LimitPoolWindow(
    val id: String,
    val kind: String,
    val label: String,
    val members: List<LimitMember>,
    val remainingPercent: Int,
    val pace: LimitPace?,
    val evenRemainingPercent: Int?,
    val resets: List<LimitReset>,
) {
    fun member(account: LimitAccount): LimitMember? = members.find { it.account.key == account.key }
}

data class LimitPool(val driver: String, val accounts: List<LimitAccount>, val windows: List<LimitPoolWindow>) {
    /** The windows worth showing. A total that only repeats its parts is left out. */
    val shown: List<LimitPoolWindow>
        get() {
            if (driver != "cursor") return windows
            val ids = windows.map { it.id }
            val hideTotal = ("autoPercentUsed" in ids && "apiPercentUsed" in ids) || repeatsTotal
            return windows.filter { !hideTotal || it.id != "totalPercentUsed" }.sortedBy { CursorWindows.indexOf(it.id).let { rank -> if (rank < 0) CursorWindows.size else rank } }
        }

    private val repeatsTotal: Boolean
        get() {
            if (windows.size != 2) return false
            val total = windows.find { it.id == "totalPercentUsed" } ?: return false
            val auto = windows.find { it.id == "autoPercentUsed" } ?: return false
            return total.members.size == auto.members.size && total.members.all { member ->
                member.account.limits.windows.any { it.id == auto.id && it.kind == auto.kind && it.usedPercent == member.window.usedPercent && it.resetsAt == member.window.resetsAt }
            }
        }
}

private val CursorWindows = listOf("totalPercentUsed", "autoPercentUsed", "apiPercentUsed")

/** A link to a provider's own usage page, for plans that publish no numbers. */
data class ExternalUsageLink(val driver: String, val label: String, val url: String, val message: String?, val accounts: List<String>)

/** A quota source set up by hand, with its own accounts and windows. */
data class QuotaSource(val key: String, val label: String, val checkedAt: Long, val error: String?, val accounts: List<QuotaAccount>)

@Serializable
data class QuotaAccount(val id: String, val label: String = id, val windows: List<LimitWindow> = emptyList())

private val ServerProvider.offersLimits: Boolean get() = enabled && installed && available && limits != null

private fun LimitSource.logins(): List<ServerProvider> = facts?.providers.orEmpty()

private fun LimitSource.hubs(): List<LimitHub> = facts?.hubs.orEmpty()

/** Tells whether two reports are about one account. An address in several workspaces is several accounts. */
private class Identity(sources: List<LimitSource>) {
    private val workspaces = HashMap<String, MutableSet<String>>()

    init {
        for (source in sources) {
            source.logins().filter { it.enabled }.forEach { note(it.driver, it.auth.email, it.auth.workspaceId, it.limits) }
            source.hubs().forEach { hub -> hub.accounts.forEach { note(it.driver, it.email, it.workspaceId, it.limits) } }
        }
    }

    private fun base(driver: String, email: String?, limits: LimitReport?): String? =
        email?.trim()?.lowercase()?.ifEmpty { null }?.let { "$driver:$it" } ?: limits?.credentialFingerprint?.let { "$driver:credential:$it" }

    private fun note(driver: String, email: String?, workspace: String?, limits: LimitReport?) {
        if (workspace != null) base(driver, email, limits)?.let { workspaces.getOrPut(it, ::HashSet) += workspace }
    }

    fun of(driver: String, email: String?, workspace: String?, limits: LimitReport?): String? {
        val key = base(driver, email, limits) ?: return null
        if (workspace != null) return "$key:$workspace"
        val known = workspaces[key] ?: return key
        // Without a workspace of its own, a report cannot be told apart from two others.
        return known.singleOrNull()?.let { "$key:$it" }
    }

    fun of(login: ServerProvider) = of(login.driver, login.auth.email, login.auth.workspaceId, login.limits)
    fun of(account: HubAccount) = of(account.driver, account.email, account.workspaceId, account.limits)
}

private val hubHost = Regex("""^https?://(\[[\da-f:.]+]|[^:/?#@]+)(?::\d+)?(?:/|$)""")
private val mappedLoopback = Regex("^::ffff:(127\\.|7f[\\da-f]{2}:)")

/** A hub's own name is only known on its computer. A public address names the same hub everywhere. */
private fun hubIdentity(environmentId: String, hub: LimitHub): String {
    val host = hub.endpoint?.let { hubHost.find(it)?.groupValues?.get(1) }
    val bare = host?.trim('[', ']')?.trimEnd('.')?.lowercase()
    val local = bare == null || Hosts.isLoopback(bare) || bare.endsWith(".localhost") || bare == "0.0.0.0" || bare == "::" ||
        mappedLoopback.containsMatchIn(bare)
    return if (hub.endpoint != null && !local) hub.endpoint else "$environmentId:${hub.id}"
}

private val jsonEnding = Regex("\\.json$", RegexOption.IGNORE_CASE)

private fun hubAccountName(account: HubAccount) = account.id.replace(jsonEnding, "")

/** Every subscription on every computer, each once, as its freshest report has it. */
fun collectLimitAccounts(sources: List<LimitSource>): List<LimitAccount> = collectSpent(sources).accounts

/** A sign-in on a computer, or a hub there, by its id. */
internal data class Spender(val environmentId: String, val id: String, val hub: Boolean = false)

/** The subscriptions, and the keys of those that each sign-in and each hub spends. */
internal class SpentAccounts(val accounts: List<LimitAccount>, val by: Map<Spender, Set<String>>)

internal fun collectSpent(sources: List<LimitSource>): SpentAccounts {
    val identity = Identity(sources)
    val reports = LinkedHashMap<String, MutableList<LimitAccount>>()
    val spends = HashMap<Spender, MutableSet<String>>()
    for (source in sources) {
        for (login in source.logins()) {
            val limits = login.limits?.takeIf { login.offersLimits && it.readable } ?: continue
            val own = "${source.environmentId}:${login.instanceId}"
            val one = identity.of(login) ?: own
            spends.getOrPut(Spender(source.environmentId, login.instanceId), ::LinkedHashSet) += one
            reports.getOrPut(one, ::ArrayList) += LimitAccount(
                own, login.driver, login.displayName?.trim()?.ifEmpty { null }, login.auth.email, login.auth.label,
                login.accentColor, listOf(LimitEnvironment(source.environmentId, source.label)), null,
                LimitAccount.Redeem(source.environmentId, mapOf("instanceId" to login.instanceId)), limits,
            )
        }
    }
    for (source in sources) {
        for (hub in source.hubs()) {
            for (account in hub.accounts) {
                if (!account.limits.readable) continue
                val known = identity.of(account)
                val suffix = account.id + account.workspaceId?.let { ":$it" }.orEmpty()
                val credit = account.limits.resetCredits?.nextCreditId
                val one = known ?: "${hubIdentity(source.environmentId, hub)}:$suffix"
                spends.getOrPut(Spender(source.environmentId, hub.id, hub = true), ::LinkedHashSet) += one
                reports.getOrPut(one, ::ArrayList) += LimitAccount(
                    "${if (known != null) "${source.environmentId}:${hub.id}" else hubIdentity(source.environmentId, hub)}:$suffix",
                    account.driver, if (account.email != null) null else hubAccountName(account), account.email, account.plan, null, emptyList(),
                    if (sources.size > 1) "${source.label} · ${hub.label}" else hub.label,
                    credit?.let { LimitAccount.Redeem(source.environmentId, mapOf("sourceId" to hub.id, "accountId" to account.id, "creditId" to it)) },
                    account.limits,
                )
            }
        }
    }
    val merged = reports.mapValues { (_, same) -> merge(same) }
    return SpentAccounts(merged.values.toList(), spends.mapValues { (_, keys) -> keys.mapTo(LinkedHashSet()) { merged.getValue(it).key } })
}

private fun merge(reports: List<LimitAccount>): LimitAccount {
    val first = reports.first()
    if (reports.size == 1) return first
    // The first of equally fresh reports wins, so the answer does not flicker.
    fun freshest(some: List<LimitAccount>) = some.maxByOrNull { it.limits.checkedMillis }
    val winner = freshest(reports)!!
    val credit = freshest(reports.filter { it.limits.resetCredits != null })
    // Spending through the hub also ends the pause the hub put on the account.
    val hub = freshest(reports.filter { it.redeem != null && "sourceId" in it.redeem.input })
    val environments = reports.flatMap { it.environments }.distinctBy { it.environmentId }
    fun generic(name: String?) = name.equals(providerName(first.driver), ignoreCase = true)
    val name = reports.firstOrNull { it.displayName != null && !generic(it.displayName) }?.displayName ?: reports.firstNotNullOfOrNull { it.displayName }
    val hubEmail = reports.any { it.environments.isEmpty() && it.email != null }
    return first.copy(
        displayName = if (hubEmail && generic(name)) null else name,
        email = reports.firstNotNullOfOrNull { it.email },
        plan = freshest(reports.filter { it.plan != null })?.plan,
        accentColor = reports.firstNotNullOfOrNull { it.accentColor },
        environments = environments,
        sourceLabel = if (environments.isEmpty()) reports.firstNotNullOfOrNull { it.sourceLabel } else null,
        redeem = if (hub != null) hub.redeem else if (credit != null) credit.redeem else winner.redeem ?: reports.firstNotNullOfOrNull { it.redeem },
        limits = winner.limits.copy(resetCredits = credit?.limits?.resetCredits),
    )
}

/** Names of accounts a hub could not read and nothing else reports. */
fun unreadLimitAccounts(sources: List<LimitSource>): List<String> {
    val identity = Identity(sources)
    fun key(source: LimitSource, hub: LimitHub, account: HubAccount) = identity.of(account) ?: "${hubIdentity(source.environmentId, hub)}:${account.id}:${account.workspaceId}"
    val seen = HashSet<String>()
    for (source in sources) {
        source.logins().filter { it.offersLimits && it.limits?.readable == true }.forEach { seen += identity.of(it) ?: "${source.environmentId}:${it.instanceId}" }
        source.hubs().forEach { hub -> hub.accounts.filter { it.limits.readable }.forEach { seen += key(source, hub, it) } }
    }
    return sources.flatMap { source ->
        source.hubs().flatMap { hub ->
            hub.accounts.filter { it.limits.unavailable?.reason == "probeFailed" && seen.add(key(source, hub, it)) }.map { it.email ?: hubAccountName(it) }
        }
    }
}

fun collectQuotaSources(sources: List<LimitSource>): List<QuotaSource> = sources
    .flatMap { source -> source.hubs().filter { it.kind == "http" && it.quotas.isNotEmpty() }.map { Triple(hubIdentity(source.environmentId, it), source.label, it) } }
    .groupBy { it.first }
    .map { (key, same) ->
        val hub = same.maxBy { millis(it.third.checkedAt) ?: 0 }.third
        val owner = same.map { it.second }.distinct().singleOrNull()
        QuotaSource(key, if (sources.size > 1 && owner != null) "$owner · ${hub.label}" else hub.label, millis(hub.checkedAt) ?: 0, hub.error, hub.quotas)
    }

fun collectUsageLinks(sources: List<LimitSource>): List<ExternalUsageLink> {
    val links = LinkedHashMap<Pair<String, String>, ExternalUsageLink>()
    for (source in sources) {
        for (login in source.logins()) {
            val external = login.limits?.externalUsage?.takeIf { login.offersLimits && login.signedIn } ?: continue
            val key = login.driver to external.url
            val account = "${login.displayName ?: login.instanceId} · ${source.label}"
            val before = links[key]
            links[key] = ExternalUsageLink(
                login.driver, external.label, external.url, before?.message ?: login.limits.unavailable?.message, (before?.accounts.orEmpty() + account).distinct(),
            )
        }
    }
    return links.values.toList()
}

/** Why [subject], an agent or a hub, shows no numbers. [detail] is what the server says, or the names it skipped. */
data class LimitNotice(val subject: String, val reason: Reason, val detail: String? = null) {
    enum class Reason { Said, NeedsAccess, Unread, NoLimits, NoAccounts, Skipped }
}

/** Agents and hubs without numbers, with the computer they are on when there are several. */
fun limitNotices(sources: List<LimitSource>): List<LimitNotice> = sources.flatMap { source ->
    fun named(subject: String) = if (sources.size > 1) "${source.label} · $subject" else subject
    source.logins().filter { it.offersLimits }.mapNotNull { login ->
        val limits = login.limits!!
        val said = limits.unavailable?.message
        val name = named(login.displayName?.trim()?.ifEmpty { null } ?: providerName(login.driver))
        when {
            limits.needsUsageAccess -> LimitNotice(name, LimitNotice.Reason.NeedsAccess)
            // An account without limits is no problem, and what a link explains stands with the link.
            limits.unavailable?.reason == "unsupported" -> if (said == null || limits.externalUsage != null) null else LimitNotice(name, LimitNotice.Reason.Said, said)
            limits.unavailable != null -> LimitNotice(name, if (said == null) LimitNotice.Reason.Unread else LimitNotice.Reason.Said, said)
            limits.windows.isEmpty() -> LimitNotice(name, LimitNotice.Reason.NoLimits)
            else -> null
        }
    } + source.hubs().mapNotNull { hub ->
        val name = named(hub.label)
        when {
            hub.error != null -> LimitNotice(name, LimitNotice.Reason.Said, hub.error)
            hub.accounts.isEmpty() && hub.unread.isNotEmpty() -> LimitNotice(name, LimitNotice.Reason.Skipped, hub.unread.joinToString())
            (if (hub.kind == "http") hub.quotas else hub.accounts).isEmpty() -> LimitNotice(name, LimitNotice.Reason.NoAccounts)
            else -> null
        }
    }
}.distinct()

fun collectLimitPools(accounts: List<LimitAccount>, now: Long): List<LimitPool> = accounts.groupBy { it.driver }.map { (driver, members) ->
    val lead = members.flatMap { it.limits.windows }.sortedWith(windowOrder(driver)).firstOrNull()
    fun reset(account: LimitAccount): Long {
        val window = account.limits.windows.find { lead != null && poolKey(driver, it) == poolKey(driver, lead) } ?: return Long.MAX_VALUE
        return member(account, window).window.resetMillis ?: Long.MAX_VALUE
    }
    val sorted = members.sortedWith(compareBy<LimitAccount>({ reset(it) }, { (it.displayName ?: it.email ?: it.key).lowercase() }, { it.key }))
    LimitPool(driver, sorted, poolWindows(driver, sorted, now))
}

private fun poolWindows(driver: String, accounts: List<LimitAccount>, now: Long): List<LimitPoolWindow> {
    val byKey = LinkedHashMap<String, MutableList<LimitMember>>()
    for (account in accounts) {
        for (reported in account.limits.windows) {
            val pooled = poolKey(driver, reported)
            val taken = byKey[pooled]?.any { it.account === account } == true
            byKey.getOrPut(if (taken) "${reported.kind}:${reported.id}" else pooled, ::ArrayList) += member(account, reported)
        }
    }
    return byKey.map { (key, members) ->
        val first = members.first().window
        val capacities = members.map { capacity(it.account, first.kind) }
        // One unknown plan makes the accounts impossible to compare, so each counts the same.
        val weights = if (capacities.any { it == null }) members.map { 1 } else capacities.map { it!! }
        val total = weights.sum().toDouble()
        // Summed by value, so the order of the resets cannot change the rounding.
        val used = exactSum(members.indices.map { members[it].window.usedPercent * weights[it] }.sorted()) / total
        val timed = members.indices.mapNotNull { index -> members[index].window.elapsed(now)?.let { Triple(members[index].window.usedPercent, it, weights[index]) } }
        val timedWeight = timed.sumOf { it.third }.toDouble()
        val elapsed = if (timed.isEmpty()) null else timed.sumOf { it.second * it.third } / timedWeight
        LimitPoolWindow(
            id = if (driver == "codex") key else first.id, kind = first.kind, label = first.label, members = members.mapIndexed { index, it -> it.copy(share = weights[index] / total) },
            remainingPercent = (100 - used.coerceIn(0.0, 100.0)).roundToInt(),
            pace = elapsed?.let { paceOf(timed.sumOf { one -> one.first * one.third } / timedWeight, it) },
            evenRemainingPercent = elapsed?.let { ((1 - it) * 100).roundToInt() },
            resets = members.indices.mapNotNull { index ->
                members[index].window.resetMillis?.let { LimitReset(members[index], it, (members[index].refillPercent * weights[index] / total).roundToInt()) }
            }.sortedBy { it.at },
        )
    }.sortedWith { a, b -> windowOrder(driver).compare(LimitWindow(a.id, a.kind, a.label), LimitWindow(b.id, b.kind, b.label)) }
}

/**
 * What an account can give to a pooled window. A session is no use while the week behind it is spent,
 * so it counts as empty until both have opened again.
 */
private fun member(account: LimitAccount, reported: LimitWindow): LimitMember {
    val spentWeek = if (reported.kind != "session") null else account.limits.windows.find { window ->
        window.usedPercent >= 100 && when (account.driver) {
            "claudeAgent" -> window.id == "seven_day"
            "codex" -> window.kind == "weekly"
            else -> false
        }
    }
    if (spentWeek == null) return LimitMember(account, reported, reported.usedPercent)
    val week = spentWeek.resetMillis
    val session = reported.resetMillis
    var resetsAt: String? = null
    var refill = 0.0
    // Also when that has passed: what blocks the session must not outlast the week itself.
    if (week != null) {
        when {
            // A session that has not begun, or is over by then, is whole once the week opens.
            session == null || session <= week -> { resetsAt = spentWeek.resetsAt; refill = 100.0 }
            reported.usedPercent >= 100 -> { resetsAt = reported.resetsAt; refill = 100.0 }
            else -> { resetsAt = spentWeek.resetsAt; refill = 100 - reported.usedPercent.coerceIn(0.0, 100.0) }
        }
    }
    // It is blocked, not spent, so it has no pace.
    return LimitMember(account, reported.copy(usedPercent = 100.0, resetsAt = resetsAt, windowDurationMins = null), refill)
}

private const val ScopedWeek = "seven_day_"

private val notInWindowNames = Regex("[^a-z0-9]+")

/** Claude gives some models a weekly allowance of their own, which ends no other model. */
internal fun limitsModel(window: String, model: String): Boolean =
    !window.startsWith(ScopedWeek) || window.removePrefix(ScopedWeek) in model.lowercase().replace(notInWindowNames, "_")

/** What the accounts behind [hubs] have left together for [model]. */
internal fun hubLeft(hubs: List<LimitHub>, driver: String, model: String, now: Long): UsageLeft? {
    if (hubs.isEmpty()) return null
    val serves = hubRoutes(hubs, driver, model)
    fun LimitWindow.over() = resetMillis?.let { it <= now } == true
    // What was given back since the hub was read is whole again, and a week that is over blocks no session.
    fun HubAccount.current() = copy(limits = limits.copy(windows = limits.windows.map { if (it.over()) it.copy(usedPercent = 0.0) else it }))
    val accounts = collectLimitAccounts(listOf(LimitSource("", "", LimitFacts(hubs = hubs.map { hub -> hub.copy(accounts = hub.accounts.filter(serves).map { it.current() }) }))))
    val windows = collectLimitPools(accounts, now).flatMap { it.shown }
    // Claude's monthly spend only caps extra use while the accounts have plan limits.
    val plan = windows.any { it.id == "five_hour" || it.id == "seven_day" }
    // Where that is all there is, nobody knows what was used since.
    val least = windows.filter { limitsModel(it.id, model) && !(plan && it.id == "monthly_spend") && !it.members.all { one -> one.window.over() } }.minByOrNull { it.remainingPercent } ?: return null
    // Several accounts start anew at different times, so there is no one time to name.
    return UsageLeft(least.remainingPercent / 100f, least.members.singleOrNull()?.window?.resetsAt)
}

private val longContext = Regex("\\[1m]$", RegexOption.IGNORE_CASE)
private val thinking = Regex("\\([^)]*\\)$")

/** Which accounts serve [model]: those that list it, else every one of the agent. */
private fun hubRoutes(hubs: List<LimitHub>, driver: String, model: String): (HubAccount) -> Boolean {
    val all = hubs.flatMap { it.accounts }
    // Neither the suffix for a long context nor the one for thinking is part of the name a hub knows.
    val full = model.replace(longContext, "")
    val base = full.replace(thinking, "")
    val slug = if (all.any { base in it.models.orEmpty() }) base else full
    val serving = all.filter { slug in it.models.orEmpty() }.mapTo(HashSet()) { it.driver }
    // Names such as "opus" are listed by no hub.
    if (serving.isEmpty()) return { it.driver == driver && it.models?.isEmpty() != true }
    return { account -> account.models?.let { slug in it } ?: (account.driver in serving || account.driver == driver) }
}

/** Codex names its windows by slot. Its credit cap is a separate allowance. */
private fun poolKey(driver: String, window: LimitWindow) = if (driver == "codex" && window.id != "individual") window.kind else "${window.kind}:${window.id}"

private fun capacity(account: LimitAccount, kind: String): Int? = when {
    account.driver == "codex" && (kind == "session" || kind == "weekly") -> when (account.plan) {
        "ChatGPT Plus Subscription" -> 1
        "ChatGPT Pro 100 Subscription" -> 5
        "ChatGPT Pro 200 Subscription" -> 20
        else -> null
    }
    // The published multiples are about the session only.
    account.driver == "claudeAgent" && kind == "session" -> when (account.plan) { "Pro" -> 1; "Max" -> 5; "Ultra" -> 20; else -> null }
    else -> null
}

private fun exactSum(values: List<Double>): Double {
    var sum = 0.0
    var lost = 0.0
    for (value in values) {
        val next = sum + value
        lost += if (abs(sum) >= abs(value)) sum - next + value else value - next + sum
        sum = next
    }
    return sum + lost
}

private val Kinds = listOf("session", "weekly", "monthly", "other")

private fun windowOrder(driver: String): Comparator<LimitWindow> {
    val byKind = compareBy<LimitWindow> { Kinds.indexOf(it.kind).let { rank -> if (rank < 0) Kinds.size else rank } }
    return if (driver == "antigravity") compareBy<LimitWindow>({ family(it).first }, { family(it).second }).then(byKind).thenBy { it.id } else byKind
}

private val windowGroup = Regex("^(.+?)(?: · .+| session| weekly)$")
private val windowPrefix = Regex("^(.+)-[^-]+$")

/** Antigravity meters Gemini apart from Claude and GPT. Its windows go together by that. */
private fun family(window: LimitWindow): Pair<Int, String> {
    val label = window.label.trim().lowercase()
    val group = windowGroup.find(label)?.groupValues?.get(1)?.trim()
    val prefix = windowPrefix.find(window.id)?.groupValues?.get(1)?.lowercase()
    return when {
        prefix == "gemini" || prefix?.startsWith("gemini-") == true || label == "session" || label == "weekly" || label.startsWith("gemini ") || group?.startsWith("gemini") == true ->
            0 to (prefix ?: "gemini")
        prefix == "3p" || prefix?.startsWith("3p-") == true || label.startsWith("claude and gpt ") || group?.contains("claude") == true || group?.contains("gpt") == true ->
            1 to (prefix ?: "3p")
        else -> 2 to (prefix ?: group?.takeIf { it != "antigravity" } ?: window.id.lowercase())
    }
}
