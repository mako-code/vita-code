package dev.mako.vita.code.settings

import dev.mako.vita.protocol.AcpDriver
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.providerName
import dev.mako.vita.protocol.secretStores
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

/** Driver names are protocol IDs. Use only drivers for which the phone knows how to build a new instance. */
internal val instanceDrivers = listOf("codex", "claudeAgent", "cursor", "fx", "opencode", "githubCopilot", "antigravity", "kiro", "muse", "pi", AcpDriver)
private const val SubscriptionPrefix = "ChatGPT - "
private val variableName = Regex("[A-Za-z_][A-Za-z0-9_]{0,127}")
private val colorHex = Regex("#[0-9a-fA-F]{6}")

internal fun Machine.canConfigure(driver: String, id: String? = null): Boolean {
    if (!ready || !may(Scope.ProvidersManage) || !may(Scope.SettingsWrite) || driver !in instanceDrivers ||
        allowedDrivers()?.contains(driver) == false
    ) return false
    if (id == null) return policy?.locked?.contains("providerInstances") != true
    return policy?.locks("providerInstances.$id") != true
}

internal fun Machine.takenIds(): Set<String> = settings["providerInstances"].obj().orEmpty().keys +
    settings["textGenerators"].obj().orEmpty().keys +
    config?.providers.orEmpty().map { it.instanceId } + setOf("codex", "claudeAgent")

internal fun agentIdFor(driver: String, label: String, taken: Set<String>): String {
    val slug = label.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
    val prefix = if (slug.isEmpty() || label.trim().equals(providerName(driver), true)) driver else "${driver}_$slug"
    val base = prefix.take(55)
    return generateSequence(1) { it + 1 }.map { if (it == 1) base else "${base}_$it" }.first { it !in taken }
}

internal enum class AgentProblem(val message: Int) {
    Name(R.string.settings_tool_wrong_no_name), Command(R.string.settings_tool_wrong_command),
    Color(R.string.agent_invalid_color), Variable(R.string.agent_invalid_variable),
    Twice(R.string.settings_tool_wrong_twice), Value(R.string.settings_tool_wrong_value),
    Retained(R.string.agent_saved_name), Address(R.string.settings_tool_wrong_address),
    Reference(R.string.settings_key_path), Store(R.string.settings_key_computer),
}

/**
 * Unknown fields and references belong to the computer. Editing a title or a command must leave them intact.
 * A draft is kept in the composition only, never in saved state, the back stack, or diagnostics.
 */
internal data class AgentDraft(
    val driver: String,
    val name: String,
    val before: JsonObject? = null,
    val managed: Boolean = false,
    val accent: String = "",
    val command: String = "",
    val folder: String = "",
    val nested: String = "",
    val launch: String = "",
    val endpoint: String = "",
    val arguments: List<String> = emptyList(),
    val variables: List<ToolVariable> = emptyList(),
) {
    override fun toString() = "AgentDraft($driver)"

    val local: Boolean get() = driver == AcpDriver && (before == null || before["config"].obj()?.get("source").str() == "local")
    val hasCommand: Boolean get() = !managed && (driver != AcpDriver || local)
    val hasFolder: Boolean get() = !managed && (driver == "codex" || driver == "claudeAgent")
    val hasLaunch: Boolean get() = hasFolder || driver == "pi"
    val endpointKey: String? get() = when (driver) {
        "opencode" -> "serverUrl"
        "cursor" -> "apiEndpoint"
        else -> null
    }
    val supportsVariables: Boolean get() = !managed
    val commandKey: String get() = if (driver == AcpDriver) "commandPath" else "binaryPath"

    fun newId(taken: Set<String>): String = if (managed) "codex_${UUID.randomUUID()}" else agentIdFor(driver, name, taken)

    fun variableProblem(variable: ToolVariable): AgentProblem? {
        val key = variable.name.trim()
        return when {
            variable.blank -> null
            !variableName.matches(key) -> AgentProblem.Variable
            variable.keeps && key != variable.savedAs -> AgentProblem.Retained
            variables.any { it.id != variable.id && it.name.trim() == key } -> AgentProblem.Twice
            variable.store != null && (!variable.secret || !variable.store.accepts(variable.value)) -> AgentProblem.Reference
            variable.secret && variable.value.isEmpty() && !variable.keeps -> AgentProblem.Value
            else -> null
        }
    }

    /** The same store name can point to different accounts on two computers. */
    fun sourcesAvailable(hosts: List<Machine>): Boolean {
        val stores = variables.mapNotNull { it.store }
        if (stores.isEmpty()) return true
        val only = hosts.singleOrNull() ?: return false
        return only.config.secretStores(only.id).containsAll(stores)
    }

    fun problem(): AgentProblem? = when {
        name.isBlank() -> AgentProblem.Name
        local && command.isBlank() -> AgentProblem.Command
        accent.isNotBlank() && accent != before?.get("accentColor").str() && !colorHex.matches(accent.trim()) -> AgentProblem.Color
        endpointKey != null && endpoint.isNotBlank() && !webEndpoint(endpoint.trim()) -> AgentProblem.Address
        else -> variables.firstNotNullOfOrNull(::variableProblem)
    }

    private fun webEndpoint(url: String): Boolean {
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        return !uri.host.isNullOrBlank() && uri.userInfo == null && (uri.scheme.equals("https", true) || uri.scheme.equals("http", true))
    }

    fun instance(): JsonObject {
        require(problem() == null)
        val result = before.orEmpty().toMutableMap()
        result["driver"] = JsonPrimitive(driver)
        if (before == null) result["enabled"] = JsonPrimitive(true)
        val label = name.trim()
        val previousName = before?.get("displayName").str() ?: providerName(driver)
        if (before == null || label != (if (managed) previousName.removePrefix(SubscriptionPrefix) else previousName)) {
            result["displayName"] = JsonPrimitive(if (managed) SubscriptionPrefix + label else label)
        }
        if (accent.isNotBlank()) result["accentColor"] = JsonPrimitive(accent.trim()) else result.remove("accentColor")
        val stored = before?.get("config").obj().orEmpty()
        val config = stored.toMutableMap()
        fun put(key: String, value: String) {
            if (value == stored[key].str().orEmpty()) return
            if (value.isBlank()) config.remove(key) else config[key] = JsonPrimitive(value.trim())
        }
        if (before == null && driver == "codex") {
            config["setupMode"] = JsonPrimitive(if (managed) "managed" else "existing")
            if (managed) config["enabled"] = JsonPrimitive(true)
        }
        if (hasCommand) put(commandKey, command)
        if (hasFolder) put("homePath", folder)
        if (driver == "codex" && !managed) put("shadowHomePath", nested)
        if (hasLaunch) put("launchArgs", launch)
        endpointKey?.let { put(it, endpoint) }
        if (local) {
            config["source"] = JsonPrimitive("local")
            if ("commandArgs" in config || arguments.isNotEmpty()) config["commandArgs"] = JsonArray(arguments.map(::JsonPrimitive))
        }
        if (config.isNotEmpty() || "config" in result) result["config"] = JsonObject(config)
        if (supportsVariables && ("environment" in result || variables.any { !it.blank })) {
            val existing = before?.get("environment").arr().orEmpty()
            result["environment"] = JsonArray(variables.filterNot { it.blank }.map { variable ->
                val old = existing.getOrNull(variable.id).obj()
                if (variable.keeps) {
                    require(old != null && old["name"].str() == variable.savedAs)
                    if (old["sensitive"].bool() == true && !old["value"].str().isNullOrEmpty()) {
                        return@map JsonObject(old + ("value" to JsonPrimitive("")) + ("valueRedacted" to JsonPrimitive(true)))
                    }
                    return@map old
                }
                JsonObject(old.orEmpty() - "secret" - "valueRedacted" + mapOf(
                    "name" to JsonPrimitive(variable.name.trim()),
                    "value" to (variable.store?.reference(variable.value) ?: JsonPrimitive(variable.value)),
                    "sensitive" to JsonPrimitive(variable.secret),
                ))
            })
        }
        return JsonObject(result)
    }

    companion object {
        /** A future schema is still usable in the app. It simply can't be edited by this form. */
        fun edit(provider: ServerProvider, stored: JsonObject?): AgentDraft? {
            if (provider.driver !in instanceDrivers) return null
            if (stored != null && stored["driver"].str() != provider.driver) return null
            if (stored == null && (provider.instanceId != provider.driver || provider.driver == AcpDriver)) return null
            val before = stored ?: JsonObject(mapOf("driver" to JsonPrimitive(provider.driver), "enabled" to JsonPrimitive(provider.enabled)))
            val config = before["config"].obj() ?: if ("config" !in before) JsonObject(emptyMap()) else return null
            val environment = before["environment"].arr() ?: if ("environment" !in before) emptyList() else return null
            val args = config["commandArgs"].arr() ?: if ("commandArgs" !in config) emptyList() else return null
            val name = before["displayName"].str() ?: provider.agentName
            val managed = provider.driver == "codex" && config["setupMode"].str() == "managed"
            val draft = AgentDraft(provider.driver, if (managed) name.removePrefix(SubscriptionPrefix) else name, before, managed)
            return draft.copy(
                accent = before["accentColor"].str().orEmpty(),
                command = config[draft.commandKey].str().orEmpty(), folder = config["homePath"].str().orEmpty(),
                nested = config["shadowHomePath"].str().orEmpty(), launch = config["launchArgs"].str().orEmpty(),
                endpoint = draft.endpointKey?.let { config[it].str() }.orEmpty(),
                arguments = args.map { it.str() ?: return null },
                variables = if (!draft.supportsVariables) emptyList() else environment.mapIndexed { index, value ->
                    val row = value.obj() ?: return null
                    val key = row["name"].str() ?: return null
                    val kept = (row["sensitive"].bool() == true && !row["value"].str().isNullOrEmpty()) ||
                        row["valueRedacted"].bool() == true || row["secret"].obj() != null || row["value"].obj() != null
                    val text = if (kept) "" else row["value"].str() ?: return null
                    ToolVariable(index, key, text, kept || row["sensitive"].bool() == true, key.takeIf { kept })
                },
            )
        }
    }
}

/** Only this project's entry is replaced. Keep other provider and project options, including unknown ones. */
internal fun JsonObject.agentProjectPatch(project: String, id: String, enabled: Boolean?): JsonObject {
    val previous = this["projectSettingsOverrides"].obj()?.get(project).obj().orEmpty()
    val agents = previous["providerInstances"].obj().orEmpty()
    val original = agents[id].obj().orEmpty()
    val changed = if (enabled == null) original - "enabled" else original + ("enabled" to JsonPrimitive(enabled))
    val entries = if (changed.isEmpty()) agents - id else agents + (id to JsonObject(changed))
    val row = if (entries.isEmpty()) previous - "providerInstances" else previous + ("providerInstances" to JsonObject(entries))
    return change("projectSettingsOverrides", change(project, if (row.isEmpty()) JsonNull else JsonObject(row)))
}
