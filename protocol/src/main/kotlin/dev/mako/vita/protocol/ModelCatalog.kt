package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One setting of a model, as its provider describes it: a choice of a few, or a switch. */
data class ModelOption(
    val id: String,
    val label: String,
    val description: String?,
    val choices: List<Choice>?,
    val value: JsonPrimitive?,
    val reasoning: Boolean,
    /** Levels that work by being written in the message, so a picker does not offer them. */
    val typedOnly: Set<String> = emptySet(),
) {
    data class Choice(val id: String, val label: String, val description: String?, val default: Boolean)

    val isSwitch: Boolean get() = choices == null
    val on: Boolean get() = value.bool() == true
    val chosen: Choice? get() = choices?.let { all -> all.find { it.id == value.str() } ?: all.find { it.default } }
}

data class CatalogModel(
    val instanceId: String,
    val slug: String,
    val name: String,
    val shortName: String?,
    val backend: String?,
    val provider: String,
    val driver: String,
    val default: Boolean,
    val legacy: Boolean,
    val hidden: Boolean,
    val custom: Boolean,
    val audio: Boolean,
    val aliases: List<String>,
    /** Null when the provider says nothing about options. */
    val options: List<OptionDescriptor>?,
    val favorite: Boolean,
    val unavailable: String? = null,
) {
    val key: String get() = "$instanceId:$slug"
    val mention: String get() = modelMention(instanceId, slug)
}

data class CatalogProvider(
    val instanceId: String,
    val name: String,
    val driver: String,
    val accent: String?,
    val models: List<CatalogModel>,
    /** Why nothing here can run, or null when it can. */
    val problem: String?,
    val modes: List<String>?,
    /** Models that wait for an update of the provider's tool. */
    val needsUpdate: List<String>,
    val backends: Map<String, String?>,
    val continuation: String?,
    val advisory: Advisory?,
    val commands: List<AgentCommand>,
    val skills: List<AgentSkill>,
    /** Turned off, not allowed or not there. Nothing the user could pick, unlike one that is only signed out. */
    val off: Boolean = false,
    /** Its use counts against the user's ChatGPT plan. */
    val sharesPlan: Boolean = false,
    val account: String? = null,
    val usage: LimitReport? = null,
    /** The hubs its requests go through. They spend several accounts, so it has no limits of its own. */
    val hubs: List<LimitHub> = emptyList(),
) {
    /** Whether a limit that applies to [model] is used up until later. */
    fun spent(model: String, now: Long): Boolean = (left(model, now)?.left ?: 1f) <= 0f

    /** What is left of the limit that ends [model] first, for all accounts together where a hub spends several. Null when none is reported for it. */
    fun left(model: String, now: Long): UsageLeft? = own(model, now) ?: hubLeft(hubs, driver, model, now)

    private fun own(model: String, now: Long): UsageLeft? {
        val windows = usage?.windows.orEmpty()
        // Claude's monthly spend only caps extra use while the account has plan limits.
        val plan = driver == "claudeAgent" && windows.any { it.id == "five_hour" || it.id == "seven_day" }
        return windows.mapNotNull { window ->
            val reset = window.resetMillis
            if ((plan && window.id == "monthly_spend") || !limitsModel(window.id, model) || (window.modelIds != null && model !in window.modelIds) || (window.providerIds != null && model.substringBefore('/') !in window.providerIds) || (reset != null && reset <= now)) null
            else UsageLeft(((100 - window.usedPercent) / 100).coerceIn(0.0, 1.0).toFloat(), window.resetsAt)
        }.minByOrNull { it.left }
    }

    data class Advisory(val text: String, val broken: Boolean)
}

/** The share of a limit that is left, and when it starts anew. */
data class UsageLeft(val left: Float, val resetsAt: String?)

/** A Codex instance can use T3's ChatGPT sign-in or an existing CLI. Both may report ChatGPT as the account type. */
fun ServerConfig.instanceName(provider: ServerProvider): String {
    val entry = settings["providerInstances"].obj()?.get(provider.instanceId).obj()
    val name = provider.displayName?.takeIf { it.isNotBlank() } ?: entry?.get("displayName").str()?.takeIf { it.isNotBlank() }
        ?: knownProviderName(provider.driver) ?: provider.instanceId
    if (provider.driver != "codex") return name
    val kind = when (entry?.get("config").obj()?.get("setupMode").str()) {
        "managed" -> "ChatGPT"
        "existing" -> "CLI"
        else -> return name
    }
    if (name.split(' ', '-', '·', '(', ')').any { it.equals(kind, ignoreCase = true) }) return name
    return if (name == "Codex") "Codex $kind" else "$name · $kind"
}

/** What one machine's agents offer to one project. Built once per configuration and read everywhere. */
class ModelCatalog(
    val providers: List<CatalogProvider>,
    private val policy: ServerPolicy?,
    /** The keys of the favorites in the user's order. */
    private val favorites: List<String> = emptyList(),
) {
    fun provider(instanceId: String?): CatalogProvider? = providers.find { it.instanceId == instanceId }

    fun model(selection: ModelSelection?): CatalogModel? {
        val models = provider(selection?.instanceId ?: return null)?.models ?: return null
        return models.find { it.slug == selection.model } ?: models.find { selection.model in it.aliases }
    }

    val usable: List<CatalogModel> by lazy { providers.filter { it.problem == null }.flatMap { it.models }.filter { !it.hidden && it.unavailable == null } }

    val mentions: Map<String, String> by lazy { usable.associate { it.mention to (it.shortName ?: it.name) } }

    /** Why a message with this model would be refused, or null. */
    fun problem(selection: ModelSelection?): String? {
        if (selection == null) return ComposerWords.current.chooseModel()
        val provider = provider(selection.instanceId) ?: return ComposerWords.current.agentGone()
        return provider.problem ?: model(selection)?.unavailable
    }

    /**
     * The model a new thread starts with: the draft's, the project's, the last one used, then what
     * the machine marks as its default. Remembered models that were hidden or retired are skipped.
     */
    /**
     * The server's stand-in for a default model whose account has used up its limit. Only for a model
     * nobody chose by hand. Null when the default can stay.
     */
    fun standIn(default: ModelSelection?, fallback: ModelSelection?, now: Long): ModelSelection? {
        if (default == null || fallback == null || provider(default.instanceId)?.spent(default.model, now) != true) return null
        val other = provider(fallback.instanceId) ?: return null
        return fallback.takeIf { other.problem == null && !other.spent(fallback.model, now) }
    }

    fun pick(draft: ModelSelection?, project: ModelSelection?, last: ModelSelection?): ModelSelection? {
        fun fit(selection: ModelSelection?, legacy: Boolean): ModelSelection? {
            val model = model(selection)?.takeIf { !it.hidden && it.unavailable == null && (legacy || !it.legacy) } ?: return null
            if (provider(model.instanceId)?.problem != null) return null
            return normalize(selection!!)
        }
        return fit(draft, true) ?: fit(project, false) ?: fit(last, false)
            ?: (usable.find { it.default && !it.legacy } ?: usable.firstOrNull { !it.legacy } ?: usable.firstOrNull())?.let { ModelSelection(it.instanceId, it.slug) }
    }

    /** The picker and the offline queue must choose the same account. A retired model may
     * have a replacement, but an explicit account is never interchangeable with another. */
    fun forNewTask(requested: ModelSelection?, default: ModelSelection?, last: ModelSelection?, fallback: ModelSelection?, now: Long): ModelSelection? {
        if (requested != null && problem(requested) != null) return null
        val usual = pick(requested, default, last) ?: return null
        if (requested != null) return usual.takeIf { it.instanceId == requested.instanceId }
        if (default == null && last != null) return usual
        return standIn(usual, fallback, now) ?: usual
    }

    fun options(selection: ModelSelection?): List<ModelOption> {
        val saved = optionValues(selection?.options)
        return model(selection)?.options.orEmpty().map { descriptor ->
            val id = descriptor.id
            val select = descriptor.select
            val typed = descriptor.typedOnly
            val choices = descriptor.choices
            val fallback = descriptor.current ?: choices.find { it.default }?.let { JsonPrimitive(it.id) }
            val wanted = saved[id]
            val value = when {
                !select -> wanted?.takeIf { it.bool() != null } ?: fallback ?: JsonPrimitive(false).takeIf { id == "fastMode" }
                wanted.str() in typed -> choices.find { it.default }?.let { JsonPrimitive(it.id) }
                choices.any { it.id == wanted.str() } -> wanted
                else -> fallback
            }
            ModelOption(
                id, descriptor.label ?: id, descriptor.description, choices.takeIf { select }, value,
                reasoning = descriptor.reasoning, typedOnly = typed,
            )
        }
    }

    /** The selection with one option changed and every other shown value spelled out. */
    fun change(selection: ModelSelection, option: String, value: JsonPrimitive): ModelSelection =
        write(selection, options(selection).map { if (it.id == option) it.copy(value = value) else it })

    /** Drops options the model no longer has, and says "fast off" where silence would mean fast. */
    fun normalize(selection: ModelSelection): ModelSelection {
        val model = model(selection) ?: return selection
        if (model.options == null || model.driver == "antigravity") return selection
        val explicit = optionValues(selection.options).keys
        val kept = options(selection).filter { it.id in explicit || it.id == "fastMode" }
        return if (kept.none { it.value != null }) selection.copy(options = null) else write(selection, kept)
    }

    private fun write(selection: ModelSelection, options: List<ModelOption>): ModelSelection {
        val values = options.mapNotNull { option ->
            val value = option.value ?: return@mapNotNull null
            buildJsonObject { put("id", option.id); put("value", value) }
        }
        return selection.copy(options = if (values.isEmpty()) null else JsonArray(values))
    }

    /** Read the draft only for models whose effective effort can depend on the words typed. */
    fun summary(selection: ModelSelection?, message: () -> String = { "" }): String {
        val shown = options(selection)
        val first = shown.firstOrNull { !it.isSwitch }
        return shown.mapNotNull { option ->
            when {
                option === first && option.typedOnly.isNotEmpty() && isUltrathink(message()) -> "Ultrathink"
                option.isSwitch -> option.label.takeIf { option.on }?.let { if (option.id == "fastMode") ComposerWords.current.fastOption() else it }
                option.reasoning || option.chosen?.default == false -> option.chosen?.label
                else -> null
            }
        }.joinToString(" · ")
    }

    /** Models an account may take over a running thread with: its own, or ones that share its history. */
    fun within(instanceId: String): List<CatalogProvider> {
        val own = provider(instanceId) ?: return emptyList()
        return providers.filter {
            it.instanceId == instanceId || (it.driver == own.driver && if (own.continuation != null) it.continuation == own.continuation else own.driver != "antigravity")
        }
    }

    /**
     * Keep favorites in their chosen order, with the current model always visible. Without favorites, start
     * with the three most used or default models. [starred] includes changes awaiting confirmation.
     */
    fun shortlist(selection: ModelSelection?, boundTo: String?, used: Map<String, Int>, starred: Map<String, Boolean> = emptyMap()): List<CatalogModel> {
        val all = providers.filter { !it.off }.flatMap { it.models }.filter { !it.hidden }.associateBy { it.key }
        val within = (if (boundTo == null) providers else within(boundTo)).mapTo(HashSet()) { it.instanceId }
        val current = model(selection)
        val stars = (favorites.filter { starred[it] != false } + starred.filterValues { it }.keys).distinct().mapNotNull(all::get)
        if (stars.isNotEmpty()) {
            val offered = stars.filter { it.instanceId in within }
            val shown = if (current == null || offered.any { it.key == current.key }) offered else listOf(current) + offered
            return withCodexAccounts(shown, current, within)
        }
        val offered = all.values.filter { it.instanceId in within }
        val ready = offered.filter { it.unavailable == null && !it.legacy && provider(it.instanceId)?.problem == null }
        val often = offered.filter { (used[it.key] ?: 0) > 0 }.sortedByDescending { used[it.key] }
        val shown = (listOfNotNull(current) + often + ready.filter { it.default }).ifEmpty { ready }.distinctBy { it.key }.take(3)
        return withCodexAccounts(shown, current, within)
    }

    /** A favorite names just one instance. Offer the same model on the other accounts without changing favorites. */
    private fun withCodexAccounts(shown: List<CatalogModel>, current: CatalogModel?, within: Set<String>): List<CatalogModel> {
        val focus = current?.takeIf { it.driver == "codex" } ?: shown.firstOrNull { it.driver == "codex" } ?: return shown
        val extra = providers.mapNotNull { account ->
            if (account.driver != "codex" || account.instanceId !in within || account.off || account.problem != null) return@mapNotNull null
            val match = account.models.find { it.slug == focus.slug } ?: account.models.find { focus.slug in it.aliases }
            match?.takeIf { !it.hidden && !it.legacy && it.unavailable == null && shown.none { other -> other.key == it.key } }
        }
        if (extra.isEmpty()) return shown
        val after = shown.indexOfLast { it.driver == "codex" && it.slug == focus.slug } + 1
        return shown.toMutableList().apply { addAll(after, extra) }
    }

    fun modes(instanceId: String?, limits: List<JsonObject> = emptyList()): List<RuntimeModeChoice> {
        val supported = provider(instanceId)?.modes?.takeIf { it.isNotEmpty() }
        val ceiling = policy?.limits?.get("maxRuntimeMode").str()?.let { max -> RuntimeModeChoice.all.indexOfFirst { it.mode == max } }?.takeIf { it >= 0 }
        return RuntimeModeChoice.all.filter { supported == null || it.mode in supported }.map { choice ->
            val limit = limits.find { it["mode"].str() == choice.mode }?.get("reason").str()
            val blocked = when {
                ceiling != null && RuntimeModeChoice.all.indexOf(choice) > ceiling -> {
                    val highest = RuntimeModeChoice.all[ceiling].label
                    policy?.organization?.let { ComposerWords.current.modeLimitBy(it, highest) } ?: ComposerWords.current.modeLimit(highest)
                }
                limit == "managed-settings" -> ComposerWords.current.autoOffByOrganization()
                limit == "user-settings" -> ComposerWords.current.autoOffByUser()
                limit == "project-settings" -> ComposerWords.current.autoOffByProject()
                limit != null -> ComposerWords.current.autoOff()
                else -> null
            }
            choice.copy(blocked = blocked)
        }
    }

    companion object {
        val Empty = ModelCatalog(emptyList(), null)

        fun of(config: ServerConfig?, projectId: String?, cwd: String?): ModelCatalog {
            if (config == null) return Empty
            val settings = config.settings
            val policy = config.policy
            val favorites = modelFavorites(config.providers, settings).map { "${it.instance}:${it.model}" }.distinct()
            val starred = favorites.toHashSet()
            val overrides = settings["projectSettingsOverrides"].obj()?.get(projectId.orEmpty()).obj()?.get("providerInstances").obj()
            val allowed = policy?.limits?.get("providers").obj()?.get("allowedDrivers").arr()?.mapNotNull { it.str() }
            val providers = config.providers.map { row ->
                val instance = row.instanceId
                val driver = row.driver
                val name = config.instanceName(row)
                val folder = if (cwd == null) null else row.folders.find { it.cwd == cwd }
                val preferences = settings["providerModelPreferences"].obj()?.get(instance).obj()
                val hidden = preferences?.get("hiddenModels").arr().orEmpty().mapNotNullTo(HashSet()) { it.str() }
                val order = preferences?.get("modelOrder").arr().orEmpty().mapNotNull { it.str() }.withIndex().associate { it.value to it.index }
                val offHere = overrides?.get(instance).obj()?.get("enabled").bool() == false
                val problem = when {
                    allowed != null && driver !in allowed -> policy?.organization?.let { ComposerWords.current.notAllowedBy(it, name) } ?: ComposerWords.current.notAllowed(name)
                    offHere -> ComposerWords.current.offForProject(name)
                    !row.enabled -> ComposerWords.current.turnedOff(name)
                    row.unchecked -> ComposerWords.current.checking(name)
                    !row.installed -> ComposerWords.current.notInstalled(name)
                    row.auth.status == "unauthenticated" -> ComposerWords.current.signedOut(name)
                    driver == "antigravity" && !row.available -> ComposerWords.current.setUpFirst(name)
                    else -> null
                }
                val models = (folder?.models ?: row.models).map { model ->
                    val slug = model.slug
                    CatalogModel(
                        instance, slug, model.name.takeIf { it != slug } ?: formatModelSlugName(slug), model.shortName, model.subProvider, name, driver,
                        default = model.isDefault, legacy = model.isLegacy, hidden = !model.isCustom && slug in hidden, custom = model.isCustom,
                        audio = model.takesAudio, aliases = model.aliases, options = model.options,
                        favorite = "$instance:$slug" in starred,
                        unavailable = if (row.gated.any { it.first == slug }) ComposerWords.current.updateForModel(name) else null,
                    )
                }.let { all -> if (order.isEmpty()) all else all.sortedBy { order[it.slug] ?: Int.MAX_VALUE } }
                CatalogProvider(
                    instance, name, driver, row.accentColor, models, problem, row.modes,
                    needsUpdate = row.gated.map { it.second },
                    backends = row.backends.orEmpty().associate { (it.name ?: it.id).orEmpty() to it.unavailableReason },
                    continuation = row.continuation,
                    advisory = row.compatibility?.takeIf { it.status == "unsupported" || it.status == "broken" }?.let { CatalogProvider.Advisory(it.message ?: ComposerWords.current.versionNotSupported(name), it.status == "broken") },
                    commands = folder?.commands ?: row.commands, skills = folder?.skills ?: row.skills,
                    off = (allowed != null && driver !in allowed) || offHere || !row.enabled || !row.installed, sharesPlan = row.signedIn && row.auth.sharesPlan,
                    account = row.auth.email, usage = row.limits,
                    hubs = row.auth.endpoint?.let { endpoint -> config.hubs.filter { it.origin == endpoint } }.orEmpty(),
                )
            }
            return ModelCatalog(providers, policy, favorites)
        }
    }
}

/** How much an agent may do. The words are looked up each time, because the language can change. */
data class RuntimeModeChoice(val mode: String, val blocked: String? = null) {
    val label: String get() = with(ComposerWords.current) { pick(modeAsks(), modeEdits(), modeAuto(), modeFull()) }
    val detail: String get() = with(ComposerWords.current) { pick(modeAsksDetail(), modeEditsDetail(), modeAutoDetail(), modeFullDetail()) }

    private fun pick(asks: String, edits: String, auto: String, full: String) = when (mode) {
        "approval-required" -> asks
        "auto-accept-edits" -> edits
        "auto" -> auto
        else -> full
    }

    companion object {
        /** From the most careful to the most trusting. */
        val all = listOf("approval-required", "auto-accept-edits", "auto", "full-access").map { RuntimeModeChoice(it) }

        fun of(mode: String?): RuntimeModeChoice = all.find { it.mode == mode } ?: all.last()
    }
}

/** A model's name for a narrow place. Its version always stays, because that is what people choose by. Only the maker the sign beside it shows is left out. */
fun modelChipName(model: CatalogModel): String {
    val short = model.shortName?.ifBlank { null }?.takeIf { !model.name.startsWith("GPT") || it.startsWith("GPT") } ?: model.name
    return short.removePrefix("Claude ")
}

/** A switch may include unrelated options, such as a stored preference for fast mode. */
fun ModelSwitch.effortChanged(options: List<OptionDescriptor>?): Boolean {
    val before = optionValues(from.options)
    val after = optionValues(to.options)
    fun changed(id: String): Boolean {
        fun value(choices: Map<String, JsonPrimitive>) = choices[id].str()?.takeUnless { it.isBlank() || it == "default" }
        return value(before) != value(after)
    }
    return reasoningIds.any(::changed) || options.orEmpty().any { it.reasoning && changed(it.id) }
}

/** Saved options come as a list, or as an object from older servers. */
fun optionValues(options: JsonElement?): Map<String, JsonPrimitive> = when (options) {
    is JsonArray -> options.mapNotNull { it.obj() }.mapNotNull { row -> (row["value"] as? JsonPrimitive)?.let { row["id"].str().orEmpty() to it } }.toMap()
    is JsonObject -> options.mapNotNull { (id, value) -> (value as? JsonPrimitive)?.let { id to it } }.toMap()
    else -> emptyMap()
}

private val ultrathink = Regex("\\bultrathink\\b", RegexOption.IGNORE_CASE)

fun isUltrathink(message: String): Boolean = message.contains("ultrathink", ignoreCase = true) && ultrathink.containsMatchIn(message)

private val ultrathinkPrefix = Regex("^Ultrathink:\\s*", RegexOption.IGNORE_CASE)

fun withoutUltrathink(message: String): String = message.replace(ultrathinkPrefix, "")

/** True when the word sits in the sentence itself, where only the user can take it out. */
fun ultrathinkInBody(message: String): Boolean = isUltrathink(withoutUltrathink(message))

private val wordSpace = Regex("\\s+")

/** Ranks models the way a person looks for one: name first, then provider, then loose letters. */
fun searchModels(models: List<CatalogModel>, query: String): List<CatalogModel> {
    val words = foldText(query.trim()).split(wordSpace).filter { it.isNotEmpty() }
    if (words.isEmpty()) return models
    return models.mapIndexedNotNull { index, model ->
        val fields = listOf(model.name, model.shortName, model.backend, model.driver, model.provider, null, model.slug).map { foldText(it.orEmpty()) }
        val whole = words.joinToString(" ")
        if (whole == fields[0] || whole == fields[1] || whole == fields[6]) return@mapIndexedNotNull Triple(-1000, index, model)
        var score = 0
        for (word in words) {
            val direct = fields.withIndex().firstNotNullOfOrNull { (slot, field) ->
                if (field.isEmpty()) return@firstNotNullOfOrNull null
                val at = field.indexOf(word)
                when {
                    at < 0 -> null
                    field == word -> slot * 10
                    at == 0 -> slot * 10 + 2
                    startsAWord(field, word, at) -> slot * 10 + 4
                    else -> slot * 10 + 6
                }
            }
            score += direct ?: fields.withIndex().filter { word.length >= 3 && isSubsequence(word, it.value) }.minOfOrNull { it.index * 10 + 100 } ?: return@mapIndexedNotNull null
        }
        Triple(if (model.favorite) score - 24 else score, index, model)
    }.sortedWith(compareBy({ it.first }, { !it.third.favorite }, { it.second })).map { it.third }
}

/** Whether [word] stands at the start of some word of [field]. [first] is where it is found first. */
private fun startsAWord(field: String, word: String, first: Int, marks: Boolean = false): Boolean {
    var at = first
    while (at >= 0) {
        if (at == 0) return true
        val before = field.codePointBefore(at)
        if (!Character.isLetter(before) && Character.getType(before) !in Numbers && !(marks && Character.getType(before) in Marks)) return true
        at = field.indexOf(word, at + 1)
    }
    return false
}

private val Numbers = setOf(Character.DECIMAL_DIGIT_NUMBER.toInt(), Character.LETTER_NUMBER.toInt(), Character.OTHER_NUMBER.toInt())
private val Marks = setOf(Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt())

private fun isSubsequence(word: String, field: String): Boolean {
    var at = 0
    for (char in field) if (at < word.length && char == word[at]) at++
    return at == word.length
}

private val nameJoints = Regex("[:/]+")
private val dashes = Regex("-+")

/** Models that match an `@` mention, where a loose match would push files out of the list. */
fun mentionModels(models: List<CatalogModel>, query: String): List<CatalogModel> {
    val spaced = foldText(query).replace(nameJoints, " ").trim()
    val loose = spaced.replace(dashes, " ").trim()
    if (loose.replace(" ", "").length < 2) return emptyList()
    for (words in linkedSetOf(spaced, loose)) {
        val starts = words.split(wordSpace)
        val literal = models.filter { model ->
            val all = foldText(listOfNotNull(model.name, model.shortName, model.slug, model.backend, model.driver, model.provider).joinToString(" "))
            starts.all { startsAWord(all, it, all.indexOf(it), marks = true) }
        }
        searchModels(literal, words).take(8).takeIf { it.isNotEmpty() }?.let { return it }
    }
    return emptyList()
}
