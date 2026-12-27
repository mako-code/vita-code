package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Language
import androidx.compose.ui.graphics.Color
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.protocol.ComposerToken
import dev.mako.vita.protocol.letterEnd
import dev.mako.vita.protocol.letterStart
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.bool
import kotlinx.serialization.json.JsonObject

/** Icons only the composer draws, on the same 24-unit grid as [Icons]. */
internal object ComposerIcons {
    const val Queue = Icons.Queue
    const val Resume = Icons.Play
    const val Camera = Icons.Camera
    const val Key = Icons.Key
    /** An open book: something the agent can read up on. */
    const val Skill = Icons.Skill
    const val Agent = Icons.Model
    const val Quote = Icons.Quote
    const val Film = Icons.Film
    const val Sound = Icons.Sound
    const val Command = Icons.Command
    const val At = Icons.At
    const val Slash = Icons.Slash
    const val Missing = Icons.Missing
    const val Shield = Icons.Shield
    const val Undo = Icons.Undo
    const val Calendar = Icons.Calendar

    /** Lines of writing, the last of which finds its rhythm. */
    const val Polish = Icons.Polish

    /** Something to write with. */
    const val Help = Icons.Help

    /** Much, brought down to what matters. */
    const val CatchUp = Icons.CatchUp
    const val Reply = Icons.DraftReply
    const val Lines = Icons.Lines
    const val Up = Icons.ChevronUp
    const val Flip = Icons.Flip
}

/** What a chip shows: an icon, and a color only where the thing itself has a state. */
internal class ChipLook(val icon: String, val label: String, val color: Color?)

internal fun chipLook(token: ComposerToken, record: JsonObject?, colors: VitaColors): ChipLook {
    val icon = when (token.kind) {
        ComposerToken.Kind.File -> if (token.value.endsWith('/') || '.' !in token.label) Icons.Folder else Icons.File
        ComposerToken.Kind.Skill -> ComposerIcons.Skill
        ComposerToken.Kind.Model -> ComposerIcons.Agent
        ComposerToken.Kind.Quote -> ComposerIcons.Quote
        ComposerToken.Kind.Secret -> ComposerIcons.Key
        ComposerToken.Kind.Context -> when (token.contextKind) {
            "image" -> Icons.Image
            "file" -> Icons.File
            "terminal" -> Icons.Terminal
            "thread" -> Icons.Threads
            "environment" -> Icons.Machine
            "element", "preview-annotation" -> Icons.Globe
            "review-comment" -> if (record?.get("pullRequest") != null) Icons.PullRequest else if (record?.get("sectionId").str()?.startsWith("issue:") == true) Icons.Issue else Icons.Pencil
            "response" -> ComposerIcons.Quote
            "mention" -> Icons.File
            "skill" -> ComposerIcons.Skill
            else -> Icons.Link
        }
    }
    if (token.kind == ComposerToken.Kind.Context && record == null) return ChipLook(ComposerIcons.Missing, Language.resources.getString(R.string.composer_unavailable, token.label), colors.muted)
    val pull = record?.get("pullRequest").obj()
    val color = when {
        pull == null -> null
        pull["isDraft"].bool() == true -> colors.muted
        pull["state"].str() == "merged" -> colors.violet
        pull["state"].str() == "closed" -> colors.rose
        else -> colors.mint
    }
    val size = if (token.contextKind == "file" || token.contextKind == "image") record?.get("sizeBytes")?.toString()?.toLongOrNull() else null
    return ChipLook(icon, if (size != null) "${short(token.label)} ${formatBytes(size)}" else short(token.label), color)
}

/** Keeps the start and the ending of a long name, which is where names differ. */
internal fun short(name: String, max: Int = 30): String =
    if (name.length <= max) name else name.take(letterEnd(name, max * 3 / 5)).trimEnd() + "…" + name.drop(letterStart(name, name.length - (max * 2 / 5 - 1))).trimStart()
