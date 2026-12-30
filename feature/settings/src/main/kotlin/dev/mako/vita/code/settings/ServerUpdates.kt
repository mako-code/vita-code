package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.EnvironmentConnection.PermissionCheck
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Why T3 Code on a computer is not updated with the others. [detail] is an organization, or the computer's own words. */
internal data class UpdateSkip(val why: Why, val detail: String? = null) {
    enum class Why(val text: Int) {
        Away(R.string.bulk_away), Loading(R.string.bulk_loading), TooOld(R.string.bulk_too_old), Unsure(R.string.bulk_unsure),
        NotAllowed(R.string.settings_no_maintain), Busy(R.string.bulk_busy), Managed(R.string.settings_updates_denied), StableOnly(R.string.bulk_stable_only),
        ByHand(R.string.settings_update_by_hand), ByDesktop(R.string.settings_update_by_desktop), Refused(R.string.bulk_refused), Changed(R.string.bulk_changed),
        NotFound(R.string.settings_check_failed), TimedOut(R.string.settings_check_timeout),
    }
}

/** One computer that can be updated: from [version], which it runs, to [target], the newest on its own channel. */
internal data class ServerUpdate(val connection: EnvironmentConnection, val label: String, val version: String, val target: String, val desktop: Boolean) {
    val id: String get() = connection.id
}

internal data class UpdateIssue(val id: String, val label: String, val skip: UpdateSkip)

/** How the update of one computer ended. */
internal sealed interface UpdateEnd {
    data class Updated(val version: String) : UpdateEnd

    /** Somebody else had updated it before its turn came. */
    data object Already : UpdateEnd
    data class Skipped(val skip: UpdateSkip) : UpdateEnd

    /** [message] is the computer's own words, or null when it did not come back. */
    data class Failed(val message: String?) : UpdateEnd

    val worked: Boolean get() = this is Updated || this == Already
}

internal sealed interface BulkUpdate {
    data object Idle : BulkUpdate

    /** Each look is its own, so that a late answer never takes the place of a newer one. */
    class Looking : BulkUpdate

    /** What could be updated. Nothing is sent before the user has agreed to exactly this. */
    data class Offer(val plan: List<ServerUpdate>, val issues: List<UpdateIssue>) : BulkUpdate
    data class Run(val plan: List<ServerUpdate>, val issues: List<UpdateIssue>, val ends: Map<String, UpdateEnd> = emptyMap()) : BulkUpdate {
        val over: Boolean get() = ends.size == plan.size
        val updated: Int get() = ends.values.count { it is UpdateEnd.Updated }
        val failed: Int get() = ends.values.count { !it.worked }
    }
}

private val Restartable = setOf("boot-service", "respawn")

/** Why T3 Code there can't be updated from here now, whatever the new version is. */
private fun Machine.unavailable(busy: Boolean): UpdateSkip? = when {
    (link as? Link.Blocked)?.problem?.trouble == LinkTrouble.MachineOutdated -> UpdateSkip(UpdateSkip.Why.TooOld)
    link != Link.Online -> UpdateSkip(UpdateSkip.Why.Away)
    config?.serverVersion == null -> UpdateSkip(UpdateSkip.Why.Loading)
    granted == null -> UpdateSkip(UpdateSkip.Why.Unsure)
    !may(Scope.EnvironmentMaintain) -> UpdateSkip(UpdateSkip.Why.NotAllowed)
    busy -> UpdateSkip(UpdateSkip.Why.Busy)
    else -> null
}

/** Why this computer can't be moved to [target] from here, or null when it can. The server would refuse most of these, too. */
internal fun Machine.updateSkip(target: String, busy: Boolean): UpdateSkip? {
    unavailable(busy)?.let { return it }
    val capabilities = config.capabilities()
    val method = capabilities["serverSelfUpdate"].str()
    val desktop = method == "desktop-managed"
    val managed = policy
    val limits = managed?.limits?.get("updates").obj()
    if (limits?.get("mode").str() == "off") return UpdateSkip(UpdateSkip.Why.Managed, managed?.organization)
    // A desktop app picks the version itself, by the same policy.
    if (!desktop && limits?.get("allowNightly").bool() == false && releaseChannel(target) != "stable") return UpdateSkip(UpdateSkip.Why.StableOnly, managed?.organization)
    if (desktop && !capabilities.updatesItself()) return UpdateSkip(UpdateSkip.Why.ByDesktop)
    if (!desktop && method !in Restartable) return UpdateSkip(UpdateSkip.Why.ByHand)
    return config?.refusedUpdates?.firstOrNull { it.targetVersion == target }?.let { UpdateSkip(UpdateSkip.Why.Refused, it.reason) }
}

private val Machine.desktopManaged: Boolean get() = config.capabilities()["serverSelfUpdate"].str() == "desktop-managed"

private sealed interface Look {
    data class Newer(val version: String) : Look
    data object Newest : Look
    data class Failed(val why: UpdateSkip.Why) : Look
}

private suspend fun look(version: String, find: suspend (String) -> String?): Look = try {
    withTimeout(20_000) { find(version) }?.let(Look::Newer) ?: Look.Newest
} catch (_: TimeoutCancellationException) {
    Look.Failed(UpdateSkip.Why.TimedOut)
} catch (error: CancellationException) {
    throw error
} catch (_: Exception) {
    Look.Failed(UpdateSkip.Why.NotFound)
}

/**
 * The connected computers with a newer version on their own channel, and those that can't take it. A computer that is
 * switched off is left out. [find] is asked once for each version.
 */
internal suspend fun findServerUpdates(machines: List<Machine>, busy: (String) -> Boolean, find: suspend (String) -> String?): BulkUpdate.Offer = coroutineScope {
    val looks = machines.filter { it.ready }.mapNotNull { it.config?.serverVersion }.distinct().associateWith { version -> async { look(version, find) } }
    val plan = ArrayList<ServerUpdate>()
    val issues = ArrayList<UpdateIssue>()
    for (machine in machines) {
        if (machine.link == Link.Off) continue
        fun leave(skip: UpdateSkip) { issues += UpdateIssue(machine.id, machine.label, skip) }
        val version = machine.config?.serverVersion
        if (!machine.ready || version == null) {
            leave(machine.unavailable(false) ?: UpdateSkip(UpdateSkip.Why.Loading))
            continue
        }
        when (val found = looks.getValue(version).await()) {
            Look.Newest -> Unit
            is Look.Failed -> leave(UpdateSkip(found.why))
            is Look.Newer -> machine.updateSkip(found.version, busy(machine.id))?.let(::leave) ?: plan.add(ServerUpdate(machine.connection, machine.label, version, found.version, machine.desktopManaged))
        }
    }
    BulkUpdate.Offer(plan, issues)
}

/** Updates T3 Code on every computer that can take it. This goes on after its sheet is closed, each update by [MachineUpdates]. */
internal class ServerUpdates private constructor(private val graph: Graph) {
    private val _state = MutableStateFlow<BulkUpdate>(BulkUpdate.Idle)
    val state: StateFlow<BulkUpdate> = _state.asStateFlow()
    private val updates = MachineUpdates.of(graph)

    /** The newest version on the channel of the one given, or null when there is nothing newer. */
    internal var find: suspend (String) -> String? = { findUpdate(graph.environments.http, it) }

    private fun busy(id: String) = updates.states.value[id]?.running == true

    /** The computer at this moment. What it allowed counts only once this connection has confirmed it. */
    private fun EnvironmentConnection.now() = Machine(this, link.value, config.value, scopes.value.takeIf { permissionCheck.value == PermissionCheck.Idle }, emptyMap())

    /** Looks what there is, unless updates run. */
    fun look() {
        val mine = BulkUpdate.Looking()
        val before = _state.getAndUpdate { if (it is BulkUpdate.Run && !it.over) it else mine }
        if (before is BulkUpdate.Run && !before.over) return
        graph.scope.launch {
            _state.compareAndSet(mine, findServerUpdates(graph.environments.connections.value.orEmpty().map { it.now() }, ::busy, find))
        }
    }

    /** Begins with what the user agreed to. False when that is not what is offered any more. */
    fun start(offer: BulkUpdate.Offer): Boolean {
        if (offer.plan.isEmpty() || !_state.compareAndSet(offer, BulkUpdate.Run(offer.plan, offer.issues))) return false
        for (one in offer.plan) graph.scope.launch {
            val end = attempt { update(one) }.getOrElse { UpdateEnd.Failed(it.message) }
            _state.update { if (it is BulkUpdate.Run) it.copy(ends = it.ends + (one.id to end)) else it }
        }
        return true
    }

    /** The result was read. */
    fun read() = _state.update { if (it is BulkUpdate.Run && it.over) BulkUpdate.Idle else it }

    /** Looks at the computer again first, since anything can have changed while the question stood there. */
    private suspend fun update(one: ServerUpdate): UpdateEnd {
        if (graph.environments.find(one.id) !== one.connection) return UpdateEnd.Skipped(UpdateSkip(UpdateSkip.Why.Changed))
        val machine = one.connection.now()
        if (machine.ready && machine.config?.serverVersion?.let { compareVersions(it, one.target) >= 0 } == true) return UpdateEnd.Already
        machine.updateSkip(one.target, busy(one.id))?.let { return UpdateEnd.Skipped(it) }
        if (machine.desktopManaged != one.desktop) return UpdateEnd.Skipped(UpdateSkip(UpdateSkip.Why.Changed))
        if (!updates.start(one.connection, one.target, outdated = false)) return UpdateEnd.Skipped(UpdateSkip(UpdateSkip.Why.Busy))
        return updates.states.mapNotNull {
            when (val state = it[one.id]) {
                is UpdateState.Done -> UpdateEnd.Updated(state.version)
                is UpdateState.Failed -> UpdateEnd.Failed(state.message)
                else -> null
            }
        }.first()
    }

    companion object {
        fun of(graph: Graph): ServerUpdates = graph.kept(ServerUpdates::class.java) { ServerUpdates(graph) }
    }
}
