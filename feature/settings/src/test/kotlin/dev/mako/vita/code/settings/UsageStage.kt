package dev.mako.vita.code.settings

import dev.mako.vita.code.data.UsageStore
import dev.mako.vita.code.data.UsageAsk
import dev.mako.vita.code.data.MachineUsage
import dev.mako.vita.code.data.MachineTurns
import dev.mako.vita.code.data.ThreadTurns
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.protocol.CostByType
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.TokenCounts
import dev.mako.vita.protocol.TurnUse
import dev.mako.vita.protocol.UsageBucket
import dev.mako.vita.protocol.UsageFingerprint
import dev.mako.vita.protocol.UsagePricing
import dev.mako.vita.protocol.UsageScan
import dev.mako.vita.protocol.LimitSource
import dev.mako.vita.protocol.UsageSummary
import dev.mako.vita.protocol.collectLimitAccounts
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val Hour = 3_600_000L
private fun at(ms: Long) = Instant.ofEpochMilli(ms).toString()

/** What a million tokens of each kind cost with the made-up models, in dollars: new, from the cache, into it, out. */
private val Prices = mapOf("claude-opus-5-6" to listOf(5.0, 0.5, 6.25, 25.0), "claude-sonnet-5-6" to listOf(3.0, 0.3, 3.75, 15.0), "gpt-6.3-astra" to listOf(2.0, 0.2, 0.0, 12.0), "gpt-6.3-mini" to listOf(0.4, 0.04, 0.0, 2.4))

internal fun cost(model: String, tokens: TokenCounts): CostByType = Prices.getValue(model).let { (new, read, write, out) ->
    CostByType(tokens.uncachedInputTokens * new / 1e6, tokens.cachedInputTokens * read / 1e6, tokens.cacheCreationTokens * write / 1e6, tokens.outputTokens * out / 1e6)
}

/** A bucket with [thousand] thousand tokens, most of them from the cache as with real agents. */
internal fun bucket(slot: String, provider: String, model: String, path: String, thousand: Long, hour: Boolean = false): UsageBucket {
    val tokens = TokenCounts(thousand * 60, thousand * 860, if (provider == "claude") thousand * 60 else 0, thousand * 20, thousand * 8)
    val split = cost(model, tokens)
    return UsageBucket(
        if (hour) Instant.parse(slot).atZone(ZoneId.systemDefault()).toLocalDate().toString() else slot, if (hour) slot else null, provider, model, path, tokens, split.sum,
        cacheSavingsUsd = tokens.cachedInputTokens * (Prices.getValue(model)[0] - Prices.getValue(model)[1]) / 1e6, pricedCachedInputTokens = tokens.cachedInputTokens, categoryCostUsd = split, costSource = "modelPriced", records = 10, sessions = 1,
    )
}

internal fun summary(host: String, buckets: List<UsageBucket>, readAt: Long = System.currentTimeMillis()) = UsageSummary(
    6, at(readAt), buckets, buckets.map { it.provider to it.sourcePath!! }.distinct().map { (provider, path) -> UsageScan(UsageFingerprint(host, provider, path, "1:1"), distinctSessions = 12) },
    pricing = UsagePricing("fresh", "https://raw.githubusercontent.com/BerriAI/litellm/main/model_prices_and_context_window.json", at(readAt)),
)

internal fun account(id: String, driver: String, name: String, home: String, email: String, plan: String, vararg windows: String) =
    """{"instanceId":"$id","driver":"$driver","enabled":true,"installed":true,"displayName":"$name","continuation":{"groupKey":"${if (driver == "codex") "codex" else "claude"}:home:$home"},
    "models":[{"slug":"claude-opus-5-6","name":"Opus 5.6"},{"slug":"claude-sonnet-5-6","name":"Sonnet 5.6"},{"slug":"gpt-6.3-astra","name":"GPT-6.3 Astra"},{"slug":"gpt-6.3-mini","name":"GPT-6.3 Mini"}],
    "auth":{"status":"authenticated","email":"$email","label":"$plan"},"usageLimits":{"checkedAt":"${at(System.currentTimeMillis())}","windows":[${windows.joinToString(",")}]}}"""

internal fun window(id: String, kind: String, label: String, used: Int, minutes: Int, resetsIn: Long) =
    """{"id":"$id","kind":"$kind","label":"$label","usedPercent":$used,"resetsAt":"${at(System.currentTimeMillis() + resetsIn)}","windowDurationMins":$minutes}"""

internal fun Graph.computers(vararg all: Triple<String, String, Link>): List<EnvironmentConnection> {
    val make = environments.javaClass.declaredMethods.first { it.name == "connection" && it.parameterCount == 1 }.apply { isAccessible = true }
    val route = SavedRoute("paired:lan", "http://192.168.1.20:3773/", Credential.Bearer("x"))
    val made = all.map { (id, label, link) ->
        (make.invoke(environments, SavedEnvironment(id, label, listOf(route), enabled = false)) as EnvironmentConnection).also {
            it.set("_link", link)
            it.set("_scopes", Scope.entries.mapTo(HashSet()) { scope -> scope.wire })
        }
    }
    installTestComputers(made)
    return made
}

private fun project(id: String, title: String) = ProjectShell(id = id, title = title, workspaceRoot = "/Users/sam/$id", createdAt = 0, updatedAt = 0)

/** Two computers with three accounts between them, sixty days of use and a handful of threads. */
internal fun Graph.office(box: Link = Link.Online, boxReadAt: Long = System.currentTimeMillis()) {
    val (mac, studio) = computers(Triple("mac", "Tower Mac", Link.Online), Triple("box", "Studio", box))
    val day = 24 * Hour
    mac.set("_config", ServerConfig.of(WireJson.parseToJsonElement("""{"providers":[
        ${account("claude", "claudeAgent", "Claude Work", "/Users/sam/.claude", "sam@example.com", "Max", window("five_hour", "session", "5 hours", 12, 300, 2 * Hour), window("seven_day", "weekly", "Weekly", 80, 10_080, 3 * day))},
        ${account("claude-home", "claudeAgent", "Claude Home", "/Users/sam/.claude-home", "sam@home.example", "Pro", window("five_hour", "session", "5 hours", 5, 300, 3 * Hour), window("seven_day", "weekly", "Weekly", 23, 10_080, 5 * day))}]}""").obj()!!))
    studio.set("_config", ServerConfig.of(WireJson.parseToJsonElement("""{"providers":[
        ${account("codex", "codex", "Codex", "/home/sam/.codex", "sam@example.com", "Pro", window("secondary", "weekly", "Weekly", 29, 10_080, 2 * day + 12 * Hour))},
        ${account("claude", "claudeAgent", "Claude Work", "/home/sam/.claude", "sam@example.com", "Max", window("five_hour", "session", "5 hours", 12, 300, 2 * Hour), window("seven_day", "weekly", "Weekly", 80, 10_080, 3 * day))}]}""").obj()!!))
    mac.set("_shell", Shell(1, listOf(project("shop", "Shop"), project("atlas", "Atlas")).associateBy { it.id }, live = true))
    studio.set("_shell", Shell(1, listOf(project("notes", "Field notes")).associateBy { it.id }, live = true))

    val today = LocalDate.now()
    fun much(back: Int, salt: Int) = 40L + (back * 37 + salt * 53) % 60 * (if (today.minusDays(back.toLong()).dayOfWeek.value > 5) 1 else 3) + if (back < 7) 60 else 0
    val macDays = (0..59).flatMap { back ->
        val slot = today.minusDays(back.toLong()).toString()
        listOf(bucket(slot, "claude", "claude-opus-5-6", "/Users/sam/.claude/projects", much(back, 1)), bucket(slot, "claude", "claude-sonnet-5-6", "/Users/sam/.claude/projects", much(back, 2) / 3), bucket(slot, "claude", "claude-sonnet-5-6", "/Users/sam/.claude-home/projects", much(back, 3) / 4))
    }
    val boxDays = (0..59).flatMap { back ->
        val slot = today.minusDays(back.toLong()).toString()
        listOf(bucket(slot, "codex", "gpt-6.3-astra", "/home/sam/.codex/sessions", much(back, 4)), bucket(slot, "codex", "gpt-6.3-mini", "/home/sam/.codex/sessions", much(back, 5) / 2), bucket(slot, "claude", "claude-opus-5-6", "/home/sam/.claude/projects", much(back, 6) / 5))
    }
    val zone = ZoneId.systemDefault()
    fun hours(ask: UsageAsk) = ask.window(zone = zone).slots.mapIndexed { at, slot -> bucket(slot, "claude", "claude-opus-5-6", "/Users/sam/.claude/projects", 3L + at * 7 % 19, hour = true) }
    val store = UsageStore.of(this)
    fun answer(summary: UsageSummary, ask: UsageAsk, at: Long = System.currentTimeMillis()) = MachineUsage(summary, ask.window(), readAt = at)
    store.set("_answers", mapOf(
        ("mac" to UsageAsk.Recent) to answer(summary("mac", macDays), UsageAsk.Recent), ("box" to UsageAsk.Recent) to answer(summary("box", boxDays, boxReadAt), UsageAsk.Recent, boxReadAt),
        ("mac" to UsageAsk.Ever) to answer(summary("mac", macDays), UsageAsk.Ever), ("box" to UsageAsk.Ever) to answer(summary("box", boxDays, boxReadAt), UsageAsk.Ever, boxReadAt),
        *listOf(UsageAsk.Sessions7 to 9L, UsageAsk.Sessions30 to 31L, UsageAsk.Sessions90 to 58L).flatMap { (ask, count) ->
            listOf("mac" to macDays, "box" to boxDays).map { (id, all) -> (id to ask) to answer(summary(id, all).let { it.copy(buckets = emptyList(), sources = it.sources.map { one -> one.copy(distinctSessions = count) }) }, ask) }
        }.toTypedArray(),
        ("mac" to UsageAsk.Today) to answer(summary("mac", hours(UsageAsk.Today)), UsageAsk.Today), ("mac" to UsageAsk.Yesterday) to answer(summary("mac", hours(UsageAsk.Yesterday)), UsageAsk.Yesterday),
    ))
    val noon = System.currentTimeMillis()
    fun turns(account: String, model: String, count: Int, thousand: Long, every: Long, minutes: Long = 6) = (0 until count).map { at ->
        val started = noon - Hour - at * every
        TurnUse(account, model, started, started + (minutes + at % 5) * 60_000, TokenCounts(thousand * 60, thousand * 860, 0, thousand * 20, thousand * 8))
    }
    fun thread(id: String, project: String, title: String, turns: List<TurnUse>, root: String = id) = id to ThreadTurns(noon, root, project, title, turns)
    store.set("_turns", mapOf(
        "mac" to MachineTurns(mapOf(
            thread("checkout", "shop", "Move the checkout to the new payment service", turns("claude", "claude-opus-5-6", 24, 26, 5 * Hour, 9)),
            thread("checkout-helper", "shop", "Look for callers", turns("claude", "claude-sonnet-5-6", 8, 20, 9 * Hour), root = "checkout"),
            thread("search", "shop", "Why does the search test fail on Tuesdays?", turns("claude", "claude-opus-5-6", 9, 21, 11 * Hour)),
            thread("mails", "atlas", "Add dark mode to the emails", turns("claude-home", "claude-sonnet-5-6", 12, 9, 10 * Hour)),
        ), since = 0, readAt = noon),
        "box" to MachineTurns(mapOf(
            thread("driver", "notes", "Upgrade the database driver", turns("codex", "gpt-6.3-astra", 18, 30, 7 * Hour, 31)),
            thread("release", "notes", "Write release notes", turns("codex", "gpt-6.3-mini", 5, 12, 20 * Hour)),
        ), since = 0, readAt = noon),
    ))
}

/** Thirty days of use on Tower Mac, whose accounts say nothing of where they keep it. */
internal fun Graph.spent() {
    val buckets = (0..29).flatMap { back ->
        val slot = LocalDate.now().minusDays(back.toLong()).toString()
        listOf(bucket(slot, "codex", "gpt-6.3-astra", "/Users/sam/.codex/sessions", 100), bucket(slot, "claude", "claude-opus-5-6", "/Users/sam/.claude/projects", 50))
    }
    UsageStore.of(this).set("_answers", mapOf(("mac" to UsageAsk.Recent) to MachineUsage(summary("mac", buckets), UsageAsk.Recent.window(), readAt = System.currentTimeMillis())))
}

/** What the phone has read before of the longest limit of the account called [name]: how much of the window had gone, and how much was used. */
internal fun Graph.wasRead(mac: EnvironmentConnection, name: String, vararg shape: Pair<Double, Double>) {
    val now = System.currentTimeMillis()
    val account = collectLimitAccounts(listOf(LimitSource("mac", "Tower Mac", mac.config.value!!.limits))).first { it.displayName == name }
    val window = account.limits.windows.maxBy { it.windowDurationMins ?: 0 }
    val length = window.windowDurationMins!! * 60_000
    val from = window.resetMillis!! - length
    val note = limits.javaClass.declaredMethods.first { it.name.startsWith("note") && it.parameterTypes.contentEquals(arrayOf(List::class.java, Long::class.javaPrimitiveType)) }.apply { isAccessible = true }
    // The app notes what it reads by itself meanwhile, and what is newer or from an earlier page hides what was before.
    fun known() = limits.all.value.values.flatten().count { kotlin.math.abs(it.resetsAt - window.resetMillis!!) < Hour }
    for (again in 1..20) {
        limits.set("_all", limits.all.value.mapValues { (_, known) -> known.filter { kotlin.math.abs(it.resetsAt - window.resetMillis!!) > Hour } })
        for ((gone, used) in shape) note.invoke(limits, listOf(account.copy(limits = account.limits.copy(checkedAt = at(from + (length * gone).toLong()), windows = listOf(window.copy(usedPercent = used))))), now)
        Thread.sleep(30)
        if (known() >= shape.size) return
    }
}

/** Tower Mac has been asked and has seen no agent yet. */
internal fun Graph.unused() = UsageStore.of(this).set("_answers", mapOf(("mac" to UsageAsk.Recent) to MachineUsage(summary("mac", emptyList()), UsageAsk.Recent.window(), readAt = System.currentTimeMillis())))

/** Tower Mac alone, with only these accounts. */
internal fun Graph.only(vararg accounts: String): EnvironmentConnection = computers(Triple("mac", "Tower Mac", Link.Online)).single().also { it.set("_config", ServerConfig.of(WireJson.parseToJsonElement("""{"providers":[${accounts.joinToString(",")}]}""").obj()!!)) }

/** The three accounts of the drawing, after a week that began quietly. */
internal fun Graph.threeAccounts() {
    val day = 24 * Hour
    fun weekly(used: Int, days: Double) = window("seven_day", "weekly", "Weekly", used, 10_080, (days * day).toLong())
    val mac = only(
        account("claude", "claudeAgent", "Claude · Work", "/Users/sam/.claude", "sam@example.com", "Max", weekly(81, 3.58)),
        account("claude-home", "claudeAgent", "Claude · Home", "/Users/sam/.claude-home", "sam@home.example", "Pro", weekly(25, 5.91)),
        account("codex", "codex", "Codex", "/Users/sam/.codex", "sam@example.com", "Pro", window("secondary", "weekly", "Weekly", 31, 10_080, (3.2 * day).toLong())),
    )
    fun shape(vararg days: Pair<Double, Double>) = days.map { (at, left) -> at / 7 to 100 - left * 100 }.toTypedArray()
    wasRead(mac, "Claude · Work", *shape(.55 to .93, .95 to .89, 1.5 to .85, 1.9 to .81, 2.05 to .74, 2.8 to .29, 3.05 to .24, 3.3 to .20))
    wasRead(mac, "Claude · Home", *shape(.57 to .82, .77 to .8))
    wasRead(mac, "Codex", *shape(.9 to .96, 1.9 to .73, 2.6 to .72, 3.25 to .715))
    spent()
}

/** One subscription signed in twice, alongside other plans on up to three computers. */
internal fun Graph.limitAccounts(count: Int) {
    fun session(used: Int, hours: Int) = window("five_hour", "session", "5 hours", used, 300, hours * Hour)
    fun week(used: Int, days: Int) = window("seven_day", "weekly", "Weekly", used, 10_080, days * 24 * Hour)
    fun model(name: String, used: Int) = window("seven_day_${name.lowercase()}", "weekly", "$name weekly", used, 10_080, 3 * 24 * Hour)
    fun month(used: Int) = window("monthly", "monthly", "Monthly", used, 43_200, 9 * 24 * Hour)
    fun plan(id: String, name: String, vararg windows: String) = account(id, if (name.startsWith("Codex")) "codex" else "claudeAgent", name, "/home/sam/.$id", "$id@example.com", "Pro", *windows)
    val work = plan("work", "Claude Work", session(21, 2), week(54, 2), model("Fable", 93), model("Opus", 38), month(17))
    val accounts = listOf(
        work,
        plan("desk", "Codex Work", session(47, 1), week(29, 4), window("individual", "other", "Credits", 36, 43_200, 10 * 24 * Hour))
            .replace("\"windows\":", "\"resetCredits\":{\"availableCount\":2},\"windows\":"),
        plan("home", "Claude Home", session(8, 3), week(26, 5), model("Fable", 22)),
        plan("lab", "Claude Lab", session(72, 1), week(32, 4), model("Opus", 19)),
        plan("team", "Codex Team", session(6, 4), week(15, 5)),
        plan("personal", "Codex Personal", week(49, 3)),
        plan("studio", "Claude Studio", session(12, 2), week(39, 3), month(48)),
        plan("test", "Codex Test", session(16, 3), week(10, 4), """{"id":"extra","kind":"other","label":"Extra credits","usedPercent":2}"""),
    ).take(count)
    val hosts = computers(*listOf("desk", "laptop", "studio").take(minOf(count, 3)).map { Triple(it, it.replaceFirstChar(Char::uppercase), Link.Online) }.toTypedArray())
    hosts.forEachIndexed { index, host ->
        val here = accounts.filterIndexed { i, _ -> i % hosts.size == index || index == 1 && i == 0 }
        host.set("_config", ServerConfig.of(WireJson.parseToJsonElement("""{"providers":[${here.joinToString(",")}]}""").obj()!!))
    }
    val days = (0..13).map { back -> bucket(LocalDate.now().minusDays(back.toLong()).toString(), "claude", "claude-opus-5-6", "/home/sam/.work/projects", 100L + back * 37 % 80) }
    UsageStore.of(this).set("_answers", hosts.associate { host ->
        (host.id to UsageAsk.Recent) to MachineUsage(summary(host.id, if (host == hosts.first()) days else emptyList()), UsageAsk.Recent.window(), readAt = System.currentTimeMillis())
    })
}
