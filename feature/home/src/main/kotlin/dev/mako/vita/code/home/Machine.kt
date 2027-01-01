package dev.mako.vita.code.home

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.data.canReadChats
import dev.mako.vita.code.data.providers
import dev.mako.vita.code.data.settings
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.protocol.EnvironmentDescriptor
import dev.mako.vita.protocol.HostPressure
import dev.mako.vita.protocol.LimitSource
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.threadGroupsEnabled
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.SnoozeSetting
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.collectLimitAccounts
import dev.mako.vita.protocol.str
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.Serializable

/** An allowance that is nearly used up, until it starts anew. */
internal data class TightLimit(val account: String, val used: Int, val resetsAt: Long?)

/** What the list has to know of a computer before that answers, so that its first picture is the right one. */
@Serializable
internal data class KnownMachine(val kind: String = "", val hiddenTags: Set<String>? = null, private val signs: List<KnownAgent> = emptyList()) {
    val agents: List<ServerProvider> by lazy(LazyThreadSafetyMode.NONE) { signs.map { ServerProvider(it.id, it.driver, it.name) } }
}

@Serializable
internal data class KnownAgent(val id: String, val driver: String, val name: String? = null)

/** The parts of a server's settings the list reads. Parsed once for each change of the settings. */
internal class MachineConfig(config: ServerConfig?) {
    val loaded = config != null
    private val settings = config.settings()
    val providers: List<ServerProvider> = config.providers()
    val hiddenTags: Set<String>? = if (settings["hideTaggedThreads"].bool() != true) null else {
        settings["hiddenThreadTags"].arr().orEmpty().mapNotNullTo(HashSet()) { tag -> tag.str()?.trim()?.ifEmpty { null } }.ifEmpty { null }
    }
    /** Chosen by its owner in place of what the machine is. */
    val icon: String? = settings["environmentIcon"].str()
    val scratchRoot: String? = config?.scratchRoot

    private val accounts = config?.let { collectLimitAccounts(listOf(LimitSource("", "", it.limits))) }.orEmpty()

    /** The accounts of which it has said how much is used. They come one after the other, and later than its other answers. */
    val told: Set<String> = accounts.filter { it.limits.windows.isNotEmpty() }.mapTo(HashSet()) { it.name }

    /** The account closest to its limit, when little is left: who, and how much is used. */
    val tightLimit: TightLimit? = accounts
        .flatMap { account -> account.limits.windows.map { TightLimit(account.name, it.usedPercent.toInt(), it.resetMillis) } }.filter { it.used >= 90 }.maxByOrNull { it.used }
    val groups = config?.threadGroupsEnabled == true
    val snoozes: List<SnoozeSetting> = SnoozeSetting.of(settings["snoozePresets"])
    private val limits = config?.policy?.limits
    val guests = settings["guestSharingEnabled"].bool() == true && limits?.get("connect").bool() != false
    val linksMachines = limits?.get("linkedEnvironments").bool() != false
}

/** One paired machine at one moment. */
internal class Machine(
    val connection: EnvironmentConnection,
    val saved: SavedEnvironment,
    val shell: Shell,
    val link: Link,
    private val config: MachineConfig,
    val descriptor: EnvironmentDescriptor?,
    private val scopes: Set<String>?,
    val pressure: HostPressure? = null,
    /** What it said the last time, until it has answered. */
    private val before: KnownMachine? = null,
    /** Somebody has only just begun to look, and it is still on its way. So it counts as it was seen last. */
    val awaited: Boolean = false,
) {
    val id: String get() = saved.id
    val label: String get() = saved.label
    val online: Boolean get() = link == Link.Online
    val connecting: Boolean get() = link == Link.Connecting
    val retrying: Boolean get() = link is Link.Retrying

    /** Switched off by the user. Its rows stay readable, and its silence is wanted. */
    val off: Boolean get() = link == Link.Off
    val loaded: Boolean get() = config.loaded

    /** As far as the list says anything about it. */
    val here: Boolean get() = online || awaited
    val providers: List<ServerProvider> get() = config.providers.ifEmpty { before?.agents.orEmpty() }
    val scratchRoot: String? get() = config.scratchRoot
    val tightLimit: TightLimit? get() = config.tightLimit

    /** Whether it has said how much of the limit of an [account] is used. */
    fun tells(account: String): Boolean = online && account in config.told

    /** Empty until it has said what it is. */
    val kind: String get() = config.icon ?: descriptor?.let { it.platform.machine ?: "server" } ?: before?.kind.orEmpty()
    val snoozes: List<SnoozeSetting> get() = config.snoozes
    val hiddenTags: Set<String>? get() = if (config.loaded) config.hiddenTags else before?.hiddenTags

    /** Until the machine has answered, only what can wait on this phone is offered. */
    val mayReadChats: Boolean get() = scopes.canReadChats()
    val mayOperate: Boolean get() = scopes != null && Scope.OrchestrationOperate.wire in scopes
    val mayTriage: Boolean get() = scopes == null || mayOperate
    val groups: Boolean get() = mayOperate && config.groups
    val mayMove: Boolean get() = mayOperate && config.linksMachines && can("peerLinks", assumed = false)
    val mayShare: Boolean get() = scopes != null && Scope.AccessWrite.wire in scopes && config.guests

    /** Whether it says it is often switched off, like a laptop. Null until it has answered once. */
    val oftenAway: Boolean? get() = descriptor?.let { it.alwaysOn == false }

    fun can(capability: String, assumed: Boolean = true): Boolean = descriptor?.has(capability) ?: assumed

    fun shown(next: Shell, before: KnownMachine?, awaited: Boolean) =
        if (next === shell && !awaited && (before == null || config.loaded)) this else Machine(connection, saved, next, link, config, descriptor, scopes, pressure, before, awaited)

    fun known() = KnownMachine(kind, hiddenTags, config.providers.map { KnownAgent(it.instanceId, it.driver, it.displayName) })
}

internal fun machineIcon(kind: String): String = when (kind) {
    "laptop" -> HomeIcons.Laptop
    "desktop" -> HomeIcons.Desktop
    "mac-mini", "mac-studio" -> HomeIcons.Box
    "server", "linux" -> HomeIcons.Server
    "cloud" -> HomeIcons.Cloud
    else -> Icons.Machine
}

internal fun EnvironmentConnection.machine(): Flow<Machine> {
    var parsed: Pair<ServerConfig?, MachineConfig>? = null
    fun parse(config: ServerConfig?) = parsed?.takeIf { it.first === config }?.second ?: MachineConfig(config).also { parsed = config to it }
    return combine(record, shell, link, config, combine(descriptor, scopes, pressure, ::Triple).distinctUntilChanged()) { record, shell, link, config, (descriptor, scopes, pressure) ->
        val known = parse(config)
        Machine(this, record, shell, link, known, descriptor, scopes, pressure)
    }
}
