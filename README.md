# Paliwalls

![Version](https://img.shields.io/badge/version-v1.0.0-blue)
![Android](https://img.shields.io/badge/Android-13%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)
![Shaders](https://img.shields.io/badge/Shaders-AGSL-FF6F00)

*Read this in [Español](#español).*

**Paliwalls** is an Android live wallpaper app built with **Kotlin**, **Jetpack Compose**, and custom **AGSL** shaders. It focuses on smooth, reactive visuals for phones, foldables, and tablets—responding to your weather, charging state, music playback, and daily schedule.

---

### Previews

<details>
<summary><b>Wake Animations (Lock Screen) — 5 previews</b></summary>

#### Fluted Glass

https://github.com/user-attachments/assets/20478962-16d9-4c23-bcdc-281c84459770

#### Luma Bloom

https://github.com/user-attachments/assets/8cbe24cc-87e7-4d38-966e-2829ce30844e

#### Liquid Lens

https://github.com/user-attachments/assets/e79b8e13-d7ec-4ff5-ad9c-4fcc6ceac6c1

#### Pixel Ripple

https://github.com/user-attachments/assets/677422bf-4c0c-4d82-a359-455b9453f406

#### Soft Drop

https://github.com/user-attachments/assets/70e98530-846b-4c12-95de-9d37f9ed811a

</details>

<details>
<summary><b>Unlock Transitions (Lock → Home) — 5 previews</b></summary>

#### Liquid Pulse

https://github.com/user-attachments/assets/c89d1a12-a74f-4c6d-b648-b73db9f1574d

#### Liquid Wave

https://github.com/user-attachments/assets/76e0bfa9-e80f-4679-a4eb-c1687f2acda9

#### Pixel Sweep

https://github.com/user-attachments/assets/758312ba-c111-4edf-a195-0e99f786d195

#### Blur Fade

https://github.com/user-attachments/assets/19a03758-f4f6-4e25-a8cc-519119331765

#### Crossfade

https://github.com/user-attachments/assets/b8b131e0-9bc8-4a5f-ba84-af3a5139bead

</details>

---

### Features

* **AGSL Shaders & Wake / Unlock Animations**
  * Hardware-accelerated animations triggered on **screen wake** (*Fluted Glass*, *Luma Bloom*, *Liquid Lens*, *Pixel Ripple*, *Soft Drop*) and **unlock** (*Liquid Pulse*, *Liquid Wave*, *Pixel Sweep*, *Blur Fade*, *Crossfade*).
  * Smooth parallax scrolling and independent home/lock dimming controls.
* **Dynamic Weather Effects**
  * Animated overlays for sunny (lens flares), fog, rain (refracting droplets), thunderstorm (dual-bolt lightning), and snow.
  * Supports manual weather selection or one-tap coarse location detection via Open-Meteo, with automatic battery-saving tiers.
* **Charging Animations**
  * Reactive **Particles** and **Liquid You** wave styles with customizable port edge, border coverage, and particle density.
* **Music Integration**
  * Dynamic **Mesh** or **Blur** background styles synced in real time to your currently playing album art, featuring smooth edge-glow motion.
* **Scheduled Wallpapers**
  * Set up to **6 time-based slots** for distinct home and lock screen wallpapers throughout the day with smooth crossfades.
* **Multi-Device, Bilingual UI & Material You**
  * Adaptive layouts, built-in cropper, and dual landscape/portrait wallpaper support for phones, foldables, and tablets.
  * In-app **English & Spanish** language switcher and dynamic Material You color extraction.
* **Backup & Restore (`.palisave`)**
  * Export and selectively import your wallpaper setups, schedules, and tablet crops using `.palisave` files.

### Requirements

* **Android 13 (API 33) or higher** (required for AGSL `RuntimeShader`).

### Installation

1. Go to the [Releases](../../releases) page and download the latest signed `.apk` (`Paliwalls-v1.0.0.apk`).
2. Open it on your Android device and allow installation from unknown sources if prompted.
3. Open **Paliwalls**, grant only the optional permissions you want to use, and set it as your live wallpaper.

### Privacy & Permissions

* **Zero tracking or analytics:** Paliwalls runs locally on your device.
* **Coarse Location *(optional)*:** Used only when you tap detect location for automatic weather (fetches forecast from Open-Meteo). Coordinates and city names are automatically excluded from `.palisave` backups.
* **Notification Access *(optional)*:** Used strictly in read-only mode to read active media playback state and album artwork for Music Background.

### Known Android & OEM Notes

* **After reboot (Direct Boot):** Android displays the system's static fallback wallpaper until your first unlock; Paliwalls resumes automatically right after unlocking.
* **Samsung One UI Color Palette:** One UI updates system *Color Palette* themes manually rather than automatically on live wallpaper changes, though dark/light lock screen clock and status bar contrast updates immediately.

### Tech Stack

* **Language:** Kotlin
* **UI:** Jetpack Compose + Material You
* **Graphics:** Android Graphics Shading Language (AGSL)
* **Architecture:** See [ARCHITECTURE_EN.md](ARCHITECTURE_EN.md) for full technical details.

### Feedback & Issues

If you find a bug on your device, feel free to open an **Issue** in this repository—fixes for `v1.0.0` will be released as `v1.0.x` patches.

### Author

Developed by **Patiux**.

---

## Español

**Paliwalls** es una aplicación de fondos de pantalla animados para Android construida con **Kotlin**, **Jetpack Compose** y shaders personalizados en **AGSL**. Está diseñada para ofrecer efectos fluidos y reactivos en celulares, plegables y tablets, respondiendo al clima, al estado de carga, a tu música y a tus horarios del día.

> 🎬 **Vistas previas:** Puedes ver las 10 animaciones de encendido y desbloqueo en la sección [Previews](#previews) arriba.

### Características

* **Shaders AGSL y animaciones de encendido / desbloqueo**
  * Animaciones aceleradas por hardware al **encender la pantalla** (*Cristal Estriado / Fluted Glass*, *Amanecer OLED / Luma Bloom*, *Lente Líquida / Liquid Lens*, *Onda de Partículas / Pixel Ripple* y *Fundido suave*) y al **desbloquear** (*Pulso de Cristal / Liquid Pulse*, *Ola de Cristal / Liquid Wave*, *Barrido de Partículas / Pixel Sweep*, *Fundido a Blur* y *Crossfade*).
  * Desplazamiento con paralaje fluido y controles independientes de atenuación (*dimming*) para inicio y bloqueo.
* **Efectos de clima dinámicos**
  * Animaciones para soleado (destellos de lente), neblina, lluvia (gotas con refracción), tormenta eléctrica (relámpagos dobles) y nieve.
  * Detección automática mediante ubicación aproximada con un toque (vía Open-Meteo) o selección manual, con niveles automáticos de ahorro de batería.
* **Animaciones de carga**
  * Estilos reactivos de **Partículas** y **Pulso líquido (Liquid You)** con borde de puerto, cobertura y densidad personalizables.
* **Integración musical**
  * Fondos dinámicos en modo **Mesh** o **Blur** sincronizados en tiempo real con la portada de la música que estás escuchando, con halos animados en los bordes.
* **Fondos programados**
  * Configura hasta **6 franjas horarias** distintas para cambiar automáticamente tus fondos de inicio y bloqueo durante el día con transiciones suaves.
* **Multidispositivo, idioma bilingüe y Material You**
  * Interfaz adaptable, recortador integrado y soporte dual horizontal/vertical para teléfonos, plegables y tablets.
  * Cambio instantáneo de idioma (**Español e Inglés**) en Configuración y extracción dinámica de colores Material You.
* **Respaldo y restauración (`.palisave`)**
  * Exporta e importa de forma selectiva tus fondos, horarios y recortes en archivos `.palisave`.

### Requisitos

* **Android 13 (API 33) o superior** (necesario para `RuntimeShader` de AGSL).

### Instalación

1. Ve a la sección de [Releases](../../releases) y descarga el `.apk` firmado más reciente (`Paliwalls-v1.0.0.apk`).
2. Ábrelo en tu dispositivo Android y permite la instalación de fuentes desconocidas si el sistema te lo pide.
3. Abre **Paliwalls**, concede solo los permisos opcionales que desees usar y establécelo como fondo animado.

### Privacidad y permisos

* **Sin telemetría ni rastreo:** Paliwalls funciona de forma local en tu dispositivo.
* **Ubicación aproximada *(opcional)*:** Solo se usa al pulsar detectar ubicación para el clima automático (consulta el pronóstico en Open-Meteo). Las coordenadas y la ciudad se excluyen automáticamente de las copias `.palisave`.
* **Acceso a notificaciones *(opcional)*:** Se usa únicamente en modo de solo lectura para obtener el estado de reproducción y la carátula del Fondo Musical.

### Notas de Android y capas de fabricante

* **Al reiniciar el equipo (Direct Boot):** Android muestra el fondo estático predeterminado hasta el primer desbloqueo; Paliwalls se activa automáticamente justo después de desbloquear.
* **Paleta de colores en Samsung One UI:** One UI actualiza el tema global de *Paleta de colores* de forma manual y no automática con fondos animados, aunque el contraste claro/oscuro del reloj y la barra de estado sí se actualiza al instante.

### Tecnologías

* **Lenguaje:** Kotlin
* **Interfaz:** Jetpack Compose + Material You
* **Gráficos:** Android Graphics Shading Language (AGSL)
* **Arquitectura:** Consulta [ARCHITECTURE_ES.md](ARCHITECTURE_ES.md) para más detalles del proyecto.

### Reportar bugs

Si encontraste algún problema en tu dispositivo agradeceria que abrieras un **Issue** en este repositorio; las correcciones para `v1.0.0` irán saliendo como parches `v1.0.x`.

### Autor

Desarrollado por **Patiux**.
