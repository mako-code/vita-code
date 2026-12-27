package dev.mako.vita.code.thread

import dev.mako.vita.protocol.McpAppReference
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private const val ProtocolVersion = "2026-01-26"
private const val MaxMessageBytes = 256 * 1024
private const val MaxPending = 16
private const val TeardownTimeoutMs = 2_000L
private const val MaxDownloadName = 200

/** Why the app does not get what it asked for. It reads the message. */
internal class McpRefusal(message: String) : Exception(message)

internal sealed interface McpDownload {
    val name: String

    class Embedded(override val name: String, val mimeType: String, val bytes: ByteArray) : McpDownload

    /** Still at the app's server. */
    class Linked(override val name: String, val uri: String, val mimeType: String?) : McpDownload
}

/** What an app can ask for. Whoever answers asks the user where that is due, and throws [McpRefusal] to say no. */
internal interface McpAppRequests {
    fun context(): JsonObject
    suspend fun callTool(name: String, arguments: JsonObject): JsonObject
    suspend fun readResource(uri: String): JsonElement
    suspend fun openLink(url: String)
    suspend fun sendMessage(text: String)
    suspend fun updateModelContext(content: JsonArray?, structured: JsonObject?)

    /** Answers with the mode that applies afterwards. [active] says that the user had just tapped in the app. */
    suspend fun changeDisplayMode(mode: String, active: Boolean): String
    suspend fun download(files: List<McpDownload>)
    fun close()
    fun resize(height: Double)
}

/**
 * The host's side of the MCP Apps protocol for one document. Messages have to be checked for where
 * they come from before they get here. Runs on one thread.
 */
internal class McpBridge(
    private val app: McpAppReference,
    private val version: String,
    private val scope: CoroutineScope,
    private val requests: McpAppRequests,
    private val post: (JsonObject) -> Unit,
) {
    class ToolCall(val arguments: JsonElement?, val result: JsonObject?)

    private var initialized = false
    private var disposed = false
    private var call: ToolCall? = null
    private var callSent = false
    private var pending = 0
    private var context: JsonObject? = null
    private var appModes: List<String>? = null
    private var nextId = 0
    private val own = HashMap<String, CompletableDeferred<Unit>>()

    private fun send(message: JsonObject) {
        if (!disposed) post(message)
    }

    private fun notify(method: String, params: JsonObject) = send(buildJsonObject {
        put("jsonrpc", "2.0")
        put("method", method)
        put("params", params)
    })

    private fun respond(id: JsonPrimitive, result: JsonElement) = send(buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", result)
    })

    private fun fail(id: JsonPrimitive, code: Int, message: String) = send(buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("error", buildJsonObject {
            put("code", code)
            put("message", message)
        })
    })

    fun receive(data: JsonElement?, active: Boolean) {
        val message = data.obj() ?: return
        if (disposed || message["jsonrpc"].str() != "2.0") return
        val id = (message["id"] as? JsonPrimitive)?.takeIf(::isId)
        val method = message["method"].str()
        if (message.toString().toByteArray().size > MaxMessageBytes) {
            if (id != null && method != null) fail(id, -32600, "Message too large.")
            return
        }
        if (method == null) {
            if (id != null && ("result" in message || "error" in message)) own.remove(id.content)?.complete(Unit)
            return
        }
        val params = message["params"].obj() ?: JsonObject(emptyMap())
        if (id != null) request(id, method, params, active) else notification(method, params)
    }

    private fun request(id: JsonPrimitive, method: String, params: JsonObject, active: Boolean) {
        when (method) {
            "ui/initialize" -> initialize(id, params)
            "ping" -> respond(id, Nothing)
            "tools/call" -> {
                val name = params["name"].str()?.takeIf { it.isNotBlank() }
                val arguments = params["arguments"].let { if (it == null || it is JsonNull) Nothing else it.obj() }
                if (name == null || arguments == null) return fail(id, -32602, "tools/call needs a tool name and object arguments.")
                answer(id) { normalToolResult(requests.callTool(name, arguments)) }
            }
            "resources/read" -> {
                val uri = params["uri"].str()?.takeIf { it.isNotBlank() } ?: return fail(id, -32602, "resources/read needs a uri.")
                answer(id) { requests.readResource(uri) }
            }
            "ui/open-link" -> {
                val url = params["url"].str()?.takeIf(WebLink::containsMatchIn) ?: return fail(id, -32602, "Only http(s) links can be opened.")
                answer(id) { requests.openLink(url); Nothing }
            }
            "ui/message" -> {
                val content = params["content"]
                val blocks: List<JsonElement?> = content.arr() ?: listOf(content)
                val texts = blocks.map { block -> block.obj()?.takeIf { it["type"].str() == "text" }?.get("text").str() }
                if (params["role"].str() != "user" || texts.isEmpty() || null in texts) return fail(id, -32602, "Only text messages from the user role are supported.")
                val text = texts.joinToString("\n").trim()
                if (text.isEmpty()) return fail(id, -32602, "ui/message needs non-empty text.")
                answer(id) { requests.sendMessage(text); Nothing }
            }
            "ui/request-display-mode" -> {
                val now = requests.context()
                val current = now["displayMode"].str() ?: "inline"
                val mode = params["mode"].str()
                val offered = now["availableDisplayModes"].arr().orEmpty().any { it.str() == mode }
                if (mode == null || mode == current || !offered || appModes?.contains(mode) == false) return respond(id, modeResult(current))
                answer(id) { modeResult(requests.changeDisplayMode(mode, active)) }
            }
            "ui/update-model-context" -> {
                val content = params["content"]
                val structured = params["structuredContent"]
                if ((content != null && content !is JsonArray) || (structured != null && structured !is JsonObject)) {
                    return fail(id, -32602, "Model context needs content blocks or an object of structured content.")
                }
                answer(id) { requests.updateModelContext(content.arr(), structured.obj()); Nothing }
            }
            "ui/download-file" -> {
                val files = readDownloads(params["contents"]) ?: return fail(id, -32602, "ui/download-file needs embedded resources or resource links.")
                answer(id) {
                    try {
                        requests.download(files)
                        Nothing
                    } catch (_: McpRefusal) {
                        buildJsonObject { put("isError", true) }
                    }
                }
            }
            else -> fail(id, -32601, "Method not found: $method")
        }
    }

    private fun initialize(id: JsonPrimitive, params: JsonObject) {
        appModes = params["appCapabilities"].obj()?.get("availableDisplayModes").arr()?.mapNotNull { it.str() }
        val now = requests.context().also { context = it }
        respond(id, buildJsonObject {
            put("protocolVersion", ProtocolVersion)
            put("hostInfo", buildJsonObject {
                put("name", "vita-code")
                put("version", version)
            })
            put("hostCapabilities", buildJsonObject {
                put("openLinks", Nothing)
                put("serverTools", Nothing)
                put("serverResources", Nothing)
                put("logging", Nothing)
                put("message", buildJsonObject { put("text", Nothing) })
                put("updateModelContext", buildJsonObject {
                    put("text", Nothing)
                    put("structuredContent", Nothing)
                })
                put("downloadFile", Nothing)
                put("sandbox", buildJsonObject {
                    app.csp?.let { put("csp", it.wire()) }
                    app.permissions?.let { put("permissions", it.wire()) }
                })
            })
            put("hostContext", now)
        })
    }

    /** At most a few at once, so an app cannot flood the server or the user. */
    private fun answer(id: JsonPrimitive, run: suspend () -> JsonElement) {
        if (pending >= MaxPending) return fail(id, -32000, "Too many requests in flight.")
        pending++
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                respond(id, run())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                fail(id, -32000, error.message?.takeIf { it.isNotBlank() } ?: "Request failed.")
            } finally {
                pending--
            }
        }
    }

    private fun notification(method: String, params: JsonObject) {
        when (method) {
            "ui/notifications/initialized" -> if (!initialized) {
                initialized = true
                sendCall()
                contextChanged()
            }
            "ui/notifications/size-changed" -> (params["height"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.let(requests::resize)
            "ui/notifications/request-teardown" -> requests.close()
        }
    }

    /** The tool call this app shows. A call that still runs has no result, and only its result may follow. */
    fun setToolCall(next: ToolCall) {
        val known = call
        if (known == null || !callSent) {
            if (known?.result == null) call = next
            sendCall()
            return
        }
        if (known.result != null || next.result == null) return
        call = ToolCall(known.arguments, next.result)
        notify("ui/notifications/tool-result", normalToolResult(next.result))
    }

    private fun sendCall() {
        val now = call ?: return
        if (!initialized || callSent) return
        callSent = true
        notify("ui/notifications/tool-input", buildJsonObject { put("arguments", now.arguments.obj() ?: Nothing) })
        if (now.result != null) notify("ui/notifications/tool-result", normalToolResult(now.result))
    }

    /** Sends whatever is different about the theme, the size or the mode since the app last heard. */
    fun contextChanged() {
        val before = context
        // The standard forbids messages before the app is ready, and the first answer brings all of it anyway.
        if (!initialized || before == null) return
        val now = requests.context()
        context = now
        val changes = now.filter { (key, value) -> before[key] != value }
        if (changes.isNotEmpty()) notify("ui/notifications/host-context-changed", JsonObject(changes))
    }

    /** Lets the app wrap up before its document goes away. It gets two seconds. */
    suspend fun teardown() {
        if (!disposed && initialized) {
            val id = "vita-host-${nextId++}"
            val answered = CompletableDeferred<Unit>().also { own[id] = it }
            send(buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                put("method", "ui/resource-teardown")
                put("params", Nothing)
            })
            withTimeoutOrNull(TeardownTimeoutMs) { answered.await() }
            own.remove(id)
        }
        disposed = true
    }

    fun dispose() {
        disposed = true
        own.values.forEach { it.complete(Unit) }
        own.clear()
    }

    private companion object {
        val Nothing = JsonObject(emptyMap())
        val WebLink = Regex("^https?://", RegexOption.IGNORE_CASE)

        fun isId(value: JsonPrimitive) = value.isString || (value !is JsonNull && value.doubleOrNull?.isFinite() == true)
        fun modeResult(mode: String) = buildJsonObject { put("mode", mode) }
    }
}

private fun McpAppReference.Csp.wire(): JsonObject = buildJsonObject {
    fun domains(name: String, list: List<String>?) = list?.let { put(name, JsonArray(it.map(::JsonPrimitive))) }
    domains("connectDomains", connectDomains)
    domains("resourceDomains", resourceDomains)
    domains("frameDomains", frameDomains)
    domains("baseUriDomains", baseUriDomains)
}

private fun McpAppReference.Permissions.wire(): JsonObject = buildJsonObject {
    val granted = JsonObject(emptyMap())
    if (camera) put("camera", granted)
    if (microphone) put("microphone", granted)
    if (geolocation) put("geolocation", granted)
    if (clipboardWrite) put("clipboardWrite", granted)
}

private val BlockFields = mapOf(
    "text" to listOf("text"),
    "image" to listOf("data", "mimeType"),
    "audio" to listOf("data", "mimeType"),
    "resource_link" to listOf("uri", "name"),
)

private fun isContentBlock(block: JsonElement): Boolean {
    val fields = block.obj() ?: return false
    val type = fields["type"].str() ?: return false
    if (type == "resource") {
        val resource = fields["resource"].obj() ?: return false
        return resource["uri"].str() != null && (resource["text"].str() != null || resource["blob"].str() != null)
    }
    return BlockFields[type]?.all { fields[it].str() != null } == true
}

/** Apps reject a whole result over one field they do not know: a null, or a block that MCP does not define. */
internal fun normalToolResult(result: JsonObject): JsonObject = buildJsonObject {
    put("content", buildJsonArray { result["content"].arr().orEmpty().filter(::isContentBlock).forEach { add(it) } })
    result["structuredContent"].obj()?.let { put("structuredContent", it) }
    if ((result["isError"] as? JsonPrimitive)?.takeIf { !it.isString }.bool() == true) put("isError", true)
    result["_meta"].obj()?.let { put("_meta", it) }
}

/** The bytes of an MCP resource, or null when it holds none. */
internal fun mcpResourceBytes(content: JsonElement?): ByteArray? {
    val fields = content.obj() ?: return null
    fields["text"].str()?.let { return it.toByteArray() }
    val blob = fields["blob"].str() ?: return null
    return try {
        Base64.getDecoder().decode(blob.filterNot { it == '\n' || it == '\r' })
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** A name that is safe as a file's, taken from what the app calls it or from its address. */
internal fun mcpDownloadName(uri: String?, name: String?): String {
    val raw = name?.takeIf { it.isNotBlank() }
        ?: uri?.substringBefore('?')?.substringBefore('#')?.split('/')?.lastOrNull { it.isNotEmpty() } ?: "download"
    val safe = StringBuilder()
    var index = 0
    while (index < raw.length) {
        val point = raw.codePointAt(index)
        val next = if (point < 32 || point in 127..159 || (point < 128 && point.toChar() in "\\/:*?\"<>|")) "-" else String(Character.toChars(point))
        if (safe.length + next.length > MaxDownloadName) break
        safe.append(next)
        index += Character.charCount(point)
    }
    // A leading dot would hide the file, and dots alone name a folder.
    return safe.toString().trimStart('.', ' ').ifEmpty { "download" }
}

internal fun readDownloads(contents: JsonElement?): List<McpDownload>? {
    val entries = contents.arr()?.takeIf { it.isNotEmpty() } ?: return null
    return entries.map { entry ->
        val fields = entry.obj() ?: return null
        val resource = fields["resource"].obj()
        val uri = fields["uri"].str()
        when {
            fields["type"].str() == "resource" && resource != null -> McpDownload.Embedded(
                mcpDownloadName(resource["uri"].str(), resource["name"].str()),
                resource["mimeType"].str() ?: "application/octet-stream",
                mcpResourceBytes(resource) ?: return null,
            )
            fields["type"].str() == "resource_link" && uri != null -> McpDownload.Linked(mcpDownloadName(uri, fields["name"].str()), uri, fields["mimeType"].str())
            else -> return null
        }
    }
}
