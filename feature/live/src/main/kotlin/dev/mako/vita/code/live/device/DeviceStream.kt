package dev.mako.vita.code.live.device

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.view.KeyEvent
import android.view.Surface
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.MediaHttp
import dev.mako.vita.code.data.may
import dev.mako.vita.code.live.character
import dev.mako.vita.code.live.hardwareKey
import dev.mako.vita.protocol.AndroidDeviceInput
import dev.mako.vita.protocol.AvccDemuxer
import dev.mako.vita.protocol.DeviceButton
import dev.mako.vita.protocol.DeviceScreen
import dev.mako.vita.protocol.H264
import dev.mako.vita.protocol.HomePress
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.MjpegSplitter
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SemuPacket
import dev.mako.vita.protocol.SimulatorInput
import dev.mako.vita.protocol.ThreadDevice
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.asksForWebRtc
import dev.mako.vita.protocol.await
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** How the picture lies in its frame: the shape of the screen, and how far it is turned clockwise. */
internal data class DeviceShape(val aspect: Float, val rotation: Int = 0)

/** Shows the screen of a simulator, emulator or phone on another machine, and carries input to it. */
internal class DeviceStream(private val connection: EnvironmentConnection, private val media: MediaHttp, private val device: ThreadDevice) {
    sealed interface Phase {
        data class Connecting(val detail: String? = null) : Phase
        data object Live : Phase
        /** [detail] is a reason the machine gave. */
        data class Failed(val trouble: Trouble, val detail: String? = null) : Phase
    }

    enum class Trouble { NoControl, WebRtcOnly, NoPicture, Refused, CannotPlay, Gone, LeaseOver }

    private class Stop(val trouble: Trouble, val detail: String? = null) : Exception(trouble.name)

    /** The access that was used no longer counts. A new one usually does. */
    private class Refused : IOException("The machine turned the stream down")

    private val _phase = MutableStateFlow<Phase>(Phase.Connecting())
    private val _input = MutableStateFlow(false)
    private val _shape = MutableStateFlow<DeviceShape?>(null)
    private val _picture = MutableStateFlow<Bitmap?>(null)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    /** Whether touches and keys reach the device. */
    val input: StateFlow<Boolean> = _input.asStateFlow()
    val shape: StateFlow<DeviceShape?> = _shape.asStateFlow()

    /** A still picture that stands in for video, before it starts or where it can't be played. */
    val picture: StateFlow<Bitmap?> = _picture.asStateFlow()

    /** Whether this session may only watch. */
    val watchOnly: Boolean get() = !connection.may(Scope.OrchestrationOperate)

    private val simulator = device.ios || device.leased
    private val decoder = MutableStateFlow<VideoDecoder?>(null)
    private val broken = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var socket: WebSocket? = null
    @Volatile private var admitted = false
    @Volatile private var screen: DeviceScreen? = null
    @Volatile private var pictures = false
    @Volatile private var video: Call? = null
    @Volatile private var hurry = false
    private val home = HomePress()

    /** Gives the stream something to draw on. Taking it away returns only once nothing draws there. */
    fun setSurface(surface: Surface?) {
        val old = decoder.value
        decoder.value = surface?.let { VideoDecoder(it, ::shown, onBroken = { broken.trySend(Unit) }) }
        old?.stop()
        // A new surface starts empty, and only a full picture can fill it.
        if (surface == null) return
        if (simulator) again() else askForKeyframe()
    }

    /** Starts the simulator's video over at once. */
    private fun again() {
        hurry = true
        video?.cancel()
    }

    private fun shown() {
        if (!pictures) _picture.value = null
        _phase.update { if (it is Phase.Failed) it else Phase.Live }
    }

    /** Streams until cancelled or until trying again cannot help. */
    suspend fun run() = withContext(Dispatchers.Default) {
        _phase.value = Phase.Connecting()
        if (!simulator && watchOnly) {
            // The machine carries an Android screen and its controls over one socket, and opens that only to those who may use both.
            _phase.value = Phase.Failed(Trouble.NoControl)
            return@withContext
        }
        try {
            coroutineScope {
                val first = launch { firstPicture() }
                if (simulator) {
                    if (!watchOnly) launch { keepTrying { simulatorInput() } }
                    keepTrying({ hurry.also { hurry = false } }) { simulatorVideo() }
                } else {
                    keepTrying { android() }
                }
                first.cancel()
            }
        } catch (stop: Stop) {
            _phase.value = Phase.Failed(stop.trouble, stop.detail)
        } finally {
            _input.value = false
            socket?.close(1000, null)
            socket = null
            decoder.value?.stop()
        }
    }

    /** Ends a stream that connects but never shows anything, each time it has to start over. */
    private suspend fun firstPicture() {
        while (true) {
            _phase.first { it is Phase.Connecting }
            connection.link.first { it == Link.Online }
            val shown = withTimeoutOrNull(FirstPictureMs) { _phase.first { it !is Phase.Connecting } }
            if (shown == null && connection.link.value == Link.Online) {
                throw Stop(if (locked()) Trouble.WebRtcOnly else Trouble.NoPicture)
            }
        }
    }

    private suspend fun keepTrying(atOnce: () -> Boolean = { false }, attempt: suspend () -> Unit) {
        var refusals = 0
        while (true) {
            connection.link.first { it == Link.Online }
            val started = SystemClock.elapsedRealtime()
            try {
                attempt()
            } catch (_: Refused) {
                if (SystemClock.elapsedRealtime() - started > 30_000) refusals = 0
                if (++refusals >= 3) throw Stop(Trouble.Refused)
                if (refusals == 1) continue
            } catch (error: HttpStatusException) {
                if (error.status == 401 || error.status == 403) throw Stop(Trouble.Refused)
            } catch (_: IOException) {
                // The machine, the device or the network went away for a moment.
            }
            coroutineContext.ensureActive()
            if (!atOnce()) delay(RetryMs)
        }
    }

    // Addresses

    private suspend fun url(path: String, build: HttpUrl.Builder.() -> Unit = {}): HttpUrl {
        val ticket = connection.mediaTicket()
        return connection.baseUrl.toHttpUrl().newBuilder().encodedPath("/api/device-hub/vendor").addEncodedPathSegments(path).query(null).apply(build)
            .addQueryParameter("hostId", device.session.hostId).addQueryParameter("wsTicket", ticket).build()
    }

    private suspend fun helper(path: String) = url("serve-sim/helper/${HttpUrl.Builder().scheme("http").host("x").addPathSegment(device.session.deviceId).build().encodedPath.drop(1)}/$path")

    /** Whether the device is set to a transport this app leaves out. */
    private suspend fun locked(): Boolean = runCatching {
        val address = url(if (simulator) "serve-sim/api" else "serve-emu/api") { addQueryParameter("device", device.session.deviceId) }
        media.streams.newCall(Request.Builder().url(address).build()).await().use { response ->
            WireJson.parseToJsonElement(response.body.string()).obj().asksForWebRtc()
        }
    }.getOrDefault(false)

    /** Runs one socket to its end. */
    private suspend fun converse(address: HttpUrl, onOpen: () -> Unit, onText: (String) -> Unit, onBytes: (ByteString) -> Unit) {
        val ended = CompletableDeferred<IOException?>()
        val opened = AtomicBoolean()
        val next = media.sockets.newWebSocket(Request.Builder().url(address).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened.set(true)
                socket = webSocket
                onOpen()
            }

            override fun onMessage(webSocket: WebSocket, text: String) = onText(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onBytes(bytes)

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                when (code) {
                    LeaseEnded -> ended.completeExceptionally(Stop(Trouble.LeaseOver, reason.ifEmpty { null }))
                    1008, 4401 -> ended.completeExceptionally(Refused())
                    else -> ended.complete(null)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!opened.get() && response != null) ended.completeExceptionally(Refused()) else ended.complete(null)
            }
        })
        try {
            ended.await()
        } finally {
            if (socket === next) socket = null
            _input.value = false
            next.cancel()
        }
    }

    // Android devices

    private suspend fun android() = coroutineScope {
        _phase.update { if (it is Phase.Live) Phase.Connecting() else it }
        val address = url("serve-emu/ws") {
            addQueryParameter("device", device.session.deviceId)
            addQueryParameter("frame-meta", "1")
        }
        decoder.filterNotNull().first()
        // A decoder that gave up, or that is new because the surface is, starts from the next full picture.
        val watching = launch { for (event in broken) askForKeyframe() }
        try {
            converse(
                address,
                onOpen = { _input.value = true },
                onText = { text ->
                    if (runCatching { WireJson.parseToJsonElement(text).obj()?.get("type").str() }.getOrNull() == "video-session") {
                        decoder.value?.stop()
                        askForKeyframe()
                    }
                },
                onBytes = { packet(SemuPacket.parse(it.toByteArray())) },
            )
        } finally {
            watching.cancel()
            decoder.value?.stop()
        }
    }

    private var askedAt = 0L

    private fun askForKeyframe() {
        val now = SystemClock.elapsedRealtime()
        if (now - askedAt < 250) return
        askedAt = now
        socket?.send(AndroidDeviceInput.ResetVideo)
    }

    private var ready: VideoDecoder? = null

    private fun packet(packet: SemuPacket) {
        val decoder = decoder.value ?: return
        val config = if (packet.keyframe) H264.configIn(packet.data, packet.offset) else null
        if (config != null) {
            if (!decoder.configure(config, 0)) {
                _phase.value = Phase.Failed(Trouble.CannotPlay)
                return
            }
            ready = decoder
            _shape.value = DeviceShape(config.size.width.toFloat() / config.size.height)
        } else if (ready !== decoder) {
            return askForKeyframe()
        }
        val start = if (packet.keyframe) H264.pictureStart(packet.data, packet.offset) else packet.offset
        if (!decoder.decode(packet.data, start, packet.keyframe)) askForKeyframe()
    }

    // Simulators

    private suspend fun simulatorVideo() {
        _phase.update { if (it is Phase.Live) Phase.Connecting() else it }
        if (pictures) return simulatorPictures()
        val decoder = decoder.filterNotNull().first()
        while (broken.tryReceive().isSuccess) Unit
        val call = media.streams.newCall(Request.Builder().url(helper("stream.avcc")).build())
        video = call
        val response = call.await()
        // The body never ends by itself, so leaving has to end it.
        coroutineScope {
            val guard = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
            try {
                response.use { read(it, decoder) }
            } finally {
                guard.cancel()
                decoder.stop()
            }
        }
    }

    private suspend fun read(response: Response, decoder: VideoDecoder) {
        when {
            response.code == 401 || response.code == 403 -> throw Refused()
            response.code == 409 && "stream_transport_locked" in response.body.string() -> throw Stop(Trouble.WebRtcOnly)
            response.code == 404 && device.leased -> throw Stop(Trouble.Gone)
            !response.isSuccessful -> throw IOException("The device answered ${response.code}")
        }
        var lengthSize = 4
        var turned = 0
        val demuxer = AvccDemuxer()
        val buffer = ByteArray(64 * 1024)
        val body = response.body.byteStream()
        while (true) {
            val count = runInterruptible(Dispatchers.IO) { body.read(buffer) }
            if (count < 0) return
            // A new request starts with a full picture, which is the only way to get one here.
            if (broken.tryReceive().isSuccess || this.decoder.value !== decoder) {
                hurry = true
                return
            }
            var again = turned != rotation() && ready === decoder
            demuxer.push(buffer, count) { record ->
                when (record.kind) {
                    AvccDemuxer.Kind.Config -> {
                        val config = H264.configFrom(record.payload)
                        turned = rotation()
                        lengthSize = H264.lengthSize(record.payload)
                        if (config == null || !decoder.configure(config, turned)) {
                            if (device.leased) throw Stop(Trouble.CannotPlay)
                            pictures = true
                            again = true
                        } else {
                            ready = decoder
                            if (screen == null) _shape.value = DeviceShape(config.size.width.toFloat() / config.size.height)
                        }
                    }
                    AvccDemuxer.Kind.Keyframe, AvccDemuxer.Kind.Delta -> {
                        val keyframe = record.kind == AvccDemuxer.Kind.Keyframe
                        val data = H264.toStartCodes(record.payload, lengthSize)
                        if (!decoder.decode(data, if (keyframe) H264.pictureStart(data) else 0, keyframe)) again = true
                    }
                    AvccDemuxer.Kind.Seed -> if (_phase.value !is Phase.Live) {
                        BitmapFactory.decodeByteArray(record.payload, 0, record.payload.size)?.let(::still)
                    }
                    AvccDemuxer.Kind.End -> {
                        val reason = runCatching { WireJson.parseToJsonElement(String(record.payload)).obj()?.get("reason").str() }.getOrNull()
                        throw Stop(Trouble.LeaseOver, reason)
                    }
                }
            }
            if (again) {
                hurry = true
                return
            }
        }
    }

    private fun still(bitmap: Bitmap) {
        if (screen == null) _shape.value = DeviceShape(bitmap.width.toFloat() / bitmap.height)
        _picture.value = bitmap
        _phase.update { if (it is Phase.Failed) it else Phase.Live }
    }

    /** Single pictures, for a simulator whose video this phone can't play. */
    private suspend fun simulatorPictures() = coroutineScope {
        val call = media.streams.newCall(Request.Builder().url(helper("stream.mjpeg")).build())
        val newest = Channel<ByteArray>(Channel.CONFLATED)
        val decoding = launch {
            for (jpeg in newest) BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE })?.let(::still)
        }
        val guard = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
        try {
            call.await().use { response ->
                if (response.code == 401 || response.code == 403) throw Refused()
                if (response.code == 409) throw Stop(Trouble.WebRtcOnly)
                if (!response.isSuccessful) throw IOException("The device answered ${response.code}")
                val splitter = MjpegSplitter()
                val buffer = ByteArray(64 * 1024)
                val body = response.body.byteStream()
                while (true) {
                    val count = runInterruptible(Dispatchers.IO) { body.read(buffer) }
                    if (count < 0) break
                    splitter.push(buffer, count) { newest.trySend(it) }
                }
            }
        } finally {
            guard.cancel()
            decoding.cancel()
        }
    }

    private fun rotation(): Int = if (device.ios) screen?.rotation ?: 0 else 0

    private suspend fun simulatorInput() {
        if (!device.leased) wakeHelper()
        admitted = false
        converse(
            url("serve-sim/helper/ws") { addQueryParameter("device", device.session.deviceId) },
            onOpen = {},
            onText = {},
            onBytes = { bytes ->
                when (if (bytes.size == 0) 0 else bytes[0].toInt() and 0xff) {
                    SimulatorInput.Admitted -> {
                        admitted = true
                        _input.value = screen?.inputUnavailable != true
                    }
                    SimulatorInput.Screen -> SimulatorInput.screen(bytes.toByteArray())?.let {
                        screen = it
                        _shape.value = DeviceShape(it.aspect, rotation())
                        _input.value = admitted && !it.inputUnavailable
                    }
                }
            },
        )
    }

    /** The helper takes input only once it captures the screen, and a request for pictures is what starts that. */
    private suspend fun wakeHelper() {
        withTimeoutOrNull(WakeMs) {
            val call = media.streams.newCall(Request.Builder().url(helper("stream.mjpeg")).build())
            try {
                call.await().use { response ->
                    if (response.code == 401 || response.code == 403) throw Refused()
                    if (response.isSuccessful) runInterruptible(Dispatchers.IO) { response.body.byteStream().read() }
                }
            } finally {
                call.cancel()
            }
        }
    }

    // Input

    private fun send(text: String) {
        if (_input.value) socket?.send(text)
    }

    private fun send(bytes: ByteArray) {
        if (_input.value) socket?.send(bytes.toByteString())
    }

    /** A finger at a spot of the upright picture. Both directions run from 0 to 1. */
    fun touch(action: Touch, x: Float, y: Float) {
        if (!simulator) return send(AndroidDeviceInput.touch(action.android, x, y))
        val (rawX, rawY) = if (device.ios) screen?.raw(x, y) ?: (x to y) else x to y
        send(SimulatorInput.touch(action.simulator, rawX, rawY))
    }

    enum class Touch(val android: String, val simulator: String) { Down("down", "begin"), Move("move", "move"), Up("up", "end") }

    fun press(button: DeviceButton) {
        val meant = if (button == DeviceButton.Home) home.press(SystemClock.elapsedRealtime()) else button
        if (simulator) send(SimulatorInput.button(meant)) else send(AndroidDeviceInput.button(meant))
    }

    fun rotate() {
        if (device.ios) send(SimulatorInput.orientation((screen ?: DeviceScreen(1f, 2f)).next))
    }

    /** Types text. False when a simulator has no key for part of it. */
    fun type(text: String): Boolean {
        if (!simulator) {
            AndroidDeviceInput.text(text).take(64).forEach(::send)
            return true
        }
        val keys = text.map { SimulatorInput.usage(it) }
        keys.filterNotNull().forEach { (usage, shift) ->
            if (shift) send(SimulatorInput.key(true, LeftShift))
            tap(usage)
            if (shift) send(SimulatorInput.key(false, LeftShift))
        }
        return null !in keys
    }

    private fun tap(usage: Int) {
        send(SimulatorInput.key(true, usage))
        send(SimulatorInput.key(false, usage))
    }

    fun backspace(times: Int) = repeat(times) { if (simulator) tap(0x2a) else send(AndroidDeviceInput.key(KeyEvent.KEYCODE_DEL)) }
    fun enter() = if (simulator) tap(0x28) else send(AndroidDeviceInput.key(KeyEvent.KEYCODE_ENTER))

    /** A key of a real keyboard. False when the device has no use for it. */
    fun key(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        if (simulator) {
            val usage = hardwareKey(event.keyCode)?.usage ?: return false
            send(SimulatorInput.key(down, usage))
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (down) press(DeviceButton.Back)
            return true
        }
        if (event.keyCode in passed) {
            if (down) send(AndroidDeviceInput.key(event.keyCode))
            return true
        }
        val typed = event.character() ?: return false
        if (down && !event.isCtrlPressed && !event.isMetaPressed) type(typed)
        return true
    }

    private companion object {
        const val FirstPictureMs = 15_000L
        const val RetryMs = 1_000L
        const val WakeMs = 2_000L
        const val LeaseEnded = 4001
        const val LeftShift = 0xe1
        val passed = setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_TAB,
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL, KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END,
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN,
        )
    }
}
