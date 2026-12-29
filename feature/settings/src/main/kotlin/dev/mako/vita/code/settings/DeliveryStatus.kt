package dev.mako.vita.code.settings

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.connect.AlertChannel
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.PushDelivery
import dev.mako.vita.code.connect.PushOffer
import dev.mako.vita.code.connect.RelayNow
import dev.mako.vita.code.connect.RelayTrouble
import dev.mako.vita.code.connect.isQuiet
import dev.mako.vita.code.connect.openAppSettings
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.kit.Fact
import dev.mako.vita.code.ui.kit.Facts
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import java.time.LocalTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import dev.mako.vita.code.connect.R as Words

/** What decides whether an alert reaches this phone, all in one place. */
internal data class Delivery(
    val alerts: Boolean, val allowed: Boolean, val push: Boolean = false, val relay: RelayNow? = null,
    /** The app has a relay and the phone can be woken. */
    val offered: Boolean = false,
    /** The computers that can't wake this phone. */
    val without: List<String> = emptyList(),
    val computers: Int = 1,
    val delivery: PushDelivery = PushDelivery.Waiting,
    val restricted: Boolean = false,
)

/** How far alerts come. The first thing in the way decides. */
internal enum class Reach(val words: Int) {
    Off(R.string.audit_delivery_off), Blocked(Words.string.connect_held_back), Trouble(R.string.audit_delivery_trouble),
    Partly(R.string.audit_delivery_partly), Pushed(R.string.audit_delivery_push), Connected(R.string.audit_delivery_connected),
    Waiting(R.string.audit_delivery_waiting), Restart(R.string.audit_delivery_restart), NoComputer(R.string.audit_hop_none),
    Failed(R.string.audit_delivery_failed), Away(R.string.audit_delivery_away), Restricted(R.string.audit_delivery_restricted),
}

internal val Delivery.reach: Reach
    get() = when {
        !alerts -> Reach.Off
        !allowed -> Reach.Blocked
        !push || relay == null -> when {
            computers == 0 -> Reach.NoComputer
            restricted -> Reach.Restricted
            else -> Reach.Connected
        }
        relay.trouble != null || !offered -> Reach.Trouble
        computers == 0 || delivery == PushDelivery.NoComputer -> Reach.NoComputer
        delivery == PushDelivery.Restart -> Reach.Restart
        delivery == PushDelivery.Failed -> Reach.Failed
        without.isNotEmpty() || delivery == PushDelivery.Partial -> Reach.Partly
        delivery == PushDelivery.Away -> Reach.Away
        delivery == PushDelivery.Waiting -> Reach.Waiting
        else -> Reach.Pushed
    }

/** The way of a push. */
internal enum class DeliveryHop { Computers, Relay, Phone }

/** What stops a push, where that is, and what helps. */
internal enum class Broken(val hop: DeliveryHop) {
    NoComputer(DeliveryHop.Computers), Without(DeliveryHop.Computers), Relay(DeliveryHop.Relay),
    AlertsOff(DeliveryHop.Phone), Blocked(DeliveryHop.Phone), NoGoogle(DeliveryHop.Phone), PushOff(DeliveryHop.Phone),
    Waiting(DeliveryHop.Phone), Restart(DeliveryHop.Phone), Failed(DeliveryHop.Phone), Partial(DeliveryHop.Computers),
}

/** The first hop that fails, on the way from the computers to this phone. */
internal val Delivery.broken: Broken?
    get() = when {
        computers == 0 || delivery == PushDelivery.NoComputer -> Broken.NoComputer
        // Whether a computer can push is only known while pushes are wanted.
        without.isNotEmpty() -> Broken.Without
        relay == null || (relay.trouble != null && relay.trouble != RelayTrouble.NoGoogle) -> Broken.Relay
        relay.trouble == RelayTrouble.NoGoogle || !offered -> Broken.NoGoogle
        !allowed -> Broken.Blocked
        !alerts -> Broken.AlertsOff
        !push -> Broken.PushOff
        delivery == PushDelivery.Restart -> Broken.Restart
        delivery == PushDelivery.Failed -> Broken.Failed
        delivery == PushDelivery.Waiting -> Broken.Waiting
        delivery == PushDelivery.Partial -> Broken.Partial
        else -> null
    }

/** Whether Android shows alerts of this app. */
internal fun alertsAllowed(context: Context): Boolean = context.getSystemService(NotificationManager::class.java).let {
    it.areNotificationsEnabled() && it.getNotificationChannel(AlertChannel)?.importance != NotificationManager.IMPORTANCE_NONE
}

@Composable
internal fun rememberDelivery(): Delivery {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val offer = remember(graph) { PushOffer.of(graph) }
    val alerts by graph.prefs.state(AlertPrefs.alerts)
    val push by graph.prefs.state(AlertPrefs.push)
    val relay by offer.relay.collectAsStateWithLifecycle()
    val offered by offer.available.collectAsStateWithLifecycle()
    val desk by offer.desk.collectAsStateWithLifecycle()
    val status = remember(desk) { desk?.delivery ?: flowOf(PushDelivery.Waiting) }
    val delivery by status.collectAsStateWithLifecycle(PushDelivery.Waiting)
    val without by offer.without.collectAsStateWithLifecycle()
    val computers by graph.environments.enabledIds.collectAsStateWithLifecycle(null)
    val manager = remember(context) { context.getSystemService(ActivityManager::class.java) }
    var allowed by remember { mutableStateOf(alertsAllowed(context)) }
    var restricted by remember { mutableStateOf(manager.isBackgroundRestricted) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        allowed = alertsAllowed(context)
        restricted = manager.isBackgroundRestricted
    }
    // Android can answer the permission request without restarting the screen.
    LaunchedEffect(alerts) { allowed = alertsAllowed(context) }
    val enabled = computers?.size
    return Delivery(alerts, allowed, push, relay, offered, without, enabled ?: 1, delivery, restricted && enabled != null)
}

@Composable
private fun quietNow(): Boolean? {
    val prefs = LocalGraph.current.prefs
    val on by prefs.state(AlertPrefs.quiet)
    val from by prefs.state(AlertPrefs.quietFrom)
    val until by prefs.state(AlertPrefs.quietUntil)
    var minute by remember { mutableIntStateOf(minuteOfDay()) }
    if (on) WhileSeen {
        while (true) {
            minute = minuteOfDay()
            delay(15_000)
        }
    }
    return if (on) isQuiet(minute, from, until) else null
}

private fun minuteOfDay() = LocalTime.now().let { it.hour * 60 + it.minute }

/** Whether alerts reach this phone and why not, with a way to see one. */
@Composable
internal fun DeliverySummary() {
    val context = LocalContext.current
    val now = rememberDelivery()
    val quiet = quietNow()
    var sent by remember { mutableStateOf<Boolean?>(null) }
    val relay = when {
        now.relay == null -> stringResource(Words.string.push_relay_none)
        !now.push || !now.alerts -> stringResource(R.string.settings_off)
        now.reach == Reach.Waiting -> stringResource(R.string.settings_link_connecting)
        now.reach == Reach.Pushed || now.reach == Reach.Away -> stringResource(R.string.audit_ready)
        else -> stringResource(R.string.audit_attention)
    }
    Column(Modifier.padding(bottom = 16.dp)) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 14.dp)) {
            Text(stringResource(R.string.audit_delivery), Vita.type.label, Modifier.semantics { heading() }, color = Vita.colors.muted)
            Text(
                stringResource(now.reach.words), Vita.type.body, Modifier.padding(top = 4.dp, bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                color = when (now.reach) {
                    Reach.Blocked, Reach.Trouble, Reach.Partly, Reach.Restart, Reach.Failed, Reach.Restricted -> Vita.colors.amber
                    else -> Vita.colors.ink
                },
            )
            Facts(
                listOf(
                    Fact(stringResource(if (now.allowed) R.string.audit_allowed else R.string.audit_blocked), stringResource(R.string.audit_delivery_android)),
                    Fact(relay, stringResource(R.string.audit_delivery_relay)),
                    Fact(stringResource(when (quiet) { null -> R.string.settings_off; true -> R.string.audit_quiet_now; false -> R.string.settings_on }), stringResource(Words.string.connect_quiet)),
                ),
            )
        }
        Rows {
            if (now.allowed) ValueRow(
                stringResource(R.string.audit_test),
                note = stringResource(when (sent) { null -> R.string.audit_test_about; true -> R.string.audit_test_sent; false -> R.string.audit_test_failed }),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            ) { sent = sendTest(context, silent = quiet == true) }
            else ValueRow(stringResource(Words.string.connect_open_android)) { openAlertSettings(context) }
            if (now.reach == Reach.Restart || now.reach == Reach.Restricted) ValueRow(stringResource(Words.string.connect_open_android)) { context.openAppSettings() }
        }
    }
}

private const val TestTag = "delivery-test"

/** Shows one alert as this phone would show it now. It goes to nobody else. */
internal fun sendTest(context: Context, silent: Boolean): Boolean {
    val manager = context.getSystemService(NotificationManager::class.java)
    // Android drops what is posted to a channel that is not there without a word.
    if (!alertsAllowed(context) || manager.getNotificationChannel(AlertChannel) == null) return false
    val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE) }
    val notice = Notification.Builder(context, AlertChannel).setSmallIcon(R.drawable.audit_notice)
        .setContentTitle(context.getString(R.string.audit_test_title)).setContentText(context.getString(R.string.audit_test_text))
        .setContentIntent(open).setAutoCancel(true)
    // Only the summary of a group makes a sound then, and this group has none.
    if (silent) notice.setGroup("silent").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
    return runCatching { manager.notify(TestTag, 1, notice.build()) }.isSuccess
}

internal fun openAlertSettings(context: Context) {
    context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
}

/** The way of a push from the computers to this phone. The first hop that fails says why and what helps. */
@Composable
internal fun PushWay(now: Delivery = rememberDelivery()) {
    val context = LocalContext.current
    val open = openSettings()
    val broken = now.broken
    Rows(Modifier.padding(bottom = 20.dp), stringResource(R.string.audit_hops)) {
        for (hop in DeliveryHop.entries) {
            val name = when (hop) {
                DeliveryHop.Computers -> stringResource(R.string.settings_group_machines)
                DeliveryHop.Relay -> stringResource(Words.string.push_relay)
                DeliveryHop.Phone -> stringResource(R.string.audit_hop_phone)
            }
            val stop = broken?.takeIf { it.hop == hop }
            val away = broken == null && hop == DeliveryHop.Computers && now.delivery == PushDelivery.Away
            val value = when {
                stop == Broken.Waiting -> R.string.settings_link_connecting
                stop != null -> R.string.audit_attention
                broken != null && hop > broken.hop -> R.string.audit_hop_waits
                else -> R.string.audit_ready
            }
            ValueRow(name, stringResource(value), note = if (away) stringResource(R.string.audit_delivery_away) else stop?.reason(now))
            when (stop) {
                Broken.NoComputer, Broken.Without, Broken.Partial -> ValueRow(stringResource(R.string.audit_open_computers)) { open(SettingsPages.Computers, null, null) }
                Broken.AlertsOff, Broken.PushOff -> ValueRow(stringResource(R.string.audit_open_notifications)) { open(SettingsPages.Notifications, null, null) }
                Broken.Blocked -> ValueRow(stringResource(Words.string.connect_open_android)) { openAlertSettings(context) }
                Broken.Restart -> ValueRow(stringResource(Words.string.connect_open_android)) { context.openAppSettings() }
                // The address and its password stand on this page, and nothing here brings Google to a phone.
                Broken.Relay, Broken.NoGoogle, Broken.Waiting, Broken.Failed, null -> Unit
            }
        }
    }
}

@Composable
private fun Broken.reason(now: Delivery): String = when (this) {
    Broken.NoComputer -> stringResource(R.string.audit_hop_none)
    Broken.Without -> stringResource(R.string.audit_hop_without, listed(now.without))
    Broken.Relay -> stringResource(R.string.audit_hop_relay)
    Broken.AlertsOff -> stringResource(R.string.audit_delivery_off)
    Broken.Blocked -> stringResource(Words.string.connect_held_back)
    Broken.NoGoogle -> stringResource(Words.string.push_relay_no_google)
    Broken.PushOff -> stringResource(R.string.audit_hop_push)
    Broken.Waiting -> stringResource(R.string.audit_delivery_waiting)
    Broken.Restart -> stringResource(R.string.audit_delivery_restart)
    Broken.Failed -> stringResource(R.string.audit_delivery_failed)
    Broken.Partial -> stringResource(R.string.audit_delivery_partly)
}
