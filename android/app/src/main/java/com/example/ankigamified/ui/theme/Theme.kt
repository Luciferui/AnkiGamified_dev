package com.example.ankigamified.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val DarkColorScheme = darkColorScheme(
    primary = DuoGreen,
    onPrimary = Color(0xFF102000),
    primaryContainer = Color(0xFF244410),
    onPrimaryContainer = Color(0xFFD8FFC2),
    secondary = DuoBlue,
    onSecondary = Color(0xFF00253A),
    secondaryContainer = Color(0xFF103A50),
    onSecondaryContainer = Color(0xFFC9EDFF),
    tertiary = DuoGold,
    onTertiary = Color(0xFF302500),
    tertiaryContainer = Color(0xFF4A3A00),
    onTertiaryContainer = Color(0xFFFFE9A3),
    error = DuoRed,
    background = DuoDarkBackground,
    onBackground = Color(0xFFF1F6F8),
    surface = DuoDarkBackground,
    onSurface = Color(0xFFF1F6F8),
    surfaceVariant = DuoDarkSurface,
    onSurfaceVariant = Color(0xFFB7C7CE),
    outline = Color(0xFF53656D),
)

private val LightColorScheme = lightColorScheme(
    primary = DuoGreen,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE5FFD2),
    onPrimaryContainer = Color(0xFF244410),
    secondary = DuoBlue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD9F2FF),
    onSecondaryContainer = Color(0xFF003B58),
    tertiary = DuoGold,
    onTertiary = Color(0xFF382900),
    tertiaryContainer = Color(0xFFFFF1BC),
    onTertiaryContainer = Color(0xFF4A3900),
    error = DuoRed,
    background = DuoLightBackground,
    onBackground = Color(0xFF18252B),
    surface = DuoLightBackground,
    onSurface = Color(0xFF18252B),
    surfaceVariant = DuoLightSurface,
    onSurfaceVariant = Color(0xFF56666D),
    outline = Color(0xFFC7D0D4),
)

@Composable
fun AnkiGamifiedTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}
