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

private val DarkColorScheme = darkColorScheme(
    primary = EmeraldVerified,
    onPrimary = Color(0xFF02261A),
    primaryContainer = EmeraldContainerDark,
    onPrimaryContainer = EmeraldVerified,
    secondary = CyanElectric,
    onSecondary = Color(0xFF032030),
    secondaryContainer = CyanContainerDark,
    onSecondaryContainer = CyanElectric,
    tertiary = AmberWarn,
    onTertiary = Color(0xFF2B1B00),
    tertiaryContainer = AmberContainerDark,
    onTertiaryContainer = AmberWarn,
    error = CoralError,
    onError = Color(0xFF330612),
    errorContainer = CoralContainerDark,
    onErrorContainer = CoralError,
    background = SlateBgDark,
    onBackground = TextPrimaryDark,
    surface = SlateSurfaceDark,
    onSurface = TextPrimaryDark,
    surfaceVariant = SlateSurfaceVarDark,
    onSurfaceVariant = TextSecondaryDark,
    outline = SlateOutlineDark
)

private val LightColorScheme = lightColorScheme(
    primary = EmeraldPrimaryLight,
    onPrimary = Color.White,
    primaryContainer = EmeraldContainerLight,
    onPrimaryContainer = Color(0xFF003826),
    secondary = CyanPrimaryLight,
    onSecondary = Color.White,
    secondaryContainer = CyanContainerLight,
    onSecondaryContainer = Color(0xFF00273F),
    tertiary = AmberWarn,
    onTertiary = Color.White,
    error = CoralErrorLight,
    onError = Color.White,
    errorContainer = CoralContainerLight,
    onErrorContainer = Color(0xFF4C0519),
    background = SlateBgLight,
    onBackground = TextPrimaryLight,
    surface = SlateSurfaceLight,
    onSurface = TextPrimaryLight,
    surfaceVariant = SlateSurfaceVarLight,
    onSurfaceVariant = TextSecondaryLight,
    outline = SlateOutlineLight
)

val CertiQnnShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun CertiQnnTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme || isSystemInDarkTheme()) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = CertiQnnTypography,
        shapes = CertiQnnShapes,
        content = content
    )
}
