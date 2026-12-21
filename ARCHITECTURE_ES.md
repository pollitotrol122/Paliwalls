# Arquitectura de Paliwalls (Estable — HWUI / Canvas + AGSL)

**Paliwalls** (`com.patiux.paliwalls`) es un *Live Wallpaper* para Android enfocado en fluidez a 120 Hz, estética Material You / Liquid Glass y bajo consumo energético mediante caché GPU (`RenderNode`), compilación perezosa de shaders AGSL (`RuntimeShader`) y degradación térmica/de batería automática.

---

## 1. Estrategia de Branches e Identidad

* **`main` (`com.patiux.paliwalls` — Estable, HWUI / Canvas + AGSL):** Motor principal basado en `SurfaceHolder.lockHardwareCanvas()`, `RenderNode` y `RuntimeShader` (AGSL en Android 13+ / `minSdk = 33`). Recomendado para la release `v1.0`.
* **`labs-opengl` (`com.patiux.paliwalls.lab` — Experimental, OpenGL ES 3.0):** Motor experimental en OpenGL ES 3.0 con *GPU instancing*, geometría 3D nativa y compatibilidad desde Android 8.0 (`minSdk = 26`), pensado también como base futura para efectos avanzados (como fondos en video con `SurfaceTexture` en `v1.1`/`v2.0`).

---

## 2. Arquitectura del Motor (`SuperWallpaperService.kt`)

### Hilos, sincronización y decodificación
* **Hilo dedicado (`PaliwallsRenderThread`):** `HandlerThread` con `THREAD_PRIORITY_DISPLAY` evita bloquear el *Main Thread* si `SurfaceFlinger` tarda al despertar.
* **Sincronización estricta (`renderLock`):** Protege todos los intercambios de `Bitmap`, enlaces `setInputShader()`, caché de `Goofy3DTransitions` y `RenderNode.discardDisplayList()`. `lockHardwareCanvas()` se ejecuta siempre fuera de `renderLock`.
* **Cero asignaciones por frame:** Matrices, `Paint`, `Path`, `RectF` y buffers de partículas/3D se pre-asignan y reutilizan a 120 Hz (incluyendo `density` e `isTablet` cacheados y `particlePaint.color` izado fuera del bucle de 1,150 partículas).
* **Decodificación asíncrona y recorte único (`loadAndCenterCropUri`):** Dos pasadas con `inJustDecodeBounds` + `inSampleSize` potencia de 2 y un solo `Canvas + Matrix` con `Paint.FILTER_BITMAP_FLAG`, ejecutado fuera del *Main Thread* en `sharedScheduleExecutor` con cancelación de carreras mediante `wallpaperLoadSeq`. Reduce picos de RAM en ~60–85% en fotos de alta resolución.
* **Compilación perezosa y caché de shaders AGSL:** `ensureActiveLockShaderLocked()` y `ensureActiveHomeShaderLocked()` compilan únicamente el `RuntimeShader` activo y reutilizan shaders compilados entre cambios de fondo re-enlazando `imageShader` sobre `cachedLockBmpShader` / `cachedHomeBmpShader`. Al cambiar de animación en vivo desde Configuración, `loadConfigs()` compila y enlaza el nuevo shader de inmediato.
* **Rotación suave (`260 ms`) y vista previa sin destello negro:** `handleSurfaceResize()` deduplica eventos concurrentes (`lastHandledResizeW/H`), prioriza el lado visible primero, omite frames negros mientras decodifica el arranque inicial y ejecuta un fundido de 260 ms (`ROTATION_FADE_DURATION_NS`) en cambios reales de orientación sin sobrescribir fundidos de horario de 900 ms.

### Orden de capas en `drawContentOnRenderThread`
1. **Pase refractivo opcional (Carga Liquid You):** Si `chargingSystem.needsSceneRefraction()` es `true` (Tier 0 en teléfono durante conexión, despertar cargando o desconexión), la escena se graba en `chargingRefractNode` y se dibuja con `CHARGING_PULSE_REFRACT_AGSL`. Al concluir, `chargingRefractNode` se descarta inmediatamente.
2. **Fondo negro AMOLED base.**
3. **Pantalla de Bloqueo (`unlockProgress < 1f`):**
   * Omitida si el Fondo Musical cubre por completo o si está activa la transición 3D `"Goofy ah trancision"`.
   * Aplica animación de encendido + oscurecimiento independiente (`uDim` interno en shaders o `dimPaint`).
4. **Fondo Musical (`isMusicEnabled && wakeProgress > 0f`):**
   * Base cacheada en `RenderNode` (`mesh` o `blur` clásico 150f) + halos dinámicos `MusicEdgeGlow` + carátula con máscara suave + *scrim*.
5. **Pantalla de Inicio (`unlockProgress > 0f`):**
   * Transición de desbloqueo + parallax con física de resorte (offsets nativos del launcher con autocuración táctil) + oscurecimiento de Inicio.
6. **Capa Climática (AGSL, Android 13+):**
   * Secuencial tras el desbloqueo, con caché GPU (`RenderNode`) en reposo, recompilación solo cuando cambia `activeWeatherShaderType` y DRS (escalado dinámico de resolución) en movimiento o calor (descartando `drsWeatherNode` al asentarse).
7. **Overlay de Carga (`ChargingParticleSystem`):**
   * Partículas de borde o capa estática *Liquid You* (y alertas críticas de batería al 20% / 15%).

---

## 3. Catálogo de Efectos

### Animaciones de Encendido (`wake_type`)
* `"Fundido suave (Soft Drop)"` — Fallback universal y de Tier 2.
* `"Onda de Partículas (Pixel Ripple)"` — Onda radial con partículas Material You (AGSL).
* `"Lente Líquida (Liquid Lens)"` — Refracción radial orgánica con dispersión prismática y brillo especular *HDR-feel* (AGSL).
* `"Amanecer OLED (Luma Bloom)"` — Despierta primero las zonas luminosas con halo OLED suave (AGSL).
* `"Cristal Estriado (Fluted Glass)"` — Columnas verticales de vidrio acanalado con filamento Fresnel y acento Material You (AGSL).
* `"Goofy ah encendido"` *(Easter Egg, 7 toques en `"PALIWALLS"`)* — 9 bloques 3D extruidos entrando en perspectiva (`Goofy3DTransitions`).

### Transiciones de Desbloqueo (`transition_type`)
* `"Crossfade Normal"` — Fallback universal y de Tier 2.
* `"Barrido de Partículas (Pixel Sweep)"` — Barrido horizontal con partículas (AGSL).
* `"Ola de Cristal (Liquid Wave)"` — Ondas concéntricas refractivas desde la zona de huella (AGSL).
* `"Pulso de Cristal (Liquid Pulse)"` — Onda óptica sedosa estilo Apple (`PathInterpolator(0.24, 0.64, 0.28, 1.0)`, banda expandida `0.36× → 1.0×`, refracción centrada libre de fantasmas, velo luminoso difuminado con acento Material You y salida suave `0.58 → 1.0` en AGSL).
* `"Fundido a Blur (Estilo iOS)"` — `RenderNode` con `RenderEffect.createBlurEffect(60f)`.
* `"Goofy ah trancision"` *(Easter Egg)* — Doble tarjeta 3D girando 90° alrededor de un núcleo central (`Goofy3DTransitions`).

### Fondo Musical (`music_bg_style`)
* `"mesh"`: Malla de color o perímetro sólido (oscuro/claro) con 2 halos de acento (`MusicEdgeGlow`) que realizan un barrido luminoso con aterrizaje cúbico suave (`2800 ms` Tier 0 / `1750 ms` Tier 1) al cambiar de canción.
* `"blur"`: Desenfoque clásico `150f` + velo de color.
* **Regla de despertar rápido:** Cuando el Fondo Musical cubre la pantalla al encender, usa `DecelerateInterpolator(2.5f)` con tope de `1200 ms` y omite `rippleAnimator`.

### Carga (`charging_style`)
* `"particles"`: Partículas en U por el borde físico del puerto USB-C (respetando rotación) + fade oscuro AGSL.
* `"liquid_pulse"`: Ondas *Liquid You* con refracción real al conectar (`1700 ms`), al encender pantalla cargando (`1550 ms` tras respiro de ~125 ms) y al desconectar (`650 ms` / `850 ms` / `450 ms`), y capa estática liviana en reposo.

---

## 4. Subsistemas Compartidos (UI, Fondos, Clima, Música y `.palisave`)

* **Localización Bilingüe de Interfaz (`PaliwallsLocale.kt`, `res/values/strings.xml`, `res/values-es/strings.xml`, `res/xml/locales_config.xml`):** Interfaz en inglés y español sin dependencias externas con cambio instantáneo en Configuración (**Con el sistema / Español / English**, guardado en `app_language` sin recrear `MainActivity` ni sobrescribir `LocalContext`). El inglés actúa como idioma base por defecto para cualquier idioma del sistema distinto al español, las búsquedas de Open-Meteo/`Geocoder` siguen el idioma activo y los valores internos del motor en `"WallpaperPrefs"` permanecen 100% intactos.
* **Fondos por Horario (`WallpaperScheduleManager.kt`):** De 2 a 6 franjas horarias con salto circular a medianoche, fundido cruzado de `900 ms`, herencia automática del menú principal en el Horario 1 cuando está vacío y registro dinámico de `ACTION_TIME_TICK` (`updateTimeTickRegistration()`, solo activo mientras el horario está encendido → ~1,440 despertares diarios menos en reposo).
* **Recortador Nativo Compose y Soporte Tablet/Plegables (`PaliwallsCropScreen.kt`, `DeviceDisplayHelper.kt`, `OriginalWallpaperStore.kt`):** Detección en tiempo real de tablets y plegables (`WindowInfoTracker` + sensor de bisagra), flujo guiado de doble recorte horizontal + vertical (`*_land` + vertical) en tablets y conservación de copias originales internas para reajustar sin pérdida.
* **Clima Automático (`WeatherManager.kt`):** Búsqueda de ciudades y pronóstico vía Open-Meteo (traducción de códigos WMO → 5 shaders climáticos), detección única en primer plano con `FusedLocationProviderClient` y actualización horaria silenciosa mediante `WeatherUpdateWorker` (`WorkManager`, solo con internet y sin batería baja).
* **Pipeline Musical (`MusicListenerService.kt`):** Seguimiento en tiempo real vía `MediaSessionManager.OnActiveSessionsChangedListener` y `MediaController.Callback` (detecta pausas, cierres o fin de video en YouTube/Spotify/Salt Player aunque no republiquen notificación), con ventana de gracia de `2.5 s` en *buffering*/saltos, cortocircuito total cuando `music_background` está desactivado, sincronización/autocuración vía `ACTION_MUSIC_SYNC_REQUEST` (`RECEIVER_NOT_EXPORTED`, `EXTRA_VERIFY_ONLY`), clave por metadatos + ventana de `4 s` para carátulas tardías, hash perceptual FNV-1a 16×16 sin asignaciones y compresión `WEBP_LOSSY` (calidad 92) en un *executor* auto-expirable a los 15 s. En `SuperWallpaperService`, la decodificación de carátulas corre asíncronamente en `sharedMusicExecutor` con cancelación `musicLoadSeq`.
* **Copias de Seguridad `.palisave` (`PaliSaveManager.kt`, `PaliSaveDialogs.kt`):** Formato ZIP agnóstico del motor (v1, intercambiable entre Stable y OpenGL Lab) sobre Android SAF (`CreateDocument` / `OpenDocument`). Exporta únicamente la configuración guardada (nunca borradores sin aplicar), excluye claves hardware/sensibles (`charging_port_edge`, `app_theme_mode`, `app_language`, `goofy_easter_egg_unlocked`, GPS/ciudad de clima) y aplica 6 escudos de seguridad obligatorios en cada importación:
  1. Sello de integridad **HMAC-SHA256** (banner rojo si el archivo fue modificado externamente, sin bloquear la inspección).
  2. Protección **Zip Slip** (lista blanca estricta de rutas + verificación canónica).
  3. Protección **Zip Bomb** (conteo de bytes en *streaming*: máx. 32 entradas, 100 KB/JSON, 20 MB/imagen, 150 MB total).
  4. Protección **Image Bomb** (`inJustDecodeBounds` ≤ 8192 px / 40 MP + recodificación JPEG limpia calidad 93 con orientación EXIF horneada).
  5. Lista blanca estricta de claves `prefs.json` y *clamping* a rangos de UI (más verificación exacta de `ComponentName.packageName` para el permiso de notificaciones de Fondo Musical).
  6. *Staging* atómico en `cacheDir/palisave_staging_<uuid>` con barrido de huérfanos, recarga inmediata garantizada mediante `palisave_import_nonce` y archivos con *timestamp* para invalidar caché.

---

## 5. Niveles de Energía, Térmicos e Higiene de Memoria (`getPowerSaveTier()`)

| Tier | Condición | Comportamiento |
| :--- | :--- | :--- |
| **Tier 0** | Normal | Calidad completa (`quality = 1.0`), refracción real de carga, dispersión prismática y halos completos. |
| **Tier 1** | Modo Ligero, batería ≤ 20%, Ahorro del sistema o calor Moderado/Severo | `quality = 0.0` (1 lectura por píxel), DRS en clima, menos partículas, sin refracción de escena en carga. |
| **Tier 2** | Batería ≤ 15% (sin cargar) o calor Crítico | Fuerza *Soft Drop* y *Crossfade Normal*, desactiva animaciones de clima y halos musicales. |

* **Higiene de memoria e hilos:** `sharedScheduleExecutor` y `sharedMusicExecutor` expiran sus hilos tras 15 s de inactividad (`allowCoreThreadTimeOut(true)`) y nunca se destruyen al cerrar un motor de vista previa; `onTrimMemory()` descarta display lists regenerables (`chargingRefractNode`, `drsWeatherNode`, `homeBlurredNode`, cachés de clima/música y `Goofy3DTransitions`) bajo `renderLock`; `MainActivity.onStop()` limpia la caché en RAM de Coil.

---

## 6. Diccionario de `"WallpaperPrefs"`

* **Fondos principales:** `lock_uri`, `home_uri`, `lock_uri_land`, `home_uri_land`.
* **Horarios:** `schedule_wallpapers_enabled`, `schedule_wallpapers_count`, `schedule_wallpapers_slots_json`.
* **Encendido:** `wake_type`, `wake_duration`, `wake_zoom`, `ripple_duration`, `wake_particle_density`, `wake_glass_intensity`.
* **Desbloqueo:** `transition_type`, `unlock_duration`, `unlock_zoom`, `unlock_particle_density`, `unlock_glass_intensity`.
* **Música:** `music_background`, `music_bg_style`, `music_zoom`, `music_scrim`.
* **Carga:** `charging_enabled`, `charging_style`, `charging_u_height`, `charging_port_edge`, `charging_particle_density`, `charging_pulse_height`.
* **Clima:** `weather_type`, `auto_weather_resolved`, `weather_unlock_anim_enabled`, `weather_lat`, `weather_lon`, `weather_city_name`, `auto_weather_last_update`.
* **Oscurecimiento y Parallax:** `dim_manual_level`, `home_dim_in_light_mode`, `dim_auto_dark_mode`, `lock_dim_level`, `lock_dim_in_light_mode`, `parallax_enabled`, `parallax_page_count`, `parallax_home_page`.
* **App, Energía, Easter Egg y Sync:** `app_theme_mode`, `app_language`, `battery_saver_enabled`, `light_mode_enabled`, `goofy_easter_egg_unlocked`, `palisave_import_nonce`.

---

## 7. Material You, Reglas de Oro y Notas de One UI

* **Colores dinámicos (`onComputeColors()`):** Nunca devuelve `null` durante el arranque asíncrono (usa una decodificación rápida ~128 px desde preferencias/horario como respaldo inmediato). Extrae colores semilla vívidos antes del oscurecimiento y calcula `colorHints` (contraste de barra de estado/reloj) sobre la muestra oscurecida, deduplicando `notifyColorsChanged()` para evitar el *throttling* de Android.
* **Comportamiento de Samsung One UI:** A diferencia de AOSP/Android puro (que regenera Monet automáticamente al recibir `notifyColorsChanged()`), el selector *Paleta de colores* de One UI aplica cambios de paleta de forma manual, aunque sí actualiza de inmediato los `colorHints` de contraste de texto/íconos.
* **Watchdog de desbloqueo (`220 ms`):** En `onVisibilityChanged(true)`, protege contra carreras con `ACTION_USER_PRESENT` o dispositivos sin bloqueo.
* **Protección de desconexión con pantalla apagada:** `onScreenWakeWhileCharging()` verifica `isPhysicallyPlugged` para no lanzar la ola de encendido durante el *debounce* de `350 ms` de desconexión.
* **Privacidad y respaldos:** No usar `MANAGE_EXTERNAL_STORAGE`; `android:allowBackup="false"` evita restauraciones de URIs locales/GPS por Auto Backup y delega las copias portables a `.palisave`.

---

## 8. Compilación Release y Optimización R8

La configuración de `release` en `app/build.gradle.kts` y `app/proguard-rules.pro` aplica minificación completa con **R8** y limpieza de recursos/dependencias para minimizar tanto el tamaño del APK como la memoria DEX residente del proceso del Live Wallpaper:

* **Identidad y manifiesto:** `applicationId = "com.patiux.paliwalls"` (`namespace = "com.example.smarttransitions"`, `wallpaper.xml` con FQCN explícito `com.example.smarttransitions.MainActivity`), `minSdk = 33` y `android:allowBackup="false"`.
* **Minificación y reducción de recursos (`app/build.gradle.kts`):** `isMinifyEnabled = true`, `isShrinkResources = true` y `proguard-android-optimize.txt` + `proguard-rules.pro`.
* **Limpieza de dependencias heredadas:** Se eliminaron `ucrop`, `androidx.appcompat`, la declaración de `UCropActivity` en `AndroidManifest.xml` y el repositorio `jitpack.io`, dado que el recortador nativo actual corre 100% en Jetpack Compose y `MainActivity` usa `ComponentActivity` con tema nativo del sistema.
* **Filtrado de idiomas y metadatos:** `androidResources { localeFilters += listOf("es", "en") }` elimina más de 70 tablas de idiomas no utilizadas de bibliotecas externas, y `packaging.resources.excludes` descarta `DebugProbesKt.bin` y metadatos de licencia/compilación en `release`.
* **Reglas quirúrgicas (`app/proguard-rules.pro`):**
  * Conserva los puntos de entrada de Android (`MainActivity`, `SuperWallpaperService`, `MusicListenerService`) y el constructor reflexivo `(Context, WorkerParameters)` de `WeatherUpdateWorker` / `ListenableWorker` para `WorkManager`.
  * Elimina `Log.v`, `Log.d` y `Log.i` en `release` mediante `-assumenosideeffects`, preservando `Log.w` y `Log.e` para diagnósticos reales de compilación AGSL/render.
  * Conserva `SourceFile,LineNumberTable` (con `-renamesourcefileattribute SourceFile`) para desofuscar trazas con `app/build/outputs/mapping/release/mapping.txt`.
* **Impacto medido (`assembleRelease`):** APK reducido de **27.83 MB → 4.30 MB (−84.5%)**, bytecode de **3 archivos DEX (25.29 MB) → 1 solo DEX (2.75 MB, −89.1%)** y `resources.arsc` de **820 KB → 19 KB (−97.7%)**.

---

## 9. Roadmap

* **Listo para `v1.0`:** Fondos por defecto integrados (`fondo_inicio.jpg`, `fondo_prueba.jpg`, `preview_default.jpg`), ícono adaptativo Material You (Monochrome), interfaz bilingüe EN/ES, sistema de copias `.palisave`, R8 optimizado e identidad final `com.patiux.paliwalls`. Release en GitHub con 2 APKs: `Stable` (recomendada) y `OpenGL-Lab` (experimental).
* **Futuro (`v1.1` / `v2.0`):** Modularizar `SuperWallpaperService.kt` en archivos separados, soporte opcional de háptica al encender/desbloquear y fondos en video sobre la branch OpenGL ES (`SurfaceTexture` + ExoPlayer/Media3).
