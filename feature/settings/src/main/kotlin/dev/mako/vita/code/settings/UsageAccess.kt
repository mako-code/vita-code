package dev.mako.vita.code.settings

import dev.mako.vita.code.data.UsageStore
import dev.mako.vita.code.data.attempt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.UsageSummary
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.providerName
import dev.mako.vita.protocol.str
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Only offer consent if we can say what granting it lets the computer read. */
internal fun usageReads(driver: String): Int? = when (driver) {
    "claudeAgent", "grok", "antigravity" -> R.string.settings_reads_history_key
    "opencode" -> R.string.settings_reads_opencode
    "cursor" -> R.string.settings_reads_cursor
    "codex", "pi", "muse", "githubCopilot" -> R.string.settings_reads_history
    else -> null
}

internal class UsageConsent(
    val provider: ServerProvider,
    val stored: JsonObject?,
    val reads: Int,
    val allowed: Boolean?,
) {
    val id get() = provider.instanceId
    val name get() = provider.displayName ?: providerName(provider.driver)

    fun matches(other: UsageConsent?): Boolean =
        other != null && id == other.id && provider.driver == other.provider.driver &&
            name == other.name && provider.auth == other.provider.auth && stored == other.stored
}

internal fun Machine.usageAccounts(): List<UsageConsent> {
    if (!ready || !may(Scope.ProvidersManage)) return emptyList()
    val instances = settings["providerInstances"].obj()
    val allowed = allowedDrivers()
    val policy = policy
    return config?.providers.orEmpty().mapNotNull { provider ->
        val id = provider.instanceId
        val reads = usageReads(provider.driver) ?: return@mapNotNull null
        if (!provider.enabled || allowed?.contains(provider.driver) == false ||
            policy?.locks("providerInstances.$id") == true
        ) return@mapNotNull null
        val stored = instances?.get(id).obj()
        if (stored != null && stored["driver"].str() != provider.driver) return@mapNotNull null
        val answer = when (stored?.get("usageAccess").str()) {
            "allowed" -> true
            "denied" -> false
            null -> null
            else -> return@mapNotNull null
        }
        UsageConsent(provider, stored, reads, answer)
    }
}

/** A scan can predate an account change, a policy update or the user's answer. */
internal fun Machine.openUsageRequests(summary: UsageSummary?): List<UsageConsent> {
    val requests = summary?.accessRequests?.takeIf { it.isNotEmpty() } ?: return emptyList()
    val accounts = usageAccounts().associateBy { it.id }
    return requests.mapNotNull { request ->
        val account = accounts[request.instanceId]
        account?.takeIf { it.allowed == null && it.provider.driver == request.driver }
    }.distinctBy { it.id }
}

/** Empty settings patch plus an instance mutation requires providers:manage on the server.
 * Recheck the target before each write, including later answers in a multi-computer batch. */
internal suspend fun SettingsScope.setUsageAccess(machine: Machine, account: UsageConsent, allow: Boolean): Boolean {
    val host = machine.connection
    val current = state.value.available.find { it.connection === host } ?: return false
    val live = current.copy(link = host.link.value, config = host.config.value, granted = host.scopes.value)
    if (!account.matches(current.usageAccounts().find { it.id == account.id }) ||
        !account.matches(live.usageAccounts().find { it.id == account.id })
    ) return false
    val stored = account.stored ?: change("driver", JsonPrimitive(account.provider.driver))
    val updated = JsonObject(stored + ("usageAccess" to JsonPrimitive(if (allow) "allowed" else "denied")))
    live.mutateProvider("upsert", account.id, updated)
    return true
}

@Composable
internal fun UsageAccessRow(machine: Machine, account: UsageConsent) {
    val graph = LocalGraph.current
    val scope = remember(graph) { SettingsScope.of(graph) }
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val work = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val reads = stringResource(account.reads)
    SwitchRow(account.name, account.allowed ?: return, reads, enabled = !busy) { allow ->
        navigator.confirm(
            resources.getString(if (allow) R.string.settings_usage_access_allow else R.string.settings_usage_access_deny, account.name),
            reads + "\n\n" + resources.getString(R.string.settings_usage_access_detail, machine.label),
            resources.getString(if (allow) R.string.settings_allow else R.string.settings_deny),
            danger = false,
        ) {
            busy = true
            problem = null
            work.launch {
                val result = attempt { scope.setUsageAccess(machine, account, allow) }
                when {
                    result.isFailure -> problem = resources.getString(R.string.settings_access_failed)
                    result.getOrNull() != true -> problem = resources.getString(R.string.settings_models_changed)
                    else -> UsageStore.of(graph).invalidateUsage(machine.id)
                }
                busy = false
            }
        }
    }
    Problem(problem)
}
