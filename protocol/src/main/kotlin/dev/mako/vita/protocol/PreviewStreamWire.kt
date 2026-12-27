package dev.mako.vita.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Who may act in a streamed tab right now, and the dialog the page is waiting on. */
@Serializable
data class PreviewControl(
    val canOperate: Boolean,
    val controller: String,
    val generation: Long = 0,
    val dialog: Dialog? = null,
) {
    @Serializable
    data class Dialog(
        val type: String,
        val message: String = "",
        val defaultValue: String = "",
        val dialogId: String? = null,
        val authChallengeId: String? = null,
    )

    val mine: Boolean get() = controller == "you"
}

/** What a copy in a streamed page puts on this phone's clipboard. Nothing while the agent or somebody else steers the page. */
fun copiedHere(control: PreviewControl?, text: String?): String? = text?.takeIf { control?.mine == true }

fun PreviewControl?.label(): String = when {
    this == null -> LiveWords.current.connecting()
    !canOperate -> LiveWords.current.readOnly()
    controller == "you" -> LiveWords.current.youControl()
    controller == "agent" -> LiveWords.current.agentControls()
    controller == "another-viewer" -> LiveWords.current.otherControls()
    else -> LiveWords.current.watching()
}

@Serializable
data class PreviewChooser(val id: String, val multiple: Boolean = false, val accept: String = "")

@Serializable
data class PreviewSelect(
    val id: String,
    val options: List<Option> = emptyList(),
    val selectedIndex: Int = -1,
) {
    @Serializable
    data class Option(val label: String, val disabled: Boolean = false)
}

@Serializable
data class PreviewDownload(val id: String, val fileName: String, val sizeBytes: Long = 0)

@Serializable
data class PreviewPointer(val phase: String, val x: Float, val y: Float, val sequence: Long = 0)

@Serializable
data class PreviewProbe(val x: Float, val y: Float, val editable: Boolean)

/** What the machine needs before it can run a browser, and the command that sets it up. */
@Serializable
data class PreviewHostSetup(val need: String = "sandbox", val command: String = "sudo npx t3 browser setup") {
    val message: String get() = if (need == "libraries") LiveWords.current.missingLibraries() else LiveWords.current.blockedSandbox()
}

object PreviewClose {
    const val Gone = 4404
    const val HostSetup = 4503
    const val Unavailable = 4500

    fun unauthorized(code: Int) = code == 1008 || code == 4401
}

/** The messages a viewer sends. Coordinates are CSS pixels of the page. */
object PreviewInput {
    val Ack = message("ack")
    val Pause = message("pause")
    val Resume = message("resume")
    val TakeControl = message("takeControl")
    val ReleaseControl = message("releaseControl")
    val Reload = message("reload")

    fun message(type: String, build: JsonObjectBuilder.() -> Unit = {}): JsonObject = buildJsonObject {
        put("type", type)
        build()
    }

    fun mouse(action: String, x: Float, y: Float, button: String, buttons: Int, clicks: Int, modifiers: Int = 0) = message("mouse") {
        put("action", action)
        put("x", x)
        put("y", y)
        put("button", button)
        put("buttons", buttons)
        put("clickCount", clicks)
        put("modifiers", modifiers)
    }

    fun wheel(x: Float, y: Float, dx: Float, dy: Float) = message("wheel") {
        put("x", x)
        put("y", y)
        put("deltaX", dx)
        put("deltaY", dy)
        put("modifiers", 0)
    }

    fun key(down: Boolean, key: String, code: String, keyCode: Int, text: String?, modifiers: Int) = message("key") {
        put("action", if (down) "down" else "up")
        put("key", key)
        put("code", code)
        put("keyCode", keyCode)
        if (down && text != null) put("text", text)
        put("modifiers", modifiers)
    }

    fun text(text: String) = message("text") { put("text", text) }
    fun navigate(url: String) = message("navigate") { put("url", url) }
    fun history(delta: Int) = message("history") { put("delta", delta) }
    fun probe(x: Float, y: Float) = message("probe") { put("x", x); put("y", y) }
    fun resize(width: Int, height: Int) = message("resize") { put("width", width); put("height", height) }
    fun frameCap(width: Int, height: Int) = message("frameCap") { put("maxWidth", width); put("maxHeight", height) }
    fun select(id: String, index: Int) = message("selectMenu") { put("id", id); put("index", index) }

    fun dialog(dialog: PreviewControl.Dialog, accept: Boolean, text: String = "", password: String = "") = message("dialog") {
        put("accept", accept)
        if (dialog.authChallengeId != null) put("authChallengeId", dialog.authChallengeId)
        if (accept && dialog.type == "prompt") put("promptText", text)
        if (accept && dialog.type == "auth") {
            put("username", text)
            put("password", password)
        }
    }

    fun modifiers(alt: Boolean, ctrl: Boolean, meta: Boolean, shift: Boolean): Int =
        (if (alt) 1 else 0) or (if (ctrl) 2 else 0) or (if (meta) 4 else 0) or (if (shift) 8 else 0)
}

/** Counts quick taps in one place, so the page sees double and triple clicks. */
class ClickCounter(private val slop: Float, private val withinMs: Long = 500) {
    private var time = Long.MIN_VALUE / 2
    private var x = 0f
    private var y = 0f
    private var button = ""
    private var count = 0

    fun click(at: Long, x: Float, y: Float, button: String): Int {
        val near = kotlin.math.hypot(x - this.x, y - this.y) < slop
        count = if (button == this.button && at - time < withinMs && near) count + 1 else 1
        time = at
        this.x = x
        this.y = y
        this.button = button
        return count
    }
}
