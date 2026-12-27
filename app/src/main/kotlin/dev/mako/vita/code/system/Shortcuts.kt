package dev.mako.vita.code.system

import dev.mako.vita.code.data.Language
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import dev.mako.vita.code.MainActivity
import dev.mako.vita.code.R
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.links.threadLink
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

@Serializable
data class RecentThread(val environmentId: String, val threadId: String, val title: String = "")

private const val Shown = 3
val RecentThreads = pref("recentThreads", emptyList<RecentThread>())

fun remembered(recent: List<RecentThread>, opened: RecentThread): List<RecentThread> {
    val known = recent.find { it.environmentId == opened.environmentId && it.threadId == opened.threadId }
    val next = if (opened.title.isBlank() && known != null) known else opened
    return (listOf(next) + recent.filter { it !== known }).take(Shown)
}

/** Keeps the app icon's menu current: a new task, then the threads opened last under their present names. */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
suspend fun followShortcuts(context: Context, graph: Graph) {
    val manager = context.getSystemService(ShortcutManager::class.java) ?: return
    graph.environments.connections.filterNotNull().flatMapLatest { all ->
        val titles = if (all.isEmpty()) flowOf(emptyMap()) else combine(
            all.map { connection -> connection.shell.map { shell -> connection.id to shell }.distinctUntilChanged() },
        ) { shells -> shells.toMap() }
        combine(graph.prefs.flow(RecentThreads), titles) { recent, shells ->
            recent.filter { it.environmentId in shells }.map { it.copy(title = shells[it.environmentId]?.threads?.get(it.threadId)?.title ?: it.title) }
        }
    }.combine(Language.locales) { recent, locales -> recent to locales }.distinctUntilChanged().debounce(1_000).collect { (recent, _) ->
        val text = Language.resources
        val new = shortcut(context, "new-task", text.getString(R.string.app_new_thread), "vitacode://new", R.drawable.ic_shortcut_new, 0)
        val threads = recent.mapIndexed { index, thread ->
            val link = threadLink(thread.environmentId, thread.threadId)
            shortcut(context, shareTarget(thread.environmentId, thread.threadId), thread.title.ifBlank { text.getString(R.string.app_thread) }, link, R.drawable.ic_shortcut_thread, index + 1, setOf(ShareToThread))
        }
        // Android refuses updates that come too fast. The next change tries again.
        runCatching { manager.dynamicShortcuts = (listOf(new) + threads).take(manager.maxShortcutCountPerActivity) }
    }
}

/** Marks what `res/xml/share_targets.xml` offers in Android's share sheet. */
private const val ShareToThread = "dev.mako.vita.code.SHARE_TO_THREAD"

/**
 * The id of a thread among the shortcuts, and so as a target of the share sheet. These are the same ones as in the menu of
 * the app's icon: only the launcher and Android itself can read their names, and the app a share comes from never hears of any.
 */
internal fun shareTarget(environmentId: String, threadId: String): String = "thread:${threadLink(environmentId, threadId)}"

private fun shortcut(context: Context, id: String, label: String, link: String, icon: Int, rank: Int, categories: Set<String> = emptySet()): ShortcutInfo =
    ShortcutInfo.Builder(context, id).setShortLabel(label.take(40)).setLongLabel(label.take(80)).setIcon(Icon.createWithResource(context, icon)).setRank(rank).setCategories(categories)
        .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse(link), context, MainActivity::class.java)).build()
