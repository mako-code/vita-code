package dev.mako.vita.code.review

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.menu.Entry
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.Panel
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.review.Forge
import dev.mako.vita.protocol.review.actionLabel

/** What is asked before others see something: the question, what comes of it, and the word that does it. */
internal class Sure(val question: String, val meaning: String?, val yes: String)

/** The question for an [action] on pull request [number]. Wherever it is offered, it is asked in these words. */
internal fun sure(action: String, number: Int, forge: Forge): Sure {
    val (question, meaning) = when (action) {
        "ready" -> R.string.review_ready_ask to R.string.review_ready_detail
        "draft" -> R.string.review_draft_ask to R.string.review_draft_detail
        "reopen" -> R.string.review_reopen_ask to R.string.review_reopen_detail
        "close" -> R.string.review_close_ask to R.string.review_close_detail
        else -> error("Nothing is asked about $action")
    }
    return Sure(say(question, number), say(meaning), actionLabel(action, forge))
}

internal fun signOf(action: String): String = when (action) { "ready" -> Icons.Ready; "draft" -> Icons.Draft; "reopen" -> Icons.Reopen; else -> Icons.ClosePull }

/**
 * The question behind a row of a menu. It is a page of its own, for a menu does not grow with a row whose question
 * takes several lines, and would cut off the answers.
 */
internal fun Sure.entry(name: String = yes, danger: Boolean = false, icon: String? = null, run: () -> Unit): Entry =
    Panel(name, icon = icon) { close -> Agree(this, danger, asks = true) { close(); run() } }

/** The question on its own, out of what was touched. */
internal fun Menus.ask(sure: Sure, origin: Origin, run: () -> Unit) = open(
    Menu(MenuHead(sure.question), content = { close -> Agree(sure, danger = false, asks = false) { close(); run() } }), origin,
)

/** The question out of a button in the bar. */
internal fun Sure.act(name: String, bar: FromBar, run: () -> Unit) = DockAct(name, menu = { origin -> bar.menus.ask(this, origin, run) })

/** What comes of it, and the one button that does it. With [asks] the question stands here and not in the head. */
@Composable
private fun Agree(sure: Sure, danger: Boolean, asks: Boolean, onYes: () -> Unit) = Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
    if (asks) Text(sure.question, Vita.type.row, Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 4.dp))
    if (sure.meaning != null) Text(sure.meaning, Vita.type.value, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp), color = Vita.colors.muted)
    Button(sure.yes, Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 8.dp), if (danger) Tone.Danger else Tone.Primary, onClick = onYes)
}
