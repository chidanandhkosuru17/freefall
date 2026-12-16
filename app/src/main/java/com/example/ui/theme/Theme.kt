package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val FreefallDaylightColorScheme = lightColorScheme(
    primary = HoloBluePrimary,
    onPrimary = Color.White,
    primaryContainer = HoloBlueTint,
    onPrimaryContainer = HoloBlueInk,
    secondary = StudioCobalt,
    onSecondary = Color.White,
    secondaryContainer = StudioCobaltTint,
    onSecondaryContainer = StudioCobaltInk,
    tertiary = AmberCaution,
    onTertiary = Color.White,
    tertiaryContainer = AmberCautionTint,
    onTertiaryContainer = AmberCautionInk,
    error = CrimsonSignal,
    onError = Color.White,
    errorContainer = CrimsonSignalTint,
    onErrorContainer = CrimsonSignalInk,
    background = DaylightMist,
    onBackground = InkSlate,
    surface = StudioWhite,
    onSurface = InkSlate,
    surfaceVariant = SoftCoolSurface,
    onSurfaceVariant = SlateMuted,
    surfaceContainerLow = StudioWhite,
    surfaceContainer = SoftCoolSurface,
    surfaceContainerHigh = SurfaceHighestLight,
    outline = HairlineSlate,
    outlineVariant = SubtleDivider
)

val FreefallShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun FreefallTheme(content: @Composable () -> Unit) {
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

    MaterialTheme(
        colorScheme = FreefallDaylightColorScheme,
        typography = FreefallTypography,
        shapes = FreefallShapes,
        content = content
    )
}
