package com.azusachino.hako.ui.theme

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
 * AC-35: Material You dynamic color, following the system's light or dark setting; the launcher
 * icon's own palette is the fallback for a build that turns [dynamic] off. `minSdk` is 33, so the
 * dynamic schemes (API 31+) are always available. Source:
 * <https://developer.android.com/develop/ui/compose/designsystems/material3#dynamic-color>.
 */
@Composable
fun HakoTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  dynamic: Boolean = true,
  content: @Composable () -> Unit,
) {
  val context = LocalContext.current
  val colorScheme =
    when {
      dynamic && darkTheme -> dynamicDarkColorScheme(context)
      dynamic -> dynamicLightColorScheme(context)
      darkTheme -> DarkColors
      else -> LightColors
    }
  MaterialTheme(colorScheme = colorScheme, content = content)
}

/** The launcher icon's brown, the app's own accent when dynamic color is off. */
private val Brown = Color(0xFF7C3A28)

/** The icon's gold, the app's second accent. */
private val Gold = Color(0xFFE9A73A)

/** The icon's cream, the app's light surface. */
private val Cream = Color(0xFFF7EFE3)

private val LightColors =
  lightColorScheme(
    primary = Brown,
    onPrimary = Cream,
    primaryContainer = Color(0xFFF5D9CC),
    onPrimaryContainer = Color(0xFF2B1109),
    secondary = Gold,
    onSecondary = Color(0xFF2B1B00),
    secondaryContainer = Color(0xFFF6E2B8),
    onSecondaryContainer = Color(0xFF2B1B00),
    tertiary = Color(0xFF8A6A2F),
    onTertiary = Cream,
    tertiaryContainer = Color(0xFFF0DDB4),
    onTertiaryContainer = Color(0xFF2B1B00),
    background = Cream,
    onBackground = Color(0xFF241A12),
    surface = Cream,
    onSurface = Color(0xFF241A12),
    surfaceVariant = Color(0xFFEDE0D0),
    onSurfaceVariant = Color(0xFF52443A),
    surfaceContainerLowest = Color(0xFFFFFBF6),
    surfaceContainerLow = Color(0xFFF9F1E6),
    surfaceContainer = Color(0xFFF3EADF),
    surfaceContainerHigh = Color(0xFFEDE4D9),
    surfaceContainerHighest = Color(0xFFE8DED3),
    outline = Color(0xFF857469),
    outlineVariant = Color(0xFFD7C7B8),
  )

private val DarkColors =
  darkColorScheme(
    primary = Color(0xFFF0B49C),
    onPrimary = Color(0xFF4A1F0F),
    primaryContainer = Color(0xFF6B3320),
    onPrimaryContainer = Color(0xFFFFDBCC),
    secondary = Gold,
    onSecondary = Color(0xFF3A2A00),
    secondaryContainer = Color(0xFF5A4310),
    onSecondaryContainer = Color(0xFFFFE1A6),
    tertiary = Color(0xFFD8C38E),
    onTertiary = Color(0xFF3A2C08),
    tertiaryContainer = Color(0xFF53430F),
    onTertiaryContainer = Color(0xFFF6E2B8),
    background = Color(0xFF1B1310),
    onBackground = Color(0xFFF1E3D8),
    surface = Color(0xFF1B1310),
    onSurface = Color(0xFFF1E3D8),
    surfaceVariant = Color(0xFF52443A),
    onSurfaceVariant = Color(0xFFD7C7B8),
    surfaceContainerLowest = Color(0xFF150E0A),
    surfaceContainerLow = Color(0xFF241A15),
    surfaceContainer = Color(0xFF281D17),
    surfaceContainerHigh = Color(0xFF33261F),
    surfaceContainerHighest = Color(0xFF3E2F27),
    outline = Color(0xFFA08D80),
    outlineVariant = Color(0xFF52443A),
  )
