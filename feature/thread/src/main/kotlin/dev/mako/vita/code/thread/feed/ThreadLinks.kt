package dev.mako.vita.code.thread

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.openLink
import dev.mako.vita.code.ui.Action
import dev.mako.vita.code.ui.FileIcons
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.MarkdownHost
import dev.mako.vita.code.ui.MdChip
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.localAddress
import dev.mako.vita.code.ui.menu.Copying
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.protocol.AgentSkill
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdLink
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.classifyLink
import dev.mako.vita.protocol.isAbsoluteHostPath
import dev.mako.vita.protocol.webPdfAddress
import dev.mako.vita.protocol.markdownMediaKind
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.parseQuote
import dev.mako.vita.protocol.pathInside
import dev.mako.vita.protocol.pathName
import dev.mako.vita.protocol.resolveFileLink
import dev.mako.vita.protocol.review.parseIssueLink
import dev.mako.vita.protocol.review.parsePullLink
import dev.mako.vita.protocol.review.projectNear
import dev.mako.vita.protocol.skillMentions
import dev.mako.vita.protocol.str
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val ContextPrefix = "t3-context://v1/"
private const val QuotePrefix = "t3-citation://v1/"

/** Names of threads that links lead to. Asked for in groups, and once. */
@Stable
internal class ThreadTitles(private val host: ThreadHost) {
    private val known = mutableStateMapOf<String, String>()
    private val asked = HashSet<String>()
    private val waiting = LinkedHashSet<String>()
    private var job: Job? = null

    /** Safe to call while composing. The chip updates when the name arrives. */
    fun of(environmentId: String, threadId: String): String? {
        val connection = host.graph.environments.find(environmentId) ?: return null
        connection.shell.value.threads[threadId]?.title?.let { return it }
        val key = "$environmentId/$threadId"
        known[key]?.let { return it }
        if (asked.add(key)) {
            waiting += key
            if (job?.isActive != true) job = host.scope.launch {
                // Others can come up while these are on their way.
                while (waiting.isNotEmpty()) {
                    delay(40)
                    val groups = waiting.toList().also { waiting.clear() }.groupBy { it.substringBefore('/') }
                    for ((id, keys) in groups) ask(id, keys.map { it.substringAfter('/') })
                }
            }
        }
        return null
    }

    private suspend fun ask(environmentId: String, ids: List<String>) {
        val connection = host.graph.environments.find(environmentId) ?: return
        val answer = try {
            connection.call("orchestration.getThreadTitles", buildJsonObject { put("threadIds", JsonArray(ids.map(::JsonPrimitive))) }).obj()
        } catch (_: IOException) {
            ids.forEach { asked -= "$environmentId/$it" }
            null
        } catch (_: RpcException) {
            null
        }
        answer?.forEach { (id, title) -> title.str()?.let { known["$environmentId/$id"] = it } }
    }
}

// Keep authored captions. Compact only bare links whose destination is unambiguous.
// Building a preview never contacts the linked site or discloses a private repository.
private val githubItem = Regex("""https://github[.]com/([A-Za-z0-9-]+/[A-Za-z0-9_.-]+)/(pull|issues)/([1-9][0-9]{0,9})/?""")
private val githubCommit = Regex("""https://github[.]com/([A-Za-z0-9-]+/[A-Za-z0-9_.-]+)/commit/([0-9a-fA-F]{7,40})/?""")
private val githubDocument = Regex("""https://github[.]com/([A-Za-z0-9-]+/[A-Za-z0-9_.-]+)/blob/[^/]+/(?:[^/]+/)*([A-Za-z0-9_.-]+[.](?:md|mdx|rst))""")

internal fun githubChip(url: String, caption: String): MdChip? {
    if (url != caption || url.length > 512 || !url.startsWith("https://github.com/")) return null
    githubItem.matchEntire(url)?.let {
        val (repo, kind, number) = it.destructured
        return MdChip("$repo #$number", if (kind == "pull") Icons.PullRequest else Icons.Issue)
    }
    githubCommit.matchEntire(url)?.let {
        val (repo, sha) = it.destructured
        return MdChip("$repo · ${sha.take(8)}", Icons.Branch)
    }
    githubDocument.matchEntire(url)?.let {
        val (repo, file) = it.destructured
        return MdChip("$repo · $file", FileIcons.named("markdown"))
    }
    return null
}

/** What links and names in the conversation look like and do. */
@Stable
internal class ThreadLinks(private val host: ThreadHost, private val model: FeedModel, private val sizes: Map<String, MediaSize>? = null, titles: ThreadTitles? = null) : MarkdownHost {
    private val titles = titles ?: ThreadTitles(host)
    private var skills by mutableStateOf<Map<String, AgentSkill>>(emptyMap())
    private var words by mutableStateOf<Regex?>(null)

    /** Jumps to a message of this conversation. Set by the screen. */
    var jump: (String) -> Unit = {}

    fun learn(providers: List<ServerProvider>) {
        val instance = host.shell?.providerInstanceId
        val known = providers.filter { instance == null || it.instanceId == instance }.flatMap { it.skills }.associateBy { it.name }
        // Its words are a pattern as long as all their names.
        if (known == skills) return
        skills = known
        words = skillMentions(skills.keys)
    }

    fun with(sizes: Map<String, MediaSize>?): ThreadLinks = if (sizes == null) this else ThreadLinks(host, model, sizes, titles).also { it.jump = jump; it.skills = skills; it.words = words }

    override val mentions: Regex? get() = words

    override val media: @Composable (MdBlock.Media, Modifier) -> Unit = { media, modifier -> ThreadMedia(host, media, sizes, modifier) }

    private fun thread(link: MdLink.Thread) = (link.environmentId ?: host.environmentId) to link.threadId

    override fun chip(link: String, text: String): MdChip? {
        if (link.startsWith(ContextPrefix)) return contextChip(link, text)
        if (link.startsWith(QuotePrefix)) return MdChip(parseQuote("[Assistant quote]($link)")?.label?.let { "“$it”" } ?: say(R.string.thread_quote))
        skillOf(link)?.let { return MdChip(it.displayName ?: it.name, FileIcons.Agent) }
        return when (val target = classifyLink(link)) {
            is MdLink.Web -> githubChip(link, text)
            is MdLink.File -> MdChip(target.label, if (target.spot.path.endsWith("/")) Icons.Folder else FileIcons.named(target.icon))
            is MdLink.Thread -> thread(target).let { (environment, id) -> MdChip(titles.of(environment, id) ?: text.takeIf { it != link } ?: say(R.string.thread_thread), Icons.Threads) }
            is MdLink.WorkflowRun -> MdChip(text.takeIf { it != link } ?: say(R.string.thread_workflow_run), Icons.Branch)
            else -> null
        }
    }

    private fun skillOf(link: String): AgentSkill? = if (link.length in 2..200 && !link[0].isLetterOrDigit() && link[0] != '/' && link[0] != '.') skills[link.substring(1)] else null

    private fun contextChip(link: String, text: String): MdChip {
        val (kind, id) = link.removePrefix(ContextPrefix).split('/', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val record = model.records[id]
        val icon = when (kind) {
            "image" -> Icons.Image
            "terminal" -> Icons.Terminal
            "thread", "response" -> Icons.Threads
            "environment" -> Icons.Machine
            "element", "preview-annotation" -> Icons.Globe
            "review-comment" -> if (record?.get("pullRequest") != null) Icons.PullRequest else Icons.Pencil
            "skill" -> FileIcons.Agent
            "issue" -> Icons.Issue
            else -> FileIcons.of(text)
        }
        return MdChip(if (record == null) say(R.string.thread_gone, text) else text, icon)
    }

    override fun opens(link: String): Boolean = when {
        link.startsWith(ContextPrefix) -> model.records[link.substringAfterLast('/')] != null
        link.startsWith(QuotePrefix) || skillOf(link) != null -> true
        else -> classifyLink(link) !is MdLink.Other
    }

    override fun onLink(link: String): Boolean {
        if (link.startsWith(ContextPrefix)) {
            model.records[link.substringAfterLast('/')]?.let { host.openContext(it) }
            return true
        }
        if (link.startsWith(QuotePrefix)) {
            val quote = parseQuote("[Assistant quote]($link)") ?: return true
            host.openQuote(quote) { if (quote.threadId == host.threadId) jump(quote.messageId) else host.navigator.open(Route.Thread(quote.environmentId, quote.threadId, itemId = quote.messageId)) }
            return true
        }
        skillOf(link)?.let { skill ->
            skill.path?.let { openFile(it, null) }
            return true
        }
        return when (val target = classifyLink(link)) {
            is MdLink.File -> true.also { openFile(link, target.spot.line) }
            is MdLink.Thread -> true.also {
                val (environment, id) = thread(target)
                openThread(environment, id, titles.of(environment, id).orEmpty())
            }
            is MdLink.WorkflowRun -> true.also { host.navigator.open(Route.WorkflowRun(target.environmentId, target.runId)) }
            is MdLink.Web -> {
                val local = host.connection.localAddress(target.url)
                when {
                    local != null -> host.navigator.open(Route.LocalPreview(host.environmentId, local, host.threadId))
                    target.pdf && webPdfAddress(target.url) != null -> host.navigator.open(Route.WebPdf(target.url))
                    else -> return openForge(target.url)
                }
                true
            }
            else -> false
        }
    }

    fun titleOf(threadId: String): String? = titles.of(host.environmentId, threadId)

    fun openThread(environmentId: String, threadId: String, title: String) {
        if (environmentId == host.environmentId || host.graph.environments.find(environmentId) != null) host.navigator.open(Route.Thread(environmentId, threadId, title))
        else host.openLinkedThread(host.environmentId, environmentId, threadId, title)
    }

    /** Pull requests and issues of a known project open in the app. */
    private fun openForge(url: String): Boolean {
        val all = listOf(host.connection) + host.graph.environments.connections.value.orEmpty().filter { it !== host.connection && it.link.value == Link.Online }
        fun place(site: String, repository: String): Pair<String, String>? =
            projectNear(site, repository, all.map { it.id to it.shell.value.projects.values }, host.environmentId to host.shell?.projectId.orEmpty())?.let { (id, project) -> id to project.id }
        parsePullLink(url)?.let { link ->
            val (environment, project) = place(link.host, link.repository) ?: return false
            host.navigator.open(Route.PullRequest(environment, project, link.repository, link.number, host = link.host, url = url))
            return true
        }
        parseIssueLink(url)?.let { link ->
            val (environment, project) = place(link.host, link.scope) ?: return false
            host.navigator.open(Route.Issue(environment, project, link.tracker, link.scope, link.key, host = link.host))
            return true
        }
        return false
    }

    private fun resolve(link: String) = resolveFileLink(link, host.cwd)

    fun openFile(link: String, line: Int?) {
        val spot = resolve(link) ?: return
        val cwd = host.cwd ?: spot.path.substringBeforeLast('/', "/")
        host.scope.launch {
            val found = withTimeoutOrNull(3_000) { find(spot.path, cwd) } ?: spot.path
            if (found.endsWith("/")) host.navigator.open(Route.Files(host.environmentId, found.trimEnd('/').ifEmpty { "/" }, host.threadId))
            else host.navigator.open(Route.File(host.environmentId, cwd, pathInside(found, cwd) ?: found, host.threadId, line ?: spot.line))
        }
    }

    /**
     * Where the file really is. Agents name files relative to a package, or by name alone, so when
     * nothing is at the path itself the workspace is searched, then the other projects and the
     * folders of the thread's agents.
     */
    private suspend fun find(path: String, cwd: String): String? {
        if (path.endsWith("/") || !host.may(Scope.FilesystemRead)) return path
        val connection = host.connection
        suspend fun exists(paths: List<String>): String? {
            if (paths.isEmpty()) return null
            val entries = connection.call("filesystem.getMetadata", buildJsonObject { put("paths", JsonArray(paths.map(::JsonPrimitive))) }).obj()?.get("entries").arr() ?: return null
            return paths.filterIndexed { index, _ -> entries.getOrNull(index).obj() != null }.firstOrNull()
        }
        return try {
            exists(listOf(path))?.let { return it }
            val relative = pathInside(path, cwd) ?: return path
            val name = pathName(relative)
            suspend fun search(root: String): String? {
                val entries = connection.call("projects.searchEntries", buildJsonObject {
                    put("cwd", root)
                    put("query", (if ('/' in relative) relative else name).take(256))
                    put("kind", "file")
                    put("limit", 25)
                }).obj()?.get("entries").arr().orEmpty().mapNotNull { it.obj()?.get("path").str() }
                val exact = entries.filter { it == relative || it.endsWith("/$relative") }
                val loose = entries.filter { it.equals(relative, true) || it.endsWith("/$relative", true) }
                return (exact.firstOrNull() ?: loose.singleOrNull())?.let { if (isAbsoluteHostPath(it)) it else "${root.trimEnd('/')}/$it" }
            }
            search(cwd)?.let { return it }
            val shell = connection.shell.value
            val folders = shell.threads.values.filter { it.lineage.parentThreadId == host.threadId }.mapNotNull { it.worktreePath }
            val others = (folders + shell.projects.values.map { it.workspaceRoot }).distinct().filter { it != cwd }
            exists(others.take(50).map { "${it.trimEnd('/')}/$relative" })?.let { return it }
            coroutineScope { others.take(8).map { async { runCatching { search(it) }.getOrNull() } }.awaitAll() }.firstNotNullOfOrNull { it } ?: path
        } catch (_: IOException) {
            path
        } catch (_: RpcException) {
            path
        }
    }

    override fun onLinkLongPress(link: String): Boolean {
        if (link.startsWith(ContextPrefix)) {
            val record = model.records[link.substringAfterLast('/')] ?: return true
            host.choose(record["label"].str(), listOf(
                Action(say(R.string.thread_open), Icons.Contents) { host.openContext(record) },
                Action(say(R.string.thread_copy), Icons.Copy) { host.copy(contextText(record)) },
            ))
            return true
        }
        if (link.startsWith(QuotePrefix)) {
            val quote = parseQuote("[Assistant quote]($link)") ?: return true
            host.choose(say(R.string.thread_quote), listOf(Action(say(R.string.thread_open_quote), Icons.Quote) { onLink(link) }, Action(say(R.string.thread_copy_quote), Icons.Copy) { host.copy(quote.text) }))
            return true
        }
        when (val target = classifyLink(link)) {
            is MdLink.File -> fileMenu(link, target)
            is MdLink.Thread -> {
                val (environment, id) = thread(target)
                host.choose(titles.of(environment, id) ?: say(R.string.thread_thread), listOf(
                    Action(say(R.string.thread_open_thread), Icons.Threads) { onLink(link) },
                    Action(say(R.string.thread_copy_link), Icons.Link) { host.copyLinkTo(environment, id, titles.of(environment, id).orEmpty()) },
                ))
            }
            // What a touch does is only said where the menu would hold a single thing without it.
            is MdLink.Web -> host.choose(target.url, listOf(
                if (host.connection.localAddress(target.url) != null) Action(say(R.string.thread_open_on_this_phone), Icons.Phone) { onLink(link) }
                else if (parsePullLink(target.url) != null || parseIssueLink(target.url) != null) Action(say(R.string.thread_open_in_browser), Icons.Globe) { browse(target.url) }
                else Action(say(R.string.thread_open_link), Icons.Globe) { if (!onLink(link)) browse(target.url) },
                Action(say(R.string.thread_copy_link), Icons.Link) { host.copy(target.url) },
            ))
            else -> return false
        }
        return true
    }

    private fun browse(url: String) {
        runCatching { host.graph.context.openLink(url) }
            .onFailure { host.navigator.toast(say(R.string.thread_no_app_on_this_phone_opens)) }
    }

    private fun fileMenu(link: String, target: MdLink.File) {
        val spot = resolve(link) ?: return
        val inside = pathInside(spot.path, host.cwd)
        val full = spot.path.takeIf(::isAbsoluteHostPath) ?: host.cwd?.let { "${it.trimEnd('/')}/${spot.path}" }
        val changed = inside != null && host.states.value.checkpoints.any { point -> point.files.any { it.path == inside } }
        val kind = markdownMediaKind(spot.path)
        val media = if (full == null || spot.path.endsWith("/")) null else {
            mediaTarget(MdBlock.Media(full, pathName(full), kind ?: dev.mako.vita.protocol.MdMediaKind.Image), host.environmentId, host.threadId, host.cwd)
        }
        val changes = if (changed) ({ host.navigator.open(Route.Review(host.environmentId, host.threadId, inside)) }) else null
        val copies = listOfNotNull(inside?.let { path -> Copying.path(path) { host.copy(path) } }, full?.let { path -> Copying.fullPath { host.copy(path) } })
        host.menus.open(host.mediaMenu(MenuHead(target.label), media, changes = changes, copies = copies))
    }
}

internal val LocalThreadLinks = androidx.compose.runtime.staticCompositionLocalOf<ThreadLinks> { error("No open thread") }
