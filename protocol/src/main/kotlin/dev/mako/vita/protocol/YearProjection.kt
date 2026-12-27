package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

/**
 * Older hosts have no annual summary. Keep only the counters' inputs from each narrow projection,
 * dropping the RPC response before asking for the next batch. Never inspect a message, title or path.
 */
class YearProjection(config: ServerConfig) {
    private val providers = config.providers.associateBy { it.instanceId }
    private val names = config.providers.associate { provider ->
        provider.instanceId to provider.models.filterNot { it.isCustom }.associate { it.slug to it.name }
    }
    private val models = LinkedHashMap<String, Int>()
    private val threads = ArrayList<JsonElement>()
    private val prompts = ArrayList<JsonElement>()
    private val tasks = ArrayList<JsonElement>()
    private val settled = ArrayList<JsonElement>()
    private val turns = ArrayList<JsonElement>()

    private fun model(provider: String?, id: String?): Int? {
        val known = names[provider] ?: return null
        val name = known[id] ?: return null
        return models.getOrPut(name) { models.size }
    }

    /** Refuse a host that ignores projection fields, before requesting a second thread. */
    fun read(thread: ThreadShell, projection: JsonObject?) {
        val runs = projection?.let {
            require(it["turnItems"].arr().isNullOrEmpty() && it["visibleTurnItems"].arr().isNullOrEmpty())
            requireNotNull(it["runs"].arr())
        }
        val index = threads.size
        threads += JsonPrimitive(thread.id)
        thread.settledAt?.takeIf { it in RecapYear.start until RecapYear.end }?.let {
            settled.add(tuple(index, it))
        }
        fun turn(start: Long?, end: Long?) {
            if (start != null && end != null && end in RecapYear.compared until RecapYear.end && start < end) {
                turns.add(tuple(index, start, end))
            }
        }
        if (runs == null) {
            turn(thread.latestRunStartedAt, thread.latestRunCompletedAt)
            return
        }
        val running = HashMap<String, Int>()
        for (row in runs) {
            val run = row.obj() ?: continue
            turn(run["startedAt"].time(), run["completedAt"].time())
            val account = run["providerInstanceId"].str()
            val id = run["modelSelection"].obj()?.get("model").str()
            val model = model(account, id)
            if (model != null) run["id"].str()?.let { running[it] = model }
            val at = run["requestedAt"].time()?.takeIf { it in RecapYear.start until RecapYear.end } ?: continue
            // Only a bare UUID belongs to a person. Scheduled jobs and helper runs have prefixed IDs.
            if (!UserId.matches(run["userMessageId"].str().orEmpty())) continue
            prompts += buildJsonObject {
                put("t", index)
                put("at", at)
                providers[account]?.driver?.let { put("f", it) }
                if (model != null) put("m", model)
            }
        }
        for (row in projection["subagents"].arr().orEmpty()) {
            val task = row.obj() ?: continue
            val at = task["completedAt"].time()?.takeIf { it in RecapYear.start until RecapYear.end } ?: continue
            if (task["origin"].str() != "app_owned") continue
            tasks += buildJsonObject {
                put("t", index)
                put("at", at)
                running[task["runId"].str()]?.let { put("from", it) }
                val driver = task["driver"].str()
                val instance = providers.values.firstOrNull { it.driver == driver }?.instanceId
                model(instance, task["model"].str())?.let { put("to", it) }
            }
        }
    }

    fun history(): JsonObject = buildJsonObject {
        put("threads", JsonArray(threads))
        put("models", JsonArray(models.keys.map { name -> buildJsonObject { put("name", name) } }))
        put("prompts", JsonArray(prompts))
        put("settled", JsonArray(settled))
        put("turns", JsonArray(turns))
        put("tasks", JsonArray(tasks))
    }

    private fun tuple(index: Int, vararg times: Long): JsonArray = JsonArray(listOf(JsonPrimitive(index)) + times.map(::JsonPrimitive))
    private fun JsonElement?.time(): Long? = str()?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

    private companion object {
        val UserId = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)
    }
}
