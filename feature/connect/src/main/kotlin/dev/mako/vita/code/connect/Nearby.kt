package dev.mako.vita.code.connect

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Nearby
import dev.mako.vita.code.data.NearbyMachine
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.CardPlace
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.cardGround
import dev.mako.vita.code.ui.cardPart
import dev.mako.vita.code.ui.listCard
import dev.mako.vita.code.ui.rememberListCards
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.strand.ComputerShape
import dev.mako.vita.code.ui.strand.LinkScene
import dev.mako.vita.code.ui.strand.LinkState
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.EnvironmentDescriptor
import dev.mako.vita.protocol.NearbyTap
import dev.mako.vita.protocol.OrchestrationProtocolVersion
import dev.mako.vita.protocol.PairingTarget
import dev.mako.vita.protocol.nearbyTap
import dev.mako.vita.protocol.parsePairingLink
import dev.mako.vita.protocol.sameAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** The computer that was touched, and the row it was touched in. */
class NearbyChoice(val machine: NearbyMachine, val origin: Rect)

/**
 * Computers on the same network that run T3 Code. With [only] it shows just that one, to add an address to it.
 * New rows come in last, so nothing moves away from under a finger. [ahead] is true where it is the first thing
 * on the page and may take the height it needs. [onNews] says that a computer is there that can be added, and
 * [onSearch] whether it is still looking around.
 */
@Composable
fun NearbyComputers(modifier: Modifier = Modifier, only: String? = null, ahead: Boolean = false, onNews: () -> Unit = {}, onSearch: (Boolean) -> Unit = {}, onChoose: (NearbyChoice) -> Unit) {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val access = rememberLocalAccess()
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    val last = remember { arrayOf(Nearby()) }
    val allowed = access.state == LocalAccessState.Allowed
    val nearby by remember(allowed) {
        // Asked again each time the page comes back, from where it stood when it left.
        if (allowed) kotlinx.coroutines.flow.flow { graph.environments.localNetwork.watch(last[0].machines).collect { emit(it) } } else flowOf(Nearby())
    }.collectAsStateWithLifecycle(last[0])
    last[0] = nearby
    val news = connections != null && nearby.machines.any { machine ->
        val known = connections.orEmpty().firstOrNull { it.id == machine.id }
        if (only != null) machine.id == only && known?.saved?.routes?.sameAddress(machine.addresses.first()) == null
        else known == null && machine.descriptor.orchestrationProtocolVersion <= OrchestrationProtocolVersion
    }
    LaunchedEffect(news) { if (news) onNews() }
    val searching = allowed && nearby.connected && !nearby.barred && !nearby.complete
    LaunchedEffect(searching) { onSearch(searching) }
    NearbyList(
        if (only == null) nearby else nearby.copy(machines = nearby.machines.filter { it.id == only }), access.state, connections.orEmpty(), modifier, ahead,
        onAllow = { access.ask() }, onSettings = context::openAppSettings,
    ) { choice, known ->
        val address = choice.machine.addresses.first()
        when (nearbyTap(known?.saved?.routes, address)) {
            NearbyTap.Pair -> onChoose(choice)
            // On the page for adding an address the row asks for the code itself. Anywhere else that page is opened, with the address filled in.
            NearbyTap.AddAddress -> if (only != null) onChoose(choice) else navigator.open(Route.Pair(address = address.toString(), addTo = known?.id), choice.origin, choice.origin.height * 0.28f)
            NearbyTap.Open -> navigator.open(Route.Environment(known?.id ?: return@NearbyList), choice.origin, choice.origin.height * 0.28f)
        }
    }
}

@Composable
fun NearbyList(
    nearby: Nearby, access: LocalAccessState, connections: List<EnvironmentConnection>, modifier: Modifier = Modifier, ahead: Boolean = false,
    onAllow: () -> Unit = {}, onSettings: () -> Unit = {}, onOpen: (NearbyChoice, EnvironmentConnection?) -> Unit = { _, _ -> },
) = Column(modifier.fillMaxWidth()) {
    Text(stringResource(R.string.connect_near_title), Vita.type.label, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp), color = Vita.colors.muted)
    val short = LocalWindowInfo.current.containerSize.height / LocalDensity.current.density < 720
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.4f)
    // Between other things it keeps its height, whatever is found. A half row at the end says that there is more.
    val height = if (ahead) Modifier.animateContentSize(Springs.spatial()).heightIn(max = (if (short) 104.dp else 232.dp) * scale) else Modifier.height((if (short) 104.dp else 168.dp) * scale)
    Box(Modifier.fillMaxWidth().then(height).roundCard()) {
        when {
            access != LocalAccessState.Allowed -> Explained(
                stringResource(if (access == LocalAccessState.Ask) R.string.connect_near_ask else R.string.connect_near_refused),
                stringResource(if (access == LocalAccessState.Ask) R.string.connect_near_allow else R.string.connect_open_android),
                if (access == LocalAccessState.Ask) onAllow else onSettings,
            )
            nearby.machines.isEmpty() -> Explained(
                stringResource(
                    when {
                        !nearby.connected -> R.string.connect_near_no_wifi
                        nearby.barred && nearby.complete -> R.string.connect_near_vpn
                        nearby.complete -> R.string.connect_near_none
                        else -> R.string.connect_near_looking
                    },
                ),
            )
            else -> {
                val cards = rememberListCards(nearby.machines.map { it.id }, nearby.machines.indices.map { CardPlace(it == 0, it == nearby.machines.lastIndex) })
                LazyColumn(Modifier.fillMaxWidth().cardGround(cards)) {
                    items(nearby.machines, key = { it.id }, contentType = { "computer" }) { machine ->
                        val known = connections.firstOrNull { it.id == machine.id }
                        val moving = Modifier.animateItem(fadeInSpec = Springs.settle(), placementSpec = Springs.spatial(), fadeOutSpec = Springs.quick())
                        NearbyRow(machine, known != null, moving.cardPart(cards, machine.id, textStart = 62.dp)) { onOpen(NearbyChoice(machine, it), known) }
                    }
                }
            }
        }
    }
}

/** Ends the card round also where the list goes on beneath its edge. */
private fun Modifier.roundCard() = drawWithCache {
    val side = 12.dp.toPx()
    val edge = Path().apply { addRoundRect(RoundRect(Rect(side, 0f, size.width - side, size.height), CornerRadius(22.dp.toPx()))) }
    onDrawWithContent { clipPath(edge) { this@onDrawWithContent.drawContent() } }
}

private val WholeCard = CardPlace(first = true, last = true)

@Composable
private fun Explained(text: String, action: String? = null, onAction: () -> Unit = {}) = Column(
    Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().listCard(WholeCard).padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text(text, Vita.type.small, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.muted)
    if (action != null) Button(action, tone = Tone.Quiet, onClick = onAction)
}

@Composable
private fun NearbyRow(machine: NearbyMachine, known: Boolean, modifier: Modifier, onOpen: (Rect) -> Unit) {
    val bounds = remember { arrayOf(Rect.Zero) }
    val version = machine.descriptor.orchestrationProtocolVersion
    val behind = when {
        known -> null
        version < OrchestrationProtocolVersion -> R.string.connect_state_old_server
        version > OrchestrationProtocolVersion -> R.string.connect_state_old_app
        else -> null
    }
    Row(
        modifier.fillMaxWidth().onGloballyPositioned { bounds[0] = it.boundsInRoot() }
            .touchRow(enabled = known || version <= OrchestrationProtocolVersion, inset = 16.dp) { onOpen(bounds[0]) }.heightIn(min = 64.dp).padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(Icons.Machine, size = 24.dp, color = if (known) Vita.colors.muted else Vita.colors.ink)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(machine.descriptor.label, Vita.type.row, maxLines = 1)
            Text(if (behind != null) stringResource(behind) else machine.line(), Vita.type.small, maxLines = 1, color = if (behind != null) Vita.colors.amber else Vita.colors.muted)
        }
        if (known) Text(stringResource(R.string.connect_near_known), Vita.type.small, Modifier.widthIn(max = 130.dp), color = Vita.colors.muted, maxLines = 2)
    }
}

@Composable
private fun NearbyMachine.line(): String = stringResource(R.string.connect_near_line, kindOf(descriptor), addresses.first().host)

/** What a person would call the machine. */
@Composable
internal fun kindOf(descriptor: EnvironmentDescriptor): String {
    val apple = descriptor.platform.os == "darwin"
    return when (descriptor.platform.machine) {
        "mac-mini" -> "Mac mini"
        "mac-studio" -> "Mac Studio"
        "laptop" -> if (apple) "MacBook" else stringResource(R.string.connect_near_laptop)
        "desktop" -> if (apple) "Mac" else stringResource(R.string.connect_near_desktop)
        "server", "cloud" -> stringResource(R.string.connect_near_server)
        else -> when (descriptor.platform.os) {
            "darwin" -> "Mac"
            "windows" -> "Windows"
            "linux" -> "Linux"
            else -> stringResource(R.string.connect_near_desktop)
        }
    }
}

/** What a code field holds: a code as typed, or the one in a whole link. Null for a link without a code. */
internal fun pairingCodeIn(text: String): String? {
    val whole = text.trim()
    if ("://" !in whole && "token=" !in whole) return whole.uppercase()
    return runCatching { parsePairingLink(whole).code }.getOrNull()
}

/**
 * Asks for the code of one computer. It grows out of the row that was touched and goes back into it. The
 * code always goes to that computer, also when the pasted link names another address.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NearbySheet(choice: NearbyChoice, busy: Boolean, problem: String?, onClose: () -> Unit, onScan: () -> Unit, onConnect: (PairingTarget) -> Unit) {
    val scope = rememberCoroutineScope()
    val grown = remember { Animatable(0f) }
    var target by remember { mutableStateOf(Rect.Zero) }
    // Beside the rail this page doesn't start in the corner of the window.
    var corner by remember { mutableStateOf(Offset.Zero) }
    var typed by rememberSaveable { mutableStateOf("") }
    var empty by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val typing = WindowInsets.isImeVisible
    val colors = Vita.colors
    LaunchedEffect(choice) {
        grown.animateTo(1f, Springs.spatial())
        runCatching { focus.requestFocus() }
    }
    fun leave(then: () -> Unit) {
        if (busy) return
        scope.launch {
            grown.animateTo(0f, Springs.spatial())
            then()
        }
    }
    PredictiveBackHandler(!busy) { events ->
        try {
            events.collect { grown.snapTo(1f - it.progress * 0.22f) }
            leave(onClose)
        } catch (_: CancellationException) {
            scope.launch { grown.animateTo(1f, Springs.spatial()) }
        }
    }
    fun connect() {
        val code = pairingCodeIn(typed)
        empty = code.isNullOrEmpty()
        if (!code.isNullOrEmpty()) onConnect(PairingTarget(choice.machine.addresses.first(), code))
    }
    val close = stringResource(R.string.connect_near_close)
    val path = remember { Path() }
    val shade = Vita.colors.shade
    Box(Modifier.fillMaxSize().onGloballyPositioned { corner = it.positionInRoot() }) {
        Box(
            Modifier.fillMaxSize().pointerInput(busy) { detectTapGestures { leave(onClose) } }.semantics { onClick(close) { leave(onClose); true } }
                .drawBehind { drawRect(shade, alpha = 0.5f * grown.value.coerceIn(0f, 1f)) },
        )
        Box(
            Modifier.fillMaxSize().drawWithContent {
                val t = grown.value.coerceIn(0f, 1f)
                val at = if (target == Rect.Zero) choice.origin else lerp(choice.origin, target, grown.value.coerceAtLeast(0f))
                path.rewind()
                path.addRoundRect(RoundRect(at.translate(-corner), CornerRadius((18f + 10f * t).dp.toPx())))
                clipPath(path) {
                    drawRect(colors.raised, alpha = (t * 4f).coerceAtMost(1f))
                    this@drawWithContent.drawContent()
                }
            }.statusBarsPadding().navigationBarsPadding().imePadding(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                Modifier.padding(12.dp).widthIn(max = 480.dp).fillMaxWidth().onGloballyPositioned { target = it.boundsInRoot() }
                    .pointerInput(Unit) { detectTapGestures { } }.semantics { paneTitle = choice.machine.descriptor.label }
                    .graphicsLayer { alpha = ((grown.value - 0.3f) / 0.5f).coerceIn(0f, 1f) }
                    .verticalScroll(rememberScrollState()).padding(24.dp),
            ) {
                // The phone holds out its line until the code lets it across.
                // Above a keyboard the code and what can be done with it need its room.
                if (!typing) LinkScene(
                    if (busy) LinkState.OnItsWay else if (problem != null) LinkState.Broken else LinkState.Held, Modifier.padding(bottom = 12.dp),
                    shape = ComputerShape.of(choice.machine.descriptor.platform.machine), height = 132.dp, ground = colors.raised,
                )
                Text(choice.machine.descriptor.label, Vita.type.title, maxLines = 2)
                Text(choice.machine.line(), Vita.type.small, Modifier.padding(top = 2.dp), color = colors.muted)
                Text(stringResource(R.string.connect_near_where), Vita.type.body, Modifier.padding(top = 16.dp), color = colors.muted)
                if (!choice.machine.addresses.first().isHttps) Text(stringResource(R.string.connect_near_plain), Vita.type.small, Modifier.padding(top = 8.dp), color = colors.muted)
                TextBox(
                    typed, { typed = it; empty = false }, stringResource(R.string.connect_near_code), Modifier.padding(top = 16.dp).focusRequester(focus),
                    keyboard = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done), onDone = { connect() },
                )
                val wrong = if (empty) stringResource(R.string.connect_near_no_code) else problem
                if (wrong != null) Text(wrong, Vita.type.small, Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = colors.rose)
                ButtonPair(
                    Modifier.padding(top = 24.dp),
                    back = { Button(stringResource(R.string.connect_near_scan), it, tone = Tone.Quiet, enabled = !busy) { leave(onScan) } },
                ) { Button(stringResource(if (busy) R.string.connect_near_going else R.string.connect_near_go), it, enabled = !busy && typed.isNotBlank(), onClick = { connect() }) }
            }
        }
    }
}
