package dev.mako.vita.code

import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.settings.R as SettingsR
import dev.mako.vita.code.settings.SettingsPages
import dev.mako.vita.code.ui.Keys
import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Workspace
import dev.mako.vita.code.ui.inBar
import dev.mako.vita.code.ui.ofUsage

/** What the app's own frame knows. Tests read it, and act only through the screen. */
internal val Phone.workspace: Workspace
    get() {
        val handler = Keys::class.java.getDeclaredField("handler").apply { isAccessible = true }.get(Keys)!!
        fun search(holder: Any, deep: Int): Workspace? = holder.javaClass.declaredFields.firstNotNullOfOrNull { field ->
            val value = runCatching { field.apply { isAccessible = true }.get(holder) }.getOrNull()
            value as? Workspace ?: if (deep > 0 && value is Function<*>) search(value, deep - 1) else null
        }
        return search(handler, 2)!!
    }

// These are internal Compose APIs. Resolve them once per test JVM, never per finger or row.
private object LayoutAccess {
    private val methods = Class.forName("androidx.compose.ui.node.LayoutNode").methods
    val config = methods.single { it.name == "getSemanticsConfiguration" }
    val transparent = methods.single { it.name == "isTransparent" }
    val children = methods.single { it.name == "getChildrenInfo" }
    val test = methods.single { it.name.startsWith("hitTest-") && "default" !in it.name }
    val result = Class.forName("androidx.compose.ui.node.HitTestResult").getDeclaredConstructor()
    val coordinator = Modifier.Node::class.java.methods.first { it.name.startsWith("getCoordinator") }
    val layout = coordinator.returnType.getMethod("getLayoutNode").apply { isAccessible = true }
    val clearing = SemanticsConfiguration::class.java.methods.first { it.name.startsWith("isClearingSemantics") }
}

private val LayoutInfo.config: SemanticsConfiguration? get() = LayoutAccess.config.invoke(this) as SemanticsConfiguration?
private val LayoutInfo.transparent: Boolean get() = LayoutAccess.transparent.invoke(this) as Boolean
private val LayoutInfo.children: List<LayoutInfo> get() = (LayoutAccess.children.invoke(this) as List<*>).map { it as LayoutInfo }
private fun LayoutInfo.line(): Sequence<LayoutInfo> = generateSequence(this) { it.parentInfo }

private fun LayoutInfo.canScrollUp(): Boolean {
    val range = config?.getOrNull(SemanticsProperties.VerticalScrollAxisRange) ?: return false
    return if (range.reverseScrolling) range.value() > 0f else range.value() < range.maxValue()
}

private fun Phone.layouts() = views().map { it.semanticsOwner.rootSemanticsNode.layoutInfo }

/** The things a finger at [at] would reach, the outermost first. */
internal fun Phone.under(at: Offset): List<LayoutInfo> = layouts().under(at)

private fun List<LayoutInfo>.under(at: Offset): List<LayoutInfo> = flatMap { root ->
    val result = LayoutAccess.result.newInstance()
    LayoutAccess.test.invoke(root, (at.x.toRawBits().toLong() shl 32) or (at.y.toRawBits().toLong() and 0xffffffffL), result, 1, true)
    (result as List<*>).map { node ->
        LayoutAccess.layout.invoke(LayoutAccess.coordinator.invoke(node)) as LayoutInfo
    }.distinct()
}

internal fun SemanticsNode.says(): String = with(config) {
    (getOrNull(SemanticsProperties.ContentDescription).orEmpty() + getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + listOfNotNull(getOrNull(SemanticsProperties.EditableText)?.text)).filter { it.isNotBlank() }.joinToString(", ")
}

/** Everything a screen reader stops at, as it is told. */
internal fun Phone.stops(): List<SemanticsNode> = views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }.filter { node -> node.layoutInfo.isPlaced && !node.layoutInfo.transparent && node.boundsInRoot.let { it.width > 0f && it.height > 0f } }

private fun SemanticsNode.does(what: String) = config.getOrNull(SemanticsActions.OnClick)?.label == what
internal val SemanticsNode.clicks get() = config.getOrNull(SemanticsActions.OnClick)?.action != null && config.getOrNull(SemanticsProperties.Disabled) == null

internal fun Phone.word(id: Int) = activity.getString(id)

/** Pages that belong to the settings, which keep the capsule on a phone. */
private val Route.ofSettings get() = this is Route.Settings || this is Route.Environment || this is Route.Archive

/** A ready editor replaces the place selector. Loading and offline pages may still use the selector. */
internal fun Phone.settingsAction(page: String?, nodes: List<SemanticsNode>): SemanticsNode? {
    val labels = when (page?.substringBefore('/')) {
        SettingsPages.Tasks -> listOf(SettingsR.string.settings_task_create, SettingsR.string.settings_save, SettingsR.string.settings_saving)
        SettingsPages.Tools -> listOf(SettingsR.string.settings_tool_add_now, SettingsR.string.settings_save, SettingsR.string.settings_saving)
        SettingsPages.Updates -> listOf(SettingsR.string.vita_check, SettingsR.string.settings_checking, SettingsR.string.settings_download,
            SettingsR.string.settings_update_downloading, SettingsR.string.settings_verifying, SettingsR.string.vita_install,
            SettingsR.string.settings_update_installing, SettingsR.string.settings_open_settings)
        else -> return null
    }.map(::word)
    return nodes.lastOrNull { it.config.getOrNull(SemanticsActions.OnClick) != null && it.says() in labels }
}

/** What must hold whenever nothing moves. Each line is something a user would run into. */
internal fun Phone.wrongs(): List<String> = buildList {
    val space = workspace
    val front = space.front
    val phone = !space.room.rail
    val stops = stops()
    // The page of a place has a name too, and lies under everything.
    val menu = stops.any { it.config.getOrNull(SemanticsProperties.PaneTitle)?.let { name -> Place.entries.none { place -> word(place.title) == name } } == true }
    val covered = space.sheets.open || menu

    val capsules = stops.filter { it.does(word(dev.mako.vita.code.core.R.string.core_show_places)) }
    val places = stops.count { it.does(word(dev.mako.vita.code.core.R.string.core_show_places)) || it.does(word(dev.mako.vita.code.core.R.string.core_close)) }
    if (capsules.size > 1) add("${capsules.size} capsules")
    if (!phone && capsules.isNotEmpty()) add("a capsule beside the rail")
    if (phone && !covered && !space.frame.busy) {
        val named = when {
            front == null -> space.place
            space.place == Place.Usage && front.ofUsage -> Place.Usage
            front.ofSettings -> Place.Settings
            else -> null
        }
        val action = settingsAction((front as? Route.Settings)?.page, stops)
        if (action != null && capsules.isNotEmpty()) add("a capsule over ${action.says()}")
        if (named != null && capsules.isEmpty() && places == 0 && action == null && space.over.top == null) add("no capsule or page action on ${front ?: named}")
        if (named != null && capsules.size == 1 && capsules[0].says() != word(named.title)) add("the capsule says ${capsules[0].says()} on ${named.name}")
        if (named == null && capsules.isNotEmpty()) add("a capsule on $front")
    }

    val back = activity.onBackPressedDispatcher.hasEnabledCallbacks()
    if ((front != null || covered || space.place != Place.Home) && !back) add("Back would leave the app from ${front ?: space.place}, sheet ${space.sheets.open}")
    if (front == null && !covered && space.place == Place.Home && !space.frame.busy && back && capsules.isNotEmpty()) add("Back does nothing on Home")

    val size = views().first().semanticsOwner.rootSemanticsNode.size
    val roots = layouts()
    val screen = Rect(0f, 0f, size.width.toFloat(), size.height.toFloat())
    for (stop in stops) {
        if (!stop.clicks) continue
        val bounds = stop.boundsInRoot
        if (stop.says().isBlank()) add("a control without a name at $bounds, role ${stop.config.getOrNull(SemanticsProperties.Role)}")
        // What closes something lies behind it, over the whole page.
        if (stop.config.getOrNull(SemanticsProperties.Role) == null && bounds.width * bounds.height >= size.width * size.height * 0.3f) continue
        val at = bounds.intersect(screen).takeIf { it.width > 4f && it.height > 4f }?.center?.takeIf { it.isSpecified } ?: continue
        val line = stop.layoutInfo.line().toHashSet()
        // A pet and the page below share events. It matters whether the named control receives the hit.
        val hit = roots.under(at)
        if (hit.any { part -> part.line().any { it === stop.layoutInfo } }) continue
        val stranger = hit.firstOrNull { it !in line } ?: continue
        // SpokenMarks are accessibility actions on words. The field below handles the physical finger.
        if (stop.does(word(dev.mako.vita.code.composer.R.string.composer_gap_change)) &&
            hit.any { part -> part.line().any { it.config?.contains(SemanticsProperties.EditableText) == true } }) continue
        // A message may lie over a list for a moment.
        if (stranger.line().any { it.config?.contains(SemanticsProperties.LiveRegion) == true }) continue
        // A row behind the bar is reachable only if it can still scroll up. A fixed footer cannot.
        val card = Rect(0f, size.height - space.dockTaken.toFloat() - 40f, screen.right, screen.bottom)
        if (card.contains(at) && line.any { it.canScrollUp() }) continue
        add("“${stop.says().take(60)}” is read at $at, and something else lies there: ${stranger.line().firstNotNullOfOrNull { it.config?.let { c -> c.getOrNull(SemanticsProperties.ContentDescription) ?: c.getOrNull(SemanticsProperties.PaneTitle) ?: c.getOrNull(SemanticsProperties.Text) } }}")
    }

    val step = 44f * activity.resources.displayMetrics.density
    var y = step / 2
    val seen = HashSet<Int>()
    while (y < size.height) {
        var x = step / 2
        while (x < size.width) {
            for (node in roots.under(Offset(x, y))) {
                if (node.config?.getOrNull(SemanticsActions.OnClick) == null || !seen.add(node.semanticsId)) continue
                val hides = node.line().drop(1).firstOrNull { it.config?.isClearingSemantics() == true && it.height >= size.height * 0.95f } ?: continue
                add("something covered can be touched at ${Offset(x, y)}: ${words(node)} in ${hides.width}x${hides.height}")
            }
            x += step
        }
        y += step
    }
}

private fun SemanticsConfiguration.isClearingSemantics() = LayoutAccess.clearing.invoke(this) as Boolean

private fun words(node: LayoutInfo): List<String> =
    node.config?.let { c -> c.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + c.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }.orEmpty() + node.children.flatMap(::words)

/** Whether [text] is drawn anywhere now, also where a screen reader is kept away from it. */
internal fun Phone.draws(text: String): Boolean {
    fun look(node: LayoutInfo): Boolean = node.isPlaced && (node.config?.getOrNull(SemanticsProperties.Text).orEmpty().any { text in it.text } && !node.transparent || node.children.any(::look))
    return views().any { look(it.semanticsOwner.rootSemanticsNode.layoutInfo) }
}

/** Each stop of a screen reader with all it is told there, in the order it goes. */
internal fun Phone.heard(): List<String> = stops().filter { it.config.any() }.map { stop ->
    val c = stop.config
    listOfNotNull(
        stop.says().ifBlank { "(no name)" }.replace('\n', ' ').take(140), c.getOrNull(SemanticsProperties.Role)?.let { "[$it]" }, c.getOrNull(SemanticsProperties.StateDescription)?.let { "state: $it" },
        c.getOrNull(SemanticsProperties.Selected)?.let { "selected: $it" }, "off".takeIf { c.contains(SemanticsProperties.Disabled) }, "heading".takeIf { c.contains(SemanticsProperties.Heading) },
        c.getOrNull(SemanticsProperties.PaneTitle)?.let { "pane: $it" }, "live".takeIf { c.contains(SemanticsProperties.LiveRegion) },
        c.getOrNull(SemanticsActions.OnClick)?.let { "touch${it.label?.let { word -> " = $word" }.orEmpty()}" }, c.getOrNull(SemanticsActions.OnLongClick)?.let { "hold${it.label?.let { word -> " = $word" }.orEmpty()}" },
        c.getOrNull(SemanticsActions.CustomActions)?.map { it.label }?.toString(), "adjustable".takeIf { c.contains(SemanticsActions.SetProgress) },
        "at ${stop.boundsInRoot.run { "${left.toInt()},${top.toInt()} ${width.toInt()}x${height.toInt()}" }}",
    ).joinToString(" · ")
}

/** A finger on the glass. */
internal class Hand(private val phone: Phone) {
    private var since = 0L
    private fun send(action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(since, SystemClock.uptimeMillis(), action, x, y, 0)
        phone.activity.window.decorView.dispatchTouchEvent(event)
        event.recycle()
        phone.frame()
    }

    fun down(at: Offset) { since = SystemClock.uptimeMillis(); send(MotionEvent.ACTION_DOWN, at.x, at.y) }
    fun move(to: Offset) = send(MotionEvent.ACTION_MOVE, to.x, to.y)
    fun up(at: Offset) = send(MotionEvent.ACTION_UP, at.x, at.y)
    fun cancel(at: Offset) = send(MotionEvent.ACTION_CANCEL, at.x, at.y)

    fun tap(at: Offset, frames: Int = 3) { down(at); repeat(frames) { phone.frame() }; up(at) }
    fun hold(at: Offset) { down(at); repeat(90) { phone.frame() }; up(at) }
    fun swipe(from: Offset, to: Offset, steps: Int = 10) { down(from); repeat(steps) { move(from + (to - from) * ((it + 1f) / steps)) }; up(to) }
}
