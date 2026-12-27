package dev.mako.vita.code.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/** What a link or another page wants to see on Home. */
sealed interface HomeWish {
    /** The list of all threads, below what goes on now. */
    data object Threads : HomeWish

    /** The search, with these [words] in it. */
    data class Search(val words: String = "") : HomeWish

    /** Only the threads of one project, or of one computer. With neither every filter goes. */
    data class Only(val environmentId: String? = null, val projectId: String? = null) : HomeWish

    /** What is settled, opened. */
    data object Settled : HomeWish
}

/** What the thread list and the frame around it (top bar, tabs, New thread button) tell each other. */
@Stable
class HomeFrame {
    /** Threads are being selected or searched, so the New thread button and the tabs step aside. */
    var busy by mutableStateOf(false)

    /** Where the New thread button leads: the project the list is filtered to, if any. */
    var newThread by mutableStateOf(Route.NewThread())

    /** Set by whoever leads to Home for something. Home does it once it is in front, and sets this back to null. */
    var wish by mutableStateOf<HomeWish?>(null)

    /** Set by the frame: leads to Home for something, from any page. */
    var toHome: (HomeWish) -> Unit by mutableStateOf({})

    /** Goes up when the tab in front is touched again. Its list then goes back to the top. */
    var toTop by mutableIntStateOf(0)

    /** Set by Home while its own warning about a computer in trouble can be seen. The bar does not say it a second time then, and it counts as read. */
    var warns by mutableStateOf(false)

    /** Set by the frame while another screen covers the list completely. The list then stops updating. */
    var covered by mutableStateOf(false)

    /** Set by the frame while a page is open over the list, also one that is on its way or only something in the bar. Back belongs to it. */
    var under by mutableStateOf(false)

    /** A search or a link led to this thread. Keep its row on the way back without changing a saved section. */
    var returnTo by mutableStateOf<String?>(null)

    /** Set by the frame to the thread shown beside the list, as `environment:thread`. */
    var openThread by mutableStateOf<String?>(null)
}

/** Made by the frame for as long as it is on screen, so nothing set here can outlive the activity. */
val LocalHomeFrame = staticCompositionLocalOf<HomeFrame> { error("No home frame") }

/** Whether the tab a screen belongs to is the one shown. The others stay composed behind it. */
val LocalTabShown = compositionLocalOf { true }

/** The place a page belongs to, by its number in the bar. Null outside of the places. */
val LocalPlace = staticCompositionLocalOf<Int?> { null }

/** A touch on the place that is already in front leads back to the top of its [list]. */
@Composable
fun BackToTop(frame: HomeFrame, front: Boolean, list: LazyListState) {
    val seen = remember { intArrayOf(frame.toTop) }
    LaunchedEffect(frame.toTop) {
        if (front && frame.toTop != seen[0]) list.animateScrollToItem(0)
        seen[0] = frame.toTop
    }
}
