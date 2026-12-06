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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val LightColorScheme = lightColorScheme(
    primary = DeepTeal,
    onPrimary = Color.White,
    primaryContainer = DeepTealContainer,
    onPrimaryContainer = OnDeepTealContainer,
    secondary = SkyCyan,
    onSecondary = Color.White,
    secondaryContainer = SkyCyanContainer,
    onSecondaryContainer = OnSkyCyanContainer,
    tertiary = WarmAmber,
    onTertiary = Color.White,
    tertiaryContainer = WarmAmberContainer,
    onTertiaryContainer = OnWarmAmberContainer,
    background = AlabasterBackground,
    onBackground = SlateInk,
    surface = PureSurface,
    onSurface = SlateInk,
    surfaceVariant = SoftSurfaceVariant,
    onSurfaceVariant = MutedSlateInk,
    outline = SlateOutline,
    error = CrimsonError,
    onError = Color.White,
    errorContainer = CrimsonContainer
)

private val DarkColorScheme = darkColorScheme(
    primary = LuminousCyan,
    onPrimary = OnDeepTealContainer,
    primaryContainer = DarkTealContainer,
    onPrimaryContainer = DeepTealContainer,
    secondary = DarkSkyCyan,
    onSecondary = OnSkyCyanContainer,
    secondaryContainer = Color(0xFF0A334D),
    onSecondaryContainer = SkyCyanContainer,
    tertiary = DarkAmber,
    onTertiary = OnWarmAmberContainer,
    tertiaryContainer = Color(0xFF472A00),
    onTertiaryContainer = WarmAmberContainer,
    background = ObsidianBackground,
    onBackground = SnowInk,
    surface = ObsidianSurface,
    onSurface = SnowInk,
    surfaceVariant = ObsidianSurfaceVariant,
    onSurfaceVariant = MutedSnowInk,
    outline = ObsidianOutline,
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF7F1D1D)
)

val AssistantShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun SmartAssistantTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AssistantTypography,
            shapes = AssistantShapes,
            content = content
        )
    }
}
