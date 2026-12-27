package dev.mako.vita.protocol

/**
 * An account the usage page can be about: a subscription, or a sign-in without one. What agents write down is kept by
 * folder and not by account, so accounts that work out of one folder have their use only together ([sharesWith]).
 */
data class UsageAccount(
    val key: String,
    val driver: String,
    val name: String,
    val limits: LimitAccount?,
    val folders: Set<String> = emptySet(),
    /** The sign-ins that spend it: computer and id. */
    val logins: Set<Pair<String, String>> = emptySet(),
    /** Keys of the others whose use cannot be told from this one's. */
    val sharesWith: Set<String> = emptySet(),
)

/** One part of all that was used, with the accounts it belongs to. More than one when nobody can tell them apart. */
data class UsageOwner(val key: String, val driver: String, val accounts: List<UsageAccount>, val folders: Set<String>)

private class Login(val environmentId: String, val provider: ServerProvider, val accounts: Set<String>)

/** The folder an account keeps everything in, when its computer says so. */
private val ServerProvider.home: String? get() = continuation?.substringAfter(":home:", "")?.ifEmpty { null }

private fun String.holds(path: String) = path.startsWith(this) && (path.length == length || path[length] == '/' || path[length] == '\\')

/** Every account with limits or with something used, each once, and which folders of [book] are its own. */
fun usageAccounts(sources: List<LimitSource>, book: UsageBook): List<UsageAccount> {
    val spent = collectSpent(sources)
    val logins = sources.flatMap { source ->
        source.facts?.providers.orEmpty().filter { it.enabled }.map { login ->
            // Behind a hub any of its accounts may have answered.
            val hubs = login.auth.endpoint?.let { endpoint -> source.facts!!.hubs.filter { it.origin == endpoint } }.orEmpty()
            val behind = hubs.flatMap { spent.by[Spender(source.environmentId, it.id, hub = true)].orEmpty() }.filter { key -> spent.accounts.any { it.key == key && it.driver == login.driver } }
            Login(source.environmentId, login, behind.toSet().ifEmpty { spent.by[Spender(source.environmentId, login.instanceId)] ?: setOf("${source.environmentId}:${login.instanceId}") })
        }
    }
    val owned = HashMap<String, MutableSet<String>>()
    val strays = ArrayList<UsageAccount>()
    for (folder in book.folders.values) {
        val near = logins.filter { login -> usageAgentOf(login.provider.driver) == folder.agent && folder.places.any { it.first == login.environmentId } }
        val inside = near.filter { login -> folder.places.any { (environment, path) -> environment == login.environmentId && login.provider.home?.holds(path) == true } }
        val whose = inside.ifEmpty { near.filter { it.provider.home == null }.ifEmpty { near.takeIf { it.size == 1 }.orEmpty() } }.flatMap { it.accounts }
        whose.forEach { owned.getOrPut(it, ::HashSet) += folder.key }
        // Its account is gone or turned off, and what was used stays used.
        if (whose.isEmpty() && book.entries.any { it.folder == folder.key }) {
            // A computer that has not answered yet can't say whose folder it is, so its own name stands for that.
            val silent = sources.find { source -> source.facts == null && folder.places.any { it.first == source.environmentId } }
            strays += UsageAccount(listOfNotNull("used", folder.agent.wire, silent?.environmentId).joinToString(":"), driverOf(folder.agent), silent?.label.orEmpty(), null, setOf(folder.key))
        }
    }
    val used = book.entries.mapTo(HashSet()) { it.folder }
    val spenders = logins.flatMap { login -> login.accounts.map { it to (login.environmentId to login.provider.instanceId) } }.groupBy({ it.first }, { it.second })
    val known = spent.accounts.map { UsageAccount(it.key, it.driver, "", it, owned[it.key].orEmpty(), spenders[it.key].orEmpty().toSet()) }
    val keys = known.mapTo(HashSet()) { it.key }
    val others = logins.filter { login -> login.accounts.none { it in keys } }.mapNotNull { login ->
        val key = login.accounts.single()
        val folders = owned[key].orEmpty()
        if (folders.none { it in used }) return@mapNotNull null
        UsageAccount(key, login.provider.driver, login.provider.displayName.orEmpty(), null, folders, setOf(login.environmentId to login.provider.instanceId)) to login.provider
    }
    val gone = strays.groupBy { it.key }.values.map { same -> same.first().copy(folders = same.flatMapTo(HashSet()) { it.folders }) }
    val all = known + others.map { it.first } + gone
    val emails = known.associate { it.key to it.limits?.email } + others.associate { (account, login) -> account.key to login.auth.email }
    val order = compareBy<UsageAccount> { usageAgentOf(it.driver)?.ordinal ?: UsageAgent.entries.size }
    return named(all, emails).map { one -> one.copy(sharesWith = all.filter { it.key != one.key && it.folders.any { folder -> folder in one.folders } }.mapTo(HashSet()) { it.key }) }.sortedWith(order)
}

private fun driverOf(agent: UsageAgent) = if (agent == UsageAgent.Claude) "claudeAgent" else agent.wire

/** The shortest names that tell the accounts apart: the agent's, then the user's own, then who is signed in. */
private fun named(accounts: List<UsageAccount>, emails: Map<String, String?>): List<UsageAccount> {
    fun own(account: UsageAccount) = (account.limits?.displayName ?: account.name).trim().takeIf { it.isNotEmpty() && !it.equals(providerName(account.driver), ignoreCase = true) }
    val byAgent = accounts.groupBy { it.driver }
    val first = accounts.map { account ->
        val agent = providerName(account.driver)
        if (account.key.startsWith("used:") && account.name.isNotEmpty()) "$agent · ${account.name}" else own(account) ?: if (byAgent.getValue(account.driver).size == 1) agent else emails[account.key]?.substringBefore('@')?.ifEmpty { null }?.let { "$agent · $it" } ?: agent
    }
    return accounts.mapIndexed { index, account ->
        val same = first.indices.filter { first[it] == first[index] }
        val agent = providerName(account.driver)
        val email = emails[account.key]
        val name = when {
            same.size == 1 -> first[index]
            // Two addresses that begin alike differ in where they are.
            email != null && same.map { emails[accounts[it].key]?.lowercase() }.distinct().size == same.size -> "$agent · ${email.substringBefore('@')}@${email.substringAfter('@').substringBefore('.')}"
            else -> "${first[index]} ${same.indexOf(index) + 1}"
        }
        account.copy(name = name)
    }
}

/** All that was used, by who used it. */
fun usageOwners(accounts: List<UsageAccount>, book: UsageBook): List<UsageOwner> = book.folders.keys
    .groupBy { folder -> accounts.filter { folder in it.folders } }
    .filterKeys { it.isNotEmpty() }
    .map { (whose, folders) -> UsageOwner(whose.joinToString("+") { it.key }, whose.first().driver, whose, folders.toSet()) }
    .sortedBy { owner -> accounts.indexOf(owner.accounts.first()) }
