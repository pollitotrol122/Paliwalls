package com.example.smarttransitions

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.mapSaver
import java.io.File
import android.net.Uri

const val PREF_GOOFY_EASTER_EGG_UNLOCKED = "goofy_easter_egg_unlocked"
const val WAKE_TYPE_GOOFY = "Goofy ah encendido"
const val WAKE_TYPE_LUMA_BLOOM = "Amanecer OLED (Luma Bloom)"
const val WAKE_TYPE_FLUTED_GLASS = "Cristal Estriado (Fluted Glass)"
const val TRANSITION_TYPE_GOOFY = "Goofy ah trancision"

enum class PaliwallsScreen {
    HOME_HUB,
    LOCK_EDITOR,
    HOME_EDITOR,
    SETTINGS
}

data class SelectableOption(
    val prefValue: String,
    val title: String,
    val description: String
)

data class OptionSpec(
    val prefValue: String,
    @get:StringRes val titleRes: Int,
    @get:StringRes val descriptionRes: Int
) {
    fun toOption(res: Resources): SelectableOption = SelectableOption(
        prefValue = prefValue,
        title = res.getString(titleRes),
        description = res.getString(descriptionRes)
    )
}

enum class MusicBgStyle(
    val prefValue: String,
    @get:StringRes val titleRes: Int,
    @get:StringRes val descriptionRes: Int
) {
    MESH(
        prefValue = "mesh",
        titleRes = R.string.music_style_mesh_title,
        descriptionRes = R.string.music_style_mesh_desc
    ),
    BLUR(
        prefValue = "blur",
        titleRes = R.string.music_style_blur_title,
        descriptionRes = R.string.music_style_blur_desc
    );

    companion object {
        fun fromPref(value: String?): MusicBgStyle {
            return entries.firstOrNull { it.prefValue == value } ?: MESH
        }
    }
}

object PaliwallsOptions {

    val wakeSpecs = listOf(
        OptionSpec(
            prefValue = "Fundido suave (Soft Drop)",
            titleRes = R.string.wake_soft_drop_title,
            descriptionRes = R.string.wake_soft_drop_desc
        ),
        OptionSpec(
            prefValue = "Onda de Partículas (Pixel Ripple)",
            titleRes = R.string.wake_pixel_ripple_title,
            descriptionRes = R.string.wake_pixel_ripple_desc
        ),
        OptionSpec(
            prefValue = "Lente Líquida (Liquid Lens)",
            titleRes = R.string.wake_liquid_lens_title,
            descriptionRes = R.string.wake_liquid_lens_desc
        ),
        OptionSpec(
            prefValue = WAKE_TYPE_LUMA_BLOOM,
            titleRes = R.string.wake_luma_bloom_title,
            descriptionRes = R.string.wake_luma_bloom_desc
        ),
        OptionSpec(
            prefValue = WAKE_TYPE_FLUTED_GLASS,
            titleRes = R.string.wake_fluted_glass_title,
            descriptionRes = R.string.wake_fluted_glass_desc
        )
    )

    val transitionSpecs = listOf(
        OptionSpec(
            prefValue = "Crossfade Normal",
            titleRes = R.string.transition_crossfade_title,
            descriptionRes = R.string.transition_crossfade_desc
        ),
        OptionSpec(
            prefValue = "Fundido a Blur (Estilo iOS)",
            titleRes = R.string.transition_blur_title,
            descriptionRes = R.string.transition_blur_desc
        ),
        OptionSpec(
            prefValue = "Barrido de Partículas (Pixel Sweep)",
            titleRes = R.string.transition_pixel_sweep_title,
            descriptionRes = R.string.transition_pixel_sweep_desc
        ),
        OptionSpec(
            prefValue = "Ola de Cristal (Liquid Wave)",
            titleRes = R.string.transition_liquid_wave_title,
            descriptionRes = R.string.transition_liquid_wave_desc
        ),
        OptionSpec(
            prefValue = "Pulso de Cristal (Liquid Pulse)",
            titleRes = R.string.transition_liquid_pulse_title,
            descriptionRes = R.string.transition_liquid_pulse_desc
        )
    )

    val weatherSpecs = listOf(
        OptionSpec(
            prefValue = "Desactivado",
            titleRes = R.string.weather_off_title,
            descriptionRes = R.string.weather_off_desc
        ),
        OptionSpec(
            prefValue = "Automático",
            titleRes = R.string.weather_auto_title,
            descriptionRes = R.string.weather_auto_desc
        ),
        OptionSpec(
            prefValue = "Soleado",
            titleRes = R.string.weather_sunny_title,
            descriptionRes = R.string.weather_sunny_desc
        ),
        OptionSpec(
            prefValue = "Neblina",
            titleRes = R.string.weather_foggy_title,
            descriptionRes = R.string.weather_foggy_desc
        ),
        OptionSpec(
            prefValue = "Lluvia",
            titleRes = R.string.weather_rainy_title,
            descriptionRes = R.string.weather_rainy_desc
        ),
        OptionSpec(
            prefValue = "Tormenta",
            titleRes = R.string.weather_stormy_title,
            descriptionRes = R.string.weather_stormy_desc
        ),
        OptionSpec(
            prefValue = "Nieve",
            titleRes = R.string.weather_snowy_title,
            descriptionRes = R.string.weather_snowy_desc
        )
    )

    private val goofyWakeSpec = OptionSpec(
        prefValue = WAKE_TYPE_GOOFY,
        titleRes = R.string.wake_goofy_title,
        descriptionRes = R.string.wake_goofy_desc
    )

    private val goofyTransitionSpec = OptionSpec(
        prefValue = TRANSITION_TYPE_GOOFY,
        titleRes = R.string.transition_goofy_title,
        descriptionRes = R.string.transition_goofy_desc
    )

    fun wakeSpecsFor(goofyUnlocked: Boolean): List<OptionSpec> =
        if (goofyUnlocked) wakeSpecs + goofyWakeSpec else wakeSpecs

    fun transitionSpecsFor(goofyUnlocked: Boolean): List<OptionSpec> =
        if (goofyUnlocked) transitionSpecs + goofyTransitionSpec else transitionSpecs

    fun wakeOptionsFor(res: Resources, goofyUnlocked: Boolean): List<SelectableOption> =
        wakeSpecsFor(goofyUnlocked).map { it.toOption(res) }

    fun transitionOptionsFor(res: Resources, goofyUnlocked: Boolean): List<SelectableOption> =
        transitionSpecsFor(goofyUnlocked).map { it.toOption(res) }

    fun weatherOptions(res: Resources): List<SelectableOption> =
        weatherSpecs.map { it.toOption(res) }

    fun displayTitleFor(res: Resources, specs: List<OptionSpec>, prefValue: String): String {
        val spec = specs.firstOrNull { it.prefValue == prefValue }
        return if (spec != null) res.getString(spec.titleRes) else prefValue
    }

    fun weatherDisplayTitle(res: Resources, prefValue: String): String {
        if (prefValue == "Pendiente" || prefValue.isBlank()) {
            return res.getString(R.string.weather_pending)
        }
        return displayTitleFor(res, weatherSpecs, prefValue)
    }
}

data class PaliwallsConfig(

    val lockUriStr: String? = null,
    val homeUriStr: String? = null,
    val lockLandUriStr: String? = null,
    val homeLandUriStr: String? = null,
    val scheduleEnabled: Boolean = false,

    val wakeType: String = "Fundido suave (Soft Drop)",
    val wakeDuration: Float = 1200f,
    val wakeZoom: Float = 1.08f,
    val rippleDuration: Float = 2500f,
    val wakeParticleDensity: Float = 0.60f,
    val wakeGlassIntensity: Float = 0.65f,


    val transitionType: String = "Crossfade Normal",
    val unlockDuration: Float = 750f,
    val unlockZoom: Float = 1.05f,
    val unlockParticleDensity: Float = 0.65f,
    val unlockGlassIntensity: Float = 0.65f,

    val weatherType: String = "Desactivado",
    val weatherUnlockAnimEnabled: Boolean = true,

    val parallaxEnabled: Boolean = true,
    val parallaxPageCount: Int = 3,
    val parallaxHomePage: Int = 1,

    val homeDimLevel: Float = 0.20f,
    val homeDimInLightMode: Boolean = false,
    val lockDimLevel: Float = 0.20f,
    val lockDimInLightMode: Boolean = false,

    val musicBackgroundEnabled: Boolean = false,
    val musicZoom: Float = 1.25f,
    val musicScrim: Float = 0.35f,
    val musicBgStyle: String = MusicBgStyle.MESH.prefValue,

    val chargingEnabled: Boolean = true,
    val chargingStyle: String = "particles",
    val chargingUHeight: Float = 0.35f,
    val chargingPortEdge: Int = 0,
    val chargingParticleDensity: Float = 0.60f,
    val chargingPulseHeight: Float = 0.35f,

    val batterySaverEnabled: Boolean = true,
    val lightModeEnabled: Boolean = false
)

fun loadPaliwallsConfig(prefs: SharedPreferences, context: Context): PaliwallsConfig {
    val homeDimInLight = if (prefs.contains("home_dim_in_light_mode")) {
        prefs.getBoolean("home_dim_in_light_mode", false)
    } else {
        !prefs.getBoolean("dim_auto_dark_mode", true)
    }
    val pageCount = prefs.getInt("parallax_page_count", 3).coerceIn(1, 7)
    val homePage = prefs.getInt("parallax_home_page", 1).coerceIn(1, pageCount)

    return PaliwallsConfig(
        lockUriStr = prefs.getString("lock_uri", null),
        homeUriStr = prefs.getString("home_uri", null),
        lockLandUriStr = prefs.getString("lock_uri_land", null),
        homeLandUriStr = prefs.getString("home_uri_land", null),
        scheduleEnabled = WallpaperScheduleManager.isEnabled(context),

        wakeType = prefs.getString("wake_type", "Fundido suave (Soft Drop)")
            ?: "Fundido suave (Soft Drop)",
        wakeDuration = prefs.getFloat("wake_duration", 1200f),
        wakeZoom = prefs.getFloat("wake_zoom", 1.08f),
        rippleDuration = prefs.getFloat("ripple_duration", 2500f),
        wakeParticleDensity = prefs.getFloat("wake_particle_density", 0.60f),
        wakeGlassIntensity = prefs.getFloat("wake_glass_intensity", 0.65f),


        transitionType = prefs.getString("transition_type", "Crossfade Normal")
            ?: "Crossfade Normal",
        unlockDuration = prefs.getFloat("unlock_duration", 750f),
        unlockZoom = prefs.getFloat("unlock_zoom", 1.05f),
        unlockParticleDensity = prefs.getFloat("unlock_particle_density", 0.65f),
        unlockGlassIntensity = prefs.getFloat("unlock_glass_intensity", 0.65f),

        weatherType = prefs.getString("weather_type", "Desactivado") ?: "Desactivado",
        weatherUnlockAnimEnabled = prefs.getBoolean("weather_unlock_anim_enabled", true),

        parallaxEnabled = prefs.getBoolean("parallax_enabled", true),
        parallaxPageCount = pageCount,
        parallaxHomePage = homePage,

        homeDimLevel = prefs.getFloat("dim_manual_level", 0.20f),
        homeDimInLightMode = homeDimInLight,
        lockDimLevel = prefs.getFloat("lock_dim_level", 0.20f),
        lockDimInLightMode = prefs.getBoolean("lock_dim_in_light_mode", false),

        musicBackgroundEnabled = prefs.getBoolean("music_background", false),
        musicZoom = prefs.getFloat("music_zoom", 1.25f),
        musicScrim = prefs.getFloat("music_scrim", 0.35f),
        musicBgStyle = prefs.getString("music_bg_style", MusicBgStyle.MESH.prefValue)
            ?: MusicBgStyle.MESH.prefValue,

        chargingEnabled = prefs.getBoolean("charging_enabled", true),
        chargingStyle = prefs.getString("charging_style", "particles") ?: "particles",
        chargingUHeight = prefs.getFloat("charging_u_height", 0.35f),
        chargingPortEdge = prefs.getInt("charging_port_edge", 0),
        chargingParticleDensity = prefs.getFloat("charging_particle_density", 0.60f),
        chargingPulseHeight = prefs.getFloat("charging_pulse_height", 0.35f),

        batterySaverEnabled = prefs.getBoolean("battery_saver_enabled", true),
        lightModeEnabled = prefs.getBoolean("light_mode_enabled", false)
    )
}

fun savePaliwallsConfig(
    prefs: SharedPreferences,
    context: Context,
    config: PaliwallsConfig,
    scheduleSlotCount: Int,
    scheduleSlots: List<WallpaperScheduleSlot>
) {
    val editor = prefs.edit()

    config.lockUriStr?.let { editor.putString("lock_uri", it) }
    config.homeUriStr?.let { editor.putString("home_uri", it) }
    if (config.lockLandUriStr != null) {
        editor.putString("lock_uri_land", config.lockLandUriStr)
    } else {
        editor.remove("lock_uri_land")
    }
    if (config.homeLandUriStr != null) {
        editor.putString("home_uri_land", config.homeLandUriStr)
    } else {
        editor.remove("home_uri_land")
    }

    editor.putString("wake_type", config.wakeType)
    editor.putFloat("wake_duration", config.wakeDuration)
    editor.putFloat("wake_zoom", config.wakeZoom)
    editor.putFloat("ripple_duration", config.rippleDuration)
    editor.putFloat("wake_particle_density", config.wakeParticleDensity)
    editor.putFloat("wake_glass_intensity", config.wakeGlassIntensity)

    editor.putString("transition_type", config.transitionType)
    editor.putFloat("unlock_duration", config.unlockDuration)
    editor.putFloat("unlock_zoom", config.unlockZoom)
    editor.putFloat("unlock_particle_density", config.unlockParticleDensity)
    editor.putFloat("unlock_glass_intensity", config.unlockGlassIntensity)

    editor.putString("weather_type", config.weatherType)
    editor.putBoolean("weather_unlock_anim_enabled", config.weatherUnlockAnimEnabled)

    editor.putBoolean("parallax_enabled", config.parallaxEnabled)
    editor.putInt("parallax_page_count", config.parallaxPageCount)
    editor.putInt(
        "parallax_home_page",
        config.parallaxHomePage.coerceIn(1, config.parallaxPageCount)
    )

    editor.putFloat("dim_manual_level", config.homeDimLevel)
    editor.putBoolean("home_dim_in_light_mode", config.homeDimInLightMode)
    editor.putBoolean("dim_auto_dark_mode", !config.homeDimInLightMode)
    editor.putFloat("lock_dim_level", config.lockDimLevel)
    editor.putBoolean("lock_dim_in_light_mode", config.lockDimInLightMode)

    editor.putBoolean("music_background", config.musicBackgroundEnabled)
    editor.putFloat("music_zoom", config.musicZoom)
    editor.putFloat("music_scrim", config.musicScrim)
    editor.putString("music_bg_style", config.musicBgStyle)

    editor.putBoolean("charging_enabled", config.chargingEnabled)
    editor.putString("charging_style", config.chargingStyle)
    editor.putFloat("charging_u_height", config.chargingUHeight)
    editor.putInt("charging_port_edge", config.chargingPortEdge)
    editor.putFloat("charging_particle_density", config.chargingParticleDensity)
    editor.putFloat("charging_pulse_height", config.chargingPulseHeight)

    editor.putBoolean("battery_saver_enabled", config.batterySaverEnabled)
    editor.putBoolean("light_mode_enabled", config.lightModeEnabled)

    WallpaperScheduleManager.saveConfig(
        context,
        config.scheduleEnabled,
        scheduleSlotCount,
        scheduleSlots
    )

    editor.apply()
}

val PaliwallsConfigSaver: Saver<PaliwallsConfig, Any> = mapSaver(
    save = { c ->
        mapOf(
            "lockUriStr" to c.lockUriStr,
            "homeUriStr" to c.homeUriStr,
            "lockLandUriStr" to c.lockLandUriStr,
            "homeLandUriStr" to c.homeLandUriStr,
            "scheduleEnabled" to c.scheduleEnabled,
            "wakeType" to c.wakeType,
            "wakeDuration" to c.wakeDuration,
            "wakeZoom" to c.wakeZoom,
            "rippleDuration" to c.rippleDuration,
            "wakeParticleDensity" to c.wakeParticleDensity,
            "wakeGlassIntensity" to c.wakeGlassIntensity,
            "transitionType" to c.transitionType,
            "unlockDuration" to c.unlockDuration,
            "unlockZoom" to c.unlockZoom,
            "unlockParticleDensity" to c.unlockParticleDensity,
            "unlockGlassIntensity" to c.unlockGlassIntensity,
            "weatherType" to c.weatherType,
            "weatherUnlockAnimEnabled" to c.weatherUnlockAnimEnabled,
            "parallaxEnabled" to c.parallaxEnabled,
            "parallaxPageCount" to c.parallaxPageCount,
            "parallaxHomePage" to c.parallaxHomePage,
            "homeDimLevel" to c.homeDimLevel,
            "homeDimInLightMode" to c.homeDimInLightMode,
            "lockDimLevel" to c.lockDimLevel,
            "lockDimInLightMode" to c.lockDimInLightMode,
            "musicBackgroundEnabled" to c.musicBackgroundEnabled,
            "musicZoom" to c.musicZoom,
            "musicScrim" to c.musicScrim,
            "musicBgStyle" to c.musicBgStyle,
            "chargingEnabled" to c.chargingEnabled,
            "chargingStyle" to c.chargingStyle,
            "chargingUHeight" to c.chargingUHeight,
            "chargingPortEdge" to c.chargingPortEdge,
            "chargingParticleDensity" to c.chargingParticleDensity,
            "chargingPulseHeight" to c.chargingPulseHeight,
            "batterySaverEnabled" to c.batterySaverEnabled,
            "lightModeEnabled" to c.lightModeEnabled
        )
    },
    restore = { m ->
        PaliwallsConfig(
            lockUriStr = m["lockUriStr"] as? String,
            homeUriStr = m["homeUriStr"] as? String,
            lockLandUriStr = m["lockLandUriStr"] as? String,
            homeLandUriStr = m["homeLandUriStr"] as? String,
            scheduleEnabled = m["scheduleEnabled"] as? Boolean ?: false,
            wakeType = m["wakeType"] as? String ?: "Fundido suave (Soft Drop)",
            wakeDuration = m["wakeDuration"] as? Float ?: 1200f,
            wakeZoom = m["wakeZoom"] as? Float ?: 1.08f,
            rippleDuration = m["rippleDuration"] as? Float ?: 2500f,
            wakeParticleDensity = m["wakeParticleDensity"] as? Float ?: 0.60f,
            wakeGlassIntensity = m["wakeGlassIntensity"] as? Float ?: 0.65f,
            transitionType = m["transitionType"] as? String ?: "Crossfade Normal",
            unlockDuration = m["unlockDuration"] as? Float ?: 750f,
            unlockZoom = m["unlockZoom"] as? Float ?: 1.05f,
            unlockParticleDensity = m["unlockParticleDensity"] as? Float ?: 0.65f,
            unlockGlassIntensity = m["unlockGlassIntensity"] as? Float ?: 0.65f,
            weatherType = m["weatherType"] as? String ?: "Desactivado",
            weatherUnlockAnimEnabled = m["weatherUnlockAnimEnabled"] as? Boolean ?: true,
            parallaxEnabled = m["parallaxEnabled"] as? Boolean ?: true,
            parallaxPageCount = m["parallaxPageCount"] as? Int ?: 3,
            parallaxHomePage = m["parallaxHomePage"] as? Int ?: 1,
            homeDimLevel = m["homeDimLevel"] as? Float ?: 0.20f,
            homeDimInLightMode = m["homeDimInLightMode"] as? Boolean ?: false,
            lockDimLevel = m["lockDimLevel"] as? Float ?: 0.20f,
            lockDimInLightMode = m["lockDimInLightMode"] as? Boolean ?: false,
            musicBackgroundEnabled = m["musicBackgroundEnabled"] as? Boolean ?: false,
            musicZoom = m["musicZoom"] as? Float ?: 1.25f,
            musicScrim = m["musicScrim"] as? Float ?: 0.35f,
            musicBgStyle = m["musicBgStyle"] as? String ?: MusicBgStyle.MESH.prefValue,
            chargingEnabled = m["chargingEnabled"] as? Boolean ?: true,
            chargingStyle = m["chargingStyle"] as? String ?: "particles",
            chargingUHeight = m["chargingUHeight"] as? Float ?: 0.35f,
            chargingPortEdge = m["chargingPortEdge"] as? Int ?: 0,
            chargingParticleDensity = m["chargingParticleDensity"] as? Float ?: 0.60f,
            chargingPulseHeight = m["chargingPulseHeight"] as? Float ?: 0.35f,
            batterySaverEnabled = m["batterySaverEnabled"] as? Boolean ?: true,
            lightModeEnabled = m["lightModeEnabled"] as? Boolean ?: false
        )
    }
)

data class EffectiveWallpaperUris(
    val portUri: Uri?,
    val landUri: Uri?
)

fun resolveEffectiveWallpaperUris(
    isLock: Boolean,
    config: PaliwallsConfig,
    activeSlot: WallpaperScheduleSlot?
): EffectiveWallpaperUris {
    val mainPortUri = (if (isLock) config.lockUriStr else config.homeUriStr)?.let { Uri.parse(it) }
    val mainLandUri = (if (isLock) config.lockLandUriStr else config.homeLandUriStr)?.let { Uri.parse(it) }

    val slotPortFile = (if (isLock) activeSlot?.lockPortraitPath else activeSlot?.homePortraitPath)
        ?.let { File(it) }
        ?.takeIf { it.exists() && it.length() > 0L }

    val slotLandFile = (if (isLock) activeSlot?.lockLandscapePath else activeSlot?.homeLandscapePath)
        ?.let { File(it) }
        ?.takeIf { it.exists() && it.length() > 0L }

    val portUri = slotPortFile?.let { Uri.fromFile(it) } ?: mainPortUri
    val landUri = when {
        slotLandFile != null -> Uri.fromFile(slotLandFile)
        slotPortFile != null -> Uri.fromFile(slotPortFile)
        else -> mainLandUri
    }

    return EffectiveWallpaperUris(portUri = portUri, landUri = landUri)
}

object OriginalWallpaperStore {
    fun getOriginalFile(context: Context, isLock: Boolean): File {
        val name = if (isLock) "original_lock_source.jpg" else "original_home_source.jpg"
        return File(context.filesDir, name)
    }

    fun getScheduleOriginalFile(context: Context, slotIndex: Int, isLock: Boolean): File {
        val tag = if (isLock) "lock" else "home"
        return File(context.filesDir, "original_schedule_${slotIndex}_${tag}.jpg")
    }

    fun hasOriginal(context: Context, isLock: Boolean): Boolean {
        val file = getOriginalFile(context, isLock)
        return file.exists() && file.length() > 0L
    }

    fun saveOriginalCopy(context: Context, sourceFile: File, isLock: Boolean): File? {
        return try {
            val target = getOriginalFile(context, isLock)
            if (sourceFile.absolutePath != target.absolutePath) {
                sourceFile.copyTo(target, overwrite = true)
            }
            target
        } catch (_: Exception) {
            null
        }
    }

    fun saveScheduleOriginalCopy(
        context: Context,
        sourceFile: File,
        slotIndex: Int,
        isLock: Boolean
    ): File? {
        return try {
            val target = getScheduleOriginalFile(context, slotIndex, isLock)
            if (sourceFile.absolutePath != target.absolutePath) {
                sourceFile.copyTo(target, overwrite = true)
            }
            target
        } catch (_: Exception) {
            null
        }
    }

    private fun uriStringToExistingFile(uriStr: String?): File? {
        if (uriStr.isNullOrBlank()) return null
        return try {
            val parsed = Uri.parse(uriStr)
            val path = if (parsed.scheme == "file") parsed.path else uriStr
            path?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        } catch (_: Exception) {
            null
        }
    }

    fun resolveRecropSourceFile(
        context: Context,
        isLock: Boolean,
        activeSlot: WallpaperScheduleSlot?,
        fallbackUriStr: String?
    ): File? {
        if (activeSlot != null) {
            val scheduleOriginal = getScheduleOriginalFile(context, activeSlot.index, isLock)
            if (scheduleOriginal.exists() && scheduleOriginal.length() > 0L) {
                return scheduleOriginal
            }
            val slotPort = (if (isLock) activeSlot.lockPortraitPath else activeSlot.homePortraitPath)
                ?.let { File(it) }
                ?.takeIf { it.exists() && it.length() > 0L }
            if (slotPort != null) return slotPort

            val slotLand = (if (isLock) activeSlot.lockLandscapePath else activeSlot.homeLandscapePath)
                ?.let { File(it) }
                ?.takeIf { it.exists() && it.length() > 0L }
            if (slotLand != null) return slotLand
        }

        val mainOriginal = getOriginalFile(context, isLock)
        if (mainOriginal.exists() && mainOriginal.length() > 0L) {
            return mainOriginal
        }
        return uriStringToExistingFile(fallbackUriStr)
    }

    fun copyToRecropTemp(context: Context, sourceFile: File): File? {
        return try {
            val temp = File(context.cacheDir, "recrop_temp_source.jpg")
            sourceFile.copyTo(temp, overwrite = true)
            temp
        } catch (_: Exception) {
            null
        }
    }

    fun clearRecropTemp(context: Context) {
        try {
            File(context.cacheDir, "recrop_temp_source.jpg").delete()
        } catch (_: Exception) {
        }
    }
}

fun resolveActiveScheduleSlot(
    slots: List<WallpaperScheduleSlot>,
    slotCount: Int,
    currentMinutesOfDay: Int
): WallpaperScheduleSlot? {
    val activeSlots = slots.take(slotCount.coerceAtLeast(0))
    if (activeSlots.isEmpty()) return null

    val sorted = activeSlots.sortedWith(
        compareBy<WallpaperScheduleSlot> { it.hour * 60 + it.minute }
            .thenBy { it.index }
    )
    return sorted.lastOrNull { (it.hour * 60 + it.minute) <= currentMinutesOfDay }
        ?: sorted.last()
}

