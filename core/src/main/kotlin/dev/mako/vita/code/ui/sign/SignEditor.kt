package dev.mako.vita.code.ui.sign

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.FaceTile
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.namedPress
import dev.mako.vita.code.ui.theme.Vita
import java.text.BreakIterator
import java.text.Normalizer

/** Lets somebody choose the sign of one project, whose checkouts on all computers are [checkouts]. Every touch is kept at once. */
fun Navigator.editSign(checkouts: List<TileProject>) {
    if (checkouts.isNotEmpty()) sheet { SignEditor(checkouts) }
}

/** What is seen of a project now, in the words of the choices. */
fun Face.kind(): SignKind = when (this) {
    is Face.Wave -> SignKind.Wave
    is Face.Picture -> SignKind.Picture
    is Face.Glyph -> if (text.firstOrNull()?.isLetterOrDigit() == true) SignKind.Letter else SignKind.Emoji
}

val SignKind.title: Int
    get() = when (this) {
        SignKind.Wave -> R.string.core_sign_wave
        SignKind.Emoji -> R.string.core_sign_emoji
        SignKind.Letter -> R.string.core_sign_letter
        SignKind.Picture -> R.string.core_sign_picture
    }

/** The one emoji in [text], or null when it is anything else. */
fun oneEmoji(text: String): String? =
    text.trim().takeIf { it.isNotEmpty() && it.length <= 32 && !it.first().isLetterOrDigit() && it.first().code > 0x2000 && BreakIterator.getCharacterInstance().run { setText(it); next() == it.length } }

/** The letter or two in [text], or null when it is anything else. */
fun fewLetters(text: String): String? =
    Normalizer.normalize(text, Normalizer.Form.NFKC).trim().uppercase().takeIf { it.isNotEmpty() && it.codePointCount(0, it.length) <= 2 && it.all(Char::isLetterOrDigit) }

internal fun signColumns(width: Dp) = (width / 48.dp).toInt().coerceIn(1, 6)

@Composable
internal fun SignEditor(checkouts: List<TileProject>) {
    val graph = LocalGraph.current
    val tiles = graph.tiles
    val project = checkouts.first()
    val choice = tiles.look.choices[project.key]
    val face = tiles.face(project)
    val kind = choice?.kind ?: face.kind()
    val kinds = SignKind.entries.filter { it != SignKind.Picture || kind == it || project.picture?.let(graph.assets::absent) == false }
    fun choose(change: SignChoice.() -> SignChoice) = tiles.choose(checkouts, (choice ?: SignChoice(kind)).change())
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 20.dp)) {
        Row(Modifier.padding(horizontal = 24.dp).padding(bottom = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            FaceTile(face, 56.dp, sign = tiles.sign(project))
            Column(Modifier.weight(1f)) {
                Text(project.title, Vita.type.title, Modifier.semantics { heading() }, maxLines = 2)
                Text(stringResource(R.string.core_sign), Vita.type.small, color = Vita.colors.muted)
            }
        }
        Segments(kinds.map { stringResource(it.title) }, kinds.indexOf(kind), Modifier.padding(horizontal = 12.dp)) { at -> if (kinds[at] != kind) choose { copy(kind = kinds[at]) } }
        Column(Modifier.fillMaxWidth().animateContentSize(Springs.spatial()).padding(horizontal = 12.dp)) {
            when (kind) {
                SignKind.Wave -> {
                    val now = choice?.set ?: tiles.setOf(project.title)
                    val shape = choice?.shape ?: 0
                    Label(stringResource(R.string.core_sign_colors))
                    Grid(SignSets) { set ->
                        Cell(Face.Wave(Sign(set, signSeed(project.title, shape))), stringResource(R.string.core_sign_colors_of, SignSets.indexOf(set) + 1, SignSets.size), set == now) { choose { copy(kind = SignKind.Wave, set = set) } }
                    }
                    Label(stringResource(R.string.core_sign_shape))
                    Grid(List(SignShapes) { it }) { one ->
                        Cell(Face.Wave(Sign(now, signSeed(project.title, one))), stringResource(R.string.core_sign_shape_of, one + 1, SignShapes), one == shape) { choose { copy(kind = SignKind.Wave, shape = one) } }
                    }
                }
                SignKind.Emoji -> {
                    val now = (face as? Face.Glyph)?.text.orEmpty()
                    Typed(now, stringResource(R.string.core_sign_one_emoji), ::oneEmoji) { choose { copy(kind = SignKind.Emoji, emoji = it) } }
                    Spacer(Modifier.height(8.dp))
                    Grid(SignEmoji.filterIndexed { index, _ -> index % 2 == 0 }) { one -> Cell(Face.Glyph(one), one, one == now, tiles.sign(project)) { choose { copy(kind = SignKind.Emoji, emoji = one) } } }
                }
                SignKind.Letter -> Typed((face as? Face.Glyph)?.text.orEmpty(), stringResource(R.string.core_sign_letters), ::fewLetters) { choose { copy(kind = SignKind.Letter, letters = it) } }
                SignKind.Picture -> Text(stringResource(R.string.core_sign_picture_about), Vita.type.small, Modifier.padding(horizontal = 12.dp, vertical = 16.dp), color = Vita.colors.muted)
            }
        }
        AnimatedVisibility(choice != null, enter = expandVertically(Springs.spatial()) + fadeIn(), exit = shrinkVertically(Springs.spatial()) + fadeOut()) {
            Rows(Modifier.padding(top = 14.dp)) { ValueRow(stringResource(R.string.core_sign_reset)) { tiles.choose(checkouts, null) } }
        }
    }
}

@Composable
private fun Label(text: String) = Text(text, Vita.type.label, Modifier.padding(start = 12.dp, top = 18.dp, bottom = 6.dp).semantics { heading() }, color = Vita.colors.muted)

/** Keeps what is typed as soon as [read] can make something of it. A touch on one of the offers replaces it. */
@Composable
private fun Typed(now: String, label: String, read: (String) -> String?, onRead: (String) -> Unit) {
    var text by remember { mutableStateOf(now) }
    var known by remember { mutableStateOf(now) }
    if (now != known) {
        known = now
        if (read(text) != now) text = now
    }
    TextBox(text, { typed -> text = typed; read(typed)?.let { if (it != now) onRead(it) } }, label, Modifier.padding(top = 14.dp))
}

@Composable
private fun <T> Grid(all: List<T>, cell: @Composable (T) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val columns = signColumns(maxWidth)
    Column {
        all.chunked(columns).forEach { line ->
            Row(Modifier.fillMaxWidth()) {
                line.forEach { Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { cell(it) } }
                repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** One sign to choose. The chosen one has a ring. */
@Composable
private fun Cell(face: Face, name: String, chosen: Boolean, sign: Sign? = null, onChoose: () -> Unit) {
    val ring = Vita.colors.accent
    val seen by animateFloatAsState(if (chosen) 1f else 0f, Springs.bouncy(), label = "sign")
    Box(
        Modifier.fillMaxWidth().namedPress(name, role = Role.RadioButton, selected = chosen, onClick = onChoose).height(54.dp).drawBehind {
            if (seen <= 0f) return@drawBehind
            drawCircle(ring, (20.dp + 5.dp * seen).toPx(), alpha = seen.coerceIn(0f, 1f), style = Stroke(2.dp.toPx()))
        }.padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) { FaceTile(face, 36.dp, sign = sign) }
}
