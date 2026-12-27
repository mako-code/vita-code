package dev.mako.vita.code.ui.thread

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.TimeDial
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.protocol.IndefiniteSnooze
import dev.mako.vita.protocol.SnoozeSetting
import dev.mako.vita.protocol.snoozeChoices
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

private const val Quarter = 15 * 60_000L

/** Times in the phone's own 12 or 24 hour style. */
fun clockFormat(context: Context): (LocalTime) -> String {
    val locale = context.resources.configuration.locales[0]
    val format = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (DateFormat.is24HourFormat(context)) "Hm" else "hm"), locale)
    return { it.format(format) }
}

/** An hour from now on the next quarter, for a start that nobody has chosen. */
fun anHourOn(now: Long): Long = (now + 3_600_000 + Quarter - 1) / Quarter * Quarter

/**
 * Until when a thread sleeps: the computer's own times with one touch, and any other on the ruler. Somebody
 * who has switched those times off starts on the ruler, and "until you wake it" is a row below it.
 */
@Composable
fun SnoozePanel(settings: List<SnoozeSetting>, onPick: (Long) -> Unit) {
    val context = LocalContext.current
    val choices = remember(settings) { snoozeChoices(settings, ZonedDateTime.now(), clockFormat(context)) }
    val alone = choices.singleOrNull()
    val focus = LocalFocusManager.current
    var dialing by remember { mutableStateOf(false) }
    // The first evening or morning on offer says more than an hour from now.
    var quick by remember(choices) { mutableIntStateOf(if (alone != null) -1 else choices.indexOfFirst { it.setting is SnoozeSetting.At }.coerceAtLeast(0)) }
    val chosen = choices.getOrNull(quick)
    var at by remember(choices) { mutableLongStateOf(chosen?.pickedAt(System.currentTimeMillis())?.takeIf { it != IndefiniteSnooze } ?: anHourOn(System.currentTimeMillis())) }
    Column(Modifier.padding(bottom = 8.dp)) {
        TimeDial(at, Modifier.onFocusChanged { dialing = it.hasFocus }.padding(horizontal = 8.dp), idle = chosen?.label?.takeIf { chosen.until == IndefiniteSnooze }) { at = it; quick = -1 }
        if (alone != null) ValueRow(alone.label, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp), chosen = quick == 0) { quick = if (quick == 0) -1 else 0 }
        else Segments(choices.map { it.label }, quick, Modifier.padding(horizontal = 8.dp).padding(top = 12.dp, bottom = 8.dp)) { index ->
            quick = index
            choices[index].pickedAt(System.currentTimeMillis())?.takeIf { it != IndefiniteSnooze }?.let { at = it }
        }
        Button(stringResource(R.string.core_menu_snooze), Modifier.padding(horizontal = 8.dp).fillMaxWidth().heightIn(min = 54.dp)) {
            // Whoever still types is done with it, and what was typed counts. A field beneath the menu keeps its focus.
            if (dialing) focus.clearFocus(force = true)
            // An hour counts from now, however long the menu stood open.
            onPick(choices.getOrNull(quick)?.let { it.pickedAt(System.currentTimeMillis()) ?: 0 } ?: at)
        }
    }
}
