package dev.mako.vita.code.data

import androidx.compose.runtime.Immutable
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject

enum class RowLine(val wire: String) { Top("top"), Middle("middle"), Bottom("bottom"), Hidden("hidden") }

enum class RowItem(val wire: String, val forms: List<String> = emptyList()) {
    Title("title", listOf("truncate", "wrap")),
    ProjectIcon("projectIcon"),
    ProjectName("projectName"),
    Environment("environment", listOf("wide", "compact")),
    Branch("branch", listOf("wide", "compact")),
    Terminals("terminals"),
    PullRequest("pullRequest"),
    Issues("issues"),
    Provider("agents"),
    Subagents("subagents"),
    Time("time"),
    Spacer("spacer"),
}

/** One item in a thread row. [key] tells several spacers apart. */
@Immutable
data class RowToken(val item: RowItem, val form: String?, val key: String)

/** Which facts a thread row shows, and on which of its lines. */
@Immutable
data class ThreadRowLayout(val lines: Map<RowLine, List<RowToken>>, val sameHeight: Boolean) {
    operator fun get(line: RowLine): List<RowToken> = lines[line].orEmpty()

    fun find(key: String): Pair<RowLine, Int>? = RowLine.entries.firstNotNullOfOrNull { line ->
        get(line).indexOfFirst { it.key == key }.takeIf { it >= 0 }?.let { line to it }
    }

    /** A hidden spacer is gone, and the title cannot be hidden. */
    fun move(key: String, to: RowLine, index: Int): ThreadRowLayout {
        val (line, at) = find(key) ?: return this
        val token = get(line)[at]
        if (token.item == RowItem.Title && to == RowLine.Hidden) return this
        val without = lines.mapValues { (_, tokens) -> tokens.filter { it.key != key } }
        if (token.item == RowItem.Spacer && to == RowLine.Hidden) return copy(lines = without)
        val target = without[to].orEmpty()
        val place = index.coerceIn(0, target.size)
        return copy(lines = without + (to to target.take(place) + token + target.drop(place)))
    }

    fun withForm(key: String, form: String): ThreadRowLayout = copy(
        lines = lines.mapValues { (_, tokens) -> tokens.map { if (it.key == key && form in it.item.forms) it.copy(form = form) else it } },
    )

    fun addSpacer(line: RowLine): ThreadRowLayout {
        val used = lines.values.flatten().map { it.key }.toSet()
        val key = generateSequence(0) { it + 1 }.map { "spacer-$it" }.first { it !in used }
        return copy(lines = lines + (line to get(line) + RowToken(RowItem.Spacer, null, key)))
    }

    val spacers: Int get() = lines.values.sumOf { tokens -> tokens.count { it.item == RowItem.Spacer } }

    /** The user's own layout, also when it is just like the default. Nothing stored is the standard one. */
    fun stored(): Map<String, List<String>> =
        RowLine.entries.associate { line -> line.wire to get(line).map { if (it.form == null) it.item.wire else "${it.item.wire}:${it.form}" } } +
            ("keep" to if (sameHeight) listOf("middle", "bottom") else emptyList())

    companion object {
        const val MaxSpacers = 6

        private val defaults = mapOf(
            "top" to listOf("projectIcon", "title:wrap", "time"),
            "middle" to emptyList(),
            "bottom" to listOf("projectName", "environment:wide", "branch:wide", "spacer", "pullRequest", "agents"),
            "hidden" to listOf("terminals", "subagents", "issues"),
            "keep" to listOf("middle", "bottom"),
        )

        val Default: ThreadRowLayout = resolve(emptyMap())

        /** Reads a stored layout, dropping what it does not know and placing what the layout never mentions. */
        fun resolve(stored: Map<String, List<String>>): ThreadRowLayout {
            val placed = HashSet<RowItem>()
            var spacers = 0
            val lines = RowLine.entries.associateWith { ArrayList<RowToken>() }
            fun place(line: RowLine, value: String, spacersToo: Boolean) {
                val item = RowItem.entries.find { it.wire == value.substringBefore(':') } ?: return
                if (item == RowItem.Spacer) {
                    if (spacersToo && line != RowLine.Hidden) lines.getValue(line) += RowToken(item, null, "spacer-${spacers++}")
                    return
                }
                if (!placed.add(item)) return
                val form = item.forms.find { it == value.substringAfter(':', "") } ?: item.forms.firstOrNull()
                val target = if (item == RowItem.Title && line == RowLine.Hidden) RowLine.Middle else line
                lines.getValue(target) += RowToken(item, form, item.wire)
            }
            val own = RowLine.entries.any { !stored[it.wire].isNullOrEmpty() }
            val source = if (own) stored else defaults
            RowLine.entries.forEach { line -> source[line.wire].orEmpty().forEach { place(line, it, spacersToo = true) } }
            RowLine.entries.forEach { line -> defaults[line.wire].orEmpty().forEach { place(line, it, spacersToo = false) } }
            return ThreadRowLayout(lines, source["keep"].orEmpty().any { it == "middle" || it == "bottom" })
        }

        /** The newest layout an agent set on any server after this device's own last change. */
        fun newestFromAgents(settings: Iterable<JsonObject>, localSetAt: String): Pair<Map<String, List<String>>, String>? = settings
            .mapNotNull { one ->
                val setAt = one["defaultSidebarRowLayoutSetAt"].str() ?: return@mapNotNull null
                val layout = one["defaultSidebarRowLayout"].obj() ?: return@mapNotNull null
                layout.mapValues { (_, items) -> items.arr().orEmpty().mapNotNull { it.str() } } to setAt
            }
            .filter { it.second > localSetAt }
            .maxByOrNull { it.second }
    }
}

/** Takes over a row layout that an agent set on any server, once, unless this device was changed later. */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun followAgentRowLayouts(environments: Environments, prefs: Prefs) {
    environments.connections.filterNotNull()
        .flatMapLatest { all ->
            if (all.isEmpty()) emptyFlow() else combine(all.map { connection -> connection.config.map { it.settings() }.distinctUntilChanged() }) { it.toList() }
        }
        .combine(prefs.flow(DevicePrefs.threadRowLayoutSetAt)) { settings, setAt -> ThreadRowLayout.newestFromAgents(settings, setAt) }
        .collect { newest ->
            if (newest == null) return@collect
            prefs[DevicePrefs.threadRowLayout] = newest.first
            prefs[DevicePrefs.threadRowLayoutSetAt] = newest.second
        }
}
