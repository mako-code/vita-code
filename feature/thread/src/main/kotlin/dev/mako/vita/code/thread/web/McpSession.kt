package dev.mako.vita.code.thread

import dev.mako.vita.code.ui.PageTheme
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import dev.mako.vita.code.data.Gallery
import dev.mako.vita.code.data.LocalRoute
import dev.mako.vita.code.data.fileName
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.localAddress
import dev.mako.vita.protocol.McpAppReference
import dev.mako.vita.protocol.MdLink
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SendMode
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.approvalParts
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.classifyLink
import dev.mako.vita.protocol.mcpAppAllowAttribute
import dev.mako.vita.protocol.mcpAppFileName
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.turnItemDetailRevision
import java.io.IOException
import java.util.TimeZone
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl

private const val MostDownloadBytes = 25 * 1024 * 1024
private val PrettyJson = Json { prettyPrint = true }

private val toolNameSpace = Regex("\\s+")

/** A name from an app or its server, for the headline of a question: one line, with nothing in it that does not show. */
internal fun oneLine(name: String): String = approvalParts(name.replace(toolNameSpace, " ").trim().take(80)).joinToString("") { it.text }

/** The space an app has, in CSS pixels, and whether that is the whole screen. */
@Immutable
internal data class McpFrame(val width: Int, val height: Int, val full: Boolean)

/**
 * One MCP app of the conversation: its document, the bridge to it, and everything it may ask for.
 * Each document gets a new id, secret and proof, and what an earlier document still says is dropped.
 */
internal class McpSession(private val host: ThreadHost, val app: McpAppReference, private val ownerThreadId: String, item: TurnItem) : PageSession() {
    enum class Stage {
        Loading,
        Live,
        Offline,

        /** The app asked to be closed. */
        Closed,

        /** The frame showed something else, so it was stopped. */
        Left,

        /** This server does not vouch for its documents, so nothing can be trusted to come from the app. */
        OldServer,

        /** The phone's web view cannot keep the bridge away from the app's own frame. */
        OldWebView,
        Failed,
    }

    private class Document(val secret: String, val origin: String, val source: String) {
        var reply: JavaScriptReplyProxy? = null
        lateinit var bridge: McpBridge
    }

    var stage by mutableStateOf(Stage.Loading)
        private set
    var height by mutableIntStateOf(McpAppInlineMaxHeight)
        private set

    /** The app has added to what the agent reads, which the protocol lets it do without a question. */
    var told by mutableStateOf(false)
        private set
    override val title: String get() = app.server
    private var item = item
    private var document: Document? = null
    private var crashed = false
    private var toolInfo: JsonElement? = null
    private var loadedCall: McpBridge.ToolCall? = null
    private var calledFor: String? = null
    private val asking = Mutex()
    private var frame = McpFrame(0, McpAppInlineMaxHeight, false)
    private var theme: PageTheme? = null
    private val parts get() = host.mediaParts

    // What is around the app

    fun surroundings(theme: PageTheme, frame: McpFrame) {
        if (this.theme == theme && this.frame == frame) return
        this.theme = theme
        this.frame = frame
        document?.bridge?.contextChanged()
    }

    /** The call can finish after the app is already on screen. */
    fun follow(next: TurnItem) {
        item = next
        loadCall()
    }

    override fun placed(full: Boolean) {
        view?.scrolls = full || height >= McpAppInlineMaxHeight
    }

    private fun context(): JsonObject = buildJsonObject {
        val full = frame.full
        put("theme", theme?.appearance ?: "dark")
        put("styles", buildJsonObject { put("variables", theme?.appVariables ?: JsonObject(emptyMap())) })
        put("displayMode", if (full) "fullscreen" else "inline")
        put("availableDisplayModes", buildJsonArray { add(JsonPrimitive("inline")); add(JsonPrimitive("fullscreen")) })
        put("containerDimensions", buildJsonObject {
            put("width", frame.width)
            if (full) put("height", frame.height) else put("maxHeight", McpAppInlineMaxHeight)
        })
        put("platform", "mobile")
        put("locale", host.graph.context.resources.configuration.locales[0].toLanguageTag())
        put("timeZone", TimeZone.getDefault().id)
        put("userAgent", "vita-code/${host.graph.environments.client.appVersion}")
        put("deviceCapabilities", buildJsonObject {
            put("touch", true)
            put("hover", false)
        })
        // The frame itself already stays clear of the bars and cutouts.
        put("safeAreaInsets", buildJsonObject { listOf("top", "right", "bottom", "left").forEach { put(it, 0) } })
        toolInfo?.let { tool -> put("toolInfo", buildJsonObject { put("tool", tool) }) }
    }

    // The document

    override fun wake(context: Context) {
        if (LocalRoute.held.value || view != null || opening?.isActive == true || stage !in setOf(Stage.Loading, Stage.Live, Stage.Offline)) return
        stage = Stage.Loading
        opening = parts.scope.launch { open(context) }
    }

    /** Starts the app from the beginning. */
    fun restart(context: Context) {
        drop()
        crashed = false
        height = McpAppInlineMaxHeight
        stage = Stage.Loading
        wake(context)
    }

    override fun sleep() {
        opening?.cancel()
        val page = view ?: return drop()
        val bridge = document?.bridge
        document = null
        view = null
        if (stage == Stage.Live) stage = Stage.Loading
        page.leaveParent()
        // The app gets a moment to wrap up, which it can only do while its page still runs.
        parts.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                bridge?.teardown()
            } finally {
                bridge?.dispose()
                page.end()
            }
        }
    }

    /** Without the moment [sleep] gives the app: its page may not run any longer. */
    override fun stop() {
        opening?.cancel()
        document?.bridge?.dispose()
        document = null
        view?.endNow()
        view = null
        if (stage == Stage.Live) stage = Stage.Loading
    }

    private fun drop() {
        opening?.cancel()
        document?.bridge?.dispose()
        document = null
        view?.end()
        view = null
        if (parts.page === this) parts.page = null
    }

    /** Ends the document for good and says why. */
    private fun stop(why: Stage) {
        drop()
        stage = why
    }

    private suspend fun open(context: Context) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            stage = Stage.OldWebView
            return
        }
        val answer = try {
            host.connection.call("assets.createUrl", buildJsonObject {
                put("resource", buildJsonObject {
                    put("_tag", "attachment")
                    put("attachmentId", app.attachmentId)
                    put("fileName", mcpAppFileName(app))
                    put("mimeType", "text/html")
                    put("disposition", "inline")
                    put("renderIntent", "mcp-app")
                    put("mcpAppDocumentId", UUID.randomUUID().toString())
                })
            }).obj()
        } catch (_: RpcException) {
            stage = Stage.Failed
            return
        } catch (_: IOException) {
            stage = Stage.Offline
            return
        }
        val base = host.connection.baseUrl.toHttpUrl()
        val source = answer?.get("relativeUrl").str()?.let(base::resolve)
        val proof = answer?.get("mcpAppDocumentProof").str()
        if (source == null || proof == null) {
            stage = if (source == null) Stage.Failed else Stage.OldServer
            return
        }
        if (LocalRoute.held.value) return
        val page = newPageView(context)
        if (page == null) {
            stage = Stage.Failed
            return
        }
        // An origin nobody else can have. It shares the server's scheme, or the frame would count as mixed content.
        val origin = "${base.scheme}://${UUID.randomUUID().toString().replace("-", "")}.invalid"
        val dressed = source.newBuilder().setQueryParameter("t3-color-scheme", theme?.appearance ?: "dark").build().toString()
        val next = Document(UUID.randomUUID().toString() + UUID.randomUUID().toString(), origin, dressed)
        next.bridge = McpBridge(app, host.graph.environments.client.appVersion, parts.scope, Requests(next)) { message ->
            next.reply?.postMessage(message.toString())
        }
        prepare(page, next)
        document = next
        view = page
        placed(frame.full)
        loadedCall?.let(next.bridge::setToolCall)
        loadCall()
        loadToolInfo()
        page.loadDataWithBaseURL("$origin/", mcpRelayDocument(dressed, mcpAppAllowAttribute(app.permissions), next.secret, proof), "text/html", "utf-8", null)
    }

    @SuppressLint("RequiresFeature")
    private fun prepare(page: PageView, own: Document) {
        fun current() = document === own && view === page
        page.settings.setSupportMultipleWindows(false)
        page.settings.domStorageEnabled = false
        // Android puts the bridge only into frames of this origin. The app's frame has none, whatever it loads.
        WebViewCompat.addWebMessageListener(page, RelayBridge, setOf(own.origin)) { _, message, source, mainFrame, reply ->
            if (!current()) return@addWebMessageListener
            when (val said = readRelayMessage(message.data, own.secret, mainFrame, source.toString(), own.origin)) {
                null -> Unit
                RelayMessage.Navigated -> stop(Stage.Left)
                RelayMessage.Unlinked -> stop(Stage.OldServer)
                is RelayMessage.FromApp -> {
                    own.reply = reply
                    if (stage == Stage.Loading) stage = Stage.Live
                    own.bridge.receive(said.message, said.active)
                }
            }
        }
        page.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame || request.url.scheme !in setOf("http", "https", "about", "blob", "data")

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                // Nothing should get this far. If the relay is ever replaced, the bridge must not outlive it.
                if (current() && url != "about:blank" && !url.startsWith(own.origin)) stop(Stage.Left)
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (current() && stage == Stage.Loading) stage = Stage.Live
            }

            private fun failed(request: WebResourceRequest) {
                if (current() && (request.isForMainFrame || request.url.toString().substringBefore('?') == own.source.substringBefore('?'))) stop(Stage.Failed)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) = failed(request)
            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) = failed(request)

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (!current()) {
                    page.end()
                    return true
                }
                val again = !crashed
                stop(if (again) Stage.Loading else Stage.Failed)
                crashed = true
                if (again && attached) wake(host.graph.context)
                return true
            }
        }
        page.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                if (current()) permit(own, request) else request.deny()
            }
        }
    }

    // The tool call the app shows

    private fun loadCall() {
        val now = item
        val revision = "${now.id} ${turnItemDetailRevision(now)}"
        if (calledFor == revision && loadedCall?.result != null) return
        calledFor = revision
        parts.scope.launch {
            val whole = try {
                host.session.detail(ownerThreadId, now)
            } catch (_: RpcException) {
                null
            } catch (_: IOException) {
                null
            }
            if (whole == null) {
                if (calledFor == revision) calledFor = null
                return@launch
            }
            if (whole.type != "dynamic_tool") return@launch
            val call = McpBridge.ToolCall(whole.input, whole.output.obj()?.get("result").obj())
            loadedCall = call
            document?.bridge?.setToolCall(call)
        }
    }

    private fun loadToolInfo() {
        if (toolInfo != null) return
        parts.scope.launch {
            toolInfo = try {
                ask("toolInfo") { put("name", app.tool) }.obj()?.get("tool")
            } catch (_: McpRefusal) {
                null
            }
            if (toolInfo != null) document?.bridge?.contextChanged()
        }
    }

    // What the app asks for

    private suspend fun ask(method: String, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonElement = try {
        host.connection.call("mcpApps.$method", buildJsonObject {
            put("threadId", ownerThreadId)
            put("itemId", item.id)
            build()
        })
    } catch (error: RpcException) {
        throw McpRefusal(error.message?.takeIf { it.isNotBlank() } ?: "Request failed.")
    } catch (_: IOException) {
        throw McpRefusal("${host.machine} is not connected.")
    }

    /** Permissions of a web page: what the app declared, what the user allows, and what Android allows. */
    private fun permit(own: Document, request: PermissionRequest) {
        val declared = app.permissions
        val wanted = request.resources.map { resource ->
            when {
                resource == PermissionRequest.RESOURCE_VIDEO_CAPTURE && declared?.camera == true -> Manifest.permission.CAMERA
                resource == PermissionRequest.RESOURCE_AUDIO_CAPTURE && declared?.microphone == true -> Manifest.permission.RECORD_AUDIO
                else -> return request.deny()
            }
        }
        val launcher = parts.permissions
        if (wanted.isEmpty() || launcher == null) return request.deny()
        parts.scope.launch {
            val asked = when {
                wanted.size > 1 -> say(R.string.thread_let_use_the_camera_and_microphone, app.server)
                wanted.single() == Manifest.permission.CAMERA -> say(R.string.thread_let_use_the_camera, app.server)
                else -> say(R.string.thread_let_use_the_microphone, app.server)
            }
            val allowed = try {
                confirm(own, McpQuestion(asked, say(R.string.thread_the_app_on_screen_can_use), say(R.string.thread_allow))) &&
                    CompletableDeferred<Boolean>().also { launcher(wanted, it) }.await()
            } catch (_: McpRefusal) {
                false
            }
            if (allowed && document === own) request.grant(request.resources) else request.deny()
        }
    }

    /** One question at a time, and only for an app the user can see. */
    private suspend fun confirm(own: Document, question: McpQuestion): Boolean = asking.withLock {
        requireCurrent(own)
        if (!attached || !parts.onTop) throw McpRefusal("The app is not on screen.")
        parts.navigator.ask(question)
    }

    private fun requireCurrent(own: Document) {
        if (document !== own) throw McpRefusal("The app document was closed.")
    }

    private val awaitingUser: Boolean get() = host.awaitsUser()

    private inner class Requests(private val own: Document) : McpAppRequests {
        override fun context(): JsonObject = this@McpSession.context()

        private suspend fun allow(question: McpQuestion) {
            if (!confirm(own, question)) throw McpRefusal("Declined by the user.")
            requireCurrent(own)
        }

        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject {
            val info = ask("toolInfo") { put("name", name) }.obj()
            requireCurrent(own)
            if (info?.get("callable").bool() != true) throw McpRefusal("This app cannot call that tool.")
            if (info?.get("readOnly").bool() != true) {
                allow(McpQuestion(say(R.string.thread_allow_to_run, app.server, oneLine(info?.get("title").str() ?: name)), PrettyJson.encodeToString(JsonObject.serializer(), arguments), say(R.string.thread_allow), code = true))
            }
            return ask("callTool") {
                put("name", name)
                put("arguments", arguments)
            }.obj() ?: throw McpRefusal("Request failed.")
        }

        override suspend fun readResource(uri: String): JsonElement = ask("readResource") { put("uri", uri) }

        override suspend fun openLink(url: String) {
            val link = classifyLink(url)
            // What is asked about and opened is the address as its loader reads it, which the app's words can hide.
            val address = (link as? MdLink.Web)?.url ?: url.takeIf { link is MdLink.Thread } ?: throw McpRefusal("The link could not be opened.")
            // A page can open links without a tap, so the user always decides.
            allow(McpQuestion(say(R.string.thread_open_a_link_from, app.server), address, say(R.string.thread_open), code = true))
            if (link is MdLink.Thread && (link.environmentId ?: host.environmentId) == host.environmentId) {
                return parts.navigator.open(Route.Thread(host.environmentId, link.threadId))
            }
            host.connection.localAddress(address)?.let { return parts.navigator.open(Route.LocalPreview(host.environmentId, it)) }
            if (!host.graph.context.browse(address)) throw McpRefusal("The link could not be opened.")
        }

        override suspend fun sendMessage(text: String) {
            if (!host.may(Scope.OrchestrationOperate)) throw McpRefusal("This device may not send messages.")
            allow(McpQuestion(say(R.string.thread_send_this_message_from, app.server), text, say(R.string.thread_send)))
            host.graph.outbox.send(
                host.environmentId, host.threadId,
                // The plan setting goes along, since sending a message also applies it to the thread.
                OutgoingMessage(text = text, mode = SendMode.Queue, plan = host.shell?.interactionMode == "plan"),
            )
        }

        override suspend fun updateModelContext(content: JsonArray?, structured: JsonObject?) {
            ask("updateModelContext") {
                put("conversationThreadId", host.threadId)
                content?.let { put("content", it) }
                structured?.let { put("structuredContent", it) }
            }
            if (document === own) told = true
        }

        override suspend fun changeDisplayMode(mode: String, active: Boolean): String {
            when (mode) {
                "fullscreen" -> if (active && attached && parts.onTop && !awaitingUser && parts.covers.isEmpty()) parts.page = this@McpSession
                "inline" -> if (parts.page === this@McpSession) parts.page = null
            }
            return if (parts.page === this@McpSession) "fullscreen" else "inline"
        }

        override suspend fun download(files: List<McpDownload>) {
            allow(McpQuestion(many(R.plurals.thread_save_files_from, files.size, app.server), files.joinToString("\n") { fileName(it.name) }, say(R.string.thread_save)))
            for (file in files) {
                requireCurrent(own)
                var type = "application/octet-stream"
                val bytes = when (file) {
                    is McpDownload.Embedded -> {
                        type = file.mimeType
                        file.bytes
                    }
                    is McpDownload.Linked -> {
                        val content = readResource(file.uri).obj()?.get("contents").arr()?.firstOrNull()
                        type = content.obj()?.get("mimeType").str() ?: file.mimeType ?: type
                        mcpResourceBytes(content)
                    }
                } ?: throw McpRefusal("${file.name} has no contents.")
                if (bytes.size > MostDownloadBytes) throw McpRefusal("${file.name} is too large to save.")
                requireCurrent(own)
                try {
                    Gallery.save(host.graph.context, file.name, type) { it.write(bytes) }
                } catch (_: IOException) {
                    throw McpRefusal("${file.name} could not be saved.")
                } catch (_: IllegalArgumentException) {
                    // The phone keeps no such kind of file among its pictures or videos.
                    Gallery.save(host.graph.context, file.name, "application/octet-stream") { it.write(bytes) }
                }
            }
            parts.navigator.toast(if (files.size == 1) say(R.string.thread_saved_2, fileName(files[0].name)) else many(R.plurals.thread_saved_files, files.size))
        }

        override fun close() {
            // Back in its row the app goes on, so it must not be told that it ends.
            if (parts.page === this@McpSession) {
                parts.page = null
                return
            }
            parts.scope.launch {
                own.bridge.teardown()
                if (document === own) stop(Stage.Closed)
            }
        }

        override fun resize(height: Double) {
            if (parts.page === this@McpSession || document !== own) return
            this@McpSession.height = mcpInlineHeight(height) ?: return
            view?.scrolls = height > McpAppInlineMaxHeight
        }
    }
}

/** The agent waits for an answer or an approval, which nothing may cover. */
internal fun ThreadHost.awaitsUser(): Boolean {
    val waiting = shell ?: return false
    val request = waiting.pendingRuntimeRequest
    return (request != null && request.kind != "auth_refresh") || waiting.pendingBackgroundTasks.any { it.needsUserAction }
}
