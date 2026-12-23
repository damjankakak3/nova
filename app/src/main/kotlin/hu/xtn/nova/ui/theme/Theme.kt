package hu.xtn.nova.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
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
import hu.xtn.nova.data.Settings
import hu.xtn.nova.data.ThemeMode

/**
 * Neutral grays with one violet accent. Buttons and selected items use `primary` (near black or white);
 * the accent is `tertiary`: this account's messages (`tertiaryContainer`), unread counts and links.
 */
private val LightColors = lightColorScheme(
    primary = Color(0xFF18181B),
    onPrimary = Color(0xFFFAFAFA),
    primaryContainer = Color(0xFFE4E4E7),
    onPrimaryContainer = Color(0xFF18181B),
    secondary = Color(0xFF52525B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEBEBEE),
    onSecondaryContainer = Color(0xFF27272A),
    tertiary = Color(0xFF6D4AFF),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE8E2FF),
    onTertiaryContainer = Color(0xFF1F1147),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF18181B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF18181B),
    surfaceVariant = Color(0xFFF0F0F2),
    onSurfaceVariant = Color(0xFF63636C),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8F8F9),
    surfaceContainer = Color(0xFFF4F4F5),
    surfaceContainerHigh = Color(0xFFEFEFF1),
    surfaceContainerHighest = Color(0xFFE8E8EB),
    outline = Color(0xFFA1A1AA),
    outlineVariant = Color(0xFFE4E4E7),
    error = Color(0xFFC62828),
    onError = Color(0xFFFFFFFF),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFF4F4F5),
    onPrimary = Color(0xFF18181B),
    primaryContainer = Color(0xFF333338),
    onPrimaryContainer = Color(0xFFF4F4F5),
    secondary = Color(0xFFA1A1AA),
    onSecondary = Color(0xFF18181B),
    secondaryContainer = Color(0xFF2A2A2E),
    onSecondaryContainer = Color(0xFFE4E4E7),
    tertiary = Color(0xFFA78BFA),
    onTertiary = Color(0xFF1B1035),
    tertiaryContainer = Color(0xFF3A2E63),
    onTertiaryContainer = Color(0xFFF0EBFF),
    background = Color(0xFF111113),
    onBackground = Color(0xFFF4F4F5),
    surface = Color(0xFF111113),
    onSurface = Color(0xFFF4F4F5),
    surfaceVariant = Color(0xFF27272A),
    onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceContainerLowest = Color(0xFF0C0C0E),
    surfaceContainerLow = Color(0xFF17171A),
    surfaceContainer = Color(0xFF1C1C1F),
    surfaceContainerHigh = Color(0xFF242428),
    surfaceContainerHighest = Color(0xFF2E2E33),
    outline = Color(0xFF52525B),
    outlineVariant = Color(0xFF2E2E33),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF3B0A08),
)

private val NovaShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun NovaTheme(settings: Settings, content: @Composable () -> Unit) {
    val isDark = settings.isDark()
    MaterialTheme(colorScheme = colors(isDark, settings.useWallpaperColors), shapes = NovaShapes, content = content)
}

@Composable
fun Settings.isDark(): Boolean = when (theme) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
private fun colors(isDark: Boolean, useWallpaperColors: Boolean): ColorScheme {
    val context = LocalContext.current
    return when {
        useWallpaperColors && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        isDark -> DarkColors
        else -> LightColors
    }
}
