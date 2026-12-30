package dev.mako.vita.code.settings

import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Rules under this key win over those in [ComputerCleanup]. A project can only have them here. */
internal const val WorktreeCleanup = "worktreeCleanup"
internal const val WorktreesDirectory = "worktreesDirectory"
private const val ComputerCleanup = "storageCleanup"

/** One rule about worktrees, by its name on the wire. [capability] is what a computer says when it knows a later one. */
internal enum class CleanupRule(val key: String, val capability: String? = null) {
    OnDelete("worktreeOnDelete"),
    OnMerge("worktreeOnMerge"),
    Unchanged("worktreeUnchanged"),
    Inactive("worktreeAfterDays"),
    Settled("worktreeSettledAfterDays", "settledWorktreeCleanup"),
    Keep("worktreeKeepWhen", "storageCleanupRun"),
}

/** What a cleanup leaves alone. Each one keeps less than the one before it. */
internal enum class KeepWhen(val wire: String) { AnyFiles("any-local-files"), Uncommitted("uncommitted-changes"), Tracked("tracked-changes") }

internal const val MostCleanupDays = 3650

/** The days a rule takes. Only a settled thread can lose its worktree right away. */
internal fun CleanupRule.days(): IntRange = (if (this == CleanupRule.Settled) 0 else 1)..MostCleanupDays

internal fun CleanupRule.usualDays(saved: Int?): List<Int> =
    ((if (this == CleanupRule.Settled) listOf(0, 3, 7, 14, 30) else listOf(3, 7, 14, 30, 90)) + listOfNotNull(saved)).distinct().sorted()

/** The rules in effect at one place. */
internal data class CleanupRules(
    val onDelete: Boolean, val onMerge: Boolean, val unchanged: Boolean, val inactiveDays: Int?, val settledDays: Int?, val keep: String,
) {
    val deletes: Boolean get() = onDelete || onMerge || unchanged || inactiveDays != null || settledDays != null

    /** Whether something could be deleted under these rules that was safe under [before]. */
    fun deletesMoreThan(before: CleanupRules): Boolean {
        fun sooner(now: Int?, then: Int?) = now != null && (then == null || now < then)
        // A way of keeping that this app does not know counts as the most careful one.
        fun careless(keep: String) = KeepWhen.entries.indexOfFirst { it.wire == keep }
        return deletes && (
            onDelete && !before.onDelete || onMerge && !before.onMerge || unchanged && !before.unchanged ||
                sooner(inactiveDays, before.inactiveDays) || sooner(settledDays, before.settledDays) || careless(keep) > careless(before.keep)
            )
    }
}

internal enum class CleanupMode { Inherit, Off, Custom }

private val RuleKeys = CleanupRule.entries.mapTo(HashSet()) { it.key }

/** A stored set of rules needs all of these. The others are left out where a computer has never named them. */
private val Never: Map<String, JsonElement> = mapOf(
    CleanupRule.OnDelete.key to JsonPrimitive(false), CleanupRule.OnMerge.key to JsonPrimitive(false),
    CleanupRule.Unchanged.key to JsonPrimitive(false), CleanupRule.Inactive.key to JsonNull,
)

private fun JsonElement?.mode(): String? = obj()?.get("mode").str()

private fun custom(rules: Map<String, JsonElement>) = JsonObject(mapOf("mode" to JsonPrimitive("custom"), "rules" to JsonObject(rules)))

/** False when a newer computer keeps its rules in a way this app can't read. */
internal val SettingsTarget.cleanupReadable: Boolean
    get() = (effective[WorktreeCleanup] ?: JsonNull).let { it is JsonNull || it.mode() == "off" || it.mode() == "custom" && it.obj()?.get("rules").obj() != null }

/** What the project of this place has chosen for itself. */
internal val SettingsTarget.cleanupMode: CleanupMode
    get() = when (overrides[WorktreeCleanup].mode()) {
        null -> CleanupMode.Inherit
        "off" -> CleanupMode.Off
        else -> CleanupMode.Custom
    }

/** All rules in effect here as they are stored, with those this app does not know. */
private fun SettingsTarget.storedRules(): Map<String, JsonElement> {
    val computer = stored[ComputerCleanup].obj().orEmpty().filterKeys { it in RuleKeys }
    val policy = effective[WorktreeCleanup]
    return Never + when (policy.mode()) {
        null -> computer
        "off" -> computer.filterKeys { it == CleanupRule.Keep.key }
        else -> policy.obj()?.get("rules").obj().orEmpty()
    }
}

internal val SettingsTarget.cleanupRules: CleanupRules
    get() = storedRules().let { rules ->
        fun on(rule: CleanupRule) = rules[rule.key].bool() == true
        fun days(rule: CleanupRule) = rules[rule.key].long()?.toInt()
        CleanupRules(
            on(CleanupRule.OnDelete), on(CleanupRule.OnMerge), on(CleanupRule.Unchanged), days(CleanupRule.Inactive), days(CleanupRule.Settled),
            rules[CleanupRule.Keep.key].str() ?: KeepWhen.Uncommitted.wire,
        )
    }

internal sealed interface CleanupChange {
    data class Rule(val rule: CleanupRule, val value: JsonPrimitive) : CleanupChange

    /** The project goes back to the rules of its computer. This and the next two are for projects only. */
    data object Inherit : CleanupChange
    data object Off : CleanupChange

    /** The project gets rules of its own, which begin as those in effect. */
    data object Custom : CleanupChange
}

/**
 * The requests that make [change] everywhere in [targets]. A project's rules are stored as one, so an edit
 * starts from those in effect. A computer fills in what it is not told, and keeps what somebody else changed there.
 */
internal fun planCleanup(targets: List<SettingsTarget>, change: CleanupChange): List<SettingsWrite> {
    val (projects, computers) = targets.partition { it.projectId != null }
    val direct = if (change !is CleanupChange.Rule) emptyList() else computers.map { target ->
        val one = mapOf(change.rule.key to change.value)
        val policy = target.stored[WorktreeCleanup]
        SettingsWrite(target.environmentId, JsonObject(buildMap {
            put(ComputerCleanup, JsonObject(one))
            // Once a computer has rules there, it reads them only from there.
            if (policy.obj() != null) put(WorktreeCleanup, custom(if (policy.mode() == "custom") one else target.storedRules() + one))
        }))
    }
    if (change == CleanupChange.Inherit) return direct + planSettingsReset(projects, setOf(WorktreeCleanup))
    return direct + projects.groupBy { it.environmentId }.map { (id, checkouts) ->
        val entries = checkouts.associate { target ->
            val own = when (change) {
                is CleanupChange.Rule -> custom(target.storedRules() + (change.rule.key to change.value))
                CleanupChange.Off -> JsonObject(mapOf("mode" to JsonPrimitive("off")))
                else -> custom(target.storedRules())
            }
            // The server replaces the entry of a project whole, so everything else in it goes back as it was.
            target.projectId!! to JsonObject(target.overrides + (WorktreeCleanup to own))
        }
        SettingsWrite(id, JsonObject(mapOf("projectSettingsOverrides" to JsonObject(entries))))
    }
}

/** The rules at each of [targets] once [change] is made. */
internal fun rulesAfter(targets: List<SettingsTarget>, change: CleanupChange): List<CleanupRules> {
    val patches = planCleanup(targets, change).associate { it.environmentId to it.patch }
    return targets.map { target -> (patches[target.environmentId]?.let { target.copy(stored = applySettings(target.stored, it)) } ?: target).cleanupRules }
}

/** What a computer stores when it is sent [value] as its rules: those left out keep what they are. */
internal fun cleanupAfter(settings: JsonObject, value: JsonElement): JsonElement {
    val rules = value.obj()?.get("rules").obj() ?: return value
    val own = settings[WorktreeCleanup].takeIf { it.mode() == "custom" }.obj()?.get("rules").obj().orEmpty()
    return custom(Never + settings[ComputerCleanup].obj().orEmpty().filterKeys { it in RuleKeys } + own + rules)
}

internal fun Machine.cleansFor(projectId: String?): Boolean = config.can(if (projectId == null) "storageCleanup" else "projectWorktreeCleanup")

private fun Machine.knows(rule: CleanupRule): Boolean = rule.capability == null || config.can(rule.capability)

private fun ScopeState.machine(target: SettingsTarget): Machine? = available.find { it.id == target.environmentId }

/** The places whose computer is too old for cleanup, or so new that its rules can't be read. */
internal fun ScopeState.withoutCleanup(): List<SettingsTarget> = targets.filter { it.cleanupReadable.not() || machine(it)?.cleansFor(it.projectId) != true }

/** A rule is only shown where every computer knows it. */
internal fun ScopeState.offers(rule: CleanupRule): Boolean = targets.isNotEmpty() && targets.all { knows(it, rule) }

internal fun ScopeState.knows(target: SettingsTarget, rule: CleanupRule): Boolean = machine(target)?.knows(rule) == true

/** The computers that always use T3's own folder. */
internal fun ScopeState.withoutLocation(): List<SettingsTarget> = targets.filter { machine(it)?.config.can(WorktreesDirectory).not() }

/** What a lock on [rule] is called. A project's rules are locked as one. */
internal fun List<SettingsTarget>.cleanupLock(rule: CleanupRule?): String? =
    if (rule == null || any { it.projectId != null }) lockedBy(WorktreeCleanup) else lockedBy(WorktreeCleanup, "$ComputerCleanup.${rule.key}")

/** How many projects on the computers in [targets] have rules of their own, which a change for the computers leaves alone. */
internal fun ScopeState.projectsApart(targets: List<SettingsTarget> = this.targets): Int = targets.filter { it.projectId == null }.sumOf { target ->
    val there = machine(target)?.projects.orEmpty()
    there.keys.count { target.copy(projectId = it).cleanupMode != CleanupMode.Inherit }
}

/**
 * [shown] as these places are now, or null when [change] can't be made there any more or somebody has
 * changed the rules since they were shown. A confirmation is only good for what it said.
 */
internal fun ScopeState.stillAs(shown: List<SettingsTarget>, apart: Int, change: CleanupChange): List<SettingsTarget>? {
    val rule = (change as? CleanupChange.Rule)?.rule
    val now = shown.map { old ->
        val machine = machine(old)?.takeIf { it.may(Scope.SettingsWrite) && it.cleansFor(old.projectId) && (rule == null || it.knows(rule)) } ?: return null
        if (old.projectId != null && old.projectId !in machine.projects) return null
        val target = SettingsTarget(machine.id, machine.label, old.projectId, machine.settings, machine.policy)
        if (!target.cleanupReadable || target.label != old.label || target.cleanupMode != old.cleanupMode || target.cleanupRules != old.cleanupRules) return null
        target
    }
    return now.takeIf { it.isNotEmpty() && it.cleanupLock(rule) == null && projectsApart(it) == apart && rulesAfter(it, change) == rulesAfter(shown, change) }
}
