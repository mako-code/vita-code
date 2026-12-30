package dev.mako.vita.code.settings

import dev.mako.vita.protocol.RepositoryIdentity
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The command line a computer signs in to a code host with. With [overrides] it can use another account for an owner or a repository. */
internal class LoginTool(val command: String, val login: String, val overrides: Boolean)

/** Hosts whose accounts can be chosen, by kind. */
internal val LoginTools = mapOf(
    "github" to LoginTool("gh", "gh auth login", overrides = true),
    "tanstack-source" to LoginTool("src", "src auth login --web", overrides = false),
)

internal class BrokenLogin(val account: String, val error: String?)

/** The accounts a computer is signed in with at one address. */
internal class LoginHost(
    val host: String,
    /** The one the command line uses by itself. */
    val active: String? = null,
    val usable: List<String> = emptyList(),
    val broken: List<BrokenLogin> = emptyList(),
    /** A variable with a token on the computer. It wins over everything chosen here. */
    val variable: String? = null,
)

internal enum class RuleKind(val key: String) { Owner("owners"), Repository("repositories") }

internal data class LoginRule(val kind: RuleKind, val name: String, val account: String)

/** What is chosen for one address, beside what can be. */
internal class HostChoice(val login: LoginHost, val saved: JsonObject, val rules: List<LoginRule>, val candidates: List<Pair<RuleKind, String>>, overrides: Boolean) {
    val enabled: Boolean = saved["enabled"].bool() ?: true
    private val account = saved["account"].str()

    /** The chosen account is not signed in any more, so the active one is used. */
    val stale: Boolean = account != null && account !in login.usable
    val pinned: String? = account.takeIf { !stale }

    /** With a single account there is nothing to choose, but a rule from before can still be removed. */
    val showsRules: Boolean = overrides && (login.usable.size > 1 || rules.isNotEmpty())
}

private val Nothing = JsonObject(emptyMap())
private val Alphabetical = String.CASE_INSENSITIVE_ORDER.then(naturalOrder<String>())

/** The choices saved for [kind], by address. The server reads addresses in lower case, so they are here, too. */
internal fun savedHosts(settings: JsonObject, kind: String): JsonObject =
    JsonObject(settings["sourceControlHosts"].obj()?.get(kind).obj()?.get("hosts").obj().orEmpty().mapKeys { it.key.trim().lowercase() })

private fun JsonObject.rules(kind: RuleKind): Map<String, String> =
    this[kind.key].obj().orEmpty().mapNotNull { (name, account) -> account.str()?.let { name.trim().lowercase() to it } }.toMap()

/** Older servers don't report any accounts, and then there are none here. */
internal fun loginHosts(auth: JsonObject?): List<LoginHost> =
    auth?.get("accounts").arr().orEmpty().mapNotNull { it.obj() }.filter { it["host"].str() != null && it["account"].str() != null }
        .groupBy { it["host"].str()!!.lowercase() }.map { (host, all) ->
            val stored = all.filter { it["environmentVariable"].str() == null }
            val (usable, broken) = stored.partition { it["authenticated"].bool() == true }
            LoginHost(
                host, (usable.find { it["active"].bool() == true } ?: usable.firstOrNull())?.get("account").str(),
                usable.map { it["account"].str()!! }.distinct(), broken.map { BrokenLogin(it["account"].str()!!, it["error"].str()) },
                all.firstNotNullOfOrNull { it["environmentVariable"].str() },
            )
        }

/** How the projects at [host] write their owners and repositories. Rules are kept in lower case. */
private fun spellings(kind: String, host: String, projects: Collection<RepositoryIdentity?>): Map<RuleKind, Map<String, String>> {
    val names = RuleKind.entries.associateWith { HashMap<String, String>() }
    fun add(rule: RuleKind, name: String) {
        // Two checkouts can differ in case alone. Which one comes first must not matter.
        names.getValue(rule).merge(name.lowercase(), name) { one, other -> minOf(one, other) }
    }
    projects.forEach { identity ->
        val owner = identity?.owner?.trim()?.ifEmpty { null } ?: return@forEach
        val name = identity.name?.trim()?.ifEmpty { null } ?: return@forEach
        val at = identity.canonicalKey.substringBefore('/').trim().lowercase().ifEmpty { kind }
        if (identity.provider != kind || at != host) return@forEach
        add(RuleKind.Owner, owner)
        add(RuleKind.Repository, "$owner/$name")
    }
    return names
}

/** Every address of a code host. One nobody is signed in to stays while it has rules, so that they can be removed. */
internal fun hostChoices(kind: String, overrides: Boolean, hosts: JsonObject, auth: JsonObject?, projects: Collection<RepositoryIdentity?>): List<HostChoice> {
    val found = loginHosts(auth)
    val left = hosts.filter { (host, choice) ->
        // Keep the switch reachable even when the last account on a disabled host signs out.
        found.none { it.host == host } && (choice.obj()?.get("enabled").bool() == false ||
            RuleKind.entries.any { choice.obj()?.rules(it).orEmpty().isNotEmpty() })
    }
    return (found + left.keys.map { LoginHost(it) }).map { login ->
        val saved = hosts[login.host].obj() ?: Nothing
        val names = spellings(kind, login.host, if (overrides) projects else emptyList())
        HostChoice(
            login, saved,
            RuleKind.entries.flatMap { rule -> saved.rules(rule).toSortedMap(Alphabetical).map { (name, account) -> LoginRule(rule, names.getValue(rule)[name] ?: name, account) } },
            RuleKind.entries.flatMap { rule -> (names.getValue(rule) - saved.rules(rule).keys).values.sortedWith(Alphabetical).map { rule to it } },
            overrides,
        )
    }
}

/** Show the current effective account before asking the user to override it. */
internal fun HostChoice.accountFor(kind: RuleKind, name: String): String? {
    val key = name.trim().lowercase()
    val repo = if (kind == RuleKind.Repository) saved.rules(kind)[key] else null
    val owner = saved.rules(RuleKind.Owner)[key.substringBefore('/')]
    return listOfNotNull(repo, owner, pinned, login.active).firstOrNull { it in login.usable }
}

internal fun JsonObject.withEnabled(on: Boolean) = JsonObject(this + ("enabled" to JsonPrimitive(on)))

/** Null goes back to the account the command line uses by itself. */
internal fun JsonObject.withAccount(account: String?) = JsonObject(if (account == null) this - "account" else this + ("account" to JsonPrimitive(account)))

/** Null removes the rule. */
internal fun JsonObject.withRule(kind: RuleKind, name: String, account: String?): JsonObject {
    val key = name.trim().lowercase()
    val next = if (account == null) rules(kind) - key else rules(kind) + (key to account)
    return JsonObject(this + (kind.key to JsonObject(next.mapValues { JsonPrimitive(it.value) })))
}

/** All choices after [change] of the one for [host]. A choice that says nothing any more is left out. */
internal fun nextHosts(hosts: JsonObject, host: String, change: (JsonObject) -> JsonObject): JsonObject {
    val next = change(hosts[host].obj() ?: Nothing).filterNot { (key, value) -> RuleKind.entries.any { it.key == key } && value.obj().isNullOrEmpty() }
    val enabled = next["enabled"].bool() ?: true
    if (enabled && (next - "enabled").isEmpty()) return JsonObject(hosts - host)
    return JsonObject(hosts + (host to JsonObject(next + ("enabled" to JsonPrimitive(enabled)))))
}

/**
 * Changes the choice for one address as [how] says and returns all of them. A server replaces them as one, so they are read again
 * right before. Only they are sent: tokens and sign-ins of the same host stay as they are.
 */
internal suspend fun changeHost(call: suspend (String, JsonObject) -> JsonElement?, kind: String, host: String, how: (JsonObject) -> JsonObject): JsonObject {
    val settings = call("server.getConfig", Nothing).obj()?.get("settings").obj() ?: throw IllegalStateException()
    val now = savedHosts(settings, kind)
    val next = nextHosts(now, host, how)
    if (next != now) call("server.updateSettings", change("patch", change("sourceControlHosts", change(kind, change("hosts", next)))))
    return next
}
