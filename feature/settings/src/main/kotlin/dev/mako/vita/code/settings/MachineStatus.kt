package dev.mako.vita.code.settings

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.theme.Vita

fun Machine.statusText(resources: Resources): String = when (link) {
    Link.Online -> resources.getString(R.string.settings_link_online)
    Link.Off -> resources.getString(R.string.settings_link_off)
    Link.Connecting -> resources.getString(R.string.settings_link_connecting)
    is Link.Retrying -> resources.getString(R.string.settings_link_retrying)
    is Link.Blocked -> link.reason
}

@Composable
fun Machine.statusColor(): Color = when (link) {
    Link.Online -> Vita.colors.mint
    Link.Off, Link.Connecting, is Link.Retrying -> Vita.colors.faint
    is Link.Blocked -> Vita.colors.rose
}
