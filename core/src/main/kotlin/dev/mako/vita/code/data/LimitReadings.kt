package dev.mako.vita.code.data

import android.util.AtomicFile
import dev.mako.vita.protocol.LimitAccount
import dev.mako.vita.protocol.LimitMember
import dev.mako.vita.protocol.LimitReading
import dev.mako.vita.protocol.LimitSource
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.collectLimitAccounts
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What this phone has seen of every limit in its present window. Providers only say what is left now, so the
 * line on the usage page is made of what was said before. Kept on this phone, under names that tell nobody
 * whose limits they are.
 */
class LimitReadings internal constructor(file: File) {
    private val file = AtomicFile(file)
    private val _all = MutableStateFlow<Map<String, List<LimitReading>>>(emptyMap())
    val all: StateFlow<Map<String, List<LimitReading>>> = _all.asStateFlow()

    internal fun note(accounts: List<LimitAccount>, now: Long) = _all.update { before ->
        val next = HashMap(before)
        for (account in accounts) for (window in account.limits.windows) {
            val resets = window.resetMillis ?: continue
            val at = account.limits.checkedMillis.takeIf { it in 1..now } ?: continue
            if (resets <= now) continue
            val key = key(account, window.id)
            val known = next[key].orEmpty()
            val last = known.lastOrNull()
            // The same value again says nothing new for a while.
            if (last != null && (at <= last.at || (last.usedPercent == window.usedPercent && abs(last.resetsAt - resets) < SameReset && at - last.at < Again))) continue
            next[key] = (known.filter { it.resetsAt > now } + LimitReading(at, window.usedPercent, resets)).takeLast(Most)
        }
        next.entries.removeIf { (_, readings) -> readings.all { it.resetsAt <= now } }
        if (next == before) before else next
    }

    fun of(member: LimitMember): List<LimitReading> = _all.value[key(member.account, member.window.id)].orEmpty()

    internal fun load() {
        val saved = runCatching { WireJson.decodeFromString<Map<String, List<List<Double>>>>(String(file.keptBytes())) }.getOrNull() ?: return
        _all.update { seen -> saved.mapValues { (_, rows) -> rows.filter { it.size == 3 }.map { (at, used, resets) -> LimitReading(at.toLong(), used, resets.toLong()) } } + seen }
    }

    internal fun save(readings: Map<String, List<LimitReading>>) {
        val text = WireJson.encodeToString(readings.mapValues { (_, rows) -> rows.map { listOf(it.at.toDouble(), it.usedPercent, it.resetsAt.toDouble()) } })
        file.keep(text.toByteArray())
    }

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    internal fun follow(environments: Environments, scope: CoroutineScope) {
        scope.launch(Dispatchers.Default) {
            withContext(Dispatchers.IO) { load() }
            val known = _all.value
            launch(Dispatchers.IO) { _all.since(known).debounce(2_000).collect(::save) }
            environments.connections.filterNotNull().flatMapLatest { all -> limits(all) }.conflate().collect { note(collectLimitAccounts(it), System.currentTimeMillis()) }
        }
    }

    private fun limits(all: List<EnvironmentConnection>): Flow<List<LimitSource>> = if (all.isEmpty()) flowOf(emptyList()) else combine(
        all.map { connection ->
            // A busy computer sends its configuration often, and most of it is about other things.
            connection.config.map { it?.limits }.distinctUntilChanged()
                .map { LimitSource(connection.id, connection.saved.label, it) }
        },
    ) { it.toList() }

    private companion object {
        const val SameReset = 10 * 60_000L
        const val Again = 30 * 60_000L
        const val Most = 600

        fun key(account: LimitAccount, window: String): String {
            val who = "${account.driver}:${account.email?.trim()?.lowercase() ?: account.key}:$window"
            return MessageDigest.getInstance("SHA-256").digest(who.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
        }
    }
}
