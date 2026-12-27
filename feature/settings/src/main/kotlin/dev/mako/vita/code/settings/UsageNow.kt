package dev.mako.vita.code.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Environments
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.protocol.LimitSource
import dev.mako.vita.protocol.collectLimitAccounts
import dev.mako.vita.protocol.collectLimitPools
import dev.mako.vita.protocol.collectQuotaSources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** What is left of the limit that ends first, in percent, as the Usage page chooses its subject. */
internal fun leastLeft(sources: List<LimitSource>, now: Long): Int? =
    (collectLimitPools(collectLimitAccounts(sources), now).flatMap { pool -> pool.shown.map { it.remainingPercent } } +
        collectQuotaSources(sources).flatMap { source -> source.accounts.flatMap { account -> account.windows.map { it.remainingPercent } } }).minOrNull()

/** What every computer has said last about its accounts. */
@OptIn(ExperimentalCoroutinesApi::class)
fun Environments.limitSources(): Flow<List<LimitSource>> = connections.filterNotNull().flatMapLatest { all ->
    if (all.isEmpty()) flowOf(emptyList()) else combine(all.map { one -> one.config.map { it?.limits }.distinctUntilChanged() }) { facts -> all.zip(facts) { connection, known -> LimitSource(connection.id, connection.saved.label, known) } }
}.distinctUntilChanged()

/** From what the computers have told last. A limit is given back at its time, so it is looked at again every minute. */
private fun Environments.leastLeft(): Flow<Int?> = limitSources().combine(flow { while (true) { emit(Unit); delay(60_000) } }) { sources, _ -> leastLeft(sources, System.currentTimeMillis()) }.distinctUntilChanged().flowOn(Dispatchers.Default)

@Composable
fun usageNow(): String? {
    val graph = LocalGraph.current
    val left by remember(graph) { graph.environments.leastLeft() }.collectAsStateWithLifecycle(null)
    val showUsed by graph.prefs.state(DevicePrefs.showUsageConsumed)
    return left?.let { stringResource(if (showUsed) R.string.settings_percent_used else R.string.settings_percent_left, percent((if (showUsed) 100 - it else it) / 100.0)) }
}
