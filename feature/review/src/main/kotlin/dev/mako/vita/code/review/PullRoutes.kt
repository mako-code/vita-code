package dev.mako.vita.code.review

import android.net.Uri
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.PullRequestRouting
import dev.mako.vita.code.data.pullRequestRouting
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.review.PullRouter
import dev.mako.vita.protocol.review.RoutePeer
import dev.mako.vita.protocol.review.RouteTrust
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The user's computers as places a pull request can be read and changed through. */
class PullRoutes(private val graph: Graph) {
    private val router = PullRouter(graph.scope) { graph.environments.connections.value.orEmpty().filter { it.saved.enabled }.map(::Peer) }

    suspend fun call(connection: EnvironmentConnection, method: String, payload: JsonElement): JsonElement = router.call(Peer(connection), method, payload)

    private inner class Peer(private val connection: EnvironmentConnection) : RoutePeer {
        override val id get() = connection.id
        override val online get() = connection.link.value == Link.Online
        override val session get() = connection.descriptor.value
        override val local get() = Uri.parse(connection.baseUrl).host in setOf("localhost", "127.0.0.1", "::1", "[::1]")
        override val trust get() = when (graph.prefs.pullRequestRouting(connection.saved)) {
            PullRequestRouting.Off -> RouteTrust.Off
            PullRequestRouting.Read -> RouteTrust.Read
            // Without the scope the computer would refuse, and the change would be lost on the way.
            PullRequestRouting.ReadAndAct -> if (connection.scopes.value?.contains(Scope.SourceControlWrite.wire) == false) RouteTrust.Read else RouteTrust.Act
        }

        override fun serves(method: String) = connection.descriptor.value?.let { it.has("pullRequests") && (method != "pullRequests.checks" || it.has("pullRequestChecks")) } == true
        override suspend fun call(method: String, payload: JsonElement) = connection.call(method, payload)
    }
}

/** Like [EnvironmentConnection.call]. Pull requests may take the way through another computer. */
suspend fun EnvironmentConnection.request(method: String, payload: JsonElement = JsonObject(emptyMap())): JsonElement {
    val routes = ReviewStore.current?.routes
    return if (routes != null && method.startsWith("pullRequests.")) routes.call(this, method, payload) else call(method, payload)
}
