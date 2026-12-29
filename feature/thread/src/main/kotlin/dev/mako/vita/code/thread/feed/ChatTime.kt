package dev.mako.vita.code.thread

import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.theme.Vita
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

private const val Day = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH

private fun isToday(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate() == LocalDate.now()

/** Folded turns have room for either a date or a clock. */
internal fun shortTimeLabel(at: Long): String =
    DateUtils.formatDateTime(Language.context, at, if (isToday(at)) DateUtils.FORMAT_SHOW_TIME else Day)

/** Messages include the date on previous days. A tool keeps just the local clock beside its duration. */
internal fun timeLabel(at: Long, clockOnly: Boolean = false): String {
    val date = if (clockOnly || isToday(at)) 0 else Day
    return DateUtils.formatDateTime(Language.context, at, DateUtils.FORMAT_SHOW_TIME or date)
}

/** Cache only the visible rows. Streaming text and elapsed timers can change several times a second. */
@Composable
internal fun rememberChatTime(at: Long, clockOnly: Boolean = false): String? {
    if (at <= 0) return null
    return remember(at, LocalConfiguration.current, clockOnly) { timeLabel(at, clockOnly) }
}

@Composable
internal fun ChatTime(at: Long, modifier: Modifier = Modifier, clockOnly: Boolean = false) {
    val label = rememberChatTime(at, clockOnly) ?: return
    Text(label, Vita.type.small.copy(fontFeatureSettings = "tnum"), modifier, color = Vita.colors.faint, maxLines = if (clockOnly) 1 else 2)
}

/** Calls often start in the same minute. The menu has room for seconds and a full date. */
internal fun chatMenuHead(title: String, at: Long?): MenuHead {
    val detail = at?.takeIf { it > 0 }?.let {
        val context = Language.context
        val format = if (android.text.format.DateFormat.is24HourFormat(context)) "yMMMdHms" else "yMMMdhms"
        android.icu.text.DateFormat.getInstanceForSkeleton(format, context.resources.configuration.locales[0]).format(Date(it))
    }
    return if (title.isBlank()) MenuHead(detail ?: say(R.string.thread_files)) else MenuHead(title, detail)
}
