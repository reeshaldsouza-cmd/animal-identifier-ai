package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val LightBotanicalColorScheme = lightColorScheme(
    primary = ForestEmerald,
    onPrimary = PureWhite,
    primaryContainer = SoftMintContainer,
    onPrimaryContainer = DeepPineText,
    secondary = SageGreen,
    onSecondary = PureWhite,
    secondaryContainer = MeadowTint,
    onSecondaryContainer = DeepMeadowText,
    tertiary = WarmAmber,
    onTertiary = PureWhite,
    tertiaryContainer = CreamAmberContainer,
    onTertiaryContainer = DeepAmberText,
    background = BotanicalBackground,
    onBackground = PineCharcoal,
    surface = PureWhite,
    onSurface = PineCharcoal,
    surfaceVariant = DelicateSageWash,
    onSurfaceVariant = MutedMoss,
    surfaceContainerLowest = PureWhite,
    surfaceContainerLow = BotanicalSurfaceLow,
    surfaceContainer = BotanicalSurface,
    surfaceContainerHigh = BotanicalSurfaceHigh,
    outline = BotanicalOutline,
    outlineVariant = BotanicalOutlineVariant,
    error = LightError,
    onError = PureWhite,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightOnErrorContainer
)

private val DarkBotanicalColorScheme = darkColorScheme(
    primary = DarkMintPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = ForestEmerald,
    onPrimaryContainer = SoftMintContainer,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = DarkTertiary,
    onTertiary = DarkOnTertiary,
    tertiaryContainer = DarkTertiaryContainer,
    onTertiaryContainer = DarkOnTertiaryContainer,
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnBackground,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainerLowest = DarkSurfaceLowest,
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkSurfaceContainer,
    surfaceContainerHigh = DarkSurfaceHigh,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant
)

val AppShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun AnimalIdentifierTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkBotanicalColorScheme else LightBotanicalColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = AppShapes,
        content = content
    )
}
