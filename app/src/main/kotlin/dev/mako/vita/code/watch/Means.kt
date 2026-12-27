package dev.mako.vita.code.watch

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.PowerManager
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link

/** Ends the pause before the next attempt, which grows to minutes while nobody looks. A line that is up stays as it is. */
internal fun EnvironmentConnection.hurry() { if (link.value != Link.Online) rouse() }

/**
 * Whether something may be loaded now that nobody asked for: not on mobile data, not while data or power is saved, and
 * not when the battery is low, unless the phone is being charged.
 */
internal fun mayLoadUnasked(context: Context): Boolean {
    val network = context.getSystemService(ConnectivityManager::class.java)
    if (network.activeNetwork == null || network.isActiveNetworkMetered || network.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED) return false
    if (context.getSystemService(PowerManager::class.java).isPowerSaveMode) return false
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return true
    return battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 || !battery.getBooleanExtra(BatteryManager.EXTRA_BATTERY_LOW, false)
}
