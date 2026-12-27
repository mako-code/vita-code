package dev.mako.vita.code.settings

import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerModel
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.favoriteChanges
import dev.mako.vita.protocol.modelFavorites
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal data class ModelRow(
    val model: ServerModel,
    val favorite: Boolean,
    val hidden: Boolean,
    val missing: Boolean,
) {
    val group: Int get() = if (favorite) 0 else if (hidden) 2 else 1
}

internal data class ModelAccess(val lists: Boolean, val favorites: Boolean, val custom: Boolean)

private fun JsonElement.customId(): String? = (str() ?: obj()?.get("slug").str())?.trim()?.takeIf { it.isNotEmpty() }

/** A screen edits one account on one computer. Never reconstruct a provider from its display model.
 * In particular, keep custom option descriptors, settings unknown to this app and the order of
 * models the provider temporarily stopped reporting. */
internal class ProviderModels(val provider: ServerProvider, settings: JsonObject, val access: ModelAccess) {
    val id = provider.instanceId
    private val saved = settings["providerInstances"].obj()?.get(id).obj()
    private val prefs = settings["providerModelPreferences"].obj()?.get(id).obj()
    private val order = prefs?.get("modelOrder").arr().orEmpty().mapNotNull { it.str() }.distinct()
    private val hidden = prefs?.get("hiddenModels").arr().orEmpty().mapNotNullTo(HashSet()) { it.str() }
    private val configured = saved?.get("config").obj()?.get("customModels").arr()
    private val custom = configured.orEmpty()
    private val favorites = modelFavorites(listOf(provider), settings).filter { it.instance == id }
    // The settings snapshot arrives before discovery. An explicit empty list removes the last
    // custom model even if the cached provider is still reporting it.
    private val reported = provider.models.filterNot { configured != null && it.isCustom }.associateBy { it.slug }
    private val stars = favorites.mapTo(linkedSetOf()) { it.model }
    private val customIds = custom.mapNotNullTo(HashSet()) { it.customId() }
    private val builtIn = provider.models.filterNot { it.isCustom }.mapTo(HashSet()) { it.slug }
    val rows: List<ModelRow> = run {
        val models = LinkedHashMap(reported)
        for (one in custom) {
            val slug = one.customId() ?: continue
            if (slug !in builtIn) {
                val name = one.obj()?.get("name").str()?.takeUnless { it.isBlank() } ?: slug
                models[slug] = ServerModel(slug, name, isCustom = true)
            }
        }
        val rank = order.withIndex().associate { it.value to it.index }
        val missing = stars - models.keys
        for (slug in missing) models[slug] = ServerModel(slug)
        models.values.map { model ->
            ModelRow(model, model.slug in stars, !model.isCustom && model.slug in hidden, model.slug in missing)
        }.sortedWith(compareBy({ it.group }, { rank[it.model.slug] ?: Int.MAX_VALUE }))
    }

    /** Recheck a menu action or a form after a possible reconnect, account switch or policy update. */
    fun stillMatches(now: ProviderModels): Boolean =
        id == now.id && provider.driver == now.provider.driver && provider.auth == now.provider.auth &&
            provider.enabled == now.provider.enabled && provider.displayName == now.provider.displayName &&
            access == now.access && saved == now.saved && prefs == now.prefs && favorites == now.favorites &&
            provider.models == now.provider.models

    fun canEdit(row: ModelRow) = access.custom && row.model.isCustom && row.model.slug in customIds
    fun canAdd(slug: String) = access.custom && slug.isNotBlank() && slug.length <= 256 &&
        slug.none(Char::isISOControl) && slug !in reported && slug !in customIds

    fun hasActions(row: ModelRow, allowMove: Boolean): Boolean {
        if (access.favorites || canEdit(row)) return true
        if (!access.lists || row.missing) return false
        if (row.model.slug in builtIn) return true
        return allowMove && rows.any { it !== row && !it.missing && it.group == row.group }
    }

    fun visibility(row: ModelRow): JsonObject? {
        if (!access.lists || row.model.slug !in builtIn) return null
        return patch {
            putJsonArray("setModelsHidden") {
                addJsonObject { put("provider", id); put("model", row.model.slug); put("hidden", !row.hidden) }
            }
        }
    }

    fun favorite(row: ModelRow): JsonObject? {
        if (!access.favorites) return null
        return patch { favorites(row) }
    }

    private fun JsonObjectBuilder.favorites(row: ModelRow) {
        put("setModelFavorites", favorites.favoriteChanges(id, row.model.slug, !row.favorite))
    }

    /** A search result cannot safely be moved relative to a row the user cannot see. */
    fun move(row: ModelRow, offset: Int): JsonObject? {
        if (!access.lists || row.missing || offset == 0) return null
        val from = rows.indexOf(row)
        val to = from + offset
        val other = rows.getOrNull(to) ?: return null
        if (from < 0 || other.group != row.group || other.missing) return null
        val moved = rows.mapTo(ArrayList()) { it.model.slug }
        moved.add(to, moved.removeAt(from))
        val kept = moved.toHashSet()
        return patch { order(moved + order.filterNot { it in kept }) }
    }

    private fun JsonObjectBuilder.order(slugs: List<String>) {
        putJsonObject("setProviderModelOrder") {
            put("provider", id)
            put("modelOrder", JsonArray(slugs.map(::JsonPrimitive)))
        }
    }

    fun resetOrder(): JsonObject? = if (access.lists && order.isNotEmpty()) patch { order(emptyList()) } else null

    fun save(slug: String, label: String, editing: ModelRow?): JsonObject? {
        if (editing == null) {
            if (!canAdd(slug)) return null
        } else if (editing.model.slug != slug || !canEdit(editing)) return null
        val existing = custom.firstOrNull { it.customId() == slug }.obj()
        val entry = buildJsonObject {
            existing?.forEach { (key, value) -> if (key != "name") put(key, value) }
            put("slug", slug)
            if (label.isNotBlank() && label != slug) put("name", label)
        }
        val setting = if (entry.size == 1) JsonPrimitive(slug) else entry
        val next = if (editing == null) custom + setting else custom.map { if (it.customId() == slug) setting else it }
        return mutate(next)
    }

    fun remove(row: ModelRow): JsonObject? {
        if (!canEdit(row)) return null
        val slug = row.model.slug
        return mutate(custom.filterNot { it.customId() == slug }, buildJsonObject {
            if (access.lists && slug in order) order(order - slug)
            if (access.favorites && row.favorite) favorites(row)
        })
    }

    private fun patch(content: JsonObjectBuilder.() -> Unit) =
        buildJsonObject { putJsonObject("patch", content) }

    private fun mutate(next: List<JsonElement>, patch: JsonObject = JsonObject(emptyMap())) = buildJsonObject {
        put("patch", patch)
        putJsonObject("providerInstanceMutation") {
            put("operation", "upsert")
            put("instanceId", id)
            putJsonObject("instance") {
                put("driver", provider.driver)
                saved?.forEach { (key, value) -> put(key, value) }
                putJsonObject("config") {
                    saved?.get("config").obj()?.forEach { (key, value) -> put(key, value) }
                    put("customModels", JsonArray(next))
                }
            }
        }
    }
}

internal fun Machine.modelProviders(): List<ServerProvider> {
    if (!ready || !may(Scope.ProvidersManage)) return emptyList()
    val allowed = allowedDrivers()
    val instances = settings["providerInstances"].obj().orEmpty()
    val favorites = settings["favorites"].arr().orEmpty().mapNotNullTo(HashSet()) { it.obj()?.get("provider").str() }
    return config?.providers.orEmpty().filter { provider ->
        (allowed == null || provider.driver in allowed) &&
            (provider.models.isNotEmpty() || provider.instanceId in instances || provider.instanceId in favorites)
    }
}

internal fun Machine.modelsFor(id: String): ProviderModels? {
    val provider = modelProviders().find { it.instanceId == id } ?: return null
    val policy = policy
    fun unlocked(path: String) = may(Scope.SettingsWrite) && policy?.locks(path) != true
    val saved = settings["providerInstances"].obj()?.get(id).obj()
    val config = saved?.get("config").obj()
    val access = ModelAccess(
        lists = "providerModelPreferences" in settings && unlocked("providerModelPreferences.$id"),
        favorites = "favorites" in settings && unlocked("favorites"),
        custom = provider.driver != "antigravity" && "providerInstances" in settings &&
            (saved == null || saved["driver"].str() == provider.driver) &&
            (saved?.get("config") == null || config != null) &&
            (config?.get("customModels") == null || config["customModels"].arr() != null) &&
            unlocked("providerInstances.$id"),
    )
    return ProviderModels(provider, settings, access)
}
