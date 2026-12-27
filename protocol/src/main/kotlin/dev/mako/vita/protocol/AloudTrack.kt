package dev.mako.vita.protocol

import kotlin.math.exp
import kotlin.math.sqrt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject

/** A spoken word: its place in the text that was asked for, and seconds into the audio. */
@Serializable
data class AloudWord(val start: Int, val end: Int, val startSeconds: Double, val endSeconds: Double)

/** How loud the audio is around [seconds], from 0 to 1. */
@Serializable
data class AloudLevel(val seconds: Double, val level: Double)

@Serializable
data class AloudTimings(val words: List<AloudWord> = emptyList(), val levels: List<AloudLevel> = emptyList(), val done: Boolean = false, val durationSeconds: Double? = null)

/** A seek can land one MP3 frame before the word it was meant for. */
private const val WordStartSlack = 0.06

/** The words and the loudness of one stream of speech, as they arrive. */
class AloudTrack(private val text: String) {
    private val words = ArrayList<AloudWord>()
    private val levels = ArrayList<AloudLevel>()
    private var estimated = false
    val wordCount: Int @Synchronized get() = if (estimated) 0 else words.size
    val levelCount: Int @Synchronized get() = levels.size

    @Synchronized
    fun add(timings: AloudTimings) {
        words += timings.words
        levels += timings.levels
        val length = timings.durationSeconds
        if (timings.done && words.isEmpty() && length != null && length > 0) {
            words += estimate(text, length)
            estimated = true
        }
    }

    @Synchronized
    fun wordAt(seconds: Double): AloudWord? = words.getOrNull(words.lastAtOrBefore(seconds + WordStartSlack) { it.startSeconds })

    /** The nearest level, or silence past what has been measured. */
    @Synchronized
    fun levelAt(seconds: Double): Float {
        val at = levels.lastAtOrBefore(seconds) { it.seconds }
        val before = levels.getOrNull(at)
        val after = levels.getOrNull(at + 1)
        if (after == null) {
            val spacing = if (at > 0) levels[at].seconds - levels[at - 1].seconds else 0.0
            return if (before != null && seconds - before.seconds <= spacing) before.level.toFloat() else 0f
        }
        return (if (before == null || after.seconds - seconds < seconds - before.seconds) after else before).level.toFloat()
    }

    /** When the word at [at] starts. Null while that is unknown, or only guessed: a guess would skip or repeat words. */
    @Synchronized
    fun secondsAt(at: Int): Double? {
        if (estimated) return null
        val word = words.firstOrNull { it.end > at } ?: return null
        // One timing can span sentences that no space parts. Its start is then an earlier sentence's.
        return word.startSeconds.takeIf { word.start >= aloudWordAt(text, at).first }
    }
}

private inline fun <T> List<T>.lastAtOrBefore(value: Double, of: (T) -> Double): Int {
    var low = 0
    var high = size - 1
    while (low <= high) {
        val middle = (low + high) ushr 1
        if (of(this[middle]) <= value) low = middle + 1 else high = middle - 1
    }
    return high
}

private val notSpace = Regex("[^$ToolSpace]+")

/** Spreads the words over the audio by their length, with longer pauses after punctuation. */
private fun estimate(text: String, seconds: Double): List<AloudWord> {
    val found = notSpace.findAll(text).toList()
    val weights = found.map { it.value.length + 1 + if (it.value.last() in ".!?。！？") 4 else if (it.value.last() in ",;:，、；：") 2 else 0 }
    val total = weights.sum().toDouble()
    var elapsed = 0
    return found.mapIndexed { index, word ->
        val start = elapsed / total * seconds
        elapsed += weights[index]
        AloudWord(word.range.first, word.range.last + 1, start, elapsed / total * seconds)
    }
}

/** How often the loudness on screen moves. */
const val ALOUD_LEVEL_MS = 50
private const val LevelGain = 8
private val attack = exp(-ALOUD_LEVEL_MS / 75f)
private val release = exp(-ALOUD_LEVEL_MS / 200f)

/** From 0 to 1, for samples from -1 to 1 whose squares average [meanSquare]. */
fun aloudLevel(meanSquare: Double): Float = minOf(1.0, sqrt(meanSquare) * LevelGain).toFloat()

/** Quick to rise, slower to fall. */
fun smoothAloudLevel(previous: Float, target: Float): Float = target + (previous - target) * (if (target > previous) attack else release)

// Requests

const val AloudTextLimit = 32_000

/** [from] is where the audio should begin. What stands before it is only spoken for context. */
fun aloudRequest(text: String, model: String, voice: String, speed: Float, language: String, from: Int?): JsonObject = buildJsonObject {
    put("text", text)
    put("model", model)
    put("voice", voice)
    // As text and back, so 1.1 does not become 1.10000002.
    put("speed", speed.toString().toDouble())
    put("language", language)
    if (from != null) put("from", from)
}

fun aloudMathRequest(formulas: List<AloudFormula>, language: String): JsonObject = buildJsonObject {
    putJsonArray("formulas") { formulas.forEach { addJsonObject { put("tex", it.tex); put("display", it.display) } } }
    put("language", language)
}

/** What a machine offers for one provider, as far as playing needs it. */
data class AloudCatalog(val defaultModel: String, val error: String?, private val models: Map<String, Boolean?>, private val speedApplied: Boolean) {
    /** Whether the audio already has the chosen speed. Otherwise the player has to speed it up. */
    fun appliesSpeed(model: String): Boolean = models[model] ?: speedApplied
}

fun aloudCatalog(answer: JsonElement): AloudCatalog = answer.obj().let { catalog ->
    AloudCatalog(
        catalog?.get("defaultModel").str().orEmpty(), catalog?.get("error").str(),
        catalog?.get("models").arr().orEmpty().mapNotNull { it.obj() }.associate { it["id"].str().orEmpty() to it["speedAppliedByProvider"].bool() },
        catalog?.get("speedAppliedByProvider").bool() == true,
    )
}

private val providerNames = mapOf("xai" to "Grok TTS", "openrouter" to "OpenRouter", "elevenlabs" to "ElevenLabs")

/** Why speech could not be made. Servers send only the reason. */
fun aloudProblem(error: JsonObject?): String? {
    if (error?.get("_tag").str() != "SpeechSynthesisError") return null
    val provider = error?.get("provider").str()
    // The model on the computer needs no key and has no limits, so only two reasons can name it.
    val name = providerNames[provider]
    return when (error?.get("reason").str().takeIf { name != null || it == "missing-model" || it == "unreadable-key" }) {
        "missing-key" -> threadWords.speechMissingKey(name!!)
        "unreadable-key" -> if (name == null) threadWords.speechLockedKeyLocal() else threadWords.speechLockedKey(name)
        "key-changed" -> threadWords.speechKeyChanged(name!!)
        "rejected-key" -> threadWords.speechRejectedKey(name!!)
        "rate-limit" -> threadWords.speechRateLimit(name!!)
        "model-unavailable" -> threadWords.speechModelGone(name!!)
        "missing-model" -> threadWords.speechMissingModel()
        else -> if (name != null) threadWords.speechFailed(name) else if (provider == "local") threadWords.speechLocalFailed() else threadWords.speechServiceFailed()
    }
}
