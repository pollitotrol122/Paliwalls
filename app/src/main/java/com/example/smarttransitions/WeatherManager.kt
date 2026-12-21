package com.example.smarttransitions

import android.annotation.SuppressLint
import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

data class WeatherSyncResult(
    val success: Boolean,
    val message: String,
    val cityName: String = "",
    val resolvedWeather: String = "Soleado"
)

data class CitySearchResult(
    val name: String,
    val admin1: String,
    val country: String,
    val latitude: Double,
    val longitude: Double
) {
    val shortLabel: String
        get() = when {
            admin1.isNotEmpty() && !admin1.equals(name, ignoreCase = true) -> "$name, $admin1"
            country.isNotEmpty() -> "$name, $country"
            else -> name
        }

    val subtitle: String
        get() = listOf(admin1, country)
            .filter { it.isNotEmpty() && !it.equals(name, ignoreCase = true) }
            .distinct()
            .joinToString(", ")
}

object WeatherManager {

    // ⚠️ Verifica que este nombre sea el mismo que usas en MainActivity y SuperWallpaperService
    const val PREFS_NAME = "WallpaperPrefs"
    private const val WORK_NAME = "PaliwallsHourlyWeatherWork"

    // ✨ Traduce el código oficial WMO de Open-Meteo a tus 5 shaders de Paliwalls
    fun mapWmoCodeToShader(code: Int): String = when (code) {
        0, 1, 2 -> "Soleado"                                         // Despejado o parcialmente nublado
        3, 45, 48 -> "Neblina"                                       // Nublado denso o neblina
        51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> "Lluvia" // Llovizna o lluvia
        71, 73, 75, 77, 85, 86 -> "Nieve"                            // Nieve o aguanieve
        95, 96, 99 -> "Tormenta"                                     // Tormenta eléctrica
        else -> "Soleado"
    }

    private fun isValidCoords(lat: Double, lon: Double): Boolean {
        return !(lat == 0.0 && lon == 0.0) && lat in -90.0..90.0 && lon in -180.0..180.0
    }

    // ✨ Programa la actualización silenciosa cada 60 min (solo con internet y sin batería baja)
    fun scheduleHourlyUpdates(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<WeatherUpdateWorker>(60, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    // ✨ Cancela toda tarea en segundo plano si el usuario elige modo manual o desactivado
    fun cancelHourlyUpdates(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
    }

    // ✨ Detección única en cascada (Wi-Fi/Antenas -> Fallback caché -> Guardado inmediato -> Nombre)
    @SuppressLint("MissingPermission")
    suspend fun detectLocationOnceAndSync(context: Context): WeatherSyncResult {
        val locManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val isLocationOn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            locManager.isLocationEnabled
        } else {
            @Suppress("DEPRECATION")
            locManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ||
                    locManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        }

        if (!isLocationOn) {
            return WeatherSyncResult(
                success = false,
                message = context.paliString(R.string.weather_msg_enable_location)
            )
        }

        val fusedClient = LocationServices.getFusedLocationProviderClient(context)
        val tokenSource = CancellationTokenSource()

        // 1. Intento principal rápido por red/Wi-Fi con límite de 8 segundos
        var location: Location? = withTimeoutOrNull(8000L) {
            suspendCancellableCoroutine { cont ->
                cont.invokeOnCancellation { tokenSource.cancel() }
                fusedClient.getCurrentLocation(
                    Priority.PRIORITY_BALANCED_POWER_ACCURACY,
                    tokenSource.token
                ).addOnSuccessListener { loc ->
                    if (cont.isActive) cont.resume(loc)
                }.addOnFailureListener {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
        if (location == null) tokenSource.cancel()

        // 2. Fallback automático a la última ubicación válida en caché del sistema
        if (location == null || !isValidCoords(location.latitude, location.longitude)) {
            location = withTimeoutOrNull(3000L) {
                suspendCancellableCoroutine { cont ->
                    fusedClient.lastLocation
                        .addOnSuccessListener { loc -> if (cont.isActive) cont.resume(loc) }
                        .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                }
            }
        }

        if (location == null || !isValidCoords(location.latitude, location.longitude)) {
            return WeatherSyncResult(
                success = false,
                message = context.paliString(R.string.weather_msg_no_signal)
            )
        }

        val lat = location.latitude
        val lon = location.longitude

        // 3. Guardamos coordenadas de inmediato (la verdad absoluta para el clima)
        val fallbackLabel = String.format(Locale.US, "%.2f, %.2f", lat, lon)
        val resolvedName = resolveCityNameAsync(context, lat, lon) ?: fallbackLabel

        saveCoordinates(context, lat, lon, resolvedName)

        // 4. Descargamos el clima actual al instante
        return fetchAndSaveWeather(context)
    }

    // Searches up to 5 city/district matches using the active app UI language
    suspend fun searchCities(query: String, languageTag: String = "en"): List<CitySearchResult> =
        withContext(Dispatchers.IO) {
            val cleanQuery = query.trim()
            if (cleanQuery.length < 2) return@withContext emptyList()

            try {
                val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
                val safeLang = if (languageTag.equals("es", ignoreCase = true)) "es" else "en"
                val urlStr = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=5&language=$safeLang&format=json"
                val body = httpGet(urlStr) ?: return@withContext emptyList()

                val results = JSONObject(body).optJSONArray("results") ?: return@withContext emptyList()
                val list = mutableListOf<CitySearchResult>()
                for (i in 0 until results.length()) {
                    val item = results.getJSONObject(i)
                    val lat = item.optDouble("latitude", 0.0)
                    val lon = item.optDouble("longitude", 0.0)
                    if (isValidCoords(lat, lon)) {
                        list.add(
                            CitySearchResult(
                                name = item.optString("name", cleanQuery),
                                admin1 = item.optString("admin1", ""),
                                country = item.optString("country", ""),
                                latitude = lat,
                                longitude = lon
                            )
                        )
                    }
                }
                list
            } catch (_: Exception) {
                emptyList()
            }
        }

    // ✨ Guarda la opción elegida de la lista y descarga su clima al momento
    suspend fun selectCityAndSync(context: Context, city: CitySearchResult): WeatherSyncResult {
        saveCoordinates(context, city.latitude, city.longitude, city.shortLabel)
        return fetchAndSaveWeather(context)
    }

    // ✨ Consulta los ~200 bytes de Open-Meteo usando las coordenadas guardadas y actualiza el shader
    suspend fun fetchAndSaveWeather(context: Context): WeatherSyncResult =
        withContext(Dispatchers.IO) {
            val res = context.createLocalizedResources()
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lat = prefs.getString("weather_lat", null)?.toDoubleOrNull()
            val lon = prefs.getString("weather_lon", null)?.toDoubleOrNull()
            val rawCity = prefs.getString("weather_city_name", "Sin ubicación") ?: "Sin ubicación"
            val displayCity = localizeCityName(res, rawCity)

            if (lat == null || lon == null || !isValidCoords(lat, lon)) {
                return@withContext WeatherSyncResult(false, res.getString(R.string.weather_msg_detect_first))
            }

            try {
                val urlStr = String.format(
                    Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=weather_code",
                    lat,
                    lon
                )
                val body = httpGet(urlStr)
                    ?: return@withContext WeatherSyncResult(false, res.getString(R.string.weather_msg_connect_failed))

                val wmoCode = JSONObject(body).getJSONObject("current").getInt("weather_code")
                val mappedShader = mapWmoCodeToShader(wmoCode)

                prefs.edit()
                    .putString("auto_weather_resolved", mappedShader)
                    .putLong("auto_weather_last_update", System.currentTimeMillis())
                    .apply()

                val localizedWeather = PaliwallsOptions.weatherDisplayTitle(res, mappedShader)
                WeatherSyncResult(
                    success = true,
                    message = res.getString(R.string.weather_msg_updated, localizedWeather, displayCity),
                    cityName = rawCity,
                    resolvedWeather = mappedShader
                )
            } catch (e: Exception) {
                WeatherSyncResult(false, res.getString(R.string.weather_msg_read_failed))
            }
        }

    private fun saveCoordinates(context: Context, lat: Double, lon: Double, cityName: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("weather_lat", lat.toString())
            .putString("weather_lon", lon.toString())
            .putString("weather_city_name", cityName)
            .apply()
    }

    private suspend fun resolveCityNameAsync(context: Context, lat: Double, lon: Double): String? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, context.resolvedAppLocale())

        return withTimeoutOrNull(3500L) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    geocoder.getFromLocation(lat, lon, 1) { addresses ->
                        val addr = addresses.firstOrNull()
                        val label = listOfNotNull(
                            addr?.subLocality ?: addr?.locality,
                            addr?.adminArea
                        ).distinct().joinToString(", ").ifEmpty { null }
                        if (cont.isActive) cont.resume(label)
                    }
                }
            } else {
                withContext(Dispatchers.IO) {
                    try {
                        @Suppress("DEPRECATION")
                        val addr = geocoder.getFromLocation(lat, lon, 1)?.firstOrNull()
                        listOfNotNull(
                            addr?.subLocality ?: addr?.locality,
                            addr?.adminArea
                        ).distinct().joinToString(", ").ifEmpty { null }
                    } catch (_: Exception) {
                        null
                    }
                }
            }
        }
    }

    private fun httpGet(urlString: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 6000
            }
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}

// ✨ Worker silencioso que corre cada hora en segundo plano sin usar GPS
class WeatherUpdateWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(WeatherManager.PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getString("weather_type", "Desactivado") != "Automático") {
            return Result.success()
        }
        val sync = WeatherManager.fetchAndSaveWeather(applicationContext)
        return if (sync.success) Result.success() else Result.retry()
    }
}