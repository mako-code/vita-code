package dev.mako.vita.protocol

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The versions of a usage summary that can be added up. */
val UsageVersions = 4..6

/** The agents whose usage is counted, in the order they are always listed and colored. */
enum class UsageAgent(val wire: String, val label: String) {
    Codex("codex", "Codex"), Claude("claude", "Claude Code"), Grok("grok", "Grok Build (legacy ACP)"), GrokBuild("cursor", "Grok Build"),
    OpenCode("opencode", "OpenCode"), Antigravity("antigravity", "Antigravity"), Pi("pi", "Pi"), Muse("muse", "Muse Code");

    companion object {
        fun of(wire: String?): UsageAgent? = entries.find { it.wire == wire }
    }
}

@Serializable
data class TokenCounts(
    val uncachedInputTokens: Long = 0,
    val cachedInputTokens: Long = 0,
    val cacheCreationTokens: Long = 0,
    val outputTokens: Long = 0,
    /** Already part of the output. */
    val reasoningTokens: Long = 0,
) {
    val total: Long get() = uncachedInputTokens + cachedInputTokens + cacheCreationTokens + outputTokens
    val thinking: Long get() = min(outputTokens, reasoningTokens)

    operator fun plus(other: TokenCounts) = TokenCounts(
        uncachedInputTokens + other.uncachedInputTokens, cachedInputTokens + other.cachedInputTokens, cacheCreationTokens + other.cacheCreationTokens,
        outputTokens + other.outputTokens, reasoningTokens + other.reasoningTokens,
    )
}

@Serializable
data class CostByType(val input: Double = 0.0, val cacheRead: Double = 0.0, val cacheWrite: Double = 0.0, val output: Double = 0.0) {
    val sum: Double get() = input + cacheRead + cacheWrite + output
    operator fun plus(other: CostByType) = CostByType(input + other.input, cacheRead + other.cacheRead, cacheWrite + other.cacheWrite, output + other.output)
}

/** What one agent spent with one model in one day or hour. */
@Serializable
data class UsageBucket(
    val day: String,
    val hourStart: String? = null,
    val provider: String,
    val model: String,
    val sourcePath: String? = null,
    val totals: TokenCounts = TokenCounts(),
    val costUsd: Double = 0.0,
    val cacheSavingsUsd: Double = 0.0,
    val pricedCachedInputTokens: Long? = null,
    val categoryCostUsd: CostByType? = null,
    val fastCostUsd: Double = 0.0,
    val ultrafastCostUsd: Double = 0.0,
    val speedPremiumUsd: Double = 0.0,
    val costSource: String = "unpriced",
    val records: Long = 0,
    val unpricedRecords: Long = 0,
    val unpricedTokens: Long? = null,
    val sessions: Long = 0,
)

@Serializable
data class UsageFingerprint(val hostId: String, val provider: String, val resolvedHomePath: String, val volumeId: String = "", val physicalSourceId: String? = null)

/** One folder of transcripts that was read. */
@Serializable
data class UsageScan(
    val fingerprint: UsageFingerprint,
    val status: String = "ok",
    val malformedRecords: Long = 0,
    val distinctSessions: Long = 0,
    val message: String? = null,
    val refreshing: Boolean = false,
)

@Serializable
data class UsageAccessRequest(val instanceId: String, val driver: String, val provider: String, val paths: List<String> = emptyList())

/** The list a computer takes its prices from. */
@Serializable
data class UsagePricing(val status: String = "unavailable", val source: String = "", val fetchedAt: String? = null)

@Serializable
data class UsageSummary(
    val contractVersion: Int = 0,
    val readAt: String = "",
    val buckets: List<UsageBucket> = emptyList(),
    val sources: List<UsageScan> = emptyList(),
    val modelFilter: JsonElement? = null,
    val accessRequests: List<UsageAccessRequest> = emptyList(),
    val revision: String? = null,
    val notModified: Boolean = false,
    val pricing: UsagePricing = UsagePricing(),
) {
    /** False while the server is still reading files for a fresher answer. */
    val settled: Boolean get() = sources.none { it.refreshing }

    /** Fills in what the server left out because [base] already has it. */
    fun over(base: UsageSummary?): UsageSummary =
        if (notModified && base != null && revision != null && base.revision == revision) copy(buckets = base.buckets, notModified = false) else this

    companion object {
        /** Reads a summary, leaving out single entries this version does not understand. */
        fun read(json: JsonElement): UsageSummary? {
            val whole = json.obj() ?: return null
            fun <T> list(name: String, serializer: kotlinx.serialization.KSerializer<T>): List<T> =
                whole[name].arr().orEmpty().mapNotNull { runCatching { WireJson.decodeFromJsonElement(serializer, it) }.getOrNull() }
            return UsageSummary(
                whole["contractVersion"].long()?.toInt() ?: 0, whole["readAt"].str().orEmpty(), list("buckets", UsageBucket.serializer()), list("sources", UsageScan.serializer()),
                whole["modelFilter"], list("accessRequests", UsageAccessRequest.serializer()), whole["revision"].str(), whole["notModified"].bool() == true,
                whole["pricing"].obj()?.let { UsagePricing(it["status"].str() ?: "unavailable", it["source"].str().orEmpty(), it["fetchedAt"].str()) } ?: UsagePricing(),
            )
        }
    }
}

/** What a server is asked for: whole days, or up to 24 hours by the hour. */
data class UsageWindow(val days: Int, val since: LocalDate, val until: LocalDate, val zone: ZoneId, val sinceTime: Instant? = null, val untilTime: Instant? = null) {
    val hourly: Boolean get() = sinceTime != null

    /** The key of every bar, in order, also of those without any usage. */
    val slots: List<String>
        get() = if (sinceTime != null && untilTime != null) {
            generateSequence(sinceTime) { it.plus(1, ChronoUnit.HOURS) }.takeWhile { it < untilTime }.map { it.toString() }.toList()
        } else {
            generateSequence(since) { it.plusDays(1) }.takeWhile { it <= until }.map { it.toString() }.toList()
        }

    fun input(modelFilter: JsonElement?): JsonObject = buildJsonObject {
        put("sinceDay", since.toString())
        put("untilDay", until.toString())
        put("timeZone", zone.id)
        put("resolution", if (hourly) "hour" else "day")
        sinceTime?.let { put("sinceTime", iso(it)) }
        untilTime?.let { put("untilTime", iso(it)) }
        // The server takes a filter or nothing, and not a null.
        modelFilter?.takeIf { it !is JsonNull }?.let { put("modelFilter", it) }
    }

    companion object {
        /** One day is the last 24 hours by the hour. Anything longer is whole days up to today. */
        fun last(days: Int, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): UsageWindow {
            val named = named(zone)
            val today = now.atZone(named).toLocalDate()
            if (days > 1) return UsageWindow(days, today.minusDays(days - 1L), today, named)
            val until = now.truncatedTo(ChronoUnit.MINUTES)
            val since = until.minus(24, ChronoUnit.HOURS)
            return UsageWindow(1, since.atZone(named).toLocalDate(), today, named, since, until)
        }

        /** The hours of one day so far. They begin at midnight there, also where that is a half hour elsewhere. */
        fun hoursOf(day: LocalDate, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): UsageWindow {
            val named = named(zone)
            val from = day.atStartOfDay(named).toInstant()
            // No server gives more than 24 hours at once, and the day the clocks go back has 25.
            val until = minOf(day.plusDays(1).atStartOfDay(named).toInstant(), now.truncatedTo(ChronoUnit.MINUTES).plusSeconds(60), from.plus(24, ChronoUnit.HOURS))
            return UsageWindow(1, day, day, named, from, until)
        }

        /** The server wants a named zone, because an offset cannot follow summer time. */
        private fun named(zone: ZoneId): ZoneId = if (zone is ZoneOffset) ZoneId.of("UTC") else zone

        private fun iso(at: Instant) = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC).format(at)
    }
}

data class UsageReport(val environmentId: String, val label: String, val summary: UsageSummary)

data class Spent(val cost: Double = 0.0, val tokens: Long = 0) {
    operator fun plus(other: Spent) = Spent(cost + other.cost, tokens + other.tokens)
}

data class AgentUsage(val agent: UsageAgent, val spent: Spent, val sessions: Long)

data class ModelUsage(val agent: UsageAgent, val model: String, val spent: Spent, val tokens: TokenCounts, val records: Long, val unpricedRecords: Long, val unpricedTokens: Double) {
    /** With no known price at all, the cost is unknown and not zero. */
    val unpriced: Boolean get() = records > 0 && unpricedRecords >= records
}

/** A folder of transcripts, once, however many computers can read it. */
data class UsageFolder(val key: String, val agent: UsageAgent, /** Computer and path, for each that reads it. */ val places: Set<Pair<String, String>>)

/** What went in one day or hour, with one model, as one folder has it. */
data class UsageEntry(val slot: String, val folder: String, val agent: UsageAgent, val bucket: UsageBucket) {
    val spent: Spent get() = Spent(bucket.costUsd, bucket.totals.total)
}

/** Everything several computers know, each thing once, to be cut by time, folder or model. */
class UsageBook(
    val entries: List<UsageEntry> = emptyList(), val folders: Map<String, UsageFolder> = emptyMap(), private val sessions: Map<String, Long> = emptyMap(),
    val sharedFolders: List<String> = emptyList(), val mismatched: List<Pair<String, Boolean>> = emptyList(),
) {
    fun only(keep: (UsageEntry) -> Boolean, folder: (UsageFolder) -> Boolean = { true }) =
        folders.filterValues(folder).let { left -> UsageBook(entries.filter { it.folder in left && keep(it) }, left, sessions.filterKeys { it in left }, sharedFolders, mismatched) }

    val totals: UsageTotals by lazy {
        val byAgent = HashMap<UsageAgent, Long>()
        folders.values.forEach { byAgent.merge(it.agent, sessions[it.key] ?: 0, Long::plus) }
        total(entries, byAgent).copy(sharedFolders = sharedFolders, mismatched = mismatched)
    }
}

enum class Known { Complete, Partial, Unavailable }

data class UsageTotals(
    val spent: Spent = Spent(),
    val tokens: TokenCounts = TokenCounts(),
    val sessions: Long = 0,
    val records: Long = 0,
    val unpricedRecords: Long = 0,
    val agents: List<AgentUsage> = emptyList(),
    val models: List<ModelUsage> = emptyList(),
    /** By day or hour, then by agent. */
    val slots: Map<String, Map<UsageAgent, Spent>> = emptyMap(),
    val costByType: CostByType = CostByType(),
    val fastCost: Double = 0.0,
    val ultrafastCost: Double = 0.0,
    val speedPremium: Double = 0.0,
    val cacheSavings: Double = 0.0,
    val cacheSavingsKnown: Known = Known.Unavailable,
    /** Folders that more than one computer read, counted once. */
    val sharedFolders: List<String> = emptyList(),
    /** Computers whose version cannot be added up, and whether they are the older side. */
    val mismatched: List<Pair<String, Boolean>> = emptyList(),
) {
    /** Cost that no server split by type. */
    val costUnsplit: Double get() = max(0.0, spent.cost - costByType.sum)
    val standardCost: Double get() = max(0.0, spent.cost - fastCost - ultrafastCost)
}

/** Folders are one when either their place or their physical identity matches. */
private class Folders(scans: List<UsageScan>) {
    private val parent = HashMap<String, String>()

    init {
        scans.map { it.fingerprint }.filter { it.physicalSourceId != null }.forEach { print ->
            val place = root(place(print))
            val physical = root("\u0000${print.provider}\u0000${print.physicalSourceId}")
            if (place != physical) parent[place] = physical
        }
    }

    private fun place(print: UsageFingerprint) = listOf(print.hostId, print.provider, print.resolvedHomePath, print.volumeId).joinToString(" ")

    private fun root(key: String): String {
        val next = parent[key] ?: return key
        return if (next == key) key else root(next).also { parent[key] = it }
    }

    fun of(scan: UsageScan): String = root(place(scan.fingerprint))
}

private fun instant(iso: String): Long = runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(0)

/** Adds up what several computers report. A folder that several of them can read counts once. */
fun addUsage(reports: List<UsageReport>, hidden: Set<UsageAgent> = emptySet()): UsageTotals =
    usageBook(reports).only({ true }) { it.agent !in hidden }.totals

/** Puts together what several computers report. A folder that several of them can read is in it once. */
fun usageBook(reports: List<UsageReport>): UsageBook {
    val (usable, mismatched) = reports.partition { it.summary.contractVersion in UsageVersions }
    val visible = usable.map { report ->
        fun shown(provider: String) = UsageAgent.of(provider) != null
        report.copy(summary = report.summary.copy(buckets = report.summary.buckets.filter { shown(it.provider) }, sources = report.summary.sources.filter { shown(it.fingerprint.provider) }))
    }
    val folders = Folders(visible.flatMap { it.summary.sources })
    val newestFirst = visible.sortedWith(compareByDescending<UsageReport> { instant(it.summary.readAt) }.thenBy { it.environmentId })

    // The best reading of each folder counts: complete before partial, newer before older.
    val owners = HashMap<String, Pair<UsageReport, UsageScan>>()
    val sessions = HashMap<String, Long>()
    val shared = ArrayList<String>()
    for (status in listOf("ok", "partial", "failed")) for (report in newestFirst) for (scan in report.summary.sources) {
        if (scan.status != status) continue
        val folder = folders.of(scan)
        if (folder in owners) {
            shared += "${report.label}: ${scan.fingerprint.resolvedHomePath}"
        } else {
            owners[folder] = report to scan
            sessions[folder] = scan.distinctSessions
        }
    }

    // A newer partial reading may know days the complete one is too old to have.
    fun cell(bucket: UsageBucket) = listOf(bucket.day, bucket.hourStart, bucket.provider, bucket.model)
    fun UsageSummary.of(scan: UsageScan) = buckets.filter { bucket ->
        bucket.provider == scan.fingerprint.provider && (bucket.sourcePath == scan.fingerprint.resolvedHomePath ||
            (bucket.sourcePath == null && sources.count { it.fingerprint.provider == scan.fingerprint.provider } == 1))
    }
    val extra = HashMap<String, MutableSet<UsageBucket>>()
    val seen = HashMap<String, MutableSet<List<String?>>>()
    for (report in newestFirst) for (scan in report.summary.sources) {
        if (scan.status != "partial") continue
        val folder = folders.of(scan)
        val (owner, owned) = owners[folder] ?: continue
        if (owned.status != "ok" || instant(report.summary.readAt) <= instant(owner.summary.readAt) || report.summary.modelFilter != owner.summary.modelFilter) continue
        val known = seen.getOrPut(folder) { owner.summary.of(owned).mapTo(HashSet(), ::cell) }
        val fresh = report.summary.of(scan).filter { known.add(cell(it)) }
        if (fresh.isEmpty()) continue
        extra.getOrPut(report.environmentId, ::identitySet) += fresh
        sessions[folder] = max(sessions[folder] ?: 0, scan.distinctSessions)
    }

    val counted = ArrayList<UsageEntry>()
    val places = HashMap<String, MutableSet<Pair<String, String>>>()
    val used = LinkedHashMap<String, UsageAgent>()
    for (report in visible) {
        val providers = HashMap<String, String>()
        val paths = HashMap<Pair<String, String>, String>()
        val owned = HashMap<Pair<String, String>, String>()
        for (scan in report.summary.sources) {
            if (scan.status == "missing") continue
            val folder = folders.of(scan)
            val at = scan.fingerprint.provider to scan.fingerprint.resolvedHomePath
            places.getOrPut(folder, ::HashSet) += report.environmentId to scan.fingerprint.resolvedHomePath
            paths[at] = folder
            providers.putIfAbsent(scan.fingerprint.provider, folder)
            if (owners[folder]?.let { (owner, best) -> owner === report && best === scan } != true) continue
            owned[at] = folder
            UsageAgent.of(scan.fingerprint.provider)?.let { used[folder] = it }
        }
        val more = extra[report.environmentId].orEmpty()
        for (bucket in report.summary.buckets) {
            val folder = when {
                bucket in more -> if (bucket.sourcePath == null) providers[bucket.provider] else paths[bucket.provider to bucket.sourcePath]
                bucket.sourcePath == null -> owned.entries.firstOrNull { it.key.first == bucket.provider }?.value
                else -> owned[bucket.provider to bucket.sourcePath]
            } ?: continue
            counted += UsageEntry(bucket.slot, folder, UsageAgent.of(bucket.provider) ?: continue, bucket)
        }
    }
    return UsageBook(
        counted, used.mapValues { (key, agent) -> UsageFolder(key, agent, places[key].orEmpty()) }, sessions,
        shared, mismatched.map { it.label to (it.summary.contractVersion < UsageVersions.last) },
    )
}

/** Two servers may write the same hour differently. */
private val UsageBucket.slot: String get() = hourStart?.let { runCatching { Instant.parse(it).toString() }.getOrDefault(it) } ?: day

private fun identitySet(): MutableSet<UsageBucket> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())

private fun total(entries: List<UsageEntry>, sessions: Map<UsageAgent, Long>): UsageTotals {
    val agents = HashMap<UsageAgent, Spent>()
    val models = LinkedHashMap<Pair<UsageAgent, String>, ModelUsage>()
    val slots = HashMap<String, MutableMap<UsageAgent, Spent>>()
    var priced = false
    var unknown = false
    val buckets = entries.map { it.bucket }
    for (entry in entries) {
        val agent = entry.agent
        val bucket = entry.bucket
        val spent = entry.spent
        agents.merge(agent, spent, Spent::plus)
        slots.getOrPut(entry.slot, ::HashMap).merge(agent, spent, Spent::plus)
        val without = bucket.unpricedTokens?.toDouble() ?: if (bucket.records > 0) spent.tokens.toDouble() * bucket.unpricedRecords / bucket.records else 0.0
        models.merge(agent to bucket.model, ModelUsage(agent, bucket.model, spent, bucket.totals, bucket.records, bucket.unpricedRecords, without)) { a, b ->
            a.copy(
                spent = a.spent + b.spent, tokens = a.tokens + b.tokens, records = a.records + b.records,
                unpricedRecords = a.unpricedRecords + b.unpricedRecords, unpricedTokens = a.unpricedTokens + b.unpricedTokens,
            )
        }
        val cached = bucket.totals.cachedInputTokens
        if (cached == 0L) continue
        val pricedCached = bucket.pricedCachedInputTokens
        if (pricedCached != null) {
            priced = priced || pricedCached > 0
            unknown = unknown || pricedCached < cached
        } else {
            // Older servers price savings only for records whose cost they split by type.
            val known = bucket.unpricedRecords == 0L && if (bucket.categoryCostUsd == null) bucket.costSource == "modelPriced" else bucket.costUsd - bucket.categoryCostUsd.sum < 1e-5
            priced = priced || known || bucket.cacheSavingsUsd != 0.0
            unknown = unknown || !known
        }
    }
    val records = buckets.sumOf { it.records }
    return UsageTotals(
        spent = agents.values.fold(Spent(), Spent::plus),
        tokens = buckets.fold(TokenCounts()) { sum, bucket -> sum + bucket.totals },
        sessions = sessions.values.sum(), records = records, unpricedRecords = buckets.sumOf { it.unpricedRecords },
        agents = (agents.keys + sessions.filterValues { it > 0 }.keys).map { AgentUsage(it, agents[it] ?: Spent(), sessions[it] ?: 0) }.sortedBy { it.agent },
        models = models.values.toList(), slots = slots,
        costByType = buckets.mapNotNull { it.categoryCostUsd }.fold(CostByType(), CostByType::plus),
        fastCost = buckets.sumOf { it.fastCostUsd }, ultrafastCost = buckets.sumOf { it.ultrafastCostUsd }, speedPremium = buckets.sumOf { it.speedPremiumUsd },
        cacheSavings = buckets.filter { it.totals.cachedInputTokens > 0 }.sumOf { it.cacheSavingsUsd },
        cacheSavingsKnown = if (records == 0L) Known.Unavailable else if (!unknown) Known.Complete else if (priced) Known.Partial else Known.Unavailable,
    )
}

/** What the servers have to say about folders they could not read completely. */
fun usageProblems(scans: List<UsageScan>): Pair<List<String>, Long> {
    val folders = Folders(scans)
    val malformed = HashMap<String, Long>()
    val messages = LinkedHashSet<String>()
    for (scan in scans) {
        val tells = scan.status == "partial" || scan.status == "failed" || scan.fingerprint.provider == "cursor" || (scan.status == "missing" && scan.malformedRecords > 0)
        if (!tells) continue
        if (scan.malformedRecords > 0) malformed.merge(folders.of(scan), scan.malformedRecords, ::maxOf)
        // The count is told once for all, so the server's own sentence about it is dropped.
        scan.message?.replace(Regex("""\s*[\d,.]+ malformed or inconsistent usage records? (was|were) skipped; usage may be incomplete\.$"""), "")?.trim()?.ifEmpty { null }?.let { messages += it }
    }
    return messages.toList() to malformed.values.sum()
}
