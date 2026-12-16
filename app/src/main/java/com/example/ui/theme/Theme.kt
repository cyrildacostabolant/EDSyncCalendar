package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LightColorScheme = lightColorScheme(
    primary = CobaltPrimary,
    onPrimary = Color.White,
    primaryContainer = CobaltContainer,
    onPrimaryContainer = CobaltOnContainer,
    secondary = AmberAccent,
    onSecondary = Color.White,
    secondaryContainer = AmberContainer,
    onSecondaryContainer = AmberOnContainer,
    tertiary = EmeraldRadar,
    onTertiary = Color.White,
    tertiaryContainer = EmeraldContainer,
    onTertiaryContainer = EmeraldOnContainer,
    error = CoralAlert,
    onError = Color.White,
    errorContainer = CoralContainer,
    onErrorContainer = CoralOnContainer,
    background = PaperCream,
    onBackground = InkPrimary,
    surface = PaperCream,
    onSurface = InkPrimary,
    surfaceVariant = PaperSurfaceVariant,
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = PaperWhite,
    surfaceContainerLow = PaperWhite,
    surfaceContainer = Color(0xFFF5F2EB),
    surfaceContainerHigh = PaperSurfaceVariant,
    outline = PaperOutline
)

private val DarkColorScheme = darkColorScheme(
    primary = CobaltDarkPrimary,
    onPrimary = Color(0xFF0A1D4D),
    primaryContainer = CobaltDarkContainer,
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFFFBBF24),
    onSecondary = Color(0xFF451A03),
    secondaryContainer = AmberDarkContainer,
    onSecondaryContainer = Color(0xFFFDE68A),
    tertiary = Color(0xFF34D399),
    onTertiary = Color(0xFF022C22),
    tertiaryContainer = EmeraldDarkContainer,
    onTertiaryContainer = Color(0xFFA7F3D0),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = CoralDarkContainer,
    onErrorContainer = Color(0xFFFECACA),
    background = MidnightBg,
    onBackground = MidnightInk,
    surface = MidnightBg,
    onSurface = MidnightInk,
    surfaceVariant = MidnightSurfaceVariant,
    onSurfaceVariant = MidnightInkSecondary,
    surfaceContainerLowest = MidnightSurface,
    surfaceContainerLow = MidnightSurface,
    surfaceContainer = Color(0xFF1A2336),
    surfaceContainerHigh = MidnightSurfaceVariant,
    outline = MidnightOutline
)

val EdAlerteShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp)
)

@Composable
fun EdAlerteTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = EdAlerteTypography,
        shapes = EdAlerteShapes,
        content = content
    )
}
