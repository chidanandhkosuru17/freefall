package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.model.HologramTheme

val LocalHologramPalette = staticCompositionLocalOf { HologramPalette.HologramBlue }

private fun buildDaylightColorScheme(palette: HologramPalette): ColorScheme = lightColorScheme(
    primary = palette.primary,
    onPrimary = Color.White,
    primaryContainer = palette.primaryContainer,
    onPrimaryContainer = palette.onPrimaryContainer,
    secondary = palette.secondaryDeep,
    onSecondary = Color.White,
    secondaryContainer = palette.secondaryContainer,
    onSecondaryContainer = palette.onSecondaryContainer,
    tertiary = AmberCaution,
    onTertiary = Color.White,
    tertiaryContainer = AmberCautionTint,
    onTertiaryContainer = AmberCautionInk,
    error = CrimsonSignal,
    onError = Color.White,
    errorContainer = CrimsonSignalTint,
    onErrorContainer = CrimsonSignalInk,
    background = palette.background,
    onBackground = InkSlate,
    surface = StudioWhite,
    onSurface = InkSlate,
    surfaceVariant = palette.surfaceVariant,
    onSurfaceVariant = SlateMuted,
    surfaceContainerLow = StudioWhite,
    surfaceContainer = palette.surfaceVariant,
    surfaceContainerHigh = palette.surfaceHigh,
    outline = palette.outline,
    outlineVariant = palette.outlineVariant
)

val FreefallShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun FreefallTheme(
    hologramTheme: HologramTheme = HologramTheme.HOLOGRAM_BLUE,
    content: @Composable () -> Unit
) {
    val palette = HologramPalette.forTheme(hologramTheme)
    val colorScheme = buildDaylightColorScheme(palette)

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = true
                insetsController.isAppearanceLightNavigationBars = true
            }
        }
    }

    CompositionLocalProvider(LocalHologramPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = FreefallTypography,
            shapes = FreefallShapes,
            content = content
        )
    }
}

