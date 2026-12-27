package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What a tool call shows about itself besides its text. Icon and source are checked and safe to load. */
data class ExtractedToolActivityPresentation(
    val viewedImagePath: String? = null,
    val toolSurface: String? = null,
    val toolIcon: JsonObject? = null,
    val toolSource: JsonObject? = null,
)

private fun bounded(value: JsonElement?, max: Int): String? = value.toolText()?.takeIf { it.length <= max }

private fun pageUrl(value: JsonElement?): String? = bounded(value, 4096)?.toHttpUrlOrNull()?.toString()

private fun imageUrl(value: JsonElement?): String? {
    val raw = bounded(value, 4096) ?: return null
    return if (raw.startsWith("data:", ignoreCase = true)) "data:" + raw.substring(5) else raw.toHttpUrlOrNull()?.toString()
}

private fun fieldsOf(vararg fields: Pair<String, Any?>): JsonObject = JsonObject(
    buildMap {
        for ((key, value) in fields) when (value) {
            is String -> put(key, JsonPrimitive(value))
            is JsonElement -> put(key, value)
        }
    },
)

private val AppId = Regex("[A-Za-z0-9._-]+")

private fun nativeAppReference(value: JsonElement?): JsonObject? {
    val app = value.obj() ?: return null
    return when (app["_tag"].str()) {
        "app-id" -> bounded(app["appId"], 512)?.takeIf(AppId::matches)?.let { fieldsOf("_tag" to "app-id", "appId" to it) }
        "display-name" -> bounded(app["displayName"], 160)?.let { fieldsOf("_tag" to "display-name", "displayName" to it) }
        else -> null
    }
}

private fun activityIcon(value: JsonElement?): JsonObject? {
    val icon = value.obj() ?: return null
    return when (icon["_tag"].str()) {
        "website" -> pageUrl(icon["pageUrl"])?.let {
            fieldsOf(
                "_tag" to "website", "pageUrl" to it,
                "faviconUrl" to imageUrl(icon["faviconUrl"]), "faviconUrlDark" to imageUrl(icon["faviconUrlDark"]),
            )
        }
        "native-app" -> nativeAppReference(icon["app"])?.let { fieldsOf("_tag" to "native-app", "app" to it) }
        "themed-logo" -> imageUrl(icon["logoUrl"])?.let {
            fieldsOf("_tag" to "themed-logo", "logoUrl" to it, "logoUrlDark" to imageUrl(icon["logoUrlDark"]))
        }
        else -> null
    }
}

private fun activitySource(value: JsonElement?): JsonObject? {
    val source = value.obj() ?: return null
    val key = bounded(source["key"], 512) ?: return null
    val name = bounded(source["name"], 160) ?: return null
    val kind = source["kind"].str()?.takeIf { it == "browser" || it == "computer" || it == "integration" } ?: return null
    return fieldsOf("key" to key, "name" to name, "kind" to kind, "icon" to activityIcon(source["icon"]))
}

fun extractToolActivityPresentation(item: TurnItem): ExtractedToolActivityPresentation {
    val retained = activitySource(item.toolSource)
    val retainedKind = retained?.get("kind").str()
    val surface = item.toolSurface.str()?.takeIf { it == "browser" || it == "computer" }
        ?: retainedKind?.takeIf { it != "integration" }
        ?: if (item.type == "dynamic_tool") dynamicToolSurface(item.toolName, item.input) else null
    return ExtractedToolActivityPresentation(
        viewedImagePath = viewedImagePreviewPath(item.viewedImagePath),
        toolSurface = surface,
        toolIcon = activityIcon(item.toolIcon),
        toolSource = if (surface == "computer" && retainedKind != "computer") COMPUTER_USE_TOOL_SOURCE else retained,
    )
}
