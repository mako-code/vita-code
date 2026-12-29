package dev.mako.vita.code.settings

import android.content.ActivityNotFoundException
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Page
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.Fact
import dev.mako.vita.code.ui.kit.Facts
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.motion.rememberStill
import dev.mako.vita.code.ui.play.Calm
import dev.mako.vita.code.ui.play.Celebrations
import dev.mako.vita.code.ui.play.Feeling
import dev.mako.vita.code.ui.play.Look
import dev.mako.vita.code.ui.play.Moment
import dev.mako.vita.code.ui.play.PartyLasts
import dev.mako.vita.code.ui.play.PartyPen
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PetPen
import dev.mako.vita.code.ui.play.PetPicture
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.play.TouchedMs
import dev.mako.vita.code.ui.play.care.CarePrefs
import dev.mako.vita.code.ui.play.care.earned
import dev.mako.vita.code.ui.play.grow.nameOf
import dev.mako.vita.code.ui.play.grow.of
import dev.mako.vita.code.ui.play.look
import dev.mako.vita.code.ui.play.petted
import dev.mako.vita.code.ui.play.rememberPetLife
import dev.mako.vita.code.ui.play.rememberShades
import dev.mako.vita.code.ui.play.room
import dev.mako.vita.code.ui.play.stroked
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.play.DayMost
import dev.mako.vita.protocol.play.Deed
import dev.mako.vita.protocol.play.FindId
import dev.mako.vita.protocol.play.FormLevels
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.How
import dev.mako.vita.protocol.play.NameMost
import dev.mako.vita.protocol.play.PetGrowth
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** What may sit and happen on the message box for the fun of it. All of it is off until somebody turns it on. */
@Composable
fun PlayPage(onBack: (() -> Unit)?) {
    val prefs = LocalGraph.current.prefs
    val pet by prefs.state(PlayPrefs.pet)
    val celebrations by prefs.state(PlayPrefs.celebrations)
    val waits by prefs.state(PlayPrefs.othersWait)
    val snow by prefs.state(PlayPrefs.snow)
    // Which celebration is shown next, so that a touch goes through all of them.
    var shown by rememberSaveable { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    val growth = petGrowth()
    val chosen = pet
    val level = chosen?.let { growth.of(it) }
    val room = if (chosen != null && level != null) rememberRoom(chosen, level) else null
    val ascent = if (chosen != null) rememberAscent(chosen, growth, growth.brought()) else null
    val form = if (chosen != null && level != null) rememberForm(chosen, level.stage, ascent) else null
    val title = stringResource(R.string.settings_page_play)
    val name = level?.name ?: chosen?.title
    val current = ascent?.level?.let { stringResource(CoreR.string.room_level, it.level).unbroken() }
    Page(
        title, onBack, state = list,
        headline = if (name != null) "$name\u00a0· $current" else title, rolls = true,
        actions = { if (room != null && level != null) RoomActions(room, level) },
        picture = if (room == null) null else ({ PetRoom(room, growth.finds, ascent, form) }),
        content = aimed(list, above = 1) {
            if (chosen != null && ascent != null) {
                item("ahead", contentType = "ahead") { Ahead(ascent.level, ascent.today) }
                today(growth)
                album(growth, chosen)
            } else {
                item("welcome", contentType = "welcome") {
                    Text(description(R.string.room_start), Vita.type.body, Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp), color = Vita.colors.muted)
                }
            }
            section("pet") {
                @Composable fun pets(title: String?, modifier: Modifier) =
                    PetChoices(title, listOf<Pet?>(null) + Pet.entries, pet, growth, modifier) {
                        prefs[PlayPrefs.pet] = it
                        if (it != null) list.requestScrollToItem(0)
                    }
                val which = stringResource(R.string.settings_play_pet)
                // Whoever has a pet comes to see it and what it is up to. All the others wait behind one row.
                if (chosen != null) Unfolding(which, chosen.title, stringResource(chosen.about), Modifier.spot(Spot.Pet), Spot.Pet.isAim()) { pets(null, Modifier) }
                else {
                    pets(which, Modifier.spot(Spot.Pet))
                    Explain(stringResource(R.string.settings_play_pet_detail), near = false)
                }
            }
            section("waits") { ToggleRow(stringResource(R.string.settings_play_waits), waits && pet != null, Modifier.spot(Spot.OthersWait), enabled = pet != null, note = stringResource(R.string.settings_play_waits_detail)) { prefs[PlayPrefs.othersWait] = it } }
            if (pet != null || snow || celebrations != Celebrations.Off) item(key = "stage", contentType = "stage") { Stage(pet, chosen?.let(growth::look) ?: Look.Young, celebrations, snow, shown) }
            section("celebrate") {
                Column(Modifier.spot(Spot.Celebrate).padding(top = 6.dp, bottom = 4.dp)) {
                    Row(Modifier.padding(start = RowEdge, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.settings_play_celebrate), Vita.type.row, Modifier.weight(1f))
                        val able = celebrations != Celebrations.Off
                        Box((if (able) Modifier.press { shown++ } else Modifier).heightIn(min = 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.settings_play_show), Vita.type.label, color = if (able) Vita.colors.ink else Vita.colors.faint)
                        }
                    }
                    Segments(listOf(R.string.settings_play_off, R.string.settings_play_subtle, R.string.settings_play_full).map { stringResource(it) }, celebrations.ordinal, Modifier.padding(horizontal = 12.dp).padding(bottom = 10.dp)) {
                        prefs[PlayPrefs.celebrations] = Celebrations.entries[it]
                        if (it > 0) shown++
                    }
                    Explain(stringResource(R.string.settings_play_celebrate_detail), near = false)
                }
            }
            section("snow") { ToggleRow(stringResource(R.string.settings_play_snow), snow, Modifier.spot(Spot.Snow), note = stringResource(R.string.settings_play_snow_detail)) { prefs[PlayPrefs.snow] = it } }
        },
    )
}

/** Stays on one line. Japanese, Korean and Chinese may otherwise break between any two letters, but never within a number. */
private fun String.unbroken(): String = replace(' ', '\u00a0').let { words -> if (words.none { it > '\u2e80' }) words else words.replace(BetweenLetters, "\u2060") }
private val BetweenLetters = Regex("(?<=.)(?=.)(?<!\\d(?=\\d))")

/** What lies between the pet and its next level, what today has brought, and when it grows again. */
@Composable
private fun Ahead(level: PetGrowth, today: Int) {
    @Composable fun xp(much: Int) = stringResource(R.string.room_xp, much)
    val grows = FormLevels.getOrNull(level.stage + 1)
    Facts(
        listOfNotNull(
            // Room for the next level as well, which needs a little more.
            if (level.needs > 0) Fact(xp(level.needs - level.into), stringResource(R.string.room_to_level, level.level + 1)).rolls(xp(level.needs + 30)) else null,
            Fact(xp(today), stringResource(R.string.room_today)).rolls(xp(DayMost)),
            if (grows == null) Fact(stringResource(R.string.room_grown), stringResource(R.string.room_last)) else Fact(stringResource(CoreR.string.room_level, grows), stringResource(R.string.room_spurt)).rolls(),
        ),
        Modifier.padding(horizontal = 24.dp).padding(top = 8.dp, bottom = 16.dp),
    )
}

/** The experience of today. */
@Composable
internal fun Growth.brought(): Int = day().let { now -> today?.takeIf { it.day >= now }?.experience ?: 0 }

@Composable
internal fun petGrowth(): Growth {
    val store = LocalGraph.current.growth
    val growth by remember(store) { store.growth }.collectAsStateWithLifecycle()
    return growth
}

@Composable
internal fun rememberRoom(pet: Pet, level: PetGrowth): RoomArt {
    val wave = Vita.wave.colors
    val quiet = Vita.colors.muted.toArgb()
    val shades = rememberShades()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return remember(pet, level, wave, shades, quiet, rtl) {
        val progress = if (level.needs == 0) 1f else level.into.toFloat() / level.needs
        RoomArt(pet, Look(level.stage, level.wear), shades, wave, quiet, progress, rtl)
    }
}

@Composable
private fun RoomActions(room: RoomArt, growth: PetGrowth) {
    val pet = room.pet
    val navigator = LocalNavigator.current
    val store = LocalGraph.current.growth
    IconButton(Icons.Pencil, stringResource(R.string.room_name)) {
        navigator.sheet { close ->
            var name by rememberSaveable { mutableStateOf(growth.name.orEmpty()) }
            SettingSheet(null) {
                FormField(name, { if (it.length <= NameMost) name = it.replace('\n', ' ').replace('\r', ' ') }, stringResource(R.string.room_name))
                ButtonPair(
                    Modifier.padding(horizontal = 12.dp).padding(top = 12.dp),
                    back = { Button(stringResource(R.string.settings_cancel), it, Tone.Quiet) { close() } },
                    ahead = { Button(stringResource(R.string.settings_save), it, Tone.Primary) {
                        store.name(pet, name.trim().ifEmpty { null })
                        close()
                    } },
                )
            }
        }
    }
    val work = rememberCoroutineScope()
    val context = LocalContext.current
    val colors = Vita.colors
    val level = stringResource(CoreR.string.room_level, growth.level)
    var sharing by remember { mutableStateOf(false) }
    IconButton(Icons.Share, stringResource(R.string.room_share), enabled = !sharing, busy = sharing) {
        sharing = true
        work.launch {
            try {
                context.startActivity(portraitChooser(context) { portrait(context, room.copy(), colors, growth.name ?: pet.title, level) })
            } catch (_: IOException) {
                navigator.toast(context.getString(R.string.room_failed))
            } catch (_: ActivityNotFoundException) {
                navigator.toast(context.getString(R.string.room_failed))
            } finally {
                sharing = false
            }
        }
    }
}

/** So long it is glad about a new level. */
private const val GladMs = 1_700L
private const val BounceMs = 420L

/** So far below the upper edge of its room the pet sits. */
private val SeatAt = 151.dp

/** The pet at home. It feels a hand here just as it does on the message box, and a stroke is the same care. */
@Composable
internal fun PetRoom(room: RoomArt, finds: Map<FindId, Long> = emptyMap(), ascent: Ascent? = null, form: FloatState? = null) {
    val life = rememberPetLife(room.pet)
    val graph = LocalGraph.current
    val growth = graph.growth
    LaunchedEffect(life, room.pet) { room.welcome(life) }
    // Whatever touched it, and whatever it was glad about, it goes back to what it did.
    LaunchedEffect(life) {
        snapshotFlow { life.feeling }.collectLatest {
            if (it == Feeling.Idle) return@collectLatest
            delay(if (it == Feeling.Glad) GladMs else TouchedMs)
            life.change { feel(Feeling.Idle) }
        }
    }
    LaunchedEffect(life, ascent) {
        val climb = ascent?.climb ?: return@LaunchedEffect
        val known = climb.tops
        snapshotFlow { climb.tops }.collectLatest {
            if (it == known) return@collectLatest
            life.change { feel(Feeling.Glad); land() }
            delay(BounceMs)
            life.change { land() }
        }
    }
    val calm = remember { Calm() }
    val high = remember { floatArrayOf(Float.NaN) }
    BoxWithConstraints(Modifier.fillMaxWidth().height(214.dp).clipToBounds().onGloballyPositioned { val at = it.positionInWindow().y; if (at != high[0]) { high[0] = at; calm.stir() } }, contentAlignment = AbsoluteAlignment.TopLeft) {
        RoomFinds(finds)
        Spacer(Modifier.fillMaxSize().drawBehind {
            translate(0f, SeatAt.toPx()) { room.draw(drawContext.canvas.nativeCanvas, life, size.width, density, form?.floatValue ?: room.look.stage.toFloat(), ascent?.climb) }
        })
        val width = maxWidth.value
        val place = room.place(width, 1f)
        val saved = petGrowth()
        val name = saved.nameOf(room.pet)
        val strokes = stringResource(CoreR.string.play_stroke)
        val tap = stringResource(CoreR.string.play_tap)
        fun react() = life.tap(room.look)
        Box(
            Modifier.absoluteOffset(place.left.dp, SeatAt + place.top.dp).size(place.width.dp, place.height.dp)
                .clearAndSetSemantics {
                    contentDescription = name
                    onClick(tap) { react(); true }
                    customActions = listOf(
                        CustomAccessibilityAction(tap) { react(); true },
                        CustomAccessibilityAction(strokes) { life.change { feel(Feeling.Touched) }; growth.stroked(1f) },
                    )
                }
                .petted(life, { calm.now }, onTouch = { x, high -> life.tap(room.look, along = x, high = high) }, hits = { x, y -> room.hits(life, width, x, y, form?.floatValue ?: room.look.stage.toFloat()) }) { growth.stroked(it) },
        )
        val stock by graph.prefs.state(CarePrefs.treats)
        LaunchedEffect(saved) {
            val current = graph.prefs[CarePrefs.treats]
            graph.prefs[CarePrefs.treats] = current.earned(saved)
        }
        val count = stock.left
        val label = stringResource(CoreR.string.play_treat)
        val hint = stringResource(CoreR.string.play_treat_none)
        Row(Modifier.align(Alignment.BottomEnd).padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (count > 0) Text(count.toString(), Vita.type.label, color = Vita.colors.muted)
            IconButton(Icons.Care, if (count == 0) "$label. $hint" else "$label ($count)", enabled = count > 0) {
                val has = graph.prefs[CarePrefs.treats]
                if (has.left > 0) {
                    graph.prefs[CarePrefs.treats] = has.copy(left = has.left - 1)
                    growth.did(Deed.Care, "${System.currentTimeMillis()}", How.Treat)
                    life.change { feel(Feeling.Glad); land() }
                }
            }
        }
    }
}

@Composable
private fun PetChoices(
    title: String?, choices: List<Pet?>, pet: Pet?, growth: Growth, modifier: Modifier = Modifier, select: (Pet?) -> Unit,
) = Tiles(
    title, choices, pet, { it?.title ?: stringResource(R.string.settings_play_none) }, modifier, select,
) { one, _ -> if (one != null) PetPicture(one, Modifier.fillMaxSize(), look = growth.look(one)) else Nobody() }

@Composable
internal fun PhonePet() {
    val prefs = LocalGraph.current.prefs
    val pet by prefs.state(PlayPrefs.pet)
    val chosen = pet
    val first = remember { listOf(null, Pet.Nook, Pet.Kelp, Pet.Lume, Pet.Tod) }
    val all = first + if (chosen in first) Pet.Hush else chosen
    val open = openSettings()
    PetChoices(stringResource(R.string.settings_play_pet), all, chosen, petGrowth()) { prefs[PlayPrefs.pet] = it }
    Explain(stringResource(R.string.settings_play_pet_detail), near = false)
    OpenRow(stringResource(R.string.phone_all_pets)) { open(SettingsPages.Play, null, it) }
}

@Composable
private fun Nobody() {
    val line = Vita.colors.faint
    Spacer(Modifier.fillMaxSize().drawBehind { drawRoundRect(line, Offset(size.width / 2 - 9.dp.toPx(), size.height / 2 - 1.dp.toPx()), Size(18.dp.toPx(), 2.dp.toPx()), CornerRadius(1.dp.toPx())) })
}

/** The upper edge of a message box with everything that is chosen. It goes through what a pet does there, and shows a celebration whenever [asked] grows. */
@Composable
private fun Stage(pet: Pet?, look: Look, celebrations: Celebrations, snow: Boolean, asked: Int) {
    val colors = Vita.colors
    val still = rememberStill()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val life = rememberPetLife(pet)
    val shades = rememberShades()
    val pen = remember { PetPen() }
    val lies = remember { Animatable(if (snow) 1f else 0f) }
    var party by remember { mutableStateOf<PartyPen?>(null) }
    var since by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(snow) { lies.animateTo(if (snow) 1f else 0f) }
    LaunchedEffect(life) {
        life.change { rise = 1f }
        if (still) return@LaunchedEffect
        // Every feeling once, and then it is left in peace.
        delay(1_200)
        for (one in listOf(Feeling.Listen, Feeling.Work, Feeling.Ask, Feeling.Glad, Feeling.Idle)) {
            life.change { feel(one) }
            delay(if (one == Feeling.Glad) 1_700 else 2_600)
        }
    }
    val first = remember { asked }
    LaunchedEffect(asked) {
        if (asked == first || still || celebrations == Celebrations.Off) return@LaunchedEffect
        since = 0f
        party = PartyPen(Moment.entries[(asked - 1).mod(Moment.entries.size)], celebrations == Celebrations.Full)
        val began = withFrameNanos { it }
        while (since < PartyLasts) withFrameNanos { since = (it - began) / 1e9f }
        party = null
    }
    Spacer(
        Modifier.fillMaxWidth().height(150.dp).padding(horizontal = 12.dp).clipToBounds().clearAndSetSemantics { }.drawBehind {
            val edge = 90.dp.toPx()
            val wide = size.width / density
            val seat = if (rtl) 86.dp.toPx() else size.width - 86.dp.toPx()
            val face = if (rtl && pet?.turns == true) -1f else 1f
            translate(0f, edge) {
                val canvas = drawContext.canvas.nativeCanvas
                party?.behind(canvas, shades, density, since, wide, 86f)
                if (pet != null) pen.behind(canvas, shades, pet, life, seat, 0f, density, face, look)
                // Only the upper end of a box, which runs out below.
                drawRoundRect(Brush.verticalGradient(0.2f to colors.sheet, 1f to colors.sheet.copy(alpha = 0f), startY = 0f, endY = 58.dp.toPx()), Offset.Zero, Size(size.width, 98.dp.toPx()), CornerRadius(30.dp.toPx()))
                if (lies.value > 0.01f) pen.snow(canvas, shades, density, lies.value, wide)
                if (pet != null) pen.before(canvas, shades, pet, life, seat, 0f, density, face, look)
                party?.before(canvas, shades, density, since, wide, 98f, 86f)
            }
        },
    )
}

/** So far below its seat a tail or a rug hangs, in dp. */
private const val Hangs = 17f

/** All of [pet] and nothing around it, as large as there is room for. */
@Composable
private fun WholePet(pet: Pet, look: Look, modifier: Modifier) {
    val life = rememberPetLife(pet)
    val shades = rememberShades()
    val pen = remember { PetPen() }
    val needs = remember(pet, look) { pet.room(look) }
    LaunchedEffect(life) { life.change { rise = 1f } }
    Spacer(modifier.drawBehind {
        val scale = minOf(size.width / (needs.left + needs.right), size.height / (needs.calm + Hangs), density)
        val face = if (layoutDirection == LayoutDirection.Rtl && pet.turns) -1f else 1f
        val x = size.width / 2f + face * (needs.left - needs.right) / 2f * scale
        val y = (size.height + (needs.calm - Hangs) * scale) / 2f
        val canvas = drawContext.canvas.nativeCanvas
        canvas.save()
        canvas.clipRect(-size.width, -size.height, size.width * 2f, y)
        pen.behind(canvas, shades, pet, life, x, y, scale, face, look)
        canvas.restore()
        pen.before(canvas, shades, pet, life, x, y, scale, face, look)
    })
}

@Composable
internal fun PetRow(chosen: Boolean = false) {
    val graph = LocalGraph.current
    val pet by graph.prefs.state(PlayPrefs.pet)
    val open = openSettings()
    val chosenPet = pet
    val all = petGrowth()
    val growth = chosenPet?.let { all.of(it) }
    val name = growth?.name ?: chosenPet?.title
    val level = growth?.let { stringResource(CoreR.string.room_level, it.level).unbroken() }
    val stacked = largeText() || (name?.length ?: 0) > 12
    OpenRow(
        stringResource(R.string.settings_page_play),
        when {
            level == null -> stringResource(R.string.settings_play_off)
            stacked -> level
            else -> "$name · $level"
        },
        chosen = chosen, note = name.takeIf { stacked },
        trailing = if (chosenPet == null) null else ({ WholePet(chosenPet, all.look(chosenPet), Modifier.size(60.dp, 48.dp)) }),
    ) { open(SettingsPages.Play, null, it) }
}
