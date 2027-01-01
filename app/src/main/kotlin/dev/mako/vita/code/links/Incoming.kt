package dev.mako.vita.code.links

import dev.mako.vita.protocol.ConnectWords
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import dev.mako.vita.protocol.LinkTarget
import dev.mako.vita.protocol.readLink
import java.security.MessageDigest

/** What another app, a notification, a shortcut or a widget asked for. */
sealed interface Incoming {
    data object Idea : Incoming
    data class Preview(val token: String, val fallback: LinkTarget.Thread) : Incoming
    data class Follow(val target: LinkTarget) : Incoming
    /** [target] is what was picked in Android's share sheet, when that was more than the app. */
    data class Share(val text: String, val files: List<Uri>, val target: String? = null) : Incoming {
        /** The same things shared again lead to the same draft. */
        val key: String = MessageDigest.getInstance("SHA-256")
            .digest((listOf(text) + files.map { it.toString() }).joinToString("\u0000").toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }
    }
}

private const val Used = "dev.mako.vita.code.USED"

/** Reads an intent once. Android hands the same one back when the app returns from Recents. */
fun Intent.takeIncoming(): Incoming? {
    if (getBooleanExtra(Used, false) || flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    val incoming = when (action) {
        dev.mako.vita.code.widget.IdeaWidget.Action -> Incoming.Idea
        "dev.mako.vita.code.OPEN_PREVIEW" -> dataString?.let { link ->
            (readLink(link) as? LinkTarget.Thread)?.let { Incoming.Preview(getStringExtra("page").orEmpty(), it) }
        }
        Intent.ACTION_VIEW -> dataString?.let { Incoming.Follow(readLink(it) ?: LinkTarget.Refused(ConnectWords.current.nowhere())) }
        Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> share()
        else -> null
    }
    putExtra(Used, true)
    return incoming
}

private fun Intent.share(): Incoming? {
    val files = if (action == Intent.ACTION_SEND_MULTIPLE) {
        IntentCompat.getParcelableArrayListExtra(this, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
    } else {
        listOfNotNull(IntentCompat.getParcelableExtra(this, Intent.EXTRA_STREAM, Uri::class.java))
    }.filter { it.scheme == "content" }
    val text = getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim().orEmpty()
    // A shared T3 Code link is meant to be followed.
    if (files.isEmpty()) readLink(text)?.let { return Incoming.Follow(it) }
    val subject = getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
    val whole = if (subject.isNotEmpty() && text.isNotEmpty() && subject !in text) "$subject\n$text" else text.ifEmpty { subject }
    return if (whole.isEmpty() && files.isEmpty()) null else Incoming.Share(whole, files, getStringExtra(Intent.EXTRA_SHORTCUT_ID))
}
