package dev.mako.vita.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class DeviceSummary(
    val hostId: String,
    val id: String,
    val platform: String,
    val name: String,
    val version: String = "",
    val booted: Boolean = false,
    val physical: Boolean = false,
)

@Serializable
data class DeviceTool(val requiredVersion: String = "", val installedVersions: List<String> = emptyList(), val runningVersion: String? = null)

@Serializable
data class DeviceTools(val hub: DeviceTool = DeviceTool(), val agent: DeviceTool = DeviceTool()) {
    val outdated: Boolean
        get() = listOf(hub, agent).any { it.installedVersions.isNotEmpty() && it.requiredVersion !in it.installedVersions }
}

@Serializable
data class DeviceHost(
    val id: String,
    val label: String = id,
    val kind: String = "local",
    val tools: DeviceTools? = null,
    val toolInspectionError: String? = null,
)

@Serializable
data class DeviceHostStatus(val status: String = "idle", val detail: String? = null)

@Serializable
data class DeviceSession(val threadId: String, val hostId: String, val deviceId: String, val platform: String, val openedAt: String = "")

@Serializable
data class DeviceState(
    val supportsHostRetry: Boolean = false,
    val supportsToolInspection: Boolean = false,
    val hosts: List<DeviceHost> = emptyList(),
    val easHosts: List<DeviceHost> = emptyList(),
    val simlockHosts: List<DeviceHost> = emptyList(),
    val hostStatuses: Map<String, DeviceHostStatus> = emptyMap(),
    val devices: List<DeviceSummary> = emptyList(),
    val sessions: List<DeviceSession> = emptyList(),
) {
    val allHosts: List<DeviceHost> get() = hosts + easHosts + simlockHosts
}

/** A device open in a thread. The machine is part of its identity, because Android serials repeat. */
data class ThreadDevice(val session: DeviceSession, val name: String, val detail: String, val host: DeviceHost?) {
    val key: String get() = "${session.hostId}\n${session.deviceId}"
    val ios: Boolean get() = session.platform == "ios"

    /** Such a host speaks the simulator protocol for both platforms, and has no picture stream. */
    val leased: Boolean get() = host?.kind == "simlock"
}

fun DeviceState?.devicesOf(threadId: String): List<ThreadDevice> = this?.sessions.orEmpty().filter { it.threadId == threadId }.map { session ->
    val device = this?.devices?.find { it.hostId == session.hostId && it.id == session.deviceId }
    val host = this?.allHosts?.find { it.id == session.hostId }
    ThreadDevice(
        session,
        device?.name ?: if (session.platform == "ios") "iOS Simulator" else "Android Emulator",
        listOfNotNull(device?.version?.ifEmpty { null }, host?.label).joinToString(" · "),
        host,
    )
}

fun decodeDeviceState(json: JsonObject): DeviceState = WireJson.decodeFromJsonElement(DeviceState.serializer(), json)

/** The simulator's screen as its own socket reports it. */
@Serializable
data class DeviceScreen(val width: Float, val height: Float, val orientation: String = "portrait", val inputUnavailable: Boolean = false) {
    private val sideways: Boolean get() = orientation == "landscape_left" || orientation == "landscape_right"

    /** Width over height as the user holds it. */
    val aspect: Float get() = if (sideways) maxOf(width, height) / minOf(width, height) else minOf(width, height) / maxOf(width, height)

    /** Frames arrive as the panel scans them, so a turned device has to be turned back. In degrees clockwise. */
    val rotation: Int get() = if (width > height) 0 else when (orientation) {
        "landscape_left" -> 90
        "landscape_right" -> 270
        "portrait_upside_down" -> 180
        else -> 0
    }

    /** A point of the upright picture, in the panel's own directions. Both run from 0 to 1. */
    fun raw(x: Float, y: Float): Pair<Float, Float> = when (rotation) {
        90 -> y to 1 - x
        270 -> 1 - y to x
        180 -> 1 - x to 1 - y
        else -> x to y
    }

    val next: String get() = Orientations[(Orientations.indexOf(orientation) + 1) % Orientations.size]
}

private val Orientations = listOf("portrait", "landscape_left", "portrait_upside_down", "landscape_right")

enum class DeviceButton { Home, Back, Recents }

/** Input for Android devices: JSON text on the video socket. */
object AndroidDeviceInput {
    const val ResetVideo = """{"type":"reset-video","ack":false}"""
    private const val MaxTextBytes = 300

    fun touch(action: String, x: Float, y: Float) = message("touch") { put("action", action); put("x", x); put("y", y) }
    fun key(code: Int) = message("key") { put("keycode", code) }

    fun button(button: DeviceButton) = message(
        when (button) {
            DeviceButton.Home -> "home"
            DeviceButton.Back -> "back"
            DeviceButton.Recents -> "recents"
        },
    )

    /** One message per 300 bytes of text, the most the device's helper accepts. */
    fun text(text: String): List<String> {
        val pieces = ArrayList<String>()
        val piece = StringBuilder()
        var size = 0
        var at = 0
        while (at < text.length) {
            val code = text.codePointAt(at)
            val bytes = if (code < 0x80) 1 else if (code < 0x800) 2 else if (code < 0x10000) 3 else 4
            if (size + bytes > MaxTextBytes) {
                pieces += piece.toString()
                piece.setLength(0)
                size = 0
            }
            piece.appendCodePoint(code)
            size += bytes
            at += Character.charCount(code)
        }
        if (piece.isNotEmpty()) pieces += piece.toString()
        return pieces.map { message("text") { put("text", it) } }
    }

    private fun message(type: String, build: JsonObjectBuilder.() -> Unit = {}): String =
        buildJsonObject { put("type", type); build() }.toString()
}

/** Input for simulators: a tag byte, then JSON. */
object SimulatorInput {
    const val Screen = 0x82
    const val Admitted = 0x83

    fun touch(phase: String, x: Float, y: Float) = tagged(0x03) { put("type", phase); put("x", x); put("y", y) }

    fun button(button: DeviceButton) = tagged(0x04) {
        put("button", when (button) { DeviceButton.Home -> "home"; DeviceButton.Back -> "back"; DeviceButton.Recents -> "app_switcher" })
    }

    fun key(down: Boolean, usage: Int) = tagged(0x06) { put("type", if (down) "down" else "up"); put("usage", usage) }
    fun orientation(orientation: String) = tagged(0x07) { put("orientation", orientation) }

    private fun tagged(tag: Int, build: JsonObjectBuilder.() -> Unit): ByteArray =
        byteArrayOf(tag.toByte()) + buildJsonObject(build).toString().toByteArray()

    fun screen(bytes: ByteArray): DeviceScreen? = runCatching {
        WireJson.decodeFromString(DeviceScreen.serializer(), String(bytes, 1, bytes.size - 1))
    }.getOrNull()?.takeIf { it.width > 0 && it.height > 0 }

    /** A character as the key of a US keyboard and whether Shift is held, which is all a simulator can take. */
    fun usage(char: Char): Pair<Int, Boolean>? = when (char) {
        in 'a'..'z' -> 0x04 + (char - 'a') to false
        in 'A'..'Z' -> 0x04 + (char - 'A') to true
        in '1'..'9' -> 0x1e + (char - '1') to false
        '0' -> 0x27 to false
        '\n', '\r' -> 0x28 to false
        '\t' -> 0x2b to false
        ' ' -> 0x2c to false
        else -> Plain.indexOf(char).takeIf { it >= 0 }?.let { Usages[it] to false }
            ?: Shifted.indexOf(char).takeIf { it >= 0 }?.let { ShiftedUsages[it] to true }
    }

    private const val Plain = "-=[]\\;'`,./"
    private val Usages = listOf(0x2d, 0x2e, 0x2f, 0x30, 0x31, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38)
    private const val Shifted = "_+{}|:\"~<>?!@#$%^&*()"
    private val ShiftedUsages = Usages + listOf(0x1e, 0x1f, 0x20, 0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27)
}

/** Whether a device's settings ask for a transport this app does not have. */
fun JsonObject?.asksForWebRtc(): Boolean {
    val settings = this?.get("streamSettings").obj() ?: this?.get("stream").obj()
    return settings?.get("transport").str() == "webrtc"
}

/** Two presses this close together open the app switcher. */
class HomePress(private val withinMs: Long = 400) {
    private var last = Long.MIN_VALUE / 2

    fun press(at: Long): DeviceButton {
        val double = at - last < withinMs
        last = if (double) Long.MIN_VALUE / 2 else at
        return if (double) DeviceButton.Recents else DeviceButton.Home
    }
}

/** Notices when the phone is shaken: two jolts within [windowMs], then rest for [cooldownMs]. */
class ShakeDetector(private val threshold: Float = 1.8f, private val windowMs: Long = 600, private val cooldownMs: Long = 1_000) {
    private var jolt = Long.MIN_VALUE / 2
    private var shaken = Long.MIN_VALUE / 2

    /** [g] is the acceleration in multiples of gravity, gravity included. */
    fun sample(g: Float, atMs: Long): Boolean {
        if (atMs - shaken < cooldownMs || g < threshold) return false
        if (atMs - jolt > windowMs) {
            jolt = atMs
            return false
        }
        jolt = Long.MIN_VALUE / 2
        shaken = atMs
        return true
    }
}
