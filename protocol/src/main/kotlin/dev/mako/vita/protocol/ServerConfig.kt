package dev.mako.vita.protocol

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** Something an agent knows how to do. The user names it with `$`. */
data class AgentSkill(
    val name: String,
    val displayName: String? = null,
    val description: String? = null,
    val shortDescription: String? = null,
    val path: String? = null,
    val enabled: Boolean = true,
    /** False for one that only agents may use. */
    val userInvocable: Boolean = true,
) {
    val usable: Boolean get() = enabled && userInvocable
}

data class AgentCommand(val name: String, val description: String? = null)

/** What a model lets the user choose, as its provider describes it. See [ModelOption] for how it stands. */
data class OptionDescriptor(
    val id: String,
    val label: String?,
    val description: String?,
    val select: Boolean,
    val reasoning: Boolean,
    val typedOnly: Set<String>,
    val choices: List<ModelOption.Choice>,
    val current: JsonPrimitive?,
)

data class ServerModel(
    val slug: String,
    val name: String = slug,
    val shortName: String? = null,
    val subProvider: String? = null,
    val isDefault: Boolean = false,
    val isLegacy: Boolean = false,
    val isCustom: Boolean = false,
    val takesAudio: Boolean = false,
    val aliases: List<String> = emptyList(),
    /** Null when the provider says nothing about options. */
    val options: List<OptionDescriptor>? = null,
    /** False for one that runs in threads but can't write titles and other short texts. */
    val writesText: Boolean = true,
)

/** A coding agent's account on a server, with what it offers. */
data class ServerProvider(
    val instanceId: String,
    val driver: String = instanceId,
    val displayName: String? = null,
    val accentColor: String? = null,
    val enabled: Boolean = true,
    val installed: Boolean = true,
    val available: Boolean = true,
    val status: String? = null,
    val message: String? = null,
    val unavailableReason: String? = null,
    val version: String? = null,
    val auth: Auth = Auth(),
    val setup: Setup? = null,
    val models: List<ServerModel> = emptyList(),
    /** These are from an earlier check. */
    val modelsRetained: Boolean = false,
    val backends: List<Backend>? = null,
    /** Models that wait for an update of the provider's tool: slug and name. */
    val gated: List<Pair<String, String>> = emptyList(),
    val modes: List<String>? = null,
    /** Accounts of one group go on with each other's sessions. */
    val continuation: String? = null,
    val commands: List<AgentCommand> = emptyList(),
    val skills: List<AgentSkill> = emptyList(),
    val folders: List<Folder> = emptyList(),
    val limits: LimitReport? = null,
    val newer: Newer? = null,
    val compatibility: Compatibility? = null,
    val update: Update? = null,
    val toolFailures: List<ToolFailure> = emptyList(),
    val supportsTextGeneration: Boolean = true,
    /** A local command can already be newer than the running server. */
    val installedVersion: String? = null,
    val hasRuntimePaths: Boolean = false,
    val nativeSessions: NativeSessions? = null,
    val configurableProviders: Boolean = false,
    /** Whether it can read a checkout while it writes a text, which review guides need. Older servers don't say. */
    val investigatesCheckout: Boolean = true,
) {
    data class Auth(
        val status: String? = null,
        val type: String? = null,
        val email: String? = null,
        val label: String? = null,
        val workspaceId: String? = null,
        val endpoint: String? = null,
        val canLogout: Boolean? = null,
        val sharesPlan: Boolean = false,
        val action: AcpSignIn? = null,
        val profileId: String? = null,
    )
    data class Setup(val canAuthenticate: Boolean?, val documentationUrl: String?, val canInstall: Boolean = false)
    data class NativeSessions(val list: Boolean, val load: Boolean, val resume: Boolean, val delete: Boolean)
    data class Backend(val id: String?, val name: String?, val unavailableReason: String?)

    /** What is different in one folder. */
    data class Folder(val cwd: String, val commands: List<AgentCommand>?, val skills: List<AgentSkill>?, val models: List<ServerModel>?)
    data class Newer(
        val status: String?, val latest: String?, val canUpdate: Boolean,
        val canInstallVersion: Boolean = false, val command: String? = null,
    )
    data class Compatibility(
        val status: String?, val latestStatus: String?, val message: String?, val recommended: String? = null,
    )
    data class Update(val status: String?, val message: String?)

    /** An MCP server this agent could not start. [threadId] is the thread whose agent asks for a sign-in to it. */
    data class ToolFailure(val name: String, val definedBy: String?, val projectId: String?, val canDisable: Boolean, val threadId: String?)

    val signedIn: Boolean get() = auth.status == "authenticated"

    /** Its first check is not done yet, also after its settings were changed. Until then it reads as not installed. */
    val unchecked: Boolean get() = !installed && status == "warning" && auth.status == "unknown"
}

/** One account behind a hub. [models] are those it serves, null when it does not say. */
data class HubAccount(val id: String, val driver: String, val email: String?, val plan: String?, val workspaceId: String?, val models: List<String>?, val limits: LimitReport)

/** Something that spends or reports several accounts at once. */
data class LimitHub(
    val id: String, val kind: String, val label: String, val endpoint: String?, val origin: String?, val checkedAt: String,
    val accounts: List<HubAccount>, val quotas: List<QuotaAccount>, val unread: List<String>, val error: String?,
)

/** What an administrator decided. The limits have many shapes, so whoever asks for one reads it. */
data class ServerPolicy(val organization: String?, val supportUrl: String?, val locked: List<String>, val limits: JsonObject)

/** The last time the server stood still for long. */
data class ServerStall(val durationMs: Long, val load: Double?, val cores: Long)

/** A version of T3 Code this server won't install until it restarts, and why in its own words. */
data class UpdateRefusal(val targetVersion: String, val reason: String)

/**
 * What the app uses of a server's configuration. It is read once, and what the server sent is let go: as JSON it is
 * several megabytes for one computer. Take the part you need rather than the whole, since a part that did not change
 * stays the same object. [settings] stay as they came, because the settings pages show and change them by their names.
 */
data class ServerConfig(
    val providers: List<ServerProvider> = emptyList(),
    val settings: JsonObject = JsonObject(emptyMap()),
    val policy: ServerPolicy? = null,
    val capabilities: JsonObject = JsonObject(emptyMap()),
    val serverVersion: String? = null,
    /** The folder for threads without a project. */
    val scratchRoot: String? = null,
    val newProjectsRoot: String? = null,
    val pastedSecretFiles: Boolean = false,
    val editors: List<String> = emptyList(),
    /** The server's own addresses. Null when it names none. */
    val endpoints: List<ReportedEndpoint>? = null,
    val hubs: List<LimitHub> = emptyList(),
    val stall: ServerStall? = null,
    internal val profiles: Map<String, List<OptionDescriptor>> = emptyMap(),
    val secretReferences: Boolean = false,
    val secretRequestReferences: Boolean = false,
    /** Null on old hosts that advertised this only in the environment descriptor. */
    val pastedSecretReferences: Boolean? = null,
    val refusedUpdates: List<UpdateRefusal> = emptyList(),
) {
    /** What usage and limits are read from. */
    val limits: LimitFacts get() = LimitFacts(providers, hubs)

    /** What an agent may do in a new task of [projectId] when nobody chose it. The project's own setting wins over the machine's. */
    fun defaultRuntimeMode(projectId: String?): String =
        settings["projectSettingsOverrides"].obj()?.get(projectId.orEmpty()).obj()?.get("defaultRuntimeMode").str() ?: settings["defaultRuntimeMode"].str() ?: "full-access"

    /** Whether an agent here may write for the user. Asked often. */
    val hasWriter: Boolean get() = writers.isNotEmpty()

    /** The models that may, by [HelperModels.key]. */
    val writers: Set<String> by lazy { HelperModels.offered(ModelCatalog.of(this, null, null)).filter { !it.legacy }.mapTo(HashSet(), HelperModels::key) }

    /** A project override replaces the computer default. An explicit null clears it.
     * Once settings have migrated, the old project row may still carry an obsolete choice. */
    fun defaultModel(project: ProjectShell?, catalog: ModelCatalog): ModelSelection? {
        fun read(value: JsonElement?) = value.obj()?.let {
            runCatching { WireJson.decodeFromJsonElement(ModelSelection.serializer(), it) }.getOrNull()
        }
        val computer = read(settings["defaultModelSelection"])
        if (project == null) return computer
        val override = settings["projectSettingsOverrides"].obj()?.get(project.id).obj()
        val local = when {
            override != null && "defaultModelSelection" in override -> read(override["defaultModelSelection"]) ?: return null
            settings["projectSettingsFolded"].bool() == true -> null
            else -> project.defaultModelSelection
        } ?: return computer
        // A disabled or hidden project model should not displace a usable computer default.
        val model = catalog.model(local) ?: return computer
        return if (!model.hidden && !model.legacy && catalog.problem(local) == null) local else computer
    }

    /** What takes the place of a default model whose account has used up its limit. */
    val fallbackModel: ModelSelection? get() = settings["fallbackModelSelection"].obj()?.let { runCatching { WireJson.decodeFromJsonElement(ModelSelection.serializer(), it) }.getOrNull() }

    /**
     * Where a task in [project] works that was written before these settings were known. As on the page for new tasks, what
     * the user chose stays, and a project that was only just created has nothing to branch from yet.
     */
    fun settled(place: TaskPlace, project: ProjectShell, hasThreads: Boolean): TaskPlace {
        if (place.branchChosen || place.worktreePath != null || place.pullRequest != null) return place
        val own = settings["projectSettingsOverrides"].obj()?.get(project.id).obj()
        val created = !hasThreads && newProjectsRoot != null && project.workspaceRoot.trimEnd('/').substringBeforeLast('/') == newProjectsRoot.trimEnd('/')
        val mode = own?.get("defaultThreadEnvMode").str() ?: project.defaultThreadEnvMode ?: if (created) "local" else settings["defaultThreadEnvMode"].str() ?: return place
        if (mode != "worktree") return place.copy(newWorktree = false, branch = null, fromRemote = false)
        if (!place.newWorktree && project.repositoryIdentity == null) return place
        return place.copy(newWorktree = true, fromRemote = (own?.get("newWorktreesStartFromOrigin") ?: settings["newWorktreesStartFromOrigin"]).bool() ?: place.fromRemote)
    }

    companion object {
        /** Reads what a server sent whole. What it still says as in [before] stays the same object. */
        fun of(sent: JsonObject, before: ServerConfig? = null): ServerConfig {
            val known = KnownParts(before)
            val profiles = known.same(sent["modelCapabilityProfiles"].obj().orEmpty().mapValues { (_, list) -> options(list) })
            val environment = sent["environment"].obj()
            val stores = sent["featureFlags"].obj()?.get("secretProviders").bool()
            return ServerConfig(
                providers = known.providers(sent["providers"], profiles),
                settings = known.settings(sent["settings"]),
                policy = sent["managedPolicy"].obj()?.let { ServerPolicy(it["organization"].str(), it["supportUrl"].str(), it["lockedSettings"].strings().orEmpty(), it["limits"].obj() ?: Nothing) }?.let { if (it == before?.policy) before.policy else it },
                capabilities = (environment?.get("capabilities").obj() ?: Nothing).let { if (it == before?.capabilities) before.capabilities else it },
                serverVersion = environment?.get("serverVersion").str(),
                scratchRoot = sent["scratchWorkspaceRoot"].str(), newProjectsRoot = sent["newProjectsRoot"].str(),
                pastedSecretFiles = sent["pastedSecretFiles"].bool() == true,
                secretReferences = stores == true && sent["secretReferences"].bool() == true,
                secretRequestReferences = stores == true && sent["secretRequestReferences"].bool() == true,
                pastedSecretReferences = if (stores == null && "pastedSecretReferences" !in sent) null
                else stores == true && sent["pastedSecretReferences"].bool() == true,
                editors = sent["availableEditors"].strings().orEmpty(), endpoints = endpoints(sent["directEndpoints"]),
                // Told apart from the rest, so a new whole must not drop them.
                hubs = if ("usageLimitSources" in sent) known.same(hubs(sent["usageLimitSources"])) else before?.hubs.orEmpty(),
                stall = sent["lastEventLoopStall"].obj()?.let { ServerStall(it["durationMs"].long() ?: 0, (it["loadAverage"] as? JsonPrimitive)?.doubleOrNull, it["cpuCount"].long() ?: 1) },
                profiles = profiles,
                refusedUpdates = refusals(sent["refusedUpdates"]),
            ).let { if (it == before) before else it }
        }
    }
}

/** The agents' accounts and the hubs of one computer. */
data class LimitFacts(val providers: List<ServerProvider> = emptyList(), val hubs: List<LimitHub> = emptyList())

/** Applies one event of a server's configuration stream. */
fun applyConfigEvent(current: ServerConfig?, event: JsonObject): ServerConfig? {
    val type = event["type"].str()
    if (type == "snapshot") return ServerConfig.of(event["config"].obj() ?: return current, current)
    val payload = event["payload"].obj()
    if (current == null || payload == null) return current
    return when (type) {
        "providerStatuses" -> if ("providers" !in payload) current else current.copy(providers = KnownParts(current).providers(payload["providers"], current.profiles))
        "providerStatusDeltas" -> if ("providers" !in payload) current else current.copy(providers = KnownParts(current).providers(payload["providers"], current.profiles, partly = true))
        "checkStampsUpdated" -> current.checked(payload)
        "settingsUpdated" -> if ("settings" !in payload) current else current.copy(settings = KnownParts(current).settings(payload["settings"]))
        "usageLimitSourcesUpdated" -> if ("sources" !in payload) current else current.copy(hubs = hubs(payload["sources"]))
        "discoveryUpdated" -> current.copy(
            editors = if ("availableEditors" in payload) payload["availableEditors"].strings().orEmpty() else current.editors,
            endpoints = if ("directEndpoints" in payload) endpoints(payload["directEndpoints"]) else current.endpoints,
            refusedUpdates = if ("refusedUpdates" in payload) refusals(payload["refusedUpdates"]) else current.refusedUpdates,
        )
        else -> current
    }.let { if (it == current) current else it }
}

/** A look that found nothing new only says when it was. */
private fun ServerConfig.checked(stamps: JsonObject): ServerConfig {
    val agents = rows(stamps["providers"]) { it }.associateBy { it["instanceId"].str() }
    val sources = rows(stamps["usageLimitSources"]) { it }.associateBy { it["id"].str() }
    return copy(
        providers = providers.map { one ->
            val at = agents[one.instanceId]?.get("usageLimitsCheckedAt").str()
            if (at == null || one.limits == null) one else one.copy(limits = one.limits.copy(checkedAt = at))
        },
        hubs = hubs.map { hub ->
            val stamp = sources[hub.id] ?: return@map hub
            val seen = rows(stamp["accounts"]) { it }.associate { it["id"].str() to it["checkedAt"].str() }
            val names = hub.accounts.groupingBy { it.id }.eachCount()
            hub.copy(checkedAt = stamp["checkedAt"].str() ?: hub.checkedAt, accounts = hub.accounts.map { one ->
                // Of two accounts with one name nobody can tell which is meant.
                val at = seen[one.id]?.takeIf { names[one.id] == 1 }
                if (at == null) one else one.copy(limits = one.limits.copy(checkedAt = at))
            })
        },
    )
}

/** How strained the computer is after [event]. It is measured all the time, so it is kept apart from what changes seldom. */
fun applyPressureEvent(current: HostPressure?, event: JsonObject): HostPressure? = when (event["type"].str()) {
    "snapshot" -> event["config"].obj()?.let { if ("hostPressure" in it) HostPressure.of(it["hostPressure"]) else current } ?: current
    "hostPressureUpdated" -> event["payload"].obj()?.let(HostPressure::of) ?: current
    else -> current
}

/** Gives back the part that is there already for a new one that says the same, however often a server repeats it. */
private class KnownParts(private val before: ServerConfig?) {
    private val parts = HashMap<Any, Any>()

    init {
        before?.profiles?.let(::same)
        before?.providers?.forEach { provider ->
            same(provider.models); same(provider.commands); same(provider.skills)
            provider.models.forEach(::same); provider.commands.forEach(::same); provider.skills.forEach(::same)
            provider.folders.forEach { folder ->
                same(folder)
                folder.models?.let { all -> same(all); all.forEach(::same) }
                folder.commands?.let { all -> same(all); all.forEach(::same) }
                folder.skills?.let { all -> same(all); all.forEach(::same) }
            }
        }
        before?.hubs?.let(::same)
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> same(part: T): T = parts.getOrPut(part) { part } as T

    fun settings(sent: JsonElement?): JsonObject = (sent.obj() ?: Nothing).let { if (it == before?.settings) before.settings else it }

    /** Rows that come [partly] leave out the lists that are as they were. One that was never here can't do without. */
    fun providers(sent: JsonElement?, profiles: Map<String, List<OptionDescriptor>>, partly: Boolean = false): List<ServerProvider> {
        val old = before?.providers.orEmpty().associateBy { it.instanceId }
        val lists = listOf("models", "slashCommands", "skills")
        val next = rows(sent) { row -> if (partly && row["instanceId"].str() !in old && lists.any { it !in row }) null else provider(row, profiles, old[row["instanceId"].str()].takeIf { partly })?.let { if (it == old[it.instanceId]) old.getValue(it.instanceId) else it } }.once("agents") { it.instanceId }
        return if (next == before?.providers) before.providers else next
    }

    /** [known] has what the row leaves out. */
    private fun provider(row: JsonObject, profiles: Map<String, List<OptionDescriptor>>, known: ServerProvider?): ServerProvider? {
        val id = row["instanceId"].str() ?: return null
        val auth = row["auth"].obj()
        return ServerProvider(
            id, row["driver"].str() ?: id, row["displayName"].str(), row["accentColor"].str(), row["enabled"].bool() != false, row["installed"].bool() != false,
            available = row["availability"].str() != "unavailable", status = row["status"].str(), message = row["message"].str(), unavailableReason = row["unavailableReason"].str(), version = row["version"].str(),
            auth = if (auth == null) ServerProvider.Auth() else ServerProvider.Auth(
                auth["status"].str(), auth["type"].str(), auth["email"].str(), auth["label"].str(), auth["workspaceId"].str(), auth["endpoint"].str(), auth["canLogout"].bool(), auth["subscriptionSharing"].bool() == true,
                if (row["driver"].str() == AcpDriver) AcpSignIn.read(auth["action"].obj()) else null, auth["profileId"].str(),
            ),
            setup = row["setup"].obj()?.let {
                ServerProvider.Setup(it["canAuthenticate"].bool(), it["documentationUrl"].str(), it["canInstall"].bool() == true)
            },
            installedVersion = row["installedVersion"].str(),
            hasRuntimePaths = row["runtimePaths"].obj() != null,
            nativeSessions = row["nativeSessions"].obj()?.let {
                ServerProvider.NativeSessions(it["canList"].bool() == true, it["canLoad"].bool() == true, it["canResume"].bool() == true, it["canDelete"].bool() == true)
            },
            configurableProviders = row["configurableProviders"].bool() == true,
            models = models(row["models"], profiles) ?: known?.models.orEmpty(), modelsRetained = row["modelsRetained"].bool() == true,
            backends = row["subProviders"].arr()?.let { list -> rows(list) { ServerProvider.Backend(it["id"].str(), it["name"].str(), it["unavailableReason"].str()) } },
            gated = rows(row["updateRequiredModels"]) { model -> model["slug"].str().orEmpty().let { it to (model["name"].str() ?: it) } },
            modes = row["supportedRuntimeModes"].strings(), continuation = row["continuation"].obj()?.get("groupKey").str(),
            commands = commands(row["slashCommands"]) ?: known?.commands.orEmpty(), skills = skills(row["skills"]) ?: known?.skills.orEmpty(),
            folders = rows(row["workspaceSnapshots"]) { folder ->
                same(ServerProvider.Folder(folder["cwd"].str() ?: return@rows null, commands(folder["slashCommands"]), skills(folder["skills"]), models(folder["models"], profiles)))
            },
            limits = row["usageLimits"].obj()?.read(LimitReport.serializer()),
            newer = row["versionAdvisory"].obj()?.let {
                ServerProvider.Newer(it["status"].str(), it["latestVersion"].str(), it["canUpdate"].bool() == true, it["canInstallVersion"].bool() == true, it["updateCommand"].str())
            },
            compatibility = row["compatibilityAdvisory"].obj()?.let {
                ServerProvider.Compatibility(it["status"].str(), it["latestVersionStatus"].str(), it["message"].str(), it["recommendedVersion"].str())
            },
            update = row["updateState"].obj()?.let { ServerProvider.Update(it["status"].str(), it["message"].str()) },
            supportsTextGeneration = row["supportsTextGeneration"].bool() != false,
            investigatesCheckout = row["investigatesCheckout"].bool() != false,
            toolFailures = row["mcpStartupFailures"].arr().orEmpty().mapNotNull { it.obj() }.mapNotNull {
                ServerProvider.ToolFailure(it["name"].str() ?: return@mapNotNull null, it["definedBy"].str(), it["projectId"].str(), it["canDisable"].bool() == true, it["signIn"].obj()?.get("threadId").str())
            },
        )
    }

    private fun commands(sent: JsonElement?): List<AgentCommand>? = sent.arr()?.let { list -> same(rows(list) { same(AgentCommand(it["name"].str() ?: return@rows null, it["description"].str())) }.once("commands") { it.name }) }

    private fun skills(sent: JsonElement?): List<AgentSkill>? = sent.arr()?.let { list ->
        same(rows(list) { row ->
            same(AgentSkill(row["name"].str() ?: return@rows null, row["displayName"].str(), row["description"].str(), row["shortDescription"].str(), row["path"].str(), row["enabled"].bool() != false, row["userInvocable"].bool() != false))
        }.once("skills") { it.name })
    }

    private fun models(sent: JsonElement?, profiles: Map<String, List<OptionDescriptor>>): List<ServerModel>? = sent.arr()?.let { list ->
        same(rows(list) { row ->
            val slug = row["slug"].str() ?: return@rows null
            val abilities = row["capabilities"].obj()
            same(ServerModel(
                slug, row["name"].str() ?: slug, row["shortName"].str(), row["subProvider"].str(), row["isDefault"].bool() == true, row["isLegacy"].bool() == true, row["isCustom"].bool() == true,
                row["supportsAudioInput"].bool() == true, row["aliases"].strings().orEmpty(),
                options = abilities?.let { profiles[it["optionProfileId"].str()] ?: same(options(it["optionDescriptors"])) },
                writesText = row["supportsTextGeneration"].bool() != false,
            ))
        }.once("models") { it.slug })
    }
}

private val Nothing = JsonObject(emptyMap())
internal val reasoningIds = setOf("reasoningEffort", "effort", "reasoning", "variant", "reasoning_effort", "thinking_level", "thought_level", "thinking")

private inline fun <T : Any> rows(sent: JsonElement?, read: (JsonObject) -> T?): List<T> = sent.arr().orEmpty().mapNotNull { row -> row.obj()?.let(read) }

private fun refusals(sent: JsonElement?): List<UpdateRefusal> = rows(sent) { UpdateRefusal(it["targetVersion"].str() ?: return@rows null, it["reason"].str() ?: return@rows null) }

private fun JsonElement?.strings(): List<String>? = arr()?.mapNotNull { it.str() }

/** Null when a newer server says it in a way this app can't read. */
private fun <T> JsonObject.read(serializer: DeserializationStrategy<T>): T? = runCatching { WireJson.decodeFromJsonElement(serializer, this) }.getOrNull()

private fun options(sent: JsonElement?): List<OptionDescriptor> = rows(sent) { row ->
    val id = row["id"].str() ?: return@rows null
    OptionDescriptor(
        id, row["label"].str(), row["description"].str(), select = row["type"].str() == "select", reasoning = row["role"].str() == "reasoning" || id in reasoningIds,
        typedOnly = row["promptInjectedValues"].strings().orEmpty().toSet(),
        choices = rows(row["options"]) { ModelOption.Choice(it["id"].str() ?: return@rows null, it["label"].str().orEmpty(), it["description"].str(), it["isDefault"].bool() == true) },
        current = row["currentValue"] as? JsonPrimitive,
    )
}

private fun endpoints(sent: JsonElement?): List<ReportedEndpoint>? = sent.arr()?.let { list -> rows(list) { ReportedEndpoint(it["httpBaseUrl"].str() ?: return@rows null, it["kind"].str()) } }

private fun hubs(sent: JsonElement?): List<LimitHub> = rows(sent) { hub ->
    LimitHub(
        hub["id"].str().orEmpty(), hub["kind"].str().orEmpty(), hub["label"].str().orEmpty(), hub["endpoint"].str(), hub["origin"].str(), hub["checkedAt"].str().orEmpty(),
        accounts = rows(hub["accounts"]) { row ->
            HubAccount(
                row["id"].str() ?: return@rows null, row["driver"].str() ?: return@rows null, row["email"].str(), row["plan"].str(), row["workspaceId"].str(), row["models"].strings(),
                row["usageLimits"].obj()?.read(LimitReport.serializer()) ?: return@rows null,
            )
        },
        quotas = rows(hub["quotaAccounts"]) { it.read(QuotaAccount.serializer()) },
        unread = hub["unreadProviders"].strings().orEmpty(), error = hub["error"].str(),
    )
}

/** What an account is called when nobody named it. */
fun providerName(driver: String): String = knownProviderName(driver) ?: driver.replaceFirstChar { it.uppercase() }

internal fun knownProviderName(driver: String): String? = when (driver) {
    "codex" -> "Codex"
    "claudeAgent" -> "Claude"
    "githubCopilot" -> "GitHub Copilot"
    "cursor" -> "Grok Build"
    "kiro" -> "Kiro"
    "opencode" -> "OpenCode"
    "grok" -> "Grok Build (legacy ACP)"
    "antigravity" -> "Antigravity"
    "pi" -> "Pi"
    "muse" -> "Muse Code"
    "fx" -> "fx"
    "acpRegistry" -> "ACP Registry"
    else -> null
}
