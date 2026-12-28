package dev.mako.vita.code.ui

import dev.mako.vita.code.R
import androidx.annotation.StringRes
import android.content.res.Resources
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.links.launch
import dev.mako.vita.code.ui.motion.Stage
import kotlinx.coroutines.delay
import dev.mako.vita.protocol.HomeMachine
import dev.mako.vita.protocol.ThreadSection
import dev.mako.vita.protocol.homeThreads
import dev.mako.vita.protocol.section
import dev.mako.vita.protocol.sortActive
import dev.mako.vita.protocol.sortPinned
import dev.mako.vita.protocol.threadLink

/** Commands a keyboard can give. The palette lists the same ones, so they are learned in one place. */
enum class Command(@StringRes val title: Int, val icon: String, val key: Int, val shift: Boolean = false, val ofThread: Boolean = false, val screen: ScreenKey? = null) {
    Palette(R.string.app_find, Icons.Search, KeyEvent.KEYCODE_K),
    NewThread(R.string.app_new_thread, Icons.Plus, KeyEvent.KEYCODE_N),
    Find(R.string.app_find_here, Icons.Search, KeyEvent.KEYCODE_F, screen = ScreenKey.Find),
    Search(R.string.app_search_threads, Icons.Search, KeyEvent.KEYCODE_F, shift = true, screen = ScreenKey.Search),
    NextTab(R.string.app_next_tab, Icons.Home, KeyEvent.KEYCODE_TAB),
    PreviousTab(R.string.app_previous_tab, Icons.Home, KeyEvent.KEYCODE_TAB, shift = true),
    ToggleList(R.string.app_toggle_list, Icons.Threads, KeyEvent.KEYCODE_B),
    Settings(R.string.app_settings, Icons.Gear, KeyEvent.KEYCODE_COMMA),
    Changes(R.string.app_changes, Icons.Branch, KeyEvent.KEYCODE_R, shift = true, ofThread = true),
    Files(R.string.app_files, Icons.Folder, KeyEvent.KEYCODE_E, shift = true, ofThread = true),
    Terminal(R.string.app_terminal, Icons.Terminal, KeyEvent.KEYCODE_GRAVE, ofThread = true),
    Agents(R.string.widget_agents, Icons.Machine, KeyEvent.KEYCODE_A, shift = true, ofThread = true, screen = ScreenKey.Agents),
    NextComputer(R.string.app_next_computer, Icons.Machine, KeyEvent.KEYCODE_H, shift = true, screen = ScreenKey.NextMachine),
    CopyLink(R.string.app_copy_link, Icons.Link, KeyEvent.KEYCODE_C, shift = true, ofThread = true),
}

/** Hardware keys, seen before any screen gets them. */
object Keys {
    private var handler: ((KeyEvent) -> Boolean)? = null

    fun handle(event: KeyEvent): Boolean = handler?.invoke(event) == true

    internal fun attach(next: (KeyEvent) -> Boolean): () -> Unit {
        handler = next
        return { if (handler === next) handler = null }
    }

    /** For Android's own list of shortcuts, which Meta+/ opens. */
    fun help(text: Resources): KeyboardShortcutGroup = KeyboardShortcutGroup(text.getString(R.string.app_name)).apply {
        Command.entries.forEach { addItem(KeyboardShortcutInfo(text.getString(it.title), it.key, KeyEvent.META_CTRL_ON or if (it.shift) KeyEvent.META_SHIFT_ON else 0)) }
        addItem(KeyboardShortcutInfo(text.getString(R.string.app_thread_numbers), KeyEvent.KEYCODE_1, KeyEvent.META_CTRL_ON))
        addItem(KeyboardShortcutInfo(text.getString(R.string.app_back), KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.META_ALT_ON))
    }
}

@Composable
fun KeyCommands(workspace: Workspace) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val screens = LocalScreenKeys.current
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    DisposableEffect(workspace, screens, back) {
        val detach = Keys.attach { event -> onKey(event, workspace, screens, graph, context, back) }
        onDispose(detach)
    }
    val numbers = screens.numbers
    LaunchedEffect(numbers, numbers.held) {
        if (numbers.held) {
            delay(ThreadNumbers.After)
            numbers.show()
        } else numbers.hide()
    }
    // Whoever changes to another app lets go of the key there.
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(numbers, focused) { if (!focused) numbers.held = false }
}

private fun Stage<Route>.inSetup() = layers.any { !it.leaving && (it.screen is Route.Examples || it.screen is Route.Onboarding) }

internal fun onKey(event: KeyEvent, workspace: Workspace, screens: ScreenKeys, graph: Graph, context: Context, back: OnBackPressedDispatcher? = null): Boolean {
    // The sample has its own workspace. No key in setup should reach the paired computers.
    if (workspace.single || workspace.over.inSetup() || workspace.main.inSetup()) {
        screens.numbers.held = false
        return false
    }
    screens.numbers.held = when (event.keyCode) {
        KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> event.action == KeyEvent.ACTION_DOWN && !event.isAltPressed && !event.isShiftPressed && !workspace.sheets.covers
        in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> screens.numbers.held
        else -> false
    }
    // These screens send every key to a machine, where the same keys mean something else.
    val front = workspace.over.top ?: workspace.side.top ?: workspace.main.top
    if (front is Route.Terminal || front is Route.Browser || front is Route.Device || front is Route.LocalPreview) return false
    val down = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
    if (event.isAltPressed && !event.isCtrlPressed && event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
        if (!down) return true
        // A picture viewer or menu over Gallery handles Back before the tab itself.
        if (workspace.place == Place.Gallery && back?.hasEnabledCallbacks() == true) {
            back.onBackPressed()
            return true
        }
        return workspace.back()
    }
    // What lies over the pages comes first, and nothing happens behind it.
    if (!event.isCtrlPressed || event.isAltPressed || workspace.sheets.covers) return false
    val digit = event.keyCode - KeyEvent.KEYCODE_1
    if (digit in 0..8 && !event.isShiftPressed) {
        if (down) (screens.numbers.threads() ?: jumpList(graph)).getOrNull(digit)?.let(workspace.fromOutside::open)
        return true
    }
    val command = Command.entries.firstOrNull { it.key == event.keyCode && it.shift == event.isShiftPressed } ?: return false
    if (!offered(command, workspace, screens)) return false
    if (down) run(command, workspace, screens, graph, context)
    return true
}

/** Whether [command] would do anything now. A key without a use stays with whatever has the focus. */
internal fun offered(command: Command, workspace: Workspace, screens: ScreenKeys): Boolean = when {
    command.ofThread && workspace.main.top !is Route.Thread -> false
    command == Command.NextTab || command == Command.PreviousTab -> workspace.over.top == null && workspace.places.size > 1
    command == Command.Search -> workspace.over.top == null && (workspace.room.rail || workspace.main.top == null)
    // What lies over the whole window has nothing of its own to look through, and nobody sees what is beneath it.
    command == Command.Find -> workspace.over.top == null && screens.has(ScreenKey.Find)
    command == Command.NextComputer -> workspace.front is Route.NewThread && screens.has(ScreenKey.NextMachine)
    command.screen != null -> screens.has(command.screen)
    else -> true
}

fun run(command: Command, workspace: Workspace, screens: ScreenKeys, graph: Graph, context: Context) {
    val open = workspace.main.top as? Route.Thread
    when (command) {
        Command.Palette -> workspace.fromOutside.sheet { close -> Palette(workspace, close) }
        Command.NewThread -> workspace.fromOutside.open(workspace.newTask(graph))
        Command.ToggleList -> workspace.toggleList()
        Command.NextTab -> workspace.step(1)
        Command.PreviousTab -> workspace.step(-1)
        Command.Search -> if (workspace.showList()) graph.launch {
            // The threads are on Home, whatever list is in front.
            if (workspace.place != Place.Home) workspace.choose(Place.Home)
            // A list that was away needs a moment to be there.
            var tries = 0
            while (!screens.press(ScreenKey.Search) && tries++ < 20) delay(16)
        }
        Command.Find, Command.Agents, Command.NextComputer -> command.screen?.let(screens::press)
        Command.Settings -> workspace.fromOutside.open(Route.Settings())
        Command.Changes -> open?.let { workspace.fromMain.open(Route.Review(it.environmentId, it.threadId)) }
        Command.Files -> open?.let { thread -> folderOf(graph, thread)?.let { workspace.fromMain.open(Route.Files(thread.environmentId, it, thread.threadId)) } }
        Command.Terminal -> open?.let { workspace.fromMain.open(Route.Terminal(it.environmentId, it.threadId)) }
        Command.CopyLink -> open?.let { thread ->
            val shell = graph.environments.find(thread.environmentId)?.shell?.value?.threads?.get(thread.threadId)
            val pull = shell?.linkedPullRequest?.url ?: shell?.pullRequests?.firstOrNull()?.url ?: shell?.branchPullRequest?.url
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(context.getString(R.string.app_link), pull ?: threadLink(thread.environmentId, thread.threadId)))
            workspace.toasts.show(context.getString(if (pull != null) R.string.app_copied_pull_link else R.string.app_copied_thread_link), null) {}
        }
    }
}

private fun folderOf(graph: Graph, open: Route.Thread): String? {
    val shell = graph.environments.find(open.environmentId)?.shell?.value ?: return null
    val thread = shell.threads[open.threadId] ?: return null
    return thread.worktreePath ?: shell.projects[thread.projectId]?.workspaceRoot
}

/** The first threads of the list: pinned ones, then the active ones in their order. */
private fun jumpList(graph: Graph): List<Route.Thread> {
    val now = System.currentTimeMillis()
    val threads = homeThreads(graph.environments.connections.value.orEmpty().map { HomeMachine(it.id, it.shell.value.threads) })
    val sections = threads.groupBy { it.shell.section(now, it.child) }
    return (sortPinned(sections[ThreadSection.Pinned].orEmpty()) + sortActive(sections[ThreadSection.Active].orEmpty()))
        .take(9).map { Route.Thread(it.environmentId, it.id, it.shell.title) }
}
