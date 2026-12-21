package com.example.smarttransitions

import android.app.Activity
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

enum class AppThemeMode(
    val prefValue: String,
    @get:StringRes val labelRes: Int,
    @get:StringRes val descriptionRes: Int
) {
    SYSTEM("system", R.string.theme_system, R.string.theme_system_desc),
    LIGHT("light", R.string.theme_light, R.string.theme_light_desc),
    DARK("dark", R.string.theme_dark, R.string.theme_dark_desc);

    companion object {
        fun fromPref(value: String?): AppThemeMode {
            return entries.firstOrNull { it.prefValue == value } ?: SYSTEM
        }
    }
}

private val PaliwallsDarkColorScheme = darkColorScheme(
    primary = Color(0xFF7FD3E8),
    onPrimary = Color(0xFF003641),
    primaryContainer = Color(0xFF004E5D),
    onPrimaryContainer = Color(0xFFAEEBFF),
    secondary = Color(0xFFB3CAD2),
    onSecondary = Color(0xFF1D333A),
    secondaryContainer = Color(0xFF344A51),
    onSecondaryContainer = Color(0xFFCFE6EE),
    background = Color(0xFF0F1416),
    onBackground = Color(0xFFDFE3E5),
    surface = Color(0xFF13191B),
    onSurface = Color(0xFFDFE3E5),
    surfaceVariant = Color(0xFF232C2F),
    onSurfaceVariant = Color(0xFFBFC8CC),
    outline = Color(0xFF899296),
    outlineVariant = Color(0xFF3F484B)
)

private val PaliwallsLightColorScheme = lightColorScheme(
    primary = Color(0xFF00677B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFAEEBFF),
    onPrimaryContainer = Color(0xFF001F27),
    secondary = Color(0xFF4B626A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCFE6EE),
    onSecondaryContainer = Color(0xFF061E25),
    background = Color(0xFFF6FAFC),
    onBackground = Color(0xFF171C1E),
    surface = Color(0xFFF6FAFC),
    onSurface = Color(0xFF171C1E),
    surfaceVariant = Color(0xFFDCE4E8),
    onSurfaceVariant = Color(0xFF40484B),
    outline = Color(0xFF70787C),
    outlineVariant = Color(0xFFC0C8CC)
)

@Composable
fun PaliwallsTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val useDarkTheme = when (themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }

    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (useDarkTheme) dynamicDarkColorScheme(context)
            else dynamicLightColorScheme(context)
        }
        useDarkTheme -> PaliwallsDarkColorScheme
        else -> PaliwallsLightColorScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !useDarkTheme
            insetsController.isAppearanceLightNavigationBars = !useDarkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}

