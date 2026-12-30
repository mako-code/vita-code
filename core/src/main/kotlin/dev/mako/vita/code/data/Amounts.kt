package dev.mako.vita.code.data

import android.icu.text.CompactDecimalFormat
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

fun dollars(value: Double, locale: Locale = Locale.getDefault()): String = NumberFormat.getCurrencyInstance(locale).run {
    currency = Currency.getInstance("USD")
    // Beyond a thousand dollars the cents are noise.
    val digits = if (value >= 1000) 0 else 2
    minimumFractionDigits = digits
    maximumFractionDigits = digits
    if (value > 0 && value < 0.01) "<" + format(0.01) else format(value)
}

/** A shortened number: 950, 12.4K, 3.14M. */
fun tokens(value: Double, locale: Locale = Locale.getDefault()): String =
    CompactDecimalFormat.getInstance(locale, CompactDecimalFormat.CompactStyle.SHORT).apply { maximumSignificantDigits = 3 }.format(value)
