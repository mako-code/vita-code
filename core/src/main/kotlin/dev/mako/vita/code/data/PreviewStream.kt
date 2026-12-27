package dev.mako.vita.code.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.LiveWords
import dev.mako.vita.protocol.PreviewChooser
import dev.mako.vita.protocol.PreviewClose
import dev.mako.vita.protocol.PreviewControl
import dev.mako.vita.protocol.PreviewDownload
import dev.mako.vita.protocol.PreviewHostSetup
import dev.mako.vita.protocol.PreviewInput
import dev.mako.vita.protocol.PreviewPointer
import dev.mako.vita.protocol.PreviewProbe
import dev.mako.vita.protocol.PreviewSelect
import dev.mako.vita.protocol.VideoSize
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.await
import dev.mako.vita.protocol.copiedHere
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.statusError
import dev.mako.vita.protocol.str
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.BufferedSink
import okio.ByteString

/** Watches one browser tab that runs on a machine, and controls it when the session may. */
class PreviewStream(
    private val connection: EnvironmentConnection,
    private val media: MediaHttp,
    private val threadId: String,
    private val tabId: String,
    /** A viewer that only watches is never handed control of the page. */
    private val interactive: Boolean,
) {
    sealed interface Phase {
        data object Connecting : Phase
        data object Live : Phase

        sealed interface Failed : Phase
        data object Gone : Failed
        data class Setup(val need: PreviewHostSetup) : Failed
        /** [detail] is what the machine said about it. */
        data class Broken(val trouble: Trouble, val detail: String? = null) : Failed
    }

    enum class Trouble { TooSlow, Unavailable, Refused }

    sealed interface Event {
        data class Clipboard(val text: String) : Event
        data class Download(val file: PreviewDownload) : Event
        data class Pointer(val pointer: PreviewPointer) : Event
        data class Probe(val probe: PreviewProbe) : Event
    }

    private class End(val code: Int, val reason: String, val refused: Boolean, val opened: Boolean)

    private val _phase = MutableStateFlow<Phase>(Phase.Connecting)
    private val _control = MutableStateFlow<PreviewControl?>(null)
    private val _viewport = MutableStateFlow<VideoSize?>(null)
    private val _frame = MutableStateFlow<Bitmap?>(null)
    private val _chooser = MutableStateFlow<PreviewChooser?>(null)
    private val _select = MutableStateFlow<PreviewSelect?>(null)
    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val phase: StateFlow<Phase> = _phase.asStateFlow()
    val control: StateFlow<PreviewControl?> = _control.asStateFlow()

    /** The page's own size, in CSS pixels. */
    val viewport: StateFlow<VideoSize?> = _viewport.asStateFlow()

    /** The newest picture, already on the graphics chip. */
    val frame: StateFlow<Bitmap?> = _frame.asStateFlow()
    val chooser: StateFlow<PreviewChooser?> = _chooser.asStateFlow()
    val select: StateFlow<PreviewSelect?> = _select.asStateFlow()
    val events: SharedFlow<Event> = _events.asSharedFlow()

    /** The largest picture worth sending. It only grows, since a smaller screen can still use it. */
    private val cap = MutableStateFlow<VideoSize?>(null)
    @Volatile private var pageSize: VideoSize? = null
    @Volatile private var socket: WebSocket? = null
    @Volatile private var takesCap = false
    @Volatile private var ticket: String? = null
    private val pictures = Channel<ByteString>(Channel.CONFLATED)

    /** Tells the stream how much room there is: [width] by [height] CSS pixels, [scale] real pixels each. */
    fun resize(width: Int, height: Int, scale: Float) {
        if (width < 1 || height < 1) return
        val size = VideoSize(width, height)
        if (size == pageSize) return
        pageSize = size
        if (interactive) send(PreviewInput.resize(width, height))
        val side = maxOf(width, height)
        val ratio = scale.coerceIn(1f, 2f)
        val wide = ((if (interactive) width else side) * ratio).toInt()
        val high = ((if (interactive) height else side) * ratio).toInt()
        val now = cap.value
        if (now != null && now.width >= wide && now.height >= high) return
        val next = VideoSize(maxOf(wide, now?.width ?: 0), maxOf(high, now?.height ?: 0))
        cap.value = next
        // Reconnecting drops control, so only a server that cannot change the size in place pays for it.
        if (now != null) if (takesCap) socket?.send(PreviewInput.frameCap(next.width, next.height).toString()) else socket?.close(1000, null)
    }

    /** Sends input. False when this viewer may not act, which is the usual reason nothing happens. */
    fun send(input: JsonObject): Boolean {
        val control = _control.value ?: return false
        if (!control.canOperate || (!control.mine && input["type"].str() != "takeControl")) return false
        return socket?.send(input.toString()) == true
    }

    fun closeSelect() {
        _select.value = null
    }

    /** Streams until cancelled or until trying again cannot help. */
    suspend fun run() = coroutineScope {
        _phase.value = Phase.Connecting
        val decoding = launch(Dispatchers.Default) { decode() }
        // A dialog can hold a page back before it draws anything, so either one counts as a start.
        val watchdog = launch {
            connection.link.first { it == Link.Online }
            delay(FirstFrameMs)
            if (_phase.value == Phase.Connecting) {
                _phase.value = Phase.Broken(Trouble.TooSlow)
                socket?.cancel()
            }
        }
        launch {
            _phase.first { it != Phase.Connecting }
            watchdog.cancel()
        }
        try {
            supervise()
        } finally {
            socket?.close(1000, null)
            socket = null
            decoding.cancel()
            watchdog.cancel()
            _control.value = null
            _chooser.value = null
            _select.value = null
        }
    }

    private suspend fun supervise() {
        var failures = 0
        var refusals = 0
        cap.filterNotNull().first()
        while (_phase.value !is Phase.Failed) {
            connection.link.first { it == Link.Online }
            val end = try {
                ticket = connection.mediaTicket()
                attempt {
                    failures = 0
                    refusals = 0
                }
            } catch (error: HttpStatusException) {
                End(0, error.message.orEmpty(), refused = error.status == 401 || error.status == 403, opened = false)
            } catch (error: IOException) {
                End(0, error.message.orEmpty(), refused = false, opened = false)
            }
            _control.value = null
            _chooser.value = null
            _select.value = null
            if (_phase.value is Phase.Failed) return
            when {
                end.code == PreviewClose.Gone -> _phase.value = Phase.Gone
                end.code == PreviewClose.HostSetup -> _phase.value = Phase.Setup(setup ?: decode(PreviewHostSetup.serializer(), end.reason) ?: PreviewHostSetup())
                end.code == PreviewClose.Unavailable ->
                    _phase.value = Phase.Broken(Trouble.Unavailable, unavailable ?: end.reason.ifEmpty { null })
                end.refused || PreviewClose.unauthorized(end.code) -> {
                    if (++refusals >= MaxRefusals) {
                        _phase.value = Phase.Broken(Trouble.Refused)
                    } else {
                        _phase.value = Phase.Connecting
                        if (refusals > 1) delay(1_000L shl (refusals - 1))
                    }
                }
                else -> {
                    _phase.value = Phase.Connecting
                    delay(minOf(500L shl failures.coerceAtMost(5), 10_000L))
                    failures++
                }
            }
        }
    }

    @Volatile private var setup: PreviewHostSetup? = null
    @Volatile private var unavailable: String? = null

    /** The address of one of the stream's own routes, with everything it needs to be let in. */
    private fun url(path: String, build: HttpUrl.Builder.() -> Unit): HttpUrl =
        connection.baseUrl.toHttpUrl().newBuilder().encodedPath("/api/preview-stream/$path").query(null)
            .addQueryParameter("threadId", threadId).addQueryParameter("tabId", tabId).apply(build)
            .addQueryParameter("wsTicket", ticket.orEmpty()).build()

    /**
     * A page that stands still may never send its first picture, when the change to this screen's size
     * meets the start of the stream. Pausing and carrying on makes the machine send one.
     */
    private suspend fun askForPicture(socket: WebSocket, drew: () -> Boolean) {
        for (wait in FirstPictureMs) {
            delay(wait)
            if (drew()) return
            if (_control.value == null || _control.value?.dialog != null) continue
            socket.send(PreviewInput.Pause.toString())
            socket.send(PreviewInput.Resume.toString())
        }
    }

    private suspend fun attempt(onFrame: () -> Unit): End = coroutineScope {
        val ended = CompletableDeferred<End>()
        val size = cap.value ?: VideoSize(1, 1)
        takesCap = false
        setup = null
        unavailable = null
        val address = url("ws") {
            addQueryParameter("maxWidth", size.width.toString())
            addQueryParameter("maxHeight", size.height.toString())
            if (!interactive) addQueryParameter("interactive", "false")
        }
        var opened = false
        val drew = AtomicBoolean()
        val socket = media.sockets.newWebSocket(Request.Builder().url(address).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened = true
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                webSocket.send(Ack)
                onFrame()
                // An empty one only measures the connection.
                if (bytes.size > 0) {
                    drew.set(true)
                    pictures.trySend(bytes)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = runCatching { WireJson.parseToJsonElement(text).obj() }.getOrNull() ?: return
                receive(webSocket, message, text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                ended.complete(End(code, reason, refused = false, opened))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                ended.complete(End(code, reason, refused = false, opened))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                ended.complete(End(0, t.message.orEmpty(), refused = !opened && response != null, opened))
            }
        })
        this@PreviewStream.socket = socket
        val asking = launch { askForPicture(socket, drew::get) }
        try {
            ended.await()
        } finally {
            asking.cancel()
            if (this@PreviewStream.socket === socket) this@PreviewStream.socket = null
            socket.cancel()
        }
    }

    private fun receive(from: WebSocket, message: JsonObject, text: String) {
        when (message["type"].str()) {
            "frameCapSupported" -> {
                takesCap = true
                cap.value?.let { from.send(PreviewInput.frameCap(it.width, it.height).toString()) }
            }
            "hostSetup" -> setup = decode(PreviewHostSetup.serializer(), text)
            "unavailable" -> unavailable = message["message"].str()
            "control" -> {
                val before = _control.value
                val next = decode(PreviewControl.serializer(), text) ?: return
                _control.value = next
                if (!next.mine) _select.value = null
                if (next.mine && before?.mine != true) pageSize?.let { from.send(PreviewInput.resize(it.width, it.height).toString()) }
                if (next.dialog?.type == "auth") _phase.update { if (it == Phase.Connecting) Phase.Live else it }
            }
            "viewport" -> {
                val width = message["width"]?.toString()?.toFloatOrNull()?.toInt() ?: return
                val height = message["height"]?.toString()?.toFloatOrNull()?.toInt() ?: return
                if (width > 0 && height > 0) _viewport.value = VideoSize(width, height)
            }
            "pointer" -> decode(PreviewPointer.serializer(), text)?.let { _events.tryEmit(Event.Pointer(it)) }
            "probe" -> decode(PreviewProbe.serializer(), text)?.let { _events.tryEmit(Event.Probe(it)) }
            "clipboard" -> copiedHere(_control.value, message["text"].str())?.let { _events.tryEmit(Event.Clipboard(it)) }
            "download" -> decode(PreviewDownload.serializer(), text)?.let { _events.tryEmit(Event.Download(it)) }
            "fileChooser" -> _chooser.value = decode(PreviewChooser.serializer(), text)
            "fileChooserClosed" -> _chooser.update { if (it?.id == message["id"].str()) null else it }
            "selectMenu" -> _select.value = decode(PreviewSelect.serializer(), text)
            "selectMenuClosed" -> _select.update { if (it?.id == message["id"].str()) null else it }
        }
    }

    private fun <T> decode(type: DeserializationStrategy<T>, text: String): T? =
        runCatching { WireJson.decodeFromString(type, text) }.getOrNull()

    /** One picture at a time, always the newest. A slow phone skips pictures instead of falling behind. */
    private suspend fun decode() {
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE }
        for (jpeg in pictures) {
            val bytes = jpeg.toByteArray()
            val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: continue
            _frame.value = picture
            _phase.update { if (it is Phase.Failed) it else Phase.Live }
        }
    }

    /** Fetches a file the page downloaded on the machine. The caller closes the response. */
    suspend fun download(id: String): Response {
        ticket = connection.mediaTicket()
        val response = media.streams.newCall(Request.Builder().url(url("download") { addQueryParameter("id", id) }).build()).await()
        if (!response.isSuccessful) {
            response.close()
            throw IOException(statusError(response.code))
        }
        return response
    }

    /** Hands files to the page's picker. No files at all means it was cancelled. */
    suspend fun upload(chooser: PreviewChooser, files: List<Pair<String, RequestBody>>) = withContext(Dispatchers.IO) {
        ticket = connection.mediaTicket()
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
        files.forEach { (name, content) -> body.addFormDataPart("file", name, content) }
        val request = Request.Builder().url(url("upload") { addQueryParameter("chooser", chooser.id) })
        // OkHttp will not build a form without parts, but that is how the page's picker is cancelled.
        request.post(if (files.isEmpty()) EmptyForm else body.build())
        media.streams.newCall(request.build()).await().use { response ->
            if (!response.isSuccessful) {
                throw IOException(response.body.string().take(300).ifBlank { LiveWords.current.filesRefused() })
            }
        }
        _chooser.update { if (it?.id == chooser.id) null else it }
    }

    private object EmptyForm : RequestBody() {
        private const val Boundary = "vita-empty"
        override fun contentType() = "multipart/form-data; boundary=$Boundary".toMediaType()
        override fun writeTo(sink: BufferedSink) {
            sink.writeUtf8("--$Boundary--\r\n")
        }
    }

    private companion object {
        val Ack = PreviewInput.Ack.toString()
        const val FirstFrameMs = 15_000L
        val FirstPictureMs = listOf(600L, 1_200L, 2_400L, 4_800L)
        const val MaxRefusals = 3
    }
}
