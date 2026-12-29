package dev.mako.vita.code.first

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.R
import dev.mako.vita.code.connect.AlertChannel
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.Keep
import dev.mako.vita.code.connect.PushOffer
import dev.mako.vita.code.connect.QuietHours
import dev.mako.vita.code.connect.StayConnected
import dev.mako.vita.code.connect.R as ConnectR
import dev.mako.vita.code.connect.openAppSettings
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.settings.R as SettingsR
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.light.sceneRoom
import dev.mako.vita.code.ui.play.Feeling
import dev.mako.vita.code.ui.play.PetPicture
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.theme.Vita

private enum class NoticeAccess { Ask, Blocked, Allowed }

private fun Context.noticeAccess(): NoticeAccess {
    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return NoticeAccess.Ask
    val manager = getSystemService(NotificationManager::class.java)
    if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(AlertChannel)?.importance == NotificationManager.IMPORTANCE_NONE) return NoticeAccess.Blocked
    return NoticeAccess.Allowed
}

/** Alert settings are the only step that requires Android consent. Keep a draft across recreation. */
private data class AlertChoices(
    val enabled: Boolean,
    val needed: Boolean,
    val done: Boolean,
    val main: Boolean,
    val picture: Boolean,
    val ongoing: Boolean,
    val quiet: Boolean,
    val from: Int,
    val until: Int,
    val keep: Keep,
    val push: Boolean,
) : java.io.Serializable {
    constructor(prefs: Prefs, replay: Boolean) : this(
        enabled = true, needed = !replay || prefs[AlertPrefs.whenNeeded], done = !replay || !prefs[AlertPrefs.onlyWhenNeeded],
        main = prefs[AlertPrefs.mainSession], picture = prefs[AlertPrefs.picture], ongoing = prefs[AlertPrefs.ongoing],
        quiet = !replay || prefs[AlertPrefs.quiet], from = prefs[AlertPrefs.quietFrom], until = prefs[AlertPrefs.quietUntil],
        keep = prefs[AlertPrefs.keep], push = prefs[AlertPrefs.push],
    )

    fun save(prefs: Prefs) {
        if (enabled) {
            prefs[AlertPrefs.whenNeeded] = needed
            prefs[AlertPrefs.onlyWhenNeeded] = !done
            prefs[AlertPrefs.mainSession] = main
            prefs[AlertPrefs.picture] = picture
            prefs[AlertPrefs.ongoing] = ongoing
            prefs[AlertPrefs.quiet] = quiet
            prefs[AlertPrefs.quietFrom] = from
            prefs[AlertPrefs.quietUntil] = until
            prefs[AlertPrefs.keep] = keep
            prefs[AlertPrefs.push] = push
        }
        prefs[AlertPrefs.alerts] = enabled
    }
}

/** What a notice looks like, and when there may be one. Android's own question comes only after a yes here. */
@Composable
fun NoticesPage(
    light: FirstLight, replay: Boolean = false, header: (@Composable () -> Unit)? = null, onDone: () -> Unit,
) {
    val prefs = LocalGraph.current.prefs
    val context = LocalContext.current
    val canDisable = replay && prefs[AlertPrefs.alerts]
    var choices by rememberSaveable { mutableStateOf(AlertChoices(prefs, replay)) }
    var access by remember(context) { mutableStateOf(context.noticeAccess()) }
    var asking by rememberSaveable { mutableStateOf(false) }
    var refused by rememberSaveable { mutableStateOf(false) }
    // Returning from Android settings updates the offer. Only an explicit choice saves the switches.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { access = context.noticeAccess() }
    val blocked = access == NoticeAccess.Blocked || (access == NoticeAccess.Ask && refused)
    val action = when {
        !choices.enabled -> SettingsR.string.settings_save
        blocked -> ConnectR.string.connect_open_android
        !choices.needed && !choices.done && !choices.ongoing -> R.string.first_notices_failures
        canDisable && access == NoticeAccess.Allowed -> SettingsR.string.settings_save
        else -> R.string.first_notices_on
    }

    fun save() {
        choices.save(prefs)
        onDone()
    }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (asking) {
            asking = false
            refused = !granted
            access = context.noticeAccess()
            if (granted && access == NoticeAccess.Allowed) save()
        }
    }
    fun applyChoices() {
        if (asking) return
        if (!choices.enabled) return save()
        if (blocked) {
            try {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            } catch (_: ActivityNotFoundException) {
                context.openAppSettings()
            }
            return
        }
        access = context.noticeAccess()
        when (access) {
            NoticeAccess.Allowed -> save()
            NoticeAccess.Ask -> {
                asking = true
                ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            NoticeAccess.Blocked -> Unit // The block changed since the page was shown.
        }
    }

    SideEffect { light.calls = choices.enabled && choices.needed }
    DisposableEffect(light) { onDispose { light.calls = false } }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        // Leave at least one touch target above two buttons of up to two lines each.
        val short = maxHeight < sceneRoom + (if (header != null) 96.dp else 48.dp) + 100.dp + with(LocalDensity.current) { Vita.type.label.lineHeight.toDp() * 4 }
        val scroll = rememberScrollState()
        val scrolling = Modifier.softEnds(Vita.colors.ground, scroll).verticalScroll(scroll)
        Column(if (short) Modifier.fillMaxSize().then(scrolling) else Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(sceneRoom))
            header?.let { Box(Modifier.widthIn(max = 480.dp).fillMaxWidth()) { it() } }
            val body = if (short) Modifier else Modifier.weight(1f).then(scrolling)
            Column(body.widthIn(max = 480.dp).fillMaxWidth().padding(bottom = 16.dp)) {
                Text(stringResource(R.string.first_notices), Vita.type.headline.copy(lineBreak = Phrases), Modifier.padding(horizontal = 24.dp).semantics { heading() })
                if (blocked && choices.enabled) Text(
                    stringResource(ConnectR.string.connect_held_back), Vita.type.small,
                    Modifier.padding(horizontal = 24.dp).padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.amber,
                )
                AlertControls(choices, canDisable) { choices = it }
            }
            Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 24.dp).padding(top = 8.dp, bottom = 24.dp)) {
                Button(stringResource(action), Modifier.fillMaxWidth(), enabled = !asking) { applyChoices() }
                Button(stringResource(R.string.first_not_now), Modifier.fillMaxWidth().padding(top = 8.dp), Tone.Quiet) {
                    asking = false
                    onDone()
                }
            }
        }
    }
}

@Composable
private fun AlertControls(choices: AlertChoices, canDisable: Boolean, change: (AlertChoices) -> Unit) {
    val graph = LocalGraph.current
    val offer = remember(graph) { PushOffer.of(graph) }
    val offered by offer.available.collectAsStateWithLifecycle()
    val without by offer.without.collectAsStateWithLifecycle()
    if (choices.enabled) AlertPreview(choices)
    Rows(Modifier.padding(top = 16.dp), title = stringResource(R.string.first_notices_tell)) {
        if (canDisable) ToggleRow(
            stringResource(ConnectR.string.connect_alerts), choices.enabled,
            note = stringResource(ConnectR.string.connect_alerts_about),
        ) { change(choices.copy(enabled = it)) }
        if (choices.enabled) {
            ToggleRow(stringResource(R.string.first_notices_needed), choices.needed) { change(choices.copy(needed = it)) }
            ToggleRow(
                stringResource(R.string.first_notices_done), choices.done,
                note = if (!choices.done) stringResource(ConnectR.string.connect_when_done_about) else null,
            ) { change(choices.copy(done = it)) }
            if (choices.done) ToggleRow(
                stringResource(ConnectR.string.connect_main_session), choices.main,
                note = stringResource(ConnectR.string.connect_main_session_about),
            ) { change(choices.copy(main = it)) }
            ToggleRow(
                stringResource(ConnectR.string.connect_ongoing), choices.ongoing, note = stringResource(ConnectR.string.connect_ongoing_about),
            ) { change(choices.copy(ongoing = it)) }
            if (choices.done) ToggleRow(
                stringResource(ConnectR.string.connect_picture), choices.picture, note = stringResource(ConnectR.string.connect_picture_about),
            ) { change(choices.copy(picture = it)) }
        }
    }
    if (!choices.enabled) return
    QuietHours(
        choices.quiet, choices.from, choices.until, Modifier.padding(top = 12.dp), onQuiet = { change(choices.copy(quiet = it)) },
        onTime = { starts, minute -> change(if (starts) choices.copy(from = minute) else choices.copy(until = minute)) },
    )
    Rows(Modifier.padding(top = 12.dp), title = stringResource(ConnectR.string.connect_stay_connected)) {
        if (offered) ToggleRow(
            stringResource(ConnectR.string.push_wake), choices.push, note = stringResource(ConnectR.string.push_wake_about),
        ) { change(choices.copy(push = it)) }
        StayConnected(choices.keep, enabled = !(offered && choices.push && without.isEmpty())) { change(choices.copy(keep = it)) }
    }
}

@Composable
private fun AlertPreview(choices: AlertChoices) {
    val pet by LocalGraph.current.prefs.state(PlayPrefs.pet)
    val title = when {
        choices.needed -> R.string.first_notice_approval
        choices.done -> R.string.first_notice_ready
        choices.ongoing -> ConnectR.string.connect_ongoing_about
        else -> R.string.app_says_failed
    }
    Box(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clearAndSetSemantics { }) {
        Row(
            Modifier.padding(top = if (pet != null) 47.dp else 16.dp).fillMaxWidth().background(Vita.colors.sheet, Shapes.card).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (choices.done && !choices.needed) Icons.Check else Icons.Bell, size = 26.dp, color = Vita.light.body)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.first_welcome) + " · " + stringResource(SettingsR.string.settings_sample_title), Vita.type.row)
                Text(stringResource(title), Vita.type.small, color = Vita.colors.muted)
            }
        }
        pet?.let { PetPicture(it, Modifier.align(Alignment.TopEnd).padding(end = 28.dp).size(116.dp, 56.dp), Feeling.Sleep) }
    }
}
