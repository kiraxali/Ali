package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val KiraDarkColorScheme = darkColorScheme(
    primary = KiraViolet400,
    onPrimary = Color(0xFF140B38),
    primaryContainer = KiraViolet800,
    onPrimaryContainer = KiraViolet100,
    secondary = KiraCyan400,
    onSecondary = Color(0xFF04242F),
    secondaryContainer = KiraCyan900,
    onSecondaryContainer = KiraCyan100,
    tertiary = KiraIndigoBlue400,
    background = DarkBackground,
    onBackground = DarkTextPrimary,
    surface = DarkSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceElevated,
    onSurfaceVariant = DarkTextSecondary,
    surfaceContainerLowest = DarkBackground,
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkSurfaceElevated,
    surfaceContainerHigh = DarkSurfaceHigh,
    surfaceContainerHighest = DarkOutline,
    outline = DarkOutline,
    outlineVariant = DarkOutlineSubtle,
    error = ErrorRedDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = Color(0xFFFEE2E2),
)

private val KiraLightColorScheme = lightColorScheme(
    primary = KiraViolet600,
    onPrimary = Color.White,
    primaryContainer = KiraViolet100,
    onPrimaryContainer = KiraViolet900,
    secondary = KiraCyan600,
    onSecondary = Color.White,
    secondaryContainer = KiraCyan100,
    onSecondaryContainer = Color(0xFF0A3D4D),
    tertiary = KiraIndigoBlue500,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightBackground,
    surfaceContainer = LightSurfaceVariant,
    surfaceContainerHigh = LightSurfaceHigh,
    surfaceContainerHighest = LightOutline,
    outline = LightOutline,
    outlineVariant = LightOutlineSubtle,
    error = ErrorRedLight,
    errorContainer = ErrorContainerLight,
    onErrorContainer = Color(0xFF7F1D1D),
)

val KiraShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun KiraAiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    useDynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> KiraDarkColorScheme
        else -> KiraLightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = KiraTypography,
        shapes = KiraShapes,
        content = content,
    )
}
