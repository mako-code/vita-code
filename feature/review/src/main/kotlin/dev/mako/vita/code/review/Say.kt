package dev.mako.vita.code.review

import android.icu.text.ListFormatter
import android.text.format.Formatter
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import dev.mako.vita.code.data.Language
import dev.mako.vita.protocol.review.Forge
import java.text.NumberFormat

/** A sentence in the chosen language. Much of what is said here is said from a menu or a model, where nothing composes. */
internal fun say(@StringRes id: Int, vararg args: Any): String = Language.resources.getString(id, *args)

/** A sentence about [count] things. The formatted number is its first placeholder. */
internal fun sayCount(@PluralsRes id: Int, count: Int, vararg args: Any): String = Language.resources.getQuantityString(id, count, grouped(count), *args)

/** A headline with a number, which is only a lower bound while more of the list is to come. */
internal fun headline(@PluralsRes id: Int, count: Int, more: Boolean): String =
    Language.resources.getQuantityString(id, count, if (more) say(R.string.review_more_than, grouped(count)) else grouped(count))

/** One of two sentences: about [name], or about nobody in particular when there is none. */
internal fun sayNamed(@StringRes named: Int, @StringRes unnamed: Int, name: String?): String = if (name == null) say(unnamed) else say(named, name)

/** Hosts have their own word for a pull request, and other languages bend a sentence around it. */
internal fun Forge.say(@StringRes pull: Int, @StringRes merge: Int, @StringRes change: Int, vararg args: Any): String = say(pick(pull, merge, change), *args)

internal fun sayList(items: Collection<String>): String = ListFormatter.getInstance(Language.resources.configuration.locales[0]).format(items)

/** For what has a single line on its host, however it was typed or pasted. */
internal fun oneLine(text: String): String = text.replace(Regex("\\s*\\n\\s*"), " ")

internal fun grouped(number: Int): String = NumberFormat.getIntegerInstance().format(number)

internal fun bytes(count: Long): String = Formatter.formatShortFileSize(Language.context, count)
