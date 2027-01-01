package dev.mako.vita.code.review

import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ThreadRead
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.data.settings
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.HomeMachine
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.hiddenThreads
import dev.mako.vita.protocol.isProviderSubagent
import dev.mako.vita.protocol.isSnoozed
import dev.mako.vita.protocol.review.LinkedThread
import dev.mako.vita.protocol.review.LinkedThreads
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.threadKey
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

@Composable
internal fun AskAboutComment(action: (Origin) -> Unit) {
    val origin = rememberOrigin(22.dp, 0.dp)
    IconButton(Icons.Ask, say(R.string.review_ask_about_comment), Modifier.menuOrigin(origin), tint = Vita.colors.muted) { action(origin) }
}

internal fun EnvironmentConnection.visibleLinks(links: List<LinkedThread>): List<LinkedThread> {
    val settings = config.value.settings()
    if (settings["hideTaggedThreads"].bool() != true) return links
    val tags = settings["hiddenThreadTags"].arr().orEmpty().mapNotNullTo(HashSet()) { it.str()?.trim()?.ifEmpty { null } }
    if (tags.isEmpty()) return links
    val hidden = hiddenThreads(listOf(HomeMachine(id, shell.value.threads, tags)))
    return links.filter { threadKey(id, it.id) !in hidden }
}

internal val Answer<*>.confirmed: Boolean get() = fresh && failure == null && !loading && round == over

/** A link alone does not tell whether the phone can still write in that chat. */
private fun EnvironmentConnection.destinations(place: TaskPlace, linked: Answer<LinkedThreads>): List<LinkedThread> {
    val server = descriptor.value ?: return emptyList()
    val supported = if (place.pullRequest == null) server.has("issueLinkedThreads") else server.capability("threadPullRequestLinkMode").str() == "multiple"
    if (!supported || !linked.confirmed) return emptyList()
    val project = place.projectId
    val rows = shell.value.threads
    val now = System.currentTimeMillis()
    return visibleLinks(linked.value?.threads.orEmpty()).filter { link ->
        val row = rows[link.id] ?: return@filter false
        link.projectId == project && link.archivedAt == null && link.settled != true &&
            row.projectId == project && row.archivedAt == null && row.deletedAt == null &&
            row.settledOverride != "settled" && !row.isSnoozed(now) && !row.isProviderSubagent &&
            row.handoff?.state != "departing" && row.handoff?.state != "departed" && mayKeep(link.id)
    }
}

/** Choose where to write, never send. [record] checks that the reader still sees the same public words. */
internal fun chooseReviewDraft(
    graph: Graph,
    machine: EnvironmentConnection,
    place: TaskPlace,
    linked: Answer<LinkedThreads>,
    navigator: Navigator,
    scope: CoroutineScope,
    menus: Menus,
    origin: Origin?,
    prompt: String,
    source: Route,
    close: () -> Unit = {},
    record: suspend (String) -> JsonObject?,
) {
    val access = machine.chatAccess.value
    val project = machine.shell.value.projects[place.projectId]
    fun ready(): Boolean {
        val scopes = machine.scopes.value
        val shell = machine.shell.value
        return graph.environments.find(place.environmentId) === machine && machine.link.value == Link.Online &&
            access != null && machine.chatAccess.value === access && scopes.allow(Scope.OrchestrationRead) &&
            scopes.allow(Scope.OrchestrationOperate) && shell.live && project != null && project.archivedAt == null &&
            shell.projects[place.projectId] == project
    }
    fun mayStart() = !place.newWorktree || machine.scopes.value.allow(Scope.SourceControlWrite)
    fun changed() = navigator.toast(say(R.string.review_changed_meanwhile))
    fun open(chat: LinkedThread?, read: ThreadRead? = null) {
        scope.launch {
            graph.drafts.awaitLoaded()
            fun allowed() = ready() && graph.drafts.whole && if (chat == null) mayStart()
                else read?.current() == true && chat in machine.destinations(place, linked)
            if (chat == null && !mayStart()) return@launch navigator.toast(say(R.string.review_work_needs_write))
            if (!allowed()) return@launch changed()
            val excerpt = try {
                record(UUID.randomUUID().toString())
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                return@launch navigator.toast(error.said())
            }
            // Reading a fresh check can take time. Access and the destination must still agree.
            if (excerpt == null || !allowed()) return@launch changed()
            val id = UUID.randomUUID().toString()
            val draft = graph.drafts.open(if (chat == null) Drafts.task(id) else Drafts.thread(machine.id, chat.id))
            if (draft.underway != null) return@launch changed()
            // Home and the composer must see a new task's context and its checkout together.
            val added = Snapshot.withMutableSnapshot {
                draft.appendExcerpts(listOf(excerpt), prompt).also { if (it && chat == null) draft.place = place }
            }
            if (!added) return@launch navigator.toast(say(R.string.review_message_full))
            graph.reviewSources.keep(machine, excerpt, source)
            close()
            navigator.open(
                // A branch on the route would override the draft's PR and worktree in the composer.
                if (chat == null) Route.NewThread(machine.id, place.projectId, draftId = id)
                else Route.Thread(machine.id, chat.id, chat.title),
            )
        }
    }
    if (!ready()) return changed()
    val available = machine.destinations(place, linked)
    if (available.isEmpty()) return open(null)
    val canStart = mayStart()
    val new = Act(say(R.string.review_new_thread), icon = Icons.NewThread, enabled = canStart, note = if (canStart) null else say(R.string.review_work_needs_write)) { open(null) }
    val chats = available.map { chat ->
        val read = ThreadRead(machine, chat.id)
        Act(chat.title, icon = Icons.Threads) { open(chat, read) }
    }
    menus.open(Menu(MenuHead(say(R.string.review_which_thread), say(R.string.review_edit_before_sending)), groups = listOf(listOf(new), chats)), origin)
}
