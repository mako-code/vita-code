package dev.mako.vita.code.composer.play

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.activity
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.dock.LocalDockHeight
import dev.mako.vita.code.ui.dock.StandsOnDock
import dev.mako.vita.code.ui.dock.beside
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.rememberStill
import dev.mako.vita.code.ui.play.Calm
import dev.mako.vita.code.ui.play.Celebrations
import dev.mako.vita.code.ui.play.Feeling
import dev.mako.vita.code.ui.play.FindHigh
import dev.mako.vita.code.ui.play.Look
import dev.mako.vita.code.ui.play.Moment
import dev.mako.vita.code.ui.play.PartyLasts
import dev.mako.vita.code.ui.play.PartyPen
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.play.TouchedMs
import dev.mako.vita.code.ui.play.care.CarePrefs
import dev.mako.vita.code.ui.play.care.Homecoming
import dev.mako.vita.code.ui.play.care.Occasion
import dev.mako.vita.code.ui.play.care.carriedHome
import dev.mako.vita.code.ui.play.care.earned
import dev.mako.vita.code.ui.play.care.running
import dev.mako.vita.code.ui.play.care.told
import dev.mako.vita.code.ui.play.care.untold
import dev.mako.vita.code.ui.play.grow.key
import dev.mako.vita.code.ui.play.grow.nameOf
import dev.mako.vita.code.ui.play.look
import dev.mako.vita.code.ui.play.rememberPetLife
import dev.mako.vita.code.ui.play.rememberShades
import dev.mako.vita.code.ui.play.seatOf
import dev.mako.vita.code.ui.tour.LocalTour
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.isSnoozed
import java.time.LocalDate
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull

/** Somebody who has not written for this long has stopped. */
private const val WritesMs = 2_500L

/** A pet that has had no news for this long falls asleep. */
private const val AwakeMs = 20_000L
private const val GladMs = 1_700L

/** It goes out of the way at once, and comes back when the place has been free for a while, so that it never hops about beside words that grow. */
private const val LeavesMs = 60L
private const val ReturnsMs = 900L
private const val SinksMs = 240L

/** What somebody sees first in a chat is the chat. */
private const val SettlesMs = 1_200L
private const val LiesMs = 12_000L
private const val NewsMs = 2_600L
private const val FadesMs = 400L
private const val LongMs = 8 * 60_000L

/** The page of the pets in the settings. */
private const val PetPage = "play"

/** What the user has chosen to have on the edge of the message box. Without any of it nothing is made. */
@Composable
internal fun PlayOnDock(now: BoxNow, draft: Draft, connection: EnvironmentConnection, threadId: String, shell: ThreadShell?) {
    val prefs = LocalGraph.current.prefs
    val pet by prefs.state(PlayPrefs.pet)
    val celebrations by prefs.state(PlayPrefs.celebrations)
    val snow by prefs.state(PlayPrefs.snow)
    if (pet == null && celebrations == Celebrations.Off && !snow) return
    Playing(now, draft, connection, threadId, shell, snow)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Playing(now: BoxNow, draft: Draft, connection: EnvironmentConnection, threadId: String, shell: ThreadShell?, snows: Boolean) {
    val graph = LocalGraph.current
    val prefs = graph.prefs
    val beside = LocalDockHeight.current.beside ?: return
    val density = LocalDensity.current.density
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val still = rememberStill()
    val onTop = LocalOnTop.current
    val pet by prefs.state(PlayPrefs.pet)
    val play = remember(density) { EdgePlay(density) }
    val life = rememberPetLife(pet)
    val shades = rememberShades()
    val writes = rememberWrites(draft) { along -> life.change { reads(along) } }
    val here = now.copy(writes = now.writes || writes)
    val today = remember { LocalDate.now() }
    val growth by graph.growth.growth.collectAsStateWithLifecycle()
    val look = remember(growth, pet) { pet?.let(growth::look) ?: Look.Young }
    val forms by prefs.state(CarePrefs.forms)
    SideEffect {
        // It may have grown in its room meanwhile.
        val seen = pet?.let { forms[it.key] } ?: 0
        if (play.pet != pet || seen > play.stage) play.stage = seen
        play.pet = pet
        play.look = look
        play.life = life
        play.shades = shades
        play.rtl = rtl
        life.mood.faces = if (rtl) -1f else 1f
    }
    DisposableEffect(beside) {
        beside.wants = true
        onDispose { beside.wants = false }
    }
    StandsOnDock(play)

    // What somebody does with it.
    val view = LocalView.current
    val time = remember(graph, play, life, view) { PlayTime(graph, play, life, view) }
    val typing by rememberUpdatedState(WindowInsets.isImeVisible)
    // Sample activity must not announce achievements behind the tour's instructions.
    val touring = LocalTour.current != null
    val quiet = !touring && !here.asks && !here.writes && !now.helps && onTop && !beside.covered && !typing
    LaunchedEffect(time, quiet) { time.hush(quiet) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { prefs[CarePrefs.visit] = prefs[CarePrefs.visit].comes(System.currentTimeMillis(), LocalDate.now().toEpochDay()) }
    fun leaves() {
        prefs[CarePrefs.visit] = prefs[CarePrefs.visit].leaves(System.currentTimeMillis())
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { leaves() }
    DisposableEffect(time) { onDispose { leaves() } }

    // How it feels.
    val feeling = feelingOf(here)
    var ended by remember { mutableStateOf(false) }
    val worked = remember { booleanArrayOf(false) }
    LaunchedEffect(now.works) {
        if (worked[0] && !now.works && !now.failed && !now.asks) {
            prefs.countDone(today.toEpochDay())
            ended = true
            delay(GladMs)
            ended = false
        }
        worked[0] = now.works
    }
    val shown = if (ended && feeling == Feeling.Idle) Feeling.Glad else feeling
    LaunchedEffect(life, shown, here.effort) {
        life.change { feel(shown, 0.15f + 0.85f * here.effort); leaves = 3f + prefs.doneOn(today.toEpochDay()) }
        // It was touched, and goes back to what it did.
        snapshotFlow { life.feeling to life.contact }.collectLatest { (is_, _) ->
            if (is_ == Feeling.Touched) {
                delay(TouchedMs)
                life.change { feel(if (shown == Feeling.Sleep) Feeling.Idle else shown) }
            } else if (is_ == Feeling.Idle && !life.mood.stroked) {
                delay(if (java.time.LocalTime.now().hour in 22..23) AwakeMs / 2 else AwakeMs)
                if (time.habit(Occasion.Alone)) snapshotFlow { life.occupied }.first { !it }
                life.change { feel(Feeling.Sleep) }
            }
        }
    }

    // Clearing a draft is not proof of sending. Follow the actual message, including a queued send.
    val sent = shell?.latestUserAuthoredMessageAt ?: shell?.latestUserMessageAt
    var previous by remember(life, threadId) { mutableStateOf(sent) }
    LaunchedEffect(life, sent) {
        val before = previous
        previous = sent
        if (sent != null && (before == null || sent > before) && !here.asks) life.change { noticeSend() }
    }

    // Where it sits.
    val others = rememberWaiting(graph, connection.id, threadId, pet != null)
    SideEffect { play.waiting = others }
    val navigator = LocalNavigator.current
    play.onSign = { navigator.open(Route.Thread(it.environmentId, it.threadId, it.title)) }
    val helps by rememberUpdatedState(now.helps)
    fun gap() = if (beside.gap.isNaN()) UnknownGap else beside.gap / density
    LaunchedEffect(play, beside, density) { snapshotFlow { Triple(gap().coerceAtLeast(0f), beside.wide / density, beside.line / density) }.collect { (air, wide, line) -> play.air = air; play.wide = wide; play.line = line } }
    // Only then it needs its whole height.
    val tall = shown == Feeling.Ask || shown == Feeling.Glad
    LaunchedEffect(play, beside, pet, density, rtl, tall, time) {
        snapshotFlow {
            val room = play.room
            // Whoever walks along the whole edge may stand under any word.
            val roams = life.going is Homecoming
            roams to if (pet == null || room == null || beside.wide <= 0f || beside.covered) null else {
                fun at(place: Float) = (place - beside.bar) / density
                val sign = if (play.waiting != null) SignRoom else 0f
                val high = if (roams) pet!!.running(room) else if (tall) room.high else room.calm
                seatOf(
                    beside.wide / density, gap(), if (roams) 0f else at(beside.from), if (roams) 0f else at(beside.to), if (roams) 0f else beside.line / density,
                    play.leftward, play.rightward + sign, high, rtl,
                )
            }
        }.distinctUntilChanged().collectLatest { (roams, to) ->
            val from = play.seat
            if (to == null || to.away) {
                delay(LeavesMs)
                play.up = false
                if (life.going is Homecoming) life.begin(null)
                life.change { rise = 0f; stand(0f) }
                return@collectLatest
            }
            // It keeps its seat for afterwards.
            if (roams) return@collectLatest (life.going as? Homecoming)?.let { it.rise = to.rise } ?: life.change { rise = to.rise }
            if (from == null || from.away || abs(from.x - to.x) > 1f || life.mood.rise == 0f) {
                // It never crosses the words: it goes down where it is and comes up where there is place.
                play.up = false
                life.change { rise = 0f }
                if (!still) delay(if (from == null) SinksMs else ReturnsMs)
                life.begin(null)
                life.change { stand(0f) }
                play.laid = null
            }
            play.seat = to
            life.change { rise = to.rise }
            play.up = true
        }
    }

    // A hand on it. The page has to have been still for a moment, or the finger means the page.
    val calm = remember(play) { Calm() }
    LaunchedEffect(beside, calm) { snapshotFlow { beside.gap }.drop(1).collect { calm.stir() } }
    val name = pet?.let { growth.nameOf(it) }.orEmpty()
    remember(play, time, calm) {
        play.calm = { calm.now }
        play.onTouch = { life.tap(play.look) }
        play.onStroked = { time.stroked(it) }
    }
    val tap = stringResource(CoreR.string.play_tap)
    val opens = stringResource(CoreR.string.play_opens)
    val strokes = stringResource(CoreR.string.play_stroke)
    val treat = stringResource(CoreR.string.play_treat)
    val able = time.free
    val treats = prefs.state(CarePrefs.treats).value.left
    SideEffect {
        play.offers = Offers(name, tap, buildList {
            add(tap to play.onTouch)
            add(opens to { navigator.open(Route.Settings(PetPage)) })
            add(strokes to { life.change { feel(Feeling.Touched) }; time.stroked(1f) })
            if (treats > 0 && able) add(treat to { time.treat() })
        })
    }

    // What it has with it, and what is new about it. All of that waits until nobody writes and nothing asks.
    LaunchedEffect(growth) { prefs[CarePrefs.treats].let { has -> has.earned(growth).let { if (it != has) prefs[CarePrefs.treats] = it } } }
    val newsRoom by rememberUpdatedState(EdgePlay.newsRoom())
    val long = now.works && shell?.latestRunStartedAt?.let { System.currentTimeMillis() - it > LongMs } == true
    // Asked again only when there is room or none, and not with every line that comes.
    val roomy by remember(play, pet) { derivedStateOf { play.air >= newsRoom && play.beside >= EdgePlay.Words } }
    LaunchedEffect(time, quiet, play.up, growth, roomy) {
        if (!quiet || !play.up) return@LaunchedEffect
        delay(SettlesMs)
        val day = LocalDate.now().toEpochDay()
        val found = growth.carriedHome(day, prefs[CarePrefs.walked], prefs[CarePrefs.visit].back)
        // Nothing walks through words, nor while they fade.
        if (play.news.isNotEmpty()) { snapshotFlow { play.news.isEmpty() }.first { it }; delay(FadesMs) }
        if (found != null && time.home(found)) {
            prefs[CarePrefs.walked] = day
            snapshotFlow { life.going }.first { it == null }
        }
        val grows = play.stage < play.look.stage
        if (grows) {
            // A habit, a treat or a hand on it comes first.
            snapshotFlow { time.free && !life.occupied }.first { it }
            pet?.let { prefs[CarePrefs.forms] += it.key to play.look.stage }
            time.grow()
        }
        val news = pet?.let { growth.untold(it, prefs[CarePrefs.told]) }.orEmpty()
        if (news.isNotEmpty() && roomy) {
            prefs[CarePrefs.told] = told(prefs[CarePrefs.told], news)
            play.news = news
        } else if (found == null && !grows) time.habit(long = long)
    }
    LaunchedEffect(play, play.news) { if (play.news.isNotEmpty()) { delay(NewsMs); play.news = emptyList() } }
    LaunchedEffect(play, play.laid) { if (play.laid != null) { withTimeoutOrNull(LiesMs) { snapshotFlow { play.air }.first { it < FindHigh } }; play.laid = null } }
    // What has happened.
    val moments = remember(connection.id, threadId) { Moments() }
    val free by rememberUpdatedState(!here.asks && !here.writes && !helps && onTop && !still && !beside.covered)
    LaunchedEffect(moments, shell, touring) {
        if (touring) return@LaunchedEffect
        val happened = moments.next(shell ?: return@LaunchedEffect, today.toEpochDay(), { graph.finished() == 1 }, { graph.open(threadId) }) ?: return@LaunchedEffect
        if (happened.moment == Moment.Merged) time.habit(Occasion.Merged)
        val much = prefs.celebrate(happened, System.currentTimeMillis()) ?: return@LaunchedEffect
        if (free) play.party = PartyPen(happened.moment, much == Celebrations.Full)
    }
    LaunchedEffect(play, play.party) {
        if (play.party == null) return@LaunchedEffect
        play.since = 0f
        val began = withFrameNanos { it }
        // Something that asks for the user ends it.
        while (play.since < PartyLasts && free) withFrameNanos { play.since = (it - began) / 1e9f }
        play.party = null
    }

    if (snows) Snow(play, here, today.monthValue == 12, still)
}

/** The strip that a page always leaves free at its end. */
private const val UnknownGap = 24f

/** Whether somebody writes just now. [onRead] hears how far across the field the words have come, from -1 to 1. */
@Composable
private fun rememberWrites(draft: Draft, onRead: (Float) -> Unit): Boolean {
    var writes by remember(draft) { mutableStateOf(false) }
    val read by rememberUpdatedState(onRead)
    LaunchedEffect(draft) {
        snapshotFlow { draft.string }.drop(1).collectLatest { words ->
            if (words.isNotEmpty()) {
                writes = true
                read((words.length - words.lastIndexOf('\n') - 1) % Across / (Across / 2f) - 1f)
                delay(WritesMs)
            }
            writes = false
        }
    }
    return writes
}

/** About so many letters stand in a line of the field. */
private const val Across = 38

/** The newest of the other threads that wait for the user. */
@Composable
private fun rememberWaiting(graph: Graph, environmentId: String, threadId: String, sits: Boolean): Waiting? {
    val wants by graph.prefs.state(PlayPrefs.othersWait)
    if (!wants || !sits) return null
    val flow = remember(graph, environmentId, threadId) {
        graph.environments.activity().map { all ->
            all.needsYou.filter { it.thread.id != threadId || it.environmentId != environmentId }.maxByOrNull { it.thread.updatedAt }
        }.distinctUntilChanged { a, b -> a?.thread?.id == b?.thread?.id && a?.environmentId == b?.environmentId }
            .map { one -> one?.let { Waiting(it.environmentId, it.thread.id, it.thread.title, graph.environments.find(it.environmentId)?.shell?.value?.projects?.get(it.thread.projectId)) } }
    }
    return flow.collectAsStateWithLifecycle(null).value
}

private fun Graph.threads(): List<ThreadShell> = environments.connections.value.orEmpty().flatMap { it.shell.value.threads.values }.filter { it.lineage.listed && it.archivedAt == null && it.deletedAt == null }

private fun Graph.finished(): Int = threads().count { it.latestRunCompletedAt != null }

private fun Graph.open(but: String): Int = System.currentTimeMillis().let { now -> threads().count { it.id != but && it.settledOverride != "settled" && !it.isSnoozed(now) } }

/** Lies down while nothing happens in December, and falls off as soon as somebody writes. */
@Composable
private fun Snow(play: EdgePlay, now: BoxNow, winter: Boolean, still: Boolean) {
    val much = remember(play) { Animatable(0f) }
    val lies = winter && !now.writes && !now.asks
    LaunchedEffect(much, lies) {
        if (still) return@LaunchedEffect much.snapTo(if (lies) 1f else 0f)
        if (lies) delay(SnowsAfterMs)
        much.animateTo(if (lies) 1f else 0f, Springs.settle())
    }
    LaunchedEffect(much) { snapshotFlow { much.value }.collect { play.snow = it } }
    DisposableEffect(play) { onDispose { play.snow = 0f } }
}

private const val SnowsAfterMs = 4_000L
