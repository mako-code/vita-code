package dev.mako.vita.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

internal fun workJson(text: String): JsonElement = Json.parseToJsonElement(text)

internal fun workText(text: String): JsonElement = JsonPrimitive(text)

internal fun workItem(type: String, status: String = "completed"): TurnItem =
    TurnItem(id = "item", type = type, threadId = "thread", ordinal = 1, status = status, updatedAt = 1_790_812_800_000)

internal fun toolItem(output: JsonElement?, toolName: String = "screenshots", input: String = "{}"): TurnItem =
    workItem("dynamic_tool").copy(toolName = toolName, input = workJson(input), output = output)

internal fun workEntry(
    item: TurnItem,
    status: WorkStatus? = WorkStatus.Completed,
    label: String = "Read",
    toolTitle: String? = null,
    toolData: JsonElement? = null,
    command: String? = null,
    viewedImagePath: String? = null,
): WorkEntry = WorkEntry(
    id = item.id, createdAt = 0, label = label, tone = WorkTone.Tool, itemType = item.type, toolLifecycleStatus = status,
    command = command, toolTitle = toolTitle, toolData = toolData, viewedImagePath = viewedImagePath, item = item,
)
