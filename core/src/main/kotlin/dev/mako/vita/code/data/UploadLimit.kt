package dev.mako.vita.code.data

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.Formatter
import dev.mako.vita.protocol.RouteKind
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.kind
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj

/** What every way to a machine carries. */
const val UsualFileBytes = 50L * 1024 * 1024

/** What a machine takes when nothing stands between it and the phone. */
const val DirectFileBytes = 2L * 1024 * 1024 * 1024

/** How large one file may be now. [direct] is false when a direct route would allow [DirectFileBytes]. */
data class UploadLimit(val bytes: Long, val direct: Boolean = true, val overConnect: Boolean = false)

/** A size in the user's language. The limits are round numbers in powers of two, and read as such: 50 MB, 2 GB. */
fun sizeText(bytes: Long): String {
    val mega = 1024L * 1024
    val round = when {
        bytes <= 0 || bytes % mega != 0L -> return Formatter.formatShortFileSize(Language.context, bytes)
        bytes % (mega * 1024) == 0L -> Measure(bytes / (mega * 1024), MeasureUnit.GIGABYTE)
        else -> Measure(bytes / mega, MeasureUnit.MEGABYTE)
    }
    return MeasureFormat.getInstance(Language.resources.configuration.locales[0], MeasureFormat.FormatWidth.SHORT).format(round)
}

/** Whether files go to the machine with no relay, tunnel or proxy between. The machine checks the same from its side. */
internal fun SavedRoute.isDirect(tailscalePeer: Boolean): Boolean = !isRelay && (kind != RouteKind.Public || tailscalePeer)

/**
 * The most a machine takes for one file, or null when it takes pictures only. One that has not answered yet gets
 * the benefit of the doubt. Only the connection's own settings name the larger limit, never the public descriptor.
 */
fun EnvironmentConnection.uploadLimit(): UploadLimit? {
    val known = descriptor.value ?: return UploadLimit(UsualFileBytes)
    if (!known.has("fileAttachments")) return null
    val files = config.value?.capabilities?.get("fileAttachments").obj() ?: known.capability("fileAttachments").obj()
    val offered = files?.get("maxUploadBytes").long() ?: UsualFileBytes
    val route = route.value ?: return UploadLimit(minOf(offered, UsualFileBytes))
    if (route.isDirect(files?.get("tailscalePeer").bool() == true)) return UploadLimit(minOf(offered, DirectFileBytes))
    // A machine that takes less than usual takes less on every route.
    val usual = minOf(offered, UsualFileBytes)
    return UploadLimit(usual, direct = usual < UsualFileBytes, overConnect = route.isRelay)
}
