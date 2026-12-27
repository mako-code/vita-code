package dev.mako.vita.code

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Conversations on one computer, those that are there and those that are started. A command that comes again is only answered, as by the real one. */
internal class Talks(private val mac: StandInMac) {
    private val all = ConcurrentHashMap<String, (JsonObject) -> JsonElement>()
    private val known = ConcurrentHashMap<String, Talk>()
    private val taken = ConcurrentHashMap.newKeySet<String>()

    /** How long the computer takes to start a thread. */
    @Volatile var slow = 60L

    /** Agents take their time, and a turn ends only when the test says so. */
    @Volatile var goesOn = false

    fun of(id: String): Talk = known.getValue(id)

    /** Ends the turn that goes on in the thread [id], if there is one. */
    fun ends(id: String) = of(id).run { synchronized(this) { if (works) { answers("Done."); ends(); tell() } } }

    fun talk(id: String, title: String): Talk = Talk(mac, id, title).also { known[id] = it; all[id] = mac.answers.getValue("message.dispatch"); route() }

    private fun route() {
        mac.answers["message.dispatch"] = { asked ->
            if (taken.add(asked["commandId"].str()!!)) all.getValue(asked["threadId"].str()!!)(asked).also { if (!goesOn) ends(asked["threadId"].str()!!) } else json("""{"sequence":1}""")
        }
    }

    init {
        route()
        mac.answers["orchestration.launchThread"] = { asked ->
            if (taken.add(asked["commandId"].str()!!)) {
                Thread.sleep(slow)
                val first = asked["initialMessage"].obj()!!
                synchronized(this) { talk(asked["threadId"].str()!!, first["text"].str()!!.take(40)) }.apply { asked["runtimeMode"].str()?.let { mode = it }; starts(); said(first["text"].str()!!, first["messageId"].str()!!); tell() }
                if (!goesOn) ends(asked["threadId"].str()!!)
            }
            json("{}")
        }
    }
}

/** Where the button is that sends now, whatever it is called at the moment. */
internal fun Phone.sendButton(): Rect? = stops().lastOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { name -> name == "Send" || name == "Queue" } }?.boundsInRoot

/** Opens a new thread through the bar of Home, with the keyboard, and writes [text]. */
internal fun Phone.writeNew(text: String) {
    tap("New thread"); until("the box") { hears("What should happen?") }; turn(700)
    keyboard(1_000); turn(400)
    type(text); turn(400)
}

/** Where a finger comes down that means Send. */
internal fun Phone.onSend(): Offset = sendButton()!!.center

/** The header also says the project and computer. A restored bubble can be just below it
 * at any density, and the same words in an editor are still a draft. */
internal fun Phone.bubbles(text: String): Int = stops().count {
    it.says() == text && it.config.getOrNull(SemanticsProperties.EditableText) == null
}
