package dev.mako.vita.code.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.settings.SettingsPages
import dev.mako.vita.code.ui.chats.ChatsBeside
import dev.mako.vita.code.ui.motion.PageTrail
import dev.mako.vita.code.ui.motion.Passage
import dev.mako.vita.code.ui.motion.Stage

/** How much room the window has. */
enum class Room {
    /** One thing at a time, with the bar at the bottom. */
    Phone,

    /** One thing at a time, beside the rail. */
    Rail,

    /** A list and what was chosen from it. */
    Two,

    /** Also what belongs to a thread, such as its changes, next to the conversation. */
    Three;

    val rail: Boolean get() = this != Phone
    val panes: Boolean get() = this == Two || this == Three

    companion object {
        fun of(width: Float, height: Float): Room = when {
            width < 600 || height < 480 -> Phone
            width < 670 -> Rail
            width < 820 -> Two
            else -> Three
        }
    }
}

/** Screens that are only something in the bar, over whatever is open. */
val Route.inBar: Boolean get() = this is Route.NewThread

/** Screens about the app as a whole, which take the entire window. */
private val Route.whole: Boolean
    get() = inBar || this is Route.Settings || this is Route.Environment || this is Route.Pair || this is Route.Archive || this is Route.Bookmarks || this is Route.AddProject || this is Route.Workflows || this is Route.Examples || this is Route.Film || this is Route.Onboarding || this is Route.Pictures && threadId == null

/** Pages about the app itself. They belong to the settings, so the bar keeps the places on them. */
internal val Route.ofSettings: Boolean get() = this is Route.Settings || this is Route.Environment || this is Route.Archive

/** These settings also open inside the Usage tab. */
internal val Route.ofUsage: Boolean
    get() = this is Route.Settings && when (page?.substringBefore('/')) {
        SettingsPages.Usage, SettingsPages.UsageMore, SettingsPages.UsageAccount, SettingsPages.Year -> true
        else -> false
    }

/** The list a screen is one of. */
private val Route.home: Place
    get() = when (this) {
        is Route.PullRequest, is Route.PullRequestDiff -> Place.PullRequests
        is Route.Issue -> Place.Issues
        else -> Place.Home
    }

/** Screens that belong to a thread and are read together with it. */
private val Route.companion: Boolean
    get() = this is Route.Review || this is Route.Files || this is Route.File || this is Route.Terminal || this is Route.Browser ||
        this is Route.Device || this is Route.Attachment || this is Route.WebPdf || this is Route.WorkflowRun || this is Route.LocalPreview || this is Route.Pictures && threadId != null

/** Decides where each screen goes. The screens themselves never know how wide the window is. */
@Stable
class Workspace(val main: Stage<Route>, val side: Stage<Route>, val over: Stage<Route>, val sheets: SheetStack, val toasts: ToastState, single: MutableState<Boolean> = mutableStateOf(false)) {
    var room by mutableStateOf(Room.Phone)

    /** There is no list yet that anything could stand beside. Every page has the whole window, however wide it is, and the page to connect lies in the light of the first one. */
    var single by single
    private var here by mutableStateOf(Place.Home)

    /** How the pages of the places come and go. */
    val passage = Passage(main.scope, Place.Home.ordinal)

    /** The place in front. Set from here it simply is there, see [choose] for the way to one. */
    var place: Place
        get() = here
        internal set(value) {
            here = value
            passage.stand(value.ordinal)
        }

    /** The chats a finger goes through on the header of one. */
    val chats = ChatsBeside(main.beside)

    /** What is wrong and has been read, wherever that was. */
    var read by mutableStateOf<ReadTrouble?>(null)

    /** The tabs there are now, in their order. */
    var places by mutableStateOf<List<Place>>(Place.entries)
        internal set
    var listShown by mutableStateOf(true)

    /** Whether a list is really on screen. It also steps aside for lack of room, which [listShown] doesn't say. */
    var listVisible by mutableStateOf(false)

    /** The list lies over the open page, because there is no room for it beside one. */
    var listOver by mutableStateOf(false)
        private set

    private val Place.fullWidth get() = this == Place.Usage || this == Place.Gallery

    /** The gallery and usage charts use the full width beside the rail. Home does too until a chat opens. */
    val listAlone: Boolean get() = room.panes && (place.fullWidth || place == Place.Home && main.top == null)

    /** The same for the place that can be seen, which on the way to another one is still the old one up to the middle. */
    internal val listAloneNow: Boolean
        get() {
            val seen = passage.front
            return if (seen == place.ordinal) listAlone else room.panes && (Place.entries[seen].fullWidth || seen == Place.Home.ordinal && main.layers.none { it.leaving })
        }

    /** How the window is divided at this moment. It follows [listAloneNow] while nothing can be seen of either. */
    internal var laidAlone by mutableStateOf(true)

    /** Something is open and leaves the list no place of its own. */
    val listCrowded: Boolean get() = if (room == Room.Rail) main.layers.any { !it.leaving && !it.screen.inBar } else room == Room.Three && listShown && !listVisible && side.top != null

    /** Set while the list still slides away. */
    internal var listMoving by mutableStateOf(false)
    internal val listAfloat: Boolean get() = (listOver || listMoving) && listCrowded

    /** Puts the list away or brings it back, whichever way there is room for. */
    fun toggleList() {
        when {
            !room.rail -> return
            listOver -> listOver = false
            listCrowded -> listOver = true
            // With nothing open beside it the list is all there is.
            !room.panes || listAlone || main.top == null -> return
            else -> listShown = !listShown
        }
    }

    /** Brings the list on screen if there is any way to. */
    fun showList(): Boolean {
        if (over.top != null || !room.rail && main.top != null) return false
        if (listCrowded) listOver = true else listShown = true
        return true
    }

    fun closeList() {
        listOver = false
    }

    // What was open beside each list, for when its tab is chosen again.
    private val left = HashMap<Place, Pair<List<Route>, List<Route>>>()

    /** Shows another list. Beside it goes what was open there last. On one pane the list itself comes to the front. */
    fun choose(next: Place): Unit = PageTrail.because("to ${next.name}") {
        if (next == place) return@because
        shrink()
        listOver = false
        listShown = true
        if (room.panes) left[place] = main.open() to side.open()
        val (page, companion) = left.remove(next)?.takeIf { room.panes } ?: (emptyList<Route>() to emptyList())
        val old = passage.aim
        // Beside its list a page covers nothing.
        val new = passage.go(next.ordinal, covered = !room.panes && main.layers.any { !it.leaving && !it.floats })
        fun Stage<Route>.pass(screens: List<Route>) = pass(screens, { passage.away(old) }, { passage.away(new) }, { passage.rest(old) })
        main.pass(page)
        side.pass(companion.takeIf { room == Room.Three }.orEmpty())
        here = next
    }

    /** Touching the tab one is in: back to its list first, then to the top of it, or the list away and back. */
    fun chooseAgain() {
        when {
            // As everywhere beside what is written in the bar, a touch puts that away.
            main.top?.inBar == true -> main.pop()
            !room.rail || listAlone || room == Room.Rail && place == Place.Gallery && main.top == null -> frame.toTop++
            // Beside its threads Home is only a column. Its whole width is where one looks things over.
            place == Place.Home && room.panes -> { side.clear(); main.clear(); listShown = true }
            else -> toggleList()
        }
    }

    /** Leads to a list from outside, with nothing left open over it. */
    fun goTo(next: Place): Unit = PageTrail.because("to ${next.name}") {
        sheets.leave()
        over.dismiss()
        left.remove(next)
        if (next == place) { shrink(); listOver = false; listShown = true; if (room.panes) main.clear() else main.dismiss(); side.clear() } else choose(next)
    }

    /** The last computer is gone, and with it everything that was open on any. */
    fun startOver() = PageTrail.because("no computer before or after") {
        // The whole first page changes with it, so nothing closes by itself on top of that.
        for (stage in listOf(over, side, main)) stage.clear()
        goTo(Place.Home)
        left.clear()
    }

    fun step(by: Int) {
        if (over.top == null) choose(places[(places.indexOf(place) + by).mod(places.size)])
    }

    /** Whether [route] is what the list beside it chose, so going back would lead nowhere the user can't see. */
    fun besideList(route: Route): Boolean {
        if (!room.panes || !listVisible) return false
        // One that leaves with its place is still what it was.
        val own = main.layers.firstOrNull { it.screen == route } ?: return false
        return main.layers.firstOrNull { it.leaving == own.leaving } === own
    }

    /** The stage whose screen fills the window at the moment, though it has a place beside others. */
    var grown by mutableStateOf<Stage<Route>?>(null)
        private set

    /** What a screen on [stage] may know and do about its place. */
    fun paneOf(stage: Stage<Route>): Pane = object : Pane {
        override val canGrow get() = room.rail && stage.top?.companion == true
        override val grown get() = this@Workspace.grown === stage && canGrow
        override val fillsWindow get() = !room.rail || grown
        override fun toggle() {
            this@Workspace.grown = if (grown) null else stage.takeIf { canGrow }
        }
    }

    fun shrink() {
        grown = null
    }

    /** Shared with the thread list. It lives as long as the activity's screens do, and no longer. */
    val frame = HomeFrame()

    /** The part of the thread area the companion takes. */
    var sideShare by mutableFloatStateOf(0.45f)
    internal var mainAt = Offset.Zero
    internal var sideAt = Offset.Zero

    val fromList: Navigator = Way { route, origin, radius ->
        // Back from the Gallery tab returns to Home, including its search and any panes.
        // On a single pane switching tabs would discard a chat behind the floating list.
        if (route is Route.Pictures && route.environmentId == null && route.threadId == null &&
            place == Place.Home && !this@Workspace.single && over.top == null && (room.panes || main.top == null)
        ) return@Way goTo(Place.Gallery)
        val lay = listOver && !route.whole
        // A full-width page leaves no space for a chat. Show its own list alongside it.
        if (room.panes && place.fullWidth && !route.whole) choose(route.home)
        listOver = false
        when {
            room.panes && route.whole -> over.push(route, origin, radius)
            !room.panes && !lay -> main.push(route, origin?.translate(-mainAt), radius)
            else -> {
                side.clear()
                main.show(route)
            }
        }
    }
    val fromMain: Navigator = Way({ main.pop() }, { main.replace(it) }) { route, origin, radius ->
        when {
            room.panes && route.whole -> over.push(route, origin, radius)
            room == Room.Three && route.companion && main.top is Route.Thread -> side.show(route)
            else -> {
                if (route !is Route.Thread || main.top !is Route.Thread) side.clear()
                main.push(route, origin?.translate(-mainAt), radius)
            }
        }
    }
    val fromSide: Navigator = Way({ side.pop() }, { if (it.companion) side.replace(it) else fromMainOpen(it) }) { route, origin, radius ->
        if (route.companion) side.push(route, origin?.translate(-sideAt), radius) else fromMain.open(route, origin, radius)
    }
    val fromOver: Navigator = Way({ over.pop() }, {
        if (room.panes && !it.whole) {
            // What was written in the bar folds away over the page that comes of it.
            if (over.top?.inBar == true) over.pop() else over.clear()
            fromList.open(it)
        } else over.replace(it)
    }) { route, origin, radius ->
        // Keep the list underneath while reading a run or a bookmarked message.
        val ofList = over.top is Route.Workflows && route is Route.WorkflowRun || over.top is Route.Bookmarks && route is Route.Thread
        // Looked up while writing in the bar, so Back leads to the words again.
        val whileWriting = over.top?.inBar == true
        if (room.panes && !route.whole && !ofList && !whileWriting) {
            over.clear()
            fromList.open(route)
        } else {
            over.push(route, origin, radius)
        }
    }

    /** Keep the chat's reading position if it is still underneath the page being consulted. */
    fun returnTo(chat: Route.Thread) {
        fun Route.same() = this is Route.Thread && environmentId == chat.environmentId && threadId == chat.threadId
        fun Stage<Route>.reveal(): Boolean {
            val pages = open()
            val found = pages.indexOfLast { it.same() }
            if (found < 0) return false
            repeat(pages.lastIndex - found) { pop() }
            return true
        }
        shrink()
        closeList()
        if (over.reveal()) return
        if (main.reveal()) over.dismiss() else fromOutside.open(chat)
    }

    /** For links, shortcuts and notifications: the screen lands on top of the lists, so Back leads there. */
    val fromOutside: Navigator = Way({ back() }) { asked, origin, radius ->
        if (asked is Route.Thread) frame.returnTo = "${asked.environmentId}:${asked.threadId}"
        // A chat may have got another name since it was opened, and is the same page all the same.
        val open = main.top as? Route.Thread
        val route = if (asked is Route.Thread && asked.itemId == null && open?.environmentId == asked.environmentId && open.threadId == asked.threadId) open else asked
        sheets.leave()
        listOver = false
        if (over.top != null && !route.whole) over.clear()
        if (room.panes) fromList.open(route) else if (over.top != null) over.push(route, origin, radius) else main.push(route, origin, radius)
    }

    /**
     * What the page [route] on [stage] gets about with. It closes, or turns into another, only itself. By the time it has
     * decided that, it may lie beneath, and what is in front then is where somebody reads or writes.
     */
    fun ofPage(stage: Stage<Route>, route: Route, around: Navigator): Navigator = object : Navigator by around {
        private fun inFront() = (stage.top == route).also { if (!it) stage.layers.removeAll { layer -> !layer.leaving && layer.screen == route } }
        private fun <T> asked(act: () -> T): T = PageTrail.because("the page itself", act)
        override fun back() = asked { if (inFront()) around.back() }
        override fun openParent(parent: Route.Thread) = asked {
            if (stage.top != route) return@asked
            val pages = stage.open()
            val below = pages.getOrNull(pages.lastIndex - 1) as? Route.Thread
            if (below?.threadId == parent.threadId && below.environmentId == parent.environmentId) around.back()
            else around.open(parent)
        }
        override fun replace(route: Route) = asked { if (inFront()) around.replace(route) else around.open(route) }
    }

    /** A detail opened over a full-width tab on a phone needs its own list beside it.
     * Keep the existing layers. Choosing the tab would replace them with its previous stack. */
    private fun showBesideList(pages: List<Route>) {
        if (!place.fullWidth) return
        val owner = pages.firstOrNull { !it.whole }?.home ?: return
        left.remove(owner)
        place = owner
    }

    /** Folding the phone takes the third pane away. What was in it carries on over the conversation. */
    fun resize(next: Room): Unit = PageTrail.because("from ${room.name} to ${next.name}") {
        if (room == next) return@because
        room = next
        listOver = false
        shrink()
        // Beside a rail the settings are no place of their own but lie over the others.
        if (next.rail && place == Place.Settings) {
            val open = main.open()
            main.clear()
            place = Place.Home
            (if (next.panes) over else main).set(listOf(Route.Settings()) + open)
        }
        if (next != Room.Three && side.layers.isNotEmpty()) side.open().let { side.clear(); it.forEach(main::put) }
        // Pages about the whole app have the window beside panes, and else their place among the others.
        if (next.panes) {
            val pages = main.open()
            showBesideList(pages)
            val whole = pages.takeLastWhile { it.whole }
            repeat(whole.size) { main.take() }
            whole.forEach(over::put)
        } else if (over.open().any { it.inBar || it.ofSettings }) {
            val whole = over.open()
            over.clear()
            whole.forEach(main::put)
        }
        if (next == Room.Phone) {
            val open = main.open()
            val settings = open.indexOfLast { it == Route.Settings() }
            if (settings < 0) return@because
            place = Place.Settings
            main.set(open.drop(settings + 1))
        }
    }

    private fun Stage<Route>.open() = layers.filter { !it.leaving }.map { it.screen }

    /** Every page that lies open. */
    internal fun open(): OpenPages.Kept = OpenPages.Kept(main.open(), side.open(), over.open())

    /** Puts [pages] back where they lay, for a window that has [room] now. Where there is none beside each other they lie on each other, and [resize] sorts them. */
    internal fun reopen(pages: OpenPages.Kept, room: Room) {
        if (room.panes) showBesideList(pages.main)
        if (room != Room.Three) return main.set(pages.main + pages.side + pages.over)
        main.set(pages.main)
        side.set(pages.side)
        over.set(pages.over)
    }

    /** How much of the window's lower edge the bar takes now, in pixels. Read it while placing. */
    val dockTaken: Int get() = maxOf(over.dockTaken, main.dockTaken)

    /** The screen the user is looking at. */
    val front: Route? get() = over.top ?: main.top

    fun back(): Boolean = when {
        sheets.open -> false
        listOver && over.top == null -> true.also { listOver = false }
        grown != null && over.top == null -> true.also { shrink() }
        over.top != null -> true.also { over.pop() }
        over.top == null && main.foldPlaces() -> true
        side.top != null -> true.also { side.pop() }
        main.top != null -> true.also { main.pop() }
        place == Place.Gallery -> true.also { choose(Place.Home) }
        else -> false
    }

    private fun fromMainOpen(route: Route) = fromMain.open(route)

    private inner class Way(private val leave: () -> Unit = {}, private val swap: ((Route) -> Unit)? = null, private val go: (Route, Rect?, Float) -> Unit) : Navigator {
        // On one pane the settings are a place.
        override fun open(route: Route, origin: Rect?, originRadius: Float) = if (route == Route.Settings() && room == Room.Phone) goTo(Place.Settings) else go(route, origin, originRadius)
        override fun back() = leave()
        override fun replace(route: Route) = swap?.invoke(route) ?: open(route)
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = sheets.show(content)
        override fun toast(message: String, action: String?, onAction: () -> Unit) = toasts.show(message, action, onAction)
        override fun withdraw(message: String) = toasts.withdraw(message)
    }
}

/** Resolve at the time of the tap so all entry points see the same visible conversation. */
internal fun Workspace.newTask(graph: Graph, useHome: Boolean = place == Place.Home): Route.NewThread {
    if (!graph.prefs[DevicePrefs.useLastProject]) return Route.NewThread()
    val open = main.top as? Route.Thread
    if (open != null) {
        val shell = graph.environments.find(open.environmentId)?.shell?.value
        val id = shell?.threads?.get(open.threadId)?.projectId
        val project = id?.let { shell.projects[it] }
        if (project != null && !project.isScratch && project.archivedAt == null) {
            return Route.NewThread(open.environmentId, project.id).fromBar(graph)
        }
    }
    return if (useHome) frame.newThread.fromBar(graph) else Route.NewThread()
}

/** The plus in the rail and in the bottom bar reopens the same editor. A visible chat
 * suggests a destination, but must never move a draft written for a different one. */
private fun Route.NewThread.fromBar(graph: Graph): Route.NewThread {
    if (environmentId == null || projectId == null || !graph.drafts.whole) return this
    val key = Drafts.task()
    val draft = graph.drafts.open(key)
    if (draft.underway != null) return this
    val where = draft.place
    if (where != null && (where.environmentId != environmentId || where.projectId != projectId)) return this
    return copy(draftId = key)
}
