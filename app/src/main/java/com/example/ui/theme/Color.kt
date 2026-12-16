package com.example.ui.theme

import androidx.compose.ui.graphics.Color

val DaylightMist = Color(0xFFF4F8FC)
val StudioWhite = Color(0xFFFFFFFF)
val SoftCoolSurface = Color(0xFFEAF2FB)
val SurfaceHighestLight = Color(0xFFDCE8F6)
val HairlineSlate = Color(0xFFD5E3F3)
val SubtleDivider = Color(0xFFE3EEF9)

// Hologram Blue Primary Palette
val HoloBluePrimary = Color(0xFF0284C7)
val HoloBlueGlow = Color(0xFF0EA5E9)
val HoloCyanGlow = Color(0xFF38BDF8)
val HoloBlueTint = Color(0xFFE0F2FE)
val HoloBlueInk = Color(0xFF075985)

val StudioCobalt = Color(0xFF2563EB)
val StudioCobaltTint = Color(0xFFDBEAFE)
val StudioCobaltInk = Color(0xFF1E3A8A)

val AmberCaution = Color(0xFFD97706)
val AmberCautionTint = Color(0xFFFEF3C7)
val AmberCautionInk = Color(0xFF78350F)

val CrimsonSignal = Color(0xFFDC2626)
val CrimsonSignalTint = Color(0xFFFEE2E2)
val CrimsonSignalInk = Color(0xFF7F1D1D)

val InkSlate = Color(0xFF0F172A)
val SlateMuted = Color(0xFF475569)
val SlateSubtle = Color(0xFF64748B)

data class HologramPalette(
    val theme: com.example.model.HologramTheme,
    val primary: Color,
    val primaryGlow: Color,
    val accentGlow: Color,
    val secondaryDeep: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val background: Color,
    val surfaceVariant: Color,
    val surfaceHigh: Color,
    val outline: Color,
    val outlineVariant: Color,
    val hudPillDark: Color
) {
    companion object {
        val HologramBlue = HologramPalette(
            theme = com.example.model.HologramTheme.HOLOGRAM_BLUE,
            primary = HoloBluePrimary,
            primaryGlow = HoloBlueGlow,
            accentGlow = HoloCyanGlow,
            secondaryDeep = StudioCobalt,
            primaryContainer = HoloBlueTint,
            onPrimaryContainer = HoloBlueInk,
            secondaryContainer = StudioCobaltTint,
            onSecondaryContainer = StudioCobaltInk,
            background = DaylightMist,
            surfaceVariant = SoftCoolSurface,
            surfaceHigh = SurfaceHighestLight,
            outline = HairlineSlate,
            outlineVariant = SubtleDivider,
            hudPillDark = Color(0xFF0F172A)
        )

        val ArcReactorGold = HologramPalette(
            theme = com.example.model.HologramTheme.ARC_REACTOR_GOLD,
            primary = Color(0xFFB45309),
            primaryGlow = Color(0xFFF59E0B),
            accentGlow = Color(0xFFFBBF24),
            secondaryDeep = Color(0xFFD97706),
            primaryContainer = Color(0xFFFEF3C7),
            onPrimaryContainer = Color(0xFF78350F),
            secondaryContainer = Color(0xFFFDE68A),
            onSecondaryContainer = Color(0xFF78350F),
            background = Color(0xFFFDFBF5),
            surfaceVariant = Color(0xFFF9F2DF),
            surfaceHigh = Color(0xFFF4E7C8),
            outline = Color(0xFFEAD8B1),
            outlineVariant = Color(0xFFF3E7CB),
            hudPillDark = Color(0xFF1C1407)
        )

        val QuantumCyan = HologramPalette(
            theme = com.example.model.HologramTheme.QUANTUM_CYAN,
            primary = Color(0xFF0E7490),
            primaryGlow = Color(0xFF06B6D4),
            accentGlow = Color(0xFF22D3EE),
            secondaryDeep = Color(0xFF0891B2),
            primaryContainer = Color(0xFFCFFAFE),
            onPrimaryContainer = Color(0xFF164E63),
            secondaryContainer = Color(0xFFA5F3FC),
            onSecondaryContainer = Color(0xFF155E75),
            background = Color(0xFFF2FBFC),
            surfaceVariant = Color(0xFFE4F6F8),
            surfaceHigh = Color(0xFFD2EFF3),
            outline = Color(0xFFBFE6EC),
            outlineVariant = Color(0xFFD8F1F4),
            hudPillDark = Color(0xFF071E24)
        )

        val StellarCrimson = HologramPalette(
            theme = com.example.model.HologramTheme.STELLAR_CRIMSON,
            primary = Color(0xFFB91C1C),
            primaryGlow = Color(0xFFEF4444),
            accentGlow = Color(0xFFFB7185),
            secondaryDeep = Color(0xFFDC2626),
            primaryContainer = Color(0xFFFEE2E2),
            onPrimaryContainer = Color(0xFF7F1D1D),
            secondaryContainer = Color(0xFFFECDD3),
            onSecondaryContainer = Color(0xFF881337),
            background = Color(0xFFFDF6F6),
            surfaceVariant = Color(0xFFFAEAEC),
            surfaceHigh = Color(0xFFF6D9DD),
            outline = Color(0xFFF1CFD3),
            outlineVariant = Color(0xFFF7E1E4),
            hudPillDark = Color(0xFF22090D)
        )

        fun forTheme(theme: com.example.model.HologramTheme): HologramPalette = when (theme) {
            com.example.model.HologramTheme.HOLOGRAM_BLUE -> HologramBlue
            com.example.model.HologramTheme.ARC_REACTOR_GOLD -> ArcReactorGold
            com.example.model.HologramTheme.QUANTUM_CYAN -> QuantumCyan
            com.example.model.HologramTheme.STELLAR_CRIMSON -> StellarCrimson
        }
    }
}

