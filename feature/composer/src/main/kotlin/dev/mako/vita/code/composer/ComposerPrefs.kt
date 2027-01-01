package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.pref
import dev.mako.vita.protocol.CatalogModel
import dev.mako.vita.protocol.CatalogProvider
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.TaskPlace
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** A new task as it was sent, to use its words again. [project] is `computer/project`. */
@Serializable
internal data class SentPrompt(val text: String, val project: String)

/** What this phone remembers about how its owner likes to work. */
internal object ComposerPrefs {
    /** The last model used on each machine. */
    val lastModel = pref("composerLastModel", emptyMap<String, ModelSelection>())

    /** The options last chosen for each model, by `instance:model`. */
    val options = pref("composerModelOptions", emptyMap<String, JsonElement>())
    val lastPlace = pref<TaskPlace?>("composerLastPlace", null)

    val sentPrompts = pref("composerSentPrompts", emptyList<SentPrompt>())

    fun remember(prefs: Prefs, prompt: SentPrompt) {
        if (prompt.text.isBlank() || prompt.text.length > 4_000) return
        prefs[sentPrompts] = (listOf(prompt) + prefs[sentPrompts].filter { it.text != prompt.text }).take(40)
    }

    /** Set once the user was told that some models listen to recordings themselves. */
    val audioHint = pref("composerAudioHint", false)

    /** Set once the user has polished by holding Send, or put the hint away. */
    val holdHint = pref("composerHoldHint", false)

    /** Projects in which Polish writes in English, whatever language the user writes in: a repository, or `computer/project`. */
    val styles = pref("composerPolishStyles", emptyMap<String, String>())
    val voicePolish = pref("composerVoicePolish", false)

    val englishProjects = pref("composerEnglishProjects", emptySet<String>())

    /** Set once the user has met that choice. */
    val englishHint = pref("composerEnglishHint", false)

    /** How long the first words of "Catch me up" take, in milliseconds. */
    val catchUpMs = pref("composerCatchUpMs", 9_000L)

    /** Side chats whose start got no answer, by draft: the command and the new thread's id. Trying again repeats them. */
    val unsureSideChats = pref("composerUnsureSideChats", emptyMap<String, List<String>>())

    fun remember(prefs: Prefs, environmentId: String, selection: ModelSelection) {
        prefs[lastModel] = prefs[lastModel] + (environmentId to selection)
        val key = "${selection.instanceId}:${selection.model}"
        val chosen = selection.options
        prefs[options] = if (chosen == null) prefs[options] - key else prefs[options] + (key to chosen)
    }

    /** How often each model was sent something, by `instance:model`. */
    val modelUse = pref("composerModelUse", emptyMap<String, Int>())

    /** The models something was sent to last, the newest first, by `instance:model`. */
    val recentModels = pref("composerRecentModels", emptyList<String>())

    fun count(prefs: Prefs, selection: ModelSelection?) {
        val key = "${selection?.instanceId ?: return}:${selection.model}"
        prefs[recentModels] = (listOf(key) + (prefs[recentModels] - key)).take(20)
        val next = prefs[modelUse] + (key to (prefs[modelUse][key] ?: 0) + 1)
        // Halved from time to time, so that new habits overtake old ones.
        prefs[modelUse] = if (next.getValue(key) < 60) next else next.mapValues { it.value / 2 }.filterValues { it > 0 }
    }

    /** A model with the options it was last used with. */
    fun recall(prefs: Prefs, instanceId: String, model: String) = ModelSelection(instanceId, model, prefs[options]["$instanceId:$model"])
}

/** Somebody was shown that holding Send polishes, so the message box does not explain it any more. */
fun polishShown(prefs: Prefs) { prefs[ComposerPrefs.holdHint] = true }

/** Models to ask the same once more, each with the options it was last used with: those somebody likes first, then all others by their agents. Without the one in use. */
class OtherModels internal constructor(val first: List<Pair<CatalogModel, ModelSelection>>, val all: Map<CatalogProvider, List<Pair<CatalogModel, ModelSelection>>>)

fun otherModels(prefs: Prefs, catalog: ModelCatalog, now: ModelSelection?, boundTo: String?): OtherModels {
    val used = catalog.model(now)?.key
    val offered = if (boundTo == null) catalog.providers else catalog.within(boundTo)
    fun List<CatalogModel>.others() = filter { it.key != used && it.unavailable == null && catalog.provider(it.instanceId)?.problem == null }.map { it to catalog.normalize(ComposerPrefs.recall(prefs, it.instanceId, it.slug)) }
    return OtherModels(
        catalog.shortlist(now, boundTo, prefs[ComposerPrefs.modelUse]).others(),
        offered.filter { !it.off && it.problem == null }.associateWith { agent -> agent.models.filter { !it.hidden }.others() }.filterValues { it.isNotEmpty() },
    )
}

/** Counts a model somebody chose, for what is offered first. */
fun modelChosen(prefs: Prefs, selection: ModelSelection) = ComposerPrefs.count(prefs, selection)
