package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put

/** A favorite saved by another client may use an alias that the provider no longer displays. */
data class ModelFavorite(val instance: String, val model: String, val savedAs: String)

fun modelFavorites(providers: List<ServerProvider>, settings: JsonObject?): List<ModelFavorite> =
    settings?.get("favorites").arr().orEmpty().mapNotNull { entry ->
        val favorite = entry.obj() ?: return@mapNotNull null
        val id = favorite["provider"].str() ?: return@mapNotNull null
        val saved = favorite["model"].str() ?: return@mapNotNull null
        val models = providers.find { it.instanceId == id }?.models.orEmpty()
        val slug = if (models.any { it.slug == saved }) saved else models.find { saved in it.aliases }?.slug ?: saved
        ModelFavorite(id, slug, saved)
    }

/** Turn off the model and all saved aliases together. Turning on needs only the canonical name. */
fun List<ModelFavorite>.favoriteChanges(instance: String, model: String, on: Boolean): JsonArray = buildJsonArray {
    val names = linkedSetOf(model)
    if (!on) for (star in this@favoriteChanges) {
        if (star.instance == instance && star.model == model) names += star.savedAs
    }
    for (name in names) addJsonObject {
        put("provider", instance)
        put("model", name)
        put("favorite", on)
    }
}
