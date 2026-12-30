package dev.mako.vita.code.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import dev.mako.vita.code.data.Carried
import dev.mako.vita.code.data.CarriedFile
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.confirm
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Prompts and settings into a file and out of one. The user picks where it lies, and it goes nowhere else. */
@Composable
internal fun CarryRows() {
    val prefs = LocalGraph.current.prefs
    val navigator = LocalNavigator.current
    val text = LocalResources.current
    val files = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(CarriedFile.Type)) { uri ->
        if (uri != null) scope.launch {
            val written = reached { files.openOutputStream(uri, "wt")!!.use { it.write(CarriedFile.write(prefs).toByteArray()) } }
            navigator.toast(text.getString(if (written != null) R.string.settings_carry_saved else R.string.settings_carry_save_failed))
        }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val file = reached { files.openInputStream(uri)!!.use(::readCarried) }
            if (file == null || file.empty) navigator.toast(text.getString(R.string.settings_carry_wrong))
            else navigator.confirm(
                text.getString(R.string.settings_carry_ask),
                text.getQuantityString(R.plurals.settings_carry_prompts, file.prompts.size, file.prompts.size) + " · " +
                    text.getQuantityString(R.plurals.settings_carry_settings, file.settings.size, file.settings.size) + "\n\n" + text.getString(R.string.settings_carry_ask_about),
                text.getString(R.string.settings_carry_yes), danger = false,
            ) {
                CarriedFile.take(prefs, file)
                navigator.toast(text.getString(R.string.settings_carry_loaded))
            }
        }
    }
    fun begin(open: () -> Unit) { if (runCatching(open).isFailure) navigator.toast(text.getString(R.string.settings_carry_no_files)) }
    OpenRow(stringResource(R.string.settings_carry_save), null, Modifier.spot(Spot.SaveSettings), note = stringResource(R.string.settings_carry_save_note)) { begin { save.launch(CarriedFile.Name) } }
    // Some places know a JSON file only as bytes or as text.
    OpenRow(stringResource(R.string.settings_carry_load), null, Modifier.spot(Spot.LoadSettings), note = stringResource(R.string.settings_carry_load_note)) {
        begin { load.launch(arrayOf(CarriedFile.Type, "text/*", "application/octet-stream")) }
    }
}

/** Null for a file that is too large to be one of these, or that is something else. */
internal fun readCarried(from: InputStream): Carried? {
    val bytes = from.readNBytes(CarriedFile.MaxBytes + 1)
    return if (bytes.size > CarriedFile.MaxBytes) null else CarriedFile.read(bytes.decodeToString())
}

/** Null when a place that holds files does not let the app reach one. */
private suspend fun <T> reached(work: () -> T): T? = withContext(Dispatchers.IO) {
    try { work() } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { null }
}
