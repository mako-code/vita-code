package dev.mako.vita.protocol

import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

const val HTML_RENDER_TOOL_NAME = "html_render"
const val MCP_APP_OUTPUT_KEY = "t3McpApp"
const val HTML_RENDER_MIN_HEIGHT = 80
const val HTML_RENDER_MAX_HEIGHT = 2000

/** Only stops a page that grows with its frame. */
const val HTML_RENDER_MAX_FIT_HEIGHT = 20_000
const val HTML_RENDER_COLUMN_WIDTH = 728
private const val MaxTitle = 200
private const val MaxMeasuredHeights = 24

fun clampHtmlRenderHeight(height: Double): Int =
    floor(height + 0.5).coerceIn(HTML_RENDER_MIN_HEIGHT.toDouble(), HTML_RENDER_MAX_HEIGHT.toDouble()).toInt()

private fun readMeasuredHeights(value: JsonElement?): List<HtmlRenderReference.MeasuredHeight>? {
    val entries = value.arr() ?: return null
    if (entries.isEmpty() || entries.size > MaxMeasuredHeights) return null
    return entries.map { entry ->
        val pair = entry.arr()?.takeIf { it.size == 2 } ?: return null
        val width = pair[0].safeInteger()?.takeIf { it in 1..10_000 } ?: return null
        HtmlRenderReference.MeasuredHeight(width.toInt(), clampHtmlRenderHeight(pair[1].number() ?: return null))
    }.sortedBy { it.width }
}

fun readHtmlRenderReference(value: JsonElement?): HtmlRenderReference? {
    val fields = value.obj() ?: return null
    val attachmentId = fields["attachmentId"].str()?.takeIf { it.length in 1..256 } ?: return null
    val title = fields["title"].str() ?: return null
    val height = fields["height"].number() ?: return null
    return HtmlRenderReference(
        attachmentId,
        title.toolTrim().take(MaxTitle).ifEmpty { "HTML" },
        clampHtmlRenderHeight(height),
        readMeasuredHeights(fields["heights"]),
    )
}

/** Uses the taller neighbour, because a breakpoint can select either height. */
private fun measuredHeight(heights: List<HtmlRenderReference.MeasuredHeight>, width: Double): Int {
    val above = heights.indexOfFirst { it.width >= width }
    if (above == -1) return heights.last().height
    val low = if (heights[above].width.toDouble() == width) above else maxOf(0, above - 1)
    return maxOf(heights[low].height, heights[above].height)
}

/**
 * How tall the frame of a rendered page is at [width]. A page even a little taller than its frame
 * scrolls inside it, so the measured [contentHeight] of the live page wins once it is known.
 */
fun htmlRenderFrameHeight(reference: HtmlRenderReference, width: Double, contentHeight: Double? = null): Int {
    if (contentHeight != null) {
        return ceil(contentHeight).coerceIn(HTML_RENDER_MIN_HEIGHT.toDouble(), HTML_RENDER_MAX_FIT_HEIGHT.toDouble()).toInt()
    }
    val heights = reference.heights
    if (heights.isNullOrEmpty()) return reference.height
    val cap = if (measuredHeight(heights, HTML_RENDER_COLUMN_WIDTH.toDouble()) > reference.height) reference.height else HTML_RENDER_MAX_HEIGHT
    return clampHtmlRenderHeight(minOf(cap, measuredHeight(heights, width)).toDouble())
}

private val UnsafeFileName = Regex("[\\\\/:*?\"<>|\\p{Cc}]+")

fun htmlRenderFileName(title: String): String {
    val name = title.replace(UnsafeFileName, " ").collapseWorkSpace().toolTrim().take(120)
    return "${name.dropLastWhile { it.isHighSurrogate() }.toolTrim().ifEmpty { threadWords.page() }}.html"
}

const val MCP_APP_DEFAULT_HEIGHT = 320
private const val McpAppMinHeight = 80
private const val McpAppMaxHeight = 2000
private const val MaxDomains = 32
private const val MaxName = 256
private const val MaxResourceUri = 4096

/** Only origins with a scheme, so a policy cannot be widened. */
private val McpAppDomain =
    Regex("(?:https?|wss?)://(?:\\*\\.)?[a-z0-9-]+(?:\\.[a-z0-9-]+)*(?::[0-9]{1,5})?", RegexOption.IGNORE_CASE)

private fun readDomains(value: JsonElement?): List<String>? =
    value.arr()?.mapNotNull { entry -> entry.str()?.takeIf { it.length <= MaxName && McpAppDomain.matches(it) } }
        ?.take(MaxDomains)?.takeIf { it.isNotEmpty() }

private fun readMcpAppCsp(value: JsonElement?): McpAppReference.Csp? {
    val fields = value.obj() ?: return null
    return McpAppReference.Csp(
        readDomains(fields["connectDomains"]),
        readDomains(fields["resourceDomains"]),
        readDomains(fields["frameDomains"]),
        readDomains(fields["baseUriDomains"]),
    ).takeIf { it != McpAppReference.Csp() }
}

private fun readMcpAppPermissions(value: JsonElement?): McpAppReference.Permissions? {
    val fields = value.obj() ?: return null
    return McpAppReference.Permissions(
        camera = fields["camera"] is JsonObject,
        microphone = fields["microphone"] is JsonObject,
        geolocation = fields["geolocation"] is JsonObject,
        clipboardWrite = fields["clipboardWrite"] is JsonObject,
    ).takeIf { it != McpAppReference.Permissions() }
}

fun readMcpAppReference(value: JsonElement?): McpAppReference? {
    val fields = value.obj() ?: return null
    fun name(key: String) = fields[key].str()?.takeIf { it.length <= MaxName && it.toolText() != null }
    return McpAppReference(
        attachmentId = name("attachmentId") ?: return null,
        server = name("server") ?: return null,
        tool = name("tool") ?: return null,
        resourceUri = fields["resourceUri"].str()?.takeIf { it.length <= MaxResourceUri && it.startsWith("ui://") } ?: return null,
        csp = readMcpAppCsp(fields["csp"]),
        permissions = readMcpAppPermissions(fields["permissions"]),
        prefersBorder = fields["prefersBorder"]?.takeIf { it.str() == null }.bool(),
    )
}

/** Whether both show the same app. What the app may do is left out. */
fun mcpAppReferencesEqual(left: McpAppReference, right: McpAppReference): Boolean =
    left.attachmentId == right.attachmentId && left.server == right.server && left.tool == right.tool && left.resourceUri == right.resourceUri

private val NotInToolName = Regex("[^a-zA-Z0-9_-]")
private val Underscores = Regex("_+")

/** Claude Code names an MCP tool `mcp__<server>__<tool>`, with other characters replaced. */
internal fun claudeMcpToolName(server: String, tool: String): String {
    val part = server.replace(NotInToolName, "_")
    val prefix = if (server.startsWith("claude.ai ")) part.replace(Underscores, "_").removePrefix("_").removeSuffix("_") else part
    return "mcp__${prefix}__${tool.replace(NotInToolName, "_")}"
}

/** The value of the frame's `allow` attribute. */
fun mcpAppAllowAttribute(permissions: McpAppReference.Permissions?): String = listOfNotNull(
    "camera".takeIf { permissions?.camera == true },
    "microphone".takeIf { permissions?.microphone == true },
    "geolocation".takeIf { permissions?.geolocation == true },
    "clipboard-write".takeIf { permissions?.clipboardWrite == true },
).joinToString("; ")

fun clampMcpAppHeight(height: Double): Int =
    if (!height.isFinite()) MCP_APP_DEFAULT_HEIGHT
    else floor(height.coerceIn(McpAppMinHeight.toDouble(), McpAppMaxHeight.toDouble()) + 0.5).toInt()

private val NotInFileName = Regex("[^A-Za-z0-9_.-]+")

fun mcpAppFileName(reference: McpAppReference): String =
    "${reference.tool.replace(NotInFileName, "-").take(80).ifEmpty { "app" }}.html"
