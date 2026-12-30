package dev.mako.vita.code.system

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.mako.vita.code.MainActivity
import dev.mako.vita.code.R
import dev.mako.vita.code.composer.SpeakNow
import dev.mako.vita.code.data.Language

/**
 * Opens a new thread from Android's Quick Settings. Android has a locked phone unlocked first, since what stands in the
 * message box is nobody else's business.
 */
open class NewThreadTile : TileService() {
    protected open val label: Int get() = R.string.app_new_thread

    override fun onStartListening() {
        val tile = qsTile ?: return
        // It is a button and never on. Its name follows the language of the app.
        tile.state = Tile.STATE_INACTIVE
        tile.label = Language.resources.getString(label)
        tile.updateTile()
    }

    /** On a locked phone Android asks for the unlock itself before it starts the page. Asking here too loses the start. */
    override fun onClick() = begin()

    protected open fun begin() = open(Intent(Intent.ACTION_VIEW, Uri.parse("vitacode://new"), this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun open(page: Intent) {
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, page, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else @Suppress("DEPRECATION") startActivityAndCollapse(page)
    }
}

/** The same, and listens at once. What it hears goes into the message box, and the user sends it. */
class SpeakThreadTile : NewThreadTile() {
    override val label: Int get() = R.string.app_tile_speak

    override fun begin() {
        SpeakNow.ask()
        super.begin()
    }
}
