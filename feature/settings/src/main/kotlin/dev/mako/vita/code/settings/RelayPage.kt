package dev.mako.vita.code.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.PushOffer
import dev.mako.vita.code.connect.RelayTrouble
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.AppScheme
import dev.mako.vita.protocol.readRelay
import dev.mako.vita.protocol.relayAddress
import dev.mako.vita.protocol.relayLink
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.mako.vita.code.connect.R as Words

private val RelayTrouble.words: Int
    get() = when (this) {
        RelayTrouble.NoAddress -> Words.string.push_relay_no_address
        RelayTrouble.NotHttps -> Words.string.push_relay_not_https
        RelayTrouble.Unreachable -> Words.string.push_relay_unreachable
        RelayTrouble.NotARelay -> Words.string.push_relay_not_a_relay
        RelayTrouble.TooOld -> Words.string.push_relay_too_old
        RelayTrouble.NotReady -> Words.string.push_relay_not_ready
        RelayTrouble.NoPassword -> Words.string.push_relay_no_password
        RelayTrouble.WrongPassword -> Words.string.push_relay_wrong_password
        RelayTrouble.NoGoogle -> Words.string.push_relay_no_google
    }

/** The row among the notifications that leads to [RelayPage]. */
@Composable
internal fun RelayRow(onOpen: (Rect?) -> Unit) {
    val graph = LocalGraph.current
    val now by remember(graph) { PushOffer.of(graph).relay }.collectAsStateWithLifecycle()
    val relay = now
    OpenRow(
        stringResource(Words.string.push_relay), relay?.address?.substringAfter("://") ?: stringResource(Words.string.push_relay_none), Modifier.spot(Spot.Relay),
        note = if (relay != null) relay.trouble?.let { stringResource(it.words) } else stringResource(Words.string.push_relay_about),
        onOpen = onOpen,
    )
}

/**
 * Where the user enters the relay their pushes go through. [filled] is what a link or a code brought. It only stands in
 * the field, and nobody asks that address before the user has pressed the button.
 */
@Composable
internal fun RelayPage(
    filled: String?, onBack: (() -> Unit)?,
    camera: @Composable (Boolean, Modifier, () -> Unit, (String) -> Unit) -> Unit = { reading, at, failed, read -> QrCamera(reading, at, failed, read) },
) {
    val graph = LocalGraph.current
    val offer = remember(graph) { PushOffer.of(graph) }
    val desk by offer.desk.collectAsStateWithLifecycle()
    val relay by offer.relay.collectAsStateWithLifecycle()
    val nameGoes by offer.nameGoes.collectAsStateWithLifecycle()
    val alerts by graph.prefs.state(AlertPrefs.alerts)
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    // Null while the field shows the relay that is in use.
    var typed by rememberSaveable { mutableStateOf(filled?.let { relayAddress(it).orEmpty() }) }
    // Never written down with the page.
    var secret by remember { mutableStateOf(offer.takeBrought(filled)) }
    var trouble by remember { mutableStateOf<RelayTrouble?>(null) }
    var busy by remember { mutableStateOf(false) }
    var scans by remember { mutableStateOf(false) }
    var blocked by rememberSaveable { mutableStateOf(false) }
    val text = typed ?: relay?.address.orEmpty()
    val sameAddress = relay != null && relayAddress(text) == relay?.address
    val password = secret ?: relay?.password.takeIf { sameAddress }.orEmpty()
    val same = sameAddress && password == relay?.password
    val wrong = trouble ?: relay?.trouble.takeIf { same }
    val activity = LocalActivity.current
    fun granted() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
        scans = yes
        blocked = !yes && activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) != true
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (blocked && granted()) { blocked = false; scans = true }
    }

    /** Takes an address, or a whole link with the password in it. */
    fun take(read: String): Boolean {
        val found = readRelay(read) ?: return false
        typed = found.address
        secret = found.password
        trouble = null
        return true
    }

    fun use() {
        val asked = desk ?: return
        if (busy) return
        busy = true
        trouble = null
        scans = false
        scope.launch {
            trouble = asked.use(text, password)
            busy = false
            if (trouble == null) { typed = null; secret = null }
            if (trouble == null) Haptics.commit(view) else Haptics.reject(view)
        }
    }

    SettingPage(stringResource(Words.string.push_relay), onBack) {
        if (relay != null) item(key = "way") { PushWay() }
        item(key = "relay") {
            Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(Words.string.push_relay_intro), Vita.type.small, color = Vita.colors.muted)
                Text(stringResource(Words.string.push_relay_privacy), Vita.type.small, color = Vita.colors.muted)
                nameGoes?.let { Text(stringResource(Words.string.push_relay_name_goes, day(it)), Vita.type.small, color = Vita.colors.amber) }
                TextBox(
                    text, { if (!it.startsWith("$AppScheme:") || !take(it)) typed = it; trouble = null }, stringResource(Words.string.push_relay_field), Modifier.padding(top = 8.dp),
                    keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done), onDone = { use() },
                )
                SecretBox(password, stringResource(Words.string.push_relay_password), secret = true) { secret = it; trouble = null }
                val says = if (wrong != null) stringResource(wrong.words) else if (same) stringResource(if (alerts) Words.string.push_relay_in_use else Words.string.push_relay_alerts_off) else null
                if (says != null && !busy) Text(says, Vita.type.small, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = if (wrong != null) Vita.colors.rose else Vita.colors.muted)
                relay?.takeIf { !same && !busy && text.isNotBlank() && !sameAddress }?.let { Text(stringResource(Words.string.push_relay_replaces, it.address.substringAfter("://")), Vita.type.small, color = Vita.colors.muted) }
                if (blocked) Text(stringResource(R.string.settings_pair_camera_blocked), Vita.type.small, color = Vita.colors.amber)
                if (!same || wrong != null || busy) Button(stringResource(if (busy) Words.string.push_relay_checking else Words.string.push_relay_use), Modifier.fillMaxWidth(), enabled = desk != null && !busy && text.isNotBlank()) { use() }
                if (relay == null) {
                    if (scans) Box(Modifier.fillMaxWidth().height(280.dp).clip(Shapes.cut).background(Vita.colors.raised)) {
                        var rejected by remember { mutableStateOf(false) }
                        camera(!rejected, Modifier.matchParentSize(), { scans = false }) { read ->
                            if (take(read)) { scans = false; Haptics.commit(view) }
                            else { rejected = true; Haptics.reject(view) }
                        }
                        if (rejected) {
                            LaunchedEffect(Unit) { delay(600); rejected = false }
                            Text(
                                stringResource(Words.string.connect_wrong_code), Vita.type.small,
                                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Vita.colors.raised).padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                                color = Vita.colors.rose,
                            )
                        }
                    } else Button(stringResource(if (blocked) R.string.settings_open_settings else Words.string.push_relay_scan), Modifier.fillMaxWidth(), Tone.Quiet, enabled = !busy) {
                        when {
                            granted() -> scans = true
                            blocked -> context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                            else -> ask.launch(Manifest.permission.CAMERA)
                        }
                    }
                }
            }
        }
        relay?.let { now ->
            item(key = "set") {
                Rows(Modifier.padding(top = 20.dp)) {
                    if (now.trouble == null) Unfolding(stringResource(Words.string.push_relay_share), null, null) { Shared(relayLink(now.address, now.password)) }
                    AskRow(stringResource(Words.string.push_relay_remove), stringResource(Words.string.push_relay_remove_ask), stringResource(Words.string.push_relay_remove), detail = stringResource(Words.string.push_relay_remove_about)) {
                        typed = null
                        secret = null
                        trouble = null
                        scope.launch { desk?.remove() }
                    }
                }
            }
        }
    }
}

@Composable
private fun Shared(link: String) = Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
    val context = LocalContext.current
    Text(stringResource(Words.string.push_relay_share_about), Vita.type.small, Modifier.fillMaxWidth(), color = Vita.colors.muted)
    QrCode(link, stringResource(Words.string.push_relay_code))
    Button(stringResource(Words.string.push_relay_send), Modifier.fillMaxWidth(), Tone.Quiet) { context.send(link) }
}

/** The day after which it is so everywhere in the words around it. */
@Composable
private fun day(time: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMMM"), locale))
}

private fun Context.send(text: String) {
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
}
