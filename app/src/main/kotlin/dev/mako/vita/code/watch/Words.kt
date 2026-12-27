package dev.mako.vita.code.watch

import android.content.res.Resources
import android.graphics.Paint
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import dev.mako.vita.code.R
import dev.mako.vita.code.connect.Alert
import dev.mako.vita.code.connect.Phase
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.protocol.SeenPicture
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TurnRecaps
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.approvalParts
import dev.mako.vita.protocol.commandRisk
import dev.mako.vita.protocol.picturesToTell
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull

/** A finished turn can be read or put away without writing a message. */
@kotlinx.serialization.Serializable
enum class FinishedAction(val label: Int, val done: Int) {
    Read(dev.mako.vita.code.core.R.string.core_menu_read, R.string.app_alert_read),
    Settle(dev.mako.vita.code.core.R.string.core_menu_settle, R.string.app_alert_settled),
}

/** One button. Either a [decision] about a request, or a [value] for a question. */
data class AnswerButton(val label: String, val decision: String? = null, val questionId: String? = null, val value: String? = null)
data class ReplyField(val hint: String, val questionId: String? = null)

/** What an alert says, in the agent's own words, and what can be answered right there. */
data class Words(
    val text: String,
    val answers: List<AnswerButton> = emptyList(),
    val reply: ReplyField? = null,
    /** The whole of what a finished agent said last, for one sentence to be made of it. */
    val finalReply: String? = null,
    /** The name of a button that only opens the thread, where an answer can't be given from the shade. */
    val opens: String? = null,
    /** What the finished turn showed, for the picture that joins the words. */
    val pictures: List<SeenPicture> = emptyList(),
)

/** What a finished turn left behind. */
internal class Said(val reply: String, val pictures: List<SeenPicture> = emptyList())

private const val MaxLength = 600
private const val Buttons = 3

/** The list of threads only says that something is asked. The question itself is read from the thread. */
suspend fun wordsFor(connection: EnvironmentConnection, alert: Alert, text: Resources): Words {
    val thread = connection.shell.value.threads[alert.threadId]
    if (alert.phase.needsUser) {
        val requestId = alert.requestId ?: return Words(text.getString(R.string.app_says_started))
        val item = withTimeoutOrNull(6_000) {
            connection.thread(alert.requestThreadId).firstOrNull { state -> state.items.any { it.requestId == requestId } }?.items?.last { it.requestId == requestId }
        }
        return item?.let { wordsOf(it, text) } ?: Words(if (alert.phase == Phase.Approval) text.getString(R.string.app_says_approval) else text.getString(R.string.app_says_question))
    }
    if (alert.phase == Phase.Failed) return Words(thread?.lastError?.let(::plain)?.ifBlank { null } ?: text.getString(R.string.app_says_failed), reply = ReplyField(text.getString(R.string.app_tell_it)))
    return finishedWords(finalReply(connection, alert, ReplySoonMs), text)
}

/** How long an alert waits for the reply it is about, and how long the reply may still take its place afterwards. */
private const val ReplySoonMs = 3_000L
internal const val ReplyLateMs = 20_000L

internal fun finishedWords(said: Said?, text: Resources) =
    Words(said?.reply?.let(::plain)?.ifBlank { null } ?: text.getString(R.string.app_says_finished), reply = ReplyField(text.getString(R.string.app_reply)), finalReply = said?.reply, pictures = said?.pictures.orEmpty())

/**
 * The last words of the turn that [alert] says is over. The list never carries them, so the thread itself is
 * read, and it can come a moment after the list. Null when nothing was said within [withinMs].
 */
internal suspend fun finalReply(connection: EnvironmentConnection, alert: Alert, withinMs: Long): Said? = withTimeoutOrNull(withinMs) {
    val shell = connection.shell.value
    val thread = shell.threads[alert.threadId]
    val folder = thread?.let { it.worktreePath ?: shell.projects[it.projectId]?.workspaceRoot }
    connection.thread(alert.threadId).mapNotNull { saidIn(it, alert.at, alert.threadId, folder) }.firstOrNull()
}

/** Null while the turn that ended at [endedAt] is not there yet or still writes, so an older one is never taken for it. */
internal fun saidIn(state: ThreadState, endedAt: Long, threadId: String, folder: String?): Said? {
    val latest = TurnRecaps.latest(state)?.takeIf { (it.run.completedAt ?: 0) >= endedAt - 5_000 } ?: return null
    if (latest.turn.items.any { it.type == "assistant_message" && it.streaming }) return null
    return Said(latest.turn.reply ?: return null, state.picturesToTell(threadId, folder, latest.run.id))
}

internal fun wordsOf(item: TurnItem, text: Resources): Words {
    if (item.type == "user_input_request") {
        val question = item.questions.firstOrNull() ?: return Words(text.getString(R.string.app_says_question))
        val asked = plain(item.questions.joinToString("\n") { it.question })
        // Several questions, or several answers to one, need the room of the app.
        if (item.questions.size > 1 || question.multiSelect) return Words(asked)
        val options = question.options.map { AnswerButton(it.label, questionId = question.id, value = it.value ?: it.label) }
        val reply = if (question.allowCustomAnswer) ReplyField(text.getString(R.string.app_your_answer), question.id) else null
        val room = if (reply == null) Buttons else Buttons - 1
        if (options.size <= room) return Words(asked, options, reply)
        return Words(asked + options.joinToString("") { "\n• ${it.label}" }, emptyList(), reply)
    }
    if (item.type != "approval_request") return Words(plain(item.prompt ?: item.title ?: text.getString(R.string.app_says_action)))
    return approvalWords(item, text)
}

/**
 * An approval as the shade shows it. Allow stands there only for a command, and only while all of it is in sight
 * where the alert first appears: on one line as it was sent, nothing in it that hides or pushes text away, and
 * nothing the card in the thread would warn of. Everything else is read in the thread. Declining unread harms nothing, so that stays.
 */
private fun approvalWords(item: TurnItem, text: Resources): Words {
    val asked = item.prompt.orEmpty().trim()
    val whole = listOfNotNull(asked, item.reason?.trim()).filter { it.isNotEmpty() }.distinct().joinToString("\n")
    val shown = approvalParts(whole, MaxLength)
    val command = item.requestKind == "command"
    val risk = if (item.requestKind == null || command) commandRisk(asked) else null
    val offered = item.options.map { it.decision }
    val decline = listOfNotNull(AnswerButton(text.getString(R.string.app_decline), "decline").takeIf { offered.isEmpty() || "decline" in offered })
    val simple = offered.isEmpty() || ("accept" in offered && "decline" in offered)
    // A choice with a warning attached is made where the warning can be read.
    val careful = item.options.any { it.decision == "accept" && it.warning != null }
    val inSight = asked.isNotEmpty() && item.pushHooks == null && '\n' !in asked && shown.none { it.named } && !blanks.containsMatchIn(whole) && fits(asked, whole, text)
    if (command && simple && !careful && risk == null && inSight) return Words(whole, listOf(AnswerButton(text.getString(R.string.app_allow), "accept")) + decline)
    return Words((listOfNotNull(risk, text.getString(R.string.app_read_first)) + shown.joinToString("") { it.text }).filter { it.isNotEmpty() }.joinToString("\n"), decline, opens = text.getString(R.string.app_review))
}

/** A row of blanks, or a blank that is no plain space, can push the rest of a command out of the line somebody reads. */
private val blanks = Regex(" {3,}|[\\t\\p{Zs}&&[^ ]]")

// Android tells nobody how much of a text a notification shows. An alert that appears over another app has one
// line beside its icons, an opened one a few more. The widths stay under what the system's layouts leave on a Pixel.
private const val AlertLines = 1
private const val AlertInsetDp = 224
private const val ShadeLines = 5
private const val ShadeInsetDp = 168
private const val ShadeTextSp = 14f

/** How many lines [shown] takes as a notification draws it on this phone, [insetDp] narrower than the screen. */
private fun lines(shown: String, insetDp: Int, text: Resources): Int {
    val metrics = text.displayMetrics
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, ShadeTextSp, metrics) }
    val width = ((text.configuration.screenWidthDp - insetDp) * metrics.density).toInt().coerceAtLeast(1)
    return StaticLayout.Builder.obtain(shown, 0, shown.length, paint, width).build().lineCount
}

/** The [command] on the one line of an alert, and [whole] in what an opened one shows. Larger letters leave fewer lines. */
private fun fits(command: String, whole: String, text: Resources): Boolean =
    lines(command, AlertInsetDp, text) <= AlertLines && lines(whole, ShadeInsetDp, text) <= (ShadeLines / text.configuration.fontScale.coerceAtLeast(1f)).toInt()

private val fenceLine = Regex("(?m)^\\s*```.*$")
private val linkMarks = Regex("!?\\[([^\\]]*)]\\([^)]*\\)")
private val headingMarks = Regex("(?m)^\\s{0,3}#{1,6}\\s+")
private val bullets = Regex("(?m)^(\\s*)[-*+]\\s+")
private val quoteLine = Regex("(?m)^[ \\t]*>[ \\t]?")
private val tableRule = Regex("(?m)^[ \\t]*\\|?[ \\t]*:?-{3,}.*$")
private val tableRow = Regex("(?m)^[ \\t]*\\|(.*)\\|[ \\t]*$")
private val boldMarks = Regex("(\\*\\*|__|~~|`)")
private val slantMarks = Regex("(?<![\\w*])\\*(\\S(?:[^*\\n]*\\S)?)\\*(?![\\w*])")
private val emptyLines = Regex("\\n{2,}")

/** Markdown reads badly in the shade, so its marks go and its words stay. */
internal fun plain(markdown: String): String {
    val text = markdown
        .replace(fenceLine, "")
        .replace(linkMarks, "$1")
        .replace(headingMarks, "")
        .replace(bullets, "$1• ")
        .replace(quoteLine, "")
        .replace(tableRule, "")
        .replace(tableRow) { row -> row.groupValues[1].split('|').joinToString(", ") { it.trim() } }
        .replace(boldMarks, "")
        .replace(slantMarks, "$1")
        .replace(emptyLines, "\n")
        .trim()
    return if (text.length <= MaxLength) text else text.take(MaxLength).substringBeforeLast(' ') + "…"
}

/** What an agent is doing, beside its title. */
internal fun stateOf(phase: Phase, text: Resources): String = text.getString(
    when (phase) {
        Phase.Approval -> R.string.app_needs_approval
        Phase.Input -> R.string.app_has_question
        Phase.Starting -> R.string.app_starting
        Phase.Running -> R.string.app_working
        Phase.Completed -> R.string.app_finished
        Phase.Failed -> R.string.app_failed
    },
)

/** The same as a sentence of its own, with the project when there is one. */
internal fun stateIn(phase: Phase, project: String, text: Resources): String = if (project.isBlank()) stateOf(phase, text) else text.getString(
    when (phase) {
        Phase.Approval -> R.string.app_needs_approval_in
        Phase.Input -> R.string.app_has_question_in
        Phase.Starting -> R.string.app_starting_in
        Phase.Running -> R.string.app_working_in
        Phase.Completed -> R.string.app_finished_in
        Phase.Failed -> R.string.app_failed_in
    },
    project,
)
