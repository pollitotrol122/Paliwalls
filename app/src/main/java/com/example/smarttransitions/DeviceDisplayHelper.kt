package com.example.smarttransitions

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.view.Display
import androidx.window.layout.WindowMetricsCalculator
import java.io.File
import kotlin.math.max
import kotlin.math.min

enum class DeviceFormFactor {
    PHONE,
    FOLDABLE,
    TABLET
}

data class DeviceDisplayInfo(
    val formFactor: DeviceFormFactor,
    val isFolded: Boolean,
    val realWidthPx: Int,
    val realHeightPx: Int
) {
    val isTablet: Boolean get() = formFactor == DeviceFormFactor.TABLET
    val isFoldable: Boolean get() = formFactor == DeviceFormFactor.FOLDABLE
    val shortSidePx: Int get() = min(realWidthPx, realHeightPx).coerceAtLeast(720)
    val longSidePx: Int get() = max(realWidthPx, realHeightPx).coerceAtLeast(1080)
}

object DeviceDisplayHelper {

    fun getRealDisplaySizePx(context: Context): Pair<Int, Int> {
        val activity = context as? Activity
        if (activity != null) {
            val bounds = WindowMetricsCalculator.getOrCreate()
                .computeMaximumWindowMetrics(activity).bounds
            if (bounds.width() > 0 && bounds.height() > 0) {
                return bounds.width() to bounds.height()
            }
        }
        val dm = context.resources.displayMetrics
        return dm.widthPixels.coerceAtLeast(1080) to dm.heightPixels.coerceAtLeast(1920)
    }

    fun hasFoldableHardware(context: Context, hasActiveFoldingFeature: Boolean): Boolean {
        if (hasActiveFoldingFeature) return true

        // 1. Sensor oficial de ángulo de bisagra (plegables reales y emulador Pixel Fold)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)
        ) {
            return true
        }

        // 2. Respaldo: sensor físico de bisagra (100% API pública desde Android 11)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val sensorManager =
                    context.getSystemService(Context.SENSOR_SERVICE) as android.hardware.SensorManager
                if (sensorManager.getDefaultSensor(android.hardware.Sensor.TYPE_HINGE_ANGLE) != null) {
                    return true
                }
            } catch (_: Exception) {
                // Ignoramos si el dispositivo no expone el sensor
            }
        }

        // 3. Respaldo adicional con pantallas reportadas por el sistema (API pública)
        try {
            val displayManager =
                context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val allDisplays = displayManager.displays
            val internalCount = allDisplays.count { d ->
                d.displayId == Display.DEFAULT_DISPLAY ||
                        d.name.contains("Built-in", ignoreCase = true) ||
                        d.name.contains("Inner", ignoreCase = true) ||
                        d.name.contains("Cover", ignoreCase = true)
            }
            if (internalCount >= 2) return true
        } catch (_: Exception) {
            // Ignoramos si el fabricante restringe el listado de displays
        }

        return false
    }

    fun inspectDevice(context: Context, hasActiveFoldingFeature: Boolean): DeviceDisplayInfo {
        val (wPx, hPx) = getRealDisplaySizePx(context)
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val minWidthDp = min(wPx, hPx) / density
        val ratio = max(wPx, hPx).toFloat() / min(wPx, hPx).coerceAtLeast(1).toFloat()

        val isFoldable = hasFoldableHardware(context, hasActiveFoldingFeature)

        return when {
            isFoldable -> {
                // Desplegado: hay FoldingFeature activo, pantalla >= 600dp o proporción casi cuadrada
                val isUnfolded = hasActiveFoldingFeature || minWidthDp >= 600f || ratio < 1.50f
                DeviceDisplayInfo(
                    formFactor = DeviceFormFactor.FOLDABLE,
                    isFolded = !isUnfolded,
                    realWidthPx = wPx,
                    realHeightPx = hPx
                )
            }
            minWidthDp >= 600f -> {
                DeviceDisplayInfo(
                    formFactor = DeviceFormFactor.TABLET,
                    isFolded = false,
                    realWidthPx = wPx,
                    realHeightPx = hPx
                )
            }
            else -> {
                DeviceDisplayInfo(
                    formFactor = DeviceFormFactor.PHONE,
                    isFolded = false,
                    realWidthPx = wPx,
                    realHeightPx = hPx
                )
            }
        }
    }

    // Copia la foto elegida a caché temporal para recortarla 2 veces seguidas en Tablet sin perder permisos
    fun copyUriToTempCropSource(context: Context, sourceUri: Uri): File? {
        return try {
            val tempFile = File(context.cacheDir, "paliwalls_crop_source.tmp")
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: return null
            if (tempFile.exists() && tempFile.length() > 0L) tempFile else null
        } catch (_: Exception) {
            null
        }
    }

    fun clearTempCropSource(context: Context) {
        try {
            File(context.cacheDir, "paliwalls_crop_source.tmp").delete()
        } catch (_: Exception) {
        }
    }
}