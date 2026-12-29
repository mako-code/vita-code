package dev.mako.vita.code.settings

import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** What an administrator decided for one computer. */
data class ManagedPolicy(val organization: String, val supportUrl: String?, val locked: List<String>, val limits: JsonObject) {
    /** True when [path] is locked itself, lies inside a locked setting or contains one. */
    fun locks(path: String): Boolean = locked.any { it == path || it.startsWith("$path.") || path.startsWith("$it.") }

    companion object {
        fun of(config: ServerConfig?): ManagedPolicy? {
            val policy = config?.policy ?: return null
            return ManagedPolicy(policy.organization ?: return null, policy.supportUrl, policy.locked, policy.limits)
        }
    }
}

/** One place a setting is read from and written to: a computer, or a project's checkout on it. */
data class SettingsTarget(
    val environmentId: String,
    val label: String,
    val projectId: String?,
    /** The settings of the whole computer, as stored. */
    val stored: JsonObject,
    val policy: ManagedPolicy? = null,
) {
    val overrides: JsonObject get() = projectId?.let { stored[ProjectOverrides].obj()?.get(it).obj() } ?: Nothing

    /** What applies here: the project's own values over the computer's. */
    val effective: JsonObject = if (overrides.isEmpty()) stored else JsonObject(stored + overrides.filterKeys { it in ProjectSettingKeys && it !in MergedKeys })
}

/** One request to change settings on one computer. */
data class SettingsWrite(val environmentId: String, val patch: JsonObject)

private val Nothing = JsonObject(emptyMap())
private const val ProjectOverrides = "projectSettingsOverrides"

/** Settings a project can have its own value for. */
val ProjectSettingKeys = setOf(
    "worktreeCleanup", "defaultModelSelection", "defaultRuntimeMode", "defaultThreadEnvMode", "newWorktreesStartFromOrigin",
    "worktreeSubmodules", "defaultAutoPull", "defaultProjectScripts", "enableAgentBrowserAccess", "enableAgentDeviceAccess",
    "textGenerationModelSelection", "threadTitleInstructions", "sourceControlWriterModelSelection", "reviewGuideModelSelection",
    "reviewGuideInstructions", "sourceControlWritingStyle", "removeAgentCreditsOnMerge", "branchNamingMode", "branchNamePrefix",
    "branchNameInstructions", "pullRequestMergeMethod", "sidebarAutoSettleOnMerge", "sidebarAutoSettleAfterDays",
    "sidebarAutoSettleKeepPullRequests", "continueThreadsAfterServerUpdate", "responseStreamingMode", "speechProjectCustomWords",
    "mcpServers", "disabledSkills",
)

/** A project adds to these name by name instead of replacing them. */
private val MergedKeys = setOf("mcpServers", "disabledSkills")

/** For these, null is a value of its own. For all others it removes the project's value. */
private val NullableKeys = setOf(
    "defaultModelSelection", "sourceControlWriterModelSelection", "reviewGuideModelSelection", "pullRequestMergeMethod",
    "sidebarAutoSettleAfterDays",
)

/**
 * The requests that make [patch] true everywhere in [targets]. For a project, each computer gets the
 * project's whole entry, since a server replaces it as one.
 */
fun planSettings(targets: List<SettingsTarget>, patch: JsonObject): List<SettingsWrite> {
    val (projects, computers) = targets.partition { it.projectId != null }
    val direct = computers.map { SettingsWrite(it.environmentId, patch) }
    if (projects.isEmpty() || patch.keys.any { it !in ProjectSettingKeys }) return direct
    return direct + projects.byComputer { target ->
        val next = target.overrides.toMutableMap()
        patch.forEach { (key, value) -> if (value is JsonNull && key !in NullableKeys) next -= key else next[key] = if (key == WritingStyleKey) styleAfter(target.effective[key], value) else value }
        JsonObject(next)
    }
}

/** The requests that give up a project's own values for [keys]. */
fun planSettingsReset(targets: List<SettingsTarget>, keys: Set<String>): List<SettingsWrite> =
    targets.filter { it.projectId != null }.byComputer { target ->
        JsonObject(target.overrides - keys).takeIf { it.isNotEmpty() } ?: JsonNull
    }

private fun List<SettingsTarget>.byComputer(entry: (SettingsTarget) -> JsonElement): List<SettingsWrite> =
    groupBy { it.environmentId }.map { (id, checkouts) ->
        SettingsWrite(id, JsonObject(mapOf(ProjectOverrides to JsonObject(checkouts.associate { it.projectId!! to entry(it) }))))
    }

/** [settings] as they will be once the server has taken [patch]. */
fun applySettings(settings: JsonObject, patch: JsonObject): JsonObject = JsonObject(
    settings + patch.mapValues { (key, value) ->
        if (key == WorktreeCleanup) return@mapValues cleanupAfter(settings, value)
        if (key == WritingStyleKey) return@mapValues styleAfter(settings[key], value)
        val old = settings[key].obj()
        // A model is chosen as one. Options of the last one must not stay with the next.
        if (value is JsonObject && old != null && !key.endsWith("ModelSelection")) {
            JsonObject((old + value).filterValues { key != ProjectOverrides || it !is JsonNull })
        } else {
            value
        }
    },
)

/** A setting read from several places at once. */
data class Shared(val mixed: Boolean, val value: JsonElement?) {
    companion object {
        fun of(targets: List<SettingsTarget>, key: String): Shared {
            val first = targets.firstOrNull()?.effective?.get(key) ?: JsonNull
            val same = targets.isNotEmpty() && targets.all { (it.effective[key] ?: JsonNull) == first }
            return if (same) Shared(false, first) else Shared(true, null)
        }
    }
}

/** The organization that locks any of [paths] on any target. One locked computer refuses the whole change. */
fun List<SettingsTarget>.lockedBy(vararg paths: String): String? =
    firstNotNullOfOrNull { target -> target.policy?.takeIf { policy -> paths.any(policy::locks) }?.organization }

/** Computers whose auto-settle settings differ from the first one's, and the change that evens them out. */
fun autoSettleDifferences(targets: List<SettingsTarget>): Pair<List<SettingsTarget>, JsonObject> {
    val keys = listOf("sidebarAutoSettleAfterDays", "sidebarAutoSettleOnMerge")
    val first = targets.firstOrNull()?.effective ?: return emptyList<SettingsTarget>() to Nothing
    val patch = JsonObject(keys.associateWith { first[it] ?: JsonNull })
    return targets.drop(1).filter { target -> keys.any { (target.effective[it] ?: JsonNull) != patch[it] } } to patch
}

/**
 * Turns one environment on or off in the scope. Null means all of them, including ones that connect
 * later. [known] also holds those that are offline, so a deselected one stays so when it returns.
 */
fun toggleEnvironment(selected: Set<String>?, available: Set<String>, known: Set<String>, id: String): Set<String>? {
    if (id !in available) return selected
    val now = selected ?: known
    val next = if (id in now) now - id else now + id
    return if (next.containsAll(known)) null else next
}

fun ServerConfig?.capabilities(): JsonObject = this?.capabilities ?: Nothing

fun ServerConfig?.can(capability: String): Boolean = capabilities()[capability].bool() == true
