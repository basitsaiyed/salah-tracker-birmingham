package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Light palette — Warm Alabaster, Mosque Emerald, Amber & Jama'at Gold
val LightBackground = Color(0xFFF7F4EC)
val LightSurface = Color(0xFFFFFCF5)
val LightSurfaceVariant = Color(0xFFF0ECE1)
val LightPrimary = Color(0xFF0B6E4F)
val LightOnPrimary = Color(0xFFFFFFFF)
val LightPrimaryContainer = Color(0xFFDDF0E6)
val LightOnPrimaryContainer = Color(0xFF074632)
val LightSecondary = Color(0xFF476357)
val LightSecondaryContainer = Color(0xFFE7EFEA)
val LightOnSecondaryContainer = Color(0xFF1B352B)
val LightTertiary = Color(0xFFC67A19)
val LightTertiaryContainer = Color(0xFFFDF1DC)
val LightOnTertiaryContainer = Color(0xFF6B3E06)
val LightOnBackground = Color(0xFF1A221E)
val LightOnSurface = Color(0xFF1A221E)
val LightOnSurfaceVariant = Color(0xFF5D6B64)
val LightOutline = Color(0xFFE2DDD0)
val LightError = Color(0xFFBA1A1A)

// Dark palette — Deep Obsidian Emerald, Luminous Mint & Soft Gold
val DarkBackground = Color(0xFF0D1411)
val DarkSurface = Color(0xFF15201B)
val DarkSurfaceVariant = Color(0xFF1E2D26)
val DarkPrimary = Color(0xFF4ADEA8)
val DarkOnPrimary = Color(0xFF043826)
val DarkPrimaryContainer = Color(0xFF133A2C)
val DarkOnPrimaryContainer = Color(0xFFB7F4DA)
val DarkSecondary = Color(0xFFA8C6B7)
val DarkSecondaryContainer = Color(0xFF21332B)
val DarkOnSecondaryContainer = Color(0xFFCDE5D8)
val DarkTertiary = Color(0xFFF0AD4E)
val DarkTertiaryContainer = Color(0xFF3A2910)
val DarkOnTertiaryContainer = Color(0xFFFFDFB0)
val DarkOnBackground = Color(0xFFEBF2EE)
val DarkOnSurface = Color(0xFFEBF2EE)
val DarkOnSurfaceVariant = Color(0xFF9EB0A7)
val DarkOutline = Color(0xFF2B3C34)
val DarkError = Color(0xFFFFB4AB)

@Immutable
data class SalahExtendedColors(
    val prayedTint: Color,
    val prayedBorder: Color,
    val jamaatTint: Color,
    val jamaatBorder: Color,
    val jamaatAccent: Color,
    val jamaatOnAccent: Color,
    val jamaatPillContainer: Color,
    val upcomingTint: Color,
    val upcomingBorder: Color,
    val amberAccent: Color,
    val amberContainer: Color,
    val onAmberContainer: Color,
    val cardBorder: Color,
    val navBarContainer: Color,
    val navIndicator: Color
)

val LightSalahColors = SalahExtendedColors(
    prayedTint = Color(0xFFEDF6F1),
    prayedBorder = Color(0xFFB7DEC9),
    jamaatTint = Color(0xFFE5F4EC),
    jamaatBorder = Color(0xFF0B6E4F),
    jamaatAccent = Color(0xFFB68324),
    jamaatOnAccent = Color(0xFFFFFFFF),
    jamaatPillContainer = Color(0xFFFAF0DA),
    upcomingTint = Color(0xFFFCF4E6),
    upcomingBorder = Color(0xFFE9CFA3),
    amberAccent = Color(0xFFC67A19),
    amberContainer = Color(0xFFFBF0DA),
    onAmberContainer = Color(0xFF7D4B09),
    cardBorder = Color(0xFFE3DDD0),
    navBarContainer = Color(0xFFFFFCF5),
    navIndicator = Color(0xFFDCEEE5)
)

val DarkSalahColors = SalahExtendedColors(
    prayedTint = Color(0xFF142A21),
    prayedBorder = Color(0xFF285944),
    jamaatTint = Color(0xFF153427),
    jamaatBorder = Color(0xFF4ADEA8),
    jamaatAccent = Color(0xFFE4B453),
    jamaatOnAccent = Color(0xFF261A00),
    jamaatPillContainer = Color(0xFF332811),
    upcomingTint = Color(0xFF292013),
    upcomingBorder = Color(0xFF6A4E22),
    amberAccent = Color(0xFFF0AD4E),
    amberContainer = Color(0xFF3A2910),
    onAmberContainer = Color(0xFFFFDFB0),
    cardBorder = Color(0xFF26372F),
    navBarContainer = Color(0xFF121B17),
    navIndicator = Color(0xFF1E3C2F)
)

val LocalSalahColors = staticCompositionLocalOf { LightSalahColors }
