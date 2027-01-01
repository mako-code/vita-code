package dev.mako.vita.code.data

import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonObject

/**
 * Only this phone knows which pairing and project supplied a quote. Never infer that from a URL
 * in somebody's message. The wire record stays unchanged, and the original excerpt can always be
 * read, even after its shortcut has expired. Routes here contain identifiers, never comment text.
 */
class ReviewSources(private val graph: Graph) {
    private val sources = pref("reviewSources", emptyMap<String, Map<String, Route>>())

    @Volatile private var routes = graph.prefs[sources]

    private fun save(next: Map<String, Map<String, Route>>) {
        routes = next
        graph.prefs[sources] = next
    }

    private fun key(record: JsonObject): String? {
        if (record["kind"].str() != "review-comment") return null
        val id = record["contextId"].str()?.takeIf { it.isNotBlank() && it.length <= 128 } ?: return null
        val section = record["sectionId"].str()?.takeIf { it.isNotBlank() && it.length <= 4096 } ?: return null
        return "${id.length}:$id$section"
    }

    @Synchronized
    fun keep(machine: EnvironmentConnection, record: JsonObject, route: Route) {
        val id = key(record) ?: return
        if (graph.environments.find(machine.id) !== machine || route !is Route.Issue && route !is Route.PullRequest) return
        val pairing = machine.saved.pairing
        val next = LinkedHashMap(routes[pairing].orEmpty())
        next[id] = route
        while (next.size > 200) next.remove(next.keys.first())
        save(routes + (pairing to next))
    }

    fun find(machine: EnvironmentConnection, project: String?, record: JsonObject): Route? {
        val id = key(record) ?: return null
        if (graph.environments.find(machine.id) !== machine || machine.link.value != Link.Online ||
            machine.chatAccess.value == null || !machine.may(Scope.OrchestrationRead) || project == null
        ) return null
        val shell = machine.shell.value
        if (!shell.live || shell.projects[project]?.let { it.archivedAt == null } != true) return null
        val source = routes[machine.saved.pairing]?.get(id)
        val server = machine.descriptor.value ?: return null
        return when (source) {
            is Route.PullRequest -> source.takeIf { server.has("pullRequests") && it.environmentId == machine.id && it.projectId == project }
            is Route.Issue -> source.takeIf { server.has("issues") && it.environmentId == machine.id && it.projectId == project }
            else -> null
        }
    }

    @Synchronized internal fun retain(pairings: Set<String>) {
        if (routes.keys.any { it !in pairings }) save(routes.filterKeys { it in pairings })
    }
}
