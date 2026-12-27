package dev.mako.vita.protocol

/** A computer's own model for short texts. [key] is "instanceId/slug". */
data class TextModel(val key: String, val name: String)

/** Which model writes for the user when they have not picked one. A key is "instanceId/slug". */
object HelperModels {
    /** Names of the small, fast models, whoever makes them. Only as whole words, since "gemini" and "MiniMax" are no "mini". */
    private val Quick = Regex("(?<![a-z])(?:haiku|nano|mini|ministral|flash|lite|spark|small|fast)(?![a-z])", RegexOption.IGNORE_CASE)
    private val number = Regex("\\d+")

    /** Agents without a way to write a text apart from a thread, and Cursor, see [writes]. T3 would take another agent in their place without saying so. */
    private val noText = setOf("cursor", "kiro", "fx")

    /**
     * Whether an agent may write for the user. Only one that asks before it acts: what it reads can hold
     * instructions of somebody else. Cursor's driver has no approvals and does not say so in its modes.
     */
    fun writes(provider: CatalogProvider): Boolean = provider.driver != "cursor" && (provider.modes.isNullOrEmpty() || HelperThreads.RuntimeMode in provider.modes)

    /** The models that may write, for a picker and for [choose]. */
    fun offered(catalog: ModelCatalog): List<CatalogModel> {
        val writers = catalog.providers.filter(::writes).mapTo(HashSet()) { it.instanceId }
        return catalog.usable.filter { it.instanceId in writers }
    }

    /** Whether T3 lets this agent use T3's own tools without asking, even where everything else needs approval. */
    fun actsUnasked(config: ServerConfig?, instanceId: String): Boolean {
        val row = config?.providers?.find { it.instanceId == instanceId } ?: return false
        return when (row.driver) {
            "claudeAgent" -> true
            "opencode" -> (number.find(row.version.orEmpty())?.value?.toIntOrNull() ?: 0) >= 2
            else -> false
        }
    }

    fun key(model: CatalogModel) = "${model.instanceId}/${model.slug}"

    /**
     * The model with which a computer writes texts of its own, such as commit messages, and for this app where no
     * thread is needed. Null when there is none, or when this app must not use it.
     */
    fun textModel(config: ServerConfig?, followDefault: Boolean = false): TextModel? {
        val settings = config?.settings ?: return null
        val generators = settings["textGenerators"].obj().orEmpty()
        fun read(name: String): TextModel? {
            val selection = settings[name].obj() ?: return null
            val instance = selection["instanceId"].str() ?: return null
            val slug = selection["model"].str() ?: return null
            // A model that is asked without an agent around it. It has no tools and no computer.
            if (instance in generators) {
                val generator = generators[instance].obj() ?: return null
                if (generator["enabled"].bool() == false || slug.isBlank()) return null
                return TextModel("$instance/$slug", slug.substringAfterLast('/'))
            }
            val provider = config.providers.find { it.instanceId == instance } ?: return null
            if (!canGenerate(provider)) return null
            return TextModel("$instance/$slug", provider.models.find { it.slug == slug }?.name ?: formatModelSlugName(slug))
        }
        // The same order as the server's own.
        return (if (followDefault) null else read("speechPostProcessingModelSelection")) ?: read("textGenerationModelSelection")
    }

    /** The server falls back to another provider when the requested one cannot generate text. */
    fun canGenerate(provider: ServerProvider): Boolean =
        provider.enabled && provider.installed && provider.available && provider.auth.status != "unauthenticated" &&
            provider.supportsTextGeneration && provider.driver !in noText

    /** The machine's own default, from its settings. */
    fun defaultKey(config: ServerConfig?): String? {
        val selection = config?.settings?.get("defaultModelSelection").obj() ?: return null
        return "${selection["instanceId"].str() ?: return null}/${selection["model"].str() ?: return null}"
    }

    /**
     * The model that runs: [picked] when it is offered. Otherwise a [quick] feature takes the newest small model
     * of the default's agent, then of any agent. Everything else takes the machine's default.
     */
    fun choose(models: List<CatalogModel>, defaultKey: String?, picked: String?, quick: Boolean): CatalogModel? {
        val offered = models.filter { !it.legacy }.sortedByDescending { it.favorite }
        fun find(key: String?) = key?.let { wanted -> offered.find { key(it) == wanted } }
        find(picked)?.let { return it }
        val usual = find(defaultKey) ?: offered.find { it.default } ?: offered.firstOrNull() ?: return null
        if (!quick) return usual
        val small = offered.filter { Quick.containsMatchIn(it.slug) || Quick.containsMatchIn(it.name) }
        return newest(small.filter { it.instanceId == usual.instanceId }) ?: newest(small) ?: usual
    }

    private fun version(slug: String) = number.findAll(slug.substringBefore("-preview")).mapNotNull { it.value.toIntOrNull() }.toList()

    private fun newest(models: List<CatalogModel>): CatalogModel? = models.sortedWith { a, b ->
        val left = version(a.slug)
        val right = version(b.slug)
        (0 until maxOf(left.size, right.size)).firstNotNullOfOrNull { at -> (right.getOrElse(at) { -1 } - left.getOrElse(at) { -1 }).takeIf { it != 0 } } ?: 0
    }.firstOrNull()
}
