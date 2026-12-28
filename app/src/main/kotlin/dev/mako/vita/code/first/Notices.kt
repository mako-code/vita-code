package dev.mako.vita.code.first

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateFormat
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.R
import dev.mako.vita.code.settings.R as SettingsR
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.FaceTile
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.light.sceneRoom
import dev.mako.vita.code.ui.play.Feeling
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PetPicture
import dev.mako.vita.code.ui.sign.Face
import dev.mako.vita.code.ui.sign.Sign
import dev.mako.vita.code.ui.sign.signSeed
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WaveSet
import java.util.GregorianCalendar

/** What a notice looks like, and when there may be one. Android's own question comes only after a yes here, and neither comes back. */
@Composable
fun NoticesPage(light: FirstLight, replay: Boolean = false, onDone: () -> Unit) {
    val prefs = LocalGraph.current.prefs
    val context = LocalContext.current
    var needed by rememberSaveable { mutableStateOf(!replay || prefs[AlertPrefs.whenNeeded]) }
    var done by rememberSaveable { mutableStateOf(!replay || !prefs[AlertPrefs.onlyWhenNeeded]) }
    var night by rememberSaveable { mutableStateOf(replay && !prefs[AlertPrefs.quiet]) }
    fun allowed() = Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    val enabled = replay && prefs[AlertPrefs.alerts] && allowed()

    fun save(granted: Boolean) {
        // A dismissed permission dialog during replay keeps the stored choices, too.
        if (granted || !replay) {
            prefs[AlertPrefs.whenNeeded] = needed
            prefs[AlertPrefs.onlyWhenNeeded] = !done
            prefs[AlertPrefs.quiet] = !night
            prefs[AlertPrefs.alerts] = granted
        }
        onDone()
    }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { save(it) }
    fun turnOn() {
        if (allowed()) save(true) else ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun said(minute: Int) = DateFormat.getTimeFormat(context).format(GregorianCalendar(2026, 0, 1, minute / 60, minute % 60).time)
    SideEffect { light.calls = needed }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        // Leave at least one touch target above two buttons of up to two lines each.
        val short = maxHeight < sceneRoom + 48.dp + 100.dp + with(LocalDensity.current) { Vita.type.label.lineHeight.toDp() * 4 }
        val scroll = rememberScrollState()
        val scrolling = Modifier.softEnds(Vita.colors.ground, scroll).verticalScroll(scroll)
        Column(if (short) Modifier.fillMaxSize().then(scrolling) else Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(sceneRoom))
            val body = if (short) Modifier else Modifier.weight(1f).then(scrolling)
            Column(body.widthIn(max = 480.dp).fillMaxWidth().padding(bottom = 16.dp)) {
                Text(stringResource(R.string.first_notices), Vita.type.headline.copy(lineBreak = Phrases), Modifier.padding(horizontal = 24.dp).semantics { heading() })
                Example(Modifier.padding(horizontal = 12.dp))
                Rows(Modifier.padding(top = 20.dp), title = stringResource(R.string.first_notices_tell)) {
                    ToggleRow(stringResource(R.string.first_notices_needed), needed) { needed = it }
                    ToggleRow(stringResource(R.string.first_notices_done), done) { done = it }
                    ToggleRow(stringResource(R.string.first_notices_night), night, note = stringResource(R.string.first_notices_quiet, said(prefs[AlertPrefs.quietFrom]), said(prefs[AlertPrefs.quietUntil]))) { night = it }
                }
            }
            Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 24.dp).padding(top = 8.dp, bottom = 24.dp)) {
                Button(stringResource(if (enabled) SettingsR.string.settings_save else R.string.first_notices_on), Modifier.fillMaxWidth(), enabled = needed || done) { turnOn() }
                Button(stringResource(R.string.first_not_now), Modifier.fillMaxWidth().padding(top = 8.dp), Tone.Quiet, onClick = onDone)
            }
        }
    }
}

/** What stands in the shade when an agent asks. Somebody small sits on it already and sleeps. */
@Composable
private fun Example(modifier: Modifier) = Box(modifier.fillMaxWidth()) {
    Row(
        Modifier.padding(top = 47.dp).fillMaxWidth().background(Vita.colors.sheet, Shapes.card).padding(16.dp).semantics(mergeDescendants = true) { },
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        FaceTile(remember { Face.Wave(Sign(WaveSet.Lagoon, signSeed("Shop"))) }, 44.dp)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.first_ex_totals), Vita.type.row, maxLines = 2)
            Text(stringResource(R.string.first_ex_shop) + " · npm test", Vita.type.small, color = Vita.colors.muted, maxLines = 2)
        }
    }
    PetPicture(Pet.Hush, Modifier.align(Alignment.TopEnd).padding(end = 28.dp).size(116.dp, 56.dp).clearAndSetSemantics { }, Feeling.Sleep)
}
