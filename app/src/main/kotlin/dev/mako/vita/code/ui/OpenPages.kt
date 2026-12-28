package dev.mako.vita.code.ui

import androidx.compose.runtime.saveable.Saver
import dev.mako.vita.protocol.WireJson
import kotlinx.serialization.Serializable

/**
 * The pages that lay open when Android made the screen anew, or ended the app while it was away. [now] is asked at the moment
 * they are kept, so nothing that was opened or closed just before is missed.
 */
internal class OpenPages(val before: Kept = Kept()) {
    /** What lay on each stage of the [Workspace]. [writes] is true while the keyboard is open for the page in front. */
    @Serializable
    data class Kept(val main: List<Route> = emptyList(), val side: List<Route> = emptyList(), val over: List<Route> = emptyList(), val writes: Boolean = false) {
        val all: List<Route> get() = main + side + over

        /** Only what comes back as it was. What lay on a page that does not is left out with it. */
        internal fun returning(): Kept {
            fun List<Route>.stays() = takeWhile { it.returns }.map { if (it is Route.Thread) it.copy(itemId = null) else it }
            val main = main.stays()
            val kept = Kept(main, if (main.size == this.main.size) side.stays() else emptyList(), over.stays())
            return kept.copy(writes = writes && kept.all.size == all.size)
        }
    }

    var now: () -> Kept = { before }

    companion object {
        val Saver = Saver<OpenPages, String>({ WireJson.encodeToString(Kept.serializer(), it.now().returning()) }) { OpenPages(WireJson.decodeFromString(Kept.serializer(), it)) }
    }
}

/**
 * The first start and the examples have a way of their own, a new thread is found again among the drafts, and a link to
 * connect a computer, into its own network, or to a potentially signed document URL is not written down.
 */
private val Route.returns: Boolean
    get() = this !is Route.Pair && this !is Route.Examples && this !is Route.Film && this !is Route.Onboarding && this !is Route.NewThread && this !is Route.AddProject && this !is Route.LocalPreview && this !is Route.WebPdf
