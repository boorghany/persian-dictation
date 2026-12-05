// SPDX-License-Identifier: GPL-3.0-only
// Persian Dictation: numbers in the settings follow the UI language (۰–۹ and ٪ in Persian, 0–9 and % in English).
package helium314.keyboard.latin.utils

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.os.ConfigurationCompat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.util.Locale

private fun Configuration.firstLocale(): Locale = ConfigurationCompat.getLocales(this)[0] ?: Locale.getDefault()

/** This number written with the digits of the current UI language, without grouping. */
@Composable
fun Int.localDigits(): String = localDigits(LocalConfiguration.current.firstLocale())

fun Int.localDigits(locale: Locale): String =
    NumberFormat.getInstance(locale).apply { isGroupingUsed = false }.format(this)

/** Replaces the ASCII digits (and a percent sign) in a value label with those of the current UI language. */
@Composable
fun String.withLocalDigits(): String = withLocalDigits(LocalConfiguration.current.firstLocale())

fun String.withLocalDigits(locale: Locale): String {
    val symbols = DecimalFormatSymbols.getInstance(locale)
    val zero = symbols.zeroDigit
    if (zero == '0') return this
    val sb = StringBuilder(length)
    for (c in this) {
        sb.append(
            when (c) {
                in '0'..'9' -> zero + (c - '0')
                '%' -> symbols.percent
                '.' -> symbols.decimalSeparator
                else -> c
            }
        )
    }
    return sb.toString()
}
