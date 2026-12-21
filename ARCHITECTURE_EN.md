# Paliwalls Architecture (Stable — HWUI / Canvas + AGSL)

**Paliwalls** (`com.patiux.paliwalls`) is an Android Live Wallpaper engineered for 120 Hz smoothness, Material You / Liquid Glass visuals, and low power draw through GPU caching (`RenderNode`), lazy AGSL shader compilation (`RuntimeShader`), and automatic thermal/battery scaling.

---

## 1. Branch Strategy & Identity

* **`main` (`com.patiux.paliwalls` — Stable, HWUI / Canvas + AGSL):** Primary renderer built on `SurfaceHolder.lockHardwareCanvas()`, `RenderNode`, and `RuntimeShader` (AGSL on Android 13+ / `minSdk = 33`). Recommended for the `v1.0` release.
* **`labs-opengl` (`com.patiux.paliwalls.lab` — Experimental, OpenGL ES 3.0):** Experimental OpenGL ES 3.0 renderer with GPU instancing, native 3D geometry, and Android 8.0+ compatibility (`minSdk = 26`), also serving as the future foundation for advanced effects (such as live video wallpapers via `SurfaceTexture` in `v1.1`/`v2.0`).

---

## 2. Engine Architecture (`SuperWallpaperService.kt`)

### Threading, Synchronization & Decoding
* **Dedicated render thread (`PaliwallsRenderThread`):** `HandlerThread` running at `THREAD_PRIORITY_DISPLAY` prevents Main Thread stalls if `SurfaceFlinger` blocks on wake.
* **Strict synchronization (`renderLock`):** Guards all `Bitmap` swaps, `setInputShader()` rebinds, `Goofy3DTransitions` caches, and `RenderNode.discardDisplayList()` calls. `lockHardwareCanvas()` always runs outside `renderLock`.
* **Zero per-frame allocations:** Matrices, `Paint`, `Path`, `RectF`, and particle/3D buffers are pre-allocated and reused at 120 Hz (including cached `density`/`isTablet` and `particlePaint.color` hoisted outside the 1,150-particle loop).
* **Async sampled single-copy decode (`loadAndCenterCropUri`):** Two-pass `inJustDecodeBounds` + power-of-2 `inSampleSize` followed by a single `Canvas + Matrix` draw using `Paint.FILTER_BITMAP_FLAG`, executed off the Main Thread on `sharedScheduleExecutor` with `wallpaperLoadSeq` race cancellation. Cuts peak RAM spikes by ~60–85% on high-megapixel photos.
* **Lazy AGSL shader compilation & caching:** `ensureActiveLockShaderLocked()` and `ensureActiveHomeShaderLocked()` compile only the currently selected `RuntimeShader` and reuse compiled shaders across wallpaper swaps by rebinding `imageShader` against `cachedLockBmpShader` / `cachedHomeBmpShader`. Switching animations live in Settings compiles and binds the new shader immediately in `loadConfigs()`.
* **Smooth rotation (`260 ms`) & black-frame preview guard:** `handleSurfaceResize()` deduplicates concurrent resize triggers (`lastHandledResizeW/H`), decodes and delivers the visible side first, skips posting black frames during initial async decode, and runs a 260 ms orientation crossfade (`ROTATION_FADE_DURATION_NS`) without overwriting active 900 ms schedule fades.

### Layer Order in `drawContentOnRenderThread`
1. **Optional refractive pass (Liquid You Charging):** When `chargingSystem.needsSceneRefraction()` is `true` (Tier 0 on phones during connect, wake-while-charging, or disconnect), the scene records into `chargingRefractNode` and draws via `CHARGING_PULSE_REFRACT_AGSL`. Once finished, `chargingRefractNode` is discarded immediately.
2. **AMOLED pure-black base.**
3. **Lock Screen (`unlockProgress < 1f`):**
   * Skipped when Music Background fully covers the screen or during `"Goofy ah trancision"`.
   * Applies the active wake animation + independent dimming (`uDim` inside shaders or `dimPaint`).
4. **Music Background (`isMusicEnabled && wakeProgress > 0f`):**
   * `RenderNode`-cached base (`mesh` or classic `150f` `blur`) + animated `MusicEdgeGlow` halos + soft-masked album art + scrim.
5. **Home Screen (`unlockProgress > 0f`):**
   * Unlock transition + spring-physics parallax (native launcher offsets + touch-drag self-healing) + independent Home dimming.
6. **Weather Layer (AGSL, Android 13+):**
   * Runs sequentially after unlock, with cached GPU `RenderNode` at rest, shader recompilation only when `activeWeatherShaderType` changes, and dynamic DRS during motion or heat (discarding `drsWeatherNode` once settled).
7. **Charging Overlay (`ChargingParticleSystem`):**
   * Edge particles or lightweight static *Liquid You* layer (plus critical 20% / 15% battery alerts).

---

## 3. Effect Catalog

### Wake Animations (`wake_type`)
* `"Fundido suave (Soft Drop)"` — Universal & Tier 2 fallback.
* `"Onda de Partículas (Pixel Ripple)"` — Radial Material You particle wave (AGSL).
* `"Lente Líquida (Liquid Lens)"` — Organic radial refraction with prismatic dispersion and perceptual *HDR-feel* specular core (AGSL).
* `"Amanecer OLED (Luma Bloom)"` — Luminance-first wake with soft OLED glow (AGSL).
* `"Cristal Estriado (Fluted Glass)"` — Vertical fluted-glass columns with Fresnel filaments and Material You accent (AGSL).
* `"Goofy ah encendido"` *(Easter Egg, 7 taps on `"PALIWALLS"`)* — 9 perspective-extruded 3D blocks (`Goofy3DTransitions`).

### Unlock Transitions (`transition_type`)
* `"Crossfade Normal"` — Universal & Tier 2 fallback.
* `"Barrido de Partículas (Pixel Sweep)"` — Horizontal particle sweep (AGSL).
* `"Ola de Cristal (Liquid Wave)"` — Concentric refractive waves from the fingerprint area (AGSL).
* `"Pulso de Cristal (Liquid Pulse)"` — Smooth Apple-style optical glass wave (`PathInterpolator(0.24, 0.64, 0.28, 1.0)`, blossomed band `0.36× → 1.0×`, ghost-free center-weighted refraction, feathered Material You luminous veil, and `0.58 → 1.0` exit fade in AGSL).
* `"Fundido a Blur (Estilo iOS)"` — `RenderNode` with `RenderEffect.createBlurEffect(60f)`.
* `"Goofy ah trancision"` *(Easter Egg)* — Double 3D card rotating 90° around a central core (`Goofy3DTransitions`).

### Music Background (`music_bg_style`)
* `"mesh"`: Color mesh or solid dark/light perimeter with 2 accent halos (`MusicEdgeGlow`) executing a cubic-landing luminous sweep (`2800 ms` Tier 0 / `1750 ms` Tier 1) on track changes.
* `"blur"`: Classic `150f` blur + tinted veil.
* **Fast-wake rule:** When Music Background covers the screen on wake, uses `DecelerateInterpolator(2.5f)` capped at `1200 ms` and skips `rippleAnimator`.

### Charging (`charging_style`)
* `"particles"`: U-shaped particles along the physical USB-C port edge (rotation-aware) + dark AGSL edge fade.
* `"liquid_pulse"`: *Liquid You* waves with real scene refraction on connect (`1700 ms`), wake-while-charging (`1550 ms` after a ~125 ms settle), and disconnect (`650 ms` / `850 ms` / `450 ms`), plus a lightweight static layer at rest.

---

## 4. Shared Subsystems (UI, Wallpapers, Weather, Music & `.palisave`)

* **Bilingual UI Localization (`PaliwallsLocale.kt`, `res/values/strings.xml`, `res/values-es/strings.xml`, `res/xml/locales_config.xml`):** Zero-dependency English/Spanish UI with instant in-place switching in Settings (**System default / Español / English**, persisted as `app_language` without recreating `MainActivity` or overriding `LocalContext`). English serves as the default resource fallback for any non-Spanish system language, Open-Meteo/`Geocoder` queries follow the active language, and all internal engine `"WallpaperPrefs"` values remain 100% unchanged.
* **Scheduled Wallpapers (`WallpaperScheduleManager.kt`):** 2–6 time slots with midnight wrap-around, 900 ms crossfade, automatic main-wallpaper fallback inheritance for empty Slot 0, and dynamic `ACTION_TIME_TICK` registration (`updateTimeTickRegistration()`, registered only while enabled → ~1,440 fewer idle wakeups/day when OFF).
* **Native Compose Cropper & Tablet/Foldable Support (`PaliwallsCropScreen.kt`, `DeviceDisplayHelper.kt`, `OriginalWallpaperStore.kt`):** Real-time tablet/foldable detection (`WindowInfoTracker` + hinge sensor), guided dual landscape+portrait cropping (`*_land` + portrait) on tablets, and internal original retention for lossless recropping.
* **Automatic Weather (`WeatherManager.kt`):** City search and forecasts via Open-Meteo (WMO code mapping → 5 weather shaders), one-time foreground location detection via `FusedLocationProviderClient`, and hourly background sync via `WeatherUpdateWorker` (`WorkManager`, network-connected and battery-not-low constraints).
* **Music Pipeline (`MusicListenerService.kt`):** Real-time playback tracking via `MediaSessionManager.OnActiveSessionsChangedListener` and per-session `MediaController.Callback` (immediately catching pauses, stops, track endings, and swiped-away sessions in YouTube/Spotify/Salt Player even without notification updates), 2.5 s track-skip buffering grace window, full detach when `music_background` is OFF, sync/self-heal via `ACTION_MUSIC_SYNC_REQUEST` (`RECEIVER_NOT_EXPORTED`, `EXTRA_VERIFY_ONLY`), metadata keying + 4 s late-art grace window, zero-allocation 16×16 FNV-1a perceptual hash, and `WEBP_LOSSY` (quality 92) disk writes on a 15 s auto-expiring executor. `SuperWallpaperService` decodes album art off-thread on `sharedMusicExecutor` with `musicLoadSeq` cancellation.
* **`.palisave` Backup & Restore (`PaliSaveManager.kt`, `PaliSaveDialogs.kt`):** Engine-agnostic ZIP format (v1, fully interchangeable between Stable and OpenGL Lab) over Android SAF (`CreateDocument` / `OpenDocument`). Exports saved preferences as-is (never unsaved UI drafts), excludes hardware/sensitive keys (`charging_port_edge`, `app_theme_mode`, `app_language`, `goofy_easter_egg_unlocked`, weather GPS/city), and enforces 6 unconditional security shields on every import:
  1. **HMAC-SHA256** tamper seal (shows a red warning banner if modified externally without blocking inspection).
  2. **Zip Slip** protection (strict regex path whitelist + canonical path check).
  3. **Zip Bomb** protection (streaming byte caps: max 32 entries, 100 KB/JSON, 20 MB/image, 150 MB total).
  4. **Image Bomb** protection (`inJustDecodeBounds` ≤ 8192 px / 40 MP + clean JPEG quality-93 re-encode with EXIF orientation baked into pixels).
  5. Strict `prefs.json` key whitelist & UI range clamping (plus exact `ComponentName.packageName` check for Notification Listener permission on Music Background).
  6. Atomic staging in `cacheDir/palisave_staging_<uuid>` with orphan sweeping, guaranteed reload via `palisave_import_nonce`, and timestamped filenames for cache busting.

---

## 5. Power, Thermal & Memory Hygiene (`getPowerSaveTier()`)

| Tier | Condition | Behavior |
| :--- | :--- | :--- |
| **Tier 0** | Normal | Full quality (`quality = 1.0`), real charging scene refraction, prismatic dispersion, and full halos. |
| **Tier 1** | Light Mode, battery ≤ 20%, System Power Save, or Moderate/Severe thermal | `quality = 0.0` (single-tap sampling), weather DRS, reduced particles, no charging scene refraction. |
| **Tier 2** | Battery ≤ 15% (unplugged) or Critical thermal | Forces *Soft Drop* and *Crossfade Normal*, disables weather animations and music halos. |

* **Memory & thread hygiene:** `sharedScheduleExecutor` and `sharedMusicExecutor` auto-expire idle threads after 15 s (`allowCoreThreadTimeOut(true)`) and are never shut down when a preview engine closes; `onTrimMemory()` discards regenerable `RenderNode` display lists (`chargingRefractNode`, `drsWeatherNode`, `homeBlurredNode`, weather/music caches, and `Goofy3DTransitions`) under `renderLock`; `MainActivity.onStop()` clears Coil's thumbnail memory cache.

---

## 6. `"WallpaperPrefs"` Dictionary

* **Main wallpapers:** `lock_uri`, `home_uri`, `lock_uri_land`, `home_uri_land`.
* **Schedule:** `schedule_wallpapers_enabled`, `schedule_wallpapers_count`, `schedule_wallpapers_slots_json`.
* **Wake:** `wake_type`, `wake_duration`, `wake_zoom`, `ripple_duration`, `wake_particle_density`, `wake_glass_intensity`.
* **Unlock:** `transition_type`, `unlock_duration`, `unlock_zoom`, `unlock_particle_density`, `unlock_glass_intensity`.
* **Music:** `music_background`, `music_bg_style`, `music_zoom`, `music_scrim`.
* **Charging:** `charging_enabled`, `charging_style`, `charging_u_height`, `charging_port_edge`, `charging_particle_density`, `charging_pulse_height`.
* **Weather:** `weather_type`, `auto_weather_resolved`, `weather_unlock_anim_enabled`, `weather_lat`, `weather_lon`, `weather_city_name`, `auto_weather_last_update`.
* **Dimming & Parallax:** `dim_manual_level`, `home_dim_in_light_mode`, `dim_auto_dark_mode`, `lock_dim_level`, `lock_dim_in_light_mode`, `parallax_enabled`, `parallax_page_count`, `parallax_home_page`.
* **App, Power, Easter Egg & Sync:** `app_theme_mode`, `app_language`, `battery_saver_enabled`, `light_mode_enabled`, `goofy_easter_egg_unlocked`, `palisave_import_nonce`.

---

## 7. Material You, Golden Rules & One UI Notes

* **Dynamic colors (`onComputeColors()`):** Never returns `null` during async cold bind (falls back to a fast ~128 px decode from saved prefs/schedule). Extracts vivid seed colors before dimming and computes `colorHints` (status-bar/clock contrast) from the dimmed sample, with deduplicated `notifyColorsChanged()` calls to avoid Android's rate throttle.
* **Samsung One UI note:** Unlike AOSP/stock Android (which regenerates Monet automatically on `notifyColorsChanged()`), One UI's *Color Palette* picker updates system palettes manually while still applying dark/light text `colorHints` immediately.
* **Unlock settlement watchdog (`220 ms`):** In `onVisibilityChanged(true)`, guards against `ACTION_USER_PRESENT` races or lock-free devices.
* **Screen-off disconnect guard:** `onScreenWakeWhileCharging()` checks `isPhysicallyPlugged` so the 350 ms disconnect debounce never triggers a false wake wave.
* **Privacy & backups:** No `MANAGE_EXTERNAL_STORAGE`; `android:allowBackup="false"` prevents Android Auto Backup from restoring stale local URIs or GPS coordinates, delegating portable backups to `.palisave`.

---

## 8. Release Build & R8 Optimization

The `release` configuration in `app/build.gradle.kts` and `app/proguard-rules.pro` enables full **R8** minification and resource/dependency cleanup to minimize both APK size and resident DEX pages in the long-lived wallpaper process:

* **Identity & manifest:** `applicationId = "com.patiux.paliwalls"` (`namespace = "com.example.smarttransitions"`, explicit FQCN `com.example.smarttransitions.MainActivity` in `wallpaper.xml`), `minSdk = 33`, and `android:allowBackup="false"`.
* **Minification & resource shrinking (`app/build.gradle.kts`):** `isMinifyEnabled = true`, `isShrinkResources = true`, and `proguard-android-optimize.txt` + `proguard-rules.pro`.
* **Legacy dependency cleanup:** Removed unused `ucrop`, `androidx.appcompat`, `UCropActivity` from `AndroidManifest.xml`, and `jitpack.io`, since the native cropper runs 100% in Jetpack Compose and `MainActivity` uses `ComponentActivity` with the native platform theme.
* **Locale & metadata filtering:** `androidResources { localeFilters += listOf("es", "en") }` strips 70+ unused library translation tables, and `packaging.resources.excludes` drops `DebugProbesKt.bin` and license/compilation metadata in release builds.
* **Surgical keep rules (`app/proguard-rules.pro`):**
  * Keeps Android entry points (`MainActivity`, `SuperWallpaperService`, `MusicListenerService`) and the reflective `(Context, WorkerParameters)` constructor for `WeatherUpdateWorker` / `ListenableWorker`.
  * Strips `Log.v`, `Log.d`, and `Log.i` in release via `-assumenosideeffects`, preserving `Log.w` and `Log.e` for real AGSL/render diagnostics.
  * Keeps `SourceFile,LineNumberTable` (with `-renamesourcefileattribute SourceFile`) for de-obfuscation via `app/build/outputs/mapping/release/mapping.txt`.
* **Measured `assembleRelease` impact:** APK shrunk from **27.83 MB → 4.30 MB (−84.5%)**, bytecode from **3 DEX files (25.29 MB) → 1 single DEX (2.75 MB, −89.1%)**, and `resources.arsc` from **820 KB → 19 KB (−97.7%)**.

---

## 9. Roadmap

* **Ready for `v1.0`:** Bundled default wallpapers (`fondo_inicio.jpg`, `fondo_prueba.jpg`, `preview_default.jpg`), Material You monochrome adaptive icon, bilingual EN/ES UI, `.palisave` backups, optimized R8 release build, and permanent `com.patiux.paliwalls` identity. GitHub release with 2 APKs: `Stable` (recommended) and `OpenGL-Lab` (experimental).
* **Future (`v1.1` / `v2.0`):** Modularize `SuperWallpaperService.kt` into focused files, opt-in wake/unlock haptics, and live video wallpapers on the OpenGL ES branch (`SurfaceTexture` + ExoPlayer/Media3).
