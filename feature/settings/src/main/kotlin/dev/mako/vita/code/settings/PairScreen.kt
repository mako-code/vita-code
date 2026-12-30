package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.connect.LocalAccessState
import dev.mako.vita.code.connect.NearbyChoice
import dev.mako.vita.code.connect.NearbyComputers
import dev.mako.vita.code.connect.NearbySheet
import dev.mako.vita.code.connect.rememberLocalAccess
import dev.mako.vita.code.data.LinkException
import dev.mako.vita.code.data.PairingTrouble
import dev.mako.vita.code.data.pairingTrouble
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.light.LocalLit
import dev.mako.vita.code.ui.light.RingMood
import dev.mako.vita.code.ui.light.computerIn
import dev.mako.vita.code.ui.light.drawCode
import dev.mako.vita.code.ui.light.drawComputer
import dev.mako.vita.code.ui.light.lit
import dev.mako.vita.code.ui.light.litView
import dev.mako.vita.code.ui.light.sceneRoom
import dev.mako.vita.code.ui.motion.Handover
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.theme.OnPicture
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ConnectWords
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.PairingLinkException
import dev.mako.vita.protocol.PairingTarget
import dev.mako.vita.protocol.isOnLan
import dev.mako.vita.protocol.keepsLastingToken
import dev.mako.vita.protocol.pairingAddress
import dev.mako.vita.protocol.pairingTarget
import dev.mako.vita.protocol.parsePairingLink
import okhttp3.HttpUrl
import java.io.IOException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException

/** Why a computer could not be added, and what there is to [tries]. The same code can't help again where it is [spent]. */
@Immutable
internal class Refusal(val message: String, val tries: List<Int> = emptyList(), val spent: Boolean = false)

private val Unreachable = listOf(R.string.settings_pair_try_network, R.string.settings_pair_try_access, R.string.settings_pair_try_tailnet)
private val Unknown = listOf(R.string.settings_pair_try_address, R.string.settings_pair_try_version)

/**
 * Connects a computer: a camera waiting for its code in a frame of light, and beside it what to do over there. Typing,
 * pasting, a picture, computers around and T3 Connect are there for those who need them. Without [onClose] there is
 * nothing to go back to. In the first start it is a scene: the light and the ground are drawn beneath it, see `Lit`.
 */
@Composable
fun PairScreen(route: Route.Pair, onClose: (() -> Unit)?) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val view = LocalView.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    // The first one is received by the app itself, which goes on from here.
    val first = remember { graph.environments.connections.value.isNullOrEmpty() }
    val machine = route.addTo?.let { id -> connections?.find { it.id == id }?.saved?.label }
    val shelf = LocalPairShelf.current.takeIf { first }
    val words = rememberSaveable(saver = PairWords.Saver) {
        shelf?.take()?.takeIf { route.link == null && route.address == null } ?: PairWords().apply {
            typing = route.address != null
            address = route.address.orEmpty()
            // A link only fills this in. Where it leads is on screen before anything connects.
            found = route.link?.let { runCatching { parsePairingLink(it) }.getOrNull() }
        }
    }
    if (LocalOnTop.current) SideEffect { shelf?.put(words) }
    DisposableEffect(shelf) { onDispose { shelf?.leave(words) } }
    var wrong by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Refusal?>(null) }
    var near by remember { mutableStateOf<NearbyChoice?>(null) }
    val access = rememberLocalAccess()

    fun connect(target: PairingTarget) {
        if (busy) return
        busy = true
        problem = null
        // Android asks first when the address is on the local network. A no is explained by what comes next.
        if (target.httpBaseUrl.isOnLan && access.state == LocalAccessState.Ask) return access.ask { busy = false; connect(target) }
        scope.launch {
            fun says(message: Int, tries: List<Int> = emptyList(), spent: Boolean = false) = Refusal(resources.getString(message), tries, spent)
            val refusal = try {
                // The code works once, so what it brings is kept even when this page is gone by then.
                graph.scope.async { graph.environments.pair(target, route.addTo) }.await()
                null
            } catch (error: LinkException) {
                Refusal(error.message.orEmpty())
            } catch (error: HttpStatusException) {
                when (error.pairingTrouble) {
                    PairingTrouble.Clock -> Refusal(ConnectWords.current.machineClock())
                    PairingTrouble.Code -> says(R.string.settings_pair_spent, spent = true)
                    PairingTrouble.Stranger -> says(R.string.settings_pair_stranger, Unknown)
                    PairingTrouble.Computer -> says(R.string.settings_pair_trouble)
                }
            } catch (_: SSLException) {
                says(R.string.settings_pair_not_secure)
            } catch (_: IOException) {
                says(R.string.settings_pair_unreachable, Unreachable)
            } catch (error: CancellationException) {
                throw error
            } catch (error: IllegalStateException) {
                Refusal(error.message.orEmpty())
            } catch (_: SerializationException) {
                says(R.string.settings_pair_stranger, Unknown)
            } catch (_: Exception) {
                // A phone whose key store fails.
                says(dev.mako.vita.code.connect.R.string.connect_near_failed)
            }
            // The first one leads on from here, and nothing on this page changes any more.
            busy = refusal == null && first
            if (refusal == null) {
                Haptics.commit(view)
                if (!first) onClose?.invoke()
            } else {
                Haptics.reject(view)
                problem = refusal
            }
        }
    }

    /** Takes what a camera, a picture or the clipboard holds. Nothing connects before the user agrees. */
    fun take(text: String): Boolean {
        val target = try {
            parsePairingLink(text)
        } catch (_: PairingLinkException) {
            return false
        }
        Haptics.commit(view)
        words.found = target
        words.address = target.httpBaseUrl.toString()
        words.code = target.code
        problem = null
        return true
    }

    fun refuse(message: Int) {
        Haptics.reject(view)
        problem = Refusal(resources.getString(message))
        wrong = true
        scope.launch {
            delay(600)
            wrong = false
        }
    }

    fun paste() {
        val text = context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim()
        if (text.isEmpty()) refuse(R.string.settings_pair_nothing_copied) else if (!take(text)) refuse(R.string.settings_pair_not_link)
    }

    val picture = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val text = attempt { readQr(context, uri) }.getOrNull()
            if (text == null || !take(text)) refuse(R.string.settings_pair_no_code)
        }
    }

    fun leaveForm() {
        if (route.address != null) return onClose?.invoke() ?: Unit
        words.typing = false
        problem = null
    }

    val title = if (machine != null) stringResource(if (route.address != null) R.string.settings_pair_again_title else R.string.settings_pair_add_title, machine) else stringResource(R.string.settings_pair_title)
    // What a link opened has nothing behind it to go back to but the page before.
    BackHandler(!words.typing && words.found != null && !busy && route.link == null) { words.found = null; problem = null }
    BackHandler(words.typing) { leaveForm() }
    AnimatedContent(words.typing, transitionSpec = { Words.come.togetherWith(Words.leave) }, label = "pairing") { form ->
        if (form) {
            AddressForm(
                title, words.address, { words.address = it; problem = null }, words.code, { words.code = it; problem = null }, problem, busy, words.typing,
                onClose = { leaveForm() }, onPaste = { paste() },
            ) {
                try {
                    connect(if (words.code.isBlank()) parsePairingLink(words.address) else pairingTarget(words.address, words.code))
                } catch (error: PairingLinkException) {
                    Haptics.reject(view)
                    problem = Refusal(
                        resources.getString(
                            when (error.reason) {
                                PairingLinkException.Reason.MissingAddress -> R.string.settings_pair_missing_address
                                PairingLinkException.Reason.InvalidAddress -> R.string.settings_address_unreadable
                                PairingLinkException.Reason.MissingCode -> R.string.settings_pair_missing_code
                            },
                        ),
                    )
                }
            }
        } else {
            Scanner(
                title, words.found, wrong, busy && near == null, problem.takeIf { near == null }, near == null && !words.typing, onClose,
                onRead = { if (!wrong && words.found == null && !take(it)) refuse(R.string.settings_pair_wrong_code) },
                onConnect = { words.found?.let(::connect) },
                onAgain = { words.found = null; problem = null },
                onPicture = { picture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onPaste = { paste() },
                onType = {
                    words.found?.let { words.address = it.httpBaseUrl.toString(); words.code = "" }
                    words.typing = true
                    problem = null
                },
                onSignIn = if (first) ({ navigator.open(Route.Settings(SettingsPages.Connect)) }) else null,
            ) { onSearch -> NearbyComputers(only = route.addTo, onSearch = onSearch) { near = it; problem = null } }
            near?.let { choice ->
                NearbySheet(choice, busy, problem?.message, onClose = { near = null; problem = null }, onScan = { near = null; problem = null }, onConnect = { connect(it) })
            }
        }
    }
}

private enum class CameraState { Ask, Ready, Blocked, Missing }

/** So wide what to do over there and what to do here stand beside each other. */
private val Beside = 680.dp

/** Larger words need wider columns, or both would only be narrow. */
@Composable
private fun fitsTwo(width: Dp): Boolean = width >= Beside * LocalDensity.current.fontScale.coerceAtLeast(1f)

/** Above a keyboard, what goes on from here keeps its place only where a field still fits over it. */
private val RoomToPin = 200.dp

@Composable
internal fun Scanner(
    title: String, found: PairingTarget?, wrong: Boolean, busy: Boolean, problem: Refusal?, looking: Boolean, onClose: (() -> Unit)?,
    onRead: (String) -> Unit, onConnect: () -> Unit, onAgain: () -> Unit, onPicture: () -> Unit, onPaste: () -> Unit, onType: () -> Unit, onSignIn: (() -> Unit)?,
    nearby: @Composable (onSearch: (Boolean) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    fun granted() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var camera by remember {
        mutableStateOf(if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) CameraState.Missing else if (granted()) CameraState.Ready else CameraState.Ask)
    }
    // A previous permission grant is not a request to start scanning on every visit.
    var scanning by remember { mutableStateOf(false) }
    val onTop = LocalOnTop.current
    val inView = onTop && looking && found == null && !busy
    val live = inView && scanning && camera == CameraState.Ready
    BackHandler(live) { scanning = false }
    LaunchedEffect(inView) { if (!inView) scanning = false }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
        scanning = yes && inView
        // Without a rationale to show, Android will not ask again.
        camera = if (yes) CameraState.Ready else if (activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true) CameraState.Ask else CameraState.Blocked
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (camera != CameraState.Missing) {
            if (granted()) camera = CameraState.Ready else if (camera == CameraState.Ready) {
                scanning = false
                camera = CameraState.Ask
            }
        }
    }
    var searching by remember { mutableStateOf(false) }
    // There is nothing to look through, so the other ways come first and the picture does not take their room.
    val blind = found == null && (camera == CameraState.Blocked || camera == CameraState.Missing)
    val mood = when {
        busy -> RingMood.Works
        found != null -> if (problem != null) RingMood.Rests else RingMood.Calm
        wrong -> RingMood.Wrong
        !live && searching -> RingMood.Works
        else -> RingMood.Calm
    }
    val picture = @Composable { modifier: Modifier ->
        Finder(mood, looking, live, reads = live && !wrong, there = found != null, failed = problem != null, modifier,
            onFailed = { scanning = false; camera = CameraState.Missing }, onRead = onRead,
        ) {
            if (found == null && !busy) {
                Button(
                    stringResource(if (live) R.string.settings_pair_stop else R.string.settings_pair_use_camera),
                    tone = if (live) Tone.Quiet else Tone.Primary, enabled = inView,
                ) {
                    if (live) scanning = false
                    else if (granted()) { camera = CameraState.Ready; scanning = true }
                    else ask.launch(Manifest.permission.CAMERA)
                }
            }
        }
    }
    val note = @Composable {
        Column(
            Modifier.padding(horizontal = 24.dp).fillMaxWidth().lit(24.dp, mood, looking).clip(Shapes.cut).background(Vita.colors.raised).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(if (camera == CameraState.Blocked) R.string.settings_pair_camera_blocked else R.string.settings_pair_camera_missing), Vita.type.body, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (camera == CameraState.Blocked) Button(stringResource(R.string.settings_open_settings), tone = Tone.Quiet) {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }
        }
    }
    val head = @Composable { Text(title, Vita.type.headline.copy(lineBreak = LineBreak.Heading.copy(wordBreak = LineBreak.WordBreak.Phrase)), Modifier.padding(horizontal = 24.dp).semantics { heading() }, maxLines = 3) }
    val words = @Composable {
        AnimatedContent(found to problem, transitionSpec = { Words.come.togetherWith(Words.leave) }, label = "words") { (target, refusal) ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                if (target != null) {
                    PairAddress(target.httpBaseUrl, busy)
                    if (refusal != null) Spacer(Modifier.height(16.dp))
                }
                if (refusal != null) Refused(refusal)
                if (target == null && !blind && refusal?.tries.isNullOrEmpty()) Steps()
            }
        }
    }
    val around = @Composable { if (found == null && !busy) Box(Modifier.padding(top = 24.dp)) { nearby { searching = it } } }
    // Show connection methods together, then switch to explicit confirmation of the address.
    val foot = @Composable {
        AnimatedContent(if (found == null) null else problem ?: Agreed, transitionSpec = { Words.come.togetherWith(Words.leave) }, label = "foot") { at ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                when (at) {
                    null -> OtherWays(
                        onType, onPaste = { scanning = false; onPaste() },
                        onPicture = { scanning = false; onPicture() }, onSignIn,
                    )
                    Agreed -> {
                        Button(stringResource(R.string.settings_pair_connect), Modifier.fillMaxWidth(), enabled = !busy, onClick = onConnect)
                        Button(stringResource(R.string.settings_pair_scan_again), Modifier.fillMaxWidth().padding(top = 8.dp), Tone.Quiet, enabled = !busy, onClick = onAgain)
                    }
                    else -> {
                        // A code that was used would only be refused again.
                        if (!at.spent) Button(stringResource(R.string.settings_pair_retry), Modifier.fillMaxWidth().padding(bottom = 8.dp), enabled = !busy, onClick = onConnect)
                        Button(stringResource(R.string.settings_pair_scan_again), Modifier.fillMaxWidth(), if (at.spent) Tone.Primary else Tone.Quiet, enabled = !busy, onClick = onAgain)
                        QuietButton(stringResource(R.string.settings_pair_type), enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = onType)
                    }
                }
            }
        }
    }
    val scene = LocalLit.current != null
    Column((if (scene) Modifier.fillMaxSize() else Modifier.fillMaxSize().background(Vita.colors.ground)).safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        val room = if (scene) Modifier.height(sceneRoom) else if (onClose == null) Modifier.height(24.dp) else Modifier
        Box(room.fillMaxWidth()) { if (onClose != null) IconButton(Icons.Back, stringResource(R.string.settings_back), Modifier.padding(start = 6.dp, top = 4.dp), onClick = onClose) }
        // A split pane can be much smaller than the window. Reserve room for the error and the
        // host address before deciding whether the recovery actions can stand on their own.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            val scroll = rememberScrollState()
            // Pasting from below the fold must bring the destination and warnings into view.
            LaunchedEffect(found, problem) { scroll.scrollTo(0) }
            val available = maxHeight
            if (fitsTwo(maxWidth)) {
                Row(Modifier.widthIn(max = 1040.dp).padding(horizontal = 12.dp).padding(bottom = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    val guide = rememberScrollState()
                    Column(Modifier.weight(1f).fillMaxHeight().litView(looking).softEnds(Vita.colors.ground, guide).verticalScroll(guide), verticalArrangement = Arrangement.Center) {
                        head()
                        Spacer(Modifier.height(20.dp))
                        if (blind) {
                            note()
                            Spacer(Modifier.height(20.dp))
                            Steps(Modifier.padding(horizontal = 24.dp), seen = false)
                        } else {
                            val height = (available - 108.dp).coerceIn(220.dp, 420.dp)
                            picture(Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(height))
                        }
                    }
                    Column(Modifier.weight(1f).fillMaxHeight().softEnds(Vita.colors.ground, scroll).verticalScroll(scroll), verticalArrangement = Arrangement.Center) {
                        words()
                        if (!blind || problem != null) Spacer(Modifier.height(20.dp))
                        foot()
                        around()
                    }
                }
            } else {
                // Pin confirmation only when the address and any recovery advice can still be read.
                val pin = found != null && maxHeight >= (if (problem == null) 500.dp else 680.dp) && LocalDensity.current.fontScale <= 1.3f
                val height = if (found == null) (maxHeight * 0.32f).coerceIn(218.dp, 300.dp) else (maxHeight * 0.33f).coerceIn(148.dp, 280.dp)
                Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
                    Column(Modifier.weight(1f).litView(looking).softEnds(Vita.colors.ground, scroll).verticalScroll(scroll)) {
                        head()
                        Spacer(Modifier.height(18.dp))
                        if (blind) {
                            note()
                            Spacer(Modifier.height(16.dp))
                            words()
                            foot()
                            around()
                            Spacer(Modifier.height(24.dp))
                            Steps(Modifier.padding(horizontal = 24.dp), seen = false)
                        } else {
                            if (found == null || available >= 520.dp) {
                                picture(Modifier.padding(horizontal = 24.dp).fillMaxWidth().height(height))
                                Spacer(Modifier.height(22.dp))
                            }
                            words()
                            if (!pin) {
                                Spacer(Modifier.height(20.dp))
                                foot()
                            }
                            around()
                        }
                        Spacer(Modifier.height(20.dp))
                    }
                    if (pin) Box(Modifier.padding(top = 8.dp, bottom = 24.dp)) { foot() }
                }
            }
        }
    }
}

/** The code is read, and nothing has gone wrong. */
private val Agreed = Refusal("")

/** Only the destination is visible, including while waiting and after a refusal. */
@Composable
private fun PairAddress(address: HttpUrl, busy: Boolean) {
    val warning = plainWords(address)
    val colors = Vita.colors
    Column(
        Modifier.fillMaxWidth().background(colors.raised, Shapes.cut)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (address.isHttps) Icons.Lock else Icons.Laptop, size = 20.dp, color = colors.muted)
            Text(
                if (busy) stringResource(R.string.settings_pair_connecting, address.host) else stringResource(R.string.settings_pair_check),
                Vita.type.label, color = colors.muted,
            )
        }
        Text(address.toString().bareAddress(), Vita.type.title)
        if (warning != null) Text(warning, Vita.type.small, color = colors.amber)
    }
}

/** Keep all local methods one tap away, including with larger type. Signing in is a separate route. */
@Composable
private fun OtherWays(onType: () -> Unit, onPaste: () -> Unit, onPicture: () -> Unit, onSignIn: (() -> Unit)?) {
    val colors = Vita.colors
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = maxWidth < 252.dp * LocalDensity.current.fontScale
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable fun ways(modifier: Modifier) {
                PairMethod(Icons.Paste, stringResource(R.string.settings_pair_paste), modifier, stack, onPaste)
                PairMethod(Icons.Image, stringResource(R.string.settings_pair_picture), modifier, stack, onPicture)
                PairMethod(Icons.Keyboard, stringResource(R.string.settings_pair_type), modifier, stack, onType)
            }
            if (stack) ways(Modifier.fillMaxWidth()) else {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ways(Modifier.weight(1f).fillMaxHeight())
                }
            }
            if (onSignIn != null) {
                Row(
                    Modifier.fillMaxWidth().press(onClick = onSignIn).background(colors.raised, Shapes.button)
                        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Cloud, size = 24.dp)
                    Text(stringResource(R.string.settings_pair_sign_in), Vita.type.row, Modifier.weight(1f))
                    Icon(Icons.Next, size = 18.dp, color = colors.muted)
                }
            }
        }
    }
}

@Composable
private fun PairMethod(icon: String, name: String, modifier: Modifier, stack: Boolean, onClick: () -> Unit) {
    val target = modifier.press(onClick = onClick).background(Vita.colors.raised, Shapes.button)
    if (stack) {
        Row(target.heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, size = 24.dp)
            Text(name, Vita.type.row)
        }
    } else {
        Column(
            target.heightIn(min = 76.dp).padding(vertical = 12.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            Icon(icon, size = 24.dp)
            Text(name, Vita.type.label.copy(textAlign = TextAlign.Center))
        }
    }
}

private val Words = Handover()

/** What the camera sees, in the light that is the frame to hold over the code. Without a camera it shows a computer with the code on it, and once that is read the computer alone. */
@Composable
private fun Finder(mood: RingMood, lit: Boolean, camera: Boolean, reads: Boolean, there: Boolean, failed: Boolean, modifier: Modifier, onFailed: () -> Unit, onRead: (String) -> Unit, action: @Composable () -> Unit) {
    val colors = Vita.colors
    val read = animateFloatAsState(if (there) 1f else 0f, Springs.settle(), label = "read")
    Box(modifier.lit(24.dp, mood, lit).clip(Shapes.cut).background(if (camera) OnPicture.ground else colors.raised), contentAlignment = Alignment.Center) {
        if (camera) QrCamera(reads, Modifier.matchParentSize(), onFailed = onFailed, onRead = onRead)
        Spacer(
            Modifier.matchParentSize().clearAndSetSemantics { }.drawBehind {
                val seen = if (camera) read.value.coerceIn(0f, 1f) else 1f
                drawRect(colors.raised, alpha = seen)
                val at = computerIn(Rect(Offset.Zero, size), density)
                // With a button below it the computer moves up a little.
                val up = if (camera) 0f else -28.dp.toPx() * (1f - read.value)
                drawComputer(at.translate(0f, up), 1f, seen, colors)
                drawCode(at.translate(0f, up), seen * (1f - read.value.coerceIn(0f, 1f)), colors)
            },
        )
        if (there) Icon(
            if (failed) Icons.Warning else Icons.Link,
            Modifier.padding(bottom = 8.dp).graphicsLayer {
                alpha = read.value.coerceIn(0f, 1f)
                scaleX = 0.7f + 0.3f * alpha
                scaleY = scaleX
            },
            size = 38.dp, color = if (failed) colors.rose else Vita.light.body,
        )
        Box(Modifier.align(Alignment.BottomCenter).padding(16.dp)) { action() }
    }
}

/** What to do on the computer, one after the other, in the words T3 Code has there. Where the phone can't have [seen] the code, the link is what is taken along. */
@Composable
private fun Steps(modifier: Modifier = Modifier, seen: Boolean = true) = Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val steps = listOf(R.string.settings_pair_step_open, R.string.settings_pair_step_page, if (seen) R.string.settings_pair_step_code else R.string.settings_pair_step_link)
    steps.forEachIndexed { index, step ->
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { },
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.background(Vita.colors.raised, CircleShape).heightIn(min = 26.dp).widthIn(min = 26.dp).padding(3.dp),
                contentAlignment = Alignment.Center,
            ) { Text("${index + 1}", Vita.type.small, color = Vita.colors.muted) }
            Text(stringResource(step), Vita.type.value, Modifier.weight(1f))
        }
    }
}

/** What went wrong, and below it what can be tried. */
@Composable
private fun Refused(refusal: Refusal) {
    Text(refusal.message, Vita.type.body, Modifier.padding(bottom = if (refusal.tries.isEmpty()) 16.dp else 0.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.rose)
    refusal.tries.forEach { Text(stringResource(it), Vita.type.body, Modifier.padding(top = 12.dp), color = Vita.colors.muted) }
}

@Composable
private fun QuietButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.heightIn(min = 48.dp).press(enabled, onClick = onClick).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text(text, Vita.type.label.copy(textAlign = TextAlign.Center), color = if (enabled) Vita.colors.ink else Vita.colors.faint, maxLines = 2)
    }

/** Says that a connection is plain HTTP, or null when it is encrypted. Shown wherever an address is about to be paired. */
@Composable
private fun plainWords(address: HttpUrl): String? =
    if (address.isHttps) null else stringResource(if (address.keepsLastingToken(LocalGraph.current.environments.vpn)) R.string.settings_pair_plain_near else R.string.settings_pair_plain_far)

/** The address and the code by hand. While somebody is [typing] the explanation makes room, and Connect stands right above the keyboard. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddressForm(
    title: String, address: String, onAddress: (String) -> Unit, code: String, onCode: (String) -> Unit, problem: Refusal?, busy: Boolean, lit: Boolean,
    onClose: () -> Unit, onPaste: () -> Unit, typing: Boolean = WindowInsets.isImeVisible, onConnect: () -> Unit,
) {
    val complete = remember(address) { runCatching { parsePairingLink(address) }.isSuccess }
    // A whole link pasted into the address splits into its two parts.
    LaunchedEffect(address) {
        val target = runCatching { parsePairingLink(address) }.getOrNull() ?: return@LaunchedEffect
        onAddress(target.httpBaseUrl.toString())
        onCode(target.code)
    }
    val scene = LocalLit.current != null
    val scroll = rememberScrollState()
    val how = @Composable { Text(stringResource(R.string.settings_pair_how_typed), Vita.type.body, Modifier.padding(top = 12.dp), color = Vita.colors.muted) }
    val unofficial = @Composable { modifier: Modifier -> Text(stringResource(R.string.settings_unofficial_short), Vita.type.small, modifier, color = Vita.colors.muted) }
    val connect = @Composable { modifier: Modifier -> Button(stringResource(if (busy) R.string.settings_link_connecting else R.string.settings_pair_connect), modifier.fillMaxWidth(), enabled = !busy && address.isNotBlank(), onClick = onConnect) }
    val fields: @Composable ColumnScope.(Boolean) -> Unit = { pinned ->
        TextBox(
            address, onAddress, stringResource(R.string.settings_pair_address), Modifier.lit(18.dp, if (busy) RingMood.Works else if (problem != null) RingMood.Rests else RingMood.Calm, lit), fill = Vita.colors.raised, style = Vita.type.body,
            keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
        )
        AnimatedVisibility(!complete) {
            TextBox(
                code, { onCode(it.uppercase()) }, stringResource(R.string.settings_pair_code), Modifier.padding(top = 12.dp), fill = Vita.colors.raised, style = Vita.type.body,
                keyboard = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                onDone = { if (!busy) onConnect() },
            )
        }
        val plain = remember(address) { pairingAddress(address) }?.let { plainWords(it) }
        AnimatedVisibility(plain != null && problem == null) { Text(plain.orEmpty(), Vita.type.small, Modifier.padding(top = 12.dp), color = Vita.colors.muted) }
        if (problem != null) Column(Modifier.padding(top = 12.dp)) { Refused(problem) }
        if (!pinned) connect(Modifier.padding(top = 24.dp))
        Button(stringResource(R.string.settings_pair_paste), Modifier.fillMaxWidth().padding(top = 12.dp), Tone.Quiet, enabled = !busy, onClick = onPaste)
    }
    Column((if (scene) Modifier.fillMaxSize() else Modifier.fillMaxSize().background(Vita.colors.ground)).safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().then(if (scene) Modifier.height(sceneRoom) else Modifier)) { IconButton(Icons.Back, stringResource(R.string.settings_back), Modifier.padding(start = 6.dp, top = 4.dp), onClick = onClose) }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            val pinned = typing && maxHeight >= RoomToPin
            if (fitsTwo(maxWidth)) Row(Modifier.widthIn(max = 1040.dp).fillMaxSize().padding(horizontal = 12.dp)) {
                val guide = rememberScrollState()
                Column(Modifier.weight(1f).fillMaxHeight().softEnds(Vita.colors.ground, guide).verticalScroll(guide).padding(horizontal = 24.dp)) {
                    Text(title, Vita.type.headline, Modifier.semantics { heading() })
                    how()
                    unofficial(Modifier.padding(top = 24.dp, bottom = 24.dp))
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Column(Modifier.weight(1f).fillMaxWidth().litView(lit).softEnds(Vita.colors.ground, scroll).verticalScroll(scroll).padding(start = 24.dp, end = 24.dp, bottom = 12.dp)) { fields(pinned) }
                    if (pinned) connect(Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                }
            } else Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxWidth().litView(lit).softEnds(Vita.colors.ground, scroll).verticalScroll(scroll).padding(horizontal = 24.dp)) {
                    // With hardly any room left, that belongs to the field.
                    if (!typing || pinned) Text(title, Vita.type.headline, Modifier.semantics { heading() })
                    if (!typing) how()
                    Spacer(Modifier.height(if (typing) 12.dp else 24.dp))
                    fields(pinned)
                    if (!typing) unofficial(Modifier.align(Alignment.CenterHorizontally).padding(top = 32.dp))
                    Spacer(Modifier.height(if (typing) 12.dp else 24.dp))
                }
                if (pinned) connect(Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            }
        }
    }
}
