package com.example.smarttransitions

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.TreeMap
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.max

data class PaliSaveExportOptions(
    val fileName: String,
    val includeMedia: Boolean = true
)

data class PaliSaveSlotPreview(
    val index: Int,
    val hour: Int,
    val minute: Int,
    val enabled: Boolean,
    val lockThumb: Bitmap?,
    val homeThumb: Bitmap?,
    val hasLandscapeCrop: Boolean
)

data class PaliSavePreview(
    val stagingDir: File,
    val displayName: String,
    val formatVersion: Int,
    val isTampered: Boolean,
    val hasAnimations: Boolean,
    val hasSettings: Boolean,
    val hasMainWallpapers: Boolean,
    val mainHasLandscapeCrop: Boolean,
    val mainLockThumb: Bitmap?,
    val mainHomeThumb: Bitmap?,
    val scheduleEnabledInBackup: Boolean,
    val scheduleSlots: List<PaliSaveSlotPreview>
)

data class PaliSaveImportSelection(
    val applyAnimations: Boolean,
    val applySettings: Boolean,
    val applyMainWallpapers: Boolean,
    val selectedScheduleSlotIndices: Set<Int>
)

data class PaliSaveExportResult(
    val success: Boolean,
    val savedFileName: String,
    val errorMessage: String? = null
)

data class PaliSaveInspectResult(
    val preview: PaliSavePreview? = null,
    val errorMessage: String? = null
)

data class PaliSaveApplyResult(
    val success: Boolean,
    val errorMessage: String? = null,
    val musicNeedsNotificationPermission: Boolean = false,
    val appliedWeatherType: String? = null
)

/**
 * Engine-agnostic .palisave backup & restore manager.
 * Operates exclusively via Android SAF, SharedPreferences, and internal app files so archives
 * transfer cleanly between the Stable (HWUI/AGSL) and Experimental (OpenGL ES) branches.
 */
object PaliSaveManager {

    const val FORMAT_VERSION = 1
    const val FILE_EXTENSION = ".palisave"

    private const val PREFS_NAME = "WallpaperPrefs"
    private const val APP_NAME = "Paliwalls"
    private const val APP_VERSION = "1.0"
    private const val STAGING_PREFIX = "palisave_staging_"
    private const val MEDIA_DIR_NAME = "palisave_media"
    private const val IMPORT_NONCE_KEY = "palisave_import_nonce"

    // Shared across Stable & OpenGL Lab so cross-branch transfers pass integrity verification.
    private const val HMAC_KEY = "Paliwalls::PaliSave::v1::Seal#9f3a7c2e1b8d4065"
    private const val HMAC_ALGO = "HmacSHA256"

    // Hard security limits enforced unconditionally on every import.
    private const val MAX_ZIP_ENTRIES = 32
    private const val MAX_JSON_BYTES = 100L * 1024L          // 100 KB
    private const val MAX_IMAGE_BYTES = 20L * 1024L * 1024L  // 20 MB
    private const val MAX_TOTAL_BYTES = 150L * 1024L * 1024L // 150 MB
    private const val MAX_IMAGE_DIM_IMPORT = 8192
    private const val MAX_IMAGE_PIXELS_IMPORT = 40_000_000L
    private const val MAX_IMAGE_DIM_EXPORT = 4096
    private const val JPEG_EXPORT_QUALITY = 93
    private const val THUMB_MAX_SIDE = 240

    private val ALLOWED_ENTRY_PATTERNS = listOf(
        Regex("^manifest\\.json$"),
        Regex("^prefs\\.json$"),
        Regex("^media/main_(lock|home)(_land)?\\.(jpg|jpeg|png|webp)$"),
        Regex("^media/schedule/slot_[0-5]_(lock|home)(_land)?\\.(jpg|jpeg|png|webp)$")
    )
    private val ILLEGAL_FILENAME_CHARS = Regex("[\\\\/:*?\"<>|\\x00-\\x1F]")
    private val MEDIA_EXTENSIONS = listOf("jpg", "jpeg", "png", "webp")

    private const val DEFAULT_WAKE_TYPE = "Fundido suave (Soft Drop)"
    private const val DEFAULT_TRANSITION_TYPE = "Crossfade Normal"

    fun defaultExportBaseName(): String {
        val fmt = SimpleDateFormat("dd-MM-yy_HH-mm", Locale.US)
        return "Paliwalls_${fmt.format(Date())}"
    }

    /**
     * Strips illegal filesystem characters and duplicate .palisave suffixes, returning the clean base name.
     */
    fun sanitizeBaseName(raw: String): String {
        var cleaned = ILLEGAL_FILENAME_CHARS.replace(raw.trim(), "")
        while (cleaned.lowercase(Locale.US).endsWith(FILE_EXTENSION)) {
            cleaned = cleaned.dropLast(FILE_EXTENSION.length).trimEnd()
        }
        cleaned = cleaned.trim().trimEnd('.')
        return cleaned.ifBlank { defaultExportBaseName() }
    }

    fun formatFullFileName(raw: String): String = "${sanitizeBaseName(raw)}$FILE_EXTENSION"

    fun sweepOrphanStagingDirs(context: Context) {
        try {
            context.cacheDir.listFiles()
                ?.filter { it.isDirectory && it.name.startsWith(STAGING_PREFIX) }
                ?.forEach { it.deleteRecursively() }
        } catch (_: Exception) {}
    }

    fun discardPreview(preview: PaliSavePreview?) {
        if (preview == null) return
        preview.mainLockThumb?.takeIf { !it.isRecycled }?.recycle()
        preview.mainHomeThumb?.takeIf { !it.isRecycled }?.recycle()
        preview.scheduleSlots.forEach { slot ->
            slot.lockThumb?.takeIf { !it.isRecycled }?.recycle()
            slot.homeThumb?.takeIf { !it.isRecycled }?.recycle()
        }
        try {
            if (preview.stagingDir.exists()) {
                preview.stagingDir.deleteRecursively()
            }
        } catch (_: Exception) {}
    }

    // =========================================================================
    // 1. Export (.palisave ZIP creation via SAF)
    // =========================================================================

    private data class ExportMediaJob(
        val zipPath: String,
        val uriString: String? = null,
        val filePath: String? = null
    )

    suspend fun exportToUri(
        context: Context,
        destUri: Uri,
        options: PaliSaveExportOptions,
        onProgress: ((completed: Int, total: Int) -> Unit)? = null
    ): PaliSaveExportResult = withContext(Dispatchers.IO) {
        val finalName = formatFullFileName(options.fileName)
        try {
            // Read saved preferences directly (never include unsaved UI drafts).
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val savedConfig = loadPaliwallsConfig(prefs, context)
            val scheduleEnabled = WallpaperScheduleManager.isEnabled(context)
            val slotCount = WallpaperScheduleManager.getSlotCount(context)
            val activeSlots = WallpaperScheduleManager.loadSlots(context).take(slotCount)

            val mediaJobs = mutableListOf<ExportMediaJob>()
            if (options.includeMedia) {
                savedConfig.lockUriStr?.takeIf { it.isNotBlank() }?.let {
                    mediaJobs.add(ExportMediaJob("media/main_lock.jpg", uriString = it))
                }
                savedConfig.homeUriStr?.takeIf { it.isNotBlank() }?.let {
                    mediaJobs.add(ExportMediaJob("media/main_home.jpg", uriString = it))
                }
                savedConfig.lockLandUriStr?.takeIf { it.isNotBlank() }?.let {
                    mediaJobs.add(ExportMediaJob("media/main_lock_land.jpg", uriString = it))
                }
                savedConfig.homeLandUriStr?.takeIf { it.isNotBlank() }?.let {
                    mediaJobs.add(ExportMediaJob("media/main_home_land.jpg", uriString = it))
                }

                activeSlots.forEachIndexed { idx, slot ->
                    slot.lockPortraitPath?.takeIf { File(it).exists() && File(it).length() > 0L }?.let {
                        mediaJobs.add(ExportMediaJob("media/schedule/slot_${idx}_lock.jpg", filePath = it))
                    }
                    slot.homePortraitPath?.takeIf { File(it).exists() && File(it).length() > 0L }?.let {
                        mediaJobs.add(ExportMediaJob("media/schedule/slot_${idx}_home.jpg", filePath = it))
                    }
                    slot.lockLandscapePath?.takeIf { File(it).exists() && File(it).length() > 0L }?.let {
                        mediaJobs.add(ExportMediaJob("media/schedule/slot_${idx}_lock_land.jpg", filePath = it))
                    }
                    slot.homeLandscapePath?.takeIf { File(it).exists() && File(it).length() > 0L }?.let {
                        mediaJobs.add(ExportMediaJob("media/schedule/slot_${idx}_home_land.jpg", filePath = it))
                    }
                }
            }

            // Sorted map guarantees deterministic ordering for HMAC calculation and ZIP writing.
            val mediaBytesMap = TreeMap<String, ByteArray>()
            val totalSteps = max(mediaJobs.size, 1)
            if (mediaJobs.isNotEmpty()) {
                onProgress?.invoke(0, mediaJobs.size)
            }

            mediaJobs.forEachIndexed { idx, job ->
                val encoded = when {
                    job.uriString != null -> sanitizeAndEncodeJpegFromUri(context, Uri.parse(job.uriString))
                    job.filePath != null -> sanitizeAndEncodeJpegFromFile(File(job.filePath))
                    else -> null
                }
                if (encoded != null) {
                    mediaBytesMap[job.zipPath] = encoded
                }
                onProgress?.invoke(idx + 1, totalSteps)
            }

            // Build prefs.json with 3 explicit selective-import categories.
            val prefsJson = buildExportPrefsJson(savedConfig, scheduleEnabled, slotCount, activeSlots, mediaBytesMap.keys)
            val prefsBytes = prefsJson.toString(2).toByteArray(Charsets.UTF_8)

            // Compute tamper-detection HMAC over prefs.json + sorted media entries.
            val hmacHex = computeIntegrityHmacFromMemory(prefsBytes, mediaBytesMap)

            val hasMainWallpapers = mediaBytesMap.containsKey("media/main_lock.jpg") ||
                mediaBytesMap.containsKey("media/main_home.jpg") ||
                mediaBytesMap.containsKey("media/main_lock_land.jpg") ||
                mediaBytesMap.containsKey("media/main_home_land.jpg")
            val hasLandscapeCrops = mediaBytesMap.keys.any { it.contains("_land.") }

            val isoUtc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date())

            val manifestJson = JSONObject().apply {
                put("formatVersion", FORMAT_VERSION)
                put("appName", APP_NAME)
                put("appVersion", APP_VERSION)
                put("createdAt", isoUtc)
                put("includesMedia", options.includeMedia && mediaBytesMap.isNotEmpty())
                put("hasMainWallpapers", hasMainWallpapers)
                put("hasLandscapeCrops", hasLandscapeCrops)
                put("scheduleSlotCount", slotCount)
                put("integrityHmacSha256", hmacHex)
            }
            val manifestBytes = manifestJson.toString(2).toByteArray(Charsets.UTF_8)

            val outStream = context.contentResolver.openOutputStream(destUri, "wt")
                ?: return@withContext PaliSaveExportResult(
                    success = false,
                    savedFileName = finalName,
                    errorMessage = context.paliString(R.string.palisave_error_open_dest)
                )

            outStream.use { rawOut ->
                ZipOutputStream(rawOut).use { zos ->
                    zos.setLevel(Deflater.BEST_SPEED)
                    writeDeflatedEntry(zos, "manifest.json", manifestBytes)
                    writeDeflatedEntry(zos, "prefs.json", prefsBytes)
                    // JPEGs are already compressed; store without recompression for speed.
                    mediaBytesMap.forEach { (path, bytes) ->
                        writeStoredEntry(zos, path, bytes)
                    }
                }
            }

            PaliSaveExportResult(success = true, savedFileName = finalName)
        } catch (e: Exception) {
            PaliSaveExportResult(
                success = false,
                savedFileName = finalName,
                errorMessage = e.message ?: context.paliString(R.string.palisave_error_save)
            )
        }
    }

    private fun buildExportPrefsJson(
        config: PaliwallsConfig,
        scheduleEnabled: Boolean,
        slotCount: Int,
        activeSlots: List<WallpaperScheduleSlot>,
        packagedPaths: Set<String>
    ): JSONObject {
        // Easter Egg rule: never export unlock flag; substitute safe defaults if Goofy is active.
        val safeWakeType = if (isGoofyWakeValue(config.wakeType)) DEFAULT_WAKE_TYPE else config.wakeType
        val safeTransitionType = if (isGoofyTransitionValue(config.transitionType)) {
            DEFAULT_TRANSITION_TYPE
        } else {
            config.transitionType
        }

        val animationsObj = JSONObject().apply {
            put("wake_type", safeWakeType)
            put("wake_duration", config.wakeDuration.toDouble())
            put("wake_zoom", config.wakeZoom.toDouble())
            put("ripple_duration", config.rippleDuration.toDouble())
            put("wake_particle_density", config.wakeParticleDensity.toDouble())
            put("wake_glass_intensity", config.wakeGlassIntensity.toDouble())

            put("transition_type", safeTransitionType)
            put("unlock_duration", config.unlockDuration.toDouble())
            put("unlock_zoom", config.unlockZoom.toDouble())
            put("unlock_particle_density", config.unlockParticleDensity.toDouble())
            put("unlock_glass_intensity", config.unlockGlassIntensity.toDouble())

            put("charging_enabled", config.chargingEnabled)
            put("charging_style", config.chargingStyle)
            put("charging_u_height", config.chargingUHeight.toDouble())
            put("charging_particle_density", config.chargingParticleDensity.toDouble())
            put("charging_pulse_height", config.chargingPulseHeight.toDouble())
            // charging_port_edge intentionally excluded (hardware-specific).
        }

        val settingsObj = JSONObject().apply {
            put("music_background", config.musicBackgroundEnabled)
            put("music_bg_style", config.musicBgStyle)
            put("music_zoom", config.musicZoom.toDouble())
            put("music_scrim", config.musicScrim.toDouble())

            // Never export GPS coordinates, city name, or cached weather location.
            put("weather_type", config.weatherType)
            put("weather_unlock_anim_enabled", config.weatherUnlockAnimEnabled)

            put("dim_manual_level", config.homeDimLevel.toDouble())
            put("home_dim_in_light_mode", config.homeDimInLightMode)
            put("lock_dim_level", config.lockDimLevel.toDouble())
            put("lock_dim_in_light_mode", config.lockDimInLightMode)

            put("parallax_enabled", config.parallaxEnabled)
            put("parallax_page_count", config.parallaxPageCount)
            put("parallax_home_page", config.parallaxHomePage.coerceIn(1, config.parallaxPageCount))

            put("battery_saver_enabled", config.batterySaverEnabled)
            put("light_mode_enabled", config.lightModeEnabled)
        }

        val slotsArray = JSONArray()
        activeSlots.forEachIndexed { idx, slot ->
            val lockKey = "media/schedule/slot_${idx}_lock.jpg"
            val homeKey = "media/schedule/slot_${idx}_home.jpg"
            val lockLandKey = "media/schedule/slot_${idx}_lock_land.jpg"
            val homeLandKey = "media/schedule/slot_${idx}_home_land.jpg"

            slotsArray.put(
                JSONObject().apply {
                    put("index", idx)
                    put("hour", slot.hour.coerceIn(0, 23))
                    put("minute", slot.minute.coerceIn(0, 59))
                    put("enabled", true)
                    put("lockPath", if (lockKey in packagedPaths) lockKey else "")
                    put("homePath", if (homeKey in packagedPaths) homeKey else "")
                    put("lockLandPath", if (lockLandKey in packagedPaths) lockLandKey else "")
                    put("homeLandPath", if (homeLandKey in packagedPaths) homeLandKey else "")
                }
            )
        }

        val scheduleObj = JSONObject().apply {
            put("enabled", scheduleEnabled)
            put("slotCount", slotCount.coerceIn(WallpaperScheduleManager.MIN_SLOTS, WallpaperScheduleManager.MAX_SLOTS))
            put("slots", slotsArray)
        }

        return JSONObject().apply {
            put("animations", animationsObj)
            put("settings", settingsObj)
            put("schedule", scheduleObj)
        }
    }

    // =========================================================================
    // 2. Import Inspection (All 6 Security Shields Enforced Unconditionally)
    // =========================================================================

    suspend fun inspectArchive(
        context: Context,
        sourceUri: Uri
    ): PaliSaveInspectResult = withContext(Dispatchers.IO) {
        val res = context.createLocalizedResources()
        val stagingDir = File(context.cacheDir, "$STAGING_PREFIX${UUID.randomUUID()}")
        if (!stagingDir.mkdirs()) {
            return@withContext PaliSaveInspectResult(errorMessage = res.getString(R.string.palisave_error_temp_dir))
        }

        try {
            val stagingCanonical = stagingDir.canonicalPath
            val displayName = resolveDisplayName(context, res, sourceUri)
            val extractedEntries = TreeMap<String, File>()

            val inputStream = context.contentResolver.openInputStream(sourceUri)
                ?: throw SecurityException(res.getString(R.string.palisave_error_read_selected))

            var entryCount = 0
            var totalDecompressedBytes = 0L
            val buffer = ByteArray(8192)

            inputStream.use { rawIn ->
                ZipInputStream(BufferedInputStream(rawIn)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val name = entry.name
                        if (!entry.isDirectory) {
                            entryCount++
                            if (entryCount > MAX_ZIP_ENTRIES) {
                                throw SecurityException(res.getString(R.string.palisave_error_too_many_entries))
                            }

                            // Zip Slip shield: reject traversal/backslashes/leading slashes & enforce strict whitelist.
                            if (!isAllowedEntryPath(name)) {
                                throw SecurityException(res.getString(R.string.palisave_error_disallowed_path))
                            }
                            if (extractedEntries.containsKey(name)) {
                                throw SecurityException(res.getString(R.string.palisave_error_duplicate_entries))
                            }

                            val targetFile = File(stagingDir, name)
                            val targetCanonical = targetFile.canonicalPath
                            if (!targetCanonical.startsWith(stagingCanonical + File.separator)) {
                                throw SecurityException(res.getString(R.string.palisave_error_invalid_path))
                            }
                            targetFile.parentFile?.mkdirs()

                            val isJson = name.endsWith(".json")
                            val maxEntryBytes = if (isJson) MAX_JSON_BYTES else MAX_IMAGE_BYTES
                            var entryBytes = 0L

                            // Zip Bomb shield: count actual streamed bytes (never trust ZipEntry.size).
                            FileOutputStream(targetFile).use { fos ->
                                while (true) {
                                    val read = zis.read(buffer)
                                    if (read == -1) break
                                    entryBytes += read
                                    totalDecompressedBytes += read
                                    if (entryBytes > maxEntryBytes || totalDecompressedBytes > MAX_TOTAL_BYTES) {
                                        throw SecurityException(res.getString(R.string.palisave_error_max_size))
                                    }
                                    fos.write(buffer, 0, read)
                                }
                            }
                            extractedEntries[name] = targetFile
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }

            val manifestFile = extractedEntries["manifest.json"]
                ?: throw IllegalArgumentException(res.getString(R.string.palisave_error_missing_manifest))
            val prefsFile = extractedEntries["prefs.json"]
                ?: throw IllegalArgumentException(res.getString(R.string.palisave_error_missing_prefs))

            val manifestJson = JSONObject(manifestFile.readText(Charsets.UTF_8))
            val formatVersion = manifestJson.optInt("formatVersion", -1)
            if (formatVersion <= 0) {
                throw IllegalArgumentException(res.getString(R.string.palisave_error_bad_format))
            }
            if (formatVersion > FORMAT_VERSION) {
                throw IllegalArgumentException(res.getString(R.string.palisave_error_newer_version))
            }

            val prefsJson = JSONObject(prefsFile.readText(Charsets.UTF_8))

            // Image Bomb shield: validate bounds of every extracted media file unconditionally.
            val mediaFiles = TreeMap<String, File>()
            extractedEntries.forEach { (path, file) ->
                if (path.startsWith("media/")) {
                    validateImageBounds(file, res)
                    mediaFiles[path] = file
                }
            }

            // Tamper-detection seal: recompute HMAC-SHA256 over actual extracted bytes.
            val expectedHex = manifestJson.optString("integrityHmacSha256", "").lowercase(Locale.US)
            val computedHex = computeIntegrityHmacFromFiles(prefsFile, mediaFiles)
            val isTampered = expectedHex.length != 64 || !MessageDigest.isEqual(
                expectedHex.toByteArray(Charsets.US_ASCII),
                computedHex.toByteArray(Charsets.US_ASCII)
            )

            val hasAnimations = prefsJson.optJSONObject("animations") != null
            val hasSettings = prefsJson.optJSONObject("settings") != null

            val mainLockFile = findStagedMedia(mediaFiles, "media/main_lock")
            val mainHomeFile = findStagedMedia(mediaFiles, "media/main_home")
            val mainLockLandFile = findStagedMedia(mediaFiles, "media/main_lock_land")
            val mainHomeLandFile = findStagedMedia(mediaFiles, "media/main_home_land")

            val hasMainWallpapers = mainLockFile != null || mainHomeFile != null ||
                mainLockLandFile != null || mainHomeLandFile != null
            val mainHasLandscapeCrop = mainLockLandFile != null || mainHomeLandFile != null

            val mainLockThumb = (mainLockFile ?: mainLockLandFile)?.let { loadSafeThumbnail(it, THUMB_MAX_SIDE) }
            val mainHomeThumb = (mainHomeFile ?: mainHomeLandFile)?.let { loadSafeThumbnail(it, THUMB_MAX_SIDE) }

            val scheduleObj = prefsJson.optJSONObject("schedule")
            val scheduleEnabledInBackup = scheduleObj?.optBoolean("enabled", false) ?: false
            val slotPreviews = mutableListOf<PaliSaveSlotPreview>()

            if (scheduleObj != null) {
                val slotsArr = scheduleObj.optJSONArray("slots")
                if (slotsArr != null) {
                    val count = slotsArr.length().coerceAtMost(WallpaperScheduleManager.MAX_SLOTS)
                    val seenIndices = HashSet<Int>()
                    for (i in 0 until count) {
                        val sObj = slotsArr.optJSONObject(i) ?: continue
                        val idx = sObj.optInt("index", i).coerceIn(0, WallpaperScheduleManager.MAX_SLOTS - 1)
                        if (!seenIndices.add(idx)) continue

                        val hour = sObj.optInt("hour", 7).coerceIn(0, 23)
                        val minute = sObj.optInt("minute", 0).coerceIn(0, 59)
                        val enabled = sObj.optBoolean("enabled", true)

                        val lockF = resolveSlotMediaFile(mediaFiles, sObj.optString("lockPath", ""), "media/schedule/slot_${idx}_lock")
                        val homeF = resolveSlotMediaFile(mediaFiles, sObj.optString("homePath", ""), "media/schedule/slot_${idx}_home")
                        val lockLandF = resolveSlotMediaFile(mediaFiles, sObj.optString("lockLandPath", ""), "media/schedule/slot_${idx}_lock_land")
                        val homeLandF = resolveSlotMediaFile(mediaFiles, sObj.optString("homeLandPath", ""), "media/schedule/slot_${idx}_home_land")

                        val hasLand = lockLandF != null || homeLandF != null
                        val lockThumb = (lockF ?: lockLandF)?.let { loadSafeThumbnail(it, THUMB_MAX_SIDE) }
                        val homeThumb = (homeF ?: homeLandF)?.let { loadSafeThumbnail(it, THUMB_MAX_SIDE) }

                        slotPreviews.add(
                            PaliSaveSlotPreview(
                                index = idx,
                                hour = hour,
                                minute = minute,
                                enabled = enabled,
                                lockThumb = lockThumb,
                                homeThumb = homeThumb,
                                hasLandscapeCrop = hasLand
                            )
                        )
                    }
                }
            }

            PaliSaveInspectResult(
                preview = PaliSavePreview(
                    stagingDir = stagingDir,
                    displayName = displayName,
                    formatVersion = formatVersion,
                    isTampered = isTampered,
                    hasAnimations = hasAnimations,
                    hasSettings = hasSettings,
                    hasMainWallpapers = hasMainWallpapers,
                    mainHasLandscapeCrop = mainHasLandscapeCrop,
                    mainLockThumb = mainLockThumb,
                    mainHomeThumb = mainHomeThumb,
                    scheduleEnabledInBackup = scheduleEnabledInBackup,
                    scheduleSlots = slotPreviews
                )
            )
        } catch (e: Exception) {
            try { stagingDir.deleteRecursively() } catch (_: Exception) {}
            val msg = when (e) {
                is SecurityException, is IllegalArgumentException -> e.message
                else -> res.getString(R.string.palisave_error_read_file)
            }
            PaliSaveInspectResult(errorMessage = msg ?: res.getString(R.string.palisave_error_invalid))
        }
    }

    // =========================================================================
    // 3. Atomic Selective Apply (Strict Whitelist, Clamping & Clean Re-encode)
    // =========================================================================

    suspend fun applyImport(
        context: Context,
        preview: PaliSavePreview,
        selection: PaliSaveImportSelection
    ): PaliSaveApplyResult = withContext(Dispatchers.IO) {
        val res = context.createLocalizedResources()
        try {
            val prefsFile = File(preview.stagingDir, "prefs.json")
            if (!prefsFile.exists()) {
                return@withContext PaliSaveApplyResult(
                    success = false,
                    errorMessage = res.getString(R.string.palisave_error_temp_missing)
                )
            }

            val prefsJson = JSONObject(prefsFile.readText(Charsets.UTF_8))
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val mediaFiles = collectStagedMediaFiles(preview.stagingDir)

            // Phase 1: Write re-encoded clean JPEGs to permanent internal storage BEFORE committing prefs.
            var newMainLockUri: String? = null
            var newMainHomeUri: String? = null
            var newMainLockLandUri: String? = null
            var newMainHomeLandUri: String? = null
            var hasImportedMainLock = false
            var hasImportedMainHome = false

            if (selection.applyMainWallpapers && preview.hasMainWallpapers) {
                val mediaDir = File(context.filesDir, MEDIA_DIR_NAME).apply { mkdirs() }
                val ts = System.currentTimeMillis()

                val stagedLock = findStagedMedia(mediaFiles, "media/main_lock")
                val stagedLockLand = findStagedMedia(mediaFiles, "media/main_lock_land")
                val stagedHome = findStagedMedia(mediaFiles, "media/main_home")
                val stagedHomeLand = findStagedMedia(mediaFiles, "media/main_home_land")

                if (stagedLock != null || stagedLockLand != null) {
                    hasImportedMainLock = true
                    if (stagedLock != null) {
                        val dest = File(mediaDir, "main_lock_port_$ts.jpg")
                        reencodeFileCleanly(stagedLock, dest, res)
                        newMainLockUri = Uri.fromFile(dest).toString()
                        cleanupOldFiles(mediaDir, "main_lock_port_", dest.name)
                    } else {
                        cleanupOldFiles(mediaDir, "main_lock_port_", null)
                    }
                    if (stagedLockLand != null) {
                        val destLand = File(mediaDir, "main_lock_land_$ts.jpg")
                        reencodeFileCleanly(stagedLockLand, destLand, res)
                        newMainLockLandUri = Uri.fromFile(destLand).toString()
                        cleanupOldFiles(mediaDir, "main_lock_land_", destLand.name)
                    } else {
                        cleanupOldFiles(mediaDir, "main_lock_land_", null)
                    }
                    // Clear previous recrop original so "Adjust" uses the newly imported wallpaper.
                    OriginalWallpaperStore.getOriginalFile(context, isLock = true).delete()
                }

                if (stagedHome != null || stagedHomeLand != null) {
                    hasImportedMainHome = true
                    if (stagedHome != null) {
                        val dest = File(mediaDir, "main_home_port_$ts.jpg")
                        reencodeFileCleanly(stagedHome, dest, res)
                        newMainHomeUri = Uri.fromFile(dest).toString()
                        cleanupOldFiles(mediaDir, "main_home_port_", dest.name)
                    } else {
                        cleanupOldFiles(mediaDir, "main_home_port_", null)
                    }
                    if (stagedHomeLand != null) {
                        val destLand = File(mediaDir, "main_home_land_$ts.jpg")
                        reencodeFileCleanly(stagedHomeLand, destLand, res)
                        newMainHomeLandUri = Uri.fromFile(destLand).toString()
                        cleanupOldFiles(mediaDir, "main_home_land_", destLand.name)
                    } else {
                        cleanupOldFiles(mediaDir, "main_home_land_", null)
                    }
                    OriginalWallpaperStore.getOriginalFile(context, isLock = false).delete()
                }
            }

            // Phase 1b: Stage selected schedule slots (re-indexed sequentially 0..k-1).
            var newScheduleCount: Int? = null
            var newScheduleSlots: List<WallpaperScheduleSlot>? = null

            if (selection.selectedScheduleSlotIndices.isNotEmpty()) {
                val scheduleObj = prefsJson.optJSONObject("schedule")
                val slotsArr = scheduleObj?.optJSONArray("slots")
                val selectedJsonSlots = mutableListOf<Pair<Int, JSONObject>>()

                if (slotsArr != null) {
                    for (i in 0 until slotsArr.length().coerceAtMost(WallpaperScheduleManager.MAX_SLOTS)) {
                        val sObj = slotsArr.optJSONObject(i) ?: continue
                        val srcIdx = sObj.optInt("index", i).coerceIn(0, WallpaperScheduleManager.MAX_SLOTS - 1)
                        if (srcIdx in selection.selectedScheduleSlotIndices) {
                            selectedJsonSlots.add(srcIdx to sObj)
                        }
                    }
                }

                if (selectedJsonSlots.isNotEmpty()) {
                    val defaultTimes = listOf(7 to 0, 13 to 0, 18 to 0, 22 to 0, 2 to 0, 10 to 0)
                    val builtSlots = mutableListOf<WallpaperScheduleSlot>()
                    val keptFiles = HashSet<String>()

                    selectedJsonSlots.forEachIndexed { newIdx, (srcIdx, sObj) ->
                        val hour = sObj.optInt("hour", defaultTimes[newIdx].first).coerceIn(0, 23)
                        val minute = sObj.optInt("minute", defaultTimes[newIdx].second).coerceIn(0, 59)

                        val srcLock = resolveSlotMediaFile(mediaFiles, sObj.optString("lockPath", ""), "media/schedule/slot_${srcIdx}_lock")
                        val srcHome = resolveSlotMediaFile(mediaFiles, sObj.optString("homePath", ""), "media/schedule/slot_${srcIdx}_home")
                        val srcLockLand = resolveSlotMediaFile(mediaFiles, sObj.optString("lockLandPath", ""), "media/schedule/slot_${srcIdx}_lock_land")
                        val srcHomeLand = resolveSlotMediaFile(mediaFiles, sObj.optString("homeLandPath", ""), "media/schedule/slot_${srcIdx}_home_land")

                        var dstLockPath: String? = null
                        if (srcLock != null) {
                            val dst = WallpaperScheduleManager.getDestinationFile(context, newIdx, isLock = true, isLandscape = false)
                            reencodeFileCleanly(srcLock, dst, res)
                            dstLockPath = dst.absolutePath
                            keptFiles.add(dst.name)
                        }

                        var dstHomePath: String? = null
                        if (srcHome != null) {
                            val dst = WallpaperScheduleManager.getDestinationFile(context, newIdx, isLock = false, isLandscape = false)
                            reencodeFileCleanly(srcHome, dst, res)
                            dstHomePath = dst.absolutePath
                            keptFiles.add(dst.name)
                        }

                        var dstLockLandPath: String? = null
                        if (srcLockLand != null) {
                            val dst = WallpaperScheduleManager.getDestinationFile(context, newIdx, isLock = true, isLandscape = true)
                            reencodeFileCleanly(srcLockLand, dst, res)
                            dstLockLandPath = dst.absolutePath
                            keptFiles.add(dst.name)
                        }

                        var dstHomeLandPath: String? = null
                        if (srcHomeLand != null) {
                            val dst = WallpaperScheduleManager.getDestinationFile(context, newIdx, isLock = false, isLandscape = true)
                            reencodeFileCleanly(srcHomeLand, dst, res)
                            dstHomeLandPath = dst.absolutePath
                            keptFiles.add(dst.name)
                        }

                        builtSlots.add(
                            WallpaperScheduleSlot(
                                index = newIdx,
                                hour = hour,
                                minute = minute,
                                homePortraitPath = dstHomePath,
                                homeLandscapePath = dstHomeLandPath,
                                lockPortraitPath = dstLockPath,
                                lockLandscapePath = dstLockLandPath
                            )
                        )
                    }

                    // Fill remaining slots up to MAX_SLOTS with clean defaults (slotCount >= MIN_SLOTS).
                    for (idx in builtSlots.size until WallpaperScheduleManager.MAX_SLOTS) {
                        builtSlots.add(
                            WallpaperScheduleSlot(
                                index = idx,
                                hour = defaultTimes[idx].first,
                                minute = defaultTimes[idx].second
                            )
                        )
                    }

                    // Delete orphaned replaced schedule files and stale recrop originals.
                    val schedDir = File(context.filesDir, "scheduled_wallpapers")
                    schedDir.listFiles()?.forEach { file ->
                        if (file.name !in keptFiles) {
                            file.delete()
                        }
                    }
                    for (idx in 0 until WallpaperScheduleManager.MAX_SLOTS) {
                        OriginalWallpaperStore.getScheduleOriginalFile(context, idx, isLock = true).delete()
                        OriginalWallpaperStore.getScheduleOriginalFile(context, idx, isLock = false).delete()
                    }

                    newScheduleCount = selectedJsonSlots.size.coerceIn(
                        WallpaperScheduleManager.MIN_SLOTS,
                        WallpaperScheduleManager.MAX_SLOTS
                    )
                    newScheduleSlots = builtSlots
                }
            }

            // Phase 2: Commit whitelisted, range-clamped SharedPreferences atomically.
            val editor = prefs.edit()
            var musicNeedsPermission = false
            var appliedWeatherType: String? = null

            if (selection.applyAnimations) {
                prefsJson.optJSONObject("animations")?.let { anim ->
                    val goofyUnlocked = prefs.getBoolean(PREF_GOOFY_EASTER_EGG_UNLOCKED, false)
                    val allowedWake = PaliwallsOptions.wakeSpecsFor(goofyUnlocked).map { it.prefValue }.toSet()
                    val allowedUnlock = PaliwallsOptions.transitionSpecsFor(goofyUnlocked).map { it.prefValue }.toSet()

                    val rawWake = anim.optString("wake_type", DEFAULT_WAKE_TYPE)
                    val safeWake = if (rawWake in allowedWake) rawWake else DEFAULT_WAKE_TYPE
                    editor.putString("wake_type", safeWake)
                    editor.putFloat("wake_duration", optClampedFloat(anim, "wake_duration", 1200f, 300f, 2000f))
                    editor.putFloat("wake_zoom", optClampedFloat(anim, "wake_zoom", 1.08f, 1.0f, 1.3f))
                    editor.putFloat("ripple_duration", optClampedFloat(anim, "ripple_duration", 2500f, 300f, 5000f))
                    editor.putFloat("wake_particle_density", optClampedFloat(anim, "wake_particle_density", 0.60f, 0.1f, 1.0f))
                    editor.putFloat("wake_glass_intensity", optClampedFloat(anim, "wake_glass_intensity", 0.65f, 0.25f, 1.0f))

                    val rawTransition = anim.optString("transition_type", DEFAULT_TRANSITION_TYPE)
                    val safeTransition = if (rawTransition in allowedUnlock) rawTransition else DEFAULT_TRANSITION_TYPE
                    editor.putString("transition_type", safeTransition)
                    editor.putFloat("unlock_duration", optClampedFloat(anim, "unlock_duration", 750f, 300f, 2000f))
                    editor.putFloat("unlock_zoom", optClampedFloat(anim, "unlock_zoom", 1.05f, 1.0f, 1.3f))
                    editor.putFloat("unlock_particle_density", optClampedFloat(anim, "unlock_particle_density", 0.65f, 0.1f, 1.0f))
                    editor.putFloat("unlock_glass_intensity", optClampedFloat(anim, "unlock_glass_intensity", 0.65f, 0.25f, 1.0f))

                    editor.putBoolean("charging_enabled", anim.optBoolean("charging_enabled", true))
                    val rawChargeStyle = anim.optString("charging_style", "particles")
                    val safeChargeStyle = if (rawChargeStyle == "liquid_pulse") "liquid_pulse" else "particles"
                    editor.putString("charging_style", safeChargeStyle)
                    editor.putFloat("charging_u_height", optClampedFloat(anim, "charging_u_height", 0.35f, 0.08f, 1.0f))
                    editor.putFloat("charging_particle_density", optClampedFloat(anim, "charging_particle_density", 0.60f, 0.25f, 1.0f))
                    editor.putFloat("charging_pulse_height", optClampedFloat(anim, "charging_pulse_height", 0.35f, 0.15f, 0.50f))
                }
            }

            if (selection.applySettings) {
                prefsJson.optJSONObject("settings")?.let { set ->
                    val wantMusic = set.optBoolean("music_background", false)
                    val hasNotifPerm = hasNotificationListenerPermission(context)
                    if (wantMusic && !hasNotifPerm) {
                        editor.putBoolean("music_background", false)
                        musicNeedsPermission = true
                    } else {
                        editor.putBoolean("music_background", wantMusic)
                    }

                    val rawMusicStyle = set.optString("music_bg_style", MusicBgStyle.MESH.prefValue)
                    val safeMusicStyle = MusicBgStyle.fromPref(rawMusicStyle).prefValue
                    editor.putString("music_bg_style", safeMusicStyle)
                    editor.putFloat("music_zoom", optClampedFloat(set, "music_zoom", 1.25f, 0.8f, 2.0f))
                    editor.putFloat("music_scrim", optClampedFloat(set, "music_scrim", 0.35f, 0.0f, 1.0f))

                    val allowedWeather = PaliwallsOptions.weatherSpecs.map { it.prefValue }.toSet()
                    val rawWeather = set.optString("weather_type", "Desactivado")
                    val safeWeather = if (rawWeather in allowedWeather) rawWeather else "Desactivado"
                    editor.putString("weather_type", safeWeather)
                    appliedWeatherType = safeWeather
                    editor.putBoolean("weather_unlock_anim_enabled", set.optBoolean("weather_unlock_anim_enabled", true))

                    val homeDimInLight = set.optBoolean("home_dim_in_light_mode", false)
                    editor.putFloat("dim_manual_level", optClampedFloat(set, "dim_manual_level", 0.20f, 0.0f, 0.60f))
                    editor.putBoolean("home_dim_in_light_mode", homeDimInLight)
                    editor.putBoolean("dim_auto_dark_mode", !homeDimInLight)
                    editor.putFloat("lock_dim_level", optClampedFloat(set, "lock_dim_level", 0.20f, 0.0f, 0.60f))
                    editor.putBoolean("lock_dim_in_light_mode", set.optBoolean("lock_dim_in_light_mode", false))

                    val pageCount = set.optInt("parallax_page_count", 3).coerceIn(1, 7)
                    val homePage = set.optInt("parallax_home_page", 1).coerceIn(1, pageCount)
                    editor.putBoolean("parallax_enabled", set.optBoolean("parallax_enabled", true))
                    editor.putInt("parallax_page_count", pageCount)
                    editor.putInt("parallax_home_page", homePage)

                    editor.putBoolean("battery_saver_enabled", set.optBoolean("battery_saver_enabled", true))
                    editor.putBoolean("light_mode_enabled", set.optBoolean("light_mode_enabled", false))
                }
            }

            if (hasImportedMainLock) {
                if (newMainLockUri != null) {
                    editor.putString("lock_uri", newMainLockUri)
                } else if (newMainLockLandUri != null) {
                    editor.putString("lock_uri", newMainLockLandUri)
                }
                if (newMainLockLandUri != null) {
                    editor.putString("lock_uri_land", newMainLockLandUri)
                } else {
                    editor.remove("lock_uri_land")
                }
            }

            if (hasImportedMainHome) {
                if (newMainHomeUri != null) {
                    editor.putString("home_uri", newMainHomeUri)
                } else if (newMainHomeLandUri != null) {
                    editor.putString("home_uri", newMainHomeLandUri)
                }
                if (newMainHomeLandUri != null) {
                    editor.putString("home_uri_land", newMainHomeLandUri)
                } else {
                    editor.remove("home_uri_land")
                }
            }

            if (newScheduleCount != null && newScheduleSlots != null) {
                WallpaperScheduleManager.saveConfig(
                    context = context,
                    enabled = preview.scheduleEnabledInBackup,
                    slotCount = newScheduleCount,
                    slots = newScheduleSlots
                )
            }

            // Guarantees SharedPreferences listeners fire even when schedule file paths stayed identical.
            editor.putLong(IMPORT_NONCE_KEY, System.currentTimeMillis())
            editor.apply()

            PaliSaveApplyResult(
                success = true,
                musicNeedsNotificationPermission = musicNeedsPermission,
                appliedWeatherType = appliedWeatherType
            )
        } catch (e: Exception) {
            PaliSaveApplyResult(
                success = false,
                errorMessage = e.message ?: res.getString(R.string.palisave_toast_apply_failed)
            )
        } finally {
            discardPreview(preview)
        }
    }

    // =========================================================================
    // Internal Helpers: EXIF-Baked Clean JPEG Re-encode, HMAC, Zip & Validation
    // =========================================================================

    private fun isAllowedEntryPath(name: String): Boolean {
        if (name.isBlank() || name.startsWith("/") || name.contains("\\") || name.contains("..")) {
            return false
        }
        return ALLOWED_ENTRY_PATTERNS.any { it.matches(name) }
    }

    private fun validateImageBounds(file: File, res: android.content.res.Resources) {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        val w = opts.outWidth
        val h = opts.outHeight
        if (w <= 0 || h <= 0 || w > MAX_IMAGE_DIM_IMPORT || h > MAX_IMAGE_DIM_IMPORT ||
            (w.toLong() * h.toLong()) > MAX_IMAGE_PIXELS_IMPORT
        ) {
            throw SecurityException(res.getString(R.string.palisave_error_corrupt_image))
        }
    }

    private fun sanitizeAndEncodeJpegFromUri(context: Context, uri: Uri): ByteArray? {
        return try {
            val orientation = context.contentResolver.openInputStream(uri)?.use { stream ->
                readExifOrientation(stream)
            } ?: ExifInterface.ORIENTATION_NORMAL

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val sample = computeMaxSideSampleSize(bounds.outWidth, bounds.outHeight, MAX_IMAGE_DIM_EXPORT)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            bakeAndCompressJpeg(decoded, orientation, MAX_IMAGE_DIM_EXPORT)
        } catch (_: Exception) {
            null
        }
    }

    private fun sanitizeAndEncodeJpegFromFile(file: File): ByteArray? {
        if (!file.exists() || file.length() <= 0L) return null
        return try {
            val orientation = FileInputStream(file).use { readExifOrientation(it) }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val sample = computeMaxSideSampleSize(bounds.outWidth, bounds.outHeight, MAX_IMAGE_DIM_EXPORT)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
            bakeAndCompressJpeg(decoded, orientation, MAX_IMAGE_DIM_EXPORT)
        } catch (_: Exception) {
            null
        }
    }

    private fun reencodeFileCleanly(source: File, dest: File, res: android.content.res.Resources) {
        val cleanBytes = sanitizeAndEncodeJpegFromFile(source)
            ?: throw IllegalArgumentException(res.getString(R.string.palisave_error_process_image, source.name))
        dest.parentFile?.mkdirs()
        FileOutputStream(dest).use { it.write(cleanBytes) }
    }

    private fun bakeAndCompressJpeg(decoded: Bitmap, exifOrientation: Int, maxDim: Int): ByteArray {
        val oriented = applyExifOrientationAndCap(decoded, exifOrientation, maxDim)
        return try {
            ByteArrayOutputStream().use { baos ->
                // Bitmap.compress writes a fresh JPEG stream with zero EXIF/GPS/trailing payload data.
                oriented.compress(Bitmap.CompressFormat.JPEG, JPEG_EXPORT_QUALITY, baos)
                baos.toByteArray()
            }
        } finally {
            if (!oriented.isRecycled) oriented.recycle()
        }
    }

    private fun loadSafeThumbnail(file: File, maxSide: Int): Bitmap? {
        return try {
            val orientation = FileInputStream(file).use { readExifOrientation(it) }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val sample = computeMaxSideSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
            val decoded = BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            ) ?: return null

            applyExifOrientationAndCap(decoded, orientation, maxSide)
        } catch (_: Exception) {
            null
        }
    }

    private fun readExifOrientation(stream: java.io.InputStream): Int {
        return try {
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun applyExifOrientationAndCap(source: Bitmap, orientation: Int, maxSide: Int): Bitmap {
        val matrix = Matrix()
        var needsTransform = true
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> needsTransform = false
        }

        val currentMax = max(source.width, source.height)
        if (currentMax > maxSide) {
            val scale = maxSide.toFloat() / currentMax.toFloat()
            matrix.postScale(scale, scale)
            needsTransform = true
        }

        if (!needsTransform) return source

        val transformed = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (transformed !== source && !source.isRecycled) {
            source.recycle()
        }
        return transformed
    }

    private fun computeMaxSideSampleSize(w: Int, h: Int, maxSide: Int): Int {
        var sample = 1
        while (max(w, h) / (sample * 2) >= maxSide) {
            sample *= 2
        }
        return sample
    }

    private fun computeIntegrityHmacFromMemory(
        prefsBytes: ByteArray,
        mediaBytesMap: TreeMap<String, ByteArray>
    ): String {
        val mac = Mac.getInstance(HMAC_ALGO)
        mac.init(SecretKeySpec(HMAC_KEY.toByteArray(Charsets.UTF_8), HMAC_ALGO))
        mac.update(prefsBytes)
        mediaBytesMap.forEach { (path, bytes) ->
            mac.update(path.toByteArray(Charsets.UTF_8))
            mac.update('\n'.code.toByte())
            mac.update(bytes)
        }
        return bytesToHex(mac.doFinal())
    }

    private fun computeIntegrityHmacFromFiles(
        prefsFile: File,
        mediaFiles: TreeMap<String, File>
    ): String {
        val mac = Mac.getInstance(HMAC_ALGO)
        mac.init(SecretKeySpec(HMAC_KEY.toByteArray(Charsets.UTF_8), HMAC_ALGO))
        val buf = ByteArray(8192)

        fun feedFile(file: File) {
            FileInputStream(file).use { fis ->
                while (true) {
                    val read = fis.read(buf)
                    if (read == -1) break
                    mac.update(buf, 0, read)
                }
            }
        }

        feedFile(prefsFile)
        mediaFiles.forEach { (path, file) ->
            mac.update(path.toByteArray(Charsets.UTF_8))
            mac.update('\n'.code.toByte())
            feedFile(file)
        }
        return bytesToHex(mac.doFinal())
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(String.format(Locale.US, "%02x", b))
        }
        return sb.toString()
    }

    private fun writeDeflatedEntry(zos: ZipOutputStream, name: String, data: ByteArray) {
        val entry = ZipEntry(name).apply {
            method = ZipEntry.DEFLATED
        }
        zos.putNextEntry(entry)
        zos.write(data)
        zos.closeEntry()
    }

    private fun writeStoredEntry(zos: ZipOutputStream, name: String, data: ByteArray) {
        val crc = CRC32().apply { update(data) }
        val entry = ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = data.size.toLong()
            compressedSize = data.size.toLong()
            this.crc = crc.value
        }
        zos.putNextEntry(entry)
        zos.write(data)
        zos.closeEntry()
    }

    private fun resolveDisplayName(context: Context, res: android.content.res.Resources, uri: Uri): String {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val name = cursor.getString(0)
                        if (!name.isNullOrBlank()) return name
                    }
                }
        } catch (_: Exception) {}
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null }
            ?: res.getString(R.string.palisave_default_filename)
    }

    private fun collectStagedMediaFiles(stagingDir: File): TreeMap<String, File> {
        val map = TreeMap<String, File>()
        val mediaRoot = File(stagingDir, "media")
        if (!mediaRoot.exists()) return map

        fun walk(dir: File, prefix: String) {
            dir.listFiles()?.forEach { f ->
                val rel = "$prefix/${f.name}"
                if (f.isDirectory) {
                    walk(f, rel)
                } else if (isAllowedEntryPath(rel)) {
                    map[rel] = f
                }
            }
        }
        walk(mediaRoot, "media")
        return map
    }

    private fun findStagedMedia(mediaFiles: Map<String, File>, basePathNoExt: String): File? {
        for (ext in MEDIA_EXTENSIONS) {
            mediaFiles["$basePathNoExt.$ext"]?.let { return it }
        }
        return null
    }

    private fun resolveSlotMediaFile(
        mediaFiles: Map<String, File>,
        explicitPath: String,
        fallbackBaseNoExt: String
    ): File? {
        if (explicitPath.isNotBlank() && isAllowedEntryPath(explicitPath)) {
            mediaFiles[explicitPath]?.let { return it }
        }
        return findStagedMedia(mediaFiles, fallbackBaseNoExt)
    }

    private fun cleanupOldFiles(dir: File, prefix: String, keepName: String?) {
        dir.listFiles()?.forEach { file ->
            if (file.name.startsWith(prefix) && file.name != keepName) {
                file.delete()
            }
        }
    }

    private fun optClampedFloat(obj: JSONObject, key: String, defaultVal: Float, minVal: Float, maxVal: Float): Float {
        if (!obj.has(key) || obj.isNull(key)) return defaultVal
        val raw = obj.optDouble(key, defaultVal.toDouble())
        if (!raw.isFinite()) return defaultVal
        return raw.toFloat().coerceIn(minVal, maxVal)
    }

    private fun hasNotificationListenerPermission(context: Context): Boolean {
        return try {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            // Match exact component packageName to avoid prefix collisions (e.g. .smarttransitions vs .smarttransitions.lab).
            flat.split(':').any { entry ->
                ComponentName.unflattenFromString(entry)?.packageName == context.packageName
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun isGoofyWakeValue(type: String): Boolean =
        type.equals(WAKE_TYPE_GOOFY, ignoreCase = true)

    private fun isGoofyTransitionValue(type: String): Boolean =
        type.equals(TRANSITION_TYPE_GOOFY, ignoreCase = true) ||
            type.equals("Goofy ah transición", ignoreCase = true) ||
            type.equals("Goofy ah transicion", ignoreCase = true)
}
