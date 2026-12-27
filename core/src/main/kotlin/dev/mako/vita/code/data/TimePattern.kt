package dev.mako.vita.code.data

import android.text.format.DateFormat
import java.util.Locale

/** How [locale] writes [skeleton]. Its `j` is an hour of the phone's own 12 or 24 hour clock, which Android leaves to the language. */
fun timePattern(skeleton: String, locale: Locale = Locale.getDefault()): String =
    DateFormat.getBestDateTimePattern(locale, skeleton.replace("j", if (DateFormat.is24HourFormat(Language.context)) "H" else "h"))
