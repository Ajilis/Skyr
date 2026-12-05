package io.github.ajilis.skyr.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/**
 * Skyr by C-Cure's own colours: a deep teal on light grey-green, or a light teal on near-black. Text and controls keep
 * at least 4.5:1 against what they sit on (white on #0F766E is 5.5:1, #4B5B59 on #F6F8F8 is 6.7:1).
 */
private val CCureLight = lightColorScheme(
    primary = Color(0xFF0F766E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD5F2EE),
    onPrimaryContainer = Color(0xFF0B4F49),
    secondary = Color(0xFF4B5B59),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE1E9E8),
    onSecondaryContainer = Color(0xFF0F1A19),
    tertiary = Color(0xFF4338CA),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE2DFFF),
    onTertiaryContainer = Color(0xFF1D1A6B),
    // the snackbar ("Annuler") and other inverted surfaces: without them Material's default purple shows
    inverseSurface = Color(0xFF2B3231),
    inverseOnSurface = Color(0xFFECF2F1),
    inversePrimary = Color(0xFF5FD4C4),
    background = Color(0xFFF6F8F8),
    onBackground = Color(0xFF0F1A19),
    surface = Color(0xFFF6F8F8),
    onSurface = Color(0xFF0F1A19),
    surfaceVariant = Color(0xFFE1E9E8),
    onSurfaceVariant = Color(0xFF4B5B59),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF0F4F3),
    surfaceContainer = Color(0xFFEAF0EF),
    surfaceContainerHigh = Color(0xFFE4EBEA),
    surfaceContainerHighest = Color(0xFFDEE6E5),
    outline = Color(0xFF6F7F7D),
    outlineVariant = Color(0xFFC9D6D4),
)

private val CCureDark = darkColorScheme(
    primary = Color(0xFF5FD4C4),
    onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF0B4F49),
    onPrimaryContainer = Color(0xFFC8F2EC),
    secondary = Color(0xFFB4C8C5),
    onSecondary = Color(0xFF1F3532),
    secondaryContainer = Color(0xFF2A3533),
    onSecondaryContainer = Color(0xFFD2DEDB),
    tertiary = Color(0xFFC3C0FF),
    onTertiary = Color(0xFF1D1A6B),
    tertiaryContainer = Color(0xFF3730A3),
    onTertiaryContainer = Color(0xFFE2DFFF),
    inverseSurface = Color(0xFFDEE4E3),
    inverseOnSurface = Color(0xFF2B3231),
    // the light primary, a shade darker: 5.8:1 on the inverted surface (the light one would be 4.2)
    inversePrimary = Color(0xFF0B5F58),
    background = Color(0xFF0F1514),
    onBackground = Color(0xFFDEE4E3),
    surface = Color(0xFF0F1514),
    onSurface = Color(0xFFDEE4E3),
    surfaceVariant = Color(0xFF3F4947),
    onSurfaceVariant = Color(0xFFBFC9C7),
    surfaceContainerLowest = Color(0xFF0A0F0E),
    surfaceContainerLow = Color(0xFF171D1C),
    surfaceContainer = Color(0xFF1B2120),
    surfaceContainerHigh = Color(0xFF252B2A),
    surfaceContainerHighest = Color(0xFF303635),
    outline = Color(0xFF899391),
    outlineVariant = Color(0xFF3F4947),
)

/**
 * The phone's own colours (Material You, every phone Skyr runs on has them), or Skyr by C-Cure's ([brand]), as the
 * person chose in Settings; light or dark as the phone is.
 */
@Composable
fun SkyrTheme(brand: Boolean = false, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = when {
        brand -> if (dark) CCureDark else CCureLight
        else -> LocalContext.current.let { if (dark) dynamicDarkColorScheme(it) else dynamicLightColorScheme(it) }
    }
    MaterialTheme(colorScheme = colors, content = content)
}
