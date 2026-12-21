// SPDX-FileCopyrightText: 2026 RepoShelf contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.x1wer.reposhelf.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import io.github.x1wer.reposhelf.ui.common.TextSize
import io.github.x1wer.reposhelf.ui.common.TextWeight

private val LightColors = lightColorScheme(
    primary = Color(0xFF1F5F8B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCFE6F5),
    onPrimaryContainer = Color(0xFF001E30),
    secondary = Color(0xFF52606D),
    tertiary = Color(0xFF6B5778),
    error = Color(0xFFBA1A1A),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF93CCF4),
    onPrimary = Color(0xFF00344F),
    primaryContainer = Color(0xFF004B70),
    onPrimaryContainer = Color(0xFFCFE6F5),
    secondary = Color(0xFFB9C8D7),
    tertiary = Color(0xFFD7BEE4),
    error = Color(0xFFFFB4AB),
)

/** A rendszer és az app saját szövegméret-szorzójának együttes felső korlátja: ennél nagyobb szöveg már nem fér el. */
internal const val MAX_COMBINED_FONT_SCALE = 3.0f

/**
 * A Material-tipográfia a választott vastagsággal (D-153): minden stílus legalább ilyen vastag. A címek, amelyek eleve
 * vastagabbak, nem vékonyodnak el.
 */
internal fun weightedTypography(weight: TextWeight, base: Typography = Typography()): Typography {
    val minimum = when (weight) {
        TextWeight.NORMAL -> return base
        TextWeight.SEMIBOLD -> FontWeight.SemiBold
        TextWeight.BOLD -> FontWeight.Bold
    }
    fun TextStyle.atLeast(): TextStyle = copy(fontWeight = maxOf(fontWeight ?: FontWeight.Normal, minimum))
    return base.copy(
        displayLarge = base.displayLarge.atLeast(), displayMedium = base.displayMedium.atLeast(), displaySmall = base.displaySmall.atLeast(),
        headlineLarge = base.headlineLarge.atLeast(), headlineMedium = base.headlineMedium.atLeast(), headlineSmall = base.headlineSmall.atLeast(),
        titleLarge = base.titleLarge.atLeast(), titleMedium = base.titleMedium.atLeast(), titleSmall = base.titleSmall.atLeast(),
        bodyLarge = base.bodyLarge.atLeast(), bodyMedium = base.bodyMedium.atLeast(), bodySmall = base.bodySmall.atLeast(),
        labelLarge = base.labelLarge.atLeast(), labelMedium = base.labelMedium.atLeast(), labelSmall = base.labelSmall.atLeast(),
    )
}

/** A rendszer betűmérete és az app saját szorzója együtt, a [MAX_COMBINED_FONT_SCALE] korláttal. */
internal fun combinedFontScale(systemFontScale: Float, size: TextSize): Float =
    (systemFontScale * size.factor).coerceAtMost(maxOf(systemFontScale, MAX_COMBINED_FONT_SCALE))

/**
 * Világos, sötét és rendszertéma (C. 22.2.). Android 12+ alatt kérésre a rendszer dinamikus színeit használja.
 * A választás a Beállításokban (D-132): `AppearanceSettings`. A szövegméret és -vastagság az app saját beállítása
 * (D-153): a méret a rendszer betűméretét szorozza, a vastagság a tipográfia minden stílusára érvényes.
 */
@Composable
fun RepoShelfTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    textSize: TextSize = TextSize.NORMAL,
    textWeight: TextWeight = TextWeight.NORMAL,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }
    val typography = remember(textWeight) { weightedTypography(textWeight) }
    val density = LocalDensity.current
    // Normál méretnél a rendszer saját sűrűség-objektuma marad (Android 14-től nemlineáris betűskálázással).
    val scaled = remember(density, textSize) {
        if (textSize == TextSize.NORMAL) density else Density(density.density, combinedFontScale(density.fontScale, textSize))
    }
    CompositionLocalProvider(LocalDensity provides scaled) {
        MaterialTheme(colorScheme = colorScheme, typography = typography, content = content)
    }
}
