package dev.mako.vita.code.settings

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import dev.mako.vita.code.ui.LocalNavigator

/** The tiles the app has for Quick Settings, by the class of each. They live in the app and not here. */
internal enum class TaskTile(val service: String, val spot: Spot) {
    New("dev.mako.vita.code.system.NewThreadTile", Spot.NewThreadTile),
    Speak("dev.mako.vita.code.system.SpeakThreadTile", Spot.SpeakThreadTile),
}

/** Puts a tile among Android's quick settings, where few would look for one. Android asks before it does. */
@Composable
internal fun TileRows() {
    if (Build.VERSION.SDK_INT < 33) return
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val text = LocalResources.current
    for (tile in TaskTile.entries) OpenRow(stringResource(tile.spot.title), null, Modifier.spot(tile.spot), note = stringResource(tile.spot.note)) {
        addTile(context, tile) { said -> navigator.toast(text.getString(said)) }
    }
}

@RequiresApi(33)
private fun addTile(context: Context, tile: TaskTile, say: (Int) -> Unit) {
    val name = ComponentName(context, tile.service)
    val asked = runCatching {
        val service = context.packageManager.getServiceInfo(name, 0)
        context.getSystemService(StatusBarManager::class.java).requestAddTileService(name, service.loadLabel(context.packageManager), Icon.createWithResource(context, service.iconResource), context.mainExecutor) { result ->
            when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> say(R.string.settings_tile_added)
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> say(R.string.settings_tile_there)
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> Unit
                else -> say(R.string.settings_tile_by_hand)
            }
        }
    }
    if (asked.isFailure) say(R.string.settings_tile_by_hand)
}
