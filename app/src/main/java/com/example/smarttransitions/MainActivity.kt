package com.example.smarttransitions

import android.Manifest
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import coil.imageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.delay
import java.util.Calendar

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val prefs = remember { getSharedPreferences("WallpaperPrefs", Context.MODE_PRIVATE) }
            var themeModePref by rememberSaveable {
                mutableStateOf(prefs.getString("app_theme_mode", AppThemeMode.SYSTEM.prefValue))
            }
            val themeMode = AppThemeMode.fromPref(themeModePref)

            var languageModePref by rememberSaveable {
                mutableStateOf(prefs.getString(PREF_APP_LANGUAGE, AppLanguageMode.SYSTEM.prefValue))
            }
            val languageMode = AppLanguageMode.fromPref(languageModePref)

            val baseConfiguration = LocalConfiguration.current
            val localizedResources = remember(languageMode, baseConfiguration) {
                createLocalizedResources(languageMode)
            }

            CompositionLocalProvider(LocalPaliResources provides localizedResources) {
                PaliwallsTheme(themeMode = themeMode) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        PaliwallsApp(
                            themeMode = themeMode,
                            onThemeModeChange = { newMode ->
                                themeModePref = newMode.prefValue
                                prefs.edit().putString("app_theme_mode", newMode.prefValue).apply()
                            },
                            languageMode = languageMode,
                            onLanguageModeChange = { newMode ->
                                languageModePref = newMode.prefValue
                                prefs.edit().putString(PREF_APP_LANGUAGE, newMode.prefValue).apply()
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Release Coil's decoded thumbnail cache when Settings leaves foreground so preview
        // bitmaps do not remain pinned inside the long-lived wallpaper process.
        applicationContext.imageLoader.memoryCache?.clear()
    }
}

@Composable
fun PaliwallsApp(
    themeMode: AppThemeMode,
    onThemeModeChange: (AppThemeMode) -> Unit,
    languageMode: AppLanguageMode,
    onLanguageModeChange: (AppLanguageMode) -> Unit
) {
    val context = LocalContext.current
    val paliRes = LocalPaliResources.current
    val activity = context as? ComponentActivity
    val configuration = LocalConfiguration.current
    val prefs = remember { context.getSharedPreferences("WallpaperPrefs", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    // ✨ Observa en tiempo real si un plegable se abre o se cierra
    var hasActiveFoldingFeature by remember { mutableStateOf(false) }
    LaunchedEffect(activity) {
        if (activity != null) {
            WindowInfoTracker.getOrCreate(activity)
                .windowLayoutInfo(activity)
                .collect { layoutInfo ->
                    hasActiveFoldingFeature = layoutInfo.displayFeatures.any { it is FoldingFeature }
                }
        }
    }

    val deviceInfo = remember(
        configuration.screenWidthDp,
        configuration.screenHeightDp,
        configuration.orientation,
        hasActiveFoldingFeature
    ) {
        DeviceDisplayHelper.inspectDevice(context, hasActiveFoldingFeature)
    }
    val isCurrentlyLandscape = deviceInfo.realWidthPx > deviceInfo.realHeightPx

    // ✨ Verifica si Paliwalls ya está establecido como Live Wallpaper activo
    fun checkIsLiveWallpaperActive(): Boolean {
        return try {
            val info = WallpaperManager.getInstance(context).wallpaperInfo
            info?.packageName == context.packageName &&
                    info.serviceName == SuperWallpaperService::class.java.name
        } catch (_: Exception) {
            false
        }
    }

    fun readCurrentMinutesOfDay(): Int {
        val cal = Calendar.getInstance()
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    var currentMinutesOfDay by remember { mutableIntStateOf(readCurrentMinutesOfDay()) }

    LaunchedEffect(Unit) {
        while (true) {
            currentMinutesOfDay = readCurrentMinutesOfDay()
            val sec = Calendar.getInstance().get(Calendar.SECOND)
            delay(((60 - sec).coerceAtLeast(1)) * 1000L)
        }
    }

    var isLiveWallpaperActive by remember { mutableStateOf(checkIsLiveWallpaperActive()) }
    DisposableEffect(activity) {
        val lifecycle = activity?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isLiveWallpaperActive = checkIsLiveWallpaperActive()
                currentMinutesOfDay = readCurrentMinutesOfDay()
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    // ✨ Navegación entre las 4 pantallas (con soporte para botón/gesto Atrás)
    var currentScreen by rememberSaveable { mutableStateOf(PaliwallsScreen.HOME_HUB) }
    BackHandler(enabled = currentScreen != PaliwallsScreen.HOME_HUB) {
        currentScreen = PaliwallsScreen.HOME_HUB
    }

    // ✨ Estado guardado vs borrador para detectar cambios pendientes al instante
    var savedConfig by rememberSaveable(stateSaver = PaliwallsConfigSaver) {
        mutableStateOf(loadPaliwallsConfig(prefs, context))
    }
    var draftConfig by rememberSaveable(stateSaver = PaliwallsConfigSaver) {
        mutableStateOf(savedConfig)
    }
    val hasUnsavedChanges = draftConfig != savedConfig

    // ✨ Easter Egg: animaciones 3D retro secretas (7 toques en el título PALIWALLS)
    var goofyEasterEggUnlocked by rememberSaveable {
        mutableStateOf(prefs.getBoolean(PREF_GOOFY_EASTER_EGG_UNLOCKED, false))
    }
    var titleTapCount by remember { mutableIntStateOf(0) }
    var lastTitleTapMs by remember { mutableLongStateOf(0L) }
    var activeGoofyToast by remember { mutableStateOf<Toast?>(null) }

    fun showGoofyToast(message: String, duration: Int = Toast.LENGTH_SHORT) {
        activeGoofyToast?.cancel()
        activeGoofyToast = Toast.makeText(context, message, duration).also { it.show() }
    }

    fun handleTitleTap() {
        val now = System.currentTimeMillis()
        if (now - lastTitleTapMs > 2500L) {
            titleTapCount = 0
        }
        lastTitleTapMs = now
        titleTapCount++

        if (goofyEasterEggUnlocked) {
            if (titleTapCount >= 7) {
                titleTapCount = 0
                showGoofyToast(context.paliString(R.string.toast_goofy_already))
            }
            return
        }

        when (titleTapCount) {
            5 -> showGoofyToast(context.paliString(R.string.toast_goofy_2_taps))
            6 -> showGoofyToast(context.paliString(R.string.toast_goofy_1_tap))
            7 -> {
                titleTapCount = 0
                goofyEasterEggUnlocked = true
                prefs.edit().putBoolean(PREF_GOOFY_EASTER_EGG_UNLOCKED, true).apply()
                showGoofyToast(
                    context.paliString(R.string.toast_goofy_unlocked),
                    Toast.LENGTH_LONG
                )
            }
        }
    }

    // ✨ Clima automático
    var savedCityName by rememberSaveable {
        mutableStateOf(prefs.getString("weather_city_name", "Sin configurar") ?: "Sin configurar")
    }
    var resolvedAutoWeather by rememberSaveable {
        mutableStateOf(prefs.getString("auto_weather_resolved", "Pendiente") ?: "Pendiente")
    }
    var citySearchInput by rememberSaveable { mutableStateOf("") }
    var isSyncingWeather by remember { mutableStateOf(false) }
    var cityResults by remember { mutableStateOf<List<CitySearchResult>>(emptyList()) }
    var isSearchingCities by remember { mutableStateOf(false) }

    // ✨ Fondos por horario
    var scheduleSlotCount by rememberSaveable {
        mutableIntStateOf(WallpaperScheduleManager.getSlotCount(context))
    }
    var scheduleSlots by remember {
        mutableStateOf(WallpaperScheduleManager.loadSlots(context))
    }
    var scheduleThumbVersion by rememberSaveable { mutableIntStateOf(0) }

    // ✨ Disponibilidad del botón Reajustar

    val activeScheduleSlot = remember(
        draftConfig.scheduleEnabled,
        scheduleSlots,
        scheduleSlotCount,
        currentMinutesOfDay
    ) {
        if (draftConfig.scheduleEnabled) {
            resolveActiveScheduleSlot(scheduleSlots, scheduleSlotCount, currentMinutesOfDay)
        } else {
            null
        }
    }

    val activeScheduleLabel = activeScheduleSlot?.let {
        paliString(R.string.editor_editing_schedule, it.index + 1, scheduleSlotCount)
    }

    val effectiveLockUris = remember(activeScheduleSlot, draftConfig.lockUriStr, draftConfig.lockLandUriStr, scheduleThumbVersion) {
        resolveEffectiveWallpaperUris(isLock = true, config = draftConfig, activeSlot = activeScheduleSlot)
    }
    val effectiveHomeUris = remember(activeScheduleSlot, draftConfig.homeUriStr, draftConfig.homeLandUriStr, scheduleThumbVersion) {
        resolveEffectiveWallpaperUris(isLock = false, config = draftConfig, activeSlot = activeScheduleSlot)
    }

    // ✨ Disponibilidad del botón Reajustar (soporta horarios activos y fondos previos)
    var originalStoreVersion by rememberSaveable { mutableIntStateOf(0) }
    val lockRecropFile = remember(originalStoreVersion, scheduleThumbVersion, activeScheduleSlot, draftConfig.lockUriStr) {
        OriginalWallpaperStore.resolveRecropSourceFile(
            context = context,
            isLock = true,
            activeSlot = activeScheduleSlot,
            fallbackUriStr = draftConfig.lockUriStr
        )
    }
    val homeRecropFile = remember(originalStoreVersion, scheduleThumbVersion, activeScheduleSlot, draftConfig.homeUriStr) {
        OriginalWallpaperStore.resolveRecropSourceFile(
            context = context,
            isLock = false,
            activeSlot = activeScheduleSlot,
            fallbackUriStr = draftConfig.homeUriStr
        )
    }
    val canRecropLock = lockRecropFile != null
    val canRecropHome = homeRecropFile != null

    // ✨ Visibilidad de pop-ups
    var showWakePicker by rememberSaveable { mutableStateOf(false) }
    var showWakeSettings by rememberSaveable { mutableStateOf(false) }
    var showTransitionPicker by rememberSaveable { mutableStateOf(false) }
    var showTransitionSettings by rememberSaveable { mutableStateOf(false) }
    var showWeatherPicker by rememberSaveable { mutableStateOf(false) }
    var showWeatherSettings by rememberSaveable { mutableStateOf(false) }
    var showMusicDialog by rememberSaveable { mutableStateOf(false) }
    var showChargingDialog by rememberSaveable { mutableStateOf(false) }
    var showScheduleDialog by rememberSaveable { mutableStateOf(false) }
    var showThemeDialog by rememberSaveable { mutableStateOf(false) }
    var showLanguageDialog by rememberSaveable { mutableStateOf(false) }
    var showEasterEggDialog by rememberSaveable { mutableStateOf(false) }
    var showUnfoldPromptDialog by rememberSaveable { mutableStateOf(false) }

    // .palisave backup & restore state
    var showExportDialog by rememberSaveable { mutableStateOf(false) }
    var pendingExportFileName by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingExportIncludeMedia by rememberSaveable { mutableStateOf(true) }
    var paliSaveProgressMessage by remember { mutableStateOf<String?>(null) }
    var activeImportPreview by remember { mutableStateOf<PaliSavePreview?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            PaliSaveManager.sweepOrphanStagingDirs(context)
        }
    }

    val exportDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { destUri: Uri? ->
        val fileName = pendingExportFileName
        val includeMedia = pendingExportIncludeMedia
        pendingExportFileName = null
        if (destUri == null || fileName == null) return@rememberLauncherForActivityResult
        val options = PaliSaveExportOptions(fileName = fileName, includeMedia = includeMedia)

        scope.launch {
            var exportFinished = false
            val delayedProgressJob = launch {
                delay(350L)
                if (!exportFinished && paliSaveProgressMessage == null) {
                    paliSaveProgressMessage = context.paliString(R.string.palisave_progress_packing)
                }
            }
            val result = PaliSaveManager.exportToUri(
                context = context,
                destUri = destUri,
                options = options,
                onProgress = { completed, total ->
                    if (total > 1) {
                        scope.launch(Dispatchers.Main) {
                            if (!exportFinished) {
                                paliSaveProgressMessage = context.paliString(
                                    R.string.palisave_progress_packing_step,
                                    completed,
                                    total
                                )
                            }
                        }
                    }
                }
            )
            exportFinished = true
            delayedProgressJob.cancel()
            paliSaveProgressMessage = null

            if (result.success) {
                Toast.makeText(
                    context,
                    context.paliString(R.string.palisave_toast_saved, result.savedFileName),
                    Toast.LENGTH_LONG
                ).show()
            } else {
                Toast.makeText(
                    context,
                    result.errorMessage ?: context.paliString(R.string.palisave_toast_save_failed),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val importDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { sourceUri: Uri? ->
        if (sourceUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            paliSaveProgressMessage = context.paliString(R.string.palisave_progress_analyzing)
            val result = PaliSaveManager.inspectArchive(context, sourceUri)
            paliSaveProgressMessage = null

            if (result.preview != null) {
                PaliSaveManager.discardPreview(activeImportPreview)
                activeImportPreview = result.preview
            } else {
                Toast.makeText(
                    context,
                    result.errorMessage ?: context.paliString(R.string.palisave_error_invalid),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    // ✨ Estado del recortador nativo en Compose (persiste al rotar / desplegar)
    var pendingCropOwner by rememberSaveable { mutableStateOf("main") } // "main" | "schedule"
    var pendingMainTarget by rememberSaveable { mutableStateOf("lock") } // "lock" | "home"
    var pendingSlotIndex by rememberSaveable { mutableIntStateOf(-1) }
    var pendingSlotIsLock by rememberSaveable { mutableStateOf(false) }
    var pendingCropStep by rememberSaveable { mutableStateOf("single") } // "single" | "tablet_land" | "tablet_port"
    var pendingTempSourcePath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingTabletLandResult by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingIsRecrop by rememberSaveable { mutableStateOf(false) }

    var activeCropSourcePath by rememberSaveable { mutableStateOf<String?>(null) }
    var activeCropDestPath by rememberSaveable { mutableStateOf<String?>(null) }
    var activeCropTargetW by rememberSaveable { mutableIntStateOf(1080) }
    var activeCropTargetH by rememberSaveable { mutableIntStateOf(2400) }
    var activeCropTitleRes by rememberSaveable { mutableIntStateOf(R.string.crop_title_default) }

    fun cleanupOldMainCrops(prefix: String, keepFileName: String?) {
        context.filesDir.listFiles()?.filter {
            it.name.startsWith(prefix) && it.name != keepFileName
        }?.forEach { it.delete() }
    }

    fun persistOriginalIfNeeded(tempFile: File?, isLock: Boolean) {
        if (tempFile == null || !tempFile.exists()) return
        val destOriginal = OriginalWallpaperStore.getOriginalFile(context, isLock)
        if (tempFile.absolutePath != destOriginal.absolutePath) {
            OriginalWallpaperStore.saveOriginalCopy(context, tempFile, isLock)
            originalStoreVersion++
        }
    }

    fun persistScheduleOriginalIfNeeded(tempFile: File?, slotIndex: Int, isLock: Boolean) {
        if (tempFile == null || !tempFile.exists() || slotIndex !in 0 until WallpaperScheduleManager.MAX_SLOTS) return
        OriginalWallpaperStore.saveScheduleOriginalCopy(context, tempFile, slotIndex, isLock)
        originalStoreVersion++
    }

    fun clearActiveCropSession() {
        activeCropSourcePath = null
        activeCropDestPath = null
        DeviceDisplayHelper.clearTempCropSource(context)
        OriginalWallpaperStore.clearRecropTemp(context)
        pendingTempSourcePath = null
        pendingTabletLandResult = null
        pendingIsRecrop = false
    }



    fun openCropStep(step: String, sourceFile: File) {
        val freshInfo = DeviceDisplayHelper.inspectDevice(context, hasActiveFoldingFeature)
        val isLandStep = step == "tablet_land"
        val isPortStep = step == "tablet_port"

        val (targetW, targetH, titleRes) = when {
            isLandStep -> Triple(freshInfo.longSidePx, freshInfo.shortSidePx, R.string.crop_title_step1)
            isPortStep -> Triple(freshInfo.shortSidePx, freshInfo.longSidePx, R.string.crop_title_step2)
            freshInfo.isFoldable -> Triple(freshInfo.realWidthPx, freshInfo.realHeightPx, R.string.crop_title_inner)
            else -> Triple(freshInfo.shortSidePx, freshInfo.longSidePx, R.string.crop_title_default)
        }

        val destFile = if (pendingCropOwner == "main") {
            val tag = when {
                isLandStep -> "${pendingMainTarget}_land"
                isPortStep -> "${pendingMainTarget}_port"
                else -> pendingMainTarget
            }
            File(context.filesDir, "crop_${tag}_${System.currentTimeMillis()}.jpg")
        } else {
            WallpaperScheduleManager.getDestinationFile(
                context = context,
                slotIndex = pendingSlotIndex,
                isLock = pendingSlotIsLock,
                isLandscape = isLandStep
            )
        }

        activeCropTargetW = targetW
        activeCropTargetH = targetH
        activeCropTitleRes = titleRes
        activeCropDestPath = destFile.absolutePath
        activeCropSourcePath = sourceFile.absolutePath
    }

    fun handleCropConfirmed(outputUri: Uri) {
        val tempFile = pendingTempSourcePath?.let { File(it) }

        when (pendingCropStep) {
            "tablet_land" -> {
                pendingTabletLandResult = outputUri.toString()
                if (tempFile != null && tempFile.exists()) {
                    pendingCropStep = "tablet_port"
                    openCropStep("tablet_port", tempFile)
                } else {
                    clearActiveCropSession()
                }
            }

            "tablet_port" -> {
                val landUriString = pendingTabletLandResult
                val portUriString = outputUri.toString()

                if (pendingCropOwner == "main") {
                    val isLock = pendingMainTarget == "lock"
                    val landName = landUriString?.let { Uri.parse(it).lastPathSegment }
                    val portName = outputUri.lastPathSegment
                    if (!pendingIsRecrop) {
                        persistOriginalIfNeeded(tempFile, isLock = isLock)
                    }

                    if (isLock) {
                        cleanupOldMainCrops("crop_lock_land_", landName)
                        cleanupOldMainCrops("crop_lock_port_", portName)
                        draftConfig = draftConfig.copy(
                            lockLandUriStr = landUriString,
                            lockUriStr = portUriString
                        )
                    } else {
                        cleanupOldMainCrops("crop_home_land_", landName)
                        cleanupOldMainCrops("crop_home_port_", portName)
                        draftConfig = draftConfig.copy(
                            homeLandUriStr = landUriString,
                            homeUriStr = portUriString
                        )
                    }
                } else if (pendingSlotIndex in 0 until WallpaperScheduleManager.MAX_SLOTS) {
                    if (!pendingIsRecrop) {
                        persistScheduleOriginalIfNeeded(tempFile, pendingSlotIndex, pendingSlotIsLock)
                    }

                    val landFile = WallpaperScheduleManager.getDestinationFile(
                        context, pendingSlotIndex, pendingSlotIsLock, isLandscape = true
                    )
                    val portFile = WallpaperScheduleManager.getDestinationFile(
                        context, pendingSlotIndex, pendingSlotIsLock, isLandscape = false
                    )
                    scheduleSlots = scheduleSlots.map { slot ->
                        if (slot.index == pendingSlotIndex) {
                            if (pendingSlotIsLock) {
                                slot.copy(
                                    lockLandscapePath = landFile.takeIf { it.exists() }?.absolutePath,
                                    lockPortraitPath = portFile.takeIf { it.exists() }?.absolutePath
                                )
                            } else {
                                slot.copy(
                                    homeLandscapePath = landFile.takeIf { it.exists() }?.absolutePath,
                                    homePortraitPath = portFile.takeIf { it.exists() }?.absolutePath
                                )
                            }
                        } else slot
                    }
                    WallpaperScheduleManager.saveConfig(
                        context,
                        savedConfig.scheduleEnabled,
                        scheduleSlotCount,
                        scheduleSlots
                    )
                    scheduleThumbVersion++
                }

                clearActiveCropSession()
                Toast.makeText(
                    context,
                    context.paliString(R.string.toast_crops_ready),
                    Toast.LENGTH_SHORT
                ).show()
            }

            else -> {
                if (pendingCropOwner == "main") {
                    val isLock = pendingMainTarget == "lock"
                    val newName = outputUri.lastPathSegment
                    if (!pendingIsRecrop) {
                        persistOriginalIfNeeded(tempFile, isLock = isLock)
                    }

                    if (isLock) {
                        cleanupOldMainCrops("crop_lock_", newName)
                        draftConfig = draftConfig.copy(
                            lockUriStr = outputUri.toString(),
                            lockLandUriStr = null
                        )
                    } else {
                        cleanupOldMainCrops("crop_home_", newName)
                        draftConfig = draftConfig.copy(
                            homeUriStr = outputUri.toString(),
                            homeLandUriStr = null
                        )
                    }
                } else if (pendingSlotIndex in 0 until WallpaperScheduleManager.MAX_SLOTS) {
                    if (!pendingIsRecrop) {
                        persistScheduleOriginalIfNeeded(tempFile, pendingSlotIndex, pendingSlotIsLock)
                    }

                    val destFile = WallpaperScheduleManager.getDestinationFile(
                        context, pendingSlotIndex, pendingSlotIsLock, isLandscape = false
                    )
                    if (destFile.exists()) {
                        scheduleSlots = scheduleSlots.map { slot ->
                            if (slot.index == pendingSlotIndex) {
                                if (pendingSlotIsLock) {
                                    slot.copy(
                                        lockPortraitPath = destFile.absolutePath,
                                        lockLandscapePath = null
                                    )
                                } else {
                                    slot.copy(
                                        homePortraitPath = destFile.absolutePath,
                                        homeLandscapePath = null
                                    )
                                }
                            } else slot
                        }
                        WallpaperScheduleManager.saveConfig(
                            context,
                            savedConfig.scheduleEnabled,
                            scheduleSlotCount,
                            scheduleSlots
                        )
                        scheduleThumbVersion++
                    }
                }

                clearActiveCropSession()
            }
        }
    }

    fun startCropFromFile(sourceFile: File) {
        pendingTempSourcePath = sourceFile.absolutePath
        pendingTabletLandResult = null
        val freshInfo = DeviceDisplayHelper.inspectDevice(context, hasActiveFoldingFeature)
        val initialStep = if (freshInfo.isTablet) "tablet_land" else "single"
        pendingCropStep = initialStep
        openCropStep(initialStep, sourceFile)
    }

    val unifiedGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { sourceUri: Uri? ->
        if (sourceUri == null) return@rememberLauncherForActivityResult
        val tempFile = DeviceDisplayHelper.copyUriToTempCropSource(context, sourceUri)
        if (tempFile == null) {
            Toast.makeText(
                context,
                context.paliString(R.string.toast_read_image_failed),
                Toast.LENGTH_SHORT
            ).show()
            return@rememberLauncherForActivityResult
        }
        startCropFromFile(tempFile)
    }

    fun requestImagePick(
        owner: String,
        mainTarget: String = "lock",
        slotIndex: Int = -1,
        slotIsLock: Boolean = false
    ) {
        pendingCropOwner = owner
        pendingMainTarget = mainTarget
        pendingSlotIndex = slotIndex
        pendingSlotIsLock = slotIsLock
        pendingIsRecrop = false

        val freshInfo = DeviceDisplayHelper.inspectDevice(context, hasActiveFoldingFeature)
        if (freshInfo.isFoldable && freshInfo.isFolded) {
            showUnfoldPromptDialog = true
        } else {
            unifiedGalleryLauncher.launch("image/*")
        }
    }

    fun requestRecropActive(isLock: Boolean) {
        val sourceFile = if (isLock) lockRecropFile else homeRecropFile
        if (sourceFile == null || !sourceFile.exists()) {
            Toast.makeText(
                context,
                context.paliString(R.string.toast_pick_image_first),
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val slot = activeScheduleSlot
        if (slot != null) {
            pendingCropOwner = "schedule"
            pendingSlotIndex = slot.index
            pendingSlotIsLock = isLock
        } else {
            pendingCropOwner = "main"
            pendingMainTarget = if (isLock) "lock" else "home"
            pendingSlotIndex = -1
            pendingSlotIsLock = false
        }
        pendingIsRecrop = true

        val freshInfo = DeviceDisplayHelper.inspectDevice(context, hasActiveFoldingFeature)
        if (freshInfo.isFoldable && freshInfo.isFolded) {
            showUnfoldPromptDialog = true
        } else {
            val tempCopy = OriginalWallpaperStore.copyToRecropTemp(context, sourceFile) ?: sourceFile
            startCropFromFile(tempCopy)
        }
    }

    // ✨ Si despliega el plegable mientras ve el aviso, continúa automáticamente
    LaunchedEffect(showUnfoldPromptDialog, deviceInfo.isFolded) {
        if (showUnfoldPromptDialog && !deviceInfo.isFolded) {
            showUnfoldPromptDialog = false
            if (pendingIsRecrop) {
                val isLockTarget = if (pendingCropOwner == "schedule") pendingSlotIsLock else (pendingMainTarget == "lock")
                val source = if (isLockTarget) lockRecropFile else homeRecropFile
                if (source != null && source.exists()) {
                    val tempCopy = OriginalWallpaperStore.copyToRecropTemp(context, source) ?: source
                    startCropFromFile(tempCopy)
                }
            } else {
                unifiedGalleryLauncher.launch("image/*")
            }
        }
    }

    // ✨ Clima y permisos
    val triggerOneTimeLocation: () -> Unit = {
        scope.launch {
            isSyncingWeather = true
            val res = WeatherManager.detectLocationOnceAndSync(context)
            isSyncingWeather = false
            if (res.success) {
                savedCityName = res.cityName
                resolvedAutoWeather = res.resolvedWeather
            }
            Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            triggerOneTimeLocation()
        } else {
            Toast.makeText(
                context,
                context.paliString(R.string.toast_no_location_perm),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    fun hasNotificationAccess(): Boolean {
        return try {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            flat.split(':').any { entry ->
                ComponentName.unflattenFromString(entry)?.packageName == context.packageName
            }
        } catch (_: Exception) {
            false
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        draftConfig = draftConfig.copy(
            musicBackgroundEnabled = hasNotificationAccess()
        )
    }

    // ✨ Guardado explícito de todos los cambios + sincronización de clima
    fun commitAllChanges(showToast: Boolean = true) {
        savePaliwallsConfig(
            prefs = prefs,
            context = context,
            config = draftConfig,
            scheduleSlotCount = scheduleSlotCount,
            scheduleSlots = scheduleSlots
        )

        if (draftConfig.weatherType == "Automático") {
            WeatherManager.scheduleHourlyUpdates(context)
            scope.launch {
                val res = WeatherManager.fetchAndSaveWeather(context)
                if (res.success) {
                    resolvedAutoWeather = res.resolvedWeather
                }
            }
        } else {
            WeatherManager.cancelHourlyUpdates(context)
        }

        savedConfig = draftConfig
        if (showToast) {
            Toast.makeText(
                context,
                context.paliString(R.string.toast_settings_saved),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun openLiveWallpaperPicker() {
        if (hasUnsavedChanges) {
            commitAllChanges(showToast = false)
        }
        try {
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(context, SuperWallpaperService::class.java)
                )
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            val fallback = Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)
            context.startActivity(fallback)
        }
    }

    // ✨ Si hay una sesión de recorte activa, mostramos el recortador nativo en Compose
    val cropSrc = activeCropSourcePath
    val cropDst = activeCropDestPath
    if (cropSrc != null && cropDst != null) {
        key(cropDst, activeCropTargetW, activeCropTargetH) {
            PaliwallsCropScreen(
                sourcePath = cropSrc,
                destPath = cropDst,
                targetWidthPx = activeCropTargetW,
                targetHeightPx = activeCropTargetH,
                title = paliString(activeCropTitleRes),
                onCancel = { clearActiveCropSession() },
                onConfirm = { outputUri -> handleCropConfirmed(outputUri) }
            )
        }
        return
    }

    // ✨ Navegación con animación suave estilo Android stock
    AnimatedContent(
        targetState = currentScreen,
        transitionSpec = {
            val goingForward = targetState != PaliwallsScreen.HOME_HUB
            if (goingForward) {
                (slideInHorizontally(animationSpec = tween(260)) { it / 5 } + fadeIn(tween(220)))
                    .togetherWith(
                        slideOutHorizontally(animationSpec = tween(260)) { -it / 8 } + fadeOut(tween(180))
                    )
            } else {
                (slideInHorizontally(animationSpec = tween(260)) { -it / 8 } + fadeIn(tween(220)))
                    .togetherWith(
                        slideOutHorizontally(animationSpec = tween(260)) { it / 5 } + fadeOut(tween(180))
                    )
            }
        },
        label = "paliwallsScreenTransition"
    ) { screen ->
        when (screen) {
            PaliwallsScreen.HOME_HUB -> {
                HomeHubScreen(
                    config = draftConfig,
                    formFactor = deviceInfo.formFactor,
                    isFolded = deviceInfo.isFolded,
                    isLandscape = isCurrentlyLandscape,
                    scheduleSlotCount = scheduleSlotCount,
                    scheduleSlots = scheduleSlots,
                    scheduleThumbVersion = scheduleThumbVersion,
                    currentMinutesOfDay = currentMinutesOfDay,
                    hasUnsavedChanges = hasUnsavedChanges,
                    isLiveWallpaperActive = isLiveWallpaperActive,
                    onOpenLockEditor = { currentScreen = PaliwallsScreen.LOCK_EDITOR },
                    onOpenHomeEditor = { currentScreen = PaliwallsScreen.HOME_EDITOR },
                    onTitleTap = { handleTitleTap() },
                    onOpenSettings = { currentScreen = PaliwallsScreen.SETTINGS },
                    onToggleSchedule = { enabled ->
                        draftConfig = draftConfig.copy(scheduleEnabled = enabled)
                    },
                    onOpenScheduleDialog = { showScheduleDialog = true },
                    onToggleCharging = { enabled ->
                        draftConfig = draftConfig.copy(chargingEnabled = enabled)
                    },
                    onOpenChargingDialog = { showChargingDialog = true },
                    onSaveChanges = { commitAllChanges(showToast = true) },
                    onSetLiveWallpaper = { openLiveWallpaperPicker() }
                )
            }

            PaliwallsScreen.LOCK_EDITOR -> {
                LockScreenEditor(
                    config = draftConfig,
                    portUri = effectiveLockUris.portUri,
                    landUri = effectiveLockUris.landUri,
                    imageVersion = scheduleThumbVersion,
                    activeScheduleLabel = activeScheduleLabel,
                    formFactor = deviceInfo.formFactor,
                    isFolded = deviceInfo.isFolded,
                    isLandscape = isCurrentlyLandscape,
                    canRecrop = canRecropLock,
                    onBack = { currentScreen = PaliwallsScreen.HOME_HUB },
                    onChangeWallpaper = {
                        val slot = activeScheduleSlot
                        if (slot != null) {
                            requestImagePick(owner = "schedule", slotIndex = slot.index, slotIsLock = true)
                        } else {
                            requestImagePick(owner = "main", mainTarget = "lock")
                        }
                    },
                    onRecropWallpaper = { requestRecropActive(isLock = true) },
                    onOpenWakePicker = { showWakePicker = true },
                    onOpenWakeSettings = { showWakeSettings = true },
                    onLockDimLevelChange = { level ->
                        draftConfig = draftConfig.copy(lockDimLevel = level)
                    },
                    onLockDimInLightModeChange = { keep ->
                        draftConfig = draftConfig.copy(lockDimInLightMode = keep)
                    },
                    onToggleMusicBackground = { isChecked ->
                        if (isChecked) {
                            if (hasNotificationAccess()) {
                                draftConfig = draftConfig.copy(musicBackgroundEnabled = true)
                            } else {
                                val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                notificationPermissionLauncher.launch(intent)
                            }
                        } else {
                            draftConfig = draftConfig.copy(musicBackgroundEnabled = false)
                        }
                    },
                    onOpenMusicSettings = { showMusicDialog = true }
                )
            }

            PaliwallsScreen.HOME_EDITOR -> {
                HomeScreenEditor(
                    config = draftConfig,
                    portUri = effectiveHomeUris.portUri,
                    landUri = effectiveHomeUris.landUri,
                    imageVersion = scheduleThumbVersion,
                    activeScheduleLabel = activeScheduleLabel,
                    resolvedAutoWeather = resolvedAutoWeather,
                    formFactor = deviceInfo.formFactor,
                    isFolded = deviceInfo.isFolded,
                    isLandscape = isCurrentlyLandscape,
                    canRecrop = canRecropHome,
                    onBack = { currentScreen = PaliwallsScreen.HOME_HUB },
                    onChangeWallpaper = {
                        val slot = activeScheduleSlot
                        if (slot != null) {
                            requestImagePick(owner = "schedule", slotIndex = slot.index, slotIsLock = false)
                        } else {
                            requestImagePick(owner = "main", mainTarget = "home")
                        }
                    },
                    onRecropWallpaper = { requestRecropActive(isLock = false) },
                    onOpenTransitionPicker = { showTransitionPicker = true },
                    onOpenTransitionSettings = { showTransitionSettings = true },
                    onOpenWeatherPicker = { showWeatherPicker = true },
                    onOpenWeatherSettings = { showWeatherSettings = true },
                    onHomeDimLevelChange = { level ->
                        draftConfig = draftConfig.copy(homeDimLevel = level)
                    },
                    onHomeDimInLightModeChange = { keep ->
                        draftConfig = draftConfig.copy(homeDimInLightMode = keep)
                    },
                    onParallaxEnabledChange = { enabled ->
                        draftConfig = draftConfig.copy(parallaxEnabled = enabled)
                    },
                    onParallaxPageCountChange = { count ->
                        draftConfig = draftConfig.copy(
                            parallaxPageCount = count,
                            parallaxHomePage = draftConfig.parallaxHomePage.coerceIn(1, count)
                        )
                    },
                    onParallaxHomePageChange = { page ->
                        draftConfig = draftConfig.copy(parallaxHomePage = page)
                    }
                )
            }

            PaliwallsScreen.SETTINGS -> {
                SettingsScreen(
                    config = draftConfig,
                    themeMode = themeMode,
                    languageMode = languageMode,
                    onBack = { currentScreen = PaliwallsScreen.HOME_HUB },
                    onBatterySaverChange = { enabled ->
                        draftConfig = draftConfig.copy(batterySaverEnabled = enabled)
                    },
                    onLightModeChange = { enabled ->
                        draftConfig = draftConfig.copy(lightModeEnabled = enabled)
                    },
                    onOpenThemePicker = { showThemeDialog = true },
                    onOpenLanguagePicker = { showLanguageDialog = true },
                    onExportBackup = { showExportDialog = true },
                    onImportBackup = { importDocumentLauncher.launch(arrayOf("*/*")) },
                    onSetLiveWallpaper = { openLiveWallpaperPicker() },
                    onTriggerEasterEgg = { showEasterEggDialog = true }
                )
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Pop-ups globales
    // ─────────────────────────────────────────────────────────────────────────

    if (showUnfoldPromptDialog) {
        UnfoldPromptDialog(onDismiss = { showUnfoldPromptDialog = false })
    }

    if (showWakePicker) {
        OptionPickerDialog(
            title = paliString(R.string.editor_wake_title),
            options = PaliwallsOptions.wakeOptionsFor(paliRes, goofyEasterEggUnlocked),
            selectedPrefValue = draftConfig.wakeType,
            onSelect = { selected -> draftConfig = draftConfig.copy(wakeType = selected) },
            onDismiss = { showWakePicker = false }
        )
    }

    if (showWakeSettings) {
        WakeUpSettingsDialog(
            isRippleSelected = (draftConfig.wakeType == "Onda de Partículas (Pixel Ripple)"),
            isLiquidGlassSelected = (
                    draftConfig.wakeType == "Lente Líquida (Liquid Lens)" ||
                            draftConfig.wakeType == WAKE_TYPE_FLUTED_GLASS
                    ),
            isGoofySelected = (draftConfig.wakeType == WAKE_TYPE_GOOFY),
            wakeDuration = draftConfig.wakeDuration,
            onWakeDurationChange = { draftConfig = draftConfig.copy(wakeDuration = it) },
            rippleDuration = draftConfig.rippleDuration,
            onRippleDurationChange = { draftConfig = draftConfig.copy(rippleDuration = it) },
            zoom = draftConfig.wakeZoom,
            onZoomChange = { draftConfig = draftConfig.copy(wakeZoom = it) },
            particleDensity = draftConfig.wakeParticleDensity,
            onParticleDensityChange = { draftConfig = draftConfig.copy(wakeParticleDensity = it) },
            glassIntensity = draftConfig.wakeGlassIntensity,
            onGlassIntensityChange = { draftConfig = draftConfig.copy(wakeGlassIntensity = it) },
            onDismiss = { showWakeSettings = false }
        )
    }

    if (showTransitionPicker) {
        OptionPickerDialog(
            title = paliString(R.string.editor_transition_picker_title),
            options = PaliwallsOptions.transitionOptionsFor(paliRes, goofyEasterEggUnlocked),
            selectedPrefValue = draftConfig.transitionType,
            onSelect = { selected -> draftConfig = draftConfig.copy(transitionType = selected) },
            onDismiss = { showTransitionPicker = false }
        )
    }

    if (showTransitionSettings) {
        TransitionSettingsDialog(
            duration = draftConfig.unlockDuration,
            onDurationChange = { draftConfig = draftConfig.copy(unlockDuration = it) },
            zoom = draftConfig.unlockZoom,
            onZoomChange = { draftConfig = draftConfig.copy(unlockZoom = it) },
            isSweepSelected = (draftConfig.transitionType == "Barrido de Partículas (Pixel Sweep)"),
            isLiquidGlassSelected = (
                    draftConfig.transitionType == "Ola de Cristal (Liquid Wave)" ||
                            draftConfig.transitionType == "Pulso de Cristal (Liquid Pulse)"
                    ),
            isGoofySelected = (draftConfig.transitionType == TRANSITION_TYPE_GOOFY),
            particleDensity = draftConfig.unlockParticleDensity,
            onParticleDensityChange = { draftConfig = draftConfig.copy(unlockParticleDensity = it) },
            glassIntensity = draftConfig.unlockGlassIntensity,
            onGlassIntensityChange = { draftConfig = draftConfig.copy(unlockGlassIntensity = it) },
            onDismiss = { showTransitionSettings = false }
        )
    }

    if (showWeatherPicker) {
        OptionPickerDialog(
            title = paliString(R.string.editor_weather_title),
            options = PaliwallsOptions.weatherOptions(paliRes),
            selectedPrefValue = draftConfig.weatherType,
            onSelect = { selected -> draftConfig = draftConfig.copy(weatherType = selected) },
            onDismiss = { showWeatherPicker = false }
        )
    }

    if (showWeatherSettings) {
        WeatherSettingsDialog(
            isAutoWeather = (draftConfig.weatherType == "Automático"),
            onAutoWeatherToggle = { enabled ->
                draftConfig = draftConfig.copy(
                    weatherType = if (enabled) "Automático" else "Desactivado"
                )
            },
            savedCityName = savedCityName,
            resolvedAutoWeather = resolvedAutoWeather,
            citySearchInput = citySearchInput,
            onCitySearchInputChange = { input ->
                citySearchInput = input
                if (input.isBlank()) cityResults = emptyList()
            },
            cityResults = cityResults,
            isSyncingWeather = isSyncingWeather,
            isSearchingCities = isSearchingCities,
            onDetectLocationOnce = {
                val hasPerm = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
                if (hasPerm) {
                    triggerOneTimeLocation()
                } else {
                    locationPermissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                }
            },
            onSearchCities = {
                scope.launch {
                    isSearchingCities = true
                    val found = WeatherManager.searchCities(
                        query = citySearchInput,
                        languageTag = context.resolvedAppLanguageTag(languageMode)
                    )
                    isSearchingCities = false
                    cityResults = found
                    if (found.isEmpty()) {
                        Toast.makeText(
                            context,
                            context.paliString(R.string.toast_city_not_found, citySearchInput.trim()),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            },
            onSelectCity = { option ->
                scope.launch {
                    cityResults = emptyList()
                    citySearchInput = ""
                    isSyncingWeather = true
                    val res = WeatherManager.selectCityAndSync(context, option)
                    isSyncingWeather = false
                    if (res.success) {
                        savedCityName = res.cityName
                        resolvedAutoWeather = res.resolvedWeather
                    }
                    Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                }
            },
            weatherUnlockAnimEnabled = draftConfig.weatherUnlockAnimEnabled,
            onWeatherUnlockAnimChange = { enabled ->
                draftConfig = draftConfig.copy(weatherUnlockAnimEnabled = enabled)
            },
            onDismiss = { showWeatherSettings = false }
        )
    }

    if (showMusicDialog) {
        MusicSettingsDialog(
            zoom = draftConfig.musicZoom,
            onZoomChange = { draftConfig = draftConfig.copy(musicZoom = it) },
            scrim = draftConfig.musicScrim,
            onScrimChange = { draftConfig = draftConfig.copy(musicScrim = it) },
            selectedStylePref = draftConfig.musicBgStyle,
            onStyleChange = { draftConfig = draftConfig.copy(musicBgStyle = it) },
            onDismiss = { showMusicDialog = false }
        )
    }

    if (showChargingDialog) {
        ChargingSettingsDialog(
            chargingStyle = draftConfig.chargingStyle,
            onChargingStyleChange = { draftConfig = draftConfig.copy(chargingStyle = it) },
            heightCoverage = draftConfig.chargingUHeight,
            onHeightChange = { draftConfig = draftConfig.copy(chargingUHeight = it) },
            particleDensity = draftConfig.chargingParticleDensity,
            onParticleDensityChange = { draftConfig = draftConfig.copy(chargingParticleDensity = it) },
            pulseHeight = draftConfig.chargingPulseHeight,
            onPulseHeightChange = { draftConfig = draftConfig.copy(chargingPulseHeight = it) },
            portEdge = draftConfig.chargingPortEdge,
            onPortEdgeChange = { draftConfig = draftConfig.copy(chargingPortEdge = it) },
            onDismiss = { showChargingDialog = false }
        )
    }

    if (showScheduleDialog) {
        ScheduleConfigDialog(
            mainHomeUri = draftConfig.homeUriStr ?: prefs.getString("home_uri", null),
            mainLockUri = draftConfig.lockUriStr ?: prefs.getString("lock_uri", null),
            isTabletMode = deviceInfo.isTablet,
            isLandscapeNow = isCurrentlyLandscape,
            slotCount = scheduleSlotCount,
            slots = scheduleSlots,
            thumbVersion = scheduleThumbVersion,
            onSlotCountChange = { newCount ->
                scheduleSlotCount = newCount
                WallpaperScheduleManager.saveConfig(
                    context,
                    savedConfig.scheduleEnabled,
                    newCount,
                    scheduleSlots
                )
            },
            onPickImage = { slotIndex, isLock ->
                requestImagePick(owner = "schedule", slotIndex = slotIndex, slotIsLock = isLock)
            },
            onTimeChanged = { slotIndex, newHour, newMinute ->
                scheduleSlots = scheduleSlots.map { slot ->
                    if (slot.index == slotIndex) slot.copy(hour = newHour, minute = newMinute) else slot
                }
                WallpaperScheduleManager.saveConfig(
                    context,
                    savedConfig.scheduleEnabled,
                    scheduleSlotCount,
                    scheduleSlots
                )
            },
            onDismiss = {
                WallpaperScheduleManager.saveConfig(
                    context,
                    savedConfig.scheduleEnabled,
                    scheduleSlotCount,
                    scheduleSlots
                )
                showScheduleDialog = false
            }
        )
    }

    if (showThemeDialog) {
        ThemePickerDialog(
            currentMode = themeMode,
            onSelect = onThemeModeChange,
            onDismiss = { showThemeDialog = false }
        )
    }

    if (showLanguageDialog) {
        LanguagePickerDialog(
            currentMode = languageMode,
            onSelect = onLanguageModeChange,
            onDismiss = { showLanguageDialog = false }
        )
    }

    if (showEasterEggDialog) {
        EasterEggDialog(onDismiss = { showEasterEggDialog = false })
    }

    if (showExportDialog) {
        PaliSaveExportDialog(
            onDismiss = { showExportDialog = false },
            onConfirm = { options ->
                showExportDialog = false
                pendingExportFileName = options.fileName
                pendingExportIncludeMedia = options.includeMedia
                exportDocumentLauncher.launch(PaliSaveManager.formatFullFileName(options.fileName))
            }
        )
    }

    val importPreview = activeImportPreview
    if (importPreview != null) {
        PaliSaveImportDialog(
            preview = importPreview,
            onDismiss = {
                activeImportPreview = null
                PaliSaveManager.discardPreview(importPreview)
            },
            onConfirm = { selection ->
                activeImportPreview = null
                scope.launch {
                    paliSaveProgressMessage = context.paliString(R.string.palisave_progress_applying)
                    val res = PaliSaveManager.applyImport(context, importPreview, selection)
                    paliSaveProgressMessage = null

                    if (res.success) {
                        res.appliedWeatherType?.let { wType ->
                            if (wType == "Automático") {
                                WeatherManager.scheduleHourlyUpdates(context)
                            } else {
                                WeatherManager.cancelHourlyUpdates(context)
                            }
                        }

                        context.applicationContext.imageLoader.memoryCache?.clear()
                        val reloaded = loadPaliwallsConfig(prefs, context)
                        savedConfig = reloaded
                        draftConfig = reloaded
                        scheduleSlotCount = WallpaperScheduleManager.getSlotCount(context)
                        scheduleSlots = WallpaperScheduleManager.loadSlots(context)
                        scheduleThumbVersion++
                        originalStoreVersion++

                        val msg = if (res.musicNeedsNotificationPermission) {
                            context.paliString(R.string.palisave_toast_applied_music_perm)
                        } else {
                            context.paliString(R.string.palisave_toast_applied)
                        }
                        Toast.makeText(
                            context,
                            msg,
                            if (res.musicNeedsNotificationPermission) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(
                            context,
                            res.errorMessage ?: context.paliString(R.string.palisave_toast_apply_failed),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        )
    }

    paliSaveProgressMessage?.let { msg ->
        PaliSaveProgressDialog(message = msg)
    }
}