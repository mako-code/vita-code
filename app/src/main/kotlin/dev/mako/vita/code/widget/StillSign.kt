package dev.mako.vita.code.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.driver
import dev.mako.vita.code.ui.sign.KeptPicture
import dev.mako.vita.code.ui.sign.TileShow
import dev.mako.vita.code.ui.sign.keptPicture
import dev.mako.vita.code.ui.sign.tile
import dev.mako.vita.protocol.threadKey

internal val Context.night: Boolean get() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

/** The tile of a thread for a light and for a dark home screen. */
internal class Sign(val day: Bitmap, val night: Bitmap) {
    companion object {
        /** In dp. */
        const val Size = 28
    }
}

/** The tile of a thread outside of the app, [size] dp wide. Null where the lists show none either. */
internal fun Graph.stillSign(context: Context, environmentId: String, threadId: String, size: Int, dark: Boolean, kept: KeptPicture? = null): Bitmap? {
    if (tiles.look.show == TileShow.Nothing) return null
    val connection = environments.find(environmentId) ?: return null
    val shell = connection.shell.value
    val thread = shell.threads[threadId] ?: return null
    val project = shell.projects[thread.projectId]?.tile(environmentId)
    return tiles.still(context, project, threadKey(environmentId, threadId), connection.driver(thread), (size * context.resources.displayMetrics.density).toInt(), dark, kept)
}

/** The same for a widget, with the picture of the project where this phone has it. */
internal suspend fun Graph.widgetSign(context: Context, environmentId: String, threadId: String, look: WidgetLook): Sign? {
    val shell = environments.find(environmentId)?.shell?.value ?: return null
    val kept = shell.projects[shell.threads[threadId]?.projectId]?.tile(environmentId)?.let { keptPicture(it) }
    fun still(dark: Boolean) = stillSign(context, environmentId, threadId, Sign.Size, dark, kept)
    val day = still(look.day.colors.dark) ?: return null
    return Sign(day, if (look.sides.size == 1) day else still(look.night.colors.dark) ?: day)
}
