package dev.mako.vita.code.live.device

import dev.mako.vita.code.ui.namedPress
import dev.mako.vita.code.ui.dock.DockOutline
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.live.lasting
import dev.mako.vita.code.live.awayWords
import dev.mako.vita.code.live.BarWords
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedVisibility
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.icu.text.ListFormatter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.data.deviceState
import dev.mako.vita.code.data.media
import dev.mako.vita.code.live.BarKey
import dev.mako.vita.code.live.BarKeys
import dev.mako.vita.code.live.ConnectionNotice
import dev.mako.vita.code.live.LiveIcons
import dev.mako.vita.code.live.Notice
import dev.mako.vita.code.live.Sight
import dev.mako.vita.code.live.showAgent
import dev.mako.vita.code.live.R
import dev.mako.vita.code.live.Waiting
import dev.mako.vita.code.live.appInFront
import dev.mako.vita.code.live.failure
import dev.mako.vita.code.live.rememberConnection
import dev.mako.vita.code.live.rememberTouchExploration
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.LocalPane
import dev.mako.vita.code.ui.PaneButton
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.LocalDockHeight
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.dock.dockPadding
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.DeviceButton
import dev.mako.vita.protocol.DeviceHost
import dev.mako.vita.protocol.DeviceState
import dev.mako.vita.protocol.DeviceTool
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ShakeDetector
import dev.mako.vita.protocol.ThreadDevice
import dev.mako.vita.protocol.devicesOf
import java.io.IOException
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The simulators, emulators and phones a thread has open. */
@Composable
fun DeviceScreen(route: Route.Device) {
    val navigator = LocalNavigator.current
    val connection = rememberConnection(route.environmentId)
    val onTop = LocalOnTop.current
    if (route.environmentId.isBlank() || route.threadId.isBlank()) {
        LaunchedEffect(Unit) { navigator.back() }
        return
    }
    if (onTop && LocalPane.current.fillsWindow) FullScreen()
    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
        if (connection == null) return@Box Notice(stringResource(R.string.live_device_unavailable), stringResource(R.string.live_unpaired), action = stringResource(R.string.live_close), onAction = navigator::back)
        val state by remember(connection) { connection.deviceState() }.collectAsStateWithLifecycle(null)
        val link by connection.link.collectAsStateWithLifecycle()
        val devices = remember(state) { state.devicesOf(route.threadId) }
        var chosen by rememberSaveable { mutableStateOf<String?>(null) }
        var attempt by remember { mutableIntStateOf(0) }
        var name by rememberSaveable { mutableStateOf("") }
        // Touches go to what is shown, so only the user changes that. The computer lists devices anew whenever one is opened again.
        val device = if (chosen == null) devices.firstOrNull() else devices.find { it.key == chosen }
        LaunchedEffect(device?.key, device?.name) {
            if (device == null) return@LaunchedEffect
            chosen = device.key
            name = device.name
        }
        LaunchedEffect(onTop, state != null, devices.isEmpty()) { if (onTop && state != null && devices.isEmpty()) navigator.back() }
        val now = state
        if (device != null && now != null) {
            key(device.key, attempt) { OpenDevice(connection, now, device, devices, route, onChoose = { chosen = it }, onReload = { attempt++ }) }
        } else if (now != null && devices.isNotEmpty()) {
            Notice(
                stringResource(R.string.live_cannot_show_device, name), stringResource(R.string.live_device_gone), Modifier.padding(dockPadding(0.dp)),
                extra = { devices.forEach { other -> Button(stringResource(R.string.live_open_address, other.name), Modifier.padding(top = 8.dp), Tone.Quiet) { chosen = other.key } } },
            )
            PageDock { DeviceTitle(name, "", navigator::back) }
        } else {
            if (link == Link.Online) Waiting(stringResource(R.string.live_connecting_device)) else ConnectionNotice(connection, Modifier.padding(dockPadding(0.dp)))
            PageDock { DeviceTitle(stringResource(R.string.live_connecting_device).takeIf { link == Link.Online }.orEmpty(), "", navigator::back) }
        }
    }
}

/** The controls beside a device in a window that is wider than tall. */
private val RailWidth = 168.dp

/** The page runs out into the ground over this much above the bar. The device stays out of it. */
private val BarShade = 28.dp

private tailrec fun Context.activity(): Activity? = this as? Activity ?: (this as? ContextWrapper)?.baseContext?.activity()

/** Beside another pane the system bars stay, so the device keeps clear of them. */
@Composable
private fun roomForBars(): WindowInsets =
    if (LocalPane.current.fillsWindow) WindowInsets.displayCutout else WindowInsets.displayCutout.union(WindowInsets.systemBars)

@Composable
private fun FullScreen() {
    val view = LocalView.current
    val context = LocalContext.current
    DisposableEffect(view) {
        val bars = context.activity()?.window?.let { WindowCompat.getInsetsController(it, view) }
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { bars?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

@Composable
private fun OnShake(enabled: Boolean, onShake: () -> Unit) {
    val context = LocalContext.current
    val shaken by rememberUpdatedState(onShake)
    if (enabled) DisposableEffect(context) {
        val sensors = context.getSystemService(SensorManager::class.java)
        val detector = ShakeDetector()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val (x, y, z) = event.values
                if (detector.sample(sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH, event.timestamp / 1_000_000)) shaken()
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        sensors.registerListener(listener, sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), 50_000)
        onDispose { sensors.unregisterListener(listener) }
    }
}

@Composable
private fun OpenDevice(
    connection: EnvironmentConnection,
    state: DeviceState,
    device: ThreadDevice,
    devices: List<ThreadDevice>,
    route: Route.Device,
    onChoose: (String) -> Unit,
    onReload: () -> Unit,
) {
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val context = LocalContext.current
    val host = LocalView.current
    val stream = remember { DeviceStream(connection, graph.media, device) }
    val view = remember { DeviceView(context, stream) { navigator.toast(context.getString(R.string.live_untypable)) } }
    val watched = LocalOnTop.current && appInFront()
    LaunchedEffect(stream, watched) { if (watched) stream.run() }

    val phase by stream.phase.collectAsStateWithLifecycle()
    val input by stream.input.collectAsStateWithLifecycle()
    val shape by stream.shape.collectAsStateWithLifecycle()
    val picture by stream.picture.collectAsStateWithLifecycle()
    val link by connection.link.collectAsStateWithLifecycle()
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val live = phase == DeviceStream.Phase.Live
    val exploring by rememberTouchExploration()

    val online by graph.environments.online.collectAsStateWithLifecycle()

    // Once there was a picture it stays, and a veil says that it is an old one.
    var seen by remember { mutableStateOf(false) }
    LaunchedEffect(live) { if (live) seen = true }
    // A page that only says why there is no picture lets the phone go to sleep. The stream does not say when its computer is gone, only the link does.
    val moves = live && link == Link.Online
    LaunchedEffect(view, moves) { view.keepScreenOn = moves }
    var controls by remember { mutableStateOf(true) }
    LaunchedEffect(input, live) { if (!input || !live) controls = true }
    val shown = controls || exploring
    OnShake(watched) {
        Haptics.tick(host)
        controls = !controls
    }
    BackHandler(enabled = !shown) { controls = true }
    LaunchedEffect(view, input) { view.active = input }
    var shuttingDown by remember { mutableStateOf(false) }

    fun call(method: String, failure: String, done: () -> Unit = {}, build: JsonObjectBuilder.() -> Unit) = graph.scope.launch {
        try {
            connection.call(method, buildJsonObject(build))
        } catch (error: IOException) {
            navigator.toast(context.failure(failure, error))
        } catch (error: RpcException) {
            navigator.toast(context.failure(failure, error))
        } finally {
            done()
        }
    }

    // The bar would take from the height, which is what a wide window lacks.
    val window = LocalConfiguration.current
    val wide = LocalPane.current.fillsWindow && window.screenWidthDp > window.screenHeightDp
    // Only the user can end these two, so they are explained in full and not over the old picture.
    val stuck = link is Link.Off || link is Link.Blocked
    val lost = lasting(seen && !stuck && phase !is DeviceStream.Phase.Failed && (!live || link != Link.Online))
    val paused = lasting(live && link == Link.Online && !input && !stream.watchOnly)
    val clear = if (wide) Modifier.padding(end = RailWidth + 12.dp) else Modifier.padding(dockPadding(0.dp))

    val presence by animateFloatAsState(if (shown) 1f else 0f, Springs.settle(), label = "device controls")
    val outer = roomForBars()
    // Measured from the bottom of the window, of which the bars already have their part.
    val ime = WindowInsets.ime.exclude(outer)
    val dock = LocalDockHeight.current
    val edge = WindowInsets.navigationBars.union(WindowInsets.ime)
    // How tall the bar was while it was there. On its way out it says nothing about that any more.
    val tall = remember { intArrayOf(0) }
    val menus = LocalMenus.current
    val origin = rememberOrigin(30.dp, 0.dp)
    fun menu(note: String): Menu {
        val operates = scopes.allow(Scope.OrchestrationOperate)
        return Menu(
            MenuHead(device.name, note.ifEmpty { null }),
            groups = listOf(
                if (devices.size < 2) emptyList() else devices.map { other -> Act(other.name, other.detail.ifEmpty { null }, Icons.Phone, chosen = other.key == device.key) { onChoose(other.key) } },
                listOfNotNull(Act(context.getString(R.string.live_reload_stream), icon = Icons.Refresh, run = onReload).takeIf { !shuttingDown }) +
                    (if (state.supportsHostRetry && operates) state.allHosts.filter { state.hostStatuses[it.id]?.status == "failed" } else emptyList()).map { failed ->
                        Act(context.getString(R.string.live_retry_host, failed.label), state.hostStatuses[failed.id]?.detail, Icons.Undo) {
                            call("device.list", context.getString(R.string.live_cannot_reach_host, failed.label)) { put("retryHostId", failed.id) }
                        }
                    } +
                    Act(context.getString(R.string.live_tool_versions), icon = Icons.Versions) {
                        navigator.sheet {
                            ToolVersions(state, device.host, if (state.supportsToolInspection && operates) ({ call("device.list", context.getString(R.string.live_cannot_check_versions)) { put("inspectOnly", true) } }) else null)
                        }
                    },
                if (!operates || shuttingDown) emptyList() else listOf(
                    Ask(context.getString(R.string.live_shut_down), context.getString(R.string.live_shut_down_question, device.name), context.getString(R.string.live_shut_down_yes), icon = Icons.Power) {
                        shuttingDown = true
                        call("device.shutdown", context.getString(R.string.live_cannot_shut_down, device.name), { shuttingDown = false }) {
                            put("hostId", device.session.hostId)
                            put("deviceId", device.session.deviceId)
                            put("platform", device.session.platform)
                        }
                    },
                ),
            ).filter { it.isNotEmpty() },
        )
    }
    fun show() = graph.scope.launch(Dispatchers.Main) {
        // Some computers send pictures instead of a video, and those lie as the device is held.
        val seenNow = picture?.let { still -> Bitmap.createBitmap(still, 0, 0, still.width, still.height, Matrix().apply { postRotate((shape?.rotation ?: 0).toFloat()) }, true) } ?: view.picture()
        if (seenNow == null) navigator.toast(context.getString(R.string.live_show_failed))
        else navigator.showAgent(graph, connection, route.threadId, context.resources, Sight(seenNow, device.name))
    }
    val showable: (() -> Unit)? = if (seen && !lost && live) ({ show() }) else null
    val note = when {
        lost -> stringResource(R.string.live_reconnecting)
        live && stream.watchOnly -> stringResource(R.string.live_view_only)
        live && !input -> stringResource(R.string.live_reconnecting_controls)
        shuttingDown -> stringResource(R.string.live_shutting_down)
        seen && !live -> stringResource(R.string.live_reconnecting)
        else -> device.detail
    }
    val keys = if (stream.watchOnly) emptyList() else listOfNotNull(
        if (device.ios) null else BarKey(Icons.Back, stringResource(R.string.live_back), enabled = input) { stream.press(DeviceButton.Back) },
        BarKey(LiveIcons.Home, stringResource(R.string.live_device_home), enabled = input) { stream.press(DeviceButton.Home) },
        BarKey(LiveIcons.Switcher, stringResource(R.string.live_device_apps_word), stringResource(R.string.live_device_apps), input) { stream.press(DeviceButton.Recents) },
        if (device.ios) BarKey(LiveIcons.Rotate, stringResource(R.string.live_device_rotate_word), stringResource(R.string.live_device_rotate), input) { stream.rotate() } else null,
        BarKey(LiveIcons.Keyboard, stringResource(R.string.live_device_keyboard), enabled = input) { view.showKeyboard() },
    )
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        Modifier.fillMaxSize().windowInsetsPadding(outer)
            // Beside the device there is nothing to touch, so a tap there is about the controls.
            .pointerInput(Unit) { detectTapGestures { if (stream.input.value) controls = !controls } },
    ) {
        Frame(
            shape, Modifier.align(Alignment.Center),
            inset = { density ->
                with(density) {
                    (dock.px(this) - edge.getBottom(this)).let { if (it > 0) tall[0] = it }
                    val there = presence.coerceIn(0f, 1f)
                    12.dp.roundToPx() to ime.getBottom(this) + lerp(12.dp.toPx(), if (wide) 12.dp.toPx() else tall[0] + BarShade.toPx(), there).roundToInt()
                }
            },
            beside = { density -> if (wide) with(density) { ((RailWidth + 12.dp).toPx() * presence.coerceIn(0f, 1f)).roundToInt() } else 0 },
        ) {
            if (watched) AndroidView({ view }, Modifier.fillMaxSize())
            val still = picture
            if (still != null) {
                val turned = shape?.rotation ?: 0
                val image = remember(still) { still.asImageBitmap() }
                Spacer(Modifier.fillMaxSize().drawWithContent {
                    val sideways = turned % 180 != 0
                    val to = if (sideways) IntSize(size.height.roundToInt(), size.width.roundToInt()) else IntSize(size.width.roundToInt(), size.height.roundToInt())
                    rotate(turned.toFloat()) {
                        drawImage(image, dstOffset = IntOffset(((size.width - to.width) / 2).roundToInt(), ((size.height - to.height) / 2).roundToInt()), dstSize = to)
                    }
                })
            }
            if (lost) Veil(
                stringResource(R.string.live_device_lost), if (link == Link.Online) stringResource(R.string.live_reconnecting) else awayWords(link, online, connection.saved.label), old = true,
                action = if (online || link == Link.Online) ({ if (link == Link.Online) onReload() else connection.wake() }) else null,
            )
            else if (paused) Veil(stringResource(R.string.live_device_paused), stringResource(R.string.live_device_paused_detail), old = false)
        }
        when (val now = phase) {
            DeviceStream.Phase.Live -> if (stuck) ConnectionNotice(connection, Modifier.background(Vita.colors.ground).then(clear))
            is DeviceStream.Phase.Connecting -> when {
                stuck || !seen && link != Link.Online -> ConnectionNotice(connection, Modifier.background(Vita.colors.ground).then(clear))
                !seen -> Waiting(stringResource(R.string.live_connecting_to, device.name), clear)
            }
            is DeviceStream.Phase.Failed -> Notice(stringResource(R.string.live_cannot_show_device, device.name), explain(now, connection.saved.label), Modifier.background(Vita.colors.ground).then(clear), action = stringResource(R.string.live_reconnect), onAction = onReload)
        }

        if (!shown) Row(
            Modifier.align(if (wide) Alignment.TopEnd else Alignment.TopCenter).padding(top = 8.dp, end = if (wide) 12.dp else 0.dp).graphicsLayer { alpha = 1f - presence }.background(Vita.colors.sheet, CircleShape),
        ) {
            IconButton(Icons.Close, stringResource(R.string.live_close_device), onClick = navigator::back)
            IconButton(LiveIcons.Up, stringResource(R.string.live_show_controls)) { controls = true }
        }
        AnimatedVisibility(
            wide && shown, Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
            enter = fadeIn(Springs.settle()) + slideInHorizontally(Springs.settle()) { if (rtl) -it else it }, exit = fadeOut(Springs.settle()) + slideOutHorizontally(Springs.settle()) { if (rtl) -it else it },
        ) {
            DeviceRail(device.name, note, keys, navigator::back, Modifier.padding(vertical = 12.dp), origin, showable) { menus.open(menu(note), origin) }
        }
    }
    if (!shown || wide) PageDock(DockForm.Hidden)
    else PageDock {
        Column(Modifier.menuOrigin(origin)) {
            DeviceTitle(device.name, note, navigator::back, origin, showable) { menus.open(menu(note), origin) }
            if (keys.isNotEmpty()) BarKeys(keys, Modifier.padding(bottom = 4.dp))
        }
    }
}

/** What is wrong with the picture, on the picture itself. An [old] one steps back behind the words, one that still moves stays clear. */
@Composable
private fun Veil(title: String, detail: String, old: Boolean, action: (() -> Unit)? = null) = Box(
    if (old) Modifier.fillMaxSize().background(Vita.colors.ground.copy(alpha = 0.72f)) else Modifier.fillMaxSize(),
    contentAlignment = if (old) Alignment.Center else Alignment.BottomCenter,
) {
    val words = Modifier.padding(12.dp)
    Column(
        // The bar says it aloud already.
        (if (old) words.verticalScroll(rememberScrollState()) else words.background(Vita.colors.sheet, Shapes.tile).padding(horizontal = 14.dp, vertical = 10.dp)),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, Vita.type.label.copy(textAlign = TextAlign.Center))
        Text(detail, Vita.type.small.copy(textAlign = TextAlign.Center), color = Vita.colors.muted)
        if (action != null) Button(stringResource(R.string.live_reconnect), Modifier.padding(top = 8.dp), Tone.Quiet, onClick = action)
    }
}

/** The device's controls beside it: the same things as in the bar, one below the other. Large words scroll. */
@Composable
internal fun DeviceRail(name: String, note: String, keys: List<BarKey>, onClose: () -> Unit, modifier: Modifier = Modifier, origin: Origin = rememberOrigin(30.dp, 0.dp), onShow: (() -> Unit)? = null, onMore: () -> Unit) = Column(
    modifier.width(RailWidth).menuOrigin(origin).clip(DockOutline).background(Vita.colors.sheet).pointerInput(Unit) { detectTapGestures { } }.verticalScroll(rememberScrollState()).padding(6.dp),
) {
    Row(Modifier.fillMaxWidth()) {
        IconButton(Icons.Close, stringResource(R.string.live_close_device), onClick = onClose)
        Spacer(Modifier.weight(1f))
        if (onShow != null) IconButton(Icons.AddToMessage, stringResource(R.string.live_show_agent), onClick = onShow)
        PaneButton()
        IconButton(Icons.More, stringResource(R.string.live_device_options), onClick = onMore)
    }
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, bottom = 8.dp)) {
        Text(name, Vita.type.label, Modifier.menuPart(origin, OriginPart.Title), maxLines = 2)
        if (note.isNotEmpty()) Text(note, Vita.type.small, Modifier.menuPart(origin, OriginPart.Detail).semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.muted, maxLines = 3)
    }
    keys.forEach { key ->
        val ink = if (key.enabled) Vita.colors.ink else Vita.colors.faint
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).namedPress(key.name, key.enabled, onClick = key.run).padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(key.icon, size = 22.dp, color = ink, stroke = 1.8f)
            BarWords { Text(key.word, Vita.type.label, color = ink, maxLines = 1) }
        }
    }
}

/** What the picture shows and how it is, between the way out and everything else there is to do with it. */
@Composable
internal fun DeviceTitle(name: String, note: String, onClose: () -> Unit, origin: Origin? = null, onShow: (() -> Unit)? = null, onMore: (() -> Unit)? = null) =
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        fun Modifier.part(part: OriginPart) = if (origin == null) this else menuPart(origin, part)
        IconButton(Icons.Close, stringResource(R.string.live_close_device), onClick = onClose)
        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(name, Vita.type.row, Modifier.part(OriginPart.Title), maxLines = 1)
            if (note.isNotEmpty()) Text(note, Vita.type.small, Modifier.part(OriginPart.Detail).semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.muted, maxLines = 2)
        }
        if (onShow != null) IconButton(Icons.AddToMessage, stringResource(R.string.live_show_agent), onClick = onShow)
        PaneButton()
        if (onMore != null) IconButton(Icons.More, stringResource(R.string.live_device_options), onClick = onMore)
    }

/**
 * The device's screen at its true shape, as large as the room allows, in a thin frame. The video
 * lies beneath the window and can't be clipped, so the frame paints over its corners. [beside] is what the
 * controls take from the end of the page.
 */
@Composable
internal fun Frame(shape: DeviceShape?, modifier: Modifier, inset: (Density) -> Pair<Int, Int>, beside: (Density) -> Int = { 0 }, content: @Composable () -> Unit) {
    val aspect = shape?.aspect ?: (9f / 19.5f)
    val ground = Vita.colors.ground
    val edge = Vita.colors.line
    val cut = remember { Path() }
    Box(
        modifier.layout { measurable, constraints ->
            val (top, bottom) = inset(this)
            val side = 12.dp.roundToPx()
            val taken = beside(this)
            val wide = constraints.maxWidth - taken
            val room = Size((wide - side * 2).toFloat().coerceAtLeast(1f), (constraints.maxHeight - top - bottom).toFloat().coerceAtLeast(1f))
            val width = minOf(room.width, room.height * aspect).roundToInt().coerceAtLeast(1)
            val height = (width / aspect).roundToInt().coerceAtLeast(1)
            val placed = measurable.measure(Constraints.fixed(width, height))
            layout(constraints.maxWidth, constraints.maxHeight) {
                placed.place((wide - width) / 2 + if (layoutDirection == LayoutDirection.Rtl) taken else 0, top + ((room.height - height) / 2).roundToInt())
            }
        }.drawWithContent {
            drawContent()
            val radius = CornerRadius(minOf(size.width, size.height) * 0.085f)
            val whole = Rect(Offset.Zero, size)
            cut.rewind()
            cut.fillType = PathFillType.EvenOdd
            cut.addRect(whole.inflate(1f))
            cut.addRoundRect(RoundRect(whole, radius))
            drawPath(cut, ground)
            val line = 1.5.dp.toPx()
            drawRoundRect(edge, Offset(-line / 2, -line / 2), Size(size.width + line, size.height + line), radius, Stroke(line))
        },
    ) { content() }
}

@Composable
private fun ToolVersions(state: DeviceState, host: DeviceHost?, onCheck: (() -> Unit)?) = Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 20.dp)) {
    val tools = host?.tools
    @Composable fun Words(text: String, color: Color = Vita.colors.muted) = Text(text, Vita.type.small, Modifier.padding(horizontal = 24.dp).padding(bottom = 12.dp), color = color)
    Text(stringResource(R.string.live_tool_versions), Vita.type.title, Modifier.padding(horizontal = 24.dp).padding(bottom = 12.dp).semantics { heading() })
    Words(stringResource(if (tools == null) R.string.live_tools_unchecked else if (tools.outdated) R.string.live_tools_outdated else R.string.live_tools_current))
    if (tools != null || onCheck != null) Rows {
        if (tools != null) {
            Tool(stringResource(R.string.live_tool_hub), tools.hub)
            Tool(stringResource(R.string.live_tool_agent), tools.agent)
        }
        if (onCheck != null) ValueRow(stringResource(R.string.live_check_versions), onClick = onCheck)
    }
    Spacer(Modifier.height(12.dp))
    (host?.toolInspectionError ?: state.hostStatuses[host?.id]?.detail)?.let { Words(it, Vita.colors.rose) }
    Words(stringResource(R.string.live_tool_versions_owner))
}

/** What is installed of one tool, as one sentence. */
@Composable
private fun versions(tool: DeviceTool): String {
    val installed = ListFormatter.getInstance().format(tool.installedVersions)
    val running = tool.runningVersion
    return when {
        tool.installedVersions.isEmpty() && running == null -> stringResource(R.string.live_tool_missing, tool.requiredVersion)
        tool.installedVersions.isEmpty() -> stringResource(R.string.live_tool_missing_running, tool.requiredVersion, running.orEmpty())
        running == null -> stringResource(R.string.live_tool_installed, installed, tool.requiredVersion)
        else -> stringResource(R.string.live_tool_installed_running, installed, tool.requiredVersion, running)
    }
}

@Composable
private fun Tool(name: String, tool: DeviceTool) = ValueRow(name, versions(tool))

@Composable
private fun explain(failed: DeviceStream.Phase.Failed, computer: String): String = when (failed.trouble) {
    DeviceStream.Trouble.NoControl -> stringResource(R.string.live_device_no_control, computer)
    DeviceStream.Trouble.WebRtcOnly -> stringResource(R.string.live_device_webrtc)
    DeviceStream.Trouble.NoPicture -> stringResource(R.string.live_device_no_picture)
    DeviceStream.Trouble.Refused -> stringResource(R.string.live_device_refused)
    DeviceStream.Trouble.CannotPlay -> stringResource(R.string.live_device_cannot_play)
    DeviceStream.Trouble.Gone -> stringResource(R.string.live_device_gone)
    DeviceStream.Trouble.LeaseOver -> failed.detail?.let { stringResource(R.string.live_device_lease_over_because, it) } ?: stringResource(R.string.live_device_lease_over)
}
