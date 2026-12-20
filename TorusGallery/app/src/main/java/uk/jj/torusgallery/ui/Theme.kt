// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import uk.jj.torusgallery.data.Prefs

/** The "Safe" pill keeps the green it has in Plainshot, whatever the theme. */
val Mint = Color(0xFF5EDFB0)
val MintInk = Color(0xFF00210F)

/** Torus Gallery's own colour. */
val Accent = Color(0xFFADA7FF)
val AccentInk = Color(0xFF1A1560)
/** Stars and favourites stay gold, as everywhere. */
val Gold = Color(0xFFFFC45C)

private val Dark = darkColorScheme(
    primary = Accent,
    onPrimary = AccentInk,
    primaryContainer = Color(0xFF312B7A),
    onPrimaryContainer = Color(0xFFE3DFFF),
    secondary = Color(0xFFB9C0CC),
    onSecondary = Color(0xFF14161B),
    secondaryContainer = Color(0xFF262A33),
    onSecondaryContainer = Color(0xFFE3E6EC),
    tertiary = Mint,
    onTertiary = MintInk,
    tertiaryContainer = Color(0xFF0F3A2B),
    onTertiaryContainer = Color(0xFFA9F5D6),
    background = Color(0xFF0D0E11),
    onBackground = Color(0xFFECEEF2),
    surface = Color(0xFF0D0E11),
    onSurface = Color(0xFFECEEF2),
    surfaceVariant = Color(0xFF1E2128),
    onSurfaceVariant = Color(0xFFA7ADB9),
    surfaceContainerLowest = Color(0xFF090A0C),
    surfaceContainerLow = Color(0xFF13151A),
    surfaceContainer = Color(0xFF171A20),
    surfaceContainerHigh = Color(0xFF1E2128),
    surfaceContainerHighest = Color(0xFF262A33),
    outline = Color(0xFF4A505C),
    outlineVariant = Color(0xFF2A2E37),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF2B0503),
    errorContainer = Color(0xFF4A1512),
    onErrorContainer = Color(0xFFFFDAD6),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFE6E7EA),
    inverseOnSurface = Color(0xFF1A1C20),
    inversePrimary = Color(0xFF5A52C9),
)

private val Light = lightColorScheme(
    primary = Color(0xFF5A52C9),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE3DFFF),
    onPrimaryContainer = Color(0xFF17105A),
    secondary = Color(0xFF575E6B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE4E7EE),
    onSecondaryContainer = Color(0xFF1A1D24),
    tertiary = Color(0xFF006C4C),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFB4F1D4),
    onTertiaryContainer = Color(0xFF002115),
    background = Color(0xFFFAF9F6),
    onBackground = Color(0xFF1A1B1E),
    surface = Color(0xFFFAF9F6),
    onSurface = Color(0xFF1A1B1E),
    surfaceVariant = Color(0xFFE8E6E0),
    onSurfaceVariant = Color(0xFF55585F),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F3EF),
    surfaceContainer = Color(0xFFEEEDE9),
    surfaceContainerHigh = Color(0xFFE8E7E3),
    surfaceContainerHighest = Color(0xFFE2E1DD),
    outline = Color(0xFF8A8D94),
    outlineVariant = Color(0xFFD2D0CA),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    inverseSurface = Color(0xFF2B2D31),
    inverseOnSurface = Color(0xFFF1F1F4),
    inversePrimary = Accent,
)

@Composable
fun isDarkNow(): Boolean = when (Prefs.theme) {
    Prefs.THEME_LIGHT -> false
    Prefs.THEME_SYSTEM -> isSystemInDarkTheme()
    else -> true
}

private val Base = Typography()
private val Type = Typography(
    headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = Base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
)

@Composable
fun GalleryTheme(content: @Composable () -> Unit) {
    val dark = isDarkNow()
    val scheme = if (Prefs.wallpaperColours) {
        val ctx = LocalContext.current
        if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    } else if (dark) Dark else Light
    MaterialTheme(colorScheme = scheme, typography = Type, content = content)
}
