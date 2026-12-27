package dev.mako.vita.code.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import dev.mako.vita.code.ui.theme.VitaColors
import java.net.URLEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The app's colors under the names that pages made by agents use. */
data class PageTheme(val dark: Boolean, val variables: Map<String, String>) {
    val appearance: String get() = if (dark) "dark" else "light"

    private val json: JsonObject get() = JsonObject(variables.mapValues { JsonPrimitive(it.value) })

    /** Goes behind a page's address, so its first frame already has the right colors. */
    val fragment: String
        get() {
            val theme = buildJsonObject {
                put("appearance", appearance)
                put("variables", json)
            }
            return "#t3-theme=" + URLEncoder.encode(theme.toString(), "UTF-8").replace("+", "%20")
        }

    /** Tells an open page about new colors. */
    val message: JsonObject
        get() = buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", "ui/notifications/host-context-changed")
            put("params", buildJsonObject {
                put("theme", appearance)
                put("styles", buildJsonObject { put("variables", json) })
            })
        }

    /** What the server previews a page with. It takes colors only. */
    val preview: JsonObject
        get() = buildJsonObject {
            put("appearance", appearance)
            put("colors", JsonObject(variables.filterValues(PreviewColor::matches).mapValues { JsonPrimitive(it.value) }))
        }

    /** The same colors under the names of the MCP Apps standard. */
    val appVariables: JsonObject
        get() = JsonObject(AppNames.mapNotNull { (name, own) -> variables[own]?.takeIf { it.isNotEmpty() }?.let { name to JsonPrimitive(it) } }.toMap())
}

private val PreviewColor = Regex("(?:#[0-9a-f]{3,8}|[a-z]+|(?:rgba?|hsla?|oklch|oklab|lch|lab|hwb|color)\\([a-z0-9.,%+ /-]+\\))", RegexOption.IGNORE_CASE)

private val AppNames = listOf(
    "--color-background-primary" to "--background",
    "--color-background-secondary" to "--card",
    "--color-background-tertiary" to "--muted",
    "--color-background-inverse" to "--foreground",
    "--color-background-info" to "--info",
    "--color-background-danger" to "--destructive-surface",
    "--color-background-warning" to "--warning-surface",
    "--color-text-primary" to "--foreground",
    "--color-text-secondary" to "--muted-foreground",
    "--color-text-tertiary" to "--muted-foreground",
    "--color-text-inverse" to "--background",
    "--color-text-info" to "--info-foreground",
    "--color-text-danger" to "--destructive-foreground",
    "--color-text-success" to "--success-foreground",
    "--color-text-warning" to "--warning-foreground",
    "--color-border-primary" to "--border",
    "--color-border-secondary" to "--input",
    "--color-border-danger" to "--destructive",
    "--color-ring-primary" to "--ring",
    "--font-sans" to "--font-sans",
    "--font-mono" to "--font-mono",
    "--border-radius-md" to "--radius",
)

private const val SansFont = "-apple-system, BlinkMacSystemFont, \"Segoe UI\", system-ui, sans-serif"
private const val MonoFont = "\"SF Mono\", \"SFMono-Regular\", Menlo, Consolas, \"Liberation Mono\", monospace"

private fun Color.css(): String {
    fun part(value: Float) = (value * 255 + 0.5f).toInt().coerceIn(0, 255)
    return "#%02x%02x%02x".format(part(red), part(green), part(blue))
}

/** The readable one of black and white on this color. */
private fun Color.opposite(): Color = if (contrastOf(this, Color.White) >= contrastOf(this, Color.Black)) Color.White else Color.Black

fun pageTheme(colors: VitaColors): PageTheme {
    fun surface(color: Color) = color.copy(alpha = 0.14f).compositeOver(colors.ground)
    // The brand color of a page is a color, so charts and links stay apart from the text.
    val accent = colors.iris
    // Said on the page itself, on a card and on a tint of its own color.
    fun said(color: Color) = color.readableOn(colors.ink, listOf(colors.ground, colors.raised, surface(color)))
    val shown = linkedMapOf(
        "--background" to colors.ground,
        "--foreground" to colors.ink,
        "--muted" to colors.lifted,
        "--muted-foreground" to colors.muted.readableOn(colors.ink, listOf(colors.ground, colors.raised, colors.lifted)),
        "--card" to colors.raised,
        "--card-foreground" to colors.ink,
        "--popover" to colors.raised,
        "--popover-foreground" to colors.ink,
        "--secondary" to colors.lifted,
        "--secondary-foreground" to colors.ink,
        "--border" to colors.line,
        "--input" to colors.line,
        "--ring" to accent,
        "--primary" to colors.accent,
        "--primary-foreground" to colors.onAccent,
        "--accent" to accent,
        "--accent-foreground" to accent.opposite(),
        "--accent-surface" to surface(accent),
        "--accent-surface-foreground" to said(accent),
        "--destructive" to colors.rose,
        "--destructive-foreground" to said(colors.rose),
        "--destructive-surface" to surface(colors.rose),
        "--warning" to colors.amber,
        "--warning-foreground" to said(colors.amber),
        "--warning-surface" to surface(colors.amber),
        "--success" to colors.mint,
        "--success-foreground" to said(colors.mint),
        "--info" to colors.iris,
        "--info-foreground" to said(colors.iris),
        "--code-background" to colors.raised,
        "--code-foreground" to colors.ink,
        "--chart-1" to accent,
        "--chart-2" to colors.mint,
        "--chart-3" to colors.amber,
        "--chart-4" to colors.violet,
        "--chart-5" to colors.rose,
        "--chart-6" to colors.silver,
    )
    return PageTheme(colors.dark, shown.mapValues { it.value.css() } + mapOf("--radius" to "0.625rem", "--font-sans" to SansFont, "--font-mono" to MonoFont))
}
