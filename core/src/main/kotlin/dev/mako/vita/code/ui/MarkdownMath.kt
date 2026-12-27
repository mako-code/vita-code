package dev.mako.vita.code.ui

import android.content.Context
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.CrashLog
import dev.mako.vita.code.data.Spare
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.MdBlock
import io.ratex.DisplayList
import io.ratex.RaTeXEngine
import io.ratex.RaTeXException
import io.ratex.RaTeXFontLoader
import io.ratex.RaTeXRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A formula that is laid out, or the reason it cannot be. */
internal class Formula(val layout: DisplayList?, val problem: String?)

/** Lays formulas out away from the main thread and keeps them. */
internal object Formulas {
    private data class Key(val tex: String, val display: Boolean, val color: Int)

    private val kept = Spare.of(LruCache<Key, Formula>(400))

    fun kept(tex: String, display: Boolean, color: Int): Formula? = kept[Key(tex, display, color)]

    suspend fun load(context: Context, tex: String, display: Boolean, color: Int): Formula {
        kept(tex, display, color)?.let { return it }
        val formula = withContext(Dispatchers.Default) {
            try {
                RaTeXFontLoader.ensureLoaded(context.applicationContext)
                Formula(RaTeXEngine.parseBlocking(tex, display, color), null)
            } catch (error: RaTeXException) {
                CrashLog.note(context, "A formula", error)
                Formula(null, error.message?.lineSequence()?.firstOrNull())
            } catch (error: LinkageError) {
                CrashLog.note(context, "The engine for formulas", error)
                // There is no engine for this phone's processor. The source has to do.
                Formula(null, say(R.string.core_text_formulas_cant_be_drawn_on_this))
            }
        }
        // A problem is told in words, which must not outlive a change of language.
        if (formula.problem == null) kept.put(Key(tex, display, color), formula)
        return formula
    }

    /** The letters of formulas are smaller for their size than the text around them. */
    const val Scale = 1.14f

    fun renderer(formula: DisplayList, size: Float) = RaTeXRenderer(formula, size, RaTeXFontLoader::getTypeface)
}

/** A formula on its own lines, or its source while it is unfinished or cannot be drawn. */
@Composable
internal fun MathBlock(block: MdBlock.Math, modifier: Modifier) {
    val colors = Vita.colors
    val context = LocalContext.current
    val ink = colors.ink.toArgb()
    val formula by produceState(if (block.closed) Formulas.kept(block.tex, true, ink) else null, block, ink) {
        value = if (block.closed) Formulas.load(context, block.tex, true, ink) else null
    }
    val layout = formula?.layout
    val menu = rememberCopyMenu(say(R.string.core_text_formula), { block.tex }, { "$$\n${block.tex}\n$$" })
    if (layout == null) {
        Column(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(block.tex, Vita.type.code, color = colors.muted)
            formula?.problem?.let { Text(it, Vita.type.small, Modifier.padding(top = 6.dp), color = colors.faint) }
        }
        return
    }
    val size = with(LocalDensity.current) { Vita.type.body.fontSize.toPx() } * Formulas.Scale
    val renderer = androidx.compose.runtime.remember(layout, size) { Formulas.renderer(layout, size) }
    Box(modifier.fillMaxWidth().holdFor(menu).horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
        val (width, height) = with(LocalDensity.current) { renderer.widthPx.toDp() to renderer.totalHeightPx.toDp() }
        Canvas(Modifier.size(width + 1.dp, height + 1.dp).semantics { contentDescription = say(R.string.core_text_formula_2, block.tex) }) {
            drawIntoCanvas { renderer.draw(it.nativeCanvas) }
        }
    }
}
