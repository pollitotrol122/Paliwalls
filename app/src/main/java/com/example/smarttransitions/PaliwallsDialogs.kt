package com.example.smarttransitions

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import java.util.Locale
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// ─────────────────────────────────────────────────────────────────────────────
// Contenedor base uniforme para pop-ups Material You
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun PaliDialogCard(
    title: String,
    onDismiss: () -> Unit,
    confirmText: String = paliString(R.string.common_done),
    maxWidthDp: Int = 460,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = maxWidthDp.dp)
                .heightIn(max = 640.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(28.dp)
                )
                .padding(20.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(14.dp))

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                content = content
            )

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(confirmText, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 1. Ajustes de Transición (Desbloqueo)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun TransitionSettingsDialog(
    duration: Float,
    onDurationChange: (Float) -> Unit,
    zoom: Float,
    onZoomChange: (Float) -> Unit,
    isSweepSelected: Boolean,
    isLiquidGlassSelected: Boolean,
    isGoofySelected: Boolean,
    particleDensity: Float,
    onParticleDensityChange: (Float) -> Unit,
    glassIntensity: Float,
    onGlassIntensityChange: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    PaliDialogCard(
        title = paliString(R.string.dialog_transition_title),
        onDismiss = onDismiss
    ) {
        Text(
            text = paliString(R.string.dialog_speed_ms, duration.toInt()),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
        Slider(
            value = duration,
            onValueChange = onDurationChange,
            valueRange = 300f..2000f
        )

        if (!isGoofySelected) {
            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = paliString(R.string.dialog_zoom_intensity, ((zoom - 1f) * 100).toInt()),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Slider(
                value = zoom,
                onValueChange = onZoomChange,
                valueRange = 1.0f..1.3f
            )
        }

        if (isSweepSelected && !isGoofySelected) {
            Spacer(modifier = Modifier.height(10.dp))
            PaliHorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = paliString(R.string.dialog_particle_density, (particleDensity * 100).toInt()),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Slider(
                value = particleDensity,
                onValueChange = onParticleDensityChange,
                valueRange = 0.1f..1.0f
            )
        }

        if (isLiquidGlassSelected && !isGoofySelected) {
            Spacer(modifier = Modifier.height(10.dp))
            PaliHorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = paliString(R.string.dialog_glass_intensity, (glassIntensity * 100).toInt()),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Slider(
                value = glassIntensity.coerceIn(0.25f, 1.00f),
                onValueChange = onGlassIntensityChange,
                valueRange = 0.25f..1.00f
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 2. Ajustes de Encendido (Pantalla de Bloqueo)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun WakeUpSettingsDialog(
    isRippleSelected: Boolean,
    isLiquidGlassSelected: Boolean,
    isGoofySelected: Boolean,
    wakeDuration: Float,
    onWakeDurationChange: (Float) -> Unit,
    rippleDuration: Float,
    onRippleDurationChange: (Float) -> Unit,
    zoom: Float,
    onZoomChange: (Float) -> Unit,
    particleDensity: Float,
    onParticleDensityChange: (Float) -> Unit,
    glassIntensity: Float,
    onGlassIntensityChange: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val durationLabel = if (isLiquidGlassSelected || isGoofySelected) {
        paliString(R.string.dialog_speed_ms, wakeDuration.toInt())
    } else {
        paliString(R.string.dialog_zoom_speed_ms, wakeDuration.toInt())
    }

    PaliDialogCard(
        title = paliString(R.string.dialog_wake_title),
        onDismiss = onDismiss
    ) {
        Text(
            text = durationLabel,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
        Slider(
            value = wakeDuration,
            onValueChange = onWakeDurationChange,
            valueRange = 300f..2000f
        )

        if (!isGoofySelected) {
            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = paliString(R.string.dialog_zoom_intensity, ((zoom - 1f) * 100).toInt()),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Slider(
                value = zoom,
                onValueChange = onZoomChange,
                valueRange = 1.0f..1.3f
            )
        }

        if (isRippleSelected && !isGoofySelected) {
            Spacer(modifier = Modifier.height(10.dp))
            PaliHorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = paliString(R.string.dialog_particle_speed_ms, rippleDuration.toInt()),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Slider(
                value = rippleDuration,
                onValueChange = onRippleDurationChange,
                valueRange = 300f..5000f
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = paliString(R.string.dialog_particle_density, (particleDensity * 100).toInt()),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Slider(
                value = particleDensity,
                onValueChange = onParticleDensityChange,
                valueRange = 0.1f..1.0f
            )
        }

        if (isLiquidGlassSelected && !isGoofySelected) {
            Spacer(modifier = Modifier.height(10.dp))
            PaliHorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = paliString(R.string.dialog_glass_intensity, (glassIntensity * 100).toInt()),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Slider(
                value = glassIntensity.coerceIn(0.25f, 1.00f),
                onValueChange = onGlassIntensityChange,
                valueRange = 0.25f..1.00f
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 3. Ajustes de Clima (Automático + Búsqueda manual + Animación al desbloquear)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun WeatherSettingsDialog(
    isAutoWeather: Boolean,
    onAutoWeatherToggle: (Boolean) -> Unit,
    savedCityName: String,
    resolvedAutoWeather: String,
    citySearchInput: String,
    onCitySearchInputChange: (String) -> Unit,
    cityResults: List<CitySearchResult>,
    isSyncingWeather: Boolean,
    isSearchingCities: Boolean,
    onDetectLocationOnce: () -> Unit,
    onSearchCities: () -> Unit,
    onSelectCity: (CitySearchResult) -> Unit,
    weatherUnlockAnimEnabled: Boolean,
    onWeatherUnlockAnimChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val res = LocalPaliResources.current
    val displayCity = localizeCityName(res, savedCityName)
    val displayWeather = PaliwallsOptions.weatherDisplayTitle(res, resolvedAutoWeather)

    PaliDialogCard(
        title = paliString(R.string.dialog_weather_title),
        onDismiss = onDismiss
    ) {
        SimpleSwitchRow(
            title = paliString(R.string.dialog_weather_auto_title),
            description = paliString(R.string.dialog_weather_auto_desc),
            checked = isAutoWeather,
            onCheckedChange = onAutoWeatherToggle
        )

        AnimatedVisibility(
            visible = isAutoWeather,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .padding(14.dp)
            ) {
                Text(
                    text = paliString(R.string.dialog_weather_status, displayCity, displayWeather),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(10.dp))

                FilledTonalButton(
                    onClick = onDetectLocationOnce,
                    enabled = !isSyncingWeather,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        text = if (isSyncingWeather) {
                            paliString(R.string.dialog_weather_detecting)
                        } else {
                            paliString(R.string.dialog_weather_detect_once)
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = paliString(R.string.dialog_weather_manual_search),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = citySearchInput,
                        onValueChange = onCitySearchInputChange,
                        placeholder = {
                            Text(
                                text = paliString(R.string.dialog_weather_city_hint),
                                style = MaterialTheme.typography.bodySmall
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    val canSearch = !isSearchingCities && !isSyncingWeather && citySearchInput.trim().length >= 2
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .alpha(if (canSearch) 1f else 0.42f)
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .clickable(enabled = canSearch, onClick = onSearchCities),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isSearchingCities) {
                            Text(
                                text = "...",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        } else {
                            PaliSearchIcon(
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }

                if (cityResults.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = paliString(R.string.dialog_weather_select_location),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        cityResults.forEach { option ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surface)
                                    .border(
                                        width = 1.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .clickable(enabled = !isSyncingWeather) {
                                        onSelectCity(option)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 9.dp)
                            ) {
                                Text(
                                    text = option.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (option.subtitle.isNotEmpty()) {
                                    Text(
                                        text = option.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        PaliHorizontalDivider(modifier = Modifier.padding(vertical = 14.dp))

        SimpleSwitchRow(
            title = paliString(R.string.dialog_weather_animate_title),
            description = paliString(R.string.dialog_weather_animate_desc),
            checked = weatherUnlockAnimEnabled,
            onCheckedChange = onWeatherUnlockAnimChange
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 4. Ajustes de Fondo Musical (Fiel a la realidad: portada de lado a lado + fade)
// ─────────────────────────────────────────────────────────────────────────────

private data class DemoCoverPalette(
    val meshTopLeft: Color,
    val meshTopRight: Color,
    val meshBottomLeft: Color,
    val meshBottomRight: Color,
    val meshBase: Color,
    val blurUniform: Color,
    val coverBg: Color,
    val coverAccentA: Color,
    val coverAccentB: Color,
    val coverAccentC: Color
)

private val MusicDemoPalettes = listOf(
    // 1. Portada oscura con resplandor sutil en extremos (estilo oscuro/neón)
    DemoCoverPalette(
        meshTopLeft = Color(0xFF09090D),
        meshTopRight = Color(0xFF140D21),
        meshBottomLeft = Color(0xFF3E101F),
        meshBottomRight = Color(0xFF2B0B17),
        meshBase = Color(0xFF060608),
        blurUniform = Color(0xFF151418),
        coverBg = Color(0xFF07070A),
        coverAccentA = Color(0xFFFF2A78),
        coverAccentB = Color(0xFF00E5FF),
        coverAccentC = Color(0xFF9C27B0)
    ),
    // 2. Portada luminosa cálida (amarillo/naranja arriba, terracota abajo)
    DemoCoverPalette(
        meshTopLeft = Color(0xFFC29B48),
        meshTopRight = Color(0xFF9C7B37),
        meshBottomLeft = Color(0xFF7B4A2D),
        meshBottomRight = Color(0xFF5D2D1E),
        meshBase = Color(0xFF8C6735),
        blurUniform = Color(0xFF7E664B),
        coverBg = Color(0xFFE7C56E),
        coverAccentA = Color(0xFFF6A623),
        coverAccentB = Color(0xFF8E2424),
        coverAccentC = Color(0xFFFFF1C1)
    ),
    // 3. Portada rojo/dorado intensa (rojo profundo arriba, humo cálido abajo)
    DemoCoverPalette(
        meshTopLeft = Color(0xFF572B27),
        meshTopRight = Color(0xFF8E1B3B),
        meshBottomLeft = Color(0xFF6B5349),
        meshBottomRight = Color(0xFF4F4745),
        meshBase = Color(0xFF4B282A),
        blurUniform = Color(0xFF4D3434),
        coverBg = Color(0xFF521822),
        coverAccentA = Color(0xFFD93848),
        coverAccentB = Color(0xFFD4A24C),
        coverAccentC = Color(0xFF241114)
    ),
    // 4. Portada azul noche / esmeralda fría
    DemoCoverPalette(
        meshTopLeft = Color(0xFF0D2842),
        meshTopRight = Color(0xFF144B5E),
        meshBottomLeft = Color(0xFF0B5D4A),
        meshBottomRight = Color(0xFF0F303B),
        meshBase = Color(0xFF091B29),
        blurUniform = Color(0xFF172D36),
        coverBg = Color(0xFF0D2033),
        coverAccentA = Color(0xFF2CE0B8),
        coverAccentB = Color(0xFF3FA9F5),
        coverAccentC = Color(0xFF081421)
    )
)

@Composable
fun MusicSettingsDialog(
    zoom: Float,
    onZoomChange: (Float) -> Unit,
    scrim: Float,
    onScrimChange: (Float) -> Unit,
    selectedStylePref: String,
    onStyleChange: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val selectedStyle = MusicBgStyle.fromPref(selectedStylePref)

    PaliDialogCard(
        title = paliString(R.string.dialog_music_title),
        onDismiss = onDismiss
    ) {
        Text(
            text = paliString(R.string.dialog_music_cover_zoom, (zoom * 100).toInt()),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
        Slider(
            value = zoom,
            onValueChange = onZoomChange,
            valueRange = 0.8f..2.0f
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = paliString(R.string.dialog_music_dimming, (scrim * 100).toInt()),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
        Slider(
            value = scrim,
            onValueChange = onScrimChange,
            valueRange = 0f..1.0f
        )

        Spacer(modifier = Modifier.height(10.dp))
        PaliHorizontalDivider()
        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = paliString(R.string.dialog_music_bg_style),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(10.dp))

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            MusicStyleOptionCard(
                style = MusicBgStyle.MESH,
                isSelected = selectedStyle == MusicBgStyle.MESH,
                zoom = zoom,
                scrim = scrim,
                onClick = { onStyleChange(MusicBgStyle.MESH.prefValue) }
            )

            MusicStyleOptionCard(
                style = MusicBgStyle.BLUR,
                isSelected = selectedStyle == MusicBgStyle.BLUR,
                zoom = zoom,
                scrim = scrim,
                onClick = { onStyleChange(MusicBgStyle.BLUR.prefValue) }
            )
        }
    }
}

@Composable
private fun MusicStyleOptionCard(
    style: MusicBgStyle,
    isSelected: Boolean,
    zoom: Float,
    scrim: Float,
    onClick: () -> Unit
) {
    val cardShape = RoundedCornerShape(18.dp)
    val bgColor by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.62f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        },
        animationSpec = tween(220),
        label = "musicCardBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        },
        animationSpec = tween(220),
        label = "musicCardBorder"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(bgColor)
            .border(
                width = if (isSelected) 1.8.dp else 1.dp,
                color = borderColor,
                shape = cardShape
            )
            .clickable(onClick = onClick)
            .padding(12.dp)
            .alpha(if (isSelected) 1f else 0.56f),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = paliString(style.titleRes),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = paliString(style.descriptionRes),
                style = MaterialTheme.typography.bodySmall,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                lineHeight = 16.sp
            )
        }

        Box(
            modifier = Modifier
                .width(68.dp)
                .height(108.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(14.dp)
                )
        ) {
            if (isSelected) {
                ActiveMusicStylePreview(
                    isMesh = style == MusicBgStyle.MESH,
                    zoom = zoom,
                    scrim = scrim,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                StaticMusicStylePreview(
                    isMesh = style == MusicBgStyle.MESH,
                    zoom = zoom,
                    scrim = scrim,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun ActiveMusicStylePreview(
    isMesh: Boolean,
    zoom: Float,
    scrim: Float,
    modifier: Modifier = Modifier
) {
    var paletteIndex by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1500L)
            paletteIndex = (paletteIndex + 1) % MusicDemoPalettes.size
        }
    }

    val target = MusicDemoPalettes[paletteIndex]
    val animSpec = tween<Color>(durationMillis = 480)
    val meshTL by animateColorAsState(target.meshTopLeft, animSpec, label = "mTL")
    val meshTR by animateColorAsState(target.meshTopRight, animSpec, label = "mTR")
    val meshBL by animateColorAsState(target.meshBottomLeft, animSpec, label = "mBL")
    val meshBR by animateColorAsState(target.meshBottomRight, animSpec, label = "mBR")
    val meshBase by animateColorAsState(target.meshBase, animSpec, label = "mBase")
    val blurUniform by animateColorAsState(target.blurUniform, animSpec, label = "mBlur")
    val coverBg by animateColorAsState(target.coverBg, animSpec, label = "cBg")
    val coverA by animateColorAsState(target.coverAccentA, animSpec, label = "cA")
    val coverB by animateColorAsState(target.coverAccentB, animSpec, label = "cB")
    val coverC by animateColorAsState(target.coverAccentC, animSpec, label = "cC")

    DrawMusicPreviewCanvas(
        isMesh = isMesh,
        palette = DemoCoverPalette(
            meshTopLeft = meshTL,
            meshTopRight = meshTR,
            meshBottomLeft = meshBL,
            meshBottomRight = meshBR,
            meshBase = meshBase,
            blurUniform = blurUniform,
            coverBg = coverBg,
            coverAccentA = coverA,
            coverAccentB = coverB,
            coverAccentC = coverC
        ),
        zoom = zoom,
        scrim = scrim,
        modifier = modifier
    )
}

@Composable
private fun StaticMusicStylePreview(
    isMesh: Boolean,
    zoom: Float,
    scrim: Float,
    modifier: Modifier = Modifier
) {
    DrawMusicPreviewCanvas(
        isMesh = isMesh,
        palette = MusicDemoPalettes[1],
        zoom = zoom,
        scrim = scrim,
        modifier = modifier
    )
}

@Composable
private fun DrawMusicPreviewCanvas(
    isMesh: Boolean,
    palette: DemoCoverPalette,
    zoom: Float,
    scrim: Float,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        // Capa 1: Fondo estático (Malla anclada a los bordes vs Desenfoque uniforme)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            if (isMesh) {
                drawRect(color = palette.meshBase)

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(palette.meshTopLeft.copy(alpha = 0.95f), Color.Transparent),
                        center = Offset(0f, 0f),
                        radius = w * 1.35f
                    ),
                    radius = w * 1.35f,
                    center = Offset(0f, 0f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(palette.meshTopRight.copy(alpha = 0.95f), Color.Transparent),
                        center = Offset(w, 0f),
                        radius = w * 1.35f
                    ),
                    radius = w * 1.35f,
                    center = Offset(w, 0f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(palette.meshBottomLeft.copy(alpha = 0.95f), Color.Transparent),
                        center = Offset(0f, h),
                        radius = w * 1.35f
                    ),
                    radius = w * 1.35f,
                    center = Offset(0f, h)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(palette.meshBottomRight.copy(alpha = 0.95f), Color.Transparent),
                        center = Offset(w, h),
                        radius = w * 1.35f
                    ),
                    radius = w * 1.35f,
                    center = Offset(w, h)
                )
            } else {
                // Desenfoque clásico uniforme sin contraste de bordes
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            palette.blurUniform.copy(alpha = 0.92f),
                            palette.blurUniform,
                            palette.blurUniform.copy(alpha = 0.94f)
                        )
                    )
                )
            }
        }

        // Capa 2: Portada de esquina a esquina (ancho 100%) con fade suave arriba y abajo
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            val w = size.width
            val h = size.height
            val normalizedZoom = ((zoom - 0.8f) / 1.2f).coerceIn(0f, 1f)
            val coverHeight = (w * (0.86f + normalizedZoom * 0.42f)).coerceAtMost(h * 0.86f)
            val coverTop = (h - coverHeight) * 0.48f
            val coverBottom = coverTop + coverHeight

            clipRect(left = 0f, top = coverTop, right = w, bottom = coverBottom) {
                // Base de la portada edge-to-edge
                drawRect(
                    color = palette.coverBg,
                    topLeft = Offset(0f, coverTop),
                    size = androidx.compose.ui.geometry.Size(w, coverHeight)
                )

                // Arte estilizado dentro de la portada (reacciona al zoom)
                val artScale = 0.88f + normalizedZoom * 0.34f
                val cx = w * 0.5f
                val cy = coverTop + coverHeight * 0.5f
                drawCircle(
                    color = palette.coverAccentA.copy(alpha = 0.85f),
                    radius = w * 0.34f * artScale,
                    center = Offset(cx - w * 0.14f, cy - coverHeight * 0.08f)
                )
                drawCircle(
                    color = palette.coverAccentB.copy(alpha = 0.82f),
                    radius = w * 0.28f * artScale,
                    center = Offset(cx + w * 0.18f, cy + coverHeight * 0.12f)
                )
                drawCircle(
                    color = palette.coverAccentC.copy(alpha = 0.65f),
                    radius = w * 0.16f * artScale,
                    center = Offset(cx, cy)
                )
            }

            // Máscara vertical: funde suavemente el borde superior e inferior de la portada
            val topFrac = (coverTop / h).coerceIn(0f, 0.45f)
            val fadeSpan = ((coverHeight * 0.28f) / h).coerceIn(0.06f, 0.22f)
            val bottomFrac = (coverBottom / h).coerceIn(0.55f, 1f)

            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        topFrac to Color.Transparent,
                        (topFrac + fadeSpan).coerceAtMost(0.49f) to Color.Black,
                        (bottomFrac - fadeSpan).coerceAtLeast(0.51f) to Color.Black,
                        bottomFrac to Color.Transparent,
                        1.0f to Color.Transparent
                    )
                ),
                blendMode = BlendMode.DstIn
            )
        }

        // Capa 3: Scrim en vivo + mini silueta de reloj y reproductor
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            if (scrim > 0.01f) {
                drawRect(color = Color.Black.copy(alpha = (scrim * 0.72f).coerceIn(0f, 0.80f)))
            }

            // Reloj sutil en el centro
            drawRoundRect(
                color = Color.White.copy(alpha = 0.78f),
                topLeft = Offset(w * 0.22f, h * 0.44f),
                size = androidx.compose.ui.geometry.Size(w * 0.56f, h * 0.10f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f)
            )
            // Mini pastilla del reproductor abajo
            drawRoundRect(
                color = Color.Black.copy(alpha = 0.55f),
                topLeft = Offset(w * 0.16f, h * 0.70f),
                size = androidx.compose.ui.geometry.Size(w * 0.68f, h * 0.085f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f, 12f)
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 5. Ajustes de Animación de Carga
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun ChargingSettingsDialog(
    chargingStyle: String,
    onChargingStyleChange: (String) -> Unit,
    heightCoverage: Float,
    onHeightChange: (Float) -> Unit,
    particleDensity: Float,
    onParticleDensityChange: (Float) -> Unit,
    pulseHeight: Float,
    onPulseHeightChange: (Float) -> Unit,
    portEdge: Int,
    onPortEdgeChange: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val isLiquidPulse = chargingStyle == "liquid_pulse"
    val edgeOptions = listOf(
        0 to paliString(R.string.port_bottom),
        1 to paliString(R.string.port_right),
        2 to paliString(R.string.port_top),
        3 to paliString(R.string.port_left)
    )

    PaliDialogCard(
        title = paliString(R.string.dialog_charging_title),
        onDismiss = onDismiss
    ) {
        Text(
            text = paliString(R.string.dialog_charging_style),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(8.dp))

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChargingStyleOptionCard(
                title = paliString(R.string.charging_style_particles_title),
                description = paliString(R.string.charging_style_particles_desc),
                selected = !isLiquidPulse,
                onClick = { onChargingStyleChange("particles") }
            )
            ChargingStyleOptionCard(
                title = paliString(R.string.charging_style_liquid_title),
                description = paliString(R.string.charging_style_liquid_desc),
                selected = isLiquidPulse,
                onClick = { onChargingStyleChange("liquid_pulse") }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Dynamic parameter panel exclusive to the active style
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            AnimatedContent(
                targetState = isLiquidPulse,
                transitionSpec = {
                    fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                },
                label = "chargingStyleParams"
            ) { liquidMode ->
                if (liquidMode) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = paliString(R.string.dialog_charging_wave_height, (pulseHeight * 100).toInt()),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = paliString(R.string.dialog_charging_wave_height_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 16.sp
                        )
                        Slider(
                            value = pulseHeight.coerceIn(0.15f, 0.50f),
                            onValueChange = onPulseHeightChange,
                            valueRange = 0.15f..0.50f
                        )
                    }
                } else {
                    val coverageLabel = if (heightCoverage >= 0.99f) {
                        paliString(R.string.dialog_charging_edge_full)
                    } else {
                        paliString(R.string.dialog_charging_edge_percent, (heightCoverage * 100).toInt())
                    }

                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = coverageLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Slider(
                            value = heightCoverage.coerceIn(0.08f, 1.00f),
                            onValueChange = { rawValue ->
                                val snapped = if (rawValue >= 0.985f) 1.0f else rawValue
                                onHeightChange(snapped)
                            },
                            valueRange = 0.08f..1.00f
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = paliString(R.string.dialog_particle_density, (particleDensity * 100).toInt()),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Slider(
                            value = particleDensity.coerceIn(0.25f, 1.00f),
                            onValueChange = onParticleDensityChange,
                            valueRange = 0.25f..1.00f
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        PaliHorizontalDivider()
        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = paliString(R.string.dialog_charging_port_side),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = paliString(R.string.dialog_charging_port_side_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 16.sp
        )
        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            edgeOptions.take(2).forEach { (edgeId, label) ->
                PortEdgeOptionButton(
                    label = label,
                    selected = portEdge == edgeId,
                    onClick = { onPortEdgeChange(edgeId) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            edgeOptions.drop(2).forEach { (edgeId, label) ->
                PortEdgeOptionButton(
                    label = label,
                    selected = portEdge == edgeId,
                    onClick = { onPortEdgeChange(edgeId) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ChargingStyleOptionCard(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    val bgColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        },
        animationSpec = tween(200),
        label = "chargingStyleBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        },
        animationSpec = tween(200),
        label = "chargingStyleBorder"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgColor)
            .border(
                width = if (selected) 1.6.dp else 1.dp,
                color = borderColor,
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                lineHeight = 16.sp
            )
        }

        RadioButton(
            selected = selected,
            onClick = null
        )
    }
}

@Composable
private fun PortEdgeOptionButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(shape)
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            )
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outlineVariant,
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurface
        )
    }
}
// ─────────────────────────────────────────────────────────────────────────────
// 6. Fondos por Horario (Mantiene tu disposición actual pulida con Material You)
// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleConfigDialog(
    slotCount: Int,
    slots: List<WallpaperScheduleSlot>,
    thumbVersion: Int,
    mainHomeUri: String?,
    mainLockUri: String?,
    isTabletMode: Boolean,
    isLandscapeNow: Boolean,
    onSlotCountChange: (Int) -> Unit,
    onPickImage: (slotIndex: Int, isLock: Boolean) -> Unit,
    onTimeChanged: (slotIndex: Int, hour: Int, minute: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val is24Hour = remember { DateFormat.is24HourFormat(context) }
    var countMenuExpanded by remember { mutableStateOf(false) }
    var editingTimeSlotIndex by remember { mutableStateOf<Int?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 560.dp)
                .heightIn(max = 640.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(28.dp)
                )
                .padding(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = paliString(R.string.dialog_schedule_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )

                Box {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                            .clickable { countMenuExpanded = true }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "$slotCount ▾",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    DropdownMenu(
                        expanded = countMenuExpanded,
                        onDismissRequest = { countMenuExpanded = false }
                    ) {
                        (WallpaperScheduleManager.MIN_SLOTS..WallpaperScheduleManager.MAX_SLOTS).forEach { count ->
                            DropdownMenuItem(
                                text = { Text(paliString(R.string.dialog_schedule_count, count)) },
                                onClick = {
                                    countMenuExpanded = false
                                    onSlotCountChange(count)
                                }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                slots.take(slotCount).forEach { slot ->
                    val displayHomePath = if (isTabletMode && isLandscapeNow) {
                        slot.homeLandscapePath ?: slot.homePortraitPath
                    } else {
                        slot.homePortraitPath ?: slot.homeLandscapePath
                    }
                    val displayLockPath = if (isTabletMode && isLandscapeNow) {
                        slot.lockLandscapePath ?: slot.lockPortraitPath
                    } else {
                        slot.lockPortraitPath ?: slot.lockLandscapePath
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        ScheduleImageSlotCard(
                            label = paliString(R.string.common_home),
                            path = displayHomePath,
                            thumbVersion = thumbVersion,
                            hasDualCrops = isTabletMode && slot.homePortraitPath != null && slot.homeLandscapePath != null,
                            useMainFallback = slot.index == 0,
                            mainFallbackUri = mainHomeUri,
                            mainFallbackResId = if (isTabletMode && isLandscapeNow) {
                                R.drawable.fondo_inicio_land
                            } else {
                                R.drawable.fondo_inicio
                            },
                            onClick = { onPickImage(slot.index, false) }
                        )

                        ScheduleImageSlotCard(
                            label = paliString(R.string.common_lock),
                            path = displayLockPath,
                            thumbVersion = thumbVersion,
                            hasDualCrops = isTabletMode && slot.lockPortraitPath != null && slot.lockLandscapePath != null,
                            useMainFallback = slot.index == 0,
                            mainFallbackUri = mainLockUri,
                            mainFallbackResId = if (isTabletMode && isLandscapeNow) {
                                R.drawable.fondo_prueba_land
                            } else {
                                R.drawable.fondo_prueba
                            },
                            onClick = { onPickImage(slot.index, true) }
                        )

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.width(88.dp)
                        ) {
                            Text(
                                text = paliString(R.string.dialog_schedule_time),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                                    .clickable { editingTimeSlotIndex = slot.index }
                                    .padding(vertical = 10.dp, horizontal = 6.dp)
                            ) {
                                Text(
                                    text = formatScheduleTime(slot.hour, slot.minute, is24Hour),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(paliString(R.string.common_done), fontWeight = FontWeight.SemiBold)
            }
        }
    }

    val slotIdx = editingTimeSlotIndex
    if (slotIdx != null) {
        val currentSlot = slots.getOrNull(slotIdx)
        if (currentSlot != null) {
            val timePickerState = rememberTimePickerState(
                initialHour = currentSlot.hour,
                initialMinute = currentSlot.minute,
                is24Hour = is24Hour
            )
            AlertDialog(
                onDismissRequest = { editingTimeSlotIndex = null },
                title = { Text(paliString(R.string.dialog_schedule_pick_time, slotIdx + 1)) },
                text = { TimePicker(state = timePickerState) },
                confirmButton = {
                    Button(
                        onClick = {
                            onTimeChanged(slotIdx, timePickerState.hour, timePickerState.minute)
                            editingTimeSlotIndex = null
                        }
                    ) {
                        Text(paliString(R.string.common_accept))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { editingTimeSlotIndex = null }) {
                        Text(paliString(R.string.common_cancel))
                    }
                }
            )
        }
    }
}

@Composable
private fun ScheduleImageSlotCard(
    label: String,
    path: String?,
    thumbVersion: Int,
    hasDualCrops: Boolean = false,
    useMainFallback: Boolean = false,
    mainFallbackUri: String? = null,
    mainFallbackResId: Int? = null,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val showingMainDefault = path == null && useMainFallback && mainFallbackResId != null

    val thumbBitmap = remember(path, thumbVersion, useMainFallback, mainFallbackUri) {
        when {
            path != null -> WallpaperScheduleManager.loadThumbnail(path)
            showingMainDefault ->
                WallpaperScheduleManager.loadThumbnailFromUriOrRes(context, mainFallbackUri, mainFallbackResId)
            else -> null
        }
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .width(76.dp)
                .height(126.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(
                    width = 1.5.dp,
                    color = if (thumbBitmap != null) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outline,
                    shape = RoundedCornerShape(16.dp)
                )
                .clickable(onClick = onClick)
        ) {
            if (thumbBitmap != null) {
                Image(
                    bitmap = thumbBitmap.asImageBitmap(),
                    contentDescription = label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                val badgeText = when {
                    showingMainDefault -> paliString(R.string.dialog_schedule_current)
                    hasDualCrops -> paliString(R.string.common_lp_badge)
                    else -> null
                }
                if (badgeText != null) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color(0x99000000))
                            .padding(vertical = 2.dp),
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                Text(
                    text = "+",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

private fun formatScheduleTime(hour: Int, minute: Int, is24Hour: Boolean): String {
    return if (is24Hour) {
        String.format(Locale.getDefault(), "%02d:%02d", hour, minute)
    } else {
        val amPm = if (hour < 12) "AM" else "PM"
        val h12 = when {
            hour == 0 -> 12
            hour > 12 -> hour - 12
            else -> hour
        }
        String.format(Locale.getDefault(), "%d:%02d %s", h12, minute, amPm)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 7. Selector de Tema, Aviso de Plegable Cerrado y Easter Egg
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun ThemePickerDialog(
    currentMode: AppThemeMode,
    onSelect: (AppThemeMode) -> Unit,
    onDismiss: () -> Unit
) {
    val res = LocalPaliResources.current
    val options = remember(res) {
        AppThemeMode.entries.map { mode ->
            SelectableOption(
                prefValue = mode.prefValue,
                title = res.getString(mode.labelRes),
                description = res.getString(mode.descriptionRes)
            )
        }
    }

    OptionPickerDialog(
        title = paliString(R.string.theme_dialog_title),
        options = options,
        selectedPrefValue = currentMode.prefValue,
        onSelect = { prefValue -> onSelect(AppThemeMode.fromPref(prefValue)) },
        onDismiss = onDismiss
    )
}

@Composable
fun LanguagePickerDialog(
    currentMode: AppLanguageMode,
    onSelect: (AppLanguageMode) -> Unit,
    onDismiss: () -> Unit
) {
    val res = LocalPaliResources.current
    val options = remember(res) {
        AppLanguageMode.entries.map { mode ->
            SelectableOption(
                prefValue = mode.prefValue,
                title = res.getString(mode.labelRes),
                description = res.getString(mode.descriptionRes)
            )
        }
    }

    OptionPickerDialog(
        title = paliString(R.string.language_dialog_title),
        options = options,
        selectedPrefValue = currentMode.prefValue,
        onSelect = { prefValue -> onSelect(AppLanguageMode.fromPref(prefValue)) },
        onDismiss = onDismiss
    )
}

@Composable
fun UnfoldPromptDialog(
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = paliString(R.string.dialog_unfold_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(paliString(R.string.dialog_unfold_message))
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(paliString(R.string.common_got_it))
            }
        }
    )
}

@Composable
fun EasterEggDialog(
    onDismiss: () -> Unit
) {
    PaliDialogCard(
        title = PALIWALLS_VERSION_LABEL,
        confirmText = paliString(R.string.easter_egg_confirm),
        onDismiss = onDismiss
    ) {
        Text(
            text = paliString(R.string.easter_egg_message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            lineHeight = 22.sp
        )
    }
}

