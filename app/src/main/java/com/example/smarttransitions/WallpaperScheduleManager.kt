package com.example.smarttransitions

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import kotlin.math.max

data class WallpaperScheduleSlot(
    val index: Int,
    val hour: Int,
    val minute: Int,
    val homePortraitPath: String? = null,
    val homeLandscapePath: String? = null, // Preparado para Modo Tablet
    val lockPortraitPath: String? = null,
    val lockLandscapePath: String? = null  // Preparado para Modo Tablet
) {
    val totalMinutes: Int get() = hour * 60 + minute
}

object WallpaperScheduleManager {

    const val PREFS_NAME = "WallpaperPrefs"
    const val MAX_SLOTS = 6
    const val MIN_SLOTS = 2

    private const val KEY_ENABLED = "schedule_wallpapers_enabled"
    private const val KEY_COUNT = "schedule_wallpapers_count"
    private const val KEY_SLOTS_JSON = "schedule_wallpapers_slots_json"

    private val defaultTimes = listOf(
        7 to 0,   // Horario 1: Mañana
        13 to 0,  // Horario 2: Mediodía
        18 to 0,  // Horario 3: Atardecer
        22 to 0,  // Horario 4: Noche
        2 to 0,   // Horario 5: Madrugada
        10 to 0   // Horario 6: Media mañana
    )

    fun isEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
    }

    fun getSlotCount(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_COUNT, MIN_SLOTS)
            .coerceIn(MIN_SLOTS, MAX_SLOTS)
    }

    fun loadSlots(context: Context): List<WallpaperScheduleSlot> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SLOTS_JSON, null)
        val parsed = mutableMapOf<Int, WallpaperScheduleSlot>()

        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val idx = obj.optInt("index", i).coerceIn(0, MAX_SLOTS - 1)
                    val (defH, defM) = defaultTimes[idx]
                    parsed[idx] = WallpaperScheduleSlot(
                        index = idx,
                        hour = obj.optInt("hour", defH).coerceIn(0, 23),
                        minute = obj.optInt("minute", defM).coerceIn(0, 59),
                        homePortraitPath = obj.optString("homePortraitPath", "").ifBlank { null },
                        homeLandscapePath = obj.optString("homeLandscapePath", "").ifBlank { null },
                        lockPortraitPath = obj.optString("lockPortraitPath", "").ifBlank { null },
                        lockLandscapePath = obj.optString("lockLandscapePath", "").ifBlank { null }
                    )
                }
            } catch (_: Exception) {
                // Si el JSON llegara corrupto, regeneramos los valores base sin crashear
            }
        }

        return List(MAX_SLOTS) { idx ->
            parsed[idx] ?: WallpaperScheduleSlot(
                index = idx,
                hour = defaultTimes[idx].first,
                minute = defaultTimes[idx].second
            )
        }
    }

    fun saveConfig(
        context: Context,
        enabled: Boolean,
        slotCount: Int,
        slots: List<WallpaperScheduleSlot>
    ) {
        val arr = JSONArray()
        slots.take(MAX_SLOTS).forEachIndexed { idx, slot ->
            val obj = JSONObject().apply {
                put("index", idx)
                put("hour", slot.hour.coerceIn(0, 23))
                put("minute", slot.minute.coerceIn(0, 59))
                put("homePortraitPath", slot.homePortraitPath ?: "")
                put("homeLandscapePath", slot.homeLandscapePath ?: "")
                put("lockPortraitPath", slot.lockPortraitPath ?: "")
                put("lockLandscapePath", slot.lockLandscapePath ?: "")
            }
            arr.put(obj)
        }

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putInt(KEY_COUNT, slotCount.coerceIn(MIN_SLOTS, MAX_SLOTS))
            .putString(KEY_SLOTS_JSON, arr.toString())
            .apply()
    }

    // ✨ Archivo interno único por franja, destino (inicio/bloqueo) y orientación
    fun getDestinationFile(
        context: Context,
        slotIndex: Int,
        isLock: Boolean,
        isLandscape: Boolean = false
    ): File {
        val dir = File(context.filesDir, "scheduled_wallpapers").apply {
            if (!exists()) mkdirs()
        }
        val target = if (isLock) "lock" else "home"
        val orient = if (isLandscape) "land" else "port"
        return File(dir, "slot_${slotIndex}_${target}_${orient}.jpg")
    }

    // ✨ Devuelve la franja activa según la hora actual del celular (con salto circular a medianoche)
    fun getActiveSlot(context: Context): WallpaperScheduleSlot? {
        if (!isEnabled(context)) return null
        val count = getSlotCount(context)
        val activeSlots = loadSlots(context).take(count)
        if (activeSlots.isEmpty()) return null

        val cal = Calendar.getInstance()
        val nowMinutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

        val sorted = activeSlots.sortedBy { it.totalMinutes }
        return sorted.lastOrNull { it.totalMinutes <= nowMinutes } ?: sorted.last()
    }

    fun resolveHomePath(slot: WallpaperScheduleSlot, isLandscape: Boolean): String? {
        val primary = if (isLandscape) slot.homeLandscapePath else slot.homePortraitPath
        val fallback = if (isLandscape) slot.homePortraitPath else slot.homeLandscapePath
        return listOfNotNull(primary, fallback).firstOrNull { File(it).exists() }
    }

    fun resolveLockPath(slot: WallpaperScheduleSlot, isLandscape: Boolean): String? {
        val primary = if (isLandscape) slot.lockLandscapePath else slot.lockPortraitPath
        val fallback = if (isLandscape) slot.lockPortraitPath else slot.lockLandscapePath
        return listOfNotNull(primary, fallback).firstOrNull { File(it).exists() }
    }

    // ✨ Decodifica y escala en center-crop exacto al tamaño de la pantalla (cuida la RAM)
    fun loadScaledBitmap(path: String?, targetW: Int, targetH: Int): Bitmap? {
        if (path.isNullOrBlank() || targetW <= 0 || targetH <= 0) return null
        val file = File(path)
        if (!file.exists()) return null

        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            while ((bounds.outWidth / (sampleSize * 2)) >= targetW &&
                (bounds.outHeight / (sampleSize * 2)) >= targetH
            ) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null

            if (decoded.width == targetW && decoded.height == targetH) {
                return decoded
            }

            val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val scale = max(targetW.toFloat() / decoded.width, targetH.toFloat() / decoded.height)
            val matrix = Matrix().apply {
                postScale(scale, scale)
                postTranslate(
                    (targetW - decoded.width * scale) * 0.5f,
                    (targetH - decoded.height * scale) * 0.5f
                )
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(decoded, matrix, paint)
            decoded.recycle()
            out
        } catch (_: Exception) {
            null
        }
    }

    // ✨ Carga ligera para las miniaturas dentro del menú de configuración
    fun loadThumbnail(path: String?, maxSide: Int = 360): Bitmap? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.exists()) return null

        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) {
                sample *= 2
            }
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        } catch (_: Exception) {
            null
        }
    }

    // ✨ Carga ligera de miniatura desde URI del menú principal (o drawable por defecto)
    fun loadThumbnailFromUriOrRes(
        context: Context,
        uriString: String?,
        fallbackResId: Int,
        maxSide: Int = 360
    ): Bitmap? {
        if (!uriString.isNullOrBlank()) {
            try {
                val uri = android.net.Uri.parse(uriString)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    var sample = 1
                    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) {
                        sample *= 2
                    }
                    context.contentResolver.openInputStream(uri)?.use {
                        return BitmapFactory.decodeStream(
                            it,
                            null,
                            BitmapFactory.Options().apply { inSampleSize = sample }
                        )
                    }
                }
            } catch (_: Exception) {
                // Cae al drawable por defecto si el URI ya no existe
            }
        }
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(context.resources, fallbackResId, bounds)
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) {
                sample *= 2
            }
            BitmapFactory.decodeResource(
                context.resources,
                fallbackResId,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        } catch (_: Exception) {
            null
        }
    }
}