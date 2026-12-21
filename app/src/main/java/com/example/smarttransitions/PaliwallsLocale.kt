package com.example.smarttransitions

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import java.util.Locale

const val PREF_APP_LANGUAGE = "app_language"

enum class AppLanguageMode(
    val prefValue: String,
    @get:StringRes val labelRes: Int,
    @get:StringRes val descriptionRes: Int
) {
    SYSTEM(
        prefValue = "system",
        labelRes = R.string.language_system,
        descriptionRes = R.string.language_system_desc
    ),
    SPANISH(
        prefValue = "es",
        labelRes = R.string.language_spanish,
        descriptionRes = R.string.language_spanish_desc
    ),
    ENGLISH(
        prefValue = "en",
        labelRes = R.string.language_english,
        descriptionRes = R.string.language_english_desc
    );

    companion object {
        fun fromPref(value: String?): AppLanguageMode {
            return entries.firstOrNull { it.prefValue == value } ?: SYSTEM
        }
    }
}

/**
 * Resolves the active UI locale.
 * In SYSTEM mode, Spanish system locales resolve to Spanish; any other locale
 * (such as Portuguese or French) explicitly defaults to English.
 */
fun resolveAppLocale(mode: AppLanguageMode, baseConfig: Configuration): Locale {
    return when (mode) {
        AppLanguageMode.SPANISH -> Locale.forLanguageTag("es")
        AppLanguageMode.ENGLISH -> Locale.ENGLISH
        AppLanguageMode.SYSTEM -> {
            val primary = if (!baseConfig.locales.isEmpty) {
                baseConfig.locales[0]
            } else {
                Locale.getDefault()
            }
            if (primary?.language.equals("es", ignoreCase = true)) {
                Locale.forLanguageTag("es")
            } else {
                Locale.ENGLISH
            }
        }
    }
}

fun Context.readAppLanguageMode(): AppLanguageMode {
    val prefs = getSharedPreferences("WallpaperPrefs", Context.MODE_PRIVATE)
    return AppLanguageMode.fromPref(
        prefs.getString(PREF_APP_LANGUAGE, AppLanguageMode.SYSTEM.prefValue)
    )
}

fun Context.createLocalizedResources(mode: AppLanguageMode = readAppLanguageMode()): Resources {
    val baseConfig = resources.configuration
    val locale = resolveAppLocale(mode, baseConfig)
    val config = Configuration(baseConfig).apply {
        setLocale(locale)
    }
    return createConfigurationContext(config).resources
}

fun Context.resolvedAppLocale(mode: AppLanguageMode = readAppLanguageMode()): Locale {
    return resolveAppLocale(mode, resources.configuration)
}

fun Context.resolvedAppLanguageTag(mode: AppLanguageMode = readAppLanguageMode()): String {
    return if (resolvedAppLocale(mode).language.equals("es", ignoreCase = true)) "es" else "en"
}

fun Context.paliString(@StringRes id: Int, vararg args: Any): String {
    val res = createLocalizedResources()
    return if (args.isEmpty()) res.getString(id) else res.getString(id, *args)
}

/**
 * Maps legacy Spanish placeholder city names stored in SharedPreferences
 * to the active UI language without modifying persisted values.
 */
fun localizeCityName(res: Resources, rawCity: String?): String {
    val trimmed = rawCity?.trim().orEmpty()
    return when {
        trimmed.isEmpty() || trimmed == "Sin configurar" -> res.getString(R.string.weather_city_not_set)
        trimmed == "Sin ubicación" -> res.getString(R.string.weather_no_location)
        else -> trimmed
    }
}

val LocalPaliResources = staticCompositionLocalOf<Resources> {
    error("LocalPaliResources not provided")
}

@Composable
@ReadOnlyComposable
fun paliString(@StringRes id: Int): String {
    return LocalPaliResources.current.getString(id)
}

@Composable
@ReadOnlyComposable
fun paliString(@StringRes id: Int, vararg args: Any): String {
    return LocalPaliResources.current.getString(id, *args)
}
