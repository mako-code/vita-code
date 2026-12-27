package dev.mako.vita.code.update

import dev.mako.vita.code.BuildConfig
import dev.mako.vita.code.VitaApp
import dev.mako.vita.code.connect.phaseOf
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.settings.UpdateMode
import dev.mako.vita.code.settings.UpdateProblem
import dev.mako.vita.code.thread.AloudService
import dev.mako.vita.code.ui.OpenPages
import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Shell
import kotlinx.serialization.Serializable

/** Saved-instance bundles are deliberately discarded across versions. Only the same safe routes as OpenPages return. */
@Serializable
internal data class UpdatePlace(val from: Int, val place: Place, val pages: OpenPages.Kept, val writing: Boolean) {
    companion object {
        fun capture(place: Place, pages: OpenPages.Kept, unfinished: Boolean = false) = UpdatePlace(BuildConfig.VERSION_CODE, place, pages.returning(),
            unfinished || pages.writes || pages.all.any { it is Route.NewThread })
    }
}

/** Include helper and child threads even if they have no row in the notification. */
internal fun Shell.working(): Boolean = !live || (threads.values.asSequence() + helpers.values.asSequence()).any {
    it.activeRunId != null || it.pendingRuntimeRequest != null || it.hasActionableProposedPlan || it.runningSubagentCount > 0 ||
        it.pendingBackgroundTasks.isNotEmpty() || phaseOf(it)?.finished == false
}

internal fun occupied(outside: Boolean, reading: Boolean, outboxIdle: Boolean, uploadsIdle: Boolean, online: List<Shell>?): Boolean =
    outside || reading || !outboxIdle || !uploadsIdle || online == null || online.any { it.working() }

internal fun VitaApp.occupied() = occupied(outside, AloudService.running.value, graph.outbox.idle, graph.uploads.idle,
    graph.environments.connections.value?.mapNotNull { connection ->
        connection.shell.value.takeIf { it.live || connection.link.value == Link.Online || connection.link.value == Link.Connecting }
    })

/** Recheck on the main thread immediately before commit. Copying an APK can take seconds. */
internal fun canCommit(
    automatic: Boolean, mode: UpdateMode, inFront: Boolean, recording: Boolean, saved: UpdatePlace?, current: UpdatePlace?, busy: Boolean = false,
): Boolean {
    if (recording) throw Refused(UpdateProblem.Recording)
    if (!automatic) return inFront && current != null && current == saved
    return !busy && mode == UpdateMode.Wifi && !inFront && saved?.writing != true && (current == null || current == saved)
}

private const val Screen = "update-place"

internal fun Graph.keepPlace(place: UpdatePlace) = vault.save(Screen, UpdatePlace.serializer()) { place }

internal fun Graph.lastPlace(): UpdatePlace? =
    if (vault.exists(Screen)) vault.read(Screen, UpdatePlace.serializer()) else null

internal fun Graph.afterUpdate(): UpdatePlace? {
    val kept = lastPlace()?.takeIf { it.from < BuildConfig.VERSION_CODE } ?: return null
    vault.delete(Screen)
    return kept
}
