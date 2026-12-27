package dev.mako.vita.code.thread

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.PowerManager
import coil3.SingletonImageLoader
import coil3.request.Options
import dev.mako.vita.code.data.Graph
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.await
import dev.mako.vita.protocol.isTiny
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Whether something may be loaded now that nobody asked for: not on mobile data, not while data or power is saved, and
 * not when the battery is low, unless the phone is being charged.
 */
fun mayLoadUnasked(context: Context): Boolean {
    val network = context.getSystemService(ConnectivityManager::class.java)
    if (network.activeNetwork == null || network.isActiveNetworkMetered || network.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED) return false
    if (context.getSystemService(PowerManager::class.java).isPowerSaveMode) return false
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return true
    return battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 || !battery.getBooleanExtra(BatteryManager.EXTRA_BATTERY_LOW, false)
}

private const val MostToLoad = 6L * 1024 * 1024

/** Counts bytes even for a failed or chunked transfer. One reader at a time. */
internal class PreviewBudget(bytes: Long = MostToLoad) {
    var remaining = bytes
        private set

    fun spend(bytes: Int) {
        remaining = (remaining - bytes).coerceAtLeast(0)
    }
}

/** The same bounded download serves notification art and the open conversation. No signed URL is saved. */
internal suspend fun <T> loadPreview(
    graph: Graph,
    copy: PictureCopy,
    budget: PreviewBudget = PreviewBudget(),
    use: (File) -> T,
): T? {
    if (!copy.current() || budget.remaining == 0L) return null
    val limit = minOf(MostToLoad, budget.remaining)
    val url = try {
        graph.assets.url(copy.target.asset ?: return null)
    } catch (error: RpcException) {
        throw if (error.saysGone) PictureGone() else IOException(error)
    }
    if (!copy.current()) return null
    if (url.size?.isTiny() == true) throw PictureGone()
    val whole = File.createTempFile("alert", null, graph.context.cacheDir)
    try {
        graph.environments.http.newCall(Request.Builder().url(url.url).build()).await().use { response ->
            if (response.code == 404 || response.code == 410) throw PictureGone()
            if (!response.isSuccessful) throw IOException("${response.code}")
            if (response.body.contentLength() > limit) throw IOException("Too large")
            withContext(Dispatchers.IO) {
                whole.outputStream().use { out ->
                    val input = response.body.byteStream()
                    val buffer = ByteArray(32 * 1024)
                    var all = 0L
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - all + 1).toInt())
                        if (count < 0) break
                        budget.spend(count)
                        all += count
                        if (all > limit) throw IOException("Too large")
                        out.write(buffer, 0, count)
                    }
                }
            }
        }
        CopyFetcher(copy, Options(graph.context), SingletonImageLoader.get(graph.context), graph).keep(whole)
        return if (copy.current()) use(whole) else null
    } finally {
        whole.delete()
    }
}
