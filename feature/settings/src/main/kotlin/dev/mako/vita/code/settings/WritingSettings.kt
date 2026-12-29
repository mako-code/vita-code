package dev.mako.vita.code.settings

import android.content.res.Resources
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.review.mergeMethodDetail
import dev.mako.vita.protocol.review.mergeMethodLabel
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal const val WritingStyleKey = "sourceControlWritingStyle"
internal const val GuidesKey = "reviewGuidesEnabled"
internal const val GuideInstructionsKey = "reviewGuideInstructions"
internal const val MergeMethodKey = "pullRequestMergeMethod"

/** What a project can have of its own here. Whether there are guides at all is up to its computer. */
internal val WritingKeys = setOf(WritingStyleKey, ModelSetting.Writer.key, ModelSetting.Guide.key, GuideInstructionsKey, MergeMethodKey)

internal val WritingSpots = setOf(
    Spot.MergeMethod, Spot.WritingStyle, Spot.WritingInstructions, Spot.WritingTemplates, Spot.WritingModel, Spot.Guides, Spot.GuideModel, Spot.GuideInstructions,
)

/** The methods T3 Code offers as a default. One set elsewhere, such as fast-forward, is shown besides them. */
internal val MergeMethods = listOf("squash", "merge", "rebase")

internal enum class StyleMode(val wire: String, val title: Int, val detail: Int) {
    Project("repo_conventions", R.string.writing_style_project, R.string.writing_style_project_detail),
    Conventional("conventional_commits", R.string.writing_style_conventional, R.string.writing_style_conventional_detail),
    Custom("custom", R.string.writing_style_custom, R.string.writing_style_custom_detail),
}

private const val ModePart = "mode"
private const val InstructionsPart = "customInstructions"
private const val TemplatesPart = "followChangeRequestTemplates"

/** What a server fills in for the parts it is not told. */
private val UsualStyle: Map<String, JsonElement> = mapOf(
    ModePart to JsonPrimitive(StyleMode.Project.wire), InstructionsPart to JsonPrimitive(""), TemplatesPart to JsonPrimitive(true),
)

/** The style [now] once some parts of it have changed. A computer takes parts, but a project keeps its style as a whole. */
internal fun styleAfter(now: JsonElement?, change: JsonElement): JsonElement =
    change.obj()?.let { JsonObject(UsualStyle + now.obj().orEmpty() + it) } ?: change

/** Two changes as one. Parts of the style add up, and of everything else the later one counts. */
internal fun joined(before: JsonObject, after: JsonObject): JsonObject =
    JsonObject(before + after.mapValues { (key, value) -> joined(key, before[key], value) })

internal fun joined(key: String, before: JsonElement?, after: JsonElement): JsonElement =
    if (key == WritingStyleKey && before is JsonObject && after is JsonObject) JsonObject(before + after) else after

/** How commits and pull requests are written. A part is null where places differ. */
internal data class WritingStyle(val mode: String?, val instructions: String?, val templates: Boolean?) {
    val takesInstructions: Boolean get() = mode == null || mode == StyleMode.Custom.wire
}

internal fun ScopeState.writingStyle(): WritingStyle {
    val all = targets.map { UsualStyle + it.effective[WritingStyleKey].obj().orEmpty() }
    fun shared(part: String): JsonElement? = all.map { it[part] }.distinct().singleOrNull()
    return WritingStyle(shared(ModePart).str(), shared(InstructionsPart).str(), shared(TemplatesPart).bool())
}

/** Servers from before the choice of a style keep a plain text here, and would refuse anything else. */
private fun ScopeState.knowStyle(): Boolean = know(WritingStyleKey) && targets.all { it.stored[WritingStyleKey] is JsonObject }

/** False only where no computer writes guides. */
private fun ScopeState.mayGuide(): Boolean = targets.any { it.stored[GuidesKey].bool() == true }

/** Whether there is a row for [spot] now. */
internal fun ScopeState.offersWriting(spot: Spot): Boolean = when (spot) {
    Spot.MergeMethod -> know(MergeMethodKey)
    Spot.WritingStyle, Spot.WritingTemplates -> knowStyle()
    Spot.WritingInstructions -> knowStyle() && writingStyle().takesInstructions
    Spot.WritingModel -> know(ModelSetting.Writer.key)
    Spot.Guides -> !projectSelected && know(GuidesKey)
    Spot.GuideModel -> mayGuide() && know(ModelSetting.Guide.key)
    Spot.GuideInstructions -> mayGuide() && know(GuideInstructionsKey)
    else -> false
}

/** What the row of one of [WritingSpots] is set to. */
@Composable
internal fun Spot.writingValue(state: ScopeState): String? {
    val mixed = stringResource(R.string.settings_mixed)
    @Composable fun text(saved: String?) = if (saved == null) mixed else stringResource(if (saved.isBlank()) R.string.settings_help_none else R.string.settings_branch_custom)
    return when (this) {
        Spot.MergeMethod -> Shared.of(state.targets, MergeMethodKey).let { if (it.mixed) mixed else it.value.str()?.let(::mergeMethodLabel) ?: stringResource(R.string.writing_merge_last) }
        Spot.WritingStyle -> state.writingStyle().mode.let { mode -> if (mode == null) mixed else StyleMode.entries.find { it.wire == mode }?.let { stringResource(it.title) } }
        Spot.WritingInstructions -> text(state.writingStyle().instructions)
        Spot.WritingTemplates -> state.writingStyle().templates?.let { onOff(it) } ?: mixed
        Spot.WritingModel -> state.modelValue(ModelSetting.Writer)
        Spot.GuideModel -> state.modelValue(ModelSetting.Guide)
        Spot.GuideInstructions -> text(Shared.of(state.targets, GuideInstructionsKey).let { if (it.mixed) null else it.value.str().orEmpty() })
        else -> null
    }
}

/** How a pull request is merged unless somebody picks another way. */
@Composable
internal fun MergeMethodRow(state: ScopeState, scope: SettingsScope) {
    if (!state.offersWriting(Spot.MergeMethod)) return
    val shared = Shared.of(state.targets, MergeMethodKey)
    val now = shared.value.str()
    val organization = state.targets.lockedBy(MergeMethodKey)
    val choices = listOf(Choice<String?>(null, stringResource(R.string.writing_merge_last), stringResource(R.string.writing_merge_last_detail))) +
        (MergeMethods + listOfNotNull(now)).distinct().map { Choice<String?>(it, mergeMethodLabel(it), mergeMethodDetail(it).takeIf { _ -> mergeMethodLabel(it) != it }) }
    PickRow(
        stringResource(Spot.MergeMethod.title), choices, now, shared.mixed, organization?.let { stringResource(R.string.settings_managed_by, it) },
        state.mayWrite() && organization == null, Modifier.spot(Spot.MergeMethod), open = true, unfolded = Spot.MergeMethod.isAim(),
    ) { scope.write(change(MergeMethodKey, it?.let(::JsonPrimitive) ?: JsonNull)) }
}

/** The parts of a page about the texts an agent writes for commits and pull requests. */
internal fun LazyListScope.writing(text: Resources, state: ScopeState, scope: SettingsScope) {
    if (state.offersWriting(Spot.WritingStyle) || state.offersWriting(Spot.WritingModel)) section("commits", text.getString(R.string.writing_group)) {
        if (state.offersWriting(Spot.WritingStyle)) StyleSettings(state, scope)
        ModelSettingRow(ModelSetting.Writer, state, scope)
    }
    if (listOf(Spot.Guides, Spot.GuideModel, Spot.GuideInstructions).any(state::offersWriting)) section("guides", text.getString(R.string.writing_guides_group)) {
        if (state.offersWriting(Spot.Guides)) Setting(Spot.Guides, state, scope)
        Reveal(state.offersWriting(Spot.GuideModel)) { ModelSettingRow(ModelSetting.Guide, state, scope) }
        Reveal(state.offersWriting(Spot.GuideInstructions)) {
            Column(Modifier.spot(Spot.GuideInstructions).padding(top = 10.dp)) {
                DraftField(state, scope, GuideInstructionsKey, stringResource(Spot.GuideInstructions.title), stringResource(R.string.writing_guide_instructions_hint), singleLine = false)
            }
        }
    }
}

@Composable
private fun StyleSettings(state: ScopeState, scope: SettingsScope) {
    val style = state.writingStyle()
    val organization = state.targets.lockedBy(WritingStyleKey)
    val managed = organization?.let { stringResource(R.string.settings_managed_by, it) }
    val may = state.mayWrite() && organization == null
    PickRow(
        stringResource(Spot.WritingStyle.title), StyleMode.entries.map { Choice(it.wire, stringResource(it.title), stringResource(it.detail)) }, style.mode, style.mode == null,
        managed, may, Modifier.spot(Spot.WritingStyle), unfolded = Spot.WritingStyle.isAim(),
    ) { scope.write(change(WritingStyleKey, change(ModePart, JsonPrimitive(it)))) }
    Reveal(style.takesInstructions) {
        Column(Modifier.spot(Spot.WritingInstructions).padding(top = 10.dp)) {
            DraftField(
                state, scope, WritingStyleKey, stringResource(Spot.WritingInstructions.title),
                stringResource(if (style.mode == null) R.string.writing_instructions_mixed else R.string.writing_instructions_hint), singleLine = false, saved = style.instructions,
            ) { typed ->
                // Where places differ, whoever writes instructions wants them used. Otherwise the style stays what it is, as
                // the field also saves while it goes away because another style was chosen.
                JsonObject(change(InstructionsPart, JsonPrimitive(typed)) + if (style.mode == null) change(ModePart, JsonPrimitive(StyleMode.Custom.wire)) else emptyMap())
            }
        }
    }
    SwitchRow(stringResource(Spot.WritingTemplates.title), style.templates, managed ?: stringResource(R.string.writing_templates_detail), may, Modifier.spot(Spot.WritingTemplates)) {
        scope.write(change(WritingStyleKey, change(TemplatesPart, JsonPrimitive(it))))
    }
}
