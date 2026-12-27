package dev.mako.vita.code.widget

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.res.Resources
import android.os.Build
import androidx.collection.intSetOf
import androidx.glance.appwidget.GlanceAppWidgetManager
import dev.mako.vita.code.BuildConfig
import dev.mako.vita.code.R
import dev.mako.vita.code.connect.ActivityCard
import dev.mako.vita.code.connect.ActivityRow
import dev.mako.vita.code.connect.Phase
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.settings.UsageBrief
import dev.mako.vita.code.ui.sign.exampleWindow
import dev.mako.vita.code.ui.theme.WaveSet

/** What the launcher shows of the widgets before one is placed. Nothing in it is anybody's. */
internal object Examples {
    fun agents(context: Context, look: WidgetLook, text: Resources): AgentsNow.Busy {
        val now = System.currentTimeMillis()
        val px = (Sign.Size * context.resources.displayMetrics.density).toInt()
        fun line(title: Int, phase: Phase, minutes: Long, set: WaveSet): AgentLine {
            val signs = look.sides.map { exampleWindow(context, set, title, px, it.colors.dark) }
            return AgentLine(ActivityRow("", "", text.getString(title), "", phase, now - minutes * 61_000), null, Sign(signs.first(), signs.last()))
        }
        val lines = listOf(
            line(R.string.app_widget_example_1, Phase.Input, 3, WaveSet.Lagoon), line(R.string.app_widget_example_2, Phase.Running, 12, WaveSet.Coral), line(R.string.app_widget_example_3, Phase.Running, 4, WaveSet.Aurora),
        )
        return AgentsNow.Busy(ActivityCard(lines.map { it.row }, active = 3, attention = 1), lines)
    }

    fun usage(now: Long): UsageBrief {
        val day = 86_400_000L
        fun one(name: String, left: Int, days: Int) = UsageBrief.Account(name, now, listOf(UsageBrief.Limit("weekly", "Weekly", left, now + days * day, 10_080)))
        return UsageBrief(listOf(one("Claude", 46, 3), one("Codex", 82, 5)))
    }
}

/** What the last example was made of. */
private val Shown = pref("widgetExamples", "")

/**
 * Gives the launcher new examples when they would look or read differently, from Android 15 on. Older phones show the
 * layouts in the resources. Android allows few of these calls, so one that comes too soon is left for the next start.
 */
internal suspend fun showExamples(context: Context, prefs: Prefs, settings: List<Any>) {
    if (Build.VERSION.SDK_INT < 35) return
    val made = listOf(BuildConfig.VERSION_CODE, Language.resources.configuration.locales[0], settings).joinToString("|")
    if (prefs[Shown] == made) return
    val home = intSetOf(AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
    val manager = GlanceAppWidgetManager(context)
    val done = listOf(AgentsWidgetReceiver::class, UsageWidgetReceiver::class).map { manager.setWidgetPreviews(it, home) == GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS }
    if (done.all { it }) prefs[Shown] = made
}
