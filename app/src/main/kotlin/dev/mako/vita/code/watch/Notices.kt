package dev.mako.vita.code.watch

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.icu.text.ListFormatter
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.net.toUri
import dev.mako.vita.code.MainActivity
import dev.mako.vita.code.R
import dev.mako.vita.code.connect.ActivityCard
import dev.mako.vita.code.connect.ActivityChannel
import dev.mako.vita.code.connect.Alert
import dev.mako.vita.code.connect.AlertChannel
import dev.mako.vita.code.connect.FinishedChannel
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.Phase
import dev.mako.vita.code.connect.StandingAlert
import dev.mako.vita.code.connect.isQuiet
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.thread.AlertPicture
import dev.mako.vita.code.thread.alertPicture
import dev.mako.vita.code.thread.mayLoadUnasked
import dev.mako.vita.code.widget.night
import dev.mako.vita.code.widget.stillSign
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.alertChoice
import dev.mako.vita.code.links.threadLink
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Whether the user wants no sound and no vibration now. That holds for all that is told, also for what only a push says. */
internal fun Graph.quietNow(): Boolean =
    prefs[AlertPrefs.quiet] && LocalTime.now().let { isQuiet(it.hour * 60 + it.minute, prefs[AlertPrefs.quietFrom], prefs[AlertPrefs.quietUntil]) }

/** Everything the app writes into the notification shade. */
class Notices(
    private val context: Context,
    private val graph: Graph,
    private val mayLoad: () -> Boolean = { mayLoadUnasked(context) },
    private val summary: suspend (environmentId: String, reply: String) -> String? = { environmentId, reply -> graph.smart.summary(environmentId, reply) },
) {
    private val manager = NotificationManagerCompat.from(context)
    private val text get() = Language.resources

    fun makeChannels() {
        val shade = context.getSystemService(NotificationManager::class.java)
        // Finished tasks had no channel of their own once. Whoever has changed the common one meant them as well.
        val common = shade.getNotificationChannel(AlertChannel).takeIf { shade.getNotificationChannel(FinishedChannel) == null }
        shade.createNotificationChannels(channels(common))
    }

    private fun channels(common: NotificationChannel?) =
        listOf(
            NotificationChannel(AlertChannel, text.getString(R.string.app_channel_alerts), NotificationManager.IMPORTANCE_HIGH).apply {
                description = text.getString(R.string.app_channel_alerts_about)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
            NotificationChannel(FinishedChannel, text.getString(R.string.app_channel_finished), common?.importance ?: NotificationManager.IMPORTANCE_HIGH).apply {
                description = text.getString(R.string.app_channel_finished_about)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                if (common != null) {
                    setSound(common.sound, common.audioAttributes)
                    vibrationPattern = common.vibrationPattern
                    enableVibration(common.shouldVibrate())
                    enableLights(common.shouldShowLights())
                    setShowBadge(common.canShowBadge())
                }
            },
            NotificationChannel(ActivityChannel, text.getString(R.string.app_channel_activity), NotificationManager.IMPORTANCE_LOW).apply {
                description = text.getString(R.string.app_channel_activity_about)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
            NotificationChannel(QuietChannel, text.getString(R.string.app_channel_quiet), NotificationManager.IMPORTANCE_MIN).apply {
                description = text.getString(R.string.app_channel_quiet_about)
                setShowBadge(false)
            },
        )

    /** False when the user turned the app's notifications off, which leaves nothing to stay connected for. */
    val allowed: Boolean get() = manager.areNotificationsEnabled()

    private val mayPost: Boolean
        get() = Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    // Alerts

    /** Calls [stands] as soon as the alert is there, however long its better words and its picture take after that. */
    suspend fun post(connection: EnvironmentConnection, alert: Alert, stands: () -> Unit = {}) {
        if (!mayPost) return
        val post = Standing(alert, wordsFor(connection, alert, text))
        show(post)
        stands()
        if (alert.phase != Phase.Completed) return
        if (post.words.finalReply == null) {
            val late = finalReply(connection, alert, ReplyLateMs) ?: return
            if (!post.change { words = finishedWords(late, text) }) return
        }
        // The agent's own words are out. One sentence takes their place and a picture joins them, whichever comes first.
        val reply = post.words.finalReply ?: return
        val pictures = post.words.pictures.takeIf { graph.prefs[AlertPrefs.picture] }.orEmpty()
        coroutineScope {
            launch { summary(alert.environmentId, reply)?.let { short -> post.change { words = words.copy(text = short) } } }
            if (pictures.isNotEmpty()) launch {
                val found = withTimeoutOrNull(PictureLateMs) { alertPicture(graph, ThreadKey(alert.environmentId, alert.threadId), pictures, mayLoad()) }
                if (found != null) post.change { picture = found }
            }
        }
    }

    /** One alert and what it says so far. What comes later is added to what came before, and only while it still stands. */
    private inner class Standing(val alert: Alert, var words: Words) {
        val id = UUID.randomUUID().toString()
        var picture: AlertPicture? = null

        /** Drawn once, so that nothing takes long between looking whether it still stands and showing it again. */
        val sign by lazy { graph.stillSign(context, alert.environmentId, alert.threadId, 48, context.night) }
        private val turn = Mutex()

        /** False when it was swiped away, opened, answered or followed by a newer one. */
        suspend fun change(what: Standing.() -> Unit): Boolean = turn.withLock {
            if (!mayPost || !showing(alert.environmentId, alert.threadId, id)) return@withLock false
            what()
            show(this, again = true)
            true
        }
    }

    /** Whether this very post is still there: not swiped away, opened, answered or followed by a newer one. */
    private fun showing(environmentId: String, threadId: String, post: String): Boolean =
        standing().any { it.tag == tag(environmentId, threadId) && it.notification.extras.getString(Post) == post }

    /** The alerts about [environmentId] that the user still has, also those from before the app was ended. */
    fun standing(environmentId: String): List<StandingAlert> = standing().filter { it.tag.startsWith(tag(environmentId, "")) }.mapNotNull { one ->
        val extras = one.notification.extras
        val phase = Phase.entries.find { it.name == extras.getString(Said) } ?: return@mapNotNull null
        StandingAlert(one.tag.removePrefix(tag(environmentId, "")), phase, extras.getString(Asked), extras.getLong(At))
    }

    private fun standing(): List<StatusBarNotification> = runCatching { manager.activeNotifications.filter { it.id == AlertId } }.getOrDefault(emptyList())

    @SuppressLint("MissingPermission")
    private fun show(post: Standing, again: Boolean = false) {
        val alert = post.alert
        // Preferences can change while waiting for the reply, summary or picture.
        if (!alert.allowed(graph.prefs.alertChoice)) return
        val words = post.words
        // Whoever has to answer needs the room for the question.
        val picture = post.picture.takeUnless { alert.phase.needsUser }
        val sign = post.sign
        val builder = alertBase(alert.environmentId, alert.threadId, alert.title, alert.channel)
            .setContentText(words.text)
            .setStyle(
                if (picture == null) NotificationCompat.BigTextStyle().bigText(words.text)
                else NotificationCompat.BigPictureStyle().bigPicture(picture.large).bigLargeIcon(sign).setContentDescription(picture.about ?: alert.title),
            )
            .setSubText(listOf(alert.project, graph.environments.find(alert.environmentId)?.saved?.label.orEmpty()).filter { it.isNotBlank() }.distinct().joinToString(" · "))
            .setLargeIcon(picture?.small ?: sign)
            .setColor(if (alert.phase.needsUser) Teal else if (alert.phase == Phase.Failed) Rose else Color.TRANSPARENT)
            .setWhen(alert.at).setShowWhen(true)
            .addExtras(Bundle().apply { putString(Post, post.id); putString(Said, alert.phase.name); putString(Asked, alert.asks); putLong(At, alert.at) }).setOnlyAlertOnce(again).setSilent(again || graph.quietNow())
            .setCategory(if (alert.phase.needsUser) NotificationCompat.CATEGORY_MESSAGE else NotificationCompat.CATEGORY_STATUS)
        if (alert.phase == Phase.Completed) graph.environments.find(alert.environmentId)?.let { host ->
            graph.previewReturns.token(host, alert.threadId)?.let { token ->
                val intent = Intent("dev.mako.vita.code.OPEN_PREVIEW", threadLink(host.id, alert.threadId).toUri(), context, MainActivity::class.java)
                    .putExtra("page", token)
                val open = PendingIntent.getActivity(context, token.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE)
                builder.addAction(NotificationCompat.Action.Builder(0, text.getString(R.string.app_open_preview), open)
                    .setAuthenticationRequired(true).build())
            }
        }
        words.answers.forEach { answer ->
            val request = Answer(alert.environmentId, alert.threadId, alert.requestThreadId, alert.requestId.orEmpty(), alert.title, words.text, answer.questionId, answer.value, answer.decision)
            builder.addAction(
                NotificationCompat.Action.Builder(0, answer.label, answerIntent(request, mutable = false))
                    // What an agent may do is decided by whoever can unlock the phone.
                    .setAuthenticationRequired(true).setShowsUserInterface(false).build(),
            )
        }
        if (words.opens != null) builder.addAction(0, words.opens, open(alert.environmentId, alert.threadId))
        if (words.reply != null) {
            val request = Answer(alert.environmentId, alert.threadId, alert.requestThreadId, alert.requestId.orEmpty(), alert.title, words.text, words.reply.questionId, finishedAt = alert.at.takeIf { alert.phase.finished })
            builder.addAction(
                NotificationCompat.Action.Builder(0, text.getString(R.string.app_reply), answerIntent(request, mutable = true))
                    .addRemoteInput(RemoteInput.Builder(ReplyKey).setLabel(words.reply.hint).build())
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                    .setAuthenticationRequired(true).setAllowGeneratedReplies(false).setShowsUserInterface(false).build(),
            )
        }
        if (alert.phase.finished) for (action in FinishedAction.entries) {
            val request = Answer(
                alert.environmentId, alert.threadId, alert.threadId, "", alert.title, words.text,
                action = action, finishedAt = alert.at,
            )
            builder.addAction(
                NotificationCompat.Action.Builder(0, text.getString(action.label), answerIntent(request, mutable = false))
                    .setAuthenticationRequired(true).setShowsUserInterface(false).build(),
            )
        }
        synchronized(Notices) {
            // A picture or summary can finish building while the user acts on the old post.
            if (again && !showing(alert.environmentId, alert.threadId, post.id)) return
            manager.notify(tag(alert.environmentId, alert.threadId), AlertId, builder.build())
        }
    }

    private fun alertBase(environmentId: String, threadId: String, title: String, channel: String = AlertChannel) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_notice)
        .setContentTitle(title.ifBlank { text.getString(R.string.app_thread) })
        .setContentIntent(open(environmentId, threadId))
        // Without a group of its own it would join the live notice in a common one as soon as it is replaced silently.
        .setGroup(tag(environmentId, threadId))
        .setAutoCancel(true)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setPublicVersion(
            NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_notice).setContentTitle("Vita Code").setContentText(text.getString(R.string.app_news)).build(),
        )

    /** Says what became of an answer given from the shade. Quiet, because the user is looking at it. */
    @SuppressLint("MissingPermission")
    fun answered(answer: Answer, line: String, failed: Boolean) {
        if (!mayPost) return
        val whole = if (failed) "$line\n\n${answer.question}" else line
        val post = UUID.randomUUID().toString()
        val about = Bundle().apply {
            putString(Post, post)
            putBoolean(Passing, !failed)
            if (answer.action != null) putBoolean(FinishedResult, true)
        }
        // After a restart it is taken away like the question it is about.
        if (failed && answer.requestId.isNotEmpty()) about.apply { putString(Said, (if (answer.decision != null) Phase.Approval else Phase.Input).name); putString(Asked, answer.requestId) }
        val notice = alertBase(answer.environmentId, answer.threadId, answer.title).apply {
            if (failed && answer.questionId != null && answer.requestThreadId != answer.threadId) {
                setContentIntent(open(answer.environmentId, answer.requestThreadId))
            }
        }.setContentText(line).setStyle(NotificationCompat.BigTextStyle().bigText(whole))
            .addExtras(about).setSilent(true).setColor(if (failed) Rose else Color.TRANSPARENT).build()
        synchronized(Notices) {
            // The agent can ask the next thing before the computer has said that it has this answer. Only words that did not get through matter more.
            val current = standing(answer.environmentId).find { it.threadId == answer.threadId }
            if (answer.action != null && current != null && (!current.phase.finished || answer.finishedAt != current.at)) return
            // A short turn can be over before its message is known to have arrived. Its end is the news then.
            if (!failed && answer.requestId.isEmpty() && answer.finishedAt != null && current?.phase?.finished == true && current.at != answer.finishedAt) return
            val next = current != null && current.requestId.orEmpty() != answer.requestId
            if (next && (!failed || answer.requestId.isNotEmpty())) return
            manager.notify(tag(answer.environmentId, answer.threadId), AlertId, notice)
        }
        // Not by Android's own timeout: until Android 14 that also ends whatever stands in the same place by then.
        if (!failed) graph.scope.launch {
            delay(PassingMs)
            synchronized(Notices) { if (showing(answer.environmentId, answer.threadId, post)) clear(answer.environmentId, answer.threadId) }
        }
    }

    /** What stood for a moment only, when the app was ended in that moment. */
    fun clearPassing() = standing().filter { it.notification.extras.getBoolean(Passing) }.forEach { manager.cancel(it.tag, it.id) }

    fun clear(environmentId: String, threadId: String, fromUpdate: Boolean = false) = synchronized(Notices) {
        val tag = tag(environmentId, threadId)
        // The receiver and the alert collector observe a new run independently. A change to the
        // old run retires its alert, but must not take away the receiver’s explanation of a failed action.
        if (fromUpdate && standing().any { it.tag == tag && it.notification.extras.getBoolean(FinishedResult) }) return@synchronized
        manager.cancel(tag, AlertId)
    }

    /** Takes away all that stands about a computer the user has removed. Nothing in it leads anywhere any more. */
    fun forget(environmentId: String) = synchronized(Notices) {
        standing().filter { it.tag.startsWith(tag(environmentId, "")) }.forEach { manager.cancel(it.tag, it.id) }
    }

    // The ongoing card

    @SuppressLint("MissingPermission")
    fun showOngoing(state: OngoingState) {
        if (mayPost) manager.notify(OngoingId, ongoing(state))
    }

    // On Android 12 and 13 this service has no type to query. Check the system flag
    // on its notification. Leave the service alone if the system cannot tell us.
    internal fun hasForegroundNotification(): Boolean = runCatching {
        manager.activeNotifications.any {
            it.id == OngoingId && it.tag == null && it.notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0
        }
    }.getOrDefault(true)

    fun clearOngoing() = manager.cancel(OngoingId)

    fun ongoing(state: OngoingState): Notification {
        val card = state.card
        if (card == null) {
            val name = if (state.here.isNotEmpty()) text.getString(R.string.app_connected_to, ListFormatter.getInstance().format(state.here))
            else if (state.away.isNotEmpty()) text.getString(R.string.app_waiting_for, ListFormatter.getInstance().format(state.away))
            else text.getString(R.string.app_staying)
            return NotificationCompat.Builder(context, QuietChannel).setSmallIcon(R.drawable.ic_notice)
                .setContentTitle(name)
                .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                .setGroup(OngoingGroup).setOngoing(true).setSilent(true).setShowWhen(false).setPriority(NotificationCompat.PRIORITY_MIN).build()
        }
        val lead = card.lead
        val single = card.rows.size == 1
        val builder = NotificationCompat.Builder(context, ActivityChannel)
            .setSmallIcon(R.drawable.ic_notice)
            .setContentTitle(card.summary(text))
            .setContentText(state.progress ?: if (single) line(card, 0, withTitle = false) else lead.title)
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (single) listOfNotNull(line(card, 0, withTitle = false), state.progress).joinTo(SpannableStringBuilder(), "\n") else lines(card)))
            .setContentIntent(open(lead.environmentId, lead.threadId))
            .setDeleteIntent(hide())
            .setGroup(OngoingGroup).setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setRequestPromotedOngoing(true)
            .setShortCriticalText(card.chip(text))
            .addAction(0, if (lead.phase == Phase.Approval) text.getString(R.string.app_review) else if (lead.phase == Phase.Input) text.getString(R.string.app_answer) else text.getString(R.string.app_open), open(lead.environmentId, lead.threadId))
            .addAction(0, text.getString(R.string.app_hide), hide())
        val since = lead.since
        if (single && since != null && !lead.phase.needsUser) builder.setWhen(since).setShowWhen(true).setUsesChronometer(true) else builder.setShowWhen(false)
        return builder.build()
    }

    private fun lines(card: ActivityCard) = SpannableStringBuilder().apply {
        card.rows.indices.forEach { index ->
            if (index > 0) append('\n')
            append(line(card, index, withTitle = true))
        }
        val more = card.active - card.rows.count { !it.phase.finished }
        if (more > 0) append('\n').append(text.getQuantityString(R.plurals.app_and_more, more, more))
    }

    /** Color only where it means something: teal waits for the user, red failed. */
    private fun line(card: ActivityCard, index: Int, withTitle: Boolean): CharSequence {
        val row = card.rows[index]
        val word = if (withTitle) stateOf(row.phase, text) else stateIn(row.phase, row.project, text)
        val line = SpannableStringBuilder(word)
        val tint = if (row.phase.needsUser) Teal else if (row.phase == Phase.Failed) Rose else null
        if (tint != null) line.setSpan(ForegroundColorSpan(tint), 0, word.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (withTitle) line.append("  ").append(row.title)
        return line
    }

    private fun open(environmentId: String, threadId: String): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(Intent.ACTION_VIEW, threadLink(environmentId, threadId).toUri(), context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun hide(): PendingIntent =
        PendingIntent.getBroadcast(context, 0, Intent(AnswerReceiver.Hide, null, context, AnswerReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun answerIntent(answer: Answer, mutable: Boolean): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        // The address only makes each button's intent its own. Android tells them apart by it.
        Intent(AnswerReceiver.Act, "vitacode-answer:${answer.key.hashCode()}:${answer.key}".toUri(), context, AnswerReceiver::class.java).putExtra(AnswerReceiver.Extra, answer.encode()),
        PendingIntent.FLAG_UPDATE_CURRENT or if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE,
    )

    private fun tag(environmentId: String, threadId: String) = "$environmentId/$threadId"

    companion object {
        const val OngoingId = 2
        private const val OngoingGroup = "ongoing"
        private const val AlertId = 1
        private const val QuietChannel = "staying-connected"
        const val ReplyKey = "reply"

        /** A picture that takes longer comes too late to be news. */
        private const val PictureLateMs = 20_000L

        /** Names one post, so that only what still shows is replaced. */
        private const val Post = "dev.mako.vita.code.POST"

        /** What an alert tells of: the phase, the request, and when it was. */
        private const val Said = "dev.mako.vita.code.PHASE"
        private const val Asked = "dev.mako.vita.code.REQUEST"
        private const val At = "dev.mako.vita.code.AT"

        /** Marks what goes again by itself, after [PassingMs]. */
        private const val Passing = "dev.mako.vita.code.PASSING"
        private const val PassingMs = 4_000L
        private const val FinishedResult = "dev.mako.vita.code.FINISHED_RESULT"
        private val Teal = Color.rgb(0x12, 0x93, 0x98)
        private val Rose = Color.rgb(0xE0, 0x51, 0x47)
    }
}
