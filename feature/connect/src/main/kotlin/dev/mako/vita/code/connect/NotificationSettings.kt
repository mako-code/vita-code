package dev.mako.vita.code.connect

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.icu.text.ListFormatter
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Page
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.ClockDial
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.LinkTarget
import java.time.LocalTime
import java.util.GregorianCalendar
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/** Questions and failures. Before version 0.25 it had finished tasks as well. */
const val AlertChannel = "agent-alerts"
const val FinishedChannel = "agent-finished"
const val ActivityChannel = "agent-activity"

/** Whether Android lets any alert through. Somebody can have switched off only one kind of them. */
fun NotificationManager.lets(): Boolean =
    areNotificationsEnabled() && listOf(AlertChannel, FinishedChannel).any { getNotificationChannel(it)?.importance != NotificationManager.IMPORTANCE_NONE }

/** What Android lets this app post, read again each time the screen comes back. */
private class Allowance(context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    val alerts = manager.lets()
    val live = Build.VERSION.SDK_INT >= 36 && manager.canPostPromotedNotifications()
}

/** The rows of this page, for a search that leads to one of them. */
enum class NoticeRow(val title: Int) {
    Alerts(R.string.connect_alerts),
    Needed(R.string.connect_when_needed),
    Done(R.string.connect_when_done),
    Main(R.string.connect_main_session),
    Picture(R.string.connect_picture),
    Live(if (Build.VERSION.SDK_INT >= 36) R.string.connect_live_update else R.string.connect_ongoing),
    Quiet(R.string.connect_quiet),
    Sounds(R.string.connect_sounds),
    Stay(R.string.connect_stay_connected),
}

/** What keeps a relay from being used. */
enum class RelayTrouble { NoAddress, NotHttps, Unreachable, NotARelay, TooOld, NotReady, NoPassword, WrongPassword, NoGoogle }

/** The relay the user has, with what keeps it from being used, if anything does. */
data class RelayNow(val address: String, val password: String = "", val trouble: RelayTrouble? = null) {
    /** Without the password, wherever this is written. */
    override fun toString() = "RelayNow($address, $trouble)"
}

/** A configured relay alone is no promise that a computer can wake this phone. */
enum class PushDelivery { Waiting, Restart, Failed, NoComputer, Away, Partial, Ready }

/** Where a relay is entered and removed. */
interface RelayDesk {
    val delivery: Flow<PushDelivery> get() = flowOf(PushDelivery.Waiting)

    /** Checks the relay at the address in [text] with its [password] and uses it from then on, or says why not. */
    suspend fun use(text: String, password: String = ""): RelayTrouble?

    suspend fun remove()
}

/** Pushes as this page shows them. The app fills it in, since only it knows whether it can be woken. */
class PushOffer {
    /** False where the phone can't take part, or has no relay it could use. There is no switch then. */
    val available = MutableStateFlow(false)

    /** Null without one. */
    val relay = MutableStateFlow<RelayNow?>(null)

    /** Null until it is known whether there is a relay, and where there can be none, as in the examples. */
    val desk = MutableStateFlow<RelayDesk?>(null)

    /** By when this phone's old name counts for nothing, as long as Google has not deleted it although it was asked to. */
    val nameGoes = MutableStateFlow<Long?>(null)

    /** The password a link has brought. It waits here for the page, since a page is written down with its address. */
    private var brought: LinkTarget.Relay? = null

    fun bring(relay: LinkTarget.Relay) { brought = relay }

    /** What was brought for [address], once. */
    fun takeBrought(address: String?): String? = brought?.takeIf { it.address == address }?.password.also { brought = null }

    /** The computers that can't wake this phone, by name, as long as pushes are on. */
    val without = MutableStateFlow(emptyList<String>())

    /** Those of them that this phone reaches only without encryption where it is now. T3 Connect or Tailscale would bring their pushes. */
    val open = MutableStateFlow(emptyList<String>())

    companion object {
        fun of(graph: Graph): PushOffer = graph.kept(PushOffer::class.java, ::PushOffer)
    }
}

/**
 * Alerts come from this phone's own connection to each computer. A push only says that there is
 * something to ask for. Without pushes the phone has to stay connected to hear of it, and the
 * ongoing notification needs the connection in any case, for as long as an agent works.
 *
 * What alerts can do stands there while they are off as well, since it is the reason to turn them on. [mark]
 * marks a row for the search, and [more] stands between what alerts do and how the phone hears of them. [relay] is the
 * row that leads to the relay for pushes. [aimed] scrolls the [list] to the part of the page a search has found.
 */
@Composable
fun NotificationSettings(onBack: (() -> Unit)? = LocalNavigator.current::back, mark: @Composable (NoticeRow) -> Modifier = { Modifier }, relay: (@Composable () -> Unit)? = null,
    list: LazyListState = rememberLazyListState(), aimed: @Composable (LazyListScope.() -> Unit) -> LazyListScope.() -> Unit = { it }, more: (@Composable () -> Unit)? = null) {
    val graph = LocalGraph.current
    val prefs = graph.prefs
    val offer = remember(graph) { PushOffer.of(graph) }
    val offered by offer.available.collectAsStateWithLifecycle()
    val desk by offer.desk.collectAsStateWithLifecycle()
    val without by offer.without.collectAsStateWithLifecycle()
    val open by offer.open.collectAsStateWithLifecycle()
    val push by prefs.state(AlertPrefs.push)
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    var allowed by remember { mutableStateOf(Allowance(context)) }
    var refused by remember { mutableStateOf(false) }
    val wanted by prefs.state(AlertPrefs.alerts)
    val needed by prefs.state(AlertPrefs.whenNeeded)
    val onlyNeeded by prefs.state(AlertPrefs.onlyWhenNeeded)
    val mainSession by prefs.state(AlertPrefs.mainSession)
    val picture by prefs.state(AlertPrefs.picture)
    val ongoing by prefs.state(AlertPrefs.ongoing)
    val keep by prefs.state(AlertPrefs.keep)
    val on = wanted && allowed.alerts
    // Who is woken by every computer has nothing to choose here.
    val stays = on && !(offered && push && without.isEmpty())
    val text = LocalResources.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = Allowance(context) }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = Allowance(context)
        prefs[AlertPrefs.alerts] = granted
        // Android stops asking after a second no. Only its own settings can change that.
        refused = !granted && context.activity()?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == false
    }

    fun turnOn() {
        val granted = Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        when {
            !granted -> ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            allowed.alerts -> prefs[AlertPrefs.alerts] = true
            else -> {
                prefs[AlertPrefs.alerts] = true
                context.openAlertSettings()
            }
        }
    }

    Page(text.getString(R.string.connect_notifications), onBack, state = list, content = aimed {
        item(key = "alerts") {
            Rows {
                ToggleRow(text.getString(R.string.connect_alerts), on, mark(NoticeRow.Alerts), note = text.getString(R.string.connect_alerts_about)) { if (it) turnOn() else prefs[AlertPrefs.alerts] = false }
                AnimatedVisibility(refused || (wanted && !allowed.alerts)) {
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(text.getString(R.string.connect_held_back), Vita.type.small, color = Vita.colors.amber)
                        Button(text.getString(R.string.connect_open_android), tone = Tone.Quiet) { context.openAlertSettings() }
                    }
                }
                ToggleRow(text.getString(R.string.connect_when_needed), needed, mark(NoticeRow.Needed), on, text.getString(R.string.connect_when_needed_about)) { prefs[AlertPrefs.whenNeeded] = it }
                ToggleRow(text.getString(R.string.connect_when_done), !onlyNeeded, mark(NoticeRow.Done), on, text.getString(R.string.connect_when_done_about)) { prefs[AlertPrefs.onlyWhenNeeded] = !it }
                ToggleRow(text.getString(R.string.connect_main_session), mainSession, mark(NoticeRow.Main), on && !onlyNeeded, text.getString(R.string.connect_main_session_about)) { prefs[AlertPrefs.mainSession] = it }
                ToggleRow(text.getString(R.string.connect_picture), picture, mark(NoticeRow.Picture), on && !onlyNeeded, text.getString(R.string.connect_picture_about)) { prefs[AlertPrefs.picture] = it }
                ToggleRow(text.getString(NoticeRow.Live.title), ongoing, mark(NoticeRow.Live), on, text.getString(R.string.connect_ongoing_about)) { prefs[AlertPrefs.ongoing] = it }
                AnimatedVisibility(on && Build.VERSION.SDK_INT >= 36 && ongoing && !allowed.live) {
                    Column {
                        Text(text.getString(R.string.connect_live_off), Vita.type.small, Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp), color = Vita.colors.muted)
                        Button(text.getString(R.string.connect_allow_live), Modifier.padding(start = 20.dp, bottom = 8.dp), tone = Tone.Quiet) {
                            if (!context.openLiveSettings()) navigator.toast(text.getString(R.string.connect_live_where))
                        }
                    }
                }
            }
        }
        item(key = "quiet") { QuietHours(Modifier.padding(top = 12.dp), mark(NoticeRow.Quiet), on) }
        item(key = "sounds") {
            Rows(Modifier.padding(top = 12.dp).then(mark(NoticeRow.Sounds)), text.getString(R.string.connect_sounds)) {
                ValueRow(text.getString(R.string.connect_sound_needed), enabled = on, note = text.getString(R.string.connect_sound_about)) { context.openChannel(AlertChannel) }
                ValueRow(text.getString(R.string.connect_sound_done), enabled = on && !onlyNeeded) { context.openChannel(FinishedChannel) }
            }
        }
        if (more != null) item(key = "more") { more() }
        fun pushes() {
            if (offered || (relay != null && desk != null)) item(key = "push") {
                Rows(Modifier.padding(top = 12.dp), text.getString(R.string.push_wake).takeIf { !offered }) {
                    if (offered) ToggleRow(text.getString(R.string.push_wake), push, Modifier, on, text.getString(R.string.push_wake_about)) { prefs[AlertPrefs.push] = it }
                    // What the user can do something about comes first.
                    for ((names, sentence) in listOf(open to R.string.push_without_open, without - open.toSet() to R.string.push_without)) AnimatedVisibility(on && push && names.isNotEmpty()) {
                        Text(text.getString(sentence, ListFormatter.getInstance().format(names)), Vita.type.small, Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp), color = Vita.colors.amber)
                    }
                    if (desk != null) relay?.invoke()
                }
            }
        }
        // Without a relay this is what everybody uses. With one it is for the computers that can't wake this phone.
        if (offered) pushes()
        item(key = "stay") {
            Rows(Modifier.padding(top = 12.dp).then(mark(NoticeRow.Stay)), text.getString(R.string.connect_stay_connected)) {
                StayConnected(keep, enabled = stays) { prefs[AlertPrefs.keep] = it }
            }
        }
        if (!offered) pushes()
    })
}

@Composable
fun StayConnected(keep: Keep, enabled: Boolean, change: (Keep) -> Unit) {
    val choices = listOf(
        Keep.WhileWorking to (R.string.connect_while_working to R.string.connect_while_working_long),
        Keep.Always to (R.string.connect_always to R.string.connect_always_long),
    )
    choices.forEach { (one, words) ->
        ValueRow(
            stringResource(words.first), null, Modifier.semantics { role = Role.RadioButton }, enabled,
            chosen = enabled && one == keep, note = stringResource(words.second),
        ) { change(one) }
    }
}

/** From when until when alerts are silent. A touch on one of the two times opens its ruler right below it. */
@Composable
internal fun QuietHours(modifier: Modifier = Modifier, mark: Modifier = Modifier, enabled: Boolean = true) {
    val prefs = LocalGraph.current.prefs
    val quiet by prefs.state(AlertPrefs.quiet)
    val from by prefs.state(AlertPrefs.quietFrom)
    val until by prefs.state(AlertPrefs.quietUntil)
    QuietHours(quiet, from, until, modifier, mark, enabled,
        onQuiet = { prefs[AlertPrefs.quiet] = it },
        onTime = { begins, time -> prefs[if (begins) AlertPrefs.quietFrom else AlertPrefs.quietUntil] = time },
    )
}

/** Setup holds a draft until Android grants notification access and the user saves. */
@Composable
fun QuietHours(
    quiet: Boolean, from: Int, until: Int, modifier: Modifier = Modifier,
    mark: Modifier = Modifier, enabled: Boolean = true,
    onQuiet: (Boolean) -> Unit, onTime: (begins: Boolean, minutes: Int) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val context = LocalContext.current
    fun time(minute: Int) = LocalTime.of(minute / 60, minute % 60)
    fun said(minute: Int) = DateFormat.getTimeFormat(context).format(GregorianCalendar(2026, 0, 1, minute / 60, minute % 60).time)
    Rows(modifier) {
        ToggleRow(stringResource(R.string.connect_quiet), quiet, mark, enabled, stringResource(R.string.connect_quiet_about)) { onQuiet(it); open = null }
        AnimatedVisibility(quiet && enabled) {
            CardRows {
                for (begins in listOf(true, false)) {
                    val minute = if (begins) from else until
                    ValueRow(stringResource(if (begins) R.string.connect_quiet_from else R.string.connect_quiet_to), said(minute)) { open = if (open == begins) null else begins }
                    AnimatedVisibility(open == begins) {
                        ClockDial(time(minute), Modifier.padding(top = 4.dp, bottom = 14.dp)) { onTime(begins, it.hour * 60 + it.minute) }
                    }
                }
            }
        }
    }
}

private fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

private fun Context.openAlertSettings() {
    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
}

private fun Context.openChannel(channel: String) {
    startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, channel))
}

private fun Context.openLiveSettings(): Boolean = Build.VERSION.SDK_INT >= 36 && runCatching {
    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).setData(Uri.fromParts("package", packageName, null)))
}.isSuccess
