package com.example.smarttransitions

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import android.view.animation.DecelerateInterpolator
import kotlin.math.max
import android.view.MotionEvent
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong


class SuperWallpaperService : WallpaperService() {

    companion object {
        // Shared auto-expiring single-thread pools (exit after 15s idle -> 0 idle threads).
        // Never shut down inside Engine.onDestroy() so closing a Preview engine cannot break the live engine.
        private val sharedMusicExecutor: ThreadPoolExecutor by lazy {
            ThreadPoolExecutor(1, 1, 15L, TimeUnit.SECONDS, LinkedBlockingQueue()).apply {
                allowCoreThreadTimeOut(true)
            }
        }
        private val sharedScheduleExecutor: ThreadPoolExecutor by lazy {
            ThreadPoolExecutor(1, 1, 15L, TimeUnit.SECONDS, LinkedBlockingQueue()).apply {
                allowCoreThreadTimeOut(true)
            }
        }
    }

    private val activeEngines = mutableSetOf<SuperWallpaperEngine>()

    private class MusicEdgeGlow(
        val baseX: Float,
        val baseY: Float,
        val rx: Float,
        val ry: Float,
        val peakAlpha: Int,
        val isHorizontalShift: Boolean,
        val shiftAmp: Float,
        val shader: android.graphics.RadialGradient,
        val brightShader: android.graphics.RadialGradient
    )


    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        activeEngines.forEach { it.onSystemThemeChanged() }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        @Suppress("DEPRECATION")
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) {
            activeEngines.forEach { it.onTrimMemory(level) }
        }
    }

    override fun onCreateEngine(): Engine {
        return SuperWallpaperEngine()
    }



    inner class SuperWallpaperEngine : Engine() {

        // ✨ Motor de render en hilo dedicado + Choreographer único + Sensor térmico
        private val renderLock = Any()
        private var renderThread: HandlerThread? = null
        private var renderHandler: Handler? = null
        private val frameRequested = AtomicBoolean(false)
        @Volatile private var cachedAccentColor = Color.WHITE
        @Volatile private var isSurfaceReady = false
        @Volatile private var isEngineDestroyed = false
        @Volatile private var currentThermalStatus = 0 // PowerManager.THERMAL_STATUS_NONE
        private var thermalListener: android.os.PowerManager.OnThermalStatusChangedListener? = null

        private val chargingSystem by lazy {
            ChargingParticleSystem(this@SuperWallpaperService) { drawFrame() }
        }

        private val goofyTransitions = Goofy3DTransitions()
        private val goofyLockMatrix = android.graphics.Matrix()
        private val goofyHomeMatrix = android.graphics.Matrix()

        private fun isGoofyWakeType(type: String): Boolean =
            type.equals("Goofy ah encendido", ignoreCase = true)

        private fun isGoofyUnlockType(type: String): Boolean =
            type.equals("Goofy ah trancision", ignoreCase = true) ||
                    type.equals("Goofy ah transición", ignoreCase = true) ||
                    type.equals("Goofy ah transicion", ignoreCase = true)

        private fun computeCenterCropMatrix(
            bmp: Bitmap,
            targetW: Float,
            targetH: Float,
            out: android.graphics.Matrix
        ) {
            out.reset()
            val s = kotlin.math.max(targetW / bmp.width, targetH / bmp.height)
            out.postScale(s, s)
            out.postTranslate((targetW - bmp.width * s) * 0.5f, (targetH - bmp.height * s) * 0.5f)
        }

        private var lockBitmap: Bitmap? = null
        private var homeBitmap: Bitmap? = null
        private var homeBlurredNode: android.graphics.RenderNode? = null
        private var chargingRefractNode: android.graphics.RenderNode? = null
        private var isRecordingChargingRefract = false



        @Volatile private var isMusicEnabled = false
        private val musicLoadSeq = AtomicLong(0L)
        private val wallpaperLoadSeq = AtomicLong(0L)
        private var currentSongLogicTitle = ""

        private var activeMusicBitmap: Bitmap? = null
        private var activeMusicBlurredNode: android.graphics.RenderNode? = null
        private var fadingMusicBitmap: Bitmap? = null
        private var fadingMusicBlurredNode: android.graphics.RenderNode? = null

        @Volatile private var musicTransitionProgress = 1f
        private var musicAnimator: ValueAnimator? = null



        private var activeMusicGlows: List<MusicEdgeGlow> = emptyList()
        private var fadingMusicGlows: List<MusicEdgeGlow> = emptyList()
        @Volatile private var musicGlowProgress = 1f
        private var musicGlowAnimator: ValueAnimator? = null
        private val musicGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

        private val paint = Paint(
            Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
        )

        @Volatile private var screenWidth = 0f
        @Volatile private var screenHeight = 0f
        // Tracks the last surface dimensions dispatched to handleSurfaceResize() so
        // onSurfaceChanged() and drawContentOnRenderThread() never race on rotation.
        @Volatile private var lastHandledResizeW = 0
        @Volatile private var lastHandledResizeH = 0
        @Volatile private var cachedDensity = 2f
        @Volatile private var cachedIsTablet = false

        @Volatile private var wakeProgress = 0f
        @Volatile private var rippleProgress = 0f
        @Volatile private var unlockProgress = 0f

        private var wakeAnimator: ValueAnimator? = null
        private var rippleAnimator: ValueAnimator? = null
        private var unlockAnimator: ValueAnimator? = null

        private var configWakeDuration = 1200L
        private var configRippleDuration = 2500L
        @Volatile private var configWakeZoom = 1.08f
        private var configUnlockDuration = 750L
        @Volatile private var configUnlockZoom = 1.05f
        @Volatile private var configTransitionType = "Crossfade Normal"
        @Volatile private var configWakeType = "Fundido suave (Soft Drop)"

        @Volatile private var configMusicZoom = 1.25f
        @Volatile private var configMusicScrim = 0.35f
        @Volatile private var configMusicBgStyle = "mesh"
        @Volatile private var configWakeParticleDensity = 0.60f
        @Volatile private var configUnlockParticleDensity = 0.65f
        private var wakeRippleShader: android.graphics.RuntimeShader? = null
        @Volatile private var configWakeGlassIntensity = 0.65f
        private var wakeLiquidLensShader: android.graphics.RuntimeShader? = null
        private var wakeLumaBloomShader: android.graphics.RuntimeShader? = null
        private var wakeFlutedGlassShader: android.graphics.RuntimeShader? = null
        private var cachedLockShaderBmp: Bitmap? = null
        private var cachedLockBmpShader: android.graphics.BitmapShader? = null
        @Volatile private var configUnlockGlassIntensity = 0.65f
        private var unlockLiquidWaveShader: android.graphics.RuntimeShader? = null
        private var unlockLiquidPulseShader: android.graphics.RuntimeShader? = null
        private var unlockSweepShader: android.graphics.RuntimeShader? = null
        private var cachedHomeShaderBmp: Bitmap? = null
        private var cachedHomeBmpShader: android.graphics.BitmapShader? = null
        private var lastCompiledWeatherType = "Desactivado"
        private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        @Volatile private var configBatterySaverEnabled = true
        @Volatile private var configLightModeEnabled = false
        @Volatile private var configWeatherUnlockAnim = true
        @Volatile private var weatherFadeInAlpha = 1f
        @Volatile private var weatherPendingAfterUnlock = false
        private var lastUserPresentElapsedMs = 0L
        private var lastHiddenElapsedMs = 0L
        private var weatherAnimStartElapsedMs = 0L
        private var currentWallpaperZoom = 0f
        private var wasZoomedByApp = false
        @Volatile private var hasUnlockedSinceScreenOff = false
        private val unlockSettlementWatchdog = Runnable {
            if (isEngineDestroyed || !isVisible) return@Runnable
            val kgm = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
            if (!kgm.isKeyguardLocked && unlockAnimator?.isRunning != true && unlockProgress < 0.999f) {
                hasUnlockedSinceScreenOff = true
                settleUnlockedState(triggerPendingWeather = true)
            }
        }
        @Volatile private var currentBatteryPct = 100
        @Volatile private var isDeviceCharging = false
        @Volatile private var isSystemPowerSave = false
        private var lastAlertedThreshold = 100 // Controla que el pulso del 20% y 15% salga una sola vez

        // ✨ Variables del Motor Climático (Fase 3.2)
        private var configWeatherType = "Desactivado"
        @Volatile private var activeWeatherShaderType = "Desactivado"
        @Volatile private var weatherVirtualProgress = 1f
        private var weatherAnimator: ValueAnimator? = null
        private var cachedWeatherShader: android.graphics.RuntimeShader? = null
        private val weatherPaint = Paint()
        private var weatherHomeShader: android.graphics.BitmapShader? = null
        private var lastWeatherHomeBmp: Bitmap? = null
        private val weatherHomeMatrix = android.graphics.Matrix()

        // ✨ Modificadores de fondo: Oscurecimiento independiente (Inicio y Bloqueo) + Parallax
        @Volatile private var configHomeDimLevel = 0.20f
        @Volatile private var configHomeDimInLightMode = false
        @Volatile private var configLockDimLevel = 0.20f
        @Volatile private var configLockDimInLightMode = false
        @Volatile private var configParallaxEnabled = true

        @Volatile private var targetParallaxOffset = 0.5f
        @Volatile private var currentParallaxOffset = 0.5f
        @Volatile private var isParallaxAnimating = false
        private var parallaxVelocity = 0f
        private var lastParallaxFrameNs = 0L

        private val homeDrawMatrix = android.graphics.Matrix()
        private val dimPaint = android.graphics.Paint()

        // Scheduled wallpapers engine + live crossfade (900ms schedule / 260ms rotation)
        private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        private var activeScheduleHomePath: String? = null
        private var activeScheduleLockPath: String? = null
        private var isScheduleCurrentlyApplied = false

        private var fadingHomeBitmap: Bitmap? = null
        @Volatile private var homeCrossfadeProgress = 1f
        private var homeCrossfadeStartNs = 0L
        private var activeHomeFadeDurationNs = 900_000_000L
        private var isHomeFadeFromSchedule = false

        private var fadingLockBitmap: Bitmap? = null
        @Volatile private var lockCrossfadeProgress = 1f
        private var lockCrossfadeStartNs = 0L
        private var activeLockFadeDurationNs = 900_000_000L
        private var isLockFadeFromSchedule = false

        private val drawCropMatrix = android.graphics.Matrix()
        private var lastCachedWeatherBmp: Bitmap? = null
        private var lastCachedWeatherDim = -1f
        private var drsWeatherNode: android.graphics.RenderNode? = null
        private var drsCacheW = 0
        private var drsCacheH = 0
        private var lastCachedWeatherParallax = Float.NaN

        private var isScheduleFading = false
        private val SCHEDULE_FADE_DURATION_NS = 900_000_000L
        // Fast 260ms crossfade for portrait <-> landscape crop swaps.
        private val ROTATION_FADE_DURATION_NS = 260_000_000L

        private val renderRunnable = Runnable { renderFrameNow() }

        private val timeTickReceiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
                checkAndApplyScheduledWallpapers(allowFade = true)
            }
        }
        private var isTimeReceiverRegistered = false

        private val scheduleFadeCallback = object : android.view.Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                var keepGoing = false

                if (fadingHomeBitmap != null) {
                    val dur = activeHomeFadeDurationNs.coerceAtLeast(1L)
                    val t = ((frameTimeNanos - homeCrossfadeStartNs).toFloat() / dur)
                        .coerceIn(0f, 1f)
                    val eased = 1f - (1f - t) * (1f - t) * (1f - t)
                    homeCrossfadeProgress = eased
                    if (t >= 1f) {
                        synchronized(renderLock) {
                            fadingHomeBitmap = null
                            isHomeFadeFromSchedule = false
                        }
                        homeCrossfadeProgress = 1f
                    } else {
                        keepGoing = true
                    }
                }

                if (fadingLockBitmap != null) {
                    val dur = activeLockFadeDurationNs.coerceAtLeast(1L)
                    val t = ((frameTimeNanos - lockCrossfadeStartNs).toFloat() / dur)
                        .coerceIn(0f, 1f)
                    val eased = 1f - (1f - t) * (1f - t) * (1f - t)
                    lockCrossfadeProgress = eased
                    if (t >= 1f) {
                        synchronized(renderLock) {
                            fadingLockBitmap = null
                            isLockFadeFromSchedule = false
                        }
                        lockCrossfadeProgress = 1f
                    } else {
                        keepGoing = true
                    }
                }

                if (isVisible) drawFrame()

                if (keepGoing && isVisible) {
                    android.view.Choreographer.getInstance().postFrameCallback(this)
                } else {
                    synchronized(renderLock) {
                        fadingHomeBitmap = null
                        fadingLockBitmap = null
                        isHomeFadeFromSchedule = false
                        isLockFadeFromSchedule = false
                    }
                    homeCrossfadeProgress = 1f
                    lockCrossfadeProgress = 1f
                    isScheduleFading = false
                }
            }
        }

        private fun startScheduleFadeIfNeeded() {
            if (!isScheduleFading && isVisible) {
                isScheduleFading = true
                android.view.Choreographer.getInstance().postFrameCallback(scheduleFadeCallback)
            }
        }

        private val rotationRedrawRunnable = Runnable {
            if (isVisible) {
                val frame = surfaceHolder?.surfaceFrame
                if (frame != null && frame.width() > 0 && frame.height() > 0 &&
                    (screenWidth != frame.width().toFloat() || screenHeight != frame.height().toFloat())
                ) {
                    handleSurfaceResize(frame.width(), frame.height())
                } else {
                    chargingSystem.setScreenSize(screenWidth, screenHeight, getCurrentDisplayRotation())
                    drawFrame(immediate = true)
                }
            }
        }

        // ✨ Si la orientación acaba de cambiar y el bitmap aún no termina de recargarse,
        // llena el 100% del canvas centrado para que jamás aparezca una franja negra
        private fun drawBitmapCenterCrop(
            canvas: android.graphics.Canvas,
            bmp: Bitmap,
            targetW: Float,
            targetH: Float,
            p: Paint
        ) {
            if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return
            if (bmp.width == targetW.toInt() && bmp.height == targetH.toInt()) {
                canvas.drawBitmap(bmp, 0f, 0f, p)
                return
            }
            val s = kotlin.math.max(targetW / bmp.width, targetH / bmp.height)
            drawCropMatrix.reset()
            drawCropMatrix.postScale(s, s)
            drawCropMatrix.postTranslate(
                (targetW - bmp.width * s) * 0.5f,
                (targetH - bmp.height * s) * 0.5f
            )
            canvas.drawBitmap(bmp, drawCropMatrix, p)
        }

        private fun checkAndApplyScheduledWallpapers(allowFade: Boolean) {
            val w = screenWidth.toInt()
            val h = screenHeight.toInt()
            if (w <= 0 || h <= 0) return

            val prefs = getSharedPreferences("WallpaperPrefs", Context.MODE_PRIVATE)
            val slot = WallpaperScheduleManager.getActiveSlot(applicationContext)

            // ✨ Si se desactivaron los fondos por horario, restauramos de inmediato los del menú principal
            if (slot == null) {
                val wasApplied = isScheduleCurrentlyApplied ||
                        activeScheduleHomePath != null ||
                        activeScheduleLockPath != null
                isScheduleCurrentlyApplied = false
                activeScheduleHomePath = null
                activeScheduleLockPath = null
                if (wasApplied) {
                    reloadBitmaps(prefs, checkScheduleAfter = false)
                }
                return
            }

            isScheduleCurrentlyApplied = true
            val isLandscape = w > h
            val rawHomePath = WallpaperScheduleManager.resolveHomePath(slot, isLandscape)
            val rawLockPath = WallpaperScheduleManager.resolveLockPath(slot, isLandscape)

            // ✨ El Horario 1 (index 0) hereda automáticamente los fondos actuales del menú principal si está vacío
            val mainHomeUri = resolveMainUri(prefs, "home_uri", "home_uri_land", isLandscape)
            val mainLockUri = resolveMainUri(prefs, "lock_uri", "lock_uri_land", isLandscape)

            val targetHomeToken: String? = when {
                rawHomePath != null -> "$rawHomePath:${java.io.File(rawHomePath).lastModified()}"
                slot.index == 0 -> "MAIN_HOME:${mainHomeUri ?: "DEFAULT"}"
                else -> null
            }
            val targetLockToken: String? = when {
                rawLockPath != null -> "$rawLockPath:${java.io.File(rawLockPath).lastModified()}"
                slot.index == 0 -> "MAIN_LOCK:${mainLockUri ?: "DEFAULT"}"
                else -> null
            }

            val needHome = targetHomeToken != null && targetHomeToken != activeScheduleHomePath
            val needLock = targetLockToken != null && targetLockToken != activeScheduleLockPath
            if (!needHome && !needLock) return

            sharedScheduleExecutor.execute {
                val newHome = if (needHome) {
                    if (targetHomeToken!!.startsWith("MAIN_HOME:")) {
                        loadAndCenterCropUri(mainHomeUri, defaultHomeResId(isLandscape), w, h)
                    } else {
                        WallpaperScheduleManager.loadScaledBitmap(rawHomePath, w, h)
                    }
                } else null

                val newLock = if (needLock) {
                    if (targetLockToken!!.startsWith("MAIN_LOCK:")) {
                        loadAndCenterCropUri(mainLockUri, defaultLockResId(isLandscape), w, h)
                    } else {
                        WallpaperScheduleManager.loadScaledBitmap(rawLockPath, w, h)
                    }
                } else null

                mainHandler.post {
                    if (isEngineDestroyed || !WallpaperScheduleManager.isEnabled(applicationContext)) {
                        newHome?.takeIf { !it.isRecycled }?.recycle()
                        newLock?.takeIf { !it.isRecycled }?.recycle()
                        return@post
                    }

                    val nowNs = System.nanoTime()
                    var changed = false
                    var startFade = false

                    synchronized(renderLock) {
                        if (newHome != null) {
                            val oldHome = homeBitmap
                            activeScheduleHomePath = targetHomeToken
                            homeBitmap = newHome
                            lastWeatherHomeBmp = null
                            weatherHomeShader = null
                            goofyTransitions.releaseHome()
                            ensureActiveHomeShaderLocked(newHome)
                            changed = true

                            if (allowFade && isVisible && unlockProgress >= 0.95f && oldHome != null && !oldHome.isRecycled) {
                                fadingHomeBitmap = oldHome
                                homeCrossfadeProgress = 0f
                                homeCrossfadeStartNs = nowNs
                                activeHomeFadeDurationNs = SCHEDULE_FADE_DURATION_NS
                                isHomeFadeFromSchedule = true
                                startFade = true
                            } else {
                                fadingHomeBitmap = null
                                homeCrossfadeProgress = 1f
                                isHomeFadeFromSchedule = false
                            }
                        }

                        if (newLock != null) {
                            val oldLock = lockBitmap
                            activeScheduleLockPath = targetLockToken
                            lockBitmap = newLock
                            goofyTransitions.releaseLock()
                            ensureActiveLockShaderLocked(newLock)
                            changed = true

                            if (allowFade && isVisible && unlockProgress <= 0.05f && oldLock != null && !oldLock.isRecycled) {
                                fadingLockBitmap = oldLock
                                lockCrossfadeProgress = 0f
                                lockCrossfadeStartNs = nowNs
                                activeLockFadeDurationNs = SCHEDULE_FADE_DURATION_NS
                                isLockFadeFromSchedule = true
                                startFade = true
                            } else {
                                fadingLockBitmap = null
                                lockCrossfadeProgress = 1f
                                isLockFadeFromSchedule = false
                            }
                        }
                    }

                    if (newHome != null) {
                        lastNotifiedColorBmp = newHome
                        refreshSystemColors()
                    }
                    if (startFade) startScheduleFadeIfNeeded()
                    if (changed && isVisible && !isScheduleFading) {
                        drawFrame()
                    }
                }
            }
        }

        private val parallaxFrameCallback = object : android.view.Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!isVisible || !configParallaxEnabled) {
                    parallaxVelocity = 0f
                    lastParallaxFrameNs = 0L
                    isParallaxAnimating = false
                    return
                }

                val dt = if (lastParallaxFrameNs == 0L) {
                    0.0083f
                } else {
                    ((frameTimeNanos - lastParallaxFrameNs) * 1e-9f).coerceIn(0.001f, 0.05f)
                }
                lastParallaxFrameNs = frameTimeNanos

                // ✨ Más ceñido al dedo mientras arrastras (32), súper ágil y sedoso al soltar (19 -> ~230ms)
                val omega = if (isDraggingHorizontally) 32f else 19f
                val x0 = currentParallaxOffset - targetParallaxOffset
                val decay = kotlin.math.exp(-omega * dt)
                val c2 = parallaxVelocity + omega * x0

                currentParallaxOffset = targetParallaxOffset + (x0 + c2 * dt) * decay
                parallaxVelocity = (parallaxVelocity - omega * c2 * dt) * decay

                if (!isDraggingHorizontally &&
                    kotlin.math.abs(currentParallaxOffset - targetParallaxOffset) <= 0.0004f &&
                    kotlin.math.abs(parallaxVelocity) <= 0.002f
                ) {
                    currentParallaxOffset = targetParallaxOffset
                    parallaxVelocity = 0f
                    lastParallaxFrameNs = 0L
                    isParallaxAnimating = false
                    drawFrame()
                    return
                }

                drawFrame()
                android.view.Choreographer.getInstance().postFrameCallback(this)
            }
        }

        private fun isSystemDarkMode(): Boolean {
            val nightMask = resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK
            return nightMask == android.content.res.Configuration.UI_MODE_NIGHT_YES
        }

        // Devuelve el oscurecimiento real del Inicio (0.0 a 0.60)
        private fun getEffectiveHomeDimAmount(): Float {
            val level = configHomeDimLevel.coerceIn(0f, 0.60f)
            if (level <= 0.005f) return 0f
            return if (configHomeDimInLightMode || isSystemDarkMode()) level else 0f
        }

        // Devuelve el oscurecimiento real del Bloqueo (0.0 a 0.60)
        private fun getEffectiveLockDimAmount(): Float {
            val level = configLockDimLevel.coerceIn(0f, 0.60f)
            if (level <= 0.005f) return 0f
            return if (configLockDimInLightMode || isSystemDarkMode()) level else 0f
        }

        private fun refreshDisplayMetrics() {
            cachedDensity = resources.displayMetrics.density
            cachedIsTablet = resources.configuration.smallestScreenWidthDp >= 600
        }

        private fun requestMusicSync(verifyOnly: Boolean = false) {
            try {
                val intent = Intent(MusicListenerService.ACTION_MUSIC_SYNC_REQUEST).apply {
                    setPackage(packageName)
                    putExtra(MusicListenerService.EXTRA_VERIFY_ONLY, verifyOnly)
                }
                sendBroadcast(intent)
            } catch (_: Exception) {}
        }

        // Only register ACTION_TIME_TICK while scheduled wallpapers are enabled (~1,440 fewer idle wakeups/day when OFF).
        private fun updateTimeTickRegistration() {
            val shouldRegister = WallpaperScheduleManager.isEnabled(applicationContext)
            if (shouldRegister && !isTimeReceiverRegistered) {
                try {
                    val timeFilter = android.content.IntentFilter().apply {
                        addAction(android.content.Intent.ACTION_TIME_TICK)
                        addAction(android.content.Intent.ACTION_TIME_CHANGED)
                        addAction(android.content.Intent.ACTION_TIMEZONE_CHANGED)
                    }
                    registerReceiver(timeTickReceiver, timeFilter)
                    isTimeReceiverRegistered = true
                } catch (_: Exception) {}
            } else if (!shouldRegister && isTimeReceiverRegistered) {
                try {
                    unregisterReceiver(timeTickReceiver)
                } catch (_: Exception) {}
                isTimeReceiverRegistered = false
            }
        }

        // Release regenerable HWUI RenderNode caches under memory pressure without touching active wallpaper Bitmaps.
        fun onTrimMemory(level: Int) {
            if (isEngineDestroyed) return
            @Suppress("DEPRECATION")
            val includeVisibleCaches = !isVisible || level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
            val cleanup = Runnable {
                synchronized(renderLock) {
                    if (isEngineDestroyed) return@synchronized
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        chargingRefractNode?.setRenderEffect(null)
                    }
                    chargingRefractNode?.discardDisplayList()
                    chargingRefractNode = null
                    drsWeatherNode?.discardDisplayList()
                    drsWeatherNode = null
                    homeBlurredNode?.discardDisplayList()
                    homeBlurredNode = null

                    if (includeVisibleCaches) {
                        stormSkyCacheNode?.discardDisplayList()
                        stormSkyCacheNode = null
                        stormCacheValid = false
                        ambientWeatherNode?.discardDisplayList()
                        ambientWeatherNode = null
                        ambientCacheFrozen = false
                        ambientCacheType = ""
                        lastCachedWeatherBmp = null
                        activeMusicBlurredNode?.discardDisplayList()
                        activeMusicBlurredNode = null
                        fadingMusicBlurredNode?.discardDisplayList()
                        fadingMusicBlurredNode = null
                        goofyTransitions.release()
                    }
                }
            }
            val handler = renderHandler
            if (handler != null) handler.post(cleanup) else cleanup.run()
        }

        fun onSystemThemeChanged() {
            refreshDisplayMetrics()
            refreshAccentColor()
            chargingSystem.setScreenSize(screenWidth, screenHeight, getCurrentDisplayRotation())
            if (!configHomeDimInLightMode || !configLockDimInLightMode) {
                refreshSystemColors()
            }
            if (isVisible) drawFrame(immediate = true)
        }

        private fun refreshSystemColors() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                notifyColorsChanged()
            }
        }

        private fun refreshAccentColor() {
            cachedAccentColor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                resources.getColor(android.R.color.system_accent1_200, theme)
            } else {
                Color.CYAN
            }
        }

        // ✨ Sensor térmico nativo: activa DRS automáticamente solo mientras el teléfono esté caliente
        private fun isThermalModerate(): Boolean {
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    currentThermalStatus >= android.os.PowerManager.THERMAL_STATUS_MODERATE
        }

        private fun isThermalSevere(): Boolean {
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    currentThermalStatus >= android.os.PowerManager.THERMAL_STATUS_SEVERE
        }

        // 0 = Normal | 1 = Modo Ligero, Ahorro Moderado (<=20%) o Calor Moderado/Severo | 2 = Ahorro Crítico (<=15%) o Calor Crítico
        private fun getPowerSaveTier(): Int {
            if (configBatterySaverEnabled && !isDeviceCharging && currentBatteryPct <= 15) return 2
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                currentThermalStatus >= android.os.PowerManager.THERMAL_STATUS_CRITICAL
            ) return 2
            if (configLightModeEnabled || isThermalModerate()) return 1
            if (configBatterySaverEnabled && !isDeviceCharging && (currentBatteryPct <= 20 || isSystemPowerSave)) return 1
            return 0
        }

        // True solo cuando realmente estamos en ahorro de batería (acorta duraciones de animación)
        private fun isBatterySavingActive(): Boolean {
            if (!configBatterySaverEnabled || isDeviceCharging) return false
            return currentBatteryPct <= 20 || isSystemPowerSave
        }

        // ✨ Verifica y dispara el pulso solo cuando el fondo está visible en pantalla
        private fun checkBatteryAlert() {
            if (isDeviceCharging || currentBatteryPct > 20) {
                lastAlertedThreshold = 100
                return
            }
            if (!configBatterySaverEnabled || !isVisible) return

            if (currentBatteryPct <= 15 && lastAlertedThreshold > 15) {
                if (chargingSystem.triggerBatteryAlert(Color.parseColor("#FF3B30"))) {
                    lastAlertedThreshold = 15
                }
            } else if (currentBatteryPct in 16..20 && lastAlertedThreshold > 20) {
                if (chargingSystem.triggerBatteryAlert(Color.parseColor("#FFCC00"))) {
                    lastAlertedThreshold = 20
                }
            }
        }

        private val RIPPLE_SHADER_AGSL = """
    uniform float2 resolution;
    uniform float2 origin;
    uniform float progress;
    uniform half4 particleColor;
    uniform shader imageShader;
    uniform float density;
    uniform float uDim;

    float hash(float2 p) { return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453); }

    half4 main(float2 fragCoord) {
        half4 imgColor = imageShader.eval(fragCoord);
        float3 dimmedImg = imgColor.rgb * (1.0 - clamp(uDim, 0.0, 0.85));
        if (progress <= 0.001) return half4(0.0, 0.0, 0.0, 1.0);
        if (progress >= 0.999) return half4(dimmedImg, 1.0);

        float dist = distance(fragCoord, origin);
        float maxRadius = length(resolution) * 1.2;
        float currentRadius = maxRadius * progress;
        float band = 155.0; // ✨ Grosor intermedio para que vaya súper fluido
        float diff = dist - currentRadius;

        float reveal = 1.0 - smoothstep(-band * 0.70, band * 0.25, diff);
        float3 finalRgb = dimmedImg * reveal;

        if (diff > -band * 0.75 && diff < band * 0.25) {
            float cellSize = 9.0;
            float2 grid = floor(fragCoord / cellSize);
            float h = hash(grid);

            float threshold = mix(0.96, 0.48, clamp(density, 0.05, 1.0));
            if (h > threshold) {
                float2 jitter = float2(hash(grid + 1.3), hash(grid + 7.1)) - 0.5;
                float2 cellCenter = (grid + 0.5 + jitter * 0.65) * cellSize;
                float pDist = length(fragCoord - cellCenter);
                float pRadius = 1.4 + hash(grid + 3.7) * 1.8;

                float spark = 1.0 - smoothstep(pRadius * 0.3, pRadius, pDist);
                float envelope = smoothstep(-band * 0.75, -band * 0.15, diff) * (1.0 - smoothstep(0.0, band * 0.25, diff));
                float twinkle = 0.65 + 0.35 * sin(progress * 18.0 + h * 25.0);

                float intensity = spark * envelope * twinkle * (1.0 - progress * 0.25);
                float3 sparkRgb = mix(particleColor.rgb, float3(1.0), 0.45);
                finalRgb = clamp(finalRgb + sparkRgb * intensity, 0.0, 1.0);
            }
        }
        return half4(finalRgb, 1.0);
    }
"""

        // ✨ 1B. SHADER LENTE LÍQUIDA (Liquid Glass para encendido de pantalla)
        private val LIQUID_LENS_SHADER_AGSL = """
    uniform float2 resolution;
    uniform float2 origin;
    uniform float progress;
    uniform float intensity;
    uniform float quality;
    uniform half4 accentColor;
    uniform float uDim;
    uniform shader imageShader;

    half4 main(float2 fragCoord) {
        float dimFactor = 1.0 - clamp(uDim, 0.0, 0.85);
        if (progress <= 0.001) return half4(0.0, 0.0, 0.0, 1.0);
        if (progress >= 0.999) {
            half4 settled = imageShader.eval(fragCoord);
            return half4(settled.rgb * dimFactor, 1.0);
        }

        float2 delta = fragCoord - origin;
        float dist = length(delta);
        float2 dir = (dist > 0.001) ? (delta / dist) : float2(0.0, -1.0);
        float angle = (dist > 0.001) ? atan(delta.y, delta.x) : 0.0;

        float minSide = min(resolution.x, resolution.y);
        float inten = clamp(intensity, 0.25, 1.0);
        float band = minSide * mix(0.11, 0.175, inten);

        // Ondulación líquida sutil en el contorno que se alisa al llegar a los bordes
        float wobbleEnv = sin(progress * 3.1415926) * (1.0 - progress * 0.45);
        float wave = sin(angle * 3.0 + progress * 4.2) * 0.55
                   + cos(angle * 5.0 - progress * 3.4) * 0.30
                   + sin(angle * 2.0 + 1.1) * 0.15;
        float organicOffset = wave * (minSide * 0.022) * wobbleEnv * inten;

        float maxRadius = length(resolution * 0.5) + band * 1.15;
        float currentRadius = maxRadius * progress;
        float diff = (dist + organicOffset) - currentRadius;

        // Exterior puro negro AMOLED (0 lecturas de textura)
        if (diff > band * 0.25) {
            return half4(0.0, 0.0, 0.0, 1.0);
        }

        float birthFade = smoothstep(0.0, 0.08, progress);

        // Interior ya revelado y cristalino (1 sola lectura de textura)
        if (diff < -band) {
            half4 clearCol = imageShader.eval(fragCoord);
            return half4(clearCol.rgb * dimFactor * birthFade, 1.0);
        }

        // Franja de cristal líquido (u = 0 borde interno -> 1 borde externo negro)
        float u = clamp((diff + band) / (band * 1.25), 0.0, 1.0);
        float bell = sin(u * 3.1415926);
        float rimCurve = bell * bell;

        float exitDissolve = 1.0 - smoothstep(0.82, 1.0, progress) * 0.65;
        float refractStrength = minSide * mix(0.032, 0.082, inten) * exitDissolve;
        float refractPx = rimCurve * refractStrength;
        float2 baseSample = fragCoord - dir * refractPx;

        float3 rgb;
        if (quality > 0.5) {
            // Tier 0: dispersión prismática RGB sutil en el grosor del cristal
            float chromaPx = refractPx * mix(0.14, 0.24, inten);
            float rCh = imageShader.eval(baseSample - dir * chromaPx).r;
            float gCh = imageShader.eval(baseSample).g;
            float bCh = imageShader.eval(baseSample + dir * chromaPx).b;
            rgb = float3(rCh, gCh, bCh);
        } else {
            // Tier 1 / Tablet / Calor: refracción limpia de 1 sola lectura
            rgb = imageShader.eval(baseSample).rgb;
        }
        rgb *= dimFactor;

        // Reflejos especulares Fresnel + destello prismático fino en el filo del vidrio
        float crestBand = smoothstep(0.34, 0.72, u) * (1.0 - smoothstep(0.78, 0.99, u));
        float innerCaustic = smoothstep(0.04, 0.36, u) * (1.0 - smoothstep(0.40, 0.72, u));

        float d1 = max(0.0, dot(dir, float2(-0.62, -0.78)));
        float spec1 = d1 * d1 * d1 * d1;
        float d2 = max(0.0, dot(dir, float2(0.60, 0.80)));
        float spec2 = d2 * d2 * d2 * d2 * d2;

        //Con esto se cambia la intensidad del color qwq
        float specPeak = spec1 * 0.95 + spec2 * 0.58; 
        float highlightFade = 1.0 - smoothstep(0.84, 1.0, progress);

        // Realce real del color acento Material You (idéntico a Pulso de Cristal para uniformidad)
        float3 rawAccent = float3(accentColor.rgb);
        float luma = dot(rawAccent, float3(0.299, 0.587, 0.114));
        float3 vividAccent = clamp(float3(luma * 0.88) + (rawAccent - float3(luma)) * 2.6, 0.0, 1.0);
        float3 sheenTint = mix(vividAccent, float3(1.0), 0.52);

        float ringAmt = crestBand * (0.58 + 0.42 * specPeak) * mix(0.30, 0.64, inten) * highlightFade;
        float3 ringCol = mix(vividAccent, sheenTint, clamp(specPeak * 0.72, 0.0, 0.85));
        float causticAmt = innerCaustic * (0.24 + 0.28 * spec2) * mix(0.20, 0.46, inten) * highlightFade;
        float3 highlight = ringCol * ringAmt + vividAccent * causticAmt;

        float reveal = 1.0 - smoothstep(0.76, 1.0, u);
        float rimVis = smoothstep(1.0, 0.80, u);
        float3 finalRgb = (rgb * reveal + highlight * rimVis) * birthFade;

        return half4(clamp(finalRgb, 0.0, 1.0), 1.0);
    }
"""

        // ✨ 1C. SHADER AMANECER OLED (Luma Bloom: despierta primero las zonas luminosas desde negro AMOLED)
        private val LUMA_BLOOM_SHADER_AGSL = """
    uniform float2 resolution;
    uniform float progress;
    uniform float quality;
    uniform float uDim;
    uniform shader imageShader;

    half4 main(float2 fragCoord) {
        float dimFactor = 1.0 - clamp(uDim, 0.0, 0.85);
        if (progress <= 0.001) return half4(0.0, 0.0, 0.0, 1.0);
        if (progress >= 0.999) {
            float3 settled = float3(imageShader.eval(fragCoord).rgb);
            return half4(settled * dimFactor, 1.0);
        }

        float3 img = float3(imageShader.eval(fragCoord).rgb);
        float luma = dot(img, float3(0.299, 0.587, 0.114));

        // Curva suave para que incluso fondos oscuros despierten sin quedarse negros al principio
        float boostedLuma = mix(luma, sqrt(max(luma, 0.0)), 0.55);

        // Leve sesgo radial desde el centro para dar respiración orgánica a zonas planas
        float2 uv = fragCoord / max(resolution, float2(1.0));
        float radial = 1.0 - clamp(length(uv - float2(0.5)) * 1.35, 0.0, 1.0);
        float revealKey = boostedLuma * 0.86 + radial * 0.14;

        float band = 0.36;
        float edgeLow = mix(1.02, -band, progress);
        float reveal = smoothstep(edgeLow, edgeLow + band, revealKey);
        float birthFade = smoothstep(0.0, 0.05, progress);

        float3 outRgb = img * reveal;

        // Halo OLED sutil sobre las luces altas mientras emergen (muere a 0 antes de asentarse)
        float bloomEnv = sin(progress * 3.1415926) * (1.0 - smoothstep(0.68, 0.98, progress));
        if (bloomEnv > 0.004) {
            float crest = reveal * (1.0 - reveal) * 4.0;
            if (quality > 0.5) {
                float r = min(resolution.x, resolution.y) * 0.011 * (1.0 - progress * 0.65);
                float2 maxC = resolution - float2(1.0);
                float3 s1 = float3(imageShader.eval(clamp(fragCoord + float2( r,  r), float2(0.0), maxC)).rgb);
                float3 s2 = float3(imageShader.eval(clamp(fragCoord + float2(-r,  r), float2(0.0), maxC)).rgb);
                float3 s3 = float3(imageShader.eval(clamp(fragCoord + float2( r, -r), float2(0.0), maxC)).rgb);
                float3 s4 = float3(imageShader.eval(clamp(fragCoord + float2(-r, -r), float2(0.0), maxC)).rgb);

                float3 blurCol = (s1 + s2 + s3 + s4) * 0.25;
                float blurLuma = dot(blurCol, float3(0.299, 0.587, 0.114));
                float hiMask = smoothstep(0.32, 0.88, blurLuma);
                float haloReveal = smoothstep(edgeLow - 0.16, edgeLow + band, blurLuma * 0.88 + radial * 0.12);

                outRgb += blurCol * (hiMask * haloReveal * 0.42 + crest * 0.16) * bloomEnv;
            } else {
                outRgb += img * (crest * 0.22 * bloomEnv);
            }
        }

        outRgb = clamp(outRgb * dimFactor * birthFade, 0.0, 1.0);
        return half4(outRgb, 1.0);
    }
"""

        // ✨ 1D. SHADER CRISTAL ESTRIADO (Fluted Glass: columnas de vidrio acanalado con acento Material You)
        private val FLUTED_GLASS_SHADER_AGSL = """
    uniform float2 resolution;
    uniform float progress;
    uniform float intensity;
    uniform float quality;
    uniform half4 accentColor;
    uniform float uDim;
    uniform shader imageShader;

    half4 main(float2 fragCoord) {
        float dimFactor = 1.0 - clamp(uDim, 0.0, 0.85);
        if (progress <= 0.001) return half4(0.0, 0.0, 0.0, 1.0);
        if (progress >= 0.999) {
            float3 settled = float3(imageShader.eval(fragCoord).rgb);
            return half4(settled * dimFactor, 1.0);
        }

        float minSide = min(resolution.x, resolution.y);
        float inten = clamp(intensity, 0.25, 1.0);
        float fluteWidth = max(minSide / 18.0, 12.0);

        // Apertura suave desde las columnas centrales hacia los costados (0 absoluto en progress = 0)
        float normX = fragCoord.x / max(resolution.x, 1.0);
        float centerBias = 1.0 - abs(normX - 0.5) * 2.0;
        float localP = clamp(progress * 1.18 - (1.0 - centerBias) * 0.18, 0.0, 1.0);
        float lightReveal = smoothstep(0.0, 0.54, localP);
        if (lightReveal <= 0.001) return half4(0.0, 0.0, 0.0, 1.0);

        // Aplanamiento progresivo del cristal hasta 0 exacto
        float g = 1.0 - smoothstep(0.04, 0.98, progress);
        float glassAmt = g * sqrt(max(g, 0.0));

        // Deslizamiento lateral sutil de las estrías mientras se disuelven
        float slidePx = glassAmt * fluteWidth * 0.72;
        float u = fract((fragCoord.x + slidePx) / fluteWidth);
        float x = u * 2.0 - 1.0; // [-1, 1] dentro de cada estría cilíndrica

        // Perfil cilíndrico suave que dobla la imagen dentro de cada columna
        float refractPx = fluteWidth * mix(0.42, 0.92, inten) * glassAmt;
        float bendX = x * (1.0 - 0.18 * x * x) * refractPx;

        float2 maxCoord = resolution - float2(1.0);
        float2 basePos = clamp(float2(fragCoord.x - bendX, fragCoord.y), float2(0.0), maxCoord);

        float3 rgb;
        if (quality > 0.5 && glassAmt > 0.02) {
            // Tier 0: dispersión prismática horizontal + micro-esmerilado vertical (4 lecturas máx.)
            float chromaPx = refractPx * mix(0.10, 0.18, inten);
            float frostY = fluteWidth * mix(0.07, 0.15, inten) * glassAmt;

            float2 rPos = clamp(basePos + float2(-chromaPx, -frostY), float2(0.0), maxCoord);
            float2 bPos = clamp(basePos + float2( chromaPx,  frostY), float2(0.0), maxCoord);
            float2 fPos = clamp(basePos + float2(0.0, -frostY * 1.25), float2(0.0), maxCoord);

            float3 coreCol = float3(
                imageShader.eval(rPos).r,
                imageShader.eval(basePos).g,
                imageShader.eval(bPos).b
            );
            float3 frostCol = float3(imageShader.eval(fPos).rgb);
            rgb = mix(coreCol, frostCol, 0.28 * glassAmt);
        } else {
            // Tier 1 / Tablet / Calor: refracción limpia de 1 sola lectura
            rgb = float3(imageShader.eval(basePos).rgb);
        }

        rgb *= dimFactor;

        // Sombra fina en el surco entre estrías + brillos especulares Fresnel con color Material You
        float grooveShade = smoothstep(0.84, 1.0, abs(x)) * 0.22 * glassAmt;
        rgb *= (1.0 - grooveShade);

        float dSpec = (x + 0.52) / 0.26;
        float spec = exp(-dSpec * dSpec);
        float dRim = (x - 0.78) / 0.17;
        float rim = exp(-dRim * dRim) * 0.45;

        float3 rawAccent = float3(accentColor.rgb);
        float accLuma = dot(rawAccent, float3(0.299, 0.587, 0.114));
        float3 vividAccent = clamp(float3(accLuma * 0.88) + (rawAccent - float3(accLuma)) * 2.5, 0.0, 1.0);
        float3 sheenTint = mix(vividAccent, float3(1.0), 0.56);

        float sheenStrength = (spec * 0.82 + rim * 0.55) * mix(0.18, 0.44, inten) * glassAmt;
        float3 sheenCol = mix(vividAccent, sheenTint, clamp(spec * 0.78, 0.0, 0.88));

        float3 finalRgb = clamp((rgb + sheenCol * sheenStrength) * lightReveal, 0.0, 1.0);
        return half4(finalRgb, 1.0);
    }
"""

        // ✨ 2. SHADER DE BARRIDO IZQUIERDA -> DERECHA (Para el desbloqueo)
        private val UNLOCK_SWEEP_SHADER = """
    uniform float2 resolution;
    uniform float progress;
    uniform half4 particleColor;
    uniform shader imageShader;
    uniform float density;

    float hash(float2 p) { return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453); }

    half4 main(float2 fragCoord) {
        if (progress <= 0.001) return half4(0.0);
        half4 homeColor = imageShader.eval(fragCoord);
        if (progress >= 0.999) return homeColor;

        // ✨ Barrido totalmente limpio y recto de izquierda a derecha
        float waveX = mix(-140.0, resolution.x + 140.0, progress);
        float dist = fragCoord.x - waveX;

        // Transición más ancha y suave entre el fondo de bloqueo y el de inicio
        float reveal = 1.0 - smoothstep(-130.0, 40.0, dist);
        float sparkleAlpha = 0.0;
        float3 sparkRgb = float3(0.0);

        if (dist > -140.0 && dist < 45.0) {
            float cellSize = 9.0;
            float2 grid = floor(fragCoord / cellSize);
            float h = hash(grid);

            float threshold = mix(0.96, 0.48, clamp(density, 0.05, 1.0));
            if (h > threshold) {
                float2 jitter = float2(hash(grid + 2.1), hash(grid + 5.4)) - 0.5;
                float2 cellCenter = (grid + 0.5 + jitter * 0.65) * cellSize;
                float pDist = length(fragCoord - cellCenter);
                float pRadius = 1.4 + hash(grid + 8.2) * 1.8;

                float spark = 1.0 - smoothstep(pRadius * 0.3, pRadius, pDist);
                float envelope = smoothstep(-140.0, -35.0, dist) * (1.0 - smoothstep(-10.0, 45.0, dist));
                float twinkle = 0.70 + 0.30 * sin(progress * 14.0 + h * 25.0);

                sparkleAlpha = spark * envelope * twinkle * (1.0 - progress * 0.20);
                sparkRgb = mix(particleColor.rgb, float3(1.0), 0.50) * sparkleAlpha;
            }
        }

        float outAlpha = clamp(reveal + sparkleAlpha, 0.0, 1.0);
        float3 outRgb = clamp(homeColor.rgb * reveal + sparkRgb, 0.0, outAlpha);
        return half4(outRgb, outAlpha);
    }
"""

        // ✨ 2B. SHADER OLA DE CRISTAL (Impacto líquido con ondas concéntricas desde la zona de la huella)
        private val UNLOCK_LIQUID_WAVE_SHADER = """
    uniform float2 resolution;
    uniform float progress;
    uniform float intensity;
    uniform float quality;
    uniform half4 accentColor;
    uniform shader imageShader;

    half4 main(float2 fragCoord) {
        if (progress <= 0.001) return half4(0.0);
        if (progress >= 0.999) return imageShader.eval(fragCoord);

        float minSide = min(resolution.x, resolution.y);
        float inten = clamp(intensity, 0.25, 1.0);

        // Origen táctil en la zona baja central (donde descansa el pulgar / lector de huella)
        float originY = (resolution.y >= resolution.x) ? (resolution.y * 0.78) : (resolution.y * 0.72);
        float2 origin = float2(resolution.x * 0.5, originY);

        float2 delta = fragCoord - origin;
        float dist = length(delta);
        float2 dir = (dist > 0.001) ? (delta / dist) : float2(0.0, -1.0);
        float angle = (dist > 0.001) ? atan(delta.y, delta.x) : 0.0;

        float birthFade = smoothstep(0.0, 0.06, progress);
        float settle = 1.0 - smoothstep(0.72, 1.0, progress);

        // Micro-tensión superficial sutil para que se sienta líquido sin perder forma concéntrica
        float microWobble = (sin(angle * 3.0 + progress * 4.5) * 0.60
                           + cos(angle * 5.0 - progress * 3.5) * 0.40)
                          * (minSide * 0.0075 * inten * settle);

        float maxDist = length(float2(resolution.x * 0.5, max(originY, resolution.y - originY)));
        float leadRadius = (maxDist * 1.28 + minSide * 0.08) * progress;
        float diff = (dist + microWobble) - leadRadius;

        float shadowWidth = minSide * mix(0.036, 0.060, inten);

        // Por fuera de la onda principal y su sombra: transparente puro (0 lecturas de textura)
        if (diff > shadowWidth) {
            return half4(0.0);
        }

        float wavelength = minSide * mix(0.135, 0.185, inten);
        float decayLen = minSide * mix(0.155, 0.235, inten);
        float maxTrain = decayLen * 3.8;
        float behind = max(0.0, -diff);

        // Zona central ya calmada tras pasar las ondas secundarias (1 sola lectura limpia)
        if (behind > maxTrain && birthFade >= 0.999) {
            return imageShader.eval(fragCoord);
        }

        float leadEdge = minSide * 0.022;
        float reveal = (1.0 - smoothstep(-leadEdge, leadEdge * 0.25, diff)) * birthFade;

        // Sombra de contacto sutil por delante del frente líquido sobre el fondo de bloqueo
        float sT = clamp(diff / max(shadowWidth, 1.0), 0.0, 1.0);
        float shadowA = (1.0 - sT) * (1.0 - sT) * mix(0.20, 0.38, inten) * birthFade * settle;

        // Tren de ondas concéntricas: cresta líder + 2-3 anillos secundarios amortiguados
        float k = 6.2831853 / max(wavelength, 1.0);
        float decay = exp(-behind / max(decayLen, 1.0));
        float trainMask = 1.0 - smoothstep(decayLen * 2.5, maxTrain, behind);
        float frontEnv = smoothstep(0.0, wavelength * 0.10, behind);

        // Pendiente radial real (dh/dr) para refracción física y brillos en cada anillo
        float slope = cos(behind * k) * decay * trainMask * frontEnv;

        float3 rgb = float3(0.0);
        if (reveal > 0.001) {
            float refractPx = slope * minSide * mix(0.028, 0.072, inten) * settle;
            float2 samplePos = clamp(
                fragCoord - dir * refractPx,
                float2(0.0),
                resolution - float2(1.0)
            );

            if (quality > 0.5 && abs(refractPx) > 0.4) {
                // Tier 0: refracción + dispersión prismática RGB proporcional a la inclinación
                float chromaPx = refractPx * mix(0.14, 0.25, inten);
                float2 rPos = clamp(samplePos - dir * chromaPx, float2(0.0), resolution - float2(1.0));
                float2 bPos = clamp(samplePos + dir * chromaPx, float2(0.0), resolution - float2(1.0));
                rgb = float3(
                    imageShader.eval(rPos).r,
                    imageShader.eval(samplePos).g,
                    imageShader.eval(bPos).b
                );
            } else {
                // Tier 1 / Tablet / Calor: refracción limpia de 1 sola lectura
                rgb = imageShader.eval(samplePos).rgb;
            }
        }

        // Iluminación especular 3D sobre la normal curva de las ondas (0 en vidrio plano)
        float tilt = slope * mix(0.48, 1.05, inten) * settle;
        float3 N = normalize(float3(-dir.x * tilt, -dir.y * tilt, 1.0));

        // Vectores mitad pre-normalizados (luz clave arriba-izq + contrabrillo abajo-der)
        float3 H1 = float3(-0.332, -0.453, 0.827);
        float3 H2 = float3(0.295, 0.361, 0.885);

        float specKey = smoothstep(0.875, 0.992, dot(N, H1));
        float specFill = smoothstep(0.915, 0.995, dot(N, H2));

        // Filo Fresnel delicado en el menisco delantero para dar grosor de vidrio
        float leadU = clamp(behind / (wavelength * 0.42), 0.0, 1.0);
        float leadRim = smoothstep(0.0, 0.22, leadU) * (1.0 - smoothstep(0.32, 1.0, leadU));
        float rimDir = 0.35 + 0.65 * max(0.0, dot(dir, float2(-0.55, -0.83)));

        float3 rimTint = mix(float3(1.0), accentColor.rgb, 0.30);
        float3 prismSheen = float3(
            0.5 + 0.5 * sin(angle * 2.0 + behind * 0.025 + 0.3),
            0.5 + 0.5 * sin(angle * 2.0 + behind * 0.025 + 2.4),
            0.5 + 0.5 * sin(angle * 2.0 + behind * 0.025 + 4.5)
        );

        float specAmt = (specKey * 0.78 + specFill * 0.44) * mix(0.45, 0.90, inten) * settle;
        float lipAmt = leadRim * rimDir * mix(0.22, 0.48, inten) * settle * birthFade;

        float3 hlCol = mix(float3(1.0), rimTint, 0.35) * specAmt
                     + mix(rimTint, prismSheen, 0.26 * inten) * lipAmt;
        float hlA = clamp(max(hlCol.r, max(hlCol.g, hlCol.b)), 0.0, 0.88);

        // Composición premultiplicada (sombra -> fondo refractado -> destellos de cristal)
        float baseA = clamp(reveal + shadowA * (1.0 - reveal), 0.0, 1.0);
        float3 baseRgb = rgb * reveal;
        float outA = clamp(baseA + hlA * (1.0 - baseA), 0.0, 1.0);
        float3 outRgb = clamp(baseRgb * (1.0 - hlA * 0.25) + hlCol, 0.0, outA);

        return half4(outRgb, outA);
    }
"""

        // ✨ 2C. SHADER PULSO DE CRISTAL (Onda redondeada sedosa desde el sensor de huella con acento Material You)
        private val UNLOCK_LIQUID_PULSE_SHADER = """
    uniform float2 resolution;
    uniform float progress;
    uniform float intensity;
    uniform float quality;
    uniform half4 accentColor;
    uniform shader imageShader;

    half4 main(float2 fragCoord) {
        if (progress <= 0.001) return half4(0.0);
        if (progress >= 0.999) return imageShader.eval(fragCoord);

        float minSide = min(resolution.x, resolution.y);
        float inten = clamp(intensity, 0.25, 1.0);

        // Origen redondeado en la zona del sensor de huella
        float originY = (resolution.y >= resolution.x) ? (resolution.y * 0.78) : (resolution.y * 0.72);
        float2 origin = float2(resolution.x * 0.5, originY);

        float2 delta = fragCoord - origin;
        float dist = length(delta);
        float2 dir = (dist > 0.001) ? (delta / dist) : float2(0.0, -1.0);

        float fullBand = minSide * mix(0.28, 0.42, inten);
        // Blossom smoothly from a focused bead at the fingerprint zone instead of popping in wide
        float growth = smoothstep(0.0, 0.30, progress);
        float band = fullBand * mix(0.36, 1.0, growth);

        float maxDist = length(float2(resolution.x * 0.5, max(originY, resolution.y - originY)));
        float radius = mix(0.0, maxDist + fullBand * 0.82, progress);

        float x = (dist - radius) / max(band, 1.0);
        float absX = abs(x);

        // Gentle S-curve birth and long weightless exit tail (no mid-screen jolt or end snap-back)
        float entryFade = smoothstep(0.0, 0.16, progress);
        float exitFade = 1.0 - smoothstep(0.58, 1.0, progress);
        float waveVis = entryFade * exitFade;

        if (x > 1.85) return half4(0.0);
        if (x < -1.85 && entryFade >= 0.999) return imageShader.eval(fragCoord);

        float reveal = (1.0 - smoothstep(-0.68, 0.68, x)) * smoothstep(0.0, 0.12, progress);

        float window = 1.0 - smoothstep(1.20, 1.80, absX);
        // Feathered, C-infinity smooth glass profiles (no sharp strobing ring)
        float swell = exp(-x * x * 1.65) * window;
        float aura = exp(-x * x * 1.15) * window;
        float sheen = exp(-x * x * 3.10) * window;

        float3 rgb = float3(0.0);
        if (reveal > 0.001) {
            float centerDamp = smoothstep(0.0, fullBand * 0.32, dist);
            float refractPx = swell * minSide * mix(0.022, 0.052, inten) * waveVis * centerDamp;
            float2 maxCoord = resolution - float2(1.0);
            float2 basePos = clamp(
                fragCoord - dir * refractPx,
                float2(0.0),
                maxCoord
            );

            if (quality > 0.5 && swell > 0.02) {
                // Tight, ghost-free optical softening + subtle refined chromatic prism
                float frostPx = swell * minSide * mix(0.0018, 0.0038, inten) * waveVis;
                float chromaPx = swell * minSide * mix(0.0028, 0.0072, inten) * waveVis * centerDamp;
                float2 tang = float2(-dir.y, dir.x);

                float2 rPos = clamp(basePos - dir * chromaPx, float2(0.0), maxCoord);
                float2 bPos = clamp(basePos + dir * chromaPx, float2(0.0), maxCoord);

                float3 coreCol = float3(
                    imageShader.eval(rPos).r,
                    imageShader.eval(basePos).g,
                    imageShader.eval(bPos).b
                );

                // Soft radial/tangential weighted filter avoids 4-corner box ghosting on sharp edges
                float3 softCol = coreCol * 0.40
                               + float3(imageShader.eval(clamp(basePos + dir * frostPx, float2(0.0), maxCoord)).rgb) * 0.15
                               + float3(imageShader.eval(clamp(basePos - dir * frostPx, float2(0.0), maxCoord)).rgb) * 0.15
                               + float3(imageShader.eval(clamp(basePos + tang * frostPx, float2(0.0), maxCoord)).rgb) * 0.15
                               + float3(imageShader.eval(clamp(basePos - tang * frostPx, float2(0.0), maxCoord)).rgb) * 0.15;

                rgb = mix(coreCol, softCol, 0.55 * swell);
            } else {
                rgb = float3(imageShader.eval(basePos).rgb);
            }
        }

        float3 rawAccent = float3(accentColor.rgb);
        float luma = dot(rawAccent, float3(0.299, 0.587, 0.114));
        float3 vividAccent = clamp(float3(luma * 0.88) + (rawAccent - float3(luma)) * 2.6, 0.0, 1.0);
        float3 sheenTint = mix(vividAccent, float3(1.0), 0.56);

        float arcLight = 0.78 + 0.22 * (0.5 + 0.5 * dot(dir, float2(-0.22, -0.975)));

        // Creamy, feathered luminous glass veil (no harsh laser-thin white crest)
        float auraA = aura * mix(0.22, 0.44, inten) * waveVis;
        float sheenA = sheen * arcLight * mix(0.18, 0.40, inten) * waveVis;
        float hotArc = sheen * sheen * arcLight * mix(0.08, 0.22, inten) * waveVis;
        float glowA = clamp(auraA + sheenA + hotArc * 0.45, 0.0, 0.78);

        float sheenMix = clamp((sheenA + hotArc) / max(glowA, 0.001), 0.0, 1.0);
        float3 glowCol = mix(vividAccent, sheenTint, sheenMix) + float3(1.0) * (hotArc * 0.35);
        glowCol = clamp(glowCol, 0.0, 1.0);

        float baseA = reveal;
        float3 baseRgb = rgb * (1.0 - aura * 0.07 * waveVis) * reveal;
        float outA = clamp(baseA + glowA * (1.0 - baseA), 0.0, 1.0);
        float3 outRgb = baseRgb * (1.0 - glowA * 0.24) + glowCol * glowA;
        outRgb = clamp(outRgb, 0.0, outA);

        return half4(outRgb, outA);
    }
"""

        // ✨ 1. SHADER SOLEADO: Adaptado a Vertical y Horizontal
        private val WEATHER_SUNNY_AGSL = """
            uniform float2 uResolution;
            uniform float uProgress;
            uniform float uAlpha;
            uniform float uParallax;

            float flareRing(float2 p, float2 center, float radius, float thick) {
                float d = length(p - center);
                return smoothstep(thick, 0.0, abs(d - radius));
            }

            float flareDisc(float2 p, float2 center, float radius, float soft) {
                float d = length(p - center);
                return smoothstep(radius, radius * (1.0 - soft), d);
            }

            half4 main(float2 fragCoord) {
                float refDim = max(uResolution.x, uResolution.y);
                float wNorm = uResolution.x / max(refDim, 1.0);
                float hNorm = uResolution.y / max(refDim, 1.0);

                float2 uv = fragCoord / uResolution;
                uv.x -= uParallax * 1.25;
                float2 p = float2(uv.x * wNorm, uv.y * hNorm);

                float2 sunPos = float2(0.14 * wNorm, mix(0.10, 0.21, uProgress) * hNorm);
                float2 pivot = float2(0.48 * wNorm, 0.26 * hNorm);
                float2 axis = pivot - sunPos;

                float3 col = float3(0.0);

                float sunDist = length(p - sunPos);
                float sunCore = smoothstep(0.068, 0.0, sunDist) * 0.62;
                float sunGlow = exp(-sunDist * 4.8) * 0.42 + exp(-sunDist * 1.8) * 0.18;
                col += float3(1.0, 0.96, 0.84) * sunCore;
                col += float3(1.0, 0.86, 0.54) * sunGlow;

                float2 dir = (p - sunPos) / max(sunDist, 0.001);
                float rays = sin(dir.x * 16.0 + dir.y * 12.0 + uProgress * 0.4) * 0.5 + 0.5;
                float rayMask = exp(-sunDist * 3.0) * smoothstep(0.02, 0.13, sunDist);
                col += float3(1.0, 0.89, 0.60) * rays * rayMask * 0.18;

                float2 f1 = sunPos + axis * 1.15;
                float2 f2 = sunPos + axis * 1.55;
                float2 f3 = sunPos + axis * 1.98;
                float2 f4 = sunPos + axis * 2.38;

                float3 warmYellow = float3(1.0, 0.90, 0.56);
                float3 softGold   = float3(1.0, 0.84, 0.46);

                col += warmYellow * flareDisc(p, f1, 0.048, 0.55) * 0.22;
                col += softGold   * flareDisc(p, f2, 0.034, 0.60) * 0.20;

                float ring1 = flareRing(p, f3, 0.076, 0.018) * 0.28;
                float inner1 = flareDisc(p, f3, 0.072, 0.55) * 0.14;
                col += warmYellow * (ring1 + inner1);

                float ring2 = flareRing(p, f4, 0.045, 0.015) * 0.22;
                float glow2 = flareDisc(p, f4, 0.095, 0.85) * 0.14;
                col += softGold * (ring2 + glow2);

                col = clamp(col, 0.0, 1.0);
                float a = clamp(max(col.r, max(col.g, col.b)) * uAlpha, 0.0, 1.0);
                return half4(col * uAlpha, a);
            }
        """

        // ✨ 2. SHADER NEBLINA: Adaptado a Vertical y Horizontal
        private val WEATHER_FOG_AGSL = """
            uniform float2 uResolution;
            uniform float uProgress;
            uniform float uAlpha;
            uniform float uParallax;

            float hash21(float2 p) {
                p = fract(p * float2(123.34, 456.21));
                p += dot(p, p + 45.32);
                return fract(p.x * p.y);
            }

            float noise(float2 p) {
                float2 i = floor(p);
                float2 f = fract(p);
                float2 u = f * f * (3.0 - 2.0 * f);
                float a = hash21(i);
                float b = hash21(i + float2(1.0, 0.0));
                float c = hash21(i + float2(0.0, 1.0));
                float d = hash21(i + float2(1.0, 1.0));
                return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
            }

            float fbm(float2 p) {
                float v = 0.0;
                float amp = 0.5;
                for (int i = 0; i < 4; i++) {
                    v += amp * noise(p);
                    p *= 2.02;
                    amp *= 0.5;
                }
                return v;
            }

            half4 main(float2 fragCoord) {
                float2 uv = fragCoord / uResolution;
                uv.x -= uParallax * 1.25;
                float aspect = uResolution.x / max(uResolution.y, 1.0);
                float xScale = max(1.0, aspect * 1.45);
                float2 p = float2(uv.x * xScale, uv.y * 1.55);

                float shift = uProgress * 0.45;
                float nLeft  = fbm(p * 2.6 + float2(-shift, 0.12));
                float nRight = fbm(p * 3.0 + float2(shift, 0.48) + 7.4);

                float reach = mix(0.48, 1.35, uProgress);
                float maskL = smoothstep(reach, 0.0, uv.x);
                float maskR = smoothstep(1.0 - reach, 1.0, uv.x);

                float cloudL = smoothstep(0.20, 0.66, nLeft) * maskL;
                float cloudR = smoothstep(0.20, 0.66, nRight) * maskR;

                float vertFade = smoothstep(1.02, 0.08, uv.y) * 0.65 + 0.35;
                float fogDensity = clamp((cloudL * 0.90 + cloudR * 0.85) * vertFade, 0.0, 0.88);

                float3 fogColor = mix(float3(0.76, 0.81, 0.86), float3(0.95, 0.97, 0.99), fogDensity);
                float finalA = fogDensity * uAlpha;
                return half4(fogColor * finalA, finalA);
            }
        """

        // ✨ 3. SHADER LLUVIA: Optimizado para GPUs móviles (menos trigonometría + descarte circular rápido)
        private val WEATHER_RAIN_AGSL = """
            uniform float2 uResolution;
            uniform float uProgress;
            uniform float uAlpha;
            uniform shader uBackground;
            uniform float uDim;
            uniform float uParallax;

            float hash21(float2 p) {
                p = fract(p * float2(234.56, 789.12));
                p += dot(p, p + 34.56);
                return fract(p.x * p.y);
            }

            float4 glassDropLayer(
                float2 uv,
                float wNorm,
                float hNorm,
                float density,
                float travel,
                float seed,
                float spawnThreshold,
                float wobbleAmp,
                float organicAmp
            ) {
                float2 p = float2(uv.x * wNorm, uv.y * hNorm - travel);
                float2 grid = p * float2(density, density * 0.92);
                float2 id = floor(grid);
                float2 f = fract(grid);

                float rnd = hash21(id + seed);
                if (rnd < spawnThreshold) return float4(0.0);

                float slideWiggle = (wobbleAmp > 0.0) ? sin(travel * 16.0 + rnd * 24.0) * wobbleAmp : 0.0;
                float2 center = float2(
                    0.30 + 0.40 * fract(rnd * 17.3) + slideWiggle,
                    0.28 + 0.44 * fract(rnd * 31.7)
                );

                float2 d = f - center;
                if (dot(d, d) > 0.088) return float4(0.0);

                float size = mix(0.62, 1.0, fract(rnd * 53.1));
                float radius = 0.185 * size;

                float sag = 1.0 - clamp(d.y * 1.15, -0.28, 0.22);
                float2 shape = float2(d.x * sag, d.y * 0.90);

                float organicRadius = radius;
                if (organicAmp > 0.0) {
                    float organic = sin(shape.x * 22.0 + rnd * 37.0) * cos(shape.y * 22.0 + rnd * 19.0) * organicAmp;
                    organicRadius = radius * (1.0 + organic);
                }

                float r = length(shape);
                float mask = 1.0 - smoothstep(organicRadius * 0.84, organicRadius, r);

                float shadow = 0.0;
                if (mask < 0.99) {
                    float2 shadowShape = float2((d.x - 0.014) * sag, (d.y - 0.028) * 0.90);
                    float sr = length(shadowShape);
                    shadow = (1.0 - smoothstep(organicRadius * 0.78, organicRadius * 1.16, sr)) * (1.0 - mask);
                }

                float2 normal = (shape / max(organicRadius, 0.001)) * mask;
                return float4(normal.x, normal.y, mask, shadow);
            }

            half4 main(float2 fragCoord) {
                float2 uv = fragCoord / uResolution;
                float refDim = max(uResolution.x, uResolution.y);
                float wNorm = uResolution.x / max(refDim, 1.0);
                float hNorm = uResolution.y / max(refDim, 1.0);
                float pxScale = min(uResolution.x, uResolution.y);

                float4 lMicro1 = glassDropLayer(uv + float2(0.09 - uParallax * 1.05, 0.17), wNorm, hNorm, 76.0, 0.0,              1.3, 0.44, 0.0,   0.0);
                float4 lMicro2 = glassDropLayer(uv + float2(0.41 - uParallax * 1.20, 0.63), wNorm, hNorm, 46.0, uProgress * 0.04, 3.7, 0.56, 0.01,  0.0);
                float4 lMid    = glassDropLayer(uv + float2(0.73 - uParallax * 1.40, 0.29), wNorm, hNorm, 28.0, uProgress * 0.24, 6.1, 0.64, 0.035, 0.11);
                float4 lHero   = glassDropLayer(uv + float2(-uParallax * 1.65,       0.0),  wNorm, hNorm, 17.5, uProgress * 0.48, 9.5, 0.72, 0.055, 0.12);

                float2 n = lMicro1.xy;
                float mask = lMicro1.z;
                float shadow = lMicro1.w * 0.35;
                float refractPower = pxScale * 0.016;
                float dropScale = 0.35;

                if (lMicro2.z > 0.005) {
                    n = mix(n, lMicro2.xy, lMicro2.z);
                    refractPower = mix(refractPower, pxScale * 0.032, lMicro2.z);
                    dropScale = mix(dropScale, 0.58, lMicro2.z);
                    mask = max(mask, lMicro2.z);
                }
                shadow = max(shadow, lMicro2.w * 0.55);

                if (lMid.z > 0.005) {
                    n = mix(n, lMid.xy, lMid.z);
                    refractPower = mix(refractPower, pxScale * 0.060, lMid.z);
                    dropScale = mix(dropScale, 0.82, lMid.z);
                    mask = max(mask, lMid.z);
                }
                shadow = max(shadow, lMid.w * 0.80);

                if (lHero.z > 0.005) {
                    n = mix(n, lHero.xy, lHero.z);
                    refractPower = mix(refractPower, pxScale * 0.095, lHero.z);
                    dropScale = mix(dropScale, 1.0, lHero.z);
                    mask = max(mask, lHero.z);
                }
                shadow = max(shadow, lHero.w);

                if (mask < 0.005 && shadow < 0.005) {
                    return half4(0.0);
                }

                float nLen = min(length(n), 1.0);

                float2 samplePos = clamp(fragCoord - n * refractPower, float2(0.0), uResolution - float2(1.0));
                float3 bgCol = uBackground.eval(samplePos).rgb;
                bgCol = clamp((bgCol - 0.5) * 1.22 + 0.5, 0.0, 1.0);
                bgCol *= (1.0 - uDim);

                float rimBand = smoothstep(0.66, 0.96, nLen);
                float topBias = clamp(0.68 - n.y * 0.45, 0.25, 1.0);
                float darkRim = rimBand * topBias * mix(0.45, 0.78, dropScale);

                float causticDir = max(0.0, dot(n, float2(0.18, 0.96)));
                float caustic = causticDir * causticDir * smoothstep(0.98, 0.70, nLen);

                float spec1 = max(0.0, 1.0 - length(n - float2(-0.32, -0.38)) * 3.8);
                spec1 = spec1 * spec1 * spec1;

                float spec2 = max(0.0, 1.0 - length(n - float2(0.28, 0.52)) * 4.5);
                spec2 = spec2 * spec2;

                float outerGlint = smoothstep(0.84, 0.96, nLen) * max(0.0, dot(n, float2(-0.5, -0.8))) * 0.25;

                float3 dropCol = bgCol * (1.0 - darkRim);
                dropCol += (bgCol * 0.45 + float3(0.55, 0.60, 0.65)) * caustic * mix(0.35, 0.68, dropScale);
                dropCol += float3(1.0, 1.0, 1.0) * (spec1 * 0.92 + spec2 * 0.45 + outerGlint);
                dropCol = clamp(dropCol, 0.0, 1.0);

                float shadowAlpha = shadow * 0.34 * (1.0 - mask);
                float finalA = clamp(mask + shadowAlpha, 0.0, 1.0) * uAlpha;
                float3 finalRgb = dropCol * (mask * uAlpha);
                return half4(finalRgb, finalA);
            }
        """

        // ✨ 4. SHADER CIELO DE TORMENTA: Adaptado a Vertical y Horizontal
        private val WEATHER_STORM_SKY_AGSL = """
            uniform float2 uResolution;
            uniform float uProgress;
            uniform float uAlpha;

            float hash11(float p) {
                p = fract(p * 0.1031);
                p *= p + 33.33;
                p *= p + p;
                return fract(p);
            }

            float jaggedNoise(float x) {
                float i = floor(x);
                float f = fract(x);
                return mix(hash11(i), hash11(i + 1.0), f) * 2.0 - 1.0;
            }

            float boltPath(float t, float seed, float amp) {
                float n = jaggedNoise(t * 5.0 + seed) * 0.044
                        + jaggedNoise(t * 11.5 + seed * 1.7) * 0.020
                        + jaggedNoise(t * 24.0 + seed * 2.9) * 0.010;
                float env = smoothstep(0.0, 0.10, t) * (1.0 - smoothstep(0.90, 1.0, t) * 0.35);
                return n * env * amp;
            }

            float2 evalBoltSegment(
                float2 p,
                float2 a,
                float2 b,
                float progress,
                float seed,
                float widthScale,
                float jaggedAmp
            ) {
                if (progress <= 0.001) return float2(0.0);
                float2 ab = b - a;
                float lenAB = max(length(ab), 0.001);
                float2 dir = ab / lenAB;
                float2 perp = float2(-dir.y, dir.x);

                float2 pa = p - a;
                float t = dot(pa, dir) / lenAB;
                if (t < -0.03 || t > progress + 0.04) return float2(0.0);

                float s = dot(pa, perp);
                if (abs(s) > 0.16) return float2(0.0);

                float tClamped = clamp(t, 0.0, 1.0);
                float d = abs(s - boltPath(tClamped, seed, jaggedAmp));

                float startMask = smoothstep(-0.02, 0.01, t);
                float tipMask = smoothstep(progress + 0.03, progress - 0.015, t);
                float edgeFade = smoothstep(0.16, 0.06, abs(s));
                float segMask = startMask * tipMask * edgeFade;

                float taper = mix(1.0, 0.45, tClamped) * widthScale;
                float cW = 0.0024 * taper;
                float core = cW / (d + cW);
                core = core * core * core;

                float gW1 = 0.014 * taper;
                float g1 = gW1 / (d + gW1);
                float gW2 = 0.048 * taper;
                float g2 = gW2 / (d + gW2);
                float glow = g1 * g1 * 0.72 + g2 * g2 * 0.28;

                return float2(core, glow) * segMask;
            }

            half4 main(float2 fragCoord) {
                float2 uv = fragCoord / uResolution;
                float refDim = max(uResolution.x, uResolution.y);
                float wNorm = uResolution.x / max(refDim, 1.0);
                float hNorm = uResolution.y / max(refDim, 1.0);
                float2 p = float2(uv.x * wNorm, uv.y * hNorm);

                float f1 = max(0.0, 1.0 - abs(uProgress - 0.38) * 14.0) * step(0.34, uProgress);
                float flash1 = f1 * f1;
                float f2 = max(0.0, 1.0 - abs(uProgress - 0.96) * 16.0) * step(0.90, uProgress);
                float flash2 = f2 * f2;

                float3 bolt1Rgb = float3(0.0);
                float3 bolt2Rgb = float3(0.0);

                if (uv.x < 0.58 && uv.y < 0.78) {
                    float head1 = clamp((uProgress - 0.02) / 0.36, 0.0, 1.0);
                    float cool1 = smoothstep(0.42, 0.92, uProgress);
                    float coreStrength1 = mix(0.82, 0.26, cool1) + flash1 * 0.42;
                    float glowStrength1 = mix(0.68, 0.40, cool1) + flash1 * 0.38;

                    float2 a1 = float2(0.16 * wNorm, -0.02 * hNorm);
                    float2 b1 = float2(0.30 * wNorm, 0.62 * hNorm);
                    float2 ab1 = b1 - a1;
                    float2 dir1 = ab1 / length(ab1);
                    float2 perp1 = float2(-dir1.y, dir1.x);

                    float2 bolt1 = evalBoltSegment(p, a1, b1, head1, 11.4, 0.92, 0.85);

                    if (p.y > 0.12 * hNorm && p.y < 0.46 * hNorm) {
                        float2 b1OrigA = a1 + ab1 * 0.32 + perp1 * boltPath(0.32, 11.4, 0.85);
                        float2 b1BrA = evalBoltSegment(p, b1OrigA, b1OrigA + float2(-0.15 * wNorm, 0.20 * hNorm), clamp((head1 - 0.32) / 0.28, 0.0, 1.0), 37.2, 0.52, 0.45);
                        bolt1 = max(bolt1, b1BrA * 0.72);
                    }
                    if (p.y > 0.28 * hNorm && p.y < 0.60 * hNorm) {
                        float2 b1OrigB = a1 + ab1 * 0.58 + perp1 * boltPath(0.58, 11.4, 0.85);
                        float2 b1BrB = evalBoltSegment(p, b1OrigB, b1OrigB + float2(0.10 * wNorm, 0.18 * hNorm), clamp((head1 - 0.58) / 0.26, 0.0, 1.0), 63.8, 0.48, 0.42);
                        bolt1 = max(bolt1, b1BrB * 0.65);
                    }

                    float cg1 = smoothstep(0.20, 0.0, length(p - float2(0.16 * wNorm, 0.02 * hNorm)));
                    float cloudGlow1 = cg1 * cg1 * (0.14 + flash1 * 0.32) * step(0.02, uProgress);

                    bolt1Rgb = float3(1.0) * (bolt1.x * coreStrength1)
                             + float3(0.78, 0.94, 1.0) * (bolt1.y * glowStrength1 + cloudGlow1);
                }

                float settle2 = smoothstep(0.92, 1.0, uProgress);
                if (uv.x > 0.42 && uv.y < 0.86) {
                    float head2 = clamp((uProgress - 0.44) / 0.52, 0.0, 1.0);
                    float coreStrength2 = mix(0.88, 0.74, settle2) + flash2 * 0.38;
                    float glowStrength2 = mix(0.76, 0.62, settle2) + flash2 * 0.38;

                    float2 a2 = float2(0.84 * wNorm, -0.02 * hNorm);
                    float2 b2 = float2(0.68 * wNorm, 0.70 * hNorm);
                    float2 ab2 = b2 - a2;
                    float2 dir2 = ab2 / length(ab2);
                    float2 perp2 = float2(-dir2.y, dir2.x);

                    float2 bolt2 = evalBoltSegment(p, a2, b2, head2, 91.7, 0.96, 0.85);

                    if (p.y > 0.13 * hNorm && p.y < 0.48 * hNorm) {
                        float2 b2OrigA = a2 + ab2 * 0.30 + perp2 * boltPath(0.30, 91.7, 0.85);
                        float2 b2BrA = evalBoltSegment(p, b2OrigA, b2OrigA + float2(0.14 * wNorm, 0.21 * hNorm), clamp((head2 - 0.30) / 0.28, 0.0, 1.0), 124.5, 0.54, 0.45);
                        bolt2 = max(bolt2, b2BrA * 0.74);
                    }
                    if (p.y > 0.33 * hNorm && p.y < 0.66 * hNorm) {
                        float2 b2OrigB = a2 + ab2 * 0.58 + perp2 * boltPath(0.58, 91.7, 0.85);
                        float2 b2BrB = evalBoltSegment(p, b2OrigB, b2OrigB + float2(-0.11 * wNorm, 0.19 * hNorm), clamp((head2 - 0.58) / 0.26, 0.0, 1.0), 158.1, 0.50, 0.42);
                        bolt2 = max(bolt2, b2BrB * 0.68);
                    }

                    float cg2 = smoothstep(0.20, 0.0, length(p - float2(0.84 * wNorm, 0.02 * hNorm)));
                    float cloudGlow2 = cg2 * cg2 * (0.18 + flash2 * 0.36) * smoothstep(0.42, 0.48, uProgress);

                    bolt2Rgb = float3(1.0) * (bolt2.x * coreStrength2)
                             + float3(0.92, 0.86, 1.0) * (bolt2.y * glowStrength2 + cloudGlow2);
                }

                float boltTransparency = mix(0.76, 0.66, settle2);
                float3 totalBoltRgb = clamp(bolt1Rgb + bolt2Rgb, 0.0, 1.0) * boltTransparency;
                float boltAlpha = clamp(max(totalBoltRgb.r, max(totalBoltRgb.g, totalBoltRgb.b)), 0.0, 0.78);

                float settle = smoothstep(0.84, 1.0, uProgress);
                float baseDark = mix(0.36, 0.16, settle);
                float topStormCloud = smoothstep(0.55, 0.0, uv.y) * mix(0.15, 0.07, settle);
                float flashLift = clamp((flash1 + flash2) * 0.18, 0.0, 0.22);
                float darkAlpha = clamp(baseDark + topStormCloud - flashLift, 0.08, 0.50);

                float3 stormVeilRgb = float3(0.02, 0.04, 0.08) * darkAlpha;
                float3 skyRgb = totalBoltRgb + stormVeilRgb * (1.0 - boltAlpha);
                float skyAlpha = boltAlpha + darkAlpha * (1.0 - boltAlpha);

                return half4(skyRgb * uAlpha, skyAlpha * uAlpha);
            }
        """

        // ✨ 5. SHADER NIEVE: Optimizado (descarte circular antes de rotar/atan + dust ligero)
        private val WEATHER_SNOW_AGSL = """
            uniform float2 uResolution;
            uniform float uProgress;
            uniform float uAlpha;
            uniform float uParallax;

            float hash21(float2 p) {
                p = fract(p * float2(127.1, 311.7));
                p += dot(p, p + 34.56);
                return fract(p.x * p.y);
            }

            float snowflakeShape(float2 q, float rnd, float softness) {
                float r = length(q);
                if (r > 1.15) return 0.0;

                float sector = 1.04719755;
                float a = atan(q.y, q.x);
                a = mod(a + 6.2831853 + sector * 0.5, sector) - sector * 0.5;
                a = abs(a);

                float2 fp = float2(cos(a), sin(a)) * r;

                float coreSize  = mix(0.14, 0.28, fract(rnd * 13.7));
                float armWidth  = mix(0.055, 0.088, fract(rnd * 29.3));
                float bPos1     = mix(0.32, 0.44, fract(rnd * 41.9));
                float bLen1     = mix(0.22, 0.36, fract(rnd * 59.1));
                float bPos2     = mix(0.60, 0.72, fract(rnd * 73.3));
                float bLen2     = mix(0.15, 0.25, fract(rnd * 89.7));

                float core = smoothstep(coreSize + softness, max(0.0, coreSize - softness), fp.x);

                float wMain = mix(armWidth, armWidth * 0.45, clamp(fp.x, 0.0, 1.0));
                float mainArm = smoothstep(wMain + softness, max(0.0, wMain * 0.35 - softness * 0.3), fp.y)
                              * smoothstep(1.0 + softness, 0.86, fp.x);

                float2 bv1 = fp - float2(bPos1, 0.0);
                float along1 = dot(bv1, float2(0.5, 0.8660254));
                float perp1  = abs(dot(bv1, float2(-0.8660254, 0.5)));
                float wBr1   = armWidth * 0.68;
                float branch1 = smoothstep(wBr1 + softness, max(0.0, wBr1 * 0.3 - softness * 0.3), perp1)
                              * smoothstep(-softness, 0.04, along1)
                              * smoothstep(bLen1 + softness, bLen1 - 0.06, along1);

                float2 bv2 = fp - float2(bPos2, 0.0);
                float along2 = dot(bv2, float2(0.5, 0.8660254));
                float perp2  = abs(dot(bv2, float2(-0.8660254, 0.5)));
                float wBr2   = armWidth * 0.56;
                float branch2 = smoothstep(wBr2 + softness, max(0.0, wBr2 * 0.3 - softness * 0.3), perp2)
                              * smoothstep(-softness, 0.04, along2)
                              * smoothstep(bLen2 + softness, bLen2 - 0.05, along2);

                return clamp(max(max(core, mainArm), max(branch1, branch2)), 0.0, 1.0);
            }

            float2 crystalLayer(
                float2 uv,
                float wNorm,
                float hNorm,
                float density,
                float travel,
                float seed,
                float spawnThreshold,
                float radiusScale,
                float softness,
                float swayAmp,
                float rotSpeed
            ) {
                float breeze = sin(uProgress * 3.14159 + seed) * 0.025;
                float2 p = float2((uv.x + breeze) * wNorm, uv.y * hNorm - travel);
                float2 grid = p * float2(density, density);
                float2 id = floor(grid);
                float2 f = fract(grid);

                float rnd = hash21(id + seed);
                if (rnd < spawnThreshold) return float2(0.0);

                float swayPhase = rnd * 25.0 + uProgress * (4.2 + fract(rnd * 11.3) * 2.8);
                float sway = sin(swayPhase) * swayAmp;

                float2 center = float2(
                    0.34 + 0.32 * fract(rnd * 17.3) + sway,
                    0.30 + 0.40 * fract(rnd * 31.7)
                );

                float size = mix(0.68, 1.0, fract(rnd * 53.1));
                float radius = radiusScale * size;

                float2 d = f - center;
                float bound = radius * 1.22;
                if (dot(d, d) > bound * bound) return float2(0.0);

                float rotDir = (fract(rnd * 97.1) > 0.5) ? 1.0 : -1.0;
                float angle = rnd * 6.28318 + uProgress * rotSpeed * rotDir;
                float c = cos(angle);
                float s = sin(angle);
                float2 q = float2(d.x * c - d.y * s, d.x * s + d.y * c) / max(radius, 0.001);

                float flake = snowflakeShape(q, rnd, softness);
                float shadow = smoothstep(1.18, 0.15, length(q - float2(0.06, 0.08))) * 0.30;

                return float2(flake, shadow);
            }

            float dustLayer(
                float2 uv,
                float wNorm,
                float hNorm,
                float density,
                float travel,
                float seed,
                float spawnThreshold
            ) {
                float breeze = sin(uProgress * 2.6) * 0.015;
                float2 p = float2((uv.x + breeze) * wNorm, uv.y * hNorm - travel);
                float2 grid = p * float2(density, density);
                float2 id = floor(grid);
                float2 f = fract(grid);

                float rnd = hash21(id + seed);
                if (rnd < spawnThreshold) return 0.0;

                float2 center = float2(
                    0.22 + 0.56 * fract(rnd * 19.7),
                    0.22 + 0.56 * fract(rnd * 43.1)
                );
                float2 d = f - center;
                if (dot(d, d) > 0.030) return 0.0;

                float r = length(d);
                float rad = mix(0.09, 0.16, fract(rnd * 67.3));
                return smoothstep(rad, rad * 0.25, r) * (0.45 + 0.55 * rnd);
            }

            half4 main(float2 fragCoord) {
                float2 uv = fragCoord / uResolution;
                float refDim = max(uResolution.x, uResolution.y);
                float wNorm = uResolution.x / max(refDim, 1.0);
                float hNorm = uResolution.y / max(refDim, 1.0);

                float dust = dustLayer(uv + float2(0.13 - uParallax * 0.75, 0.07), wNorm, hNorm, 44.0, uProgress * 0.22, 1.7, 0.58) * 0.55;
                float2 midBack  = crystalLayer(uv + float2(0.41 - uParallax * 1.15, 0.23), wNorm, hNorm, 21.0, uProgress * 0.40, 4.3, 0.62, 0.20, 0.07, 0.07, 1.15);
                float2 midFront = crystalLayer(uv + float2(0.73 - uParallax * 1.55, 0.59), wNorm, hNorm, 12.5, uProgress * 0.62, 8.9, 0.68, 0.22, 0.045, 0.085, 1.45);
                float2 bokeh    = crystalLayer(uv + float2(-uParallax * 2.10,       0.0),  wNorm, hNorm,  7.0, uProgress * 0.85, 13.1, 0.78, 0.23, 0.24, 0.09, 0.85);

                float flakeA = dust;
                flakeA = max(flakeA, midBack.x  * 0.72);
                flakeA = max(flakeA, midFront.x * 0.90);
                flakeA = clamp(flakeA + bokeh.x * 0.44 * (1.0 - flakeA), 0.0, 0.94);

                float shadowA = max(midBack.y * 0.45, max(midFront.y * 0.75, bokeh.y * 0.40));
                shadowA = clamp(shadowA, 0.0, 0.26);

                float frostTop = smoothstep(0.32, 0.0, uv.y) * 0.08;

                if (flakeA < 0.004 && shadowA < 0.004 && frostTop < 0.004) {
                    return half4(0.0);
                }

                float3 snowCol   = float3(0.96, 0.99, 1.0);
                float3 shadowCol = float3(0.30, 0.45, 0.62);
                float3 frostCol  = float3(0.86, 0.94, 1.0);

                float backA = clamp(shadowA + frostTop, 0.0, 0.30) * (1.0 - flakeA);
                float3 backRgb = (shadowCol * shadowA + frostCol * frostTop) * (1.0 - flakeA);

                float3 finalRgb = snowCol * flakeA + backRgb;
                float finalA = clamp(flakeA + backA, 0.0, 1.0);

                return half4(finalRgb * uAlpha, finalA * uAlpha);
            }
        """

        private val musicReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (!isMusicEnabled) return
                val isPlaying = intent?.getBooleanExtra("is_playing", false) ?: false

                if (isPlaying) {
                    val path = intent?.getStringExtra("art_path")
                    if (path != null) {
                        loadMusicArtAsync(path)
                    }
                } else {
                    musicLoadSeq.incrementAndGet()
                    if (activeMusicBitmap != null || fadingMusicBitmap != null) stopMusicTransition()
                }
            }
        }

        // Decode album art off the Main Thread so rapid song skips never stall the wallpaper looper.
        private fun loadMusicArtAsync(path: String) {
            val seq = musicLoadSeq.incrementAndGet()
            sharedMusicExecutor.execute {
                if (isEngineDestroyed || !isMusicEnabled || musicLoadSeq.get() != seq) return@execute
                val newArt = loadSquareBitmap(path) ?: return@execute
                mainHandler.post {
                    if (isEngineDestroyed || !isMusicEnabled || musicLoadSeq.get() != seq) {
                        if (!newArt.isRecycled) newArt.recycle()
                        return@post
                    }
                    startMusicTransition(newArt)
                }
            }
        }

        private val screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val kgm = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
                val isUnlocked = !kgm.isKeyguardLocked

                when (intent?.action) {
                    Intent.ACTION_USER_PRESENT -> {
                        musicGlowAnimator?.cancel()
                        musicGlowProgress = 1f
                        mainHandler.removeCallbacks(unlockSettlementWatchdog)
                        lastUserPresentElapsedMs = android.os.SystemClock.elapsedRealtime()
                        hasUnlockedSinceScreenOff = true
                        prepareWeatherForUnlock()
                        if (isVisible) {
                            startUnlockAnimation()
                        } else {
                            // ✨ Si se desbloqueó con una app tapando el fondo, asentamos Inicio
                            // y conservamos weatherPendingAfterUnlock para cuando regrese
                            settleUnlockedState(triggerPendingWeather = false)
                        }
                        chargingSystem.onUnlockStateChanged(unlocked = true)
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        mainHandler.removeCallbacks(unlockSettlementWatchdog)
                        hasUnlockedSinceScreenOff = false
                        wasZoomedByApp = false
                        isDraggingHorizontally = false
                        lastTouchDragCheckStartMs = 0L
                        wakeProgress = 0f
                        rippleProgress = 0f
                        unlockProgress = 0f
                        weatherPendingAfterUnlock = false
                        wakeAnimator?.cancel()
                        rippleAnimator?.cancel()
                        unlockAnimator?.cancel()
                        weatherAnimator?.cancel()
                        musicGlowAnimator?.cancel()
                        musicGlowProgress = 1f
                        if (activeMusicBitmap == null && fadingMusicBitmap != null) {
                            musicAnimator?.cancel()
                            var staleFading: Bitmap? = null
                            synchronized(renderLock) {
                                staleFading = fadingMusicBitmap
                                fadingMusicBitmap = null
                                fadingMusicBlurredNode?.discardDisplayList()
                                fadingMusicBlurredNode = null
                                fadingMusicGlows = emptyList()
                            }
                            staleFading?.takeIf { !it.isRecycled }?.recycle()
                            musicTransitionProgress = 0f
                        }
                        if (configWeatherUnlockAnim && getPowerSaveTier() < 2) {
                            weatherVirtualProgress = 0f
                            weatherFadeInAlpha = 0f
                        } else {
                            weatherVirtualProgress = 1f
                            weatherFadeInAlpha = 1f
                        }
                        chargingSystem.onScreenOff()
                        chargingSystem.onUnlockStateChanged(false)
                        drawFrame(immediate = true)
                    }
                    Intent.ACTION_POWER_CONNECTED -> {
                        isDeviceCharging = true
                        lastAlertedThreshold = 100
                        chargingSystem.onPowerConnected(isUnlocked, theme)
                    }
                    Intent.ACTION_POWER_DISCONNECTED -> {
                        isDeviceCharging = false
                        chargingSystem.onPowerDisconnected(isUnlocked, theme)
                    }
                    android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                        val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
                        isSystemPowerSave = pm.isPowerSaveMode
                    }
                    Intent.ACTION_BATTERY_CHANGED -> {
                        val level = intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
                        val scale = intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1)
                        val plugged = intent.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0)

                        if (level >= 0 && scale > 0) {
                            currentBatteryPct = (level * 100) / scale
                        }
                        isDeviceCharging = plugged != 0
                        checkBatteryAlert()
                    }
                }
            }
        }

        private val prefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            when (key) {
                "lock_uri", "home_uri", "lock_uri_land", "home_uri_land" -> reloadBitmaps(prefs)
                "music_background" -> {
                    val wasEnabled = isMusicEnabled
                    isMusicEnabled = prefs.getBoolean("music_background", false)
                    if (!isMusicEnabled) {
                        musicLoadSeq.incrementAndGet()
                        stopMusicTransition()
                    } else if (!wasEnabled && activeMusicBitmap == null) {
                        requestMusicSync()
                    }
                }
                "music_bg_style" -> {
                    val newStyle = prefs.getString("music_bg_style", "mesh") ?: "mesh"
                    if (newStyle != configMusicBgStyle) {
                        configMusicBgStyle = newStyle
                        invalidateMusicBackgroundNodes()
                        if (isVisible) drawFrame(immediate = true)
                    }
                }
                else -> loadConfigs(prefs)
            }
        }

        @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            isEngineDestroyed = false
            activeEngines.add(this)
            setTouchEventsEnabled(true)

            // ✨ Arrancamos hilo dedicado con prioridad de display + Choreographer propio
            val thread = HandlerThread("PaliwallsRenderThread", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
            renderThread = thread
            val handler = Handler(thread.looper)
            renderHandler = handler


            // ✨ Escucha térmica nativa (Android 10+) para activar DRS automático si el equipo se calienta
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
                currentThermalStatus = pm.currentThermalStatus
                val listener = android.os.PowerManager.OnThermalStatusChangedListener { status ->
                    val prev = currentThermalStatus
                    currentThermalStatus = status
                    if (prev != status) {
                        mainHandler.post {
                            if (!isEngineDestroyed && isVisible) drawFrame()
                        }
                    }
                }
                thermalListener = listener
                try {
                    pm.addThermalStatusListener(listener)
                } catch (_: Exception) {}
            }

            updateTimeTickRegistration()

            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            registerReceiver(screenReceiver, filter)

            val musicFilter = IntentFilter("SMART_TRANSITIONS_MUSIC_UPDATE")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(musicReceiver, musicFilter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(musicReceiver, musicFilter)
            }

            val prefs = getSharedPreferences("WallpaperPrefs", Context.MODE_PRIVATE)
            prefs.registerOnSharedPreferenceChangeListener(prefsListener)
            refreshDisplayMetrics()
            refreshAccentColor()
            loadConfigs(prefs)
            if (isMusicEnabled && activeMusicBitmap == null) {
                requestMusicSync()
            }
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            val kgm = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager

            if (isPreview || (pm.isInteractive && !kgm.isKeyguardLocked)) {
                // ✨ Vista previa o wallpaper aplicado con el teléfono ya desbloqueado: mostrar Inicio al instante
                hasUnlockedSinceScreenOff = true
                wakeProgress = 1f
                rippleProgress = 1f
                unlockProgress = 1f
                weatherVirtualProgress = 1f
                weatherFadeInAlpha = 1f
                weatherPendingAfterUnlock = false
            } else if (pm.isInteractive && kgm.isKeyguardLocked) {
                // ✨ Si el servicio reinicia estando en pantalla de bloqueo encendida, evitar negro
                wakeProgress = 1f
                rippleProgress = 1f
                unlockProgress = 0f
            }
        }

        override fun onSurfaceCreated(holder: SurfaceHolder?) {
            super.onSurfaceCreated(holder)
            isSurfaceReady = true
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder?) {
            isSurfaceReady = false
            frameRequested.set(false)
            renderHandler?.removeCallbacks(renderRunnable)
            super.onSurfaceDestroyed(holder)
        }

        private fun loadConfigs(prefs: android.content.SharedPreferences) {
            configWakeDuration = prefs.getFloat("wake_duration", 1200f).toLong()
            configRippleDuration = prefs.getFloat("ripple_duration", 2500f).toLong()
            configWakeZoom = prefs.getFloat("wake_zoom", 1.08f)
            configUnlockDuration = prefs.getFloat("unlock_duration", 750f).toLong()
            configUnlockZoom = prefs.getFloat("unlock_zoom", 1.05f)
            configTransitionType = prefs.getString("transition_type", "Crossfade Normal") ?: "Crossfade Normal"
            configWakeType = prefs.getString("wake_type", "Fundido suave (Soft Drop)") ?: "Fundido suave (Soft Drop)"
            isMusicEnabled = prefs.getBoolean("music_background", false)
            configMusicZoom = prefs.getFloat("music_zoom", 1.25f)
            configMusicScrim = prefs.getFloat("music_scrim", 0.35f)
            val newMusicBgStyle = prefs.getString("music_bg_style", "mesh") ?: "mesh"
            val musicStyleChanged = newMusicBgStyle != configMusicBgStyle
            configMusicBgStyle = newMusicBgStyle
            if (musicStyleChanged) {
                invalidateMusicBackgroundNodes()
            }
            val chargingEnabled = prefs.getBoolean("charging_enabled", true)
            val chargingHeight = prefs.getFloat("charging_u_height", 0.35f)
            val chargingPortEdge = prefs.getInt("charging_port_edge", 0)
            val chargingDensity = prefs.getFloat("charging_particle_density", 0.60f)
            val chargingStyle = prefs.getString("charging_style", "particles") ?: "particles"
            val chargingPulseHeight = prefs.getFloat("charging_pulse_height", 0.35f)
            chargingSystem.updateConfig(
                chargingEnabled,
                chargingHeight,
                chargingPortEdge,
                chargingDensity,
                chargingStyle,
                chargingPulseHeight
            )
            configWakeParticleDensity = prefs.getFloat("wake_particle_density", 0.60f)
            configWakeGlassIntensity = prefs.getFloat("wake_glass_intensity", 0.65f).coerceIn(0.25f, 1.00f)
            configUnlockParticleDensity = prefs.getFloat("unlock_particle_density", 0.65f)
            configUnlockGlassIntensity = prefs.getFloat("unlock_glass_intensity", 0.65f).coerceIn(0.25f, 1.00f)
            configBatterySaverEnabled = prefs.getBoolean("battery_saver_enabled", true)
            configLightModeEnabled = prefs.getBoolean("light_mode_enabled", false)
            configWeatherUnlockAnim = prefs.getBoolean("weather_unlock_anim_enabled", true)
            if (!configWeatherUnlockAnim) {
                weatherAnimator?.cancel()
                weatherPendingAfterUnlock = false
                weatherVirtualProgress = 1f
                weatherFadeInAlpha = 1f
            }
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            isSystemPowerSave = pm.isPowerSaveMode
            updateTimeTickRegistration()
            checkAndApplyScheduledWallpapers(allowFade = false)

            // Lazily compile/bind the active wake & unlock AGSL shaders immediately on live setting changes.
            synchronized(renderLock) {
                ensureActiveLockShaderLocked(lockBitmap)
                ensureActiveHomeShaderLocked(homeBitmap)
            }

            configWeatherType = prefs.getString("weather_type", "Desactivado") ?: "Desactivado"
            activeWeatherShaderType = if (configWeatherType == "Automático") {
                prefs.getString("auto_weather_resolved", "Soleado") ?: "Soleado"
            } else {
                configWeatherType
            }

            // Only recompile weather AGSL shaders when the active weather type actually changed.
            val weatherTypeChanged = activeWeatherShaderType != lastCompiledWeatherType ||
                    (activeWeatherShaderType != "Desactivado" && cachedWeatherShader == null)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && weatherTypeChanged) {
                fun compileShaderSafe(name: String, src: String): android.graphics.RuntimeShader? {
                    return try {
                        android.graphics.RuntimeShader(src)
                    } catch (e: Exception) {
                        android.util.Log.e("PaliwallsShader", "Error compilando $name: ${e.message}")
                        null
                    }
                }

                val newMainShader = when (activeWeatherShaderType) {
                    "Soleado"  -> compileShaderSafe("Soleado", WEATHER_SUNNY_AGSL)
                    "Neblina"  -> compileShaderSafe("Neblina", WEATHER_FOG_AGSL)
                    "Lluvia"   -> compileShaderSafe("Lluvia", WEATHER_RAIN_AGSL)
                    "Tormenta" -> compileShaderSafe("TormentaGotas", WEATHER_RAIN_AGSL)
                    "Nieve"    -> compileShaderSafe("Nieve", WEATHER_SNOW_AGSL)
                    else -> null
                }
                val newSkyShader = if (activeWeatherShaderType == "Tormenta") {
                    compileShaderSafe("TormentaCielo", WEATHER_STORM_SKY_AGSL)
                } else {
                    null
                }

                synchronized(renderLock) {
                    cachedWeatherShader = newMainShader
                    cachedStormSkyShader = newSkyShader
                    lastCompiledWeatherType = activeWeatherShaderType
                    stormSkyCacheNode?.discardDisplayList()
                    stormSkyCacheNode = null
                    stormCacheValid = false
                    ambientWeatherNode?.discardDisplayList()
                    ambientWeatherNode = null
                    drsWeatherNode?.discardDisplayList()
                    drsWeatherNode = null
                    ambientCacheFrozen = false
                    ambientCacheType = ""
                }
            }

            configHomeDimLevel = prefs.getFloat("dim_manual_level", 0.20f)
            configHomeDimInLightMode = if (prefs.contains("home_dim_in_light_mode")) {
                prefs.getBoolean("home_dim_in_light_mode", false)
            } else {
                !prefs.getBoolean("dim_auto_dark_mode", true)
            }
            configLockDimLevel = prefs.getFloat("lock_dim_level", 0.20f)
            configLockDimInLightMode = prefs.getBoolean("lock_dim_in_light_mode", false)
            configParallaxEnabled = prefs.getBoolean("parallax_enabled", true)
            configParallaxPageCount = prefs.getInt("parallax_page_count", 3).coerceIn(1, 7)
            configParallaxHomePage = prefs.getInt("parallax_home_page", 1).coerceIn(1, configParallaxPageCount)

            currentPageIndex = (configParallaxHomePage - 1).coerceIn(0, (configParallaxPageCount - 1).coerceAtLeast(0))
            val initialOffset = if (configParallaxEnabled) offsetForPage(currentPageIndex) else 0.5f
            currentParallaxOffset = initialOffset
            targetParallaxOffset = initialOffset
            parallaxVelocity = 0f
            lastParallaxFrameNs = 0L
            refreshSystemColors()
            drawFrame(immediate = true)
        }

        private fun invalidateMusicBackgroundNodes() {
            var oldActive: android.graphics.RenderNode? = null
            var oldFading: android.graphics.RenderNode? = null
            synchronized(renderLock) {
                activeMusicGlows = emptyList()
                fadingMusicGlows = emptyList()
                oldActive = activeMusicBlurredNode
                activeMusicBlurredNode = null
                oldFading = fadingMusicBlurredNode
                fadingMusicBlurredNode = null
            }
            if (oldActive != null || oldFading != null) {
                renderHandler?.post {
                    oldActive?.discardDisplayList()
                    oldFading?.discardDisplayList()
                }
            }
        }

        private fun loadSquareBitmap(path: String): Bitmap? {
            if (screenWidth <= 0f || screenHeight <= 0f) return null

            val baseSide = kotlin.math.min(screenWidth, screenHeight)
            val zoomFactor = configMusicZoom.coerceIn(1.25f, 2.0f)
            val targetSize = (baseSide * zoomFactor).toInt().coerceAtLeast(1)

            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            try {
                android.graphics.BitmapFactory.decodeFile(path, bounds)
            } catch (_: Exception) {
                return null
            }
            val origMin = kotlin.math.min(bounds.outWidth, bounds.outHeight)
            if (origMin <= 0) return null

            var sample = 1
            while (origMin / (sample * 2) >= targetSize * 2 && origMin / sample > 2400) {
                sample *= 2
            }

            val decodeOpts = android.graphics.BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }

            var current: Bitmap = try {
                android.graphics.BitmapFactory.decodeFile(path, decodeOpts)
            } catch (_: Exception) {
                null
            } ?: return null

            val minEdge = kotlin.math.min(current.width, current.height)
            if (current.width != minEdge || current.height != minEdge) {
                val cropped = Bitmap.createBitmap(
                    current,
                    (current.width - minEdge) / 2,
                    (current.height - minEdge) / 2,
                    minEdge,
                    minEdge
                )
                if (cropped !== current) current.recycle()
                current = cropped
            }

            while (current.width / 2 >= targetSize) {
                val nextSize = current.width / 2
                val halved = Bitmap.createScaledBitmap(current, nextSize, nextSize, true)
                if (halved !== current) current.recycle()
                current = halved
            }

            if (current.width > targetSize) {
                val finalBmp = Bitmap.createScaledBitmap(current, targetSize, targetSize, true)
                if (finalBmp !== current) current.recycle()
                current = finalBmp
            }

            current.setHasMipMap(true)
            return current
        }

        private fun handleSurfaceResize(width: Int, height: Int) {
            if (width <= 0 || height <= 0) return
            // Deduplicate concurrent resize events from onSurfaceChanged + drawContentOnRenderThread so
            // phone/tablet rotations never cancel an in-flight decode or flash stale crops.
            if (width == lastHandledResizeW && height == lastHandledResizeH) return
            val hadValidSize = lastHandledResizeW > 0 && lastHandledResizeH > 0
            val isOrientationChange = hadValidSize && ((lastHandledResizeW > lastHandledResizeH) != (width > height))
            lastHandledResizeW = width
            lastHandledResizeH = height

            val rotation = getCurrentDisplayRotation()

            synchronized(renderLock) {
                screenWidth = width.toFloat()
                screenHeight = height.toFloat()
                chargingSystem.setScreenSize(screenWidth, screenHeight, rotation)

                // Discard size-dependent HWUI RenderNode caches on rotation or fold/unfold.
                homeBlurredNode?.discardDisplayList(); homeBlurredNode = null
                activeMusicBlurredNode?.discardDisplayList(); activeMusicBlurredNode = null
                fadingMusicBlurredNode?.discardDisplayList(); fadingMusicBlurredNode = null
                activeMusicGlows = emptyList()
                fadingMusicGlows = emptyList()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    chargingRefractNode?.setRenderEffect(null)
                }
                chargingRefractNode?.discardDisplayList(); chargingRefractNode = null
                stormSkyCacheNode?.discardDisplayList(); stormSkyCacheNode = null; stormCacheValid = false
                ambientWeatherNode?.discardDisplayList(); ambientWeatherNode = null; ambientCacheFrozen = false
                drsWeatherNode?.discardDisplayList(); drsWeatherNode = null
                lastCachedWeatherBmp = null
                lastMaskTop = -1f; lastMaskBottom = -1f
            }

            reloadBitmaps(
                prefs = getSharedPreferences("WallpaperPrefs", Context.MODE_PRIVATE),
                smoothOrientationFade = isOrientationChange
            )

            mainHandler.removeCallbacks(rotationRedrawRunnable)
            mainHandler.postDelayed(rotationRedrawRunnable, 360L)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder?, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            isSurfaceReady = true
            refreshDisplayMetrics()
            if (screenWidth != width.toFloat() || screenHeight != height.toFloat()) {
                handleSurfaceResize(width, height)
            } else {
                chargingSystem.setScreenSize(screenWidth, screenHeight, getCurrentDisplayRotation())
                drawFrame(immediate = true)
            }
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) {
            super.onSurfaceRedrawNeeded(holder)
            isSurfaceReady = true
            val frame = holder.surfaceFrame
            if (frame.width() > 0 && frame.height() > 0 &&
                (screenWidth != frame.width().toFloat() || screenHeight != frame.height().toFloat())
            ) {
                handleSurfaceResize(frame.width(), frame.height())
            } else {
                chargingSystem.setScreenSize(screenWidth, screenHeight, getCurrentDisplayRotation())
                drawFrame(immediate = true)
            }
        }

        // Must be called under renderLock. Lazily compiles only the active wake AGSL shader
        // and reuses compiled RuntimeShaders across bitmap swaps by rebinding imageShader.
        private fun ensureActiveLockShaderLocked(bmp: Bitmap?) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || bmp == null || bmp.isRecycled) {
                cachedLockShaderBmp = null
                cachedLockBmpShader = null
                return
            }

            val bmpChanged = bmp !== cachedLockShaderBmp || cachedLockBmpShader == null
            val bmpShader = if (bmpChanged) {
                android.graphics.BitmapShader(
                    bmp,
                    android.graphics.Shader.TileMode.CLAMP,
                    android.graphics.Shader.TileMode.CLAMP
                ).apply {
                    filterMode = android.graphics.BitmapShader.FILTER_MODE_LINEAR
                }.also {
                    cachedLockShaderBmp = bmp
                    cachedLockBmpShader = it
                    wakeRippleShader?.setInputShader("imageShader", it)
                    wakeLiquidLensShader?.setInputShader("imageShader", it)
                    wakeLumaBloomShader?.setInputShader("imageShader", it)
                    wakeFlutedGlassShader?.setInputShader("imageShader", it)
                }
            } else {
                cachedLockBmpShader!!
            }

            val type = configWakeType
            when {
                type == "Onda de Partículas (Pixel Ripple)" -> {
                    if (wakeRippleShader == null) {
                        wakeRippleShader = try {
                            android.graphics.RuntimeShader(RIPPLE_SHADER_AGSL).apply {
                                setInputShader("imageShader", bmpShader)
                            }
                        } catch (e: Exception) {
                            android.util.Log.e("PaliwallsShader", "Error compilando Ripple: ${e.message}")
                            null
                        }
                    }
                }
                type == "Lente Líquida (Liquid Lens)" -> {
                    if (wakeLiquidLensShader == null) {
                        wakeLiquidLensShader = try {
                            android.graphics.RuntimeShader(LIQUID_LENS_SHADER_AGSL).apply {
                                setInputShader("imageShader", bmpShader)
                            }
                        } catch (e: Exception) {
                            android.util.Log.e("PaliwallsShader", "Error compilando LiquidLens: ${e.message}")
                            null
                        }
                    }
                }
                type.contains("Luma Bloom", ignoreCase = true) || type.contains("Amanecer OLED", ignoreCase = true) -> {
                    if (wakeLumaBloomShader == null) {
                        wakeLumaBloomShader = try {
                            android.graphics.RuntimeShader(LUMA_BLOOM_SHADER_AGSL).apply {
                                setInputShader("imageShader", bmpShader)
                            }
                        } catch (e: Exception) {
                            android.util.Log.e("PaliwallsShader", "Error compilando LumaBloom: ${e.message}")
                            null
                        }
                    }
                }
                type.contains("Fluted Glass", ignoreCase = true) || type.contains("Cristal Estriado", ignoreCase = true) -> {
                    if (wakeFlutedGlassShader == null) {
                        wakeFlutedGlassShader = try {
                            android.graphics.RuntimeShader(FLUTED_GLASS_SHADER_AGSL).apply {
                                setInputShader("imageShader", bmpShader)
                            }
                        } catch (e: Exception) {
                            android.util.Log.e("PaliwallsShader", "Error compilando FlutedGlass: ${e.message}")
                            null
                        }
                    }
                }
            }
        }

        // Must be called under renderLock. Lazily compiles only the active unlock AGSL shader
        // and reuses compiled RuntimeShaders across bitmap swaps by rebinding imageShader.
        private fun ensureActiveHomeShaderLocked(bmp: Bitmap?) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || bmp == null || bmp.isRecycled) {
                homeBlurredNode?.discardDisplayList()
                homeBlurredNode = null
                cachedHomeShaderBmp = null
                cachedHomeBmpShader = null
                return
            }

            val bmpChanged = bmp !== cachedHomeShaderBmp || cachedHomeBmpShader == null
            val bmpShader = if (bmpChanged) {
                homeBlurredNode?.discardDisplayList()
                homeBlurredNode = null
                android.graphics.BitmapShader(
                    bmp,
                    android.graphics.Shader.TileMode.CLAMP,
                    android.graphics.Shader.TileMode.CLAMP
                ).apply {
                    filterMode = android.graphics.BitmapShader.FILTER_MODE_LINEAR
                }.also {
                    cachedHomeShaderBmp = bmp
                    cachedHomeBmpShader = it
                    unlockSweepShader?.setInputShader("imageShader", it)
                    unlockLiquidWaveShader?.setInputShader("imageShader", it)
                    unlockLiquidPulseShader?.setInputShader("imageShader", it)
                }
            } else {
                cachedHomeBmpShader!!
            }

            if (configTransitionType != "Fundido a Blur (Estilo iOS)" && homeBlurredNode != null) {
                homeBlurredNode?.discardDisplayList()
                homeBlurredNode = null
            }

            when (configTransitionType) {
                "Barrido de Partículas (Pixel Sweep)" -> {
                    if (unlockSweepShader == null) {
                        unlockSweepShader = try {
                            android.graphics.RuntimeShader(UNLOCK_SWEEP_SHADER).apply {
                                setInputShader("imageShader", bmpShader)
                            }
                        } catch (e: Exception) {
                            android.util.Log.e("PaliwallsShader", "Error compilando Sweep: ${e.message}")
                            null
                        }
                    }
                }
                "Ola de Cristal (Liquid Wave)" -> {
                    if (unlockLiquidWaveShader == null) {
                        unlockLiquidWaveShader = try {
                            android.graphics.RuntimeShader(UNLOCK_LIQUID_WAVE_SHADER).apply {
                                setInputShader("imageShader", bmpShader)
                            }
                        } catch (e: Exception) {
                            android.util.Log.e("PaliwallsShader", "Error compilando LiquidWave: ${e.message}")
                            null
                        }
                    }
                }
                "Pulso de Cristal (Liquid Pulse)" -> {
                    if (unlockLiquidPulseShader == null) {
                        unlockLiquidPulseShader = try {
                            android.graphics.RuntimeShader(UNLOCK_LIQUID_PULSE_SHADER).apply {
                                setInputShader("imageShader", bmpShader)
                            }
                        } catch (e: Exception) {
                            android.util.Log.e("PaliwallsShader", "Error compilando LiquidPulse: ${e.message}")
                            null
                        }
                    }
                }
            }
        }

        private fun getCurrentDisplayRotation(): Int {
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val dm = getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
                    dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.rotation ?: android.view.Surface.ROTATION_0
                } else {
                    @Suppress("DEPRECATION")
                    val wm = getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
                    @Suppress("DEPRECATION")
                    wm.defaultDisplay?.rotation ?: android.view.Surface.ROTATION_0
                }
            } catch (_: Exception) {
                android.view.Surface.ROTATION_0
            }
        }

        private fun defaultHomeResId(isLandscape: Boolean): Int =
            if (isLandscape) R.drawable.fondo_inicio_land else R.drawable.fondo_inicio

        private fun defaultLockResId(isLandscape: Boolean): Int =
            if (isLandscape) R.drawable.fondo_prueba_land else R.drawable.fondo_prueba

        private fun resolveMainUri(
            prefs: SharedPreferences,
            portraitKey: String,
            landscapeKey: String,
            isLandscape: Boolean
        ): String? {
            val primary = if (isLandscape) prefs.getString(landscapeKey, null) else prefs.getString(portraitKey, null)
            val fallback = if (isLandscape) prefs.getString(portraitKey, null) else prefs.getString(landscapeKey, null)
            return primary?.takeIf { it.isNotBlank() } ?: fallback?.takeIf { it.isNotBlank() }
        }

        private fun reloadBitmaps(
            prefs: android.content.SharedPreferences,
            checkScheduleAfter: Boolean = true,
            smoothOrientationFade: Boolean = false
        ) {
            if (screenWidth <= 0 || screenHeight <= 0) return
            val w = screenWidth.toInt()
            val h = screenHeight.toInt()
            val isLandscape = w > h
            val mainLockUri = resolveMainUri(prefs, "lock_uri", "lock_uri_land", isLandscape)
            val mainHomeUri = resolveMainUri(prefs, "home_uri", "home_uri_land", isLandscape)

            // Resolve the active scheduled slot up front in ONE pass so first-apply and
            // rotations never flash the default/main wallpaper before switching to the slot.
            val activeSlot = if (checkScheduleAfter && WallpaperScheduleManager.isEnabled(applicationContext)) {
                WallpaperScheduleManager.getActiveSlot(applicationContext)
            } else {
                null
            }
            val rawSchedHomePath = activeSlot?.let { WallpaperScheduleManager.resolveHomePath(it, isLandscape) }
            val rawSchedLockPath = activeSlot?.let { WallpaperScheduleManager.resolveLockPath(it, isLandscape) }

            val targetHomeToken: String? = when {
                activeSlot == null -> null
                rawSchedHomePath != null -> "$rawSchedHomePath:${java.io.File(rawSchedHomePath).lastModified()}"
                activeSlot.index == 0 -> "MAIN_HOME:${mainHomeUri ?: "DEFAULT"}"
                else -> null
            }
            val targetLockToken: String? = when {
                activeSlot == null -> null
                rawSchedLockPath != null -> "$rawSchedLockPath:${java.io.File(rawSchedLockPath).lastModified()}"
                activeSlot.index == 0 -> "MAIN_LOCK:${mainLockUri ?: "DEFAULT"}"
                else -> null
            }

            // Decode and deliver the currently visible side FIRST (Home in Preview/unlocked,
            // Lock while locked) so Preview appears immediately without waiting for both bitmaps.
            val homeFirst = isPreview || unlockProgress > 0.5f
            val seq = wallpaperLoadSeq.incrementAndGet()

            fun decodeHomeNow(): Bitmap? {
                val schedBmp = rawSchedHomePath?.let { WallpaperScheduleManager.loadScaledBitmap(it, w, h) }
                return schedBmp ?: loadAndCenterCropUri(mainHomeUri, defaultHomeResId(isLandscape), w, h)
            }

            fun decodeLockNow(): Bitmap? {
                val schedBmp = rawSchedLockPath?.let { WallpaperScheduleManager.loadScaledBitmap(it, w, h) }
                return schedBmp ?: loadAndCenterCropUri(mainLockUri, defaultLockResId(isLandscape), w, h)
            }

            fun deliverHomeOnMain(newHome: Bitmap?, drawNow: Boolean) {
                mainHandler.post {
                    if (isEngineDestroyed || wallpaperLoadSeq.get() != seq) {
                        newHome?.takeIf { !it.isRecycled }?.recycle()
                        return@post
                    }

                    var startFade = false
                    synchronized(renderLock) {
                        val prevHome = homeBitmap?.takeIf { !it.isRecycled }
                        val keepScheduleFade = isHomeFadeFromSchedule &&
                                fadingHomeBitmap != null &&
                                homeCrossfadeProgress < 0.999f
                        val hasDiffOrientPrev = prevHome != null &&
                                newHome != null &&
                                (prevHome.width > prevHome.height) != (newHome.width > newHome.height)
                        // Crossfade smoothly (260ms) only on genuine orientation swaps without overwriting a schedule fade.
                        val startOrientFade = !keepScheduleFade &&
                                smoothOrientationFade &&
                                hasDiffOrientPrev &&
                                isVisible &&
                                unlockProgress >= 0.95f

                        lastWeatherHomeBmp = null
                        weatherHomeShader = null
                        lastNotifiedColorBmp = newHome
                        homeBitmap = newHome
                        goofyTransitions.releaseHome()
                        ensureActiveHomeShaderLocked(newHome)

                        if (activeSlot != null) {
                            isScheduleCurrentlyApplied = true
                            activeScheduleHomePath = targetHomeToken
                        } else if (!checkScheduleAfter) {
                            isScheduleCurrentlyApplied = false
                            activeScheduleHomePath = null
                        }

                        if (startOrientFade) {
                            fadingHomeBitmap = prevHome
                            homeCrossfadeProgress = 0f
                            homeCrossfadeStartNs = System.nanoTime()
                            activeHomeFadeDurationNs = ROTATION_FADE_DURATION_NS
                            isHomeFadeFromSchedule = false
                            startFade = true
                        } else if (!keepScheduleFade) {
                            fadingHomeBitmap = null
                            homeCrossfadeProgress = 1f
                            isHomeFadeFromSchedule = false
                        }
                    }

                    refreshSystemColors()
                    if (startFade) {
                        startScheduleFadeIfNeeded()
                    } else if (drawNow) {
                        drawFrame(immediate = true)
                    }
                }
            }

            fun deliverLockOnMain(newLock: Bitmap?, drawNow: Boolean) {
                mainHandler.post {
                    if (isEngineDestroyed || wallpaperLoadSeq.get() != seq) {
                        newLock?.takeIf { !it.isRecycled }?.recycle()
                        return@post
                    }

                    var startFade = false
                    synchronized(renderLock) {
                        val prevLock = lockBitmap?.takeIf { !it.isRecycled }
                        val keepScheduleFade = isLockFadeFromSchedule &&
                                fadingLockBitmap != null &&
                                lockCrossfadeProgress < 0.999f
                        val hasDiffOrientPrev = prevLock != null &&
                                newLock != null &&
                                (prevLock.width > prevLock.height) != (newLock.width > newLock.height)
                        val startOrientFade = !keepScheduleFade &&
                                smoothOrientationFade &&
                                hasDiffOrientPrev &&
                                isVisible &&
                                unlockProgress <= 0.05f

                        lockBitmap = newLock
                        goofyTransitions.releaseLock()
                        ensureActiveLockShaderLocked(newLock)

                        if (activeSlot != null) {
                            isScheduleCurrentlyApplied = true
                            activeScheduleLockPath = targetLockToken
                        } else if (!checkScheduleAfter) {
                            isScheduleCurrentlyApplied = false
                            activeScheduleLockPath = null
                        }

                        if (startOrientFade) {
                            fadingLockBitmap = prevLock
                            lockCrossfadeProgress = 0f
                            lockCrossfadeStartNs = System.nanoTime()
                            activeLockFadeDurationNs = ROTATION_FADE_DURATION_NS
                            isLockFadeFromSchedule = false
                            startFade = true
                        } else if (!keepScheduleFade) {
                            fadingLockBitmap = null
                            lockCrossfadeProgress = 1f
                            isLockFadeFromSchedule = false
                        }
                    }

                    if (startFade) {
                        startScheduleFadeIfNeeded()
                    } else if (drawNow) {
                        drawFrame(immediate = true)
                    }
                }
            }

            sharedScheduleExecutor.execute {
                if (isEngineDestroyed || wallpaperLoadSeq.get() != seq) return@execute
                if (homeFirst) {
                    val newHome = decodeHomeNow()
                    if (isEngineDestroyed || wallpaperLoadSeq.get() != seq) {
                        newHome?.takeIf { !it.isRecycled }?.recycle()
                        return@execute
                    }
                    deliverHomeOnMain(newHome, drawNow = true)

                    val newLock = decodeLockNow()
                    if (isEngineDestroyed || wallpaperLoadSeq.get() != seq) {
                        newLock?.takeIf { !it.isRecycled }?.recycle()
                        return@execute
                    }
                    deliverLockOnMain(newLock, drawNow = unlockProgress < 0.999f)
                } else {
                    val newLock = decodeLockNow()
                    if (isEngineDestroyed || wallpaperLoadSeq.get() != seq) {
                        newLock?.takeIf { !it.isRecycled }?.recycle()
                        return@execute
                    }
                    deliverLockOnMain(newLock, drawNow = true)

                    val newHome = decodeHomeNow()
                    if (isEngineDestroyed || wallpaperLoadSeq.get() != seq) {
                        newHome?.takeIf { !it.isRecycled }?.recycle()
                        return@execute
                    }
                    deliverHomeOnMain(newHome, drawNow = unlockProgress > 0.001f)
                }
            }
        }

        // ✨ Caché ligera del cielo de tormenta (evita recalcular rayos al deslizar)
        private var cachedStormSkyShader: android.graphics.RuntimeShader? = null
        private var stormSkyCacheNode: android.graphics.RenderNode? = null
        private var stormCacheW = 0f
        private var stormCacheH = 0f
        private val stormSkyPaint = android.graphics.Paint()
        @Volatile private var stormCacheValid = false
        private val stormLayerPaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)

        // ✨ Caché GPU de resolución optimizada para Neblina (50%) y Soleado (65%)
        private var ambientWeatherNode: android.graphics.RenderNode? = null
        private var ambientCacheW = 0
        private var ambientCacheH = 0
        private var ambientCacheType = ""
        @Volatile private var ambientCacheFrozen = false
        private val ambientLayerPaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)

        // ✨ Parallax por páginas
        private val PARALLAX_ZOOM = 1.08f
        @Volatile private var configParallaxPageCount = 3
        private var configParallaxHomePage = 1
        private var currentPageIndex = 0
        private var lastNotifiedColorBmp: Bitmap? = null

        private var lastLauncherOffset = -1f
        private var lastLauncherOffsetTimeMs = 0L
        private var consecutiveNativeOffsetMoves = 0
        private var lastTouchDragCheckStartMs = 0L
        @Volatile private var launcherSupportsOffsets = false
        private var touchDownX = 0f
        private var touchDownY = 0f
        private var touchDownTime = 0L
        @Volatile private var isDraggingHorizontally = false

        private fun offsetForPage(pageIndex: Int): Float {
            if (configParallaxPageCount <= 1) return 0.5f
            val clamped = pageIndex.coerceIn(0, configParallaxPageCount - 1)
            return clamped.toFloat() / (configParallaxPageCount - 1).toFloat()
        }

        private fun getParallaxShiftX(): Float {
            if (!configParallaxEnabled || (!launcherSupportsOffsets && configParallaxPageCount <= 1)) {
                return 0f
            }
            val safeMaxShift = screenWidth * (PARALLAX_ZOOM - 1f) * 0.5f
            val pageTravel = safeMaxShift * 0.68f
            return ((0.5f - currentParallaxOffset) * 2f * pageTravel).coerceIn(-safeMaxShift, safeMaxShift)
        }

        private fun startParallaxAnimationIfNeeded() {
            if (getPowerSaveTier() >= 2) {
                currentParallaxOffset = targetParallaxOffset
                parallaxVelocity = 0f
                lastParallaxFrameNs = 0L
                if (isVisible) drawFrame()
                return
            }
            if (!isParallaxAnimating &&
                (kotlin.math.abs(targetParallaxOffset - currentParallaxOffset) > 0.0004f ||
                        kotlin.math.abs(parallaxVelocity) > 0.002f)
            ) {
                isParallaxAnimating = true
                lastParallaxFrameNs = 0L
                android.view.Choreographer.getInstance().postFrameCallback(parallaxFrameCallback)
            }
        }

        // ✨ Matriz unificada para que la refracción del clima se mueva 1:1 con tu fondo
        private fun computeHomeBitmapMatrix(bmp: Bitmap, outMatrix: android.graphics.Matrix) {
            val baseScale = kotlin.math.max(screenWidth / bmp.width, screenHeight / bmp.height)
            val useParallax = configParallaxEnabled && (launcherSupportsOffsets || configParallaxPageCount > 1)
            val pZoom = if (useParallax) PARALLAX_ZOOM else 1.0f
            val totalScale = baseScale * pZoom
            val scaledW = bmp.width * totalScale
            val scaledH = bmp.height * totalScale

            outMatrix.reset()
            outMatrix.postScale(totalScale, totalScale)
            outMatrix.postTranslate(
                (screenWidth - scaledW) * 0.5f + getParallaxShiftX(),
                (screenHeight - scaledH) * 0.5f
            )
        }

        override fun onOffsetsChanged(
            xOffset: Float,
            yOffset: Float,
            xOffsetStep: Float,
            yOffsetStep: Float,
            xPixelOffset: Int,
            yPixelOffset: Int
        ) {
            super.onOffsetsChanged(xOffset, yOffset, xOffsetStep, yOffsetStep, xPixelOffset, yPixelOffset)
            if (!configParallaxEnabled) return

            val safeX = if (xOffset.isFinite()) xOffset.coerceIn(0f, 1f) else 0.5f
            val now = android.os.SystemClock.elapsedRealtime()
            val hasRealDelta = lastLauncherOffset >= 0f && kotlin.math.abs(safeX - lastLauncherOffset) > 0.002f
            val hasMultiPageStep = xOffsetStep.isFinite() && xOffsetStep > 0.001f && xOffsetStep < 0.999f

            if (hasRealDelta) {
                val withinBurst = (now - lastLauncherOffsetTimeMs) <= 120L
                consecutiveNativeOffsetMoves = if (withinBurst) consecutiveNativeOffsetMoves + 1 else 1
                lastLauncherOffsetTimeMs = now

                // ✨ Exigimos movimiento continuo real para ignorar saltos aislados de One UI al volver de apps
                if (!launcherSupportsOffsets &&
                    (consecutiveNativeOffsetMoves >= 4 || (hasMultiPageStep && consecutiveNativeOffsetMoves >= 2))
                ) {
                    launcherSupportsOffsets = true
                    isDraggingHorizontally = false
                    lastTouchDragCheckStartMs = 0L
                }
            }
            lastLauncherOffset = safeX
            if (!launcherSupportsOffsets) return

            targetParallaxOffset = safeX
            startParallaxAnimationIfNeeded()
        }

        override fun onTouchEvent(event: android.view.MotionEvent) {
            super.onTouchEvent(event)
            if (!configParallaxEnabled || unlockProgress < 0.99f) return
            if (configParallaxPageCount <= 1 || screenWidth <= 0f) return

            val maxIndex = configParallaxPageCount - 1

            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    touchDownX = event.x
                    touchDownY = event.y
                    touchDownTime = event.eventTime
                    isDraggingHorizontally = false
                    lastTouchDragCheckStartMs = 0L
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val totalDx = event.x - touchDownX
                    val totalDy = event.y - touchDownY

                    // ✨ Autocuración: si el launcher activó offsets nativos pero deja de responder al arrastre,
                    // devolvemos el control al parallax táctil al instante
                    if (launcherSupportsOffsets) {
                        if (kotlin.math.abs(totalDx) > 36f && kotlin.math.abs(totalDx) > kotlin.math.abs(totalDy) * 1.4f) {
                            val draggingPastLeftEdge = lastLauncherOffset <= 0.01f && totalDx > 0f
                            val draggingPastRightEdge = lastLauncherOffset >= 0.99f && totalDx < 0f
                            if (!draggingPastLeftEdge && !draggingPastRightEdge) {
                                val now = android.os.SystemClock.elapsedRealtime()
                                if (lastTouchDragCheckStartMs == 0L) {
                                    lastTouchDragCheckStartMs = now
                                } else if ((now - lastTouchDragCheckStartMs) >= 140L &&
                                    (now - lastLauncherOffsetTimeMs) > 160L
                                ) {
                                    launcherSupportsOffsets = false
                                    consecutiveNativeOffsetMoves = 0
                                    currentPageIndex = kotlin.math.round(currentParallaxOffset * maxIndex)
                                        .toInt()
                                        .coerceIn(0, maxIndex)
                                    isDraggingHorizontally = true
                                }
                            }
                        }
                        if (launcherSupportsOffsets) return
                    }

                    if (!isDraggingHorizontally) {
                        if (kotlin.math.abs(totalDx) > 28f && kotlin.math.abs(totalDx) > kotlin.math.abs(totalDy) * 1.3f) {
                            isDraggingHorizontally = true
                        }
                    }

                    if (isDraggingHorizontally) {
                        val rawStep = (-totalDx / (screenWidth * 0.85f)).coerceIn(-1f, 1f)
                        val atLeftEdge = currentPageIndex == 0 && rawStep < 0f
                        val atRightEdge = currentPageIndex == maxIndex && rawStep > 0f

                        targetParallaxOffset = if (atLeftEdge || atRightEdge) {
                            val base = offsetForPage(currentPageIndex)
                            (base + rawStep * 0.07f).coerceIn(-0.07f, 1.07f)
                        } else {
                            val previewPage = (currentPageIndex + rawStep).coerceIn(0f, maxIndex.toFloat())
                            previewPage / maxIndex.toFloat()
                        }
                        startParallaxAnimationIfNeeded()
                    }
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    lastTouchDragCheckStartMs = 0L
                    if (launcherSupportsOffsets) {
                        isDraggingHorizontally = false
                        return
                    }
                    if (isDraggingHorizontally) {
                        val totalDx = event.x - touchDownX
                        val elapsedMs = (event.eventTime - touchDownTime).coerceAtLeast(1L)
                        val velocityPxPerMs = totalDx / elapsedMs

                        val isCommittedSwipe = kotlin.math.abs(totalDx) > screenWidth * 0.22f ||
                                (kotlin.math.abs(velocityPxPerMs) > 0.45f && kotlin.math.abs(totalDx) > screenWidth * 0.08f)

                        if (isCommittedSwipe) {
                            if (totalDx < 0f && currentPageIndex < maxIndex) {
                                currentPageIndex++
                            } else if (totalDx > 0f && currentPageIndex > 0) {
                                currentPageIndex--
                            }
                        }

                        targetParallaxOffset = offsetForPage(currentPageIndex)
                        startParallaxAnimationIfNeeded()
                    }
                    isDraggingHorizontally = false
                }
            }
        }

        // Fast ~128px fallback decode so onComputeColors() never returns null during async cold bind.
        private fun decodeFallbackColorSample(): Bitmap? {
            val prefs = getSharedPreferences("WallpaperPrefs", Context.MODE_PRIVATE)
            val dm = resources.displayMetrics
            val isLandscape = if (screenWidth > 0f && screenHeight > 0f) {
                screenWidth > screenHeight
            } else {
                dm.widthPixels > dm.heightPixels
            }
            val activeSlot = WallpaperScheduleManager.getActiveSlot(applicationContext)
            val schedPath = activeSlot?.let { WallpaperScheduleManager.resolveHomePath(it, isLandscape) }
            if (schedPath != null) {
                WallpaperScheduleManager.loadThumbnail(schedPath, maxSide = 128)?.let { return it }
            }
            val homeUri = resolveMainUri(prefs, "home_uri", "home_uri_land", isLandscape)
            return WallpaperScheduleManager.loadThumbnailFromUriOrRes(
                applicationContext,
                homeUri,
                defaultHomeResId(isLandscape),
                maxSide = 128
            )
        }

        override fun onComputeColors(): android.app.WallpaperColors? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return super.onComputeColors()

            val home: Bitmap?
            val lock: Bitmap?
            synchronized(renderLock) {
                home = homeBitmap?.takeIf { !it.isRecycled }
                lock = lockBitmap?.takeIf { !it.isRecycled }
            }
            val fallback = if (home == null && lock == null) decodeFallbackColorSample() else null
            val isUsingHome = (home != null) || (fallback != null)
            val bmp = home ?: lock ?: fallback ?: return super.onComputeColors()

            val sampleSize = 128
            val sample = Bitmap.createBitmap(sampleSize, sampleSize, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(sample)

            val s = kotlin.math.max(sampleSize.toFloat() / bmp.width, sampleSize.toFloat() / bmp.height)
            val m = android.graphics.Matrix().apply {
                postScale(s, s)
                postTranslate((sampleSize - bmp.width * s) * 0.5f, (sampleSize - bmp.height * s) * 0.5f)
            }
            c.drawBitmap(bmp, m, Paint(Paint.FILTER_BITMAP_FLAG))
            fallback?.takeIf { !it.isRecycled }?.recycle()

            // Extract vivid Material You seed colors before dimming; derive dark/light text hints after dimming.
            val vividColors = android.app.WallpaperColors.fromBitmap(sample)
            val dim = if (isUsingHome) getEffectiveHomeDimAmount() else getEffectiveLockDimAmount()
            val resultColors = if (dim > 0.005f) {
                c.drawColor(android.graphics.Color.argb((dim * 255f).toInt().coerceIn(0, 255), 0, 0, 0))
                val dimmedColors = android.app.WallpaperColors.fromBitmap(sample)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    android.app.WallpaperColors(
                        vividColors.primaryColor,
                        vividColors.secondaryColor,
                        vividColors.tertiaryColor,
                        dimmedColors.colorHints
                    )
                } else {
                    dimmedColors
                }
            } else {
                vividColors
            }
            sample.recycle()
            return resultColors
        }

        private fun computeSampleSize(srcW: Int, srcH: Int, reqW: Int, reqH: Int): Int {
            var sample = 1
            if (srcW > reqW && srcH > reqH) {
                while ((srcW / (sample * 2)) >= reqW && (srcH / (sample * 2)) >= reqH) {
                    sample *= 2
                }
            }
            return sample
        }

        private fun loadAndCenterCropUri(uriString: String?, fallbackResId: Int, reqWidth: Int, reqHeight: Int): Bitmap? {
            if (reqWidth <= 0 || reqHeight <= 0) return null
            var rawBitmap: Bitmap? = null
            if (uriString != null) {
                try {
                    val uri = android.net.Uri.parse(uriString)
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                        val decodeOpts = BitmapFactory.Options().apply {
                            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, reqWidth, reqHeight)
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        }
                        contentResolver.openInputStream(uri)?.use {
                            rawBitmap = BitmapFactory.decodeStream(it, null, decodeOpts)
                        }
                    }
                } catch (e: Exception) { e.printStackTrace() }
            }
            if (rawBitmap == null) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeResource(resources, fallbackResId, bounds)
                val decodeOpts = BitmapFactory.Options().apply {
                    if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                        inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, reqWidth, reqHeight)
                    }
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                rawBitmap = BitmapFactory.decodeResource(resources, fallbackResId, decodeOpts)
            }
            val src = rawBitmap ?: return null

            if (src.width == reqWidth && src.height == reqHeight) {
                src.setHasMipMap(true)
                return src
            }

            // Center-crop directly into a single target Bitmap with bilinear filtering (avoids intermediate full-scale peak).
            val finalBmp = Bitmap.createBitmap(reqWidth, reqHeight, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(finalBmp)
            val scale = kotlin.math.max(reqWidth.toFloat() / src.width, reqHeight.toFloat() / src.height)
            val matrix = android.graphics.Matrix().apply {
                postScale(scale, scale)
                postTranslate(
                    (reqWidth - src.width * scale) * 0.5f,
                    (reqHeight - src.height * scale) * 0.5f
                )
            }
            val cropPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(src, matrix, cropPaint)
            src.recycle()
            finalBmp.setHasMipMap(true)
            return finalBmp
        }

        // ✨ BLOQUE 1: Revisa si los bordes superior e inferior son de un color liso (ej. portada "Soap.")
        private fun detectSolidBorderColors(bitmap: Bitmap): Pair<Int, Int>? {
            val w = bitmap.width
            val h = bitmap.height
            if (w < 20 || h < 20) return null

            val topY = (h * 0.03f).toInt().coerceIn(0, h - 1)
            val botY = (h * 0.97f).toInt().coerceIn(0, h - 1)
            val samples = 24

            var topR = 0; var topG = 0; var topB = 0
            var botR = 0; var botG = 0; var botB = 0
            val topColors = IntArray(samples)
            val botColors = IntArray(samples)

            for (i in 0 until samples) {
                val x = ((w * 0.05f) + (w * 0.90f) * (i.toFloat() / (samples - 1))).toInt().coerceIn(0, w - 1)
                val tc = bitmap.getPixel(x, topY)
                val bc = bitmap.getPixel(x, botY)
                topColors[i] = tc
                botColors[i] = bc

                topR += Color.red(tc); topG += Color.green(tc); topB += Color.blue(tc)
                botR += Color.red(bc); botG += Color.green(bc); botB += Color.blue(bc)
            }

            topR /= samples; topG /= samples; topB /= samples
            botR /= samples; botG /= samples; botB /= samples

            var topDiff = 0f
            var botDiff = 0f
            for (i in 0 until samples) {
                val tc = topColors[i]
                topDiff += kotlin.math.abs(Color.red(tc) - topR) +
                        kotlin.math.abs(Color.green(tc) - topG) +
                        kotlin.math.abs(Color.blue(tc) - topB)

                val bc = botColors[i]
                botDiff += kotlin.math.abs(Color.red(bc) - botR) +
                        kotlin.math.abs(Color.green(bc) - botG) +
                        kotlin.math.abs(Color.blue(bc) - botB)
            }
            topDiff /= samples
            botDiff /= samples

            return if (topDiff < 22f && botDiff < 22f) {
                Pair(Color.rgb(topR, topG, topB), Color.rgb(botR, botG, botB))
            } else {
                null
            }
        }

        private fun buildMusicEdgeGlow(
            baseX: Float,
            baseY: Float,
            rx: Float,
            ry: Float,
            color: Int,
            peakAlpha: Int,
            isHorizontalShift: Boolean,
            shiftAmp: Float
        ): MusicEdgeGlow {
            fun makeRadial(c: Int): android.graphics.RadialGradient {
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                return android.graphics.RadialGradient(
                    0f, 0f, 100f,
                    intArrayOf(
                        Color.argb(255, r, g, b),
                        Color.argb(158, r, g, b),
                        Color.argb(61, r, g, b),
                        Color.argb(13, r, g, b),
                        Color.argb(0, r, g, b)
                    ),
                    floatArrayOf(0f, 0.26f, 0.54f, 0.78f, 1f),
                    android.graphics.Shader.TileMode.CLAMP
                )
            }

            val brightColor = blendRgb(
                adjustSculptTone(color, satMult = 1.15f, valMult = 1.25f, minVal = 0.55f, maxVal = 1.0f),
                Color.WHITE,
                0.58f
            )
            return MusicEdgeGlow(
                baseX, baseY, rx, ry, peakAlpha, isHorizontalShift, shiftAmp,
                makeRadial(color), makeRadial(brightColor)
            )
        }

        private fun needsMusicNodeRebuild(node: android.graphics.RenderNode?, bmp: Bitmap?): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || bmp == null || bmp.isRecycled) return false
            val expectedW = screenWidth.toInt()
            val expectedH = screenHeight.toInt()
            return node == null || !node.hasDisplayList() || node.width != expectedW || node.height != expectedH
        }

        // ✨ Selector de estilo de Fondo Musical ("blur" = Desenfoque clásico 150f | "mesh" = Malla de color + halos animados)
        private fun createMusicBackground(bitmap: Bitmap): Pair<android.graphics.RenderNode?, List<MusicEdgeGlow>> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return Pair(null, emptyList())
            if (screenWidth <= 0f || screenHeight <= 0f || bitmap.isRecycled) return Pair(null, emptyList())

            return if (configMusicBgStyle == "blur" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Pair(createClassicMusicBlurNode(bitmap), emptyList())
            } else {
                createMeshMusicNode(bitmap)
            }
        }

        // ✨ BLOQUE 2: Base en RenderNode + halos de acento independientes para animarse al cambiar de canción
        private fun createMeshMusicNode(bitmap: Bitmap): Pair<android.graphics.RenderNode?, List<MusicEdgeGlow>> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return Pair(null, emptyList())
            val w = screenWidth.toInt()
            val h = screenHeight.toInt()
            if (w <= 0 || h <= 0 || bitmap.isRecycled) return Pair(null, emptyList())

            val node = android.graphics.RenderNode("musicMesh")
            node.setPosition(0, 0, w, h)
            val glows = ArrayList<MusicEdgeGlow>(2)

            val solidEdges = detectSolidBorderColors(bitmap)
            val isSolidDark = solidEdges != null &&
                    isVeryDarkColor(solidEdges.first, 34) &&
                    isVeryDarkColor(solidEdges.second, 34)
            val isSolidLight = solidEdges != null &&
                    isVeryLightColor(solidEdges.first, 205, 32) &&
                    isVeryLightColor(solidEdges.second, 205, 32)

            val darkPerimeter = if (solidEdges == null || isSolidDark) {
                detectDarkPerimeterAccent(bitmap)
            } else {
                null
            }
            val lightPerimeter = if (darkPerimeter == null && (solidEdges == null || isSolidLight)) {
                detectLightPerimeterAccent(bitmap)
            } else {
                null
            }

            val canvas = node.beginRecording()

            if (darkPerimeter != null) {
                val (darkBase, accentGlow) = darkPerimeter
                canvas.drawColor(darkBase)

                if (accentGlow != null) {
                    if (screenHeight >= screenWidth) {
                        glows.add(buildMusicEdgeGlow(screenWidth * 0.5f, 0f, screenWidth * 0.92f, screenHeight * 0.16f, accentGlow, 115, true, -screenWidth * 0.34f))
                        glows.add(buildMusicEdgeGlow(screenWidth * 0.5f, screenHeight, screenWidth * 0.98f, screenHeight * 0.25f, accentGlow, 148, true, screenWidth * 0.34f))
                    } else {
                        glows.add(buildMusicEdgeGlow(0f, screenHeight * 0.5f, screenWidth * 0.22f, screenHeight * 0.86f, accentGlow, 132, false, -screenHeight * 0.28f))
                        glows.add(buildMusicEdgeGlow(screenWidth, screenHeight * 0.5f, screenWidth * 0.22f, screenHeight * 0.86f, accentGlow, 132, false, screenHeight * 0.28f))
                    }
                }
            } else if (lightPerimeter != null) {
                val (lightBase, accentGlow) = lightPerimeter
                canvas.drawColor(lightBase)

                if (accentGlow != null) {
                    if (screenHeight >= screenWidth) {
                        glows.add(buildMusicEdgeGlow(screenWidth * 0.5f, 0f, screenWidth * 0.92f, screenHeight * 0.16f, accentGlow, 115, true, -screenWidth * 0.34f))
                        glows.add(buildMusicEdgeGlow(screenWidth * 0.5f, screenHeight, screenWidth * 0.98f, screenHeight * 0.25f, accentGlow, 148, true, screenWidth * 0.34f))
                    } else {
                        glows.add(buildMusicEdgeGlow(0f, screenHeight * 0.5f, screenWidth * 0.22f, screenHeight * 0.86f, accentGlow, 132, false, -screenHeight * 0.28f))
                        glows.add(buildMusicEdgeGlow(screenWidth, screenHeight * 0.5f, screenWidth * 0.22f, screenHeight * 0.86f, accentGlow, 132, false, screenHeight * 0.28f))
                    }
                }
            } else if (solidEdges != null) {
                val (topColor, botColor) = solidEdges
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
                    shader = android.graphics.LinearGradient(
                        0f, 0f, 0f, screenHeight,
                        topColor, botColor,
                        android.graphics.Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(0f, 0f, screenWidth, screenHeight, bgPaint)
            } else {
                val sampleSize = 24
                val small = Bitmap.createScaledBitmap(bitmap, sampleSize, sampleSize, true)
                val pixels = IntArray(sampleSize * sampleSize)
                small.getPixels(pixels, 0, sampleSize, 0, 0, sampleSize, sampleSize)
                if (small !== bitmap) small.recycle()

                val isPortrait = screenHeight >= screenWidth
                val xMin = if (isPortrait) 2 else 1
                val xMax = if (isPortrait) sampleSize - 2 else sampleSize - 1
                val xMid = sampleSize / 2

                val edgeTopLeft = extractFaithfulEdgeColor(pixels, sampleSize, xMin, 0, xMid, 4)
                val edgeTopRight = extractFaithfulEdgeColor(pixels, sampleSize, xMid, 0, xMax, 4)
                val edgeBotLeft = extractFaithfulEdgeColor(pixels, sampleSize, xMin, sampleSize - 5, xMid, sampleSize)
                val edgeBotRight = extractFaithfulEdgeColor(pixels, sampleSize, xMid, sampleSize - 5, xMax, sampleSize)

                val edgeTop = blendRgb(edgeTopLeft, edgeTopRight, 0.5f)
                val edgeBot = blendRgb(edgeBotLeft, edgeBotRight, 0.5f)
                val edgeMid = blendRgb(edgeTop, edgeBot, 0.5f)

                val meshPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
                meshPaint.shader = android.graphics.LinearGradient(
                    0f, 0f, 0f, screenHeight,
                    intArrayOf(edgeTop, edgeTop, edgeMid, edgeBot, edgeBot),
                    floatArrayOf(0f, 0.22f, 0.50f, 0.78f, 1f),
                    android.graphics.Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, screenWidth, screenHeight, meshPaint)

                val maxDim = kotlin.math.max(screenWidth, screenHeight).coerceAtLeast(1f)
                drawSoftMeshBlob(canvas, screenWidth * 0.14f, screenHeight * 0.16f, maxDim * 0.58f, edgeTopLeft, 210, meshPaint)
                drawSoftMeshBlob(canvas, screenWidth * 0.86f, screenHeight * 0.16f, maxDim * 0.58f, edgeTopRight, 210, meshPaint)
                drawSoftMeshBlob(canvas, screenWidth * 0.14f, screenHeight * 0.84f, maxDim * 0.62f, edgeBotLeft, 210, meshPaint)
                drawSoftMeshBlob(canvas, screenWidth * 0.86f, screenHeight * 0.84f, maxDim * 0.62f, edgeBotRight, 210, meshPaint)

                val topHsv = FloatArray(3).also { Color.colorToHSV(edgeTop, it) }
                val botHsv = FloatArray(3).also { Color.colorToHSV(edgeBot, it) }

                if (topHsv[2] > 0.16f) {
                    val shadowTop = adjustSculptTone(edgeTop, satMult = 1.08f, valMult = 0.58f, minVal = 0.05f, maxVal = 0.50f)
                    drawEdgeGlow(canvas, screenWidth * 0.12f, 0f, screenWidth * 0.85f, screenHeight * 0.18f, shadowTop, 110, meshPaint)
                }
                if (botHsv[2] > 0.16f) {
                    val shadowBot = adjustSculptTone(edgeBot, satMult = 1.08f, valMult = 0.54f, minVal = 0.05f, maxVal = 0.46f)
                    drawEdgeGlow(canvas, screenWidth * 0.88f, screenHeight, screenWidth * 0.88f, screenHeight * 0.24f, shadowBot, 125, meshPaint)
                }

                val accent = extractInteriorAccentColor(pixels, isLightBase = false)
                if (accent != null) {
                    val topLight = blendRgb(
                        edgeTop,
                        adjustSculptTone(accent, satMult = 1.12f, valMult = 1.08f, hueShiftDeg = 6f, minVal = 0.24f, maxVal = 0.90f),
                        if (topHsv[2] < 0.18f) 0.48f else 0.65f
                    )
                    val botLight = blendRgb(
                        edgeBot,
                        adjustSculptTone(accent, satMult = 1.14f, valMult = 1.06f, hueShiftDeg = -6f, minVal = 0.24f, maxVal = 0.88f),
                        if (botHsv[2] < 0.18f) 0.52f else 0.68f
                    )

                    if (isPortrait) {
                        val topAlpha = if (topHsv[2] < 0.18f) 78 else 118
                        val botAlpha = if (botHsv[2] < 0.18f) 92 else 132
                        glows.add(buildMusicEdgeGlow(screenWidth * 0.84f, 0f, screenWidth * 0.86f, screenHeight * 0.15f, topLight, topAlpha, true, screenWidth * 0.36f))
                        glows.add(buildMusicEdgeGlow(screenWidth * 0.22f, screenHeight, screenWidth * 0.92f, screenHeight * 0.23f, botLight, botAlpha, true, -screenWidth * 0.36f))
                    } else {
                        glows.add(buildMusicEdgeGlow(0f, screenHeight * 0.30f, screenWidth * 0.24f, screenHeight * 0.78f, topLight, 105, false, -screenHeight * 0.26f))
                        glows.add(buildMusicEdgeGlow(screenWidth, screenHeight * 0.70f, screenWidth * 0.24f, screenHeight * 0.78f, botLight, 115, false, screenHeight * 0.26f))
                    }
                }
            }

            node.endRecording()
            return Pair(node, glows)
        }

        // ✨ Desenfoque clásico original de 150f + velo de color (100% intacto)
        private fun createClassicMusicBlurNode(bitmap: Bitmap): android.graphics.RenderNode? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
            val wScreen = screenWidth.toInt()
            val hScreen = screenHeight.toInt()
            if (wScreen <= 0 || hScreen <= 0 || bitmap.isRecycled) return null

            val node = android.graphics.RenderNode("musicBlur")
            node.setPosition(0, 0, wScreen, hScreen)

            val solidEdges = detectSolidBorderColors(bitmap)
            val canvas = node.beginRecording()

            if (solidEdges != null) {
                val (topColor, botColor) = solidEdges
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = android.graphics.LinearGradient(
                        0f, 0f, 0f, screenHeight,
                        topColor, botColor,
                        android.graphics.Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(0f, 0f, screenWidth, screenHeight, bgPaint)
                node.endRecording()
            } else {
                val scale = kotlin.math.max(screenWidth / bitmap.width, screenHeight / bitmap.height)
                val matrix = android.graphics.Matrix().apply {
                    postScale(scale, scale)
                    postTranslate((screenWidth - bitmap.width * scale) / 2f, (screenHeight - bitmap.height * scale) / 2f)
                }
                val cleanPaint = Paint().apply { isFilterBitmap = true }
                canvas.drawBitmap(bitmap, matrix, cleanPaint)

                val w = bitmap.width
                val h = bitmap.height
                val topY = (h * 0.04f).toInt().coerceIn(0, h - 1)
                val botY = (h * 0.96f).toInt().coerceIn(0, h - 1)
                var tR = 0; var tG = 0; var tB = 0
                var bR = 0; var bG = 0; var bB = 0
                val samples = 16
                for (i in 0 until samples) {
                    val x = ((w * 0.1f) + (w * 0.8f) * (i.toFloat() / (samples - 1))).toInt().coerceIn(0, w - 1)
                    val tc = bitmap.getPixel(x, topY)
                    val bc = bitmap.getPixel(x, botY)
                    tR += Color.red(tc); tG += Color.green(tc); tB += Color.blue(tc)
                    bR += Color.red(bc); bG += Color.green(bc); bB += Color.blue(bc)
                }
                val topVeil = Color.argb(115, tR / samples, tG / samples, tB / samples)
                val botVeil = Color.argb(125, bR / samples, bG / samples, bB / samples)

                val veilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = android.graphics.LinearGradient(
                        0f, 0f, 0f, screenHeight,
                        intArrayOf(topVeil, Color.TRANSPARENT, Color.TRANSPARENT, botVeil),
                        floatArrayOf(0f, 0.32f, 0.62f, 1f),
                        android.graphics.Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(0f, 0f, screenWidth, screenHeight, veilPaint)
                node.endRecording()

                node.setRenderEffect(
                    android.graphics.RenderEffect.createBlurEffect(
                        150f, 150f, android.graphics.Shader.TileMode.CLAMP
                    )
                )
            }
            return node
        }



        private fun isVeryDarkColor(color: Int, maxChannelThreshold: Int = 38): Boolean {
            return Color.red(color) <= maxChannelThreshold &&
                    Color.green(color) <= maxChannelThreshold &&
                    Color.blue(color) <= maxChannelThreshold
        }

        private fun detectDarkPerimeterAccent(bitmap: Bitmap): Pair<Int, Int?>? {
            val w = bitmap.width
            val h = bitmap.height
            if (w < 20 || h < 20) return null

            val insetX = (w * 0.03f).toInt().coerceIn(0, w - 1)
            val insetY = (h * 0.03f).toInt().coerceIn(0, h - 1)
            val rightX = (w - 1 - insetX).coerceIn(0, w - 1)
            val botY = (h - 1 - insetY).coerceIn(0, h - 1)

            val corners = intArrayOf(
                bitmap.getPixel(insetX, insetY),
                bitmap.getPixel(rightX, insetY),
                bitmap.getPixel(insetX, botY),
                bitmap.getPixel(rightX, botY)
            )
            val darkCorners = corners.count { isVeryDarkColor(it, 36) }
            if (darkCorners < 3) return null

            val samplesPerSide = 16
            var totalSamples = 0
            var darkCount = 0
            var darkR = 0
            var darkG = 0
            var darkB = 0

            fun inspectPixel(c: Int) {
                totalSamples++
                if (isVeryDarkColor(c, 38)) {
                    darkCount++
                    darkR += Color.red(c)
                    darkG += Color.green(c)
                    darkB += Color.blue(c)
                }
            }

            for (i in 0 until samplesPerSide) {
                val frac = i.toFloat() / (samplesPerSide - 1)
                val x = (insetX + (rightX - insetX) * frac).toInt().coerceIn(0, w - 1)
                val y = (insetY + (botY - insetY) * frac).toInt().coerceIn(0, h - 1)
                inspectPixel(bitmap.getPixel(x, insetY))
                inspectPixel(bitmap.getPixel(x, botY))
                inspectPixel(bitmap.getPixel(insetX, y))
                inspectPixel(bitmap.getPixel(rightX, y))
            }

            if (darkCount.toFloat() / totalSamples < 0.58f) return null

            val baseR = (darkR / darkCount.coerceAtLeast(1)).coerceIn(0, 14)
            val baseG = (darkG / darkCount.coerceAtLeast(1)).coerceIn(0, 14)
            val baseB = (darkB / darkCount.coerceAtLeast(1)).coerceIn(0, 14)
            val darkBase = Color.rgb(baseR, baseG, baseB)

            val sampleSize = 24
            val small = Bitmap.createScaledBitmap(bitmap, sampleSize, sampleSize, true)
            val pixels = IntArray(sampleSize * sampleSize)
            small.getPixels(pixels, 0, sampleSize, 0, 0, sampleSize, sampleSize)
            if (small !== bitmap) small.recycle()

            val accent = extractInteriorAccentColor(pixels)
            return Pair(darkBase, accent)
        }

        private fun isVeryLightColor(
            color: Int,
            minChannelThreshold: Int = 205,
            maxSpread: Int = 32
        ): Boolean {
            val r = Color.red(color)
            val g = Color.green(color)
            val b = Color.blue(color)
            val minC = kotlin.math.min(r, kotlin.math.min(g, b))
            val maxC = kotlin.math.max(r, kotlin.math.max(g, b))
            return minC >= minChannelThreshold && (maxC - minC) <= maxSpread
        }

        private fun detectLightPerimeterAccent(bitmap: Bitmap): Pair<Int, Int?>? {
            val w = bitmap.width
            val h = bitmap.height
            if (w < 20 || h < 20) return null

            val insetX = (w * 0.03f).toInt().coerceIn(0, w - 1)
            val insetY = (h * 0.03f).toInt().coerceIn(0, h - 1)
            val rightX = (w - 1 - insetX).coerceIn(0, w - 1)
            val botY = (h - 1 - insetY).coerceIn(0, h - 1)

            val corners = intArrayOf(
                bitmap.getPixel(insetX, insetY),
                bitmap.getPixel(rightX, insetY),
                bitmap.getPixel(insetX, botY),
                bitmap.getPixel(rightX, botY)
            )
            val lightCorners = corners.count { isVeryLightColor(it, 205, 32) }
            if (lightCorners < 2) return null

            val samplesPerSide = 16
            var totalSamples = 0
            var lightCount = 0
            var lightR = 0
            var lightG = 0
            var lightB = 0

            fun inspectPixel(c: Int) {
                totalSamples++
                if (isVeryLightColor(c, 205, 32)) {
                    lightCount++
                    lightR += Color.red(c)
                    lightG += Color.green(c)
                    lightB += Color.blue(c)
                }
            }

            for (i in 0 until samplesPerSide) {
                val frac = i.toFloat() / (samplesPerSide - 1)
                val x = (insetX + (rightX - insetX) * frac).toInt().coerceIn(0, w - 1)
                val y = (insetY + (botY - insetY) * frac).toInt().coerceIn(0, h - 1)
                inspectPixel(bitmap.getPixel(x, insetY))
                inspectPixel(bitmap.getPixel(x, botY))
                inspectPixel(bitmap.getPixel(insetX, y))
                inspectPixel(bitmap.getPixel(rightX, y))
            }

            if (lightCount.toFloat() / totalSamples < 0.52f) return null

            val count = lightCount.coerceAtLeast(1)
            val lightBase = Color.rgb(
                (lightR / count).coerceIn(205, 255),
                (lightG / count).coerceIn(205, 255),
                (lightB / count).coerceIn(205, 255)
            )

            val sampleSize = 24
            val small = Bitmap.createScaledBitmap(bitmap, sampleSize, sampleSize, true)
            val pixels = IntArray(sampleSize * sampleSize)
            small.getPixels(pixels, 0, sampleSize, 0, 0, sampleSize, sampleSize)
            if (small !== bitmap) small.recycle()

            val accent = extractInteriorAccentColor(pixels, isLightBase = true)
            return Pair(lightBase, accent)
        }

        private fun extractInteriorAccentColor(pixels: IntArray, isLightBase: Boolean = false): Int? {
            val rSum = FloatArray(12)
            val gSum = FloatArray(12)
            val bSum = FloatArray(12)
            val wSum = FloatArray(12)
            var neutralR = 0f
            var neutralG = 0f
            var neutralB = 0f
            var neutralW = 0f
            val hsv = FloatArray(3)

            for (c in pixels) {
                if (isLightBase && isVeryLightColor(c, 200, 32)) continue
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                Color.RGBToHSV(r, g, b, hsv)
                val sat = hsv[1]
                val v = hsv[2]
                if (!isLightBase && v < 0.14f) continue

                if (sat >= 0.16f && v >= 0.14f) {
                    val bucket = (hsv[0] / 30f).toInt().coerceIn(0, 11)
                    val w = (0.3f + sat * sat * 2.5f) * (0.35f + v * 0.65f)
                    rSum[bucket] += r * w
                    gSum[bucket] += g * w
                    bSum[bucket] += b * w
                    wSum[bucket] += w
                } else if (!isLightBase && v > 0.28f) {
                    val w = v * 0.4f
                    neutralR += r * w
                    neutralG += g * w
                    neutralB += b * w
                    neutralW += w
                } else if (isLightBase && v < 0.55f) {
                    val w = (1f - v) * 0.5f
                    neutralR += r * w
                    neutralG += g * w
                    neutralB += b * w
                    neutralW += w
                }
            }

            var best = -1
            var bestW = 0f
            for (i in 0 until 12) {
                if (wSum[i] > bestW) {
                    bestW = wSum[i]
                    best = i
                }
            }

            return if (best != -1 && bestW > 0.4f) {
                val avgR = (rSum[best] / bestW).toInt().coerceIn(0, 255)
                val avgG = (gSum[best] / bestW).toInt().coerceIn(0, 255)
                val avgB = (bSum[best] / bestW).toInt().coerceIn(0, 255)
                Color.RGBToHSV(avgR, avgG, avgB, hsv)
                hsv[1] = (hsv[1] * 1.18f).coerceIn(0.32f, 0.85f)
                hsv[2] = hsv[2].coerceIn(0.60f, 0.88f)
                Color.HSVToColor(hsv)
            } else if (neutralW > 1.2f) {
                if (isLightBase) {
                    Color.rgb(112, 116, 126)
                } else {
                    val avgR = (neutralR / neutralW).toInt().coerceIn(0, 255)
                    val avgG = (neutralG / neutralW).toInt().coerceIn(0, 255)
                    val avgB = (neutralB / neutralW).toInt().coerceIn(0, 255)
                    Color.rgb((avgR * 0.55f).toInt(), (avgG * 0.55f).toInt(), (avgB * 0.60f).toInt())
                }
            } else {
                null
            }
        }

        private fun drawEdgeGlow(
            canvas: android.graphics.Canvas,
            cx: Float,
            cy: Float,
            rx: Float,
            ry: Float,
            color: Int,
            peakAlpha: Int,
            paint: Paint
        ) {
            if (rx <= 1f || ry <= 1f || peakAlpha <= 0) return
            val r = Color.red(color)
            val g = Color.green(color)
            val b = Color.blue(color)
            val baseR = 100f
            paint.shader = android.graphics.RadialGradient(
                0f, 0f, baseR,
                intArrayOf(
                    Color.argb(peakAlpha, r, g, b),
                    Color.argb((peakAlpha * 0.62f).toInt(), r, g, b),
                    Color.argb((peakAlpha * 0.24f).toInt(), r, g, b),
                    Color.argb((peakAlpha * 0.05f).toInt(), r, g, b),
                    Color.argb(0, r, g, b)
                ),
                floatArrayOf(0f, 0.26f, 0.54f, 0.78f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )
            canvas.save()
            canvas.translate(cx, cy)
            canvas.scale(rx / baseR, ry / baseR)
            canvas.drawCircle(0f, 0f, baseR, paint)
            canvas.restore()
        }

        private fun extractFaithfulEdgeColor(
            pixels: IntArray,
            size: Int,
            xStart: Int,
            yStart: Int,
            xEnd: Int,
            yEnd: Int
        ): Int {
            val rSum = FloatArray(14)
            val gSum = FloatArray(14)
            val bSum = FloatArray(14)
            val wSum = FloatArray(14)
            val hsv = FloatArray(3)

            for (y in yStart until yEnd) {
                val row = y * size
                for (x in xStart until xEnd) {
                    val c = pixels[row + x]
                    val r = Color.red(c)
                    val g = Color.green(c)
                    val b = Color.blue(c)
                    Color.RGBToHSV(r, g, b, hsv)
                    val sat = hsv[1]
                    val v = hsv[2]

                    val bucket: Int
                    val weight: Float
                    when {
                        v < 0.18f || (v < 0.24f && sat < 0.30f) -> {
                            bucket = 12
                            weight = 1.05f
                        }
                        sat < 0.16f -> {
                            bucket = 13
                            weight = 1.0f
                        }
                        else -> {
                            bucket = (hsv[0] / 30f).toInt().coerceIn(0, 11)
                            weight = 1.0f + sat * 0.35f
                        }
                    }

                    rSum[bucket] += r * weight
                    gSum[bucket] += g * weight
                    bSum[bucket] += b * weight
                    wSum[bucket] += weight
                }
            }

            var winner = 12
            var bestW = -1f
            for (i in 0 until 14) {
                if (wSum[i] > bestW) {
                    bestW = wSum[i]
                    winner = i
                }
            }

            if (bestW <= 0.001f) return Color.rgb(24, 24, 28)

            val avgR = (rSum[winner] / bestW).toInt().coerceIn(0, 255)
            val avgG = (gSum[winner] / bestW).toInt().coerceIn(0, 255)
            val avgB = (bSum[winner] / bestW).toInt().coerceIn(0, 255)

            if (winner < 12) {
                Color.RGBToHSV(avgR, avgG, avgB, hsv)
                if (hsv[1] > 0.18f && hsv[2] > 0.22f) {
                    hsv[1] = (hsv[1] * 1.08f).coerceAtMost(0.88f)
                    hsv[2] = (hsv[2] * 1.03f).coerceAtMost(0.95f)
                }
                return Color.HSVToColor(hsv)
            }
            return Color.rgb(avgR, avgG, avgB)
        }

        private fun blendRgb(c1: Int, c2: Int, ratio: Float): Int {
            val t = ratio.coerceIn(0f, 1f)
            val inv = 1f - t
            val r = (Color.red(c1) * inv + Color.red(c2) * t).toInt().coerceIn(0, 255)
            val g = (Color.green(c1) * inv + Color.green(c2) * t).toInt().coerceIn(0, 255)
            val b = (Color.blue(c1) * inv + Color.blue(c2) * t).toInt().coerceIn(0, 255)
            return Color.rgb(r, g, b)
        }

        private fun adjustSculptTone(
            color: Int,
            satMult: Float,
            valMult: Float,
            hueShiftDeg: Float = 0f,
            minVal: Float = 0.05f,
            maxVal: Float = 0.94f
        ): Int {
            val hsv = FloatArray(3)
            Color.colorToHSV(color, hsv)
            if (hsv[1] > 0.08f) {
                hsv[0] = (hsv[0] + hueShiftDeg + 360f) % 360f
                hsv[1] = (hsv[1] * satMult).coerceIn(0.12f, 0.90f)
            }
            hsv[2] = (hsv[2] * valMult).coerceIn(minVal, maxVal)
            return Color.HSVToColor(hsv)
        }

        private fun drawSoftMeshBlob(
            canvas: android.graphics.Canvas,
            cx: Float,
            cy: Float,
            radius: Float,
            color: Int,
            peakAlpha: Int,
            paint: Paint
        ) {
            val r = Color.red(color)
            val g = Color.green(color)
            val b = Color.blue(color)
            paint.shader = android.graphics.RadialGradient(
                cx, cy, radius.coerceAtLeast(1f),
                intArrayOf(
                    Color.argb(peakAlpha, r, g, b),
                    Color.argb((peakAlpha * 0.72f).toInt(), r, g, b),
                    Color.argb((peakAlpha * 0.34f).toInt(), r, g, b),
                    Color.argb((peakAlpha * 0.09f).toInt(), r, g, b),
                    Color.argb(0, r, g, b)
                ),
                floatArrayOf(0f, 0.28f, 0.56f, 0.80f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius, paint)
        }



        private fun startMusicTransition(newArt: Bitmap) {
            musicAnimator?.cancel()
            musicGlowAnimator?.cancel()
            val tier = getPowerSaveTier()

            var oldFadingToRecycle: Bitmap? = null
            synchronized(renderLock) {
                if (activeMusicBitmap != null) {
                    oldFadingToRecycle = fadingMusicBitmap
                    fadingMusicBitmap = activeMusicBitmap
                    fadingMusicBlurredNode = activeMusicBlurredNode
                    fadingMusicGlows = activeMusicGlows
                }
                activeMusicBitmap = newArt
                activeMusicBlurredNode = null
                activeMusicGlows = emptyList()
            }
            oldFadingToRecycle?.recycle()

            val animDuration = when (tier) {
                2 -> 280L
                1 -> 550L
                else -> 1000L
            }

            musicAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = animDuration
                interpolator = android.view.animation.DecelerateInterpolator(1.5f)
                addUpdateListener {
                    musicTransitionProgress = it.animatedValue as Float
                    if (musicTransitionProgress == 1f) {
                        var toRecycle: Bitmap? = null
                        synchronized(renderLock) {
                            toRecycle = fadingMusicBitmap
                            fadingMusicBitmap = null
                            fadingMusicBlurredNode?.discardDisplayList()
                            fadingMusicBlurredNode = null
                            fadingMusicGlows = emptyList()
                        }
                        toRecycle?.recycle()
                    }
                    drawFrame()
                }
                start()
            }

            // ✨ Barrido suave de los halos al cambiar de canción (estilo píldora One UI)
            if (configMusicBgStyle != "blur" && tier < 2 && isVisible) {
                musicGlowProgress = 0f
                musicGlowAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = if (tier == 1) 1750L else 2800L
                    interpolator = android.view.animation.LinearInterpolator()
                    addUpdateListener {
                        musicGlowProgress = it.animatedValue as Float
                        drawFrame()
                    }
                    start()
                }
            } else {
                musicGlowProgress = 1f
            }
        }

        private fun stopMusicTransition() {
            if (activeMusicBitmap == null && fadingMusicBitmap == null) return
            musicAnimator?.cancel()
            musicGlowAnimator?.cancel()
            musicGlowProgress = 1f

            // Clear music state immediately when off-screen instead of running a hidden 1s animator.
            if (!isVisible) {
                var oldActive: Bitmap? = null
                var oldFading: Bitmap? = null
                synchronized(renderLock) {
                    oldActive = activeMusicBitmap
                    oldFading = fadingMusicBitmap
                    activeMusicBitmap = null
                    fadingMusicBitmap = null
                    activeMusicBlurredNode?.discardDisplayList()
                    activeMusicBlurredNode = null
                    fadingMusicBlurredNode?.discardDisplayList()
                    fadingMusicBlurredNode = null
                    activeMusicGlows = emptyList()
                    fadingMusicGlows = emptyList()
                }
                oldActive?.takeIf { !it.isRecycled }?.recycle()
                if (oldFading !== oldActive) oldFading?.takeIf { !it.isRecycled }?.recycle()
                musicTransitionProgress = 0f
                return
            }

            val tier = getPowerSaveTier()

            var oldFadingToRecycle: Bitmap? = null
            var hasFadingNow = false
            synchronized(renderLock) {
                if (activeMusicBitmap != null) {
                    oldFadingToRecycle = fadingMusicBitmap
                    fadingMusicBitmap = activeMusicBitmap
                    fadingMusicBlurredNode?.discardDisplayList()
                    fadingMusicBlurredNode = activeMusicBlurredNode
                    fadingMusicGlows = activeMusicGlows
                    activeMusicBitmap = null
                    activeMusicBlurredNode = null
                    activeMusicGlows = emptyList()
                }
                hasFadingNow = fadingMusicBitmap != null
            }
            oldFadingToRecycle?.takeIf { !it.isRecycled }?.recycle()
            if (!hasFadingNow) {
                musicTransitionProgress = 0f
                drawFrame()
                return
            }

            val animDuration = when (tier) {
                2 -> 280L
                1 -> 550L
                else -> 1000L
            }

            musicAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
                duration = animDuration
                interpolator = android.view.animation.DecelerateInterpolator(1.5f)
                addUpdateListener {
                    musicTransitionProgress = it.animatedValue as Float
                    if (musicTransitionProgress == 0f) {
                        var toRecycle: Bitmap? = null
                        synchronized(renderLock) {
                            toRecycle = fadingMusicBitmap
                            fadingMusicBitmap = null
                            fadingMusicBlurredNode?.discardDisplayList()
                            fadingMusicBlurredNode = null
                            fadingMusicGlows = emptyList()
                        }
                        toRecycle?.takeIf { !it.isRecycled }?.recycle()
                    }
                    drawFrame()
                }
                start()
            }
        }

        private fun getHomeBlurNode(bitmap: Bitmap): android.graphics.RenderNode? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || bitmap.isRecycled) return null
            val expectedW = screenWidth.toInt().coerceAtLeast(1)
            val expectedH = screenHeight.toInt().coerceAtLeast(1)
            val existing = homeBlurredNode
            if (existing == null || !existing.hasDisplayList() || existing.width != expectedW || existing.height != expectedH) {
                val node = android.graphics.RenderNode("homeBlurNode")
                node.setPosition(0, 0, expectedW, expectedH)
                val blurEffect = android.graphics.RenderEffect.createBlurEffect(60f, 60f, android.graphics.Shader.TileMode.CLAMP)
                node.setRenderEffect(blurEffect)

                val canvas = node.beginRecording()
                val cleanPaint = Paint().apply { isFilterBitmap = true }
                drawBitmapCenterCrop(canvas, bitmap, expectedW.toFloat(), expectedH.toFloat(), cleanPaint)
                node.endRecording()
                homeBlurredNode = node
            }
            return homeBlurredNode
        }

        private fun settleUnlockedState(triggerPendingWeather: Boolean) {
            mainHandler.removeCallbacks(unlockSettlementWatchdog)
            wakeAnimator?.cancel()
            rippleAnimator?.cancel()
            unlockAnimator?.cancel()
            wakeProgress = 1f
            rippleProgress = 1f
            unlockProgress = 1f

            if (triggerPendingWeather) {
                tryTriggerPendingHomeWeather()
            }
            if (isVisible) {
                drawFrame(immediate = true)
            }
        }

        private fun tryTriggerPendingHomeWeather() {
            val kgm = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
            if (!isVisible || kgm.isKeyguardLocked || currentWallpaperZoom > 0.20f) return
            if (unlockAnimator?.isRunning == true || unlockProgress < 0.999f) return

            val cameFromApp = wasZoomedByApp
            wasZoomedByApp = false

            if (weatherPendingAfterUnlock) {
                weatherPendingAfterUnlock = false
                startWeatherAnimation(slowMoOnly = true)
            } else if (cameFromApp) {
                drawFrame(immediate = true)
            }
        }

        override fun onZoomChanged(zoom: Float) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                super.onZoomChanged(zoom)
            }
            currentWallpaperZoom = zoom
            val now = android.os.SystemClock.elapsedRealtime()

            if (zoom > 0.25f) {
                wasZoomedByApp = true
                if (weatherAnimator?.isRunning == true && (now - weatherAnimStartElapsedMs) < 750L) {
                    weatherAnimator?.cancel()
                    weatherPendingAfterUnlock = true
                    weatherFadeInAlpha = 0f
                    weatherVirtualProgress = 0f
                }
            } else if (zoom <= 0.20f) {
                val kgm = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
                if (isVisible && !kgm.isKeyguardLocked) {
                    if ((hasUnlockedSinceScreenOff || wasZoomedByApp) &&
                        unlockAnimator?.isRunning != true &&
                        unlockProgress < 0.999f
                    ) {
                        settleUnlockedState(triggerPendingWeather = false)
                    }
                    tryTriggerPendingHomeWeather()
                }
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            val now = android.os.SystemClock.elapsedRealtime()

            if (visible) {
                refreshAccentColor()
                checkBatteryAlert()
                checkAndApplyScheduledWallpapers(allowFade = false)
                if (isPreview) {
                    hasUnlockedSinceScreenOff = true
                    wakeProgress = 1f
                    rippleProgress = 1f
                    unlockProgress = 1f
                    weatherVirtualProgress = 1f
                    weatherFadeInAlpha = 1f
                    weatherPendingAfterUnlock = false
                    drawFrame(immediate = true)
                    return
                }
                val kgm = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
                if (kgm.isKeyguardLocked) {
                    // Self-heal check in case a media session ended silently during Doze.
                    if (isMusicEnabled && (activeMusicBitmap != null || fadingMusicBitmap != null)) {
                        requestMusicSync(verifyOnly = true)
                    }
                    mainHandler.removeCallbacks(unlockSettlementWatchdog)
                    val animsRunning = wakeAnimator?.isRunning == true || rippleAnimator?.isRunning == true
                    when {
                        wakeProgress == 0f -> startWakeUpAnimation()
                        !animsRunning && (wakeProgress < 0.999f || rippleProgress < 0.999f) -> resumeWakeUpAnimation()
                        else -> drawFrame(immediate = true)
                    }
                } else {
                    val unlockRunning = unlockAnimator?.isRunning == true
                    if (hasUnlockedSinceScreenOff || wasZoomedByApp) {
                        if (!unlockRunning && (unlockProgress < 0.999f || wakeProgress < 0.999f || rippleProgress < 0.999f)) {
                            settleUnlockedState(triggerPendingWeather = false)
                        }
                        tryTriggerPendingHomeWeather()
                        drawFrame(immediate = true)
                    } else if (!unlockRunning && unlockProgress < 0.999f) {
                        // ✨ Protección ante carrera con ACTION_USER_PRESENT o dispositivos sin bloqueo
                        mainHandler.removeCallbacks(unlockSettlementWatchdog)
                        mainHandler.postDelayed(unlockSettlementWatchdog, 220L)
                        drawFrame(immediate = true)
                    } else {
                        drawFrame(immediate = true)
                    }
                }
            } else {
                lastHiddenElapsedMs = now
                mainHandler.removeCallbacks(unlockSettlementWatchdog)
                isDraggingHorizontally = false
                lastTouchDragCheckStartMs = 0L

                val wasUnlocking = unlockAnimator?.isRunning == true
                wakeAnimator?.cancel()
                rippleAnimator?.cancel()
                unlockAnimator?.cancel()
                musicGlowAnimator?.cancel()
                musicGlowProgress = 1f

                // ✨ Si una app tapa el fondo en pleno desbloqueo, asentamos a 1f para evitar congelamientos
                if (hasUnlockedSinceScreenOff || wasUnlocking) {
                    wakeProgress = 1f
                    rippleProgress = 1f
                    unlockProgress = 1f
                }

                if (weatherAnimator?.isRunning == true) {
                    weatherAnimator?.cancel()
                    if ((now - weatherAnimStartElapsedMs) < 750L) {
                        weatherPendingAfterUnlock = true
                        weatherVirtualProgress = 0f
                        weatherFadeInAlpha = 0f
                    } else {
                        weatherVirtualProgress = 1f
                        weatherFadeInAlpha = 1f
                        weatherPendingAfterUnlock = false
                    }
                }
            }
        }

        private fun prepareWeatherForUnlock() {
            weatherAnimator?.cancel()
            stormCacheValid = false
            ambientCacheFrozen = false

            val shouldAnimate = configWeatherUnlockAnim &&
                    getPowerSaveTier() < 2 &&
                    activeWeatherShaderType != "Desactivado" &&
                    cachedWeatherShader != null

            if (shouldAnimate) {
                weatherVirtualProgress = 0f
                weatherFadeInAlpha = 0f
                weatherPendingAfterUnlock = true
            } else {
                weatherVirtualProgress = 1f
                weatherFadeInAlpha = 1f
                weatherPendingAfterUnlock = false
            }
        }

        private fun startWakeUpAnimation() {
            chargingSystem.onScreenWakeWhileCharging()
            wakeAnimator?.cancel()
            rippleAnimator?.cancel()

            val tier = getPowerSaveTier()
            val batterySaving = isBatterySavingActive()
            val effectiveWakeDuration = if (batterySaving) (configWakeDuration * 0.65f).toLong() else configWakeDuration
            val effectiveWakeType = if (tier == 2) "Fundido suave (Soft Drop)" else configWakeType

            val curActiveMusic = activeMusicBitmap?.takeIf { !it.isRecycled }
            val curFadingMusic = fadingMusicBitmap?.takeIf { !it.isRecycled }
            val isMusicCoveringNow = isMusicEnabled &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    curActiveMusic != null &&
                    (musicTransitionProgress >= 0.999f || curFadingMusic != null)

            val isGoofyWake = isGoofyWakeType(effectiveWakeType) && !isMusicCoveringNow
            val useLiquidLensCurve = (effectiveWakeType == "Lente Líquida (Liquid Lens)" ||
                    effectiveWakeType == "Amanecer OLED (Luma Bloom)" ||
                    effectiveWakeType == "Cristal Estriado (Fluted Glass)") && !isMusicCoveringNow
            val finalWakeDuration = if (isMusicCoveringNow) {
                kotlin.math.min(effectiveWakeDuration, 1200L)
            } else {
                effectiveWakeDuration
            }

            wakeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = finalWakeDuration
                interpolator = when {
                    isGoofyWake -> android.view.animation.LinearInterpolator()
                    useLiquidLensCurve -> android.view.animation.DecelerateInterpolator(1.35f)
                    else -> android.view.animation.DecelerateInterpolator(2.5f)
                }
                addUpdateListener { wakeProgress = it.animatedValue as Float; drawFrame() }
                start()
            }
            if (!isMusicCoveringNow && effectiveWakeType == "Onda de Partículas (Pixel Ripple)") {
                val effectiveRippleDuration = if (batterySaving) kotlin.math.min(configRippleDuration, 1300L) else configRippleDuration
                rippleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = effectiveRippleDuration
                    interpolator = android.view.animation.DecelerateInterpolator(1.5f)
                    addUpdateListener { rippleProgress = it.animatedValue as Float; drawFrame() }
                    start()
                }
            } else {
                rippleProgress = 1f
            }
        }

        private fun resumeWakeUpAnimation() {
            val tier = getPowerSaveTier()
            val batterySaving = isBatterySavingActive()
            val effectiveWakeDuration = if (batterySaving) (configWakeDuration * 0.65f).toLong() else configWakeDuration
            val effectiveWakeType = if (tier == 2) "Fundido suave (Soft Drop)" else configWakeType

            val curActiveMusic = activeMusicBitmap?.takeIf { !it.isRecycled }
            val curFadingMusic = fadingMusicBitmap?.takeIf { !it.isRecycled }
            val isMusicCoveringNow = isMusicEnabled &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    curActiveMusic != null &&
                    (musicTransitionProgress >= 0.999f || curFadingMusic != null)

            val isGoofyWake = isGoofyWakeType(effectiveWakeType) && !isMusicCoveringNow
            val useLiquidLensCurve = (effectiveWakeType == "Lente Líquida (Liquid Lens)" ||
                    effectiveWakeType == "Amanecer OLED (Luma Bloom)" ||
                    effectiveWakeType == "Cristal Estriado (Fluted Glass)") && !isMusicCoveringNow
            val finalWakeDuration = if (isMusicCoveringNow) {
                kotlin.math.min(effectiveWakeDuration, 1200L)
            } else {
                effectiveWakeDuration
            }

            if (wakeProgress < 0.999f && wakeAnimator?.isRunning != true) {
                val startW = wakeProgress.coerceIn(0f, 1f)
                val remWakeMs = (finalWakeDuration * (1f - startW)).toLong().coerceAtLeast(180L)
                wakeAnimator = ValueAnimator.ofFloat(startW, 1f).apply {
                    duration = remWakeMs
                    interpolator = when {
                        isGoofyWake -> android.view.animation.LinearInterpolator()
                        useLiquidLensCurve -> android.view.animation.DecelerateInterpolator(1.35f)
                        else -> android.view.animation.DecelerateInterpolator(2.0f)
                    }
                    addUpdateListener { wakeProgress = it.animatedValue as Float; drawFrame() }
                    start()
                }
            }

            if (!isMusicCoveringNow && effectiveWakeType == "Onda de Partículas (Pixel Ripple)") {
                if (rippleProgress < 0.999f && rippleAnimator?.isRunning != true) {
                    val startR = rippleProgress.coerceIn(0f, 1f)
                    val effectiveRippleDuration = if (batterySaving) kotlin.math.min(configRippleDuration, 1300L) else configRippleDuration
                    val remRippleMs = (effectiveRippleDuration * (1f - startR)).toLong().coerceAtLeast(220L)
                    rippleAnimator = ValueAnimator.ofFloat(startR, 1f).apply {
                        duration = remRippleMs
                        interpolator = android.view.animation.DecelerateInterpolator(1.5f)
                        addUpdateListener { rippleProgress = it.animatedValue as Float; drawFrame() }
                        start()
                    }
                }
            } else {
                rippleProgress = 1f
            }
        }

        private fun startUnlockAnimation() {
            unlockAnimator?.cancel()
            val tier = getPowerSaveTier()
            val effectiveUnlockDuration = if (isBatterySavingActive()) (configUnlockDuration * 0.65f).toLong() else configUnlockDuration
            val effectiveTransitionType = if (tier == 2) "Crossfade Normal" else configTransitionType
            val isGoofyUnlock = isGoofyUnlockType(effectiveTransitionType)
            val isLiquidWave = effectiveTransitionType == "Ola de Cristal (Liquid Wave)"
            val isLiquidPulse = effectiveTransitionType == "Pulso de Cristal (Liquid Pulse)"

            unlockAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = effectiveUnlockDuration
                interpolator = when {
                    isGoofyUnlock -> android.view.animation.LinearInterpolator()
                    isLiquidPulse -> android.view.animation.PathInterpolator(0.24f, 0.64f, 0.28f, 1.0f)
                    isLiquidWave -> android.view.animation.DecelerateInterpolator(1.35f)
                    else -> android.view.animation.DecelerateInterpolator(1.6f)
                }
                addUpdateListener {
                    unlockProgress = it.animatedValue as Float
                    if (weatherPendingAfterUnlock && isVisible && currentWallpaperZoom < 0.25f && unlockProgress >= 0.92f) {
                        weatherPendingAfterUnlock = false
                        startWeatherAnimation(slowMoOnly = false)
                    }
                    drawFrame()
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        if (weatherPendingAfterUnlock && isVisible && currentWallpaperZoom < 0.25f && unlockProgress >= 0.99f) {
                            weatherPendingAfterUnlock = false
                            startWeatherAnimation(slowMoOnly = false)
                        }
                    }
                })
                start()
            }
        }

        private fun startWeatherAnimation(slowMoOnly: Boolean = false) {
            weatherAnimator?.cancel()
            stormCacheValid = false
            ambientCacheFrozen = false
            if (activeWeatherShaderType == "Desactivado" || cachedWeatherShader == null) return

            if (!configWeatherUnlockAnim || getPowerSaveTier() >= 2) {
                weatherVirtualProgress = 1f
                weatherFadeInAlpha = 1f
                drawFrame()
                return
            }

            weatherAnimStartElapsedMs = android.os.SystemClock.elapsedRealtime()
            weatherVirtualProgress = if (slowMoOnly) 0.55f else 0f
            weatherFadeInAlpha = 0f

            weatherAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (slowMoOnly) 1500L else 2500L
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener {
                    val raw = it.animatedValue as Float
                    if (slowMoOnly) {
                        val f = (raw / 0.12f).coerceIn(0f, 1f)
                        weatherFadeInAlpha = f * f * (3f - 2f * f)
                        val inv = 1f - raw
                        val decel = 1f - inv * inv
                        weatherVirtualProgress = 0.55f + 0.45f * decel
                    } else {
                        val f = (raw / 0.08f).coerceIn(0f, 1f)
                        weatherFadeInAlpha = f * f * (3f - 2f * f)
                        weatherVirtualProgress = computeWeatherVirtualProgress(raw)
                    }
                    drawFrame()
                }
                start()
            }
        }

        private fun computeWeatherVirtualProgress(raw: Float): Float {
            return if (raw <= 0.4f) {
                (raw / 0.4f) * (2f / 3f)
            } else {
                val q = (raw - 0.4f) / 0.6f
                val inv = 1f - q
                val decel = 1f - inv * inv * inv
                (2f / 3f) + (1f / 3f) * decel
            }
        }

        override fun onDestroy() {
            isEngineDestroyed = true
            isSurfaceReady = false
            frameRequested.set(false)

            // ✨ Detenemos el hilo de render limpiamente ANTES de reciclar bitmaps
            renderHandler?.removeCallbacksAndMessages(null)
            renderHandler?.post {

            }
            renderThread?.quitSafely()
            try { renderThread?.join(300L) } catch (_: Exception) {}
            renderThread = null
            renderHandler = null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                thermalListener?.let { listener ->
                    try {
                        val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
                        pm.removeThermalStatusListener(listener)
                    } catch (_: Exception) {}
                }
                thermalListener = null
            }

            super.onDestroy()
            try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
            try { unregisterReceiver(musicReceiver) } catch (_: Exception) {}
            getSharedPreferences("WallpaperPrefs", Context.MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(prefsListener)
            wakeAnimator?.cancel(); rippleAnimator?.cancel(); unlockAnimator?.cancel(); musicAnimator?.cancel(); weatherAnimator?.cancel()
            musicGlowAnimator?.cancel()
            musicLoadSeq.incrementAndGet()
            wallpaperLoadSeq.incrementAndGet()
            synchronized(renderLock) {
                activeMusicGlows = emptyList()
                fadingMusicGlows = emptyList()
                goofyTransitions.release()
                cachedLockShaderBmp = null
                cachedLockBmpShader = null
                cachedHomeShaderBmp = null
                cachedHomeBmpShader = null
                weatherHomeShader = null
                lastWeatherHomeBmp = null
                homeBlurredNode?.discardDisplayList(); homeBlurredNode = null
                activeMusicBlurredNode?.discardDisplayList(); activeMusicBlurredNode = null
                fadingMusicBlurredNode?.discardDisplayList(); fadingMusicBlurredNode = null
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    chargingRefractNode?.setRenderEffect(null)
                }
                chargingRefractNode?.discardDisplayList(); chargingRefractNode = null
                stormSkyCacheNode?.discardDisplayList(); stormSkyCacheNode = null
                stormCacheValid = false
                ambientWeatherNode?.discardDisplayList(); ambientWeatherNode = null
                drsWeatherNode?.discardDisplayList(); drsWeatherNode = null
                ambientCacheFrozen = false
                lockBitmap?.recycle(); lockBitmap = null
                homeBitmap?.recycle(); homeBitmap = null
                fadingLockBitmap = null; fadingHomeBitmap = null
                activeMusicBitmap?.recycle(); activeMusicBitmap = null
                fadingMusicBitmap?.recycle(); fadingMusicBitmap = null
            }
            chargingSystem.destroy()
            activeEngines.remove(this)
            isParallaxAnimating = false
            mainHandler.removeCallbacks(rotationRedrawRunnable)
            mainHandler.removeCallbacks(unlockSettlementWatchdog)
            android.view.Choreographer.getInstance().removeFrameCallback(parallaxFrameCallback)
            if (isTimeReceiverRegistered) {
                try { unregisterReceiver(timeTickReceiver) } catch (_: Exception) {}
                isTimeReceiverRegistered = false
            }
            isScheduleFading = false
            android.view.Choreographer.getInstance().removeFrameCallback(scheduleFadeCallback)
        }

        // ✨ BLOQUE 3: Curva suave y cortita (9% arriba y 11% abajo)
        private val SMOOTH_MASK_COLORS = intArrayOf(
            Color.argb(0, 0, 0, 0),
            Color.argb(18, 0, 0, 0),
            Color.argb(85, 0, 0, 0),
            Color.argb(185, 0, 0, 0),
            Color.argb(255, 0, 0, 0),
            Color.argb(255, 0, 0, 0),
            Color.argb(185, 0, 0, 0),
            Color.argb(85, 0, 0, 0),
            Color.argb(18, 0, 0, 0),
            Color.argb(0, 0, 0, 0)
        )

        private val SMOOTH_MASK_POSITIONS = floatArrayOf(
            0.000f, 0.018f, 0.042f, 0.068f, 0.090f,
            0.890f, 0.918f, 0.948f, 0.978f, 1.000f
        )

        private val musicCoverRect = android.graphics.RectF()
        private val musicLayerRect = android.graphics.RectF()
        private val musicLayerPaint = Paint()
        private val musicCleanPaint = Paint(
            Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
        )
        private val musicScrimPaint = Paint()
        private val musicMaskPaint = Paint().apply {
            isAntiAlias = false
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
        }
        private var lastMaskTop = -1f
        private var lastMaskBottom = -1f



        private fun drawMusicEdgeGlows(
            canvas: android.graphics.Canvas,
            glows: List<MusicEdgeGlow>,
            glowProgress: Float,
            currentAlpha: Float
        ) {
            if (glows.isEmpty() || currentAlpha <= 0.005f) return
            val p = glowProgress.coerceIn(0f, 1f)
            val inv = 1f - p

            // ✨ Deslizamiento sedoso con frenado cuadrático (velocidad 0 al llegar al reposo)
            val drift = if (p >= 0.999f) {
                0f
            } else {
                -kotlin.math.cos(p * Math.PI.toFloat() * 1.15f) * inv * inv * 1.65f
            }

            // ✨ Campana de brillo con aterrizaje cúbico invisible (cero corte brusco al terminar)
            val bloom = if (p >= 0.999f) {
                0f
            } else {
                val s = kotlin.math.sin(p * Math.PI.toFloat())
                (s * s * inv * 1.84f).coerceIn(0f, 1f)
            }

            val scaleXBoost = 1f + bloom * 0.24f
            val scaleYBoost = 1f + bloom * 0.45f
            val alphaBoost = 1f + bloom * 0.62f

            for (i in glows.indices) {
                val g = glows[i]
                if (g.rx <= 1f || g.ry <= 1f || g.peakAlpha <= 0) continue

                val cx = if (g.isHorizontalShift) g.baseX + g.shiftAmp * drift else g.baseX
                val cy = if (g.isHorizontalShift) g.baseY else g.baseY + g.shiftAmp * drift
                val rx = g.rx * scaleXBoost
                val ry = g.ry * scaleYBoost

                canvas.save()
                canvas.translate(cx, cy)
                canvas.scale(rx / 100f, ry / 100f)

                // 1) Halo base normal
                musicGlowPaint.shader = g.shader
                musicGlowPaint.alpha = (g.peakAlpha * alphaBoost * currentAlpha).toInt().coerceIn(0, 255)
                canvas.drawCircle(0f, 0f, 100f, musicGlowPaint)

                // 2) Destello luminoso vivo (resalta bien al cambiar y se derrite a 0 en reposo)
                if (bloom > 0.002f) {
                    musicGlowPaint.shader = g.brightShader
                    musicGlowPaint.alpha = ((g.peakAlpha * 1.05f + 52f) * bloom * currentAlpha)
                        .toInt()
                        .coerceIn(0, 255)
                    canvas.drawCircle(0f, 0f, 94f, musicGlowPaint)
                }

                canvas.restore()
            }
            musicGlowPaint.shader = null
        }

        private fun drawMusicLayer(
            canvas: android.graphics.Canvas,
            bmp: Bitmap?,
            blurNode: android.graphics.RenderNode?,
            glows: List<MusicEdgeGlow>,
            glowProgress: Float,
            alpha: Float,
            scaleMod: Float
        ) {
            if (bmp == null || bmp.isRecycled) return
            canvas.save()

            val centerX = screenWidth / 2f
            val centerY = screenHeight / 2f

            val currentAlpha = alpha * wakeProgress
            val baseScale = configWakeZoom - ((configWakeZoom - 1f) * wakeProgress)
            val finalScale = baseScale * scaleMod
            canvas.scale(finalScale, finalScale, centerX, centerY)

            if (blurNode != null && canvas.isHardwareAccelerated) {
                blurNode.alpha = currentAlpha
                canvas.drawRenderNode(blurNode)
            }
            drawMusicEdgeGlows(canvas, glows, glowProgress, currentAlpha)

            val isLandscape = screenWidth > screenHeight
            val baseEdge = if (isLandscape) screenHeight * 0.72f else screenWidth
            val squareSize = (baseEdge * configMusicZoom).toInt().toFloat()
            val squareLeft = ((screenWidth - squareSize) / 2f).toInt().toFloat()
            val squareTop = if (isLandscape) {
                ((screenHeight - squareSize) / 2f).toInt().toFloat()
            } else {
                (screenHeight * 0.12f).toInt().toFloat()
            }
            val squareRight = squareLeft + squareSize
            val squareBottom = squareTop + squareSize

            musicCoverRect.set(squareLeft, squareTop, squareRight, squareBottom)
            musicLayerRect.set(squareLeft - 8f, squareTop - 8f, squareRight + 8f, squareBottom + 8f)

            musicLayerPaint.alpha = (255 * currentAlpha).toInt()
            val layerId = canvas.saveLayer(musicLayerRect, musicLayerPaint)

            canvas.drawBitmap(bmp, null, musicCoverRect, musicCleanPaint)

            if (squareTop != lastMaskTop || squareBottom != lastMaskBottom) {
                lastMaskTop = squareTop
                lastMaskBottom = squareBottom
                val inset = 4f
                musicMaskPaint.shader = android.graphics.LinearGradient(
                    0f, squareTop + inset, 0f, squareBottom - inset,
                    SMOOTH_MASK_COLORS,
                    SMOOTH_MASK_POSITIONS,
                    android.graphics.Shader.TileMode.CLAMP
                )
            }

            canvas.drawRect(musicLayerRect, musicMaskPaint)
            canvas.restoreToCount(layerId)

            val scrimAlpha = (configMusicScrim * 255 * currentAlpha).toInt()
            musicScrimPaint.color = Color.argb(scrimAlpha, 0, 0, 0)
            canvas.drawRect(0f, 0f, screenWidth, screenHeight, musicScrimPaint)

            canvas.restore()
        }


        // ✨ Punto único de disparo (máximo 1 cuadro por VSync en el hilo dedicado)
        private fun drawFrame(immediate: Boolean = false) {
            if (!isSurfaceReady || isEngineDestroyed) return
            if (!immediate && !isVisible && !isPreview) return
            val handler = renderHandler ?: return
            if (immediate) {
                frameRequested.set(false)
                handler.removeCallbacks(renderRunnable)
                handler.post(renderRunnable)
            } else if (frameRequested.compareAndSet(false, true)) {
                handler.post(renderRunnable)
            }
        }

        private fun renderFrameNow() {
            frameRequested.set(false)
            if (isEngineDestroyed || !isSurfaceReady) return
            val holder = surfaceHolder ?: return
            if (!holder.surface.isValid) return

            // Avoid flashing an empty black frame during cold start or Preview while async decode is in flight.
            if (screenWidth > 0f && screenHeight > 0f) {
                val hasRequiredBitmap = synchronized(renderLock) {
                    val needsHomeNow = unlockProgress >= 0.999f
                    val needsLockNow = unlockProgress <= 0.001f && wakeProgress > 0.001f
                    val hasHome = homeBitmap?.takeIf { !it.isRecycled } != null
                    val hasLock = lockBitmap?.takeIf { !it.isRecycled } != null
                    val hasMusic = isMusicEnabled && (
                        activeMusicBitmap?.takeIf { !it.isRecycled } != null ||
                            fadingMusicBitmap?.takeIf { !it.isRecycled } != null
                    )
                    when {
                        needsHomeNow -> hasHome
                        needsLockNow -> hasLock || hasMusic
                        else -> wakeProgress <= 0.001f || hasHome || hasLock || hasMusic
                    }
                }
                if (!hasRequiredBitmap) return
            }

            var canvas: android.graphics.Canvas? = null
            try {
                // ✨ FUERA de renderLock: si SurfaceFlinger tarda al despertar, JAMÁS bloquea el Main Thread
                canvas = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    try {
                        holder.lockHardwareCanvas()
                    } catch (_: Exception) {
                        holder.lockCanvas()
                    }
                } else {
                    holder.lockCanvas()
                }
                if (canvas != null) {
                    synchronized(renderLock) {
                        if (!isEngineDestroyed && isSurfaceReady) {
                            drawContentOnRenderThread(canvas)
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("PaliwallsRender", "Error dibujando frame: ${e.message}")
            } finally {
                if (canvas != null) {
                    try {
                        holder.unlockCanvasAndPost(canvas)
                    } catch (_: Exception) {}
                }
            }
        }

// 👇 AQUÍ EMPIEZA LA PARTE 2: private fun drawContentOnRenderThread(it: android.graphics.Canvas)

        private fun drawContentOnRenderThread(it: android.graphics.Canvas) {
            // ✨ Sincroniza al vuelo si el canvas ya rotó antes de terminar onSurfaceChanged
            val cw = it.width.toFloat()
            val ch = it.height.toFloat()
            if (cw <= 0f || ch <= 0f) return

            val sw = it.width
            val sh = it.height
            if (cw != screenWidth || ch != screenHeight) {
                screenWidth = cw
                screenHeight = ch
                chargingSystem.setScreenSize(cw, ch, getCurrentDisplayRotation())
                if (sw != lastHandledResizeW || sh != lastHandledResizeH) {
                    mainHandler.removeCallbacks(rotationRedrawRunnable)
                    mainHandler.post { handleSurfaceResize(sw, sh) }
                }
            }

            val tier = getPowerSaveTier()
            val isThermalHot = isThermalSevere()

            val skipChargingRefract = tier >= 1 || isThermalHot || cachedIsTablet
            if (!isRecordingChargingRefract &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                it.isHardwareAccelerated &&
                chargingSystem.needsSceneRefraction(skipChargingRefract)
            ) {
                val w = it.width
                val h = it.height
                if (w > 0 && h > 0) {
                    val node = chargingRefractNode ?: android.graphics.RenderNode("PaliwallsChargingRefract").also { newNode ->
                        chargingRefractNode = newNode
                    }
                    node.setPosition(0, 0, w, h)
                    val rec = node.beginRecording(w, h)
                    isRecordingChargingRefract = true
                    try {
                        drawContentOnRenderThread(rec)
                    } finally {
                        isRecordingChargingRefract = false
                        node.endRecording()
                    }
                    node.setRenderEffect(chargingSystem.buildSceneRefractionEffect())
                    it.drawRenderNode(node)
                    return
                }
            } else if (!isRecordingChargingRefract && chargingRefractNode != null) {
                // Reclaim full-resolution RenderNode display list immediately once charging refraction ends.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    chargingRefractNode?.setRenderEffect(null)
                }
                chargingRefractNode?.discardDisplayList()
                chargingRefractNode = null
            }

            it.drawColor(Color.BLACK)
            val centerX = screenWidth / 2f
            val centerY = screenHeight / 2f


            val effectiveWakeType = if (tier == 2) "Fundido suave (Soft Drop)" else configWakeType
            val effectiveTransitionType = if (tier == 2) "Crossfade Normal" else configTransitionType
            val isGoofyUnlockActive = isGoofyUnlockType(effectiveTransitionType) &&
                    unlockProgress > 0.001f &&
                    unlockProgress < 0.999f
            val effectiveWakeDensity = when {
                isThermalHot -> configWakeParticleDensity * 0.52f
                tier == 1 -> configWakeParticleDensity * 0.65f
                else -> configWakeParticleDensity
            }
            val effectiveUnlockDensity = when {
                isThermalHot -> configUnlockParticleDensity * 0.52f
                tier == 1 -> configUnlockParticleDensity * 0.65f
                else -> configUnlockParticleDensity
            }

            if (unlockProgress < 1f && !isGoofyUnlockActive) {
                val curActiveMusic = activeMusicBitmap?.takeIf { !it.isRecycled }
                val curFadingMusic = fadingMusicBitmap?.takeIf { !it.isRecycled }

                val isMusicFullyCovering = isMusicEnabled &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                        it.isHardwareAccelerated &&
                        curActiveMusic != null &&
                        (musicTransitionProgress >= 0.999f || curFadingMusic != null)

                if (!isMusicFullyCovering) {
                    lockBitmap?.takeIf { !it.isRecycled }?.let { bitmap ->


                        val effectiveLockDim = getEffectiveLockDimAmount()
                        var lockDimAppliedInShader = false

                        val isGoofyWake = isGoofyWakeType(effectiveWakeType)
                        it.save()
                        val scale = if (isGoofyWake && wakeProgress < 0.999f) {
                            1f
                        } else {
                            configWakeZoom - ((configWakeZoom - 1f) * wakeProgress)
                        }
                        it.scale(scale, scale, centerX, centerY)

                        val oldLock = fadingLockBitmap?.takeIf { !it.isRecycled }
                        val isLockScheduleFading = oldLock != null && lockCrossfadeProgress < 0.999f

                        val isRipple = effectiveWakeType == "Onda de Partículas (Pixel Ripple)"
                        val isLiquidLens = effectiveWakeType == "Lente Líquida (Liquid Lens)"
                        val isLumaBloom = effectiveWakeType.contains("Luma Bloom", ignoreCase = true) ||
                                effectiveWakeType.contains("Amanecer OLED", ignoreCase = true)
                        val isFlutedGlass = effectiveWakeType.contains("Fluted Glass", ignoreCase = true) ||
                                effectiveWakeType.contains("Cristal Estriado", ignoreCase = true)
                        if (isGoofyWake && wakeProgress < 0.999f) {
                            computeCenterCropMatrix(bitmap, screenWidth, screenHeight, goofyLockMatrix)
                            goofyTransitions.drawWakeBlocks3D(
                                canvas = it,
                                lockBmp = bitmap,
                                lockMatrix = goofyLockMatrix,
                                w = screenWidth,
                                h = screenHeight,
                                progress = wakeProgress
                            )
                        } else if (isRipple && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && wakeRippleShader != null) {
                            if (rippleProgress < 0.999f) {
                                val colorInt = cachedAccentColor

                                wakeRippleShader!!.setFloatUniform("resolution", screenWidth, screenHeight)
                                wakeRippleShader!!.setFloatUniform("origin", centerX, centerY)
                                wakeRippleShader!!.setFloatUniform("progress", rippleProgress)
                                wakeRippleShader!!.setFloatUniform(
                                    "particleColor",
                                    Color.red(colorInt) / 255f,
                                    Color.green(colorInt) / 255f,
                                    Color.blue(colorInt) / 255f,
                                    1f
                                )
                                wakeRippleShader!!.setFloatUniform("density", effectiveWakeDensity)
                                wakeRippleShader!!.setFloatUniform("uDim", effectiveLockDim)

                                paint.shader = wakeRippleShader
                                paint.alpha = 255
                                it.drawRect(0f, 0f, screenWidth, screenHeight, paint)
                                paint.shader = null
                                lockDimAppliedInShader = true
                            } else if (isLockScheduleFading) {
                                paint.alpha = 255
                                drawBitmapCenterCrop(it, oldLock, screenWidth, screenHeight, paint)
                                paint.alpha = (lockCrossfadeProgress * 255).toInt().coerceIn(0, 255)
                                drawBitmapCenterCrop(it, bitmap, screenWidth, screenHeight, paint)
                            } else {
                                paint.alpha = 255
                                drawBitmapCenterCrop(it, bitmap, screenWidth, screenHeight, paint)
                            }
                        } else if (isLiquidLens && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && wakeLiquidLensShader != null) {
                            if (wakeProgress < 0.999f) {
                                val colorInt = cachedAccentColor
                                val glassQuality = if (tier >= 1 || isThermalHot || cachedIsTablet) 0.0f else 1.0f

                                wakeLiquidLensShader!!.setFloatUniform("resolution", screenWidth, screenHeight)
                                wakeLiquidLensShader!!.setFloatUniform("origin", centerX, centerY)
                                wakeLiquidLensShader!!.setFloatUniform("progress", wakeProgress)
                                wakeLiquidLensShader!!.setFloatUniform("intensity", configWakeGlassIntensity)
                                wakeLiquidLensShader!!.setFloatUniform("quality", glassQuality)
                                wakeLiquidLensShader!!.setFloatUniform(
                                    "accentColor",
                                    Color.red(colorInt) / 255f,
                                    Color.green(colorInt) / 255f,
                                    Color.blue(colorInt) / 255f,
                                    1f
                                )
                                wakeLiquidLensShader!!.setFloatUniform("uDim", effectiveLockDim)

                                paint.shader = wakeLiquidLensShader
                                paint.alpha = 255
                                it.drawRect(0f, 0f, screenWidth, screenHeight, paint)
                                paint.shader = null
                                lockDimAppliedInShader = true
                            } else if (isLockScheduleFading) {
                                paint.alpha = 255
                                drawBitmapCenterCrop(it, oldLock, screenWidth, screenHeight, paint)
                                paint.alpha = (lockCrossfadeProgress * 255).toInt().coerceIn(0, 255)
                                drawBitmapCenterCrop(it, bitmap, screenWidth, screenHeight, paint)
                            } else {
                                paint.alpha = 255
                                drawBitmapCenterCrop(it, bitmap, screenWidth, screenHeight, paint)
                            }
                        } else if (isLumaBloom && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && wakeLumaBloomShader != null) {
                            if (wakeProgress < 0.999f) {
                                val bloomQuality = if (tier >= 1 || isThermalHot || cachedIsTablet) 0.0f else 1.0f

                                wakeLumaBloomShader!!.setFloatUniform("resolution", screenWidth, screenHeight)
                                wakeLumaBloomShader!!.setFloatUniform("progress", wakeProgress)
                                wakeLumaBloomShader!!.setFloatUniform("quality", bloomQuality)
                                wakeLumaBloomShader!!.setFloatUniform("uDim", effectiveLockDim)

                                paint.shader = wakeLumaBloomShader
                                paint.alpha = 255
                                it.drawRect(0f, 0f, screenWidth, screenHeight, paint)
                                paint.shader = null
                                lockDimAppliedInShader = true
                            } else if (isLockScheduleFading) {
                                paint.alpha = 255
                                drawBitmapCenterCrop(it, oldLock, screenWidth, screenHeight, paint)
                                paint.alpha = (lockCrossfadeProgress * 255).toInt().coerceIn(0, 255)
                                drawBitmapCenterCrop(it, bitmap, screenWidth, screenHeight, paint)
                            } else {
                                paint.alpha = 255
                                drawBitmapCenterCrop(it, bitmap, screenWidth, screenHeight, paint)
                            }
                        } else if (isFlutedGlass && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && wakeFlutedGlassShader != null) {
                            if (wakeProgress < 0.999f) {
                                val colorInt = cachedAccentColor
                                val glassQuality = if (tier >= 1 || isThermalHot || cachedIsTablet) 0.0f else 1.0f

                                wakeFlutedGlassShader!!.setFloatUniform("resolution", screenWidth, screenHeight)
                                wakeFlutedGlassShader!!.setFloatUniform("progress", wakeProgress)
                                wakeFlutedGlassShader!!.setFloatUniform("intensity", configWakeGlassIntensity)
                                wakeFlutedGlassShader!!.setFloatUniform("quality", glassQuality)
                                wakeFlutedGlassShader!!.setFloatUniform(
                                    "accentColor",
                                    Color.red(colorInt) / 255f,
                                    Color.green(colorInt) / 255f,
                                    Color.blue(colorInt) / 255f,
                                    1f
                                )
                                wakeFlutedGlassShader!!.setFloatUniform("uDim", effectiveLockDim)

                                paint.shader = wakeFlutedGlassShader
                                paint.alpha = 255
                                it.drawRect(0f, 0f, screenWidth, screenHeight, paint)
                                paint.shader = null
                                lockDimAppliedInShader = true
                            } else if (isLockScheduleFading) {
                                paint.alpha = 255
                                drawBitmapCenterCrop(it, oldLock, screenWidth, screenHeight, paint)
                                paint.alpha = (lockCrossfadeProgress * 255).toInt().coerceIn(0, 255)
                                drawBitmapCenterCrop(it, bitmap, screenWidth, screenHeight, paint)
                            } else {
                                paint.alpha = 255
                                drawBitmapCenterCrop(it, bitmap, screenWidth, screenHeight, paint)
                            }
                        } else if (isLockScheduleFading) {
                            paint.alpha = (wakeProgress * 255).toInt()
                            drawBitmapCenterCrop(it, oldLock, screenWidth, screenHeight, paint)
                            paint.alpha = (wakeProgress * lockCrossfadeProgress * 255).toInt().coerceIn(0, 255)
                            drawBitmapCenterCrop(it, bitmap, screenWidth, screenHeight, paint)
                        } else {
                            paint.alpha = (wakeProgress * 255).toInt()
                            drawBitmapCenterCrop(it, bitmap, screenWidth, screenHeight, paint)
                        }
                        it.restore()

                        // ✨ Oscurecimiento del fondo de bloqueo (antes de la capa musical y partículas de carga)
                        if (!lockDimAppliedInShader && effectiveLockDim > 0.005f) {
                            val lockDimAlpha = (effectiveLockDim * 255f).toInt().coerceIn(0, 255)
                            dimPaint.color = Color.argb(lockDimAlpha, 0, 0, 0)
                            it.drawRect(0f, 0f, screenWidth, screenHeight, dimPaint)
                        }
                    }
                }

                if (isMusicEnabled && wakeProgress > 0f) {
                    if (curFadingMusic != null) {
                        val outScale = if (tier == 2) 1f else 1.05f - (0.05f * musicTransitionProgress)
                        val alphaMult = if (curActiveMusic == null) musicTransitionProgress else 1f
                        if (needsMusicNodeRebuild(fadingMusicBlurredNode, curFadingMusic)) {
                            val (node, glows) = createMusicBackground(curFadingMusic)
                            fadingMusicBlurredNode = node
                            fadingMusicGlows = glows
                        }
                        drawMusicLayer(it, curFadingMusic, fadingMusicBlurredNode, fadingMusicGlows, 1f, alphaMult, outScale)
                    }

                    if (curActiveMusic != null) {
                        val inScale = if (tier == 2) 1f else 1.1f - (0.1f * musicTransitionProgress)
                        if (needsMusicNodeRebuild(activeMusicBlurredNode, curActiveMusic)) {
                            val (node, glows) = createMusicBackground(curActiveMusic)
                            activeMusicBlurredNode = node
                            activeMusicGlows = glows
                        }
                        drawMusicLayer(it, curActiveMusic, activeMusicBlurredNode, activeMusicGlows, musicGlowProgress, musicTransitionProgress, inScale)
                    }
                }
            }

            if (unlockProgress > 0f) {
                val effectiveDim = getEffectiveHomeDimAmount()
                if (isGoofyUnlockActive) {
                    val curLock = lockBitmap?.takeIf { !it.isRecycled }
                    val curHome = homeBitmap?.takeIf { !it.isRecycled }
                    if (curLock != null) {
                        computeCenterCropMatrix(curLock, screenWidth, screenHeight, goofyLockMatrix)
                    }
                    if (curHome != null) {
                        computeHomeBitmapMatrix(curHome, goofyHomeMatrix)
                    }
                    goofyTransitions.drawUnlockDoubleCard3D(
                        canvas = it,
                        lockBmp = curLock,
                        homeBmp = curHome,
                        lockMatrix = goofyLockMatrix,
                        homeMatrix = goofyHomeMatrix,
                        w = screenWidth,
                        h = screenHeight,
                        progress = unlockProgress,
                        lockDim = getEffectiveLockDimAmount(),
                        homeDim = effectiveDim
                    )
                } else {
                    // 👇 Aquí adentro va tu bloque original de homeBitmap?.takeIf { ... } y tu dimPaint de Inicio tal cual estaba

                    homeBitmap?.takeIf { !it.isRecycled }?.let { bitmap ->
                        if (bitmap !== lastNotifiedColorBmp) {
                            lastNotifiedColorBmp = bitmap
                            mainHandler.post {
                                if (!isEngineDestroyed) refreshSystemColors()
                            }
                        }

                        it.save()
                        val useParallax =
                            configParallaxEnabled && (launcherSupportsOffsets || configParallaxPageCount > 1)
                        val pZoom = if (useParallax) PARALLAX_ZOOM else 1.0f
                        val scale =
                            (configUnlockZoom - ((configUnlockZoom - 1f) * unlockProgress)) * pZoom
                        it.translate(getParallaxShiftX(), 0f)
                        it.scale(scale, scale, centerX, centerY)

                        val oldHome = fadingHomeBitmap?.takeIf { !it.isRecycled }
                        val isLiveScheduleFading = oldHome != null &&
                                homeCrossfadeProgress < 0.999f && unlockProgress >= 0.999f

                        val isSweep =
                            effectiveTransitionType == "Barrido de Partículas (Pixel Sweep)"
                        val activeGlassShader = when (effectiveTransitionType) {
                            "Ola de Cristal (Liquid Wave)" -> unlockLiquidWaveShader
                            "Pulso de Cristal (Liquid Pulse)" -> unlockLiquidPulseShader
                            else -> null
                        }
                        val useBlur =
                            effectiveTransitionType == "Fundido a Blur (Estilo iOS)" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        val blurNode =
                            if (useBlur && !isLiveScheduleFading) getHomeBlurNode(bitmap) else null

                        if (isLiveScheduleFading) {
                            paint.alpha = 255
                            drawBitmapCenterCrop(it, oldHome, screenWidth, screenHeight, paint)
                            paint.alpha = (homeCrossfadeProgress * 255).toInt().coerceIn(0, 255)
                            drawBitmapCenterCrop(it, bitmap, screenWidth, screenHeight, paint)
                        } else if (isSweep && unlockProgress < 0.999f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && unlockSweepShader != null) {
                            val colorInt = cachedAccentColor
                            unlockSweepShader!!.setFloatUniform(
                                "resolution",
                                screenWidth,
                                screenHeight
                            )
                            unlockSweepShader!!.setFloatUniform("progress", unlockProgress)
                            unlockSweepShader!!.setFloatUniform(
                                "particleColor",
                                Color.red(colorInt) / 255f,
                                Color.green(colorInt) / 255f,
                                Color.blue(colorInt) / 255f,
                                1f
                            )
                            unlockSweepShader!!.setFloatUniform("density", effectiveUnlockDensity)

                            sweepPaint.alpha = 255
                            sweepPaint.shader = unlockSweepShader
                            it.drawRect(0f, 0f, screenWidth, screenHeight, sweepPaint)
                            sweepPaint.shader = null
                        } else if (activeGlassShader != null && unlockProgress < 0.999f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            val colorInt = cachedAccentColor
                            val glassQuality =
                                if (tier >= 1 || isThermalHot || cachedIsTablet) 0.0f else 1.0f

                            activeGlassShader.setFloatUniform(
                                "resolution",
                                screenWidth,
                                screenHeight
                            )
                            activeGlassShader.setFloatUniform("progress", unlockProgress)
                            activeGlassShader.setFloatUniform(
                                "intensity",
                                configUnlockGlassIntensity
                            )
                            activeGlassShader.setFloatUniform("quality", glassQuality)
                            activeGlassShader.setFloatUniform(
                                "accentColor",
                                Color.red(colorInt) / 255f,
                                Color.green(colorInt) / 255f,
                                Color.blue(colorInt) / 255f,
                                1f
                            )

                            sweepPaint.alpha = 255
                            sweepPaint.shader = activeGlassShader
                            it.drawRect(0f, 0f, screenWidth, screenHeight, sweepPaint)
                            sweepPaint.shader = null
                        } else if (blurNode != null && it.isHardwareAccelerated) {
                            blurNode.alpha = unlockProgress
                            it.drawRenderNode(blurNode)
                        } else {
                            paint.alpha = (unlockProgress * 255).toInt()
                            drawBitmapCenterCrop(it, bitmap, screenWidth, screenHeight, paint)
                        }
                        it.restore()
                    }

                    // ✨ MODIFICADOR DE OSCURECIMIENTO (Solo en pantalla de inicio)
                    val effectiveDim = getEffectiveHomeDimAmount()
                    if (unlockProgress > 0f && effectiveDim > 0.005f) {
                        val dimAlpha = (effectiveDim * unlockProgress * wakeProgress * 255f)
                            .toInt()
                            .coerceIn(0, 255)
                        dimPaint.color = Color.argb(dimAlpha, 0, 0, 0)
                        it.drawRect(0f, 0f, screenWidth, screenHeight, dimPaint)
                    }
                }

                // ✨ CAPA DE CLIMA (Secuencial tras desbloqueo + Parallax 3D + DRS térmico automático)
                val weatherAlpha = unlockProgress * wakeProgress * weatherFadeInAlpha
                if (weatherAlpha > 0.005f && activeWeatherShaderType != "Desactivado" &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ) {
                    val useParallax = configParallaxEnabled && (launcherSupportsOffsets || configParallaxPageCount > 1)
                    val pZoom = if (useParallax) PARALLAX_ZOOM else 1.0f
                    val isTabletScreen = cachedIsTablet
                    val isLightProfile = isTabletScreen || tier >= 1

                    // ✨ 1) Cielo de Tormenta (resolución adaptativa térmica + caché GPU 0ms al terminar)
                    if (activeWeatherShaderType == "Tormenta") {
                        val skyShader = cachedStormSkyShader
                        if (skyShader != null && it.isHardwareAccelerated) {
                            val skyScale = when {
                                isThermalHot -> 0.50f
                                isTabletScreen && tier >= 1 -> 0.55f
                                isLightProfile -> 0.65f
                                else -> 1.0f
                            }
                            val skyW = (screenWidth * skyScale).toInt().coerceAtLeast(1)
                            val skyH = (screenHeight * skyScale).toInt().coerceAtLeast(1)
                            val isFinished = weatherVirtualProgress >= 0.999f

                            val existing = stormSkyCacheNode
                            val needsNewNode = existing == null ||
                                    stormCacheW != skyW.toFloat() ||
                                    stormCacheH != skyH.toFloat()

                            if (needsNewNode) {
                                existing?.discardDisplayList()
                                val node = android.graphics.RenderNode("StormSkyCache")
                                node.setPosition(0, 0, skyW, skyH)
                                node.setUseCompositingLayer(true, stormLayerPaint)
                                stormSkyCacheNode = node
                                stormCacheW = skyW.toFloat()
                                stormCacheH = skyH.toFloat()
                                stormCacheValid = false
                            }

                            if (!isFinished) stormCacheValid = false
                            val cacheLost = stormSkyCacheNode?.hasDisplayList() != true

                            if (!isFinished || !stormCacheValid || cacheLost) {
                                stormSkyCacheNode?.let { node ->
                                    val rec = node.beginRecording()
                                    skyShader.setFloatUniform("uResolution", skyW.toFloat(), skyH.toFloat())
                                    skyShader.setFloatUniform("uProgress", if (isFinished) 1f else weatherVirtualProgress)
                                    skyShader.setFloatUniform("uAlpha", 1f)
                                    stormSkyPaint.shader = skyShader
                                    rec.drawRect(0f, 0f, skyW.toFloat(), skyH.toFloat(), stormSkyPaint)
                                    node.endRecording()
                                    if (isFinished) stormCacheValid = true
                                }
                            }

                            stormSkyCacheNode?.let { node ->
                                node.alpha = weatherAlpha
                                it.save()
                                it.translate(getParallaxShiftX() * 0.92f, 0f)
                                it.scale(pZoom, pZoom, centerX, centerY)
                                it.scale(screenWidth / skyW.toFloat(), screenHeight / skyH.toFloat())
                                it.drawRenderNode(node)
                                it.restore()
                            }
                        }
                    }

                    // ✨ 2) Shader principal (Neblina/Soleado en caché 0ms | Lluvia/Tormenta/Nieve con Parallax 3D + DRS térmico)
                    val wShader = cachedWeatherShader
                    if (wShader != null && it.isHardwareAccelerated) {
                        val isSoftAmbient = activeWeatherShaderType == "Neblina" ||
                                activeWeatherShaderType == "Soleado"
                        val isRainOrStorm = activeWeatherShaderType == "Lluvia" ||
                                activeWeatherShaderType == "Tormenta"
                        val parallaxUvShift = if (screenWidth > 0f) getParallaxShiftX() / screenWidth else 0f

                        if (isSoftAmbient) {
                            val resScale = when (activeWeatherShaderType) {
                                "Neblina" -> when {
                                    isThermalHot -> 0.36f
                                    isLightProfile -> 0.42f
                                    else -> 0.50f
                                }
                                else -> when {
                                    isThermalHot -> 0.46f
                                    isLightProfile -> 0.52f
                                    else -> 0.65f
                                }
                            }
                            val targetW = (screenWidth * resScale).toInt().coerceAtLeast(1)
                            val targetH = (screenHeight * resScale).toInt().coerceAtLeast(1)

                            val needsNewNode = ambientWeatherNode == null ||
                                    ambientCacheW != targetW ||
                                    ambientCacheH != targetH ||
                                    ambientCacheType != activeWeatherShaderType

                            if (needsNewNode) {
                                ambientWeatherNode?.discardDisplayList()
                                val node = android.graphics.RenderNode("AmbientWeatherCache")
                                node.setPosition(0, 0, targetW, targetH)
                                node.setUseCompositingLayer(true, ambientLayerPaint)
                                ambientWeatherNode = node
                                ambientCacheW = targetW
                                ambientCacheH = targetH
                                ambientCacheType = activeWeatherShaderType
                                ambientCacheFrozen = false
                            }

                            val isFinished = weatherVirtualProgress >= 0.999f
                            if (!isFinished) ambientCacheFrozen = false

                            val cacheLost = ambientWeatherNode?.hasDisplayList() != true
                            if (!isFinished || !ambientCacheFrozen || cacheLost) {
                                ambientWeatherNode?.let { node ->
                                    val rec = node.beginRecording()
                                    wShader.setFloatUniform("uResolution", targetW.toFloat(), targetH.toFloat())
                                    wShader.setFloatUniform("uProgress", if (isFinished) 1f else weatherVirtualProgress)
                                    wShader.setFloatUniform("uAlpha", 1f)
                                    wShader.setFloatUniform("uParallax", 0f)
                                    weatherPaint.shader = wShader
                                    rec.drawRect(0f, 0f, targetW.toFloat(), targetH.toFloat(), weatherPaint)
                                    node.endRecording()
                                    if (isFinished) ambientCacheFrozen = true
                                }
                            }

                            ambientWeatherNode?.let { node ->
                                node.alpha = weatherAlpha
                                it.save()
                                val ambientZoom = if (useParallax) 1.10f else 1.0f
                                it.translate(getParallaxShiftX() * 1.12f, 0f)
                                it.scale(ambientZoom, ambientZoom, centerX, centerY)
                                it.scale(screenWidth / targetW.toFloat(), screenHeight / targetH.toFloat())
                                it.drawRenderNode(node)
                                it.restore()
                            }
                        } else {
                            // ✨ Lluvia, Tormenta (gotas) y Nieve: Parallax 3D + Refracción en vivo + DRS térmico
                            val bmp = homeBitmap?.takeIf { !it.isRecycled }
                            val rainBgReady = !isRainOrStorm || bmp != null

                            if (rainBgReady) {
                                fun bindRainBackground(dstW: Float, dstH: Float) {
                                    if (!isRainOrStorm || bmp == null) return
                                    if (bmp !== lastWeatherHomeBmp || weatherHomeShader == null) {
                                        lastWeatherHomeBmp = bmp
                                        weatherHomeShader = android.graphics.BitmapShader(
                                            bmp,
                                            android.graphics.Shader.TileMode.CLAMP,
                                            android.graphics.Shader.TileMode.CLAMP
                                        ).apply {
                                            filterMode = android.graphics.BitmapShader.FILTER_MODE_LINEAR
                                        }
                                    }
                                    computeHomeBitmapMatrix(bmp, weatherHomeMatrix)
                                    if (dstW != screenWidth || dstH != screenHeight) {
                                        weatherHomeMatrix.postScale(dstW / screenWidth, dstH / screenHeight)
                                    }
                                    weatherHomeShader?.setLocalMatrix(weatherHomeMatrix)
                                    weatherHomeShader?.let { bgShader ->
                                        wShader.setInputShader("uBackground", bgShader)
                                    }
                                    val stormSettle = ((weatherVirtualProgress - 0.84f) / 0.16f).coerceIn(0f, 1f)
                                    val stormExtraDim = if (activeWeatherShaderType == "Tormenta") {
                                        0.30f * (1f - stormSettle) + 0.14f * stormSettle
                                    } else {
                                        0f
                                    }
                                    wShader.setFloatUniform("uDim", (effectiveDim + stormExtraDim).coerceAtMost(0.85f))
                                }

                                val isFinished = weatherVirtualProgress >= 0.999f
                                val isMoving = !isFinished || isParallaxAnimating || isDraggingHorizontally

                                if (isMoving) {
                                    ambientCacheFrozen = false
                                    if (isLightProfile) {
                                        val motionScale = when {
                                            isThermalHot -> if (isRainOrStorm) 0.48f else 0.52f
                                            isTabletScreen && tier >= 1 -> if (isRainOrStorm) 0.50f else 0.54f
                                            else -> if (isRainOrStorm) 0.58f else 0.62f
                                        }
                                        val drsW = (screenWidth * motionScale).toInt().coerceAtLeast(1)
                                        val drsH = (screenHeight * motionScale).toInt().coerceAtLeast(1)

                                        if (drsWeatherNode == null || drsCacheW != drsW || drsCacheH != drsH) {
                                            drsWeatherNode?.discardDisplayList()
                                            val node = android.graphics.RenderNode("DrsWeatherNode")
                                            node.setPosition(0, 0, drsW, drsH)
                                            node.setUseCompositingLayer(true, ambientLayerPaint)
                                            drsWeatherNode = node
                                            drsCacheW = drsW
                                            drsCacheH = drsH
                                        }

                                        bindRainBackground(drsW.toFloat(), drsH.toFloat())
                                        drsWeatherNode?.let { node ->
                                            val rec = node.beginRecording()
                                            wShader.setFloatUniform("uResolution", drsW.toFloat(), drsH.toFloat())
                                            wShader.setFloatUniform("uProgress", weatherVirtualProgress)
                                            wShader.setFloatUniform("uAlpha", 1f)
                                            wShader.setFloatUniform("uParallax", parallaxUvShift)
                                            weatherPaint.shader = wShader
                                            rec.drawRect(0f, 0f, drsW.toFloat(), drsH.toFloat(), weatherPaint)
                                            node.endRecording()

                                            node.alpha = weatherAlpha
                                            it.save()
                                            it.scale(screenWidth / drsW.toFloat(), screenHeight / drsH.toFloat())
                                            it.drawRenderNode(node)
                                            it.restore()
                                        }
                                    } else {
                                        bindRainBackground(screenWidth, screenHeight)
                                        wShader.setFloatUniform("uResolution", screenWidth, screenHeight)
                                        wShader.setFloatUniform("uProgress", weatherVirtualProgress)
                                        wShader.setFloatUniform("uAlpha", weatherAlpha)
                                        wShader.setFloatUniform("uParallax", parallaxUvShift)
                                        weatherPaint.shader = wShader
                                        it.drawRect(0f, 0f, screenWidth, screenHeight, weatherPaint)
                                    }
                                } else {
                                    if (drsWeatherNode != null) {
                                        drsWeatherNode?.discardDisplayList()
                                        drsWeatherNode = null
                                        drsCacheW = 0
                                        drsCacheH = 0
                                    }
                                    val restScale = when {
                                        isThermalHot -> 0.75f
                                        isLightProfile -> 0.82f
                                        else -> 1.0f
                                    }
                                    val restW = (screenWidth * restScale).toInt().coerceAtLeast(1)
                                    val restH = (screenHeight * restScale).toInt().coerceAtLeast(1)

                                    val needsNewNode = ambientWeatherNode == null ||
                                            ambientCacheW != restW ||
                                            ambientCacheH != restH ||
                                            ambientCacheType != activeWeatherShaderType

                                    if (needsNewNode) {
                                        ambientWeatherNode?.discardDisplayList()
                                        val node = android.graphics.RenderNode("AmbientWeatherCache")
                                        node.setPosition(0, 0, restW, restH)
                                        node.setUseCompositingLayer(true, ambientLayerPaint)
                                        ambientWeatherNode = node
                                        ambientCacheW = restW
                                        ambientCacheH = restH
                                        ambientCacheType = activeWeatherShaderType
                                        ambientCacheFrozen = false
                                    }

                                    val cacheLost = ambientWeatherNode?.hasDisplayList() != true
                                    val parallaxChanged = lastCachedWeatherParallax.isNaN() ||
                                            kotlin.math.abs(parallaxUvShift - lastCachedWeatherParallax) > 0.0002f
                                    val rainBgChanged = isRainOrStorm &&
                                            (bmp !== lastCachedWeatherBmp || kotlin.math.abs(effectiveDim - lastCachedWeatherDim) > 0.005f)

                                    if (!ambientCacheFrozen || cacheLost || parallaxChanged || rainBgChanged) {
                                        bindRainBackground(restW.toFloat(), restH.toFloat())
                                        ambientWeatherNode?.let { node ->
                                            val rec = node.beginRecording()
                                            wShader.setFloatUniform("uResolution", restW.toFloat(), restH.toFloat())
                                            wShader.setFloatUniform("uProgress", 1f)
                                            wShader.setFloatUniform("uAlpha", 1f)
                                            wShader.setFloatUniform("uParallax", parallaxUvShift)
                                            weatherPaint.shader = wShader
                                            rec.drawRect(0f, 0f, restW.toFloat(), restH.toFloat(), weatherPaint)
                                            node.endRecording()

                                            ambientCacheFrozen = true
                                            lastCachedWeatherBmp = bmp
                                            lastCachedWeatherDim = effectiveDim
                                            lastCachedWeatherParallax = parallaxUvShift
                                        }
                                    }

                                    ambientWeatherNode?.let { node ->
                                        node.alpha = weatherAlpha
                                        it.save()
                                        if (restW != screenWidth.toInt() || restH != screenHeight.toInt()) {
                                            it.scale(screenWidth / restW.toFloat(), screenHeight / restH.toFloat())
                                        }
                                        it.drawRenderNode(node)
                                        it.restore()
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // CAPA OVERLAY INDEPENDIENTE (con alivio automático de CPU bajo calor o Modo Ligero)
            if (!isRecordingChargingRefract) {
                chargingSystem.draw(it, reduceLoad = tier >= 1 || isThermalHot)
            }
        }
    }
}

// ✨ MÓDULO INDEPENDIENTE DE ANIMACIONES DE CARGA (Partículas + Ondas Liquid You con refracción real)
class ChargingParticleSystem(private val context: Context, private val onFrameRequest: () -> Unit) {

    enum class State {
        IDLE, CONNECTING, CHARGING_SETTLED,
        DISCONNECTING_NORMAL, DISCONNECTING_PREMATURE, DISCONNECTING_FROM_HOME,
        BATTERY_ALERT
    }

    private class Particle(
        val targetU: Float,
        val depthFrac: Float,
        val baseRadius: Float,
        val phaseOffset: Float,
        val speedFactor: Float,
        val ballFill: Float
    ) {
        var x = 0f
        var y = 0f
        var startX = 0f
        var startY = 0f
    }

    @Volatile
    var state = State.IDLE
        private set

    private val particles = ArrayList<Particle>(MAX_PARTICLES)
    private val pathOut = FloatArray(2) // ✨ Reutilizable (0 asignaciones a 120Hz)

    // ✨ Recursos reutilizables para el fade oscuro sutil bajo las partículas
    private val edgeFadePath = android.graphics.Path()
    private val edgeFadeArcRect = android.graphics.RectF()
    private val edgeFadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.BLACK
    }

    // ✨ Paint reutilizable para el modo Ondas Liquid You (Opción A en reposo / desconexión / fallback)
    private val pulseOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val CHARGING_FADE_AGSL = """
        uniform float2 uSize;
        uniform float uCornerR;
        uniform float uFadeWidth;
        uniform float uSpan;
        uniform float uTipFade;
        uniform float uClosure;
        uniform float uAlpha;
        uniform float uMaxOpacity;

        half4 main(float2 fragCoord) {
            float2 halfSize = uSize * 0.5;
            float r = uCornerR;
            float2 p = fragCoord - halfSize;
            float2 q = abs(p) - (halfSize - float2(r));
            float sdf = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
            float dEdge = max(0.0, -sdf);
            if (dEdge >= uFadeWidth) return half4(0.0);

            float ax = abs(p.x);
            float y = fragCoord.y;
            float innerX = max(0.0, halfSize.x - r);
            float botY = uSize.y - r;
            float topY = r;
            float arcLen = 1.5707963 * r;
            float sideLen = max(0.0, uSize.y - 2.0 * r);

            float arcDist = 0.0;
            if (y > botY) {
                if (ax <= innerX) {
                    arcDist = ax;
                } else {
                    arcDist = innerX + atan(ax - innerX, y - botY) * r;
                }
            } else if (y >= topY) {
                arcDist = innerX + arcLen + (botY - y);
            } else {
                if (ax > innerX) {
                    arcDist = innerX + arcLen + sideLen + atan(topY - y, ax - innerX) * r;
                } else {
                    arcDist = innerX + arcLen + sideLen + arcLen + (innerX - ax);
                }
            }

            float tipStart = max(0.0, uSpan - uTipFade * 0.55);
            float tipEnd = uSpan + uTipFade * 0.65;
            float tipT = clamp((arcDist - tipStart) / max(tipEnd - tipStart, 1.0), 0.0, 1.0);
            float tipSmooth = tipT * tipT * (3.0 - 2.0 * tipT);
            float tipMask = mix(1.0 - tipSmooth, 1.0, uClosure);

            float localWidth = uFadeWidth * mix(0.42, 1.0, tipMask);
            float edgeT = clamp(dEdge / max(localWidth, 1.0), 0.0, 1.0);
            float invEdge = 1.0 - edgeT;
            float edgeMask = invEdge * invEdge * (1.0 - 0.35 * edgeT);

            float rawA = edgeMask * tipMask * uMaxOpacity * uAlpha;
            if (rawA <= 0.001) return half4(0.0);

            float dither = (fract(sin(dot(fragCoord, float2(12.9898, 78.233))) * 43758.5453) - 0.5) / 255.0;
            return half4(0.0, 0.0, 0.0, clamp(rawA + dither, 0.0, 1.0));
        }
    """

    // ✨ OPCIÓN B: Shader de carga con refracción real del fondo estilo AirDrop con más punch (solo durante CONNECTING en Tier 0)
    private val CHARGING_PULSE_REFRACT_AGSL = """
        uniform shader content;
        uniform float2 uSize;
        uniform float2 uOrigin;
        uniform float2 uInward;
        uniform float uMaxHeight;
        uniform float uTravel;
        uniform float uSpread;
        uniform float uPunch;
        uniform float uBreath;
        uniform float uAlpha;
        uniform half4 uColor;

        half4 main(float2 fragCoord) {
            if (uAlpha <= 0.002 || uSpread <= 0.002) return content.eval(fragCoord);

            float2 delta = fragCoord - uOrigin;
            float2 alongVec = float2(-uInward.y, uInward.x);
            float inward = dot(delta, uInward);
            float along = dot(delta, alongVec);

            float rNorm = length(float2(along * 0.74, max(0.0, inward))) / max(uMaxHeight, 1.0);
            float activeR = rNorm / max(uSpread, 0.001);

            if (activeR > 1.18) {
                return content.eval(fragCoord);
            }

            float dist = length(delta);
            float2 dir = (dist > 0.001) ? (delta / dist) : uInward;
            float centerDamp = smoothstep(0.0, 26.0, dist);

            // 1. Onda principal exagerada (punch inicial estilo AirDrop)
            float leadPos = mix(0.05, 0.94, uTravel);
            float dLead = (rNorm - leadPos) / 0.155;
            float leadBound = 1.0 - smoothstep(0.72, 1.10, activeR);
            float leadRing = exp(-dLead * dLead * 3.0) * uPunch * leadBound;
            float leadSlope = -dLead * exp(-dLead * dLead * 2.1) * uPunch * leadBound;

            // 2. Tren de ondas líquidas que avanzan ~1s, frenan suavemente y quedan estáticas
            float phase = (rNorm * 2.85 - uTravel * 2.25 - uBreath * 0.16) * 6.2831853;
            float cosP = cos(phase);
            float rawWave = 0.5 + 0.5 * cosP;
            float waveBand = rawWave * rawWave;
            float waveCrest = waveBand * rawWave;

            float falloff = 1.0 - smoothstep(0.0, 1.08, activeR);
            float softFalloff = falloff * falloff;
            float portPool = exp(-activeR * activeR * 5.2);

            // Refracción real sobre el wallpaper detrás (decae a 0.0 exacto antes de quedar estático)
            float trainSlope = -sin(phase) * softFalloff * uPunch * 0.62;
            float bulgePx = (leadRing * 0.88 + leadSlope * 0.72 + trainSlope) * uMaxHeight * 0.095 * uPunch * centerDamp;

            float2 maxCoord = uSize - float2(1.0);
            float2 samplePos = clamp(fragCoord - dir * bulgePx, float2(0.0), maxCoord);

            float3 bg;
            if (abs(bulgePx) > 0.6) {
                float chromaPx = bulgePx * 0.17;
                float2 rPos = clamp(samplePos - dir * chromaPx, float2(0.0), maxCoord);
                float2 bPos = clamp(samplePos + dir * chromaPx, float2(0.0), maxCoord);
                bg = float3(
                    content.eval(rPos).r,
                    content.eval(samplePos).g,
                    content.eval(bPos).b
                );
            } else {
                bg = float3(content.eval(samplePos).rgb);
            }

            // Realce Material You uniforme con Lente Líquida y Pulso de Cristal
            float3 rawAcc = float3(uColor.rgb);
            float luma = dot(rawAcc, float3(0.299, 0.587, 0.114));
            float3 vividAcc = clamp(float3(luma * 0.88) + (rawAcc - float3(luma)) * 2.4, 0.0, 1.0);
            float3 coreTint = mix(vividAcc, float3(1.0), 0.66);

            float settledGlow = (portPool * 0.34 + waveBand * softFalloff * 0.34 + waveCrest * softFalloff * 0.16)
                              * (1.0 + uBreath * 0.28);
            float punchGlow = leadRing * 0.58 + portPool * uPunch * 0.42 + waveCrest * softFalloff * uPunch * 0.24;

            float glowA = clamp((settledGlow + punchGlow) * uAlpha, 0.0, 0.88);
            float coreMix = clamp((leadRing * 0.78 + portPool * (0.28 + 0.48 * uPunch) + waveCrest * 0.26) / max(settledGlow + punchGlow, 0.001), 0.0, 1.0);
            float3 glowCol = mix(vividAcc, coreTint, coreMix);

            // Exactamente la misma composición SRC_OVER que la capa estática (transición 100% invisible)
            float3 outRgb = clamp(bg * (1.0 - glowA) + glowCol * glowA, 0.0, 1.0);
            return half4(outRgb, 1.0);
        }
    """

    // ✨ OPCIÓN A: Capa pura de ondas Liquid You (usada en reposo estático, respiro al encender, desconexión y fallback ligero)
    private val CHARGING_PULSE_OVERLAY_AGSL = """
        uniform float2 uSize;
        uniform float2 uOrigin;
        uniform float2 uInward;
        uniform float uMaxHeight;
        uniform float uTravel;
        uniform float uSpread;
        uniform float uPunch;
        uniform float uBreath;
        uniform float uAlpha;
        uniform half4 uColor;

        half4 main(float2 fragCoord) {
            if (uAlpha <= 0.002 || uSpread <= 0.002) return half4(0.0);

            float2 delta = fragCoord - uOrigin;
            float2 alongVec = float2(-uInward.y, uInward.x);
            float inward = dot(delta, uInward);
            float along = dot(delta, alongVec);

            float rNorm = length(float2(along * 0.74, max(0.0, inward))) / max(uMaxHeight, 1.0);
            float activeR = rNorm / max(uSpread, 0.001);

            if (activeR > 1.18) return half4(0.0);

            float leadPos = mix(0.05, 0.94, uTravel);
            float dLead = (rNorm - leadPos) / 0.155;
            float leadBound = 1.0 - smoothstep(0.72, 1.10, activeR);
            float leadRing = exp(-dLead * dLead * 3.0) * uPunch * leadBound;

            float phase = (rNorm * 2.85 - uTravel * 2.25 - uBreath * 0.16) * 6.2831853;
            float rawWave = 0.5 + 0.5 * cos(phase);
            float waveBand = rawWave * rawWave;
            float waveCrest = waveBand * rawWave;

            float falloff = 1.0 - smoothstep(0.0, 1.08, activeR);
            float softFalloff = falloff * falloff;
            float portPool = exp(-activeR * activeR * 5.2);

            float3 rawAcc = float3(uColor.rgb);
            float luma = dot(rawAcc, float3(0.299, 0.587, 0.114));
            float3 vividAcc = clamp(float3(luma * 0.88) + (rawAcc - float3(luma)) * 2.4, 0.0, 1.0);
            float3 coreTint = mix(vividAcc, float3(1.0), 0.66);

            float settledGlow = (portPool * 0.34 + waveBand * softFalloff * 0.34 + waveCrest * softFalloff * 0.16)
                              * (1.0 + uBreath * 0.28);
            float punchGlow = leadRing * 0.58 + portPool * uPunch * 0.42 + waveCrest * softFalloff * uPunch * 0.24;

            float glowA = clamp((settledGlow + punchGlow) * uAlpha, 0.0, 0.88);
            if (glowA <= 0.002) return half4(0.0);

            float coreMix = clamp((leadRing * 0.78 + portPool * (0.28 + 0.48 * uPunch) + waveCrest * 0.26) / max(settledGlow + punchGlow, 0.001), 0.0, 1.0);
            float3 glowCol = mix(vividAcc, coreTint, coreMix);

            return half4(clamp(glowCol * glowA, 0.0, glowA), glowA);
        }
    """

    private val chargingFadeShader: android.graphics.RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                android.graphics.RuntimeShader(CHARGING_FADE_AGSL)
            } catch (e: Exception) {
                android.util.Log.e("PaliwallsShader", "Error compilando ChargingFade: ${e.message}")
                null
            }
        } else null
    }

    private val chargingPulseRefractShader: android.graphics.RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                android.graphics.RuntimeShader(CHARGING_PULSE_REFRACT_AGSL)
            } catch (e: Exception) {
                android.util.Log.e("PaliwallsShader", "Error compilando ChargingPulseRefract: ${e.message}")
                null
            }
        } else null
    }

    private val chargingPulseOverlayShader: android.graphics.RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                android.graphics.RuntimeShader(CHARGING_PULSE_OVERLAY_AGSL)
            } catch (e: Exception) {
                android.util.Log.e("PaliwallsShader", "Error compilando ChargingPulseOverlay: ${e.message}")
                null
            }
        } else null
    }

    @Volatile private var screenW = 0f
    @Volatile private var screenH = 0f
    @Volatile private var displayRotation = android.view.Surface.ROTATION_0
    @Volatile private var basePortEdge = 0 // 0=Bottom, 1=Right, 2=Top, 3=Left
    @Volatile private var cachedDensity = context.resources.displayMetrics.density
    @Volatile private var cachedIsTablet = context.resources.configuration.smallestScreenWidthDp >= 600

    private var mainAnimator: ValueAnimator? = null
    private var wakeNudgeAnimator: ValueAnimator? = null
    private var homeAlphaAnimator: ValueAnimator? = null

    @Volatile private var animProgress = 0f
    @Volatile private var wakeNudgeProgress = 1f // ✨ 1f = reposo total (desplazamiento 0)
    @Volatile private var disconnectStartNudge = 1f
    @Volatile private var homeVisibilityAlpha = 1f
    @Volatile private var prematureSnapshotPending = false
    private var lastDrawnFadeSpan = 0f
    private var prematureFadeSpan = 0f
    private var lastPulseSpread = 1f
    private var lastPulseTravel = 1f
    private var prematurePulseSpread = 1f
    private var prematurePulseTravel = 1f
    private var lastPulsePunch = 0f
    private var prematurePulsePunch = 0f

    private var isCurrentlyUnlocked = false
    @Volatile private var activeColor = Color.CYAN

    private var lastConnectTime = 0L
    private var lastDisconnectTime = 0L
    private var faultCooldownUntil = 0L
    private val debounceHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingDisconnectRunnable: Runnable? = null
    @Volatile private var isEnabled = true
    @Volatile private var chargingStyle = "particles" // "particles" | "liquid_pulse"
    @Volatile private var borderCoverage = 0.35f
    @Volatile private var particleDensity = 0.60f
    @Volatile private var pulseHeight = 0.35f // 0.15f..0.50f (nunca supera la mitad de la pantalla)
    private var isPhysicallyPlugged = false

    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    companion object {
        private const val MAX_PARTICLES = 1150
        private const val HALF_PI = (Math.PI * 0.5).toFloat()
        private const val PI_F = Math.PI.toFloat()
        private const val GOLDEN_RATIO_CONJUGATE = 0.6180339887498949
    }

    init {
        val rng = java.util.Random(42)
        for (i in 0 until MAX_PARTICLES) {
            val uniformFrac = (((i + 0.5) * GOLDEN_RATIO_CONJUGATE) % 1.0).toFloat()
            val baseU = -1f + 2f * uniformFrac
            val jitterU = (rng.nextFloat() - 0.5f) * 0.012f
            val u = (baseU + jitterU).coerceIn(-1f, 1f)

            val depthFrac = Math.pow(rng.nextDouble(), 1.35).toFloat()
            val radius = 1.45f + rng.nextFloat() * 1.70f
            val phase = rng.nextFloat() * (Math.PI * 2).toFloat()
            val speed = 0.80f + rng.nextFloat() * 0.40f
            val fill = Math.pow(rng.nextDouble(), 0.7).toFloat()

            particles.add(Particle(u, depthFrac, radius, phase, speed, fill))
        }
    }

    fun triggerBatteryAlert(alertColor: Int): Boolean {
        if (!isEnabled) return false
        stopAllAnimators()
        pendingDisconnectRunnable?.let {
            debounceHandler.removeCallbacks(it)
            pendingDisconnectRunnable = null
        }
        activeColor = alertColor
        wakeNudgeProgress = 1f
        animProgress = 0f
        homeVisibilityAlpha = 1f
        state = State.BATTERY_ALERT

        mainAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2100L
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener {
                animProgress = it.animatedValue as Float
                onFrameRequest()
                if (animProgress >= 1f) state = State.IDLE
            }
            start()
        }
        return true
    }

    fun updateConfig(
        enabled: Boolean,
        heightCoverage: Float,
        portEdge: Int = 0,
        density: Float = 0.60f,
        style: String = "particles",
        pulseHeightFrac: Float = 0.35f
    ) {
        isEnabled = enabled
        borderCoverage = heightCoverage.coerceIn(0.08f, 1.00f)
        basePortEdge = portEdge.coerceIn(0, 3)
        particleDensity = density.coerceIn(0.25f, 1.00f)
        chargingStyle = if (style == "liquid_pulse") "liquid_pulse" else "particles"
        pulseHeight = pulseHeightFrac.coerceIn(0.15f, 0.50f)

        if (!isEnabled) {
            stopAllAnimators()
            wakeNudgeProgress = 1f
            state = State.IDLE
        } else if (isPhysicallyPlugged && state == State.IDLE) {
            wakeNudgeProgress = 1f
            state = State.CHARGING_SETTLED
            homeVisibilityAlpha = if (isCurrentlyUnlocked) 0f else 1f
        }
        onFrameRequest()
    }

    fun setScreenSize(w: Float, h: Float, rotation: Int = android.view.Surface.ROTATION_0) {
        screenW = w
        screenH = h
        displayRotation = rotation
        cachedDensity = context.resources.displayMetrics.density
        cachedIsTablet = context.resources.configuration.smallestScreenWidthDp >= 600
    }

    private fun resolveCurrentPortEdge(): Int {
        val rotSteps = when (displayRotation) {
            android.view.Surface.ROTATION_90 -> 1
            android.view.Surface.ROTATION_180 -> 2
            android.view.Surface.ROTATION_270 -> 3
            else -> 0
        }
        return (basePortEdge + rotSteps) % 4
    }

    private fun resolveColor(isDisconnecting: Boolean, theme: android.content.res.Resources.Theme): Int {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        val pct = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)

        if (isDisconnecting) {
            if (pct <= 15) return Color.parseColor("#FF3B30")
            if (pct > 85) return Color.parseColor("#34C759")
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.resources.getColor(android.R.color.system_accent1_200, theme)
        } else {
            Color.parseColor("#00BCD4")
        }
    }

    fun onPowerConnected(isUnlocked: Boolean, theme: android.content.res.Resources.Theme) {
        val now = System.currentTimeMillis()
        isPhysicallyPlugged = true
        if (!isEnabled) return
        isCurrentlyUnlocked = isUnlocked

        pendingDisconnectRunnable?.let {
            debounceHandler.removeCallbacks(it)
            pendingDisconnectRunnable = null
            faultCooldownUntil = now + 2000L
            stopAllAnimators()
            wakeNudgeProgress = 1f
            state = State.CHARGING_SETTLED
            homeVisibilityAlpha = if (isUnlocked) 0f else 1f
            onFrameRequest()
            return
        }

        if (now < faultCooldownUntil) {
            wakeNudgeProgress = 1f
            state = State.CHARGING_SETTLED
            homeVisibilityAlpha = if (isUnlocked) 0f else 1f
            onFrameRequest()
            return
        }

        lastConnectTime = now
        activeColor = resolveColor(isDisconnecting = false, theme = theme)
        startConnectAnimation(isUnlocked)
    }

    fun onPowerDisconnected(isUnlocked: Boolean, theme: android.content.res.Resources.Theme) {
        isPhysicallyPlugged = false
        if (!isEnabled) return
        isCurrentlyUnlocked = isUnlocked
        val runnable = Runnable {
            pendingDisconnectRunnable = null
            executeDisconnect(isUnlocked, theme)
        }
        pendingDisconnectRunnable = runnable
        debounceHandler.postDelayed(runnable, 350L)
    }

    private fun executeDisconnect(isUnlocked: Boolean, theme: android.content.res.Resources.Theme) {
        lastDisconnectTime = System.currentTimeMillis()
        activeColor = resolveColor(isDisconnecting = true, theme = theme)

        when {
            state == State.CONNECTING && animProgress < 0.92f -> startPrematureDisconnectAnimation()
            isUnlocked && homeVisibilityAlpha < 0.2f -> startDisconnectFromHomeAnimation()
            state != State.IDLE -> startNormalDisconnectAnimation()
        }
    }

    fun onScreenOff() {
        if (state == State.CHARGING_SETTLED && chargingStyle == "liquid_pulse") {
            wakeNudgeAnimator?.cancel()
            wakeNudgeProgress = 0f
        }
    }

    fun onScreenWakeWhileCharging() {
        if (state == State.CHARGING_SETTLED) {
            homeVisibilityAlpha = 1f
            wakeNudgeAnimator?.cancel()
            val isPulse = chargingStyle == "liquid_pulse"
            if (isPulse && !isPhysicallyPlugged) {
                //  Si el cable acaba de desconectarse con la pantalla apagada, no lanzamos la ola de encendido
                wakeNudgeProgress = 1f
                onFrameRequest()
                return
            }
            wakeNudgeProgress = 0f
            wakeNudgeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (isPulse) 1550L else 1600L
                interpolator = if (isPulse) {
                    android.view.animation.LinearInterpolator()
                } else {
                    android.view.animation.DecelerateInterpolator(2.0f)
                }
                addUpdateListener {
                    wakeNudgeProgress = it.animatedValue as Float
                    onFrameRequest()
                }
                start()
            }
        }
    }

    fun onUnlockStateChanged(unlocked: Boolean) {
        if (isCurrentlyUnlocked == unlocked) return
        isCurrentlyUnlocked = unlocked

        if (unlocked) {
            if (state == State.CHARGING_SETTLED) {
                fadeHomeAlphaTo(0f, 250L)
            }
        } else {
            if (state == State.CHARGING_SETTLED || state == State.CONNECTING) {
                homeAlphaAnimator?.cancel()
                homeVisibilityAlpha = 1f
                onFrameRequest()
            }
        }
    }

    private fun fadeHomeAlphaTo(target: Float, durationMs: Long) {
        homeAlphaAnimator?.cancel()
        homeAlphaAnimator = ValueAnimator.ofFloat(homeVisibilityAlpha, target).apply {
            duration = durationMs
            addUpdateListener {
                homeVisibilityAlpha = it.animatedValue as Float
                onFrameRequest()
            }
            start()
        }
    }

    private fun startConnectAnimation(isUnlocked: Boolean) {
        stopAllAnimators()
        wakeNudgeProgress = 1f
        animProgress = 0f
        homeVisibilityAlpha = 1f
        state = State.CONNECTING

        val isPulse = chargingStyle == "liquid_pulse"
        val connectDuration = if (isPulse) {
            1700L
        } else {
            1750L + (280f * ((borderCoverage - 0.35f) / 0.65f).coerceIn(0f, 1f)).toLong()
        }

        mainAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = connectDuration
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener {
                animProgress = it.animatedValue as Float
                onFrameRequest()
                if (animProgress >= 1f) {
                    wakeNudgeProgress = 1f
                    state = State.CHARGING_SETTLED
                    if (isCurrentlyUnlocked) fadeHomeAlphaTo(0f, 280L)
                }
            }
            start()
        }
    }

    private fun startNormalDisconnectAnimation() {
        val capturedNudge = wakeNudgeProgress
        stopAllAnimators()
        wakeNudgeProgress = 1f
        disconnectStartNudge = capturedNudge
        animProgress = 0f
        homeVisibilityAlpha = 1f
        state = State.DISCONNECTING_NORMAL

        val isPulse = chargingStyle == "liquid_pulse"
        val discDuration = if (isPulse) {
            650L
        } else {
            950L + (180f * ((borderCoverage - 0.35f) / 0.65f).coerceIn(0f, 1f)).toLong()
        }

        mainAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = discDuration
            interpolator = if (isPulse) {
                android.view.animation.LinearInterpolator()
            } else {
                android.view.animation.AccelerateInterpolator(1.35f)
            }
            addUpdateListener {
                animProgress = it.animatedValue as Float
                onFrameRequest()
                if (animProgress >= 1f) state = State.IDLE
            }
            start()
        }
    }

    private fun startDisconnectFromHomeAnimation() {
        stopAllAnimators()
        wakeNudgeProgress = 1f
        disconnectStartNudge = 1f
        animProgress = 0f
        homeVisibilityAlpha = 1f
        state = State.DISCONNECTING_FROM_HOME

        val isPulse = chargingStyle == "liquid_pulse"
        val discDuration = if (isPulse) {
            850L
        } else {
            1250L + (180f * ((borderCoverage - 0.35f) / 0.65f).coerceIn(0f, 1f)).toLong()
        }

        mainAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = discDuration
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener {
                animProgress = it.animatedValue as Float
                onFrameRequest()
                if (animProgress >= 1f) state = State.IDLE
            }
            start()
        }
    }

    private fun startPrematureDisconnectAnimation() {
        stopAllAnimators()
        wakeNudgeProgress = 1f
        prematureSnapshotPending = true
        animProgress = 0f
        homeVisibilityAlpha = 1f
        state = State.DISCONNECTING_PREMATURE

        val isPulse = chargingStyle == "liquid_pulse"
        mainAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (isPulse) 450L else 600L
            interpolator = if (isPulse) {
                android.view.animation.LinearInterpolator()
            } else {
                android.view.animation.AccelerateInterpolator(1.4f)
            }
            addUpdateListener {
                animProgress = it.animatedValue as Float
                onFrameRequest()
                if (animProgress >= 1f) state = State.IDLE
            }
            start()
        }
    }

    private fun stopAllAnimators() {
        mainAnimator?.cancel()
        wakeNudgeAnimator?.cancel()
        homeAlphaAnimator?.cancel()
    }

    fun destroy() {
        stopAllAnimators()
        pendingDisconnectRunnable?.let { debounceHandler.removeCallbacks(it) }
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    // ✨ Envolvente tipo campana (0 al iniciar y 0 al terminar) para el vaivén / respiro al encender
    private fun computeNudgeEnvelope(nudge: Float): Float {
        if (nudge <= 0f || nudge >= 1f) return 0f
        val rise = (nudge / 0.14f).coerceIn(0f, 1f)
        val smoothRise = rise * rise * (3f - 2f * rise)
        val decay = (1f - nudge) * (1f - nudge)
        return smoothRise * decay
    }

    // ✨ Activa la refracción real del wallpaper al conectar, al despertar cargando y al desconectar (Tier 0)
    fun needsSceneRefraction(reduceLoad: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            reduceLoad ||
            !isEnabled ||
            chargingStyle != "liquid_pulse" ||
            screenW <= 0f ||
            screenH <= 0f ||
            homeVisibilityAlpha <= 0.01f ||
            chargingPulseRefractShader == null
        ) {
            return false
        }

        return when (state) {
            State.CONNECTING,
            State.DISCONNECTING_NORMAL,
            State.DISCONNECTING_FROM_HOME,
            State.DISCONNECTING_PREMATURE -> true
            State.CHARGING_SETTLED -> wakeNudgeProgress > 0.08f && wakeNudgeProgress < 0.999f
            else -> false
        }
    }

    // ✨ Calcula parámetros unificados de las ondas Liquid You (0 saltos entre refracción y capa estática)
    private fun applyPulseUniforms(
        shader: android.graphics.RuntimeShader,
        curState: State,
        curAnim: Float,
        curNudge: Float,
        curHomeAlpha: Float,
        curW: Float,
        curH: Float
    ): Boolean {
        val currentEdge = resolveCurrentPortEdge()
        val ox: Float
        val oy: Float
        val ix: Float
        val iy: Float
        val depthAxisLen: Float
        when (currentEdge) {
            1 -> { ox = curW; oy = curH * 0.5f; ix = -1f; iy = 0f; depthAxisLen = curW }
            2 -> { ox = curW * 0.5f; oy = 0f; ix = 0f; iy = 1f; depthAxisLen = curH }
            3 -> { ox = 0f; oy = curH * 0.5f; ix = 1f; iy = 0f; depthAxisLen = curW }
            else -> { ox = curW * 0.5f; oy = curH; ix = 0f; iy = -1f; depthAxisLen = curH }
        }

        val maxHeightPx = (depthAxisLen * pulseHeight).coerceAtLeast(40f)

        var travel = 1f
        var spread = 1f
        var punch = 0f
        var breath = 0f
        var alpha = curHomeAlpha

        if (curState == State.DISCONNECTING_PREMATURE && prematureSnapshotPending) {
            prematureSnapshotPending = false
            prematurePulseSpread = lastPulseSpread
            prematurePulseTravel = lastPulseTravel
            prematurePulsePunch = lastPulsePunch
        }

        when (curState) {
            State.CONNECTING -> {
                val t = curAnim.coerceIn(0f, 1f)
                val inv = 1f - t
                // ✨ Conectar 100% original (con refracción real + punch AirDrop)
                travel = 1f - inv * inv * kotlin.math.sqrt(inv)
                val sInv = 1f - (t / 0.66f).coerceIn(0f, 1f)
                spread = 1f - sInv * sInv * sInv
                punch = smoothstep(0f, 0.09f, t) * (1f - smoothstep(0.28f, 0.94f, t))
                alpha = curHomeAlpha * smoothstep(0f, 0.06f, t)
                lastPulseSpread = spread
                lastPulseTravel = travel
                lastPulsePunch = punch
            }
            State.CHARGING_SETTLED -> {
                if (curNudge >= 0.999f) {
                    travel = 1f
                    spread = 1f
                    punch = 0f
                    breath = 0f
                    alpha = curHomeAlpha
                } else {
                    // ✨ Al despertar cargando: espera ~125 ms a Lente Líquida y sube con refracción Liquid You
                    val t = ((curNudge - 0.08f) / 0.92f).coerceIn(0f, 1f)
                    val inv = 1f - t
                    travel = 1f - inv * inv * kotlin.math.sqrt(inv)
                    val sInv = 1f - (t / 0.76f).coerceIn(0f, 1f)
                    spread = 1f - sInv * sInv * sInv
                    punch = 0.78f * smoothstep(0f, 0.12f, t) * (1f - smoothstep(0.28f, 0.92f, t))
                    breath = 0f
                    alpha = curHomeAlpha * smoothstep(0f, 0.10f, t)
                }
                lastPulseSpread = 1f
                lastPulseTravel = 1f
                lastPulsePunch = 0f
            }
            State.DISCONNECTING_NORMAL -> {
                // ✨ Se retrae hacia el puerto con refracción Liquid You acompañando las ondas hacia adentro
                val t = curAnim.coerceIn(0f, 1f)
                val pull = t * t
                spread = (1f - pull).coerceAtLeast(0f)
                travel = (1f - pull * 1.18f).coerceAtLeast(0f)
                punch = 0.74f * smoothstep(0f, 0.16f, t) * (1f - smoothstep(0.55f, 0.95f, t))
                alpha = curHomeAlpha * (1f - smoothstep(0.45f, 1f, t))
            }
            State.DISCONNECTING_FROM_HOME -> {
                val t = curAnim.coerceIn(0f, 1f)
                if (t < 0.24f) {
                    spread = 1f
                    travel = 1f
                    punch = 0f
                    alpha = t / 0.24f
                } else {
                    val rem = ((t - 0.24f) / 0.76f).coerceIn(0f, 1f)
                    val pull = rem * rem
                    spread = (1f - pull).coerceAtLeast(0f)
                    travel = (1f - pull * 1.18f).coerceAtLeast(0f)
                    punch = 0.74f * smoothstep(0f, 0.14f, rem) * (1f - smoothstep(0.55f, 0.95f, rem))
                    alpha = 1f - smoothstep(0.45f, 1f, rem)
                }
            }
            State.DISCONNECTING_PREMATURE -> {
                val t = curAnim.coerceIn(0f, 1f)
                spread = prematurePulseSpread * (1f - t * t)
                travel = (prematurePulseTravel * (1f - t * t)).coerceAtLeast(0f)
                punch = prematurePulsePunch * (1f - t)
                alpha = curHomeAlpha * (1f - t)
            }
            else -> return false
        }

        if (alpha <= 0.002f || spread <= 0.002f) return false

        val c = activeColor
        shader.setFloatUniform("uSize", curW, curH)
        shader.setFloatUniform("uOrigin", ox, oy)
        shader.setFloatUniform("uInward", ix, iy)
        shader.setFloatUniform("uMaxHeight", maxHeightPx)
        shader.setFloatUniform("uTravel", travel)
        shader.setFloatUniform("uSpread", spread)
        shader.setFloatUniform("uPunch", punch)
        shader.setFloatUniform("uBreath", breath)
        shader.setFloatUniform("uAlpha", alpha)
        shader.setFloatUniform(
            "uColor",
            Color.red(c) / 255f,
            Color.green(c) / 255f,
            Color.blue(c) / 255f,
            1f
        )
        return true
    }

    // ✨ Construye el RenderEffect de refracción real para el RenderNode del Engine (Opción B)
    fun buildSceneRefractionEffect(): android.graphics.RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val shader = chargingPulseRefractShader ?: return null
        val curW = screenW
        val curH = screenH
        if (curW <= 0f || curH <= 0f) return null

        val active = applyPulseUniforms(
            shader, state, animProgress, wakeNudgeProgress, homeVisibilityAlpha, curW, curH
        )
        if (!active) return null
        return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content")
    }

    // ✨ Dibuja solo la franja del conector con el shader liviano (Opción A)
    private fun drawLiquidPulseOverlay(canvas: android.graphics.Canvas, curW: Float, curH: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val shader = chargingPulseOverlayShader ?: return
        val active = applyPulseUniforms(
            shader, state, animProgress, wakeNudgeProgress, homeVisibilityAlpha, curW, curH
        )
        if (!active) return

        val currentEdge = resolveCurrentPortEdge()
        val depthAxisLen = if (currentEdge == 1 || currentEdge == 3) curW else curH
        val clipDepth = (depthAxisLen * pulseHeight * 1.20f).coerceAtMost(depthAxisLen)

        pulseOverlayPaint.shader = shader
        pulseOverlayPaint.alpha = 255
        when (currentEdge) {
            1 -> canvas.drawRect(curW - clipDepth, 0f, curW, curH, pulseOverlayPaint)
            2 -> canvas.drawRect(0f, 0f, curW, clipDepth, pulseOverlayPaint)
            3 -> canvas.drawRect(0f, 0f, clipDepth, curH, pulseOverlayPaint)
            else -> canvas.drawRect(0f, curH - clipDepth, curW, curH, pulseOverlayPaint)
        }
        pulseOverlayPaint.shader = null
    }

    // ✨ Construye un único Path continuo a lo largo del borde físico desde -span hasta +span (0 asignaciones)
    private fun buildEdgeFadePath(
        span: Float,
        effW: Float,
        effH: Float,
        centerX: Float,
        cornerR: Float,
        bottomHalfLen: Float,
        arcLen: Float,
        fullSideLen: Float,
        fullHalfPerimeter: Float
    ) {
        edgeFadePath.rewind()
        if (span <= 1f) return

        if (span >= fullHalfPerimeter - 2f) {
            edgeFadePath.addRoundRect(
                0f, 0f, effW, effH,
                cornerR, cornerR,
                android.graphics.Path.Direction.CW
            )
            return
        }

        val safeArcLen = arcLen.coerceAtLeast(0.001f)
        val seg1 = bottomHalfLen
        val seg2 = seg1 + arcLen
        val seg3 = seg2 + fullSideLen
        val seg4 = seg3 + arcLen

        when {
            span > seg4 -> {
                val topDist = (span - seg4).coerceAtMost(bottomHalfLen)
                edgeFadePath.moveTo(cornerR + topDist, 0f)
                edgeFadePath.lineTo(cornerR, 0f)
                edgeFadeArcRect.set(0f, 0f, 2f * cornerR, 2f * cornerR)
                edgeFadePath.arcTo(edgeFadeArcRect, 270f, -90f, false)
                edgeFadePath.lineTo(0f, effH - cornerR)
                edgeFadeArcRect.set(0f, effH - 2f * cornerR, 2f * cornerR, effH)
                edgeFadePath.arcTo(edgeFadeArcRect, 180f, -90f, false)
            }
            span > seg3 -> {
                val frac = ((span - seg3) / safeArcLen).coerceIn(0f, 1f)
                edgeFadeArcRect.set(0f, 0f, 2f * cornerR, 2f * cornerR)
                edgeFadePath.arcTo(edgeFadeArcRect, 180f + frac * 90f, -(frac * 90f), true)
                edgeFadePath.lineTo(0f, effH - cornerR)
                edgeFadeArcRect.set(0f, effH - 2f * cornerR, 2f * cornerR, effH)
                edgeFadePath.arcTo(edgeFadeArcRect, 180f, -90f, false)
            }
            span > seg2 -> {
                val sideDist = span - seg2
                edgeFadePath.moveTo(0f, (effH - cornerR) - sideDist)
                edgeFadePath.lineTo(0f, effH - cornerR)
                edgeFadeArcRect.set(0f, effH - 2f * cornerR, 2f * cornerR, effH)
                edgeFadePath.arcTo(edgeFadeArcRect, 180f, -90f, false)
            }
            span > seg1 -> {
                val frac = ((span - seg1) / safeArcLen).coerceIn(0f, 1f)
                edgeFadeArcRect.set(0f, effH - 2f * cornerR, 2f * cornerR, effH)
                edgeFadePath.arcTo(edgeFadeArcRect, 90f + frac * 90f, -(frac * 90f), true)
            }
            else -> {
                edgeFadePath.moveTo(centerX - span, effH)
            }
        }

        if (span <= seg1) {
            edgeFadePath.lineTo(centerX + span, effH)
        } else {
            edgeFadePath.lineTo(effW - cornerR, effH)
            if (span <= seg2) {
                val frac = ((span - seg1) / safeArcLen).coerceIn(0f, 1f)
                edgeFadeArcRect.set(effW - 2f * cornerR, effH - 2f * cornerR, effW, effH)
                edgeFadePath.arcTo(edgeFadeArcRect, 90f, -(frac * 90f), false)
            } else {
                edgeFadeArcRect.set(effW - 2f * cornerR, effH - 2f * cornerR, effW, effH)
                edgeFadePath.arcTo(edgeFadeArcRect, 90f, -90f, false)
                if (span <= seg3) {
                    val sideDist = span - seg2
                    edgeFadePath.lineTo(effW, (effH - cornerR) - sideDist)
                } else {
                    edgeFadePath.lineTo(effW, cornerR)
                    if (span <= seg4) {
                        val frac = ((span - seg3) / safeArcLen).coerceIn(0f, 1f)
                        edgeFadeArcRect.set(effW - 2f * cornerR, 0f, effW, 2f * cornerR)
                        edgeFadePath.arcTo(edgeFadeArcRect, 0f, -(frac * 90f), false)
                    } else {
                        edgeFadeArcRect.set(effW - 2f * cornerR, 0f, effW, 2f * cornerR)
                        edgeFadePath.arcTo(edgeFadeArcRect, 0f, -90f, false)
                        val topDist = (span - seg4).coerceAtMost(bottomHalfLen)
                        edgeFadePath.lineTo((effW - cornerR) - topDist, 0f)
                    }
                }
            }
        }
    }

    // ✨ Fade oscuro ultra suave en AGSL (1 sola pasada + desvanecimiento progresivo en las puntas de la U)
    private fun drawEdgeFade(
        canvas: android.graphics.Canvas,
        span: Float,
        fadeAlpha: Float,
        density: Float,
        effW: Float,
        effH: Float,
        centerX: Float,
        cornerR: Float,
        bottomHalfLen: Float,
        arcLen: Float,
        fullSideLen: Float,
        fullHalfPerimeter: Float,
        reduceLoad: Boolean
    ) {
        val alpha = fadeAlpha.coerceIn(0f, 1f)
        if (alpha <= 0.005f || span <= 1f) return

        val shader = chargingFadeShader
        if (shader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canvas.isHardwareAccelerated) {
            val fadeWidth = (if (cachedIsTablet) 28f else 34f) * density
            val fadeCornerR = kotlin.math.max(cornerR, fadeWidth + 1f)
                .coerceAtMost(kotlin.math.min(effW, effH) * 0.45f)

            val fadeBottomHalf = kotlin.math.max(0f, centerX - fadeCornerR)
            val fadeArcLen = HALF_PI * fadeCornerR
            val fadeSideLen = kotlin.math.max(0f, effH - 2f * fadeCornerR)
            val fadeFullHalf = fadeBottomHalf + fadeArcLen + fadeSideLen + fadeArcLen + fadeBottomHalf

            val spanFrac = (span / fullHalfPerimeter.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val fadeSpan = fadeFullHalf * spanFrac
            val liveClosure = ((spanFrac - 0.94f) / 0.06f).coerceIn(0f, 1f)
            val tipFade = (fadeWidth * 3.6f).coerceAtMost(kotlin.math.max(fadeSpan * 0.90f, fadeWidth * 1.15f))
            val pathSpan = if (liveClosure >= 0.999f) {
                fadeFullHalf
            } else {
                (fadeSpan + tipFade * 0.72f).coerceAtMost(fadeFullHalf)
            }

            buildEdgeFadePath(
                pathSpan, effW, effH, centerX, fadeCornerR,
                fadeBottomHalf, fadeArcLen, fadeSideLen, fadeFullHalf
            )

            shader.setFloatUniform("uSize", effW, effH)
            shader.setFloatUniform("uCornerR", fadeCornerR)
            shader.setFloatUniform("uFadeWidth", fadeWidth)
            shader.setFloatUniform("uSpan", fadeSpan)
            shader.setFloatUniform("uTipFade", tipFade)
            shader.setFloatUniform("uClosure", liveClosure)
            shader.setFloatUniform("uAlpha", alpha)
            shader.setFloatUniform("uMaxOpacity", 0.34f)

            edgeFadePaint.shader = shader
            edgeFadePaint.alpha = 255
            edgeFadePaint.strokeWidth = fadeWidth * 2.15f
            canvas.drawPath(edgeFadePath, edgeFadePaint)
            edgeFadePaint.shader = null
        } else {
            buildEdgeFadePath(
                span, effW, effH, centerX, cornerR,
                bottomHalfLen, arcLen, fullSideLen, fullHalfPerimeter
            )
            edgeFadePaint.shader = null
            edgeFadePaint.strokeWidth = 36f * density
            edgeFadePaint.alpha = (46f * alpha).toInt().coerceIn(0, 255)
            canvas.drawPath(edgeFadePath, edgeFadePaint)
        }
    }

    private fun evaluateBorderPathFast(
        u: Float,
        rawDepth: Float,
        effW: Float,
        effH: Float,
        centerX: Float,
        cornerR: Float,
        bottomHalfLen: Float,
        arcLen: Float,
        fullSideLen: Float,
        activeHalfLen: Float,
        tipTaperAmount: Float,
        out: FloatArray
    ) {
        val absU = kotlin.math.abs(u).coerceIn(0f, 1f)
        val rawTipTaper = if (absU > 0.72f) {
            (1f - (absU - 0.72f) / 0.28f).coerceIn(0f, 1f)
        } else {
            1f
        }
        val tipTaper = 1f - (1f - rawTipTaper) * tipTaperAmount
        val depth = 2.5f + (rawDepth - 2.5f) * tipTaper

        val dist = absU * activeHalfLen
        val sign = if (u >= 0f) 1f else -1f

        val seg1 = bottomHalfLen
        val seg2 = seg1 + arcLen
        val seg3 = seg2 + fullSideLen
        val seg4 = seg3 + arcLen

        when {
            dist <= seg1 -> {
                out[0] = centerX + sign * dist
                out[1] = effH - depth
            }
            dist <= seg2 -> {
                val arcProg = if (arcLen > 0.001f) (dist - seg1) / arcLen else 1f
                val theta = arcProg * HALF_PI
                val effR = (cornerR - depth).coerceAtLeast(2f)
                val cx = if (sign > 0f) effW - cornerR else cornerR
                val cy = effH - cornerR
                out[0] = cx + sign * effR * kotlin.math.sin(theta)
                out[1] = cy + effR * kotlin.math.cos(theta)
            }
            dist <= seg3 -> {
                val sideDist = dist - seg2
                out[0] = if (sign > 0f) effW - depth else depth
                out[1] = (effH - cornerR) - sideDist
            }
            dist <= seg4 -> {
                val arcProg = if (arcLen > 0.001f) (dist - seg3) / arcLen else 1f
                val theta = arcProg * HALF_PI
                val effR = (cornerR - depth).coerceAtLeast(2f)
                val cx = if (sign > 0f) effW - cornerR else cornerR
                val cy = cornerR
                out[0] = cx + sign * effR * kotlin.math.cos(theta)
                out[1] = cy - effR * kotlin.math.sin(theta)
            }
            else -> {
                val topDist = (dist - seg4).coerceAtMost(bottomHalfLen)
                out[0] = if (sign > 0f) (effW - cornerR) - topDist else cornerR + topDist
                out[1] = depth
            }
        }
    }

    fun draw(canvas: android.graphics.Canvas, reduceLoad: Boolean = false) {
        val curState = state
        val curW = screenW
        val curH = screenH
        val curHomeAlpha = homeVisibilityAlpha
        if (curState == State.IDLE || curW <= 0f || curHomeAlpha <= 0.01f) return

        // ✨ Estilo Ondas Liquid You (las alertas críticas de batería conservan el destello de partículas)
        if (chargingStyle == "liquid_pulse" && curState != State.BATTERY_ALERT) {
            drawLiquidPulseOverlay(canvas, curW, curH)
            return
        }

        val curAnim = animProgress
        val curNudge = wakeNudgeProgress
        val curStartNudge = disconnectStartNudge
        val curColor = activeColor
        val curCoverage = borderCoverage
        val curDensity = particleDensity

        val currentEdge = resolveCurrentPortEdge()
        val effW = if (currentEdge == 1 || currentEdge == 3) curH else curW
        val effH = if (currentEdge == 1 || currentEdge == 3) curW else curH

        val density = cachedDensity
        val isTablet = cachedIsTablet
        val cornerDp = if (isTablet) 22f else 36f
        val cornerR = (cornerDp * density).coerceAtMost(kotlin.math.min(effW, effH) * 0.22f)
        val maxDepthPx = (if (isTablet) 14f else 16f) * density

        val centerX = effW * 0.5f
        val bottomHalfLen = kotlin.math.max(0f, centerX - cornerR)
        val arcLen = HALF_PI * cornerR
        val fullSideLen = kotlin.math.max(0f, effH - 2f * cornerR)
        val fullHalfPerimeter = bottomHalfLen + arcLen + fullSideLen + arcLen + bottomHalfLen
        val activeHalfLen = fullHalfPerimeter * curCoverage

        val closureFactor = ((curCoverage - 0.96f) / 0.04f).coerceIn(0f, 1f)
        val tipTaperAmount = 1f - closureFactor

        val captureSnapshotNow = curState == State.DISCONNECTING_PREMATURE && prematureSnapshotPending
        if (captureSnapshotNow) {
            prematureSnapshotPending = false
            prematureFadeSpan = lastDrawnFadeSpan
        }

        var fadeSpan = 0f
        var fadeAlpha = 0f
        when (curState) {
            State.CONNECTING -> {
                if (curAnim >= 0.44f) {
                    val p3 = ((curAnim - 0.44f) / 0.56f).coerceIn(0f, 1f)
                    val easeOut = 1f - (1f - p3) * (1f - p3) * (1f - p3)
                    fadeSpan = activeHalfLen * easeOut
                    fadeAlpha = curHomeAlpha * smoothstep(0f, 0.16f, p3)
                }
            }
            State.CHARGING_SETTLED -> {
                fadeSpan = activeHalfLen
                fadeAlpha = curHomeAlpha
            }
            State.DISCONNECTING_NORMAL -> {
                if (curAnim < 0.80f) {
                    val p1 = curAnim / 0.80f
                    val retractEase = p1 * p1
                    fadeSpan = activeHalfLen * (1f - retractEase)
                    fadeAlpha = curHomeAlpha * (1f - smoothstep(0.64f, 0.80f, curAnim))
                }
            }
            State.DISCONNECTING_FROM_HOME -> {
                if (curAnim < 0.28f) {
                    fadeSpan = activeHalfLen
                    fadeAlpha = curAnim / 0.28f
                } else {
                    val rem = ((curAnim - 0.28f) / 0.72f).coerceIn(0f, 1f)
                    if (rem < 0.80f) {
                        val p1 = rem / 0.80f
                        val retractEase = p1 * p1
                        fadeSpan = activeHalfLen * (1f - retractEase)
                        fadeAlpha = 1f - smoothstep(0.64f, 0.80f, rem)
                    }
                }
            }
            State.DISCONNECTING_PREMATURE -> {
                fadeSpan = prematureFadeSpan
                fadeAlpha = curHomeAlpha * (1f - curAnim)
            }
            State.BATTERY_ALERT, State.IDLE -> {
                fadeSpan = 0f
                fadeAlpha = 0f
            }
        }
        lastDrawnFadeSpan = fadeSpan

        canvas.save()
        when (currentEdge) {
            1 -> {
                canvas.translate(0f, curH)
                canvas.rotate(-90f)
            }
            2 -> {
                canvas.translate(curW, curH)
                canvas.rotate(180f)
            }
            3 -> {
                canvas.translate(curW, 0f)
                canvas.rotate(90f)
            }
        }

        drawEdgeFade(
            canvas, fadeSpan, fadeAlpha, density,
            effW, effH, centerX, cornerR,
            bottomHalfLen, arcLen, fullSideLen, fullHalfPerimeter,
            reduceLoad
        )

        val usbX = centerX
        val usbY = effH - 12f

        val maxLandOffset = kotlin.math.min(bottomHalfLen * 0.85f, activeHalfLen * 0.65f).coerceAtLeast(0f)
        val landingSpreadPx = kotlin.math.min(12f * density, maxLandOffset)

        val lengthFactor = 0.48f + 0.52f * curCoverage
        val baseCount = if (curState == State.BATTERY_ALERT) {
            140
        } else {
            (MAX_PARTICLES * curDensity * lengthFactor).toInt().coerceIn(96, MAX_PARTICLES)
        }
        val activeCount = if (reduceLoad && curState != State.BATTERY_ALERT) {
            (baseCount * 0.50f).toInt().coerceAtLeast(80)
        } else {
            baseCount
        }
        val radiusMult = if (reduceLoad && curState != State.BATTERY_ALERT) 1.15f else 1.0f

        val twinkleBase = android.os.SystemClock.elapsedRealtime() * 0.0045f
        val settleEnvelope = computeNudgeEnvelope(curNudge)
        val disconnectStartEnvelope = computeNudgeEnvelope(curStartNudge)

        // Normal charging only mutates per-particle alpha; hoist Paint.setColor() outside the 1,150-particle loop.
        if (curState != State.BATTERY_ALERT) {
            particlePaint.color = curColor
        }

        for (i in 0 until activeCount) {
            val p = particles[i]
            val rawDepth = 3f + p.depthFrac * maxDepthPx
            var drawAlpha = curHomeAlpha

            when (curState) {
                State.BATTERY_ALERT -> {
                    val t = curAnim
                    val travel = 1f - (1f - t) * (1f - t)
                    val spreadX = p.targetU * (35f + 220f * travel * p.speedFactor)
                    val riseY = (effH * 0.18f) * travel * p.speedFactor + (p.ballFill * 40f * travel)
                    val wobble = kotlin.math.sin(t * 10f + p.phaseOffset) * (6f * (1f - t * 0.5f))

                    p.x = usbX + spreadX + wobble
                    p.y = usbY - 24f - riseY

                    val env = if (t < 0.12f) {
                        t / 0.12f
                    } else {
                        val fadeProg = (t - 0.12f) / 0.88f
                        (1f - fadeProg) * (1f - fadeProg)
                    }
                    drawAlpha = env.coerceIn(0f, 1f)
                }

                State.CONNECTING -> {
                    val t = curAnim
                    if (t < 0.25f) {
                        val p1 = 1f - (1f - t / 0.25f) * (1f - t / 0.25f)
                        val maxBallRadius = 10f + 16f * kotlin.math.sin(p1 * PI_F)
                        val r = maxBallRadius * p.ballFill
                        p.x = usbX + kotlin.math.cos(p.phaseOffset) * r
                        p.y = usbY - (effH * 0.13f * p1) + kotlin.math.sin(p.phaseOffset) * r
                    } else if (t < 0.44f) {
                        val p2 = (t - 0.25f) / 0.19f
                        val fall = p2 * p2
                        val peakY = usbY - (effH * 0.13f)

                        val startBallX = usbX + kotlin.math.cos(p.phaseOffset) * (10f * p.ballFill)
                        val startBallY = peakY + kotlin.math.sin(p.phaseOffset) * (10f * p.ballFill)

                        val landingXOffset = (p.targetU * landingSpreadPx +
                                kotlin.math.cos(p.phaseOffset) * (3.5f * p.ballFill))
                            .coerceIn(-maxLandOffset, maxLandOffset)
                        val landingDepth = 3.5f + p.depthFrac * (maxDepthPx * 0.38f)

                        val targetLandX = centerX + landingXOffset
                        val targetLandY = effH - landingDepth

                        p.x = startBallX + (targetLandX - startBallX) * fall
                        p.y = startBallY + (targetLandY - startBallY) * fall
                    } else {
                        val p3 = ((t - 0.44f) / 0.56f).coerceIn(0f, 1f)
                        val easeOut = 1f - (1f - p3) * (1f - p3) * (1f - p3)

                        val landingXOffset = (p.targetU * landingSpreadPx +
                                kotlin.math.cos(p.phaseOffset) * (3.5f * p.ballFill))
                            .coerceIn(-maxLandOffset, maxLandOffset)
                        val startU = if (activeHalfLen > 1f) {
                            (landingXOffset / activeHalfLen).coerceIn(-0.65f, 0.65f)
                        } else {
                            0f
                        }
                        val landingDepth = 3.5f + p.depthFrac * (maxDepthPx * 0.38f)
                        val depthEase = smoothstep(0f, 0.32f, p3)

                        val currentU = startU + (p.targetU - startU) * easeOut
                        val currentRawDepth = landingDepth + (rawDepth - landingDepth) * depthEase

                        evaluateBorderPathFast(
                            currentU, currentRawDepth, effW, effH, centerX, cornerR,
                            bottomHalfLen, arcLen, fullSideLen, activeHalfLen, tipTaperAmount, pathOut
                        )
                        p.x = pathOut[0]
                        p.y = pathOut[1]
                    }
                }

                State.CHARGING_SETTLED -> {
                    val seamDamp = if (closureFactor > 0f) {
                        1f - closureFactor * smoothstep(0.84f, 1.0f, kotlin.math.abs(p.targetU))
                    } else {
                        1f
                    }
                    val wave = kotlin.math.sin(curNudge * 7.5f + p.phaseOffset) * 0.038f * settleEnvelope * seamDamp
                    val u = (p.targetU + wave).coerceIn(-1f, 1f)
                    evaluateBorderPathFast(
                        u, rawDepth, effW, effH, centerX, cornerR,
                        bottomHalfLen, arcLen, fullSideLen, activeHalfLen, tipTaperAmount, pathOut
                    )
                    p.x = pathOut[0]
                    p.y = pathOut[1]
                }

                State.DISCONNECTING_NORMAL -> {
                    val t = curAnim
                    if (t < 0.80f) {
                        val p1 = t / 0.80f
                        val retractEase = p1 * p1
                        val seamDamp = if (closureFactor > 0f) {
                            1f - closureFactor * smoothstep(0.84f, 1.0f, kotlin.math.abs(p.targetU))
                        } else {
                            1f
                        }
                        val residualWave = if (disconnectStartEnvelope > 0.0001f) {
                            kotlin.math.sin(curStartNudge * 7.5f + p.phaseOffset) *
                                    0.038f * disconnectStartEnvelope * seamDamp * (1f - p1)
                        } else {
                            0f
                        }
                        val currentU = (p.targetU * (1f - retractEase) + residualWave).coerceIn(-1f, 1f)
                        evaluateBorderPathFast(
                            currentU, rawDepth, effW, effH, centerX, cornerR,
                            bottomHalfLen, arcLen, fullSideLen, activeHalfLen, tipTaperAmount, pathOut
                        )
                        p.x = pathOut[0]
                        p.y = pathOut[1]
                    } else {
                        val p2 = ((t - 0.80f) / 0.20f).coerceIn(0f, 1f)
                        val pull = p2 * p2
                        val swirl = kotlin.math.sin(p2 * PI_F) * (10f * p.ballFill)
                        val startY = effH - rawDepth
                        p.x = centerX + kotlin.math.cos(p.phaseOffset * 2f + p2 * 5f) * swirl
                        p.y = startY + ((effH - 2f) - startY) * pull
                        drawAlpha *= (1f - p2)
                    }
                }

                State.DISCONNECTING_FROM_HOME -> {
                    val t = curAnim
                    if (t < 0.28f) {
                        drawAlpha = (t / 0.28f)
                        evaluateBorderPathFast(
                            p.targetU, rawDepth, effW, effH, centerX, cornerR,
                            bottomHalfLen, arcLen, fullSideLen, activeHalfLen, tipTaperAmount, pathOut
                        )
                        p.x = pathOut[0]
                        p.y = pathOut[1]
                    } else {
                        val rem = ((t - 0.28f) / 0.72f).coerceIn(0f, 1f)
                        if (rem < 0.80f) {
                            val p1 = rem / 0.80f
                            val retractEase = p1 * p1
                            evaluateBorderPathFast(
                                p.targetU * (1f - retractEase), rawDepth, effW, effH, centerX, cornerR,
                                bottomHalfLen, arcLen, fullSideLen, activeHalfLen, tipTaperAmount, pathOut
                            )
                            p.x = pathOut[0]
                            p.y = pathOut[1]
                        } else {
                            val p2 = ((rem - 0.80f) / 0.20f).coerceIn(0f, 1f)
                            val pull = p2 * p2
                            val swirl = kotlin.math.sin(p2 * PI_F) * (10f * p.ballFill)
                            val startY = effH - rawDepth
                            p.x = centerX + kotlin.math.cos(p.phaseOffset * 2f + p2 * 5f) * swirl
                            p.y = startY + ((effH - 2f) - startY) * pull
                            drawAlpha = 1f - p2
                        }
                    }
                }

                State.DISCONNECTING_PREMATURE -> {
                    if (captureSnapshotNow) {
                        p.startX = p.x
                        p.startY = p.y
                    }
                    val t = curAnim
                    val sideDir = if (p.targetU >= 0f) 1f else -1f
                    val drift = (1f - (1f - t) * (1f - t)) * 90f * p.speedFactor
                    p.x = p.startX + sideDir * drift
                    p.y = p.startY - 18f * t * p.ballFill
                    drawAlpha *= (1f - t)
                }

                State.IDLE -> break
            }

            val twinkle = 0.76f + 0.24f * kotlin.math.sin(twinkleBase + p.phaseOffset)
            val finalAlpha = (drawAlpha * twinkle * 245).toInt().coerceIn(0, 255)
            if (finalAlpha <= 5) continue

            val drawR = p.baseRadius * radiusMult

            if (curState == State.BATTERY_ALERT) {
                val alertRadius = p.baseRadius * 1.45f
                particlePaint.color = curColor
                particlePaint.alpha = (finalAlpha * 0.42f).toInt()
                canvas.drawCircle(p.x, p.y, alertRadius * 2.3f, particlePaint)

                particlePaint.alpha = finalAlpha
                canvas.drawCircle(p.x, p.y, alertRadius, particlePaint)

                particlePaint.color = Color.WHITE
                particlePaint.alpha = (finalAlpha * 0.90f).toInt()
                canvas.drawCircle(p.x, p.y, alertRadius * 0.55f, particlePaint)
            } else {
                particlePaint.alpha = (finalAlpha * 0.28f).toInt()
                canvas.drawCircle(p.x, p.y, drawR * 1.8f, particlePaint)

                particlePaint.alpha = finalAlpha
                canvas.drawCircle(p.x, p.y, drawR, particlePaint)
            }
        }

        canvas.restore()
    }
}

// ✨ EASTER EGG: Transiciones 3D retro en Canvas acelerado por hardware (0 asignaciones por frame)
class Goofy3DTransitions {

    private var cachedLockBmp: Bitmap? = null
    private var cachedLockShader: android.graphics.BitmapShader? = null
    private var cachedHomeBmp: Bitmap? = null
    private var cachedHomeShader: android.graphics.BitmapShader? = null
    private val tileColors = IntArray(9) { Color.rgb(48, 54, 66) }

    private val texPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val quadPath = android.graphics.Path()
    private val polyMatrix = android.graphics.Matrix()
    private val shaderMatrix = android.graphics.Matrix()
    private val srcPts = FloatArray(8)
    private val dstPts = FloatArray(8)

    // Projected prism vertices (0..3 = front TL,TR,BR,BL | 4..7 = back TL,TR,BR,BL)
    private val projX = FloatArray(8)
    private val projY = FloatArray(8)
    // Reusable scratch arrays for 0-allocation 120Hz double-card unlock projection.
    private val cardLxs = FloatArray(4)
    private val cardLys = FloatArray(4)
    private val cardLzs = FloatArray(4)
    private val cardLockX = FloatArray(4)
    private val cardLockY = FloatArray(4)
    private val cardHomeX = FloatArray(4)
    private val cardHomeY = FloatArray(4)

    // Orden pintor back-to-front para cuadrícula 3x3: esquinas -> bordes -> centro
    private val blockDrawOrder = intArrayOf(0, 2, 6, 8, 1, 3, 5, 7, 4)
    private val blockDelays = floatArrayOf(
        0.00f, 0.03f, 0.06f,
        0.02f, 0.05f, 0.08f,
        0.04f, 0.07f, 0.10f
    )

    fun releaseLock() {
        cachedLockBmp = null
        cachedLockShader = null
    }

    fun releaseHome() {
        cachedHomeBmp = null
        cachedHomeShader = null
    }

    fun release() {
        releaseLock()
        releaseHome()
    }

    private fun ensureLockShader(bmp: Bitmap): android.graphics.BitmapShader {
        if (bmp !== cachedLockBmp || cachedLockShader == null) {
            cachedLockBmp = bmp
            cachedLockShader = android.graphics.BitmapShader(
                bmp,
                android.graphics.Shader.TileMode.CLAMP,
                android.graphics.Shader.TileMode.CLAMP
            )
            sampleTileColors(bmp)
        }
        return cachedLockShader!!
    }

    private fun ensureHomeShader(bmp: Bitmap): android.graphics.BitmapShader {
        if (bmp !== cachedHomeBmp || cachedHomeShader == null) {
            cachedHomeBmp = bmp
            cachedHomeShader = android.graphics.BitmapShader(
                bmp,
                android.graphics.Shader.TileMode.CLAMP,
                android.graphics.Shader.TileMode.CLAMP
            )
        }
        return cachedHomeShader!!
    }

    private fun sampleTileColors(bmp: Bitmap) {
        val bw = bmp.width
        val bh = bmp.height
        if (bw < 6 || bh < 6) return

        for (row in 0 until 3) {
            for (col in 0 until 3) {
                var rSum = 0; var gSum = 0; var bSum = 0; var count = 0
                for (sy in 0 until 3) {
                    val py = (((row + (sy + 0.5f) / 3f) / 3f) * bh).toInt().coerceIn(0, bh - 1)
                    for (sx in 0 until 3) {
                        val px = (((col + (sx + 0.5f) / 3f) / 3f) * bw).toInt().coerceIn(0, bw - 1)
                        val c = bmp.getPixel(px, py)
                        rSum += Color.red(c)
                        gSum += Color.green(c)
                        bSum += Color.blue(c)
                        count++
                    }
                }
                tileColors[row * 3 + col] = if (count > 0) {
                    Color.rgb(rSum / count, gSum / count, bSum / count)
                } else {
                    Color.rgb(48, 54, 66)
                }
            }
        }
    }

    private fun shadeColor(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun isFrontFacing(
        x0: Float, y0: Float,
        x1: Float, y1: Float,
        x3: Float, y3: Float
    ): Boolean {
        return (x1 - x0) * (y3 - y0) - (y1 - y0) * (x3 - x0) > 1.0f
    }

    private fun drawSolidQuad(
        canvas: android.graphics.Canvas,
        x0: Float, y0: Float,
        x1: Float, y1: Float,
        x2: Float, y2: Float,
        x3: Float, y3: Float,
        color: Int
    ) {
        if (!isFrontFacing(x0, y0, x1, y1, x3, y3)) return
        quadPath.rewind()
        quadPath.moveTo(x0, y0)
        quadPath.lineTo(x1, y1)
        quadPath.lineTo(x2, y2)
        quadPath.lineTo(x3, y3)
        quadPath.close()
        solidPaint.color = color
        canvas.drawPath(quadPath, solidPaint)
    }

    private fun drawTexturedQuad(
        canvas: android.graphics.Canvas,
        shader: android.graphics.BitmapShader,
        baseMatrix: android.graphics.Matrix,
        sx0: Float, sy0: Float, sx1: Float, sy1: Float,
        dx0: Float, dy0: Float,
        dx1: Float, dy1: Float,
        dx2: Float, dy2: Float,
        dx3: Float, dy3: Float,
        extraBlackDim: Float
    ) {
        if (!isFrontFacing(dx0, dy0, dx1, dy1, dx3, dy3)) return

        srcPts[0] = sx0; srcPts[1] = sy0
        srcPts[2] = sx1; srcPts[3] = sy0
        srcPts[4] = sx1; srcPts[5] = sy1
        srcPts[6] = sx0; srcPts[7] = sy1

        dstPts[0] = dx0; dstPts[1] = dy0
        dstPts[2] = dx1; dstPts[3] = dy1
        dstPts[4] = dx2; dstPts[5] = dy2
        dstPts[6] = dx3; dstPts[7] = dy3

        if (!polyMatrix.setPolyToPoly(srcPts, 0, dstPts, 0, 4)) return

        shaderMatrix.set(baseMatrix)
        shaderMatrix.postConcat(polyMatrix)
        shader.setLocalMatrix(shaderMatrix)

        quadPath.rewind()
        quadPath.moveTo(dx0, dy0)
        quadPath.lineTo(dx1, dy1)
        quadPath.lineTo(dx2, dy2)
        quadPath.lineTo(dx3, dy3)
        quadPath.close()

        texPaint.shader = shader
        texPaint.alpha = 255
        canvas.drawPath(quadPath, texPaint)
        texPaint.shader = null

        if (extraBlackDim > 0.005f) {
            solidPaint.color = Color.argb((extraBlackDim * 255f).toInt().coerceIn(0, 255), 0, 0, 0)
            canvas.drawPath(quadPath, solidPaint)
        }
    }

    // ✨ 1. GOOFY AH ENCENDIDO: 3x3 Bloques 3D extruidos volando desde la oscuridad
    fun drawWakeBlocks3D(
        canvas: android.graphics.Canvas,
        lockBmp: Bitmap,
        lockMatrix: android.graphics.Matrix,
        w: Float,
        h: Float,
        progress: Float
    ) {
        val rawP = progress.coerceIn(0f, 1f)
        if (rawP <= 0.001f || w <= 0f || h <= 0f) return

        val lockShader = ensureLockShader(lockBmp)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val minSide = kotlin.math.min(w, h)
        val focal = minSide * 1.25f
        val tileW = w / 3f
        val tileH = h / 3f
        val hw = tileW * 0.5f
        val hh = tileH * 0.5f
        val depth = minSide * 0.44f

        for (orderIdx in 0 until 9) {
            val idx = blockDrawOrder[orderIdx]
            val row = idx / 3
            val col = idx % 3

            val delay = blockDelays[idx]
            val lp = ((rawP - delay) / (1f - delay)).coerceIn(0f, 1f)
            val inv = 1f - lp
            val ease = 1f - inv * inv * inv
            val rem = 1f - ease

            val tcx = -cx + (col + 0.5f) * tileW
            val tcy = -cy + (row + 0.5f) * tileH

            // Separación espacial + viaje en Z + leve giro individual en Y que se endereza al encajar
            val spread = 1f + rem * 0.34f
            val bx = tcx * spread
            val by = tcy * spread
            val bz = rem * minSide * 2.10f

            val rotY = -rem * 0.42f // ~24° al inicio -> 0° al encajar
            val cosY = kotlin.math.cos(rotY)
            val sinY = kotlin.math.sin(rotY)

            // Proyectamos los 8 vértices del prisma (frente en lz=0, fondo en lz=depth)
            for (v in 0 until 8) {
                val isBack = v >= 4
                val corner = v and 3
                val lx = if (corner == 1 || corner == 2) hw else -hw
                val ly = if (corner == 2 || corner == 3) hh else -hh
                val lz = if (isBack) depth else 0f

                val rx = lx * cosY - lz * sinY + bx
                val rz = lx * sinY + lz * cosY + bz
                val denom = (focal + rz).coerceAtLeast(16f)
                val sc = focal / denom

                projX[v] = cx + rx * sc
                projY[v] = cy + (ly + by) * sc
            }

            // Paredes laterales extruidas sombreadas con el color del propio bloque
            if (rem > 0.002f) {
                val baseCol = tileColors[idx]
                // Derecha (1, 5, 6, 2)
                drawSolidQuad(
                    canvas,
                    projX[1], projY[1], projX[5], projY[5], projX[6], projY[6], projX[2], projY[2],
                    shadeColor(baseCol, 0.50f)
                )
                // Izquierda (4, 0, 3, 7)
                drawSolidQuad(
                    canvas,
                    projX[4], projY[4], projX[0], projY[0], projX[3], projY[3], projX[7], projY[7],
                    shadeColor(baseCol, 0.40f)
                )
                // Inferior (3, 2, 6, 7)
                drawSolidQuad(
                    canvas,
                    projX[3], projY[3], projX[2], projY[2], projX[6], projY[6], projX[7], projY[7],
                    shadeColor(baseCol, 0.62f)
                )
                // Superior (4, 5, 1, 0)
                drawSolidQuad(
                    canvas,
                    projX[4], projY[4], projX[5], projY[5], projX[1], projY[1], projX[0], projY[0],
                    shadeColor(baseCol, 0.72f)
                )
            }

            // Cara frontal con su recorte exacto del fondo de bloqueo (margen de 0.6px para evitar líneas finas)
            val tx0 = col * tileW
            val ty0 = row * tileH
            val tx1 = tx0 + tileW
            val ty1 = ty0 + tileH
            val seam = if (rem < 0.04f) 0.6f else 0f

            drawTexturedQuad(
                canvas = canvas,
                shader = lockShader,
                baseMatrix = lockMatrix,
                sx0 = tx0, sy0 = ty0, sx1 = tx1, sy1 = ty1,
                dx0 = projX[0] - seam, dy0 = projY[0] - seam,
                dx1 = projX[1] + seam, dy1 = projY[1] - seam,
                dx2 = projX[2] + seam, dy2 = projY[2] + seam,
                dx3 = projX[3] - seam, dy3 = projY[3] + seam,
                extraBlackDim = rem * 0.14f
            )
        }

        // Emerger suave desde negro puro al inicio
        val brightness = smoothstep(0.0f, 0.36f, rawP)
        if (brightness < 0.998f) {
            val fadeAlpha = ((1f - brightness) * 255f).toInt().coerceIn(0, 255)
            canvas.drawColor(Color.argb(fadeAlpha, 0, 0, 0))
        }
    }

    // ✨ 2. GOOFY AH TRANCISION: Doble tarjeta flotante girando 90° en 3D con núcleo gris central
    fun drawUnlockDoubleCard3D(
        canvas: android.graphics.Canvas,
        lockBmp: Bitmap?,
        homeBmp: Bitmap?,
        lockMatrix: android.graphics.Matrix,
        homeMatrix: android.graphics.Matrix,
        w: Float,
        h: Float,
        progress: Float,
        lockDim: Float,
        homeDim: Float
    ) {
        val rawP = progress.coerceIn(0f, 1f)
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f
        val cy = h * 0.5f
        val hw = cx
        val hh = cy

        // Curva suave in-out para el giro de 0° -> 90° + campana simétrica para alejar cámara y abrir hueco
        val eased = 0.5f - 0.5f * kotlin.math.cos(rawP * Math.PI.toFloat())
        val bell = kotlin.math.sin(rawP * Math.PI.toFloat())

        val theta = eased * (Math.PI.toFloat() * 0.5f)
        val cosT = kotlin.math.cos(theta)
        val sinT = kotlin.math.sin(theta)

        val focal = kotlin.math.max(w * 2.05f, h * 1.05f)
        val gap = w * 0.145f * bell
        val radius = hw + gap
        val pullBack = w * 1.12f * bell
        val pivotZ = radius + pullBack

        fun projectCard(
            lx0: Float, ly0: Float, lz0: Float,
            lx1: Float, ly1: Float, lz1: Float,
            lx2: Float, ly2: Float, lz2: Float,
            lx3: Float, ly3: Float, lz3: Float,
            outX: FloatArray,
            outY: FloatArray
        ): Float {
            cardLxs[0] = lx0; cardLxs[1] = lx1; cardLxs[2] = lx2; cardLxs[3] = lx3
            cardLys[0] = ly0; cardLys[1] = ly1; cardLys[2] = ly2; cardLys[3] = ly3
            cardLzs[0] = lz0; cardLzs[1] = lz1; cardLzs[2] = lz2; cardLzs[3] = lz3
            var zSum = 0f
            for (i in 0 until 4) {
                val rx = cardLxs[i] * cosT + cardLzs[i] * sinT
                val rz = -cardLxs[i] * sinT + cardLzs[i] * cosT + pivotZ
                val denom = (focal + rz).coerceAtLeast(16f)
                val sc = focal / denom
                outX[i] = cx + rx * sc
                outY[i] = cy + cardLys[i] * sc
                zSum += rz
            }
            return zSum * 0.25f
        }

        // 1) Bloque central gris pizarra flotando entre las dos pantallas (igual que en el video)
        val coreAlpha = smoothstep(0.03f, 0.16f, rawP) * (1f - smoothstep(0.84f, 0.97f, rawP))
        if (coreAlpha > 0.01f) {
            val coreR = w * 0.34f
            val coreH = hh * 0.76f
            val aInt = (coreAlpha * 255f).toInt().coerceIn(0, 255)

            // Cara frontal del núcleo (-Z)
            projectCard(
                -coreR, -coreH, -coreR,
                coreR, -coreH, -coreR,
                coreR,  coreH, -coreR,
                -coreR,  coreH, -coreR,
                projX, projY
            )
            drawSolidQuad(
                canvas,
                projX[0], projY[0], projX[1], projY[1], projX[2], projY[2], projX[3], projY[3],
                Color.argb(aInt, 56, 66, 82)
            )

            // Cara derecha del núcleo (+X)
            projectCard(
                coreR, -coreH, -coreR,
                coreR, -coreH,  coreR,
                coreR,  coreH,  coreR,
                coreR,  coreH, -coreR,
                projX, projY
            )
            drawSolidQuad(
                canvas,
                projX[0], projY[0], projX[1], projY[1], projX[2], projY[2], projX[3], projY[3],
                Color.argb(aInt, 42, 50, 63)
            )
        }

        val lockAvgZ = projectCard(
            -hw, -hh, -radius,
            hw, -hh, -radius,
            hw,  hh, -radius,
            -hw,  hh, -radius,
            cardLockX, cardLockY
        )

        val homeAvgZ = projectCard(
            radius, -hh, -hw,
            radius, -hh,  hw,
            radius,  hh,  hw,
            radius,  hh, -hw,
            cardHomeX, cardHomeY
        )

        val lockShade = ((1f - cosT) * 0.28f).coerceIn(0f, 0.30f)
        val homeShade = ((1f - sinT) * 0.28f).coerceIn(0f, 0.30f)
        val totalLockDim = (1f - (1f - lockDim) * (1f - lockShade)).coerceIn(0f, 0.88f)
        val totalHomeDim = (1f - (1f - homeDim) * (1f - homeShade)).coerceIn(0f, 0.88f)

        fun drawLockCard() {
            if (lockBmp != null) {
                drawTexturedQuad(
                    canvas = canvas,
                    shader = ensureLockShader(lockBmp),
                    baseMatrix = lockMatrix,
                    sx0 = 0f, sy0 = 0f, sx1 = w, sy1 = h,
                    dx0 = cardLockX[0], dy0 = cardLockY[0],
                    dx1 = cardLockX[1], dy1 = cardLockY[1],
                    dx2 = cardLockX[2], dy2 = cardLockY[2],
                    dx3 = cardLockX[3], dy3 = cardLockY[3],
                    extraBlackDim = totalLockDim
                )
            }
        }

        fun drawHomeCard() {
            if (homeBmp != null) {
                drawTexturedQuad(
                    canvas = canvas,
                    shader = ensureHomeShader(homeBmp),
                    baseMatrix = homeMatrix,
                    sx0 = 0f, sy0 = 0f, sx1 = w, sy1 = h,
                    dx0 = cardHomeX[0], dy0 = cardHomeY[0],
                    dx1 = cardHomeX[1], dy1 = cardHomeY[1],
                    dx2 = cardHomeX[2], dy2 = cardHomeY[2],
                    dx3 = cardHomeX[3], dy3 = cardHomeY[3],
                    extraBlackDim = totalHomeDim
                )
            }
        }

        // Orden de profundidad (la tarjeta más lejana primero, la más cercana encima)
        if (lockAvgZ > homeAvgZ) {
            drawLockCard()
            drawHomeCard()
        } else {
            drawHomeCard()
            drawLockCard()
        }
    }
}