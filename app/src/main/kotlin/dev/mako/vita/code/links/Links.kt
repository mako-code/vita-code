package dev.mako.vita.code.links

import dev.mako.vita.code.R
import dev.mako.vita.code.connect.PushOffer
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.DraftNote
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.providers
import dev.mako.vita.code.settings.SettingsPages
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.notice
import dev.mako.vita.protocol.LinkTarget
import dev.mako.vita.protocol.LinkedPrompt
import dev.mako.vita.protocol.LinkedTab
import dev.mako.vita.protocol.LinkedRepository
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.parsePairingLink
import dev.mako.vita.protocol.middleOfAddress
import dev.mako.vita.protocol.portOf
import dev.mako.vita.protocol.str
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

fun threadLink(environmentId: String, threadId: String): String = dev.mako.vita.protocol.threadLink(environmentId, threadId)

private class Place(val connection: EnvironmentConnection, val project: ProjectShell)

/** Follows links. A link can fill in a draft and open a screen; sending is always left to the user. */
class LinkOpener(private val graph: Graph, private val navigator: Navigator, private val where: () -> Any? = { null }, private val show: (LinkedTab?) -> Unit = {}) {
    private val environments get() = graph.environments
    private val text get() = Language.resources
    private var opened = 0

    suspend fun open(target: LinkTarget) {
        opened++
        when (target) {
            is LinkTarget.Home -> show(null)
            is LinkTarget.Tab -> show(target.tab)
            is LinkTarget.AddProject -> navigator.open(Route.AddProject())
            is LinkTarget.Settings -> navigator.open(SettingsPages.route(target.page))
            is LinkTarget.Refused -> refuse(target.reason)
            is LinkTarget.Pair -> pair(target.link)
            is LinkTarget.Relay -> relay(target)
            is LinkTarget.Thread -> thread(target)
            is LinkTarget.NewTask -> newTask(target)
            is LinkTarget.PullRequestTask -> pullRequest(target)
            is LinkTarget.PullRequest -> known(target.environmentId) { navigator.open(Route.PullRequest(target.environmentId, target.projectId, target.repository, target.number, host = target.host, url = target.url)) }
            is LinkTarget.Issue -> known(target.environmentId) { navigator.open(Route.Issue(target.environmentId, target.projectId, target.tracker, target.scope, target.key, host = target.host)) }
            is LinkTarget.Workflow -> known(target.environmentId) { navigator.open(Route.WorkflowRun(target.environmentId, target.runId)) }
            is LinkTarget.LocalPreview -> preview(target)
        }
    }

    private fun refuse(reason: String) = navigator.notice(text.getString(R.string.app_link_failed), reason)

    /** The computer a link names. A link can start the app, which then reads its computers first. Null when that is all for this link. */
    private suspend fun computer(environmentId: String, unknown: Int = R.string.app_link_unknown_computer): EnvironmentConnection? {
        val mine = opened
        val connection = withTimeoutOrNull(8_000) { environments.await(environmentId) }
        // Another link was followed meanwhile.
        if (mine != opened) return null
        if (connection == null) refuse(text.getString(unknown))
        return connection
    }

    private suspend fun known(environmentId: String, open: () -> Unit) {
        if (computer(environmentId) != null) open()
    }

    /** The page gets a way into the computer's localhost, so the computer and the port are named first. */
    private suspend fun preview(target: LinkTarget.LocalPreview) {
        val connection = computer(target.environmentId) ?: return
        // The port alone does not say what the page does there. Its path can.
        val about = text.getString(R.string.app_preview_about, "${portOf(target.url)}") + "\n\n" + middleOfAddress(target.url)
        navigator.confirm(text.getString(R.string.app_preview_title, connection.saved.label), about, text.getString(R.string.app_open), danger = false) {
            navigator.open(Route.LocalPreview(target.environmentId, target.url))
        }
    }

    /** A link must not choose a computer by itself. The page shows where it leads and waits for a touch. */
    private fun pair(link: String) {
        // The page of an earlier link would take the same one for itself and stay as it is.
        if ((where() as? Triple<*, *, *>)?.first is Route.Pair) navigator.back()
        navigator.open(if (runCatching { parsePairingLink(link) }.isSuccess) Route.Pair(link) else Route.Pair())
    }

    /** Fills the fields of the page, and nothing more. The user confirms the address there. */
    private fun relay(target: LinkTarget.Relay) {
        PushOffer.of(graph).bring(target)
        // The page of an earlier link has that one's address in its field.
        if (((where() as? Triple<*, *, *>)?.first as? Route.Settings)?.page?.substringBefore('/') == SettingsPages.Relay) navigator.back()
        navigator.open(Route.Settings("${SettingsPages.Relay}/${target.address}"))
    }

    private suspend fun thread(target: LinkTarget.Thread) {
        val connection = computer(target.environmentId, R.string.app_link_unknown_thread) ?: return
        target.prompt?.let { prompt ->
            graph.drafts.awaitLoaded()
            val draft = graph.drafts.open(Drafts.thread(target.environmentId, target.threadId))
            fun fill() {
                draft.setText(prompt.text)
                draft.notes = listOf(prompt.note)
            }
            when {
                draft.blank -> fill()
                draft.string == prompt.text && draft.files.isEmpty() -> Unit
                else -> navigator.confirm(text.getString(R.string.app_replace_title), text.getString(R.string.app_replace_about), text.getString(R.string.app_replace)) {
                    draft.clear()
                    fill()
                }
            }
        }
        val base = Route.Thread(target.environmentId, target.threadId, connection.shell.value.threads[target.threadId]?.title.orEmpty())
        navigator.open(base)
        beneath(connection, target)?.let { navigator.open(it) }
    }

    /** The screen a longer thread link names, opened over the thread so Back leads there. */
    private fun beneath(connection: EnvironmentConnection, target: LinkTarget.Thread): Route? {
        val environmentId = target.environmentId
        val threadId = target.threadId
        val shell = connection.shell.value
        val thread = shell.threads[threadId]
        val folder = thread?.worktreePath ?: thread?.let { shell.projects[it.projectId]?.workspaceRoot }
        return when (target.rest.firstOrNull()) {
            "terminal" -> Route.Terminal(environmentId, threadId, target.item)
            "review", "review-comment" -> Route.Review(environmentId, threadId)
            "browser" -> Route.Browser(environmentId, threadId, target.item)
            "devices" -> Route.Device(environmentId, threadId)
            "files" -> folder?.let { cwd ->
                val path = target.rest.drop(1).joinToString("/")
                if (path.isEmpty()) Route.Files(environmentId, cwd, threadId) else Route.File(environmentId, cwd, path, threadId)
            }
            else -> null
        }
    }

    /** Opened from cold, the lists are not there yet. Deciding too early would offer to clone what the user already has. */
    private suspend fun settled(): List<EnvironmentConnection>? {
        val mine = opened
        val here = where()
        val all = environments.connections.filterNotNull().first()
        withTimeoutOrNull(12_000) {
            all.filter { it.saved.enabled }.forEach { connection -> connection.link.first { it != Link.Connecting || connection.shell.value.live } }
        }
        // Whoever went elsewhere meanwhile, or followed another link, no longer expects this one.
        return all.takeIf { mine == opened && here == where() }
    }

    /** Machines by when their threads were last touched, the latest first. */
    private fun recent(all: List<EnvironmentConnection>) =
        all.filter { it.link.value == Link.Online }.sortedByDescending { connection -> connection.shell.value.threads.values.maxOfOrNull { it.updatedAt } ?: 0 }

    private fun projectsOf(all: List<EnvironmentConnection>, repository: LinkedRepository): List<Place> = all.flatMap { connection ->
        val shell = connection.shell.value
        shell.projects.values.filter { it.archivedAt == null && it.repositoryIdentity?.groupingKey?.lowercase() in repository.keys }
            .map { project -> Place(connection, project) to (shell.threads.values.filter { it.projectId == project.id }.maxOfOrNull { it.updatedAt } ?: project.updatedAt) }
    }.sortedByDescending { it.second }.map { it.first }

    private suspend fun newTask(target: LinkTarget.NewTask) {
        val prompt = target.prompt
        if (prompt == null) {
            navigator.open(Route.NewThread())
            return
        }
        val all = settled() ?: return
        val repository = target.repository ?: return withoutProject(all, target)
        projectsOf(all, repository).firstOrNull()?.let { return draft(it.connection, it.project.id, prompt, target.provider, target.model) }
        missing(repository, all, target)
    }

    private fun missing(repository: LinkedRepository, all: List<EnvironmentConnection>, target: LinkTarget.NewTask) = navigator.sheet { close ->
        MissingRepository(
            repository.name, target.prompt?.notice,
            onWithout = { close(); graph.launch { withoutProject(all, target) } },
            onAdd = { close(); navigator.open(Route.AddProject(repository = repository.url, prompt = target.prompt?.text)) },
            onCancel = close,
        )
    }

    private suspend fun withoutProject(all: List<EnvironmentConnection>, target: LinkTarget.NewTask) {
        val connection = recent(all).firstOrNull() ?: return refuse(text.getString(R.string.app_no_computer))
        try {
            val projectId = connection.call("projects.ensureScratch").obj()?.get("projectId").str() ?: throw IOException()
            draft(connection, projectId, target.prompt, target.provider, target.model)
        } catch (error: RpcException) {
            refuse(error.message ?: text.getString(R.string.app_no_place, connection.saved.label))
        } catch (_: IOException) {
            refuse(text.getString(R.string.app_no_answer, connection.saved.label))
        }
    }

    private suspend fun draft(connection: EnvironmentConnection, projectId: String, prompt: LinkedPrompt?, provider: String? = null, model: String? = null, place: TaskPlace? = null, extra: DraftNote? = null) {
        graph.drafts.awaitLoaded()
        val key = Drafts.task(UUID.randomUUID().toString())
        val draft = graph.drafts.open(key)
        prompt?.let { draft.setText(it.text) }
        draft.place = place ?: TaskPlace(connection.id, projectId)
        val picked = provider?.let { pick(connection, it, model) }
        draft.model = picked?.first
        draft.notes = listOfNotNull(
            prompt?.note,
            DraftNote(DraftNote.Kind.ModelUnavailable).takeIf { provider != null && picked?.second != true },
            extra,
        )
        navigator.open(Route.NewThread(connection.id, projectId, draftId = key))
    }

    /** The asked-for model, and whether it is exactly the one. */
    private fun pick(connection: EnvironmentConnection, provider: String, model: String?): Pair<ModelSelection, Boolean>? {
        val driver = if (provider == "claude") "claudeagent" else provider
        val usable = connection.config.value.providers().filter { it.enabled && it.driver.lowercase() == driver && it.models.isNotEmpty() }
        val ranked = usable.filter { it.status == "ready" } + usable.filter { it.status == "warning" }
        if (model != null) {
            for (candidate in ranked) {
                val match = candidate.models.firstOrNull { it.slug.equals(model, true) || it.name.equals(model, true) || it.shortName.equals(model, true) } ?: continue
                return ModelSelection(candidate.instanceId, match.slug) to true
            }
        }
        val first = ranked.firstOrNull() ?: return null
        return ModelSelection(first.instanceId, (first.models.firstOrNull { it.isDefault } ?: first.models.first()).slug) to (model == null)
    }

    private suspend fun pullRequest(target: LinkTarget.PullRequestTask) {
        val places = projectsOf(settled() ?: return, target.repository).filter { it.connection.link.value == Link.Online }
        val place = places.firstOrNull() ?: return refuse(text.getString(R.string.app_no_repository, target.repository.name))
        for (candidate in places) {
            val linked = ask(candidate.connection, "pullRequests.linkedThreads", candidate.project.id, target) ?: continue
            val thread = linked["threads"].arr().orEmpty().mapNotNull { it.obj() }.firstOrNull { it["archivedAt"].str() == null } ?: continue
            return thread(LinkTarget.Thread(candidate.connection.id, thread["id"].str() ?: continue, prompt = target.prompt))
        }
        val detail = ask(place.connection, "pullRequests.detail", place.project.id, target)
        val branch = detail?.get("headBranch").str()
        draft(
            place.connection, place.project.id, target.prompt,
            place = if (branch == null) null else TaskPlace(place.connection.id, place.project.id, newWorktree = true, branch = branch, pullRequest = detail?.get("url").str(), branchChosen = true),
            extra = if (branch == null) DraftNote(DraftNote.Kind.PullRequestNotLoaded, target.number.toString()) else null,
        )
    }

    private suspend fun ask(connection: EnvironmentConnection, method: String, projectId: String, target: LinkTarget.PullRequestTask) = try {
        connection.call(method, buildJsonObject {
            put("projectId", projectId)
            if (target.repository.host != "github.com" && method.endsWith("detail")) put("host", target.repository.host)
            put("repository", target.repository.path)
            put("number", target.number)
        }).obj()
    } catch (_: IOException) {
        null
    } catch (_: RpcException) {
        null
    }
}

private val LinkedPrompt.note get() = DraftNote(if (hidden > 0) DraftNote.Kind.PromptWasHidden else DraftNote.Kind.PromptFromLink)
