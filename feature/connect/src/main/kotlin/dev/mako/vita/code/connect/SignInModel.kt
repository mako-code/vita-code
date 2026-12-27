package dev.mako.vita.code.connect

import dev.mako.vita.protocol.ConnectWords
import android.content.res.Resources
import dev.mako.vita.protocol.ClerkException
import java.io.IOException

internal const val CodeLength = 6

/** The code from something copied, when that is all it holds or it says it is a code. */
internal fun codeIn(text: CharSequence?): String? {
    val whole = text?.toString()?.trim() ?: return null
    if (whole.length > 400) return null
    val bare = whole.filterNot { it == ' ' || it == '-' }
    if (bare.length == CodeLength && bare.all(Char::isDigit)) return bare
    if (!whole.contains("code", ignoreCase = true)) return null
    return Regex("""(?<!\d)\d{6}(?!\d)""").findAll(whole).map { it.value }.toSet().singleOrNull()
}

internal fun looksLikeEmail(text: String): Boolean = Regex("""[^\s@]+@[^\s@]+\.[^\s@]+""").matches(text.trim())

/** What went wrong, in words that lead somewhere. */
internal fun signInProblem(error: IOException, text: Resources): String = when (error) {
    is ClerkException -> when (error.code) {
        "form_identifier_not_found" -> text.getString(R.string.connect_no_account)
        "form_param_format_invalid", "form_param_nil" -> text.getString(R.string.connect_bad_email)
        "form_code_incorrect" -> text.getString(R.string.connect_wrong_code)
        "verification_expired" -> text.getString(R.string.connect_old_code)
        "verification_failed" -> text.getString(R.string.connect_spent_code)
        "too_many_requests", "user_locked" -> text.getString(R.string.connect_too_many_tries)
        "strategy_not_available", "strategy_for_user_invalid" -> text.getString(R.string.connect_no_email_code)
        else -> error.message ?: ConnectWords.current.accountTrouble(error.status)
    }
    else -> text.getString(R.string.connect_no_service)
}

/** Trying the same code again cannot help after these. */
internal val IOException.wrongCode: Boolean
    get() = this is ClerkException && code in setOf("form_code_incorrect", "verification_expired", "verification_failed")
