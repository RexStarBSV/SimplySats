// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.rexstarbsv.simplysats.core.Palette
import io.github.rexstarbsv.simplysats.core.SatsAmber
import io.github.rexstarbsv.simplysats.core.model.ThemeMode

@Immutable
data class SatsColors(
    val warning: Color,
    val line: Color,
    val muted: Color,
    val positive: Color,
    val brand: Color,
    val onBrand: Color,
    val banner: Color,
)

val LocalSatsColors = staticCompositionLocalOf {
    SatsColors(Color.Unspecified, Color.Unspecified, Color.Unspecified, Color.Unspecified, Color.Unspecified, Color.Unspecified, Color.Unspecified)
}

private fun Int.color() = Color(0xFF000000L.toInt() or this)

private fun Palette.scheme(base: ColorScheme): ColorScheme = base.copy(
    primary = accent.color(),
    onPrimary = onAccent.color(),
    primaryContainer = tint.color(),
    onPrimaryContainer = text.color(),
    secondary = accent.color(),
    onSecondary = onAccent.color(),
    secondaryContainer = tint.color(),
    onSecondaryContainer = text.color(),
    background = ground.color(),
    onBackground = text.color(),
    surface = surface.color(),
    onSurface = text.color(),
    surfaceVariant = tint.color(),
    surfaceContainerLowest = surface.color(),
    surfaceContainerLow = surface.color(),
    surfaceContainer = surface.color(),
    surfaceContainerHigh = surface.color(),
    surfaceContainerHighest = surface.color(),
    surfaceBright = surface.color(),
    surfaceDim = ground.color(),
    inverseSurface = text.color(),
    inverseOnSurface = ground.color(),
    onSurfaceVariant = muted.color(),
    surfaceTint = accent.color(),
    outline = muted.color(),
    outlineVariant = line.color(),
    error = error.color(),
    onError = surface.color(),
    errorContainer = tint.color(),
    onErrorContainer = error.color(),
)

private val Fonts = FontFamily.SansSerif

private val SatsTypography = Typography(
    headlineLarge = TextStyle(fontFamily = Fonts, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 40.sp),
    bodyLarge = TextStyle(fontFamily = Fonts, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = Fonts, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 19.sp),
    labelLarge = TextStyle(fontFamily = Fonts, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
)

@Composable
fun SimplySatsTheme(mode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val palette = if (dark) SatsAmber.dark else SatsAmber.light
    val scheme = palette.scheme(if (dark) darkColorScheme() else lightColorScheme())
    val extra = SatsColors(
        warning = palette.warning.color(),
        line = palette.line.color(),
        muted = palette.muted.color(),
        positive = palette.positive.color(),
        brand = palette.primary.color(),
        onBrand = palette.onPrimary.color(),
        banner = palette.banner.color(),
    )
    androidx.compose.runtime.CompositionLocalProvider(LocalSatsColors provides extra) {
        MaterialTheme(colorScheme = scheme, typography = SatsTypography, content = content)
    }
}
