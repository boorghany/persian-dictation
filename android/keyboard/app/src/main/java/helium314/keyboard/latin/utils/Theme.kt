// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

import android.content.res.AssetManager
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import helium314.keyboard.keyboard.KeyboardTypeface
import helium314.keyboard.latin.R

@Composable
fun Theme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colorScheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(LocalContext.current)
        else dynamicLightColorScheme(LocalContext.current)
    } else {
        // todo (later): more colors
        if (dark) darkColorScheme(
            primary = colorResource(R.color.accent),
        )
        else lightColorScheme(
            primary = colorResource(R.color.accent)
        )
    }
    // Persian Dictation: Vazirmatn (or the user's own font) everywhere, with a type scale and line heights for Persian
    val assets = LocalContext.current.assets
    val typography = remember(assets) { persianTypography(KeyboardTypeface.customFontFamily() ?: vazirmatn(assets)) }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = typography,
        //shapes = Shapes(),
        content = content
    )
}

/** Persian Dictation: the bundled Vazirmatn (assets/fonts, SIL OFL 1.1). */
fun vazirmatn(assets: AssetManager) = FontFamily(
    Font("fonts/Vazirmatn-Regular.ttf", assets, FontWeight.Normal),
    Font("fonts/Vazirmatn-Medium.ttf", assets, FontWeight.Medium),
    Font("fonts/Vazirmatn-Bold.ttf", assets, FontWeight.Bold),
)

/** Persian Dictation: body, label and title lines at 1.6 × the size, headlines and display at 1.35 ×. */
private fun persianTypography(family: FontFamily): Typography {
    val m3 = Typography()
    fun TextStyle.text(size: Int, weight: FontWeight? = fontWeight, factor: Float = 1.6f) =
        copy(fontFamily = family, fontSize = size.sp, fontWeight = weight, lineHeight = (size * factor).sp)
    fun TextStyle.withFamily(factor: Float): TextStyle {
        val size: TextUnit = fontSize
        return copy(fontFamily = family, lineHeight = (size.value * factor).sp)
    }
    return Typography(
        displayLarge = m3.displayLarge.withFamily(1.35f),
        displayMedium = m3.displayMedium.text(30, FontWeight.Bold, 1.35f),
        displaySmall = m3.displaySmall.withFamily(1.35f),
        headlineLarge = m3.headlineLarge.withFamily(1.35f),
        headlineMedium = m3.headlineMedium.text(24, FontWeight.Bold, 1.35f),
        headlineSmall = m3.headlineSmall.withFamily(1.35f),
        titleLarge = m3.titleLarge.text(20, FontWeight.Bold),
        titleMedium = m3.titleMedium.text(16, FontWeight.Medium),
        titleSmall = m3.titleSmall.text(14, FontWeight.Medium),
        bodyLarge = m3.bodyLarge.text(16),
        bodyMedium = m3.bodyMedium.text(14),
        bodySmall = m3.bodySmall.text(13),
        labelLarge = m3.labelLarge.text(14, FontWeight.Medium),
        labelMedium = m3.labelMedium.withFamily(1.6f),
        labelSmall = m3.labelSmall.withFamily(1.6f),
    )
}

const val previewDark = true
