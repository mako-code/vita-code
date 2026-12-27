package dev.mako.vita.code.home

import dev.mako.vita.protocol.PullBadge
import dev.mako.vita.protocol.PullRequestLink
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.lately
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val AskAgainMs = 60_000L
private const val MostKept = 500

/** What became of a branch's pull request that its thread carries no saved state for. Asked only for rows on screen. */
internal class PullStates(private val store: HomeStore) {
    val known = MutableStateFlow<Map<String, String>>(emptyMap())
    private val asked = lately<String, Long>(MostKept)

    fun want(environmentId: String, link: PullRequestLink) {
        val project = link.projectId ?: return
        if (link.snapshot != null || store.snapshot.machines[environmentId]?.let { it.online && it.can("pullRequests", assumed = false) } != true) return
        val key = key(environmentId, link)
        val now = System.currentTimeMillis()
        if (now - (asked[key] ?: 0) < AskAgainMs) return
        asked[key] = now
        store.scope.launch {
            val answer = store.changes.ask(environmentId, "pullRequests.summary", buildJsonObject {
                put("projectId", project)
                if (link.host != null) put("host", link.host)
                put("repository", link.repository)
                put("number", link.number)
            }).getOrNull().obj() ?: return@launch
            val state = answer["state"].str() ?: return@launch
            known.update { before -> (before - key).entries.toList().takeLast(MostKept - 1).associate { it.toPair() } + (key to if (state == "open" && answer["isDraft"].bool() == true) "draft" else state) }
        }
    }

    companion object {
        fun key(environmentId: String, link: PullRequestLink) = "$environmentId/${link.projectId}/${link.host.orEmpty()}/${link.repository}#${link.number}"
    }
}

/** The badge with what was asked meanwhile, when the thread itself knows no state. */
internal fun PullBadge.with(states: Map<String, String>, environmentId: String): PullBadge =
    if (link.snapshot != null || count > 1) this else states[PullStates.key(environmentId, link)]?.let { copy(state = it) } ?: this
