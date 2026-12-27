package dev.mako.vita.code.composer.play

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.ui.ProjectTile
import dev.mako.vita.code.ui.dock.OnEdge
import dev.mako.vita.code.ui.play.PetTarget
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.play.PartyPen
import dev.mako.vita.code.ui.play.FindHigh
import dev.mako.vita.code.ui.play.Look
import dev.mako.vita.code.ui.play.Peeks
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PetLife
import dev.mako.vita.code.ui.play.Room
import dev.mako.vita.code.ui.play.Seat
import dev.mako.vita.code.ui.play.Shades
import dev.mako.vita.code.ui.play.care.EdgePen
import dev.mako.vita.code.ui.play.care.Errand
import dev.mako.vita.code.ui.play.care.Grows
import dev.mako.vita.code.ui.play.care.Laid
import dev.mako.vita.code.ui.play.grow.LevelMoment
import dev.mako.vita.code.ui.play.petted
import dev.mako.vita.code.ui.play.room
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.play.News
import kotlinx.coroutines.flow.asFlow

/** Another thread that waits for the user. */
internal class Waiting(val environmentId: String, val threadId: String, val title: String, val project: ProjectShell?)

/** The room the sign of a project needs beside the pet that shows it. */
internal const val SignRoom = 34f

/** What can be done with a pet, each with the name a screen reader says. */
internal class Offers(val name: String, val tap: String, val actions: List<Pair<String, () -> Unit>>)

/** Everything playful on the edge of one message box: the pet and its sign, a celebration, and snow. */
@Stable
internal class EdgePlay(private val density: Float) : OnEdge {
    var pet by mutableStateOf<Pet?>(null)

    /** The form it has reached and what it wears, and the room it needs with that. */
    var look by mutableStateOf(Look.Young)
    val room: Room? by derivedStateOf(structuralEqualityPolicy()) { pet?.room(look) }

    /** The form in which it is seen. It falls behind [look] until there is time to grow. */
    var stage by mutableIntStateOf(0)
    private val form: Float
        get() {
            val going = life?.going
            return if (going is Grows) going.form else stage.toFloat()
        }
    var life by mutableStateOf<PetLife?>(null)
    var shades by mutableStateOf<Shades?>(null)

    /** Where the pet is. It changes only while the pet is out of sight. */
    var seat by mutableStateOf<Seat?>(null)

    /** It is up and not on its way behind the edge. Only then there is something to touch. */
    var up by mutableStateOf(false)

    /** What the pet has brought home. */
    var laid by mutableStateOf<Laid?>(null)

    /** What the pet has grown to, while it is told. */
    var news by mutableStateOf<List<News>>(emptyList())

    /** From which end people read, so that the words stand at the free one. */
    var rtl by mutableStateOf(false)
    var offers by mutableStateOf<Offers?>(null)
    private val target by lazy { PetTarget() }

    /** The page has not moved for a moment, so a touch is meant for the pet. */
    var calm: () -> Boolean = { true }
    var onTouch: () -> Unit = {}

    /** A hand has left the pet after so many seconds of stroking. */
    var onStroked: (Float) -> Unit = {}
    var waiting by mutableStateOf<Waiting?>(null)
    var party by mutableStateOf<PartyPen?>(null)

    /** Seconds since the celebration began. */
    var since by mutableFloatStateOf(0f)

    /** How much place there is above the bar without words, and how wide the bar is, in dp. */
    var air by mutableFloatStateOf(0f)

    /** How high the last words are, beside which the pet may stand. */
    var line by mutableFloatStateOf(0f)

    /** How much place there is above the pet. */
    val above: Float get() = if (air >= (room?.calm ?: 0f)) air else air + line
    var wide by mutableFloatStateOf(0f)

    /** How much snow lies there. */
    var snow by mutableFloatStateOf(0f)
    var onSign: (Waiting) -> Unit = {}
    private val pen = EdgePen()

    private val petArea: Rect?
        get() {
            val room = room ?: return null
            val seat = seat ?: return null
            // A little more to each side for what shines, and below for paws and a tail that hangs over the edge.
            return Rect(seat.x - leftward - 14f, -room.high - 12f, seat.x + rightward + 14f + (if (waiting != null) SignRoom else 0f), 18f)
        }

    /** How far it reaches from its seat, to the left and to the right of the screen. */
    val leftward: Float get() = room?.let { if (faces < 0f) it.right else it.left } ?: 0f
    val rightward: Float get() = room?.let { if (faces < 0f) it.left else it.right } ?: 0f

    /** The place in the strip beside it for a few words, at the end where people begin to read. */
    val beside: Float
        get() {
            val seat = seat ?: return 0f
            val end = if (rtl) wide - seat.x - rightward else seat.x - leftward
            return end - 8f - Margin - if (laid != null) FindHigh + 4f else 0f
        }
    private val faces: Float get() = if (rtl && pet?.turns == true) -1f else 1f

    /** It leaves its seat, so all of the edge is drawn. That changes only when it goes and when it is back. */
    private val roams: Boolean get() = life?.going is Errand

    /** Changes only with its own value, and not with every flake or step on the way there. */
    override val area: Rect? by derivedStateOf(structuralEqualityPolicy()) {
        var all = petArea
        if (wide > 0f) {
            if (all != null && (roams || laid != null || news.isNotEmpty())) all = all.with(Rect(0f, -Zone, wide, 18f))
            if (snow > 0.01f) all = all.with(Rect(0f, -11f, wide, 3f))
            if (party != null) all = all.with(Rect(-6f, -116f, wide + 6f, 170f))
        }
        all?.let { Rect(it.left * density, it.top * density, it.right * density, it.bottom * density) }
    }

    private fun Rect?.with(other: Rect) = if (this == null) other else Rect(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))

    override fun DrawScope.behind(bar: Size, seen: Float) {
        val shades = shades ?: return
        val canvas = drawContext.canvas.nativeCanvas
        party?.behind(canvas, shades, density, since, bar.width / density, air)
        each { pet, life, seat ->
            val sunk = (1f - seen) * (room?.high ?: 0f) * density
            pen.behind(canvas, shades, pet, life, look, form, seat.x * density, sunk, density, faces)
            (life.going as? Errand)?.let { pen.errandBehind(canvas, shades, it, seat.x * density, sunk, density) }
        }
    }

    override fun DrawScope.before(bar: Size, seen: Float) {
        val shades = shades ?: return
        val canvas = drawContext.canvas.nativeCanvas
        if (snow > 0.01f) pen.snow(canvas, shades, density, snow * seen, bar.width / density)
        if (seen > 0.9f) {
            laid?.let { pen.laid(canvas, shades, it, density) }
            each { pet, life, seat ->
                pen.before(canvas, shades, pet, life, look, form, seat.x * density, density, faces)
                if (seat.rise >= 1f) pen.prop(canvas, shades, life, seat.x * density, density, if (rtl) 1f else -1f, if (rtl) rightward else leftward, room?.calm ?: 0f, air)
                (life.going as? Errand)?.let { pen.errand(canvas, shades, it, seat.x * density, density) }
            }
        }
        party?.before(canvas, shades, density, since, bar.width / density, bar.height / density, air)
    }

    private inline fun each(draw: (Pet, PetLife, Seat) -> Unit) {
        draw(pet ?: return, life ?: return, seat ?: return)
    }

    /** The pet can be touched above the edge, and so can the sign it shows. */
    @Composable
    override fun Hands() {
        val room = room ?: return
        val life = life ?: return
        val at = area ?: return
        // Places on the edge count from the left, wherever people begin to read.
        Box(Modifier.fillMaxSize(), AbsoluteAlignment.TopLeft) {
            val seat = seat?.takeUnless { it.away } ?: return@Box
            val left = seat.x - at.left / density
            val foot = -at.top / density
            // Not more than what it shows, for a touch above it means the page.
            val reach = (if (seat.rise < 1f) Peeks else room.calm) + PetTarget.Margin
            val from = leftward + PetTarget.Margin
            val to = rightward + PetTarget.Margin
            if (up) {
                val offers = offers
                Box(
                    Modifier.absoluteOffset((left - from).dp, (foot - reach).dp).size((from + to).dp, reach.dp)
                        .clearAndSetSemantics {
                            if (offers != null) {
                                contentDescription = offers.name
                                onClick(offers.tap) { onTouch(); true }
                                customActions = offers.actions.map { (name, does) -> CustomAccessibilityAction(name) { does(); true } }
                            }
                        }
                        .petted(life, { calm() }, { x, high -> life.tap(look, along = x, high = high) }, hits = { x, y ->
                            val colors = shades
                            colors != null && target.hits(life, look, colors, x - from, y - reach, form = form)
                        }) { onStroked(it) },
                )
            }
            if (news.isNotEmpty()) Beside(at, newsRoom(), LightBelow) { LevelMoment(remember(news) { news.asFlow() }) }
            waiting?.takeIf { up && seat.rise >= 1f }?.let { Sign(it, Modifier.absoluteOffset((left + rightward - 2f).dp, (foot - 48f).dp)) }
        }
    }

    /** The place in the strip at the end where the pet is not, [high] dp of it and [low] of the bar. */
    @Composable
    private fun Beside(at: Rect, high: Float, low: Float = 0f, content: @Composable () -> Unit) {
        val long = beside
        if (long < Words) return
        Box(
            Modifier.absoluteOffset(((if (rtl) wide - Margin - long else Margin) - at.left / density).dp, (-at.top / density - high - 1f).dp).size(long.dp, (high + 1f + low).dp),
            contentAlignment = Alignment.CenterStart,
        ) { content() }
    }

    @Composable
    private fun Sign(waiting: Waiting, modifier: Modifier) {
        val post = Vita.colors.faint
        val says = stringResource(CoreR.string.play_other_waits, waiting.project?.title?.ifBlank { null } ?: waiting.title)
        val grown = remember(waiting.threadId) { Animatable(0f) }
        LaunchedEffect(grown) { grown.animateTo(1f, Springs.spatial()) }
        // It comes up from behind the edge, on a post.
        Box(
            modifier.size(36.dp, 48.dp).clipToBounds().semantics { contentDescription = says }.press { onSign(waiting) },
            contentAlignment = Alignment.BottomCenter,
        ) {
            // Only the drawing moves. Even on the first frame the touch target stops above the field.
            Box(
                Modifier.size(36.dp, 40.dp)
                    .graphicsLayer { translationY = (1f - grown.value) * 40.dp.toPx(); alpha = grown.value.coerceIn(0f, 1f) }
                    .drawBehind { drawLine(post, Offset(size.width / 2, size.height / 2), Offset(size.width / 2, size.height), 1.8.dp.toPx()) },
                contentAlignment = Alignment.TopCenter,
            ) {
                waiting.project?.let { ProjectTile(waiting.environmentId, it, 26.dp, Modifier.clearAndSetSemantics { }) }
            }
        }
    }

    companion object {
        /** What a level needs above the edge, with words of this size. Its light runs along the edge itself. */
        @Composable
        fun newsRoom(): Float = Vita.type.label.lineHeight.value * LocalDensity.current.fontScale + 16f - LightBelow - 1f

        /** So much of the light lies on the bar. */
        private const val LightBelow = 10f

        /** Words with less room would say nothing. */
        const val Words = 60f

        /** So high above the edge the pet can roam. */
        private const val Zone = 96f

        /** Where the words of the page begin, seen from the bar. */
        private const val Margin = 14f
    }
}
