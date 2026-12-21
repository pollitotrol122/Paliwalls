package com.example.smarttransitions

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun LockScreenEditor(
    config: PaliwallsConfig,
    portUri: Uri?,
    landUri: Uri?,
    imageVersion: Int,
    activeScheduleLabel: String?,
    formFactor: DeviceFormFactor,
    isFolded: Boolean,
    isLandscape: Boolean,
    canRecrop: Boolean,
    onBack: () -> Unit,
    onChangeWallpaper: () -> Unit,
    onRecropWallpaper: () -> Unit,
    onOpenWakePicker: () -> Unit,
    onOpenWakeSettings: () -> Unit,
    onLockDimLevelChange: (Float) -> Unit,
    onLockDimInLightModeChange: (Boolean) -> Unit,
    onToggleMusicBackground: (Boolean) -> Unit,
    onOpenMusicSettings: () -> Unit
) {
    val res = LocalPaliResources.current
    val wakeLabel = remember(config.wakeType, res) {
        PaliwallsOptions.displayTitleFor(res, PaliwallsOptions.wakeSpecsFor(true), config.wakeType)
    }

    WallpaperEditorScaffold(
        title = paliString(R.string.editor_lock_title),
        portUri = portUri,
        landUri = landUri,
        portFallbackResId = R.drawable.fondo_prueba,
        landFallbackResId = R.drawable.fondo_prueba_land,
        imageVersion = imageVersion,
        activeScheduleLabel = activeScheduleLabel,
        dimAlpha = config.lockDimLevel,
        formFactor = formFactor,
        isFolded = isFolded,
        isLandscape = isLandscape,
        canRecrop = canRecrop,
        onBack = onBack,
        onChangeWallpaper = onChangeWallpaper,
        onRecropWallpaper = onRecropWallpaper
    ) {
        PaliSectionCard {
            SelectorWithTuneRow(
                title = paliString(R.string.editor_wake_title),
                description = paliString(R.string.editor_wake_desc),
                selectedLabel = wakeLabel,
                onSelectClick = onOpenWakePicker,
                onTuneClick = onOpenWakeSettings
            )
        }

        PaliSectionCard {
            DimmingControlSection(
                dimLevel = config.lockDimLevel,
                onDimLevelChange = onLockDimLevelChange,
                keepInLightMode = config.lockDimInLightMode,
                onKeepInLightModeChange = onLockDimInLightModeChange
            )
        }

        PaliSectionCard(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
        ) {
            SplitSwitchRow(
                title = paliString(R.string.editor_music_title),
                description = paliString(R.string.editor_music_desc),
                checked = config.musicBackgroundEnabled,
                onCheckedChange = onToggleMusicBackground,
                onContentClick = onOpenMusicSettings
            )
        }
    }
}

@Composable
fun HomeScreenEditor(
    config: PaliwallsConfig,
    portUri: Uri?,
    landUri: Uri?,
    imageVersion: Int,
    activeScheduleLabel: String?,
    resolvedAutoWeather: String,
    formFactor: DeviceFormFactor,
    isFolded: Boolean,
    isLandscape: Boolean,
    canRecrop: Boolean,
    onBack: () -> Unit,
    onChangeWallpaper: () -> Unit,
    onRecropWallpaper: () -> Unit,
    onOpenTransitionPicker: () -> Unit,
    onOpenTransitionSettings: () -> Unit,
    onOpenWeatherPicker: () -> Unit,
    onOpenWeatherSettings: () -> Unit,
    onHomeDimLevelChange: (Float) -> Unit,
    onHomeDimInLightModeChange: (Boolean) -> Unit,
    onParallaxEnabledChange: (Boolean) -> Unit,
    onParallaxPageCountChange: (Int) -> Unit,
    onParallaxHomePageChange: (Int) -> Unit
) {
    val res = LocalPaliResources.current
    val transitionLabel = remember(config.transitionType, res) {
        PaliwallsOptions.displayTitleFor(res, PaliwallsOptions.transitionSpecsFor(true), config.transitionType)
    }

    val weatherLabel = remember(config.weatherType, resolvedAutoWeather, res) {
        if (config.weatherType == "Automático" &&
            resolvedAutoWeather.isNotBlank() &&
            resolvedAutoWeather != "Pendiente"
        ) {
            val localizedWeather = PaliwallsOptions.weatherDisplayTitle(res, resolvedAutoWeather)
            res.getString(R.string.weather_auto_summary, localizedWeather)
        } else {
            PaliwallsOptions.displayTitleFor(res, PaliwallsOptions.weatherSpecs, config.weatherType)
        }
    }

    WallpaperEditorScaffold(
        title = paliString(R.string.editor_home_title),
        portUri = portUri,
        landUri = landUri,
        portFallbackResId = R.drawable.fondo_inicio,
        landFallbackResId = R.drawable.fondo_inicio_land,
        imageVersion = imageVersion,
        activeScheduleLabel = activeScheduleLabel,
        dimAlpha = config.homeDimLevel,
        formFactor = formFactor,
        isFolded = isFolded,
        isLandscape = isLandscape,
        canRecrop = canRecrop,
        onBack = onBack,
        onChangeWallpaper = onChangeWallpaper,
        onRecropWallpaper = onRecropWallpaper
    ) {
        PaliSectionCard {
            SelectorWithTuneRow(
                title = paliString(R.string.editor_transition_title),
                description = paliString(R.string.editor_transition_desc),
                selectedLabel = transitionLabel,
                onSelectClick = onOpenTransitionPicker,
                onTuneClick = onOpenTransitionSettings
            )

            PaliHorizontalDivider(modifier = Modifier.padding(vertical = 14.dp))

            SelectorWithTuneRow(
                title = paliString(R.string.editor_weather_title),
                description = paliString(R.string.editor_weather_desc),
                selectedLabel = weatherLabel,
                onSelectClick = onOpenWeatherPicker,
                onTuneClick = onOpenWeatherSettings
            )
        }

        PaliSectionCard {
            DimmingControlSection(
                dimLevel = config.homeDimLevel,
                onDimLevelChange = onHomeDimLevelChange,
                keepInLightMode = config.homeDimInLightMode,
                onKeepInLightModeChange = onHomeDimInLightModeChange
            )
        }

        PaliSectionCard {
            SimpleSwitchRow(
                title = paliString(R.string.editor_parallax_title),
                description = paliString(R.string.editor_parallax_desc),
                checked = config.parallaxEnabled,
                onCheckedChange = onParallaxEnabledChange
            )

            AnimatedVisibility(
                visible = config.parallaxEnabled,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    PaliHorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                    ParallaxStepperRow(
                        label = paliString(R.string.editor_home_pages),
                        value = config.parallaxPageCount,
                        minValue = 1,
                        maxValue = 7,
                        onValueChange = { newCount ->
                            onParallaxPageCountChange(newCount)
                            if (config.parallaxHomePage > newCount) {
                                onParallaxHomePageChange(newCount)
                            }
                        }
                    )

                    AnimatedVisibility(
                        visible = config.parallaxPageCount > 1,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            ParallaxStepperRow(
                                label = paliString(R.string.editor_main_page),
                                value = config.parallaxHomePage,
                                minValue = 1,
                                maxValue = config.parallaxPageCount,
                                onValueChange = onParallaxHomePageChange
                            )
                        }
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Estructura adaptativa compartida (Tablet H / Plegable abierto / Teléfono)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun WallpaperEditorScaffold(
    title: String,
    portUri: Uri?,
    landUri: Uri?,
    portFallbackResId: Int,
    landFallbackResId: Int,
    imageVersion: Int,
    activeScheduleLabel: String?,
    dimAlpha: Float,
    formFactor: DeviceFormFactor,
    isFolded: Boolean,
    isLandscape: Boolean,
    canRecrop: Boolean,
    onBack: () -> Unit,
    onChangeWallpaper: () -> Unit,
    onRecropWallpaper: () -> Unit,
    controlsContent: @Composable ColumnScope.() -> Unit
) {
    val isTablet = formFactor == DeviceFormFactor.TABLET
    val isFoldable = formFactor == DeviceFormFactor.FOLDABLE
    val isTabletLandscape = isTablet && isLandscape
    val isFoldableOpen = isFoldable && !isFolded

    when {
        // 1. TABLET EN HORIZONTAL
        isTabletLandscape -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .padding(horizontal = 28.dp)
            ) {
                StaticEditorTopBar(title = title, onBack = onBack)

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 8.dp, bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1.05f)
                            .fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        if (activeScheduleLabel != null) {
                            ActiveSchedulePill(label = activeScheduleLabel)
                            Spacer(modifier = Modifier.height(12.dp))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Column(
                                modifier = Modifier.weight(1.75f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                WallpaperPreviewCard(
                                    selectedUri = landUri ?: portUri,
                                    fallbackResId = landFallbackResId,
                                    imageVersion = imageVersion,
                                    dimAlpha = dimAlpha,
                                    cornerRadius = 18.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(210.dp)
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = paliString(R.string.common_landscape),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Column(
                                modifier = Modifier.weight(0.95f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                WallpaperPreviewCard(
                                    selectedUri = portUri,
                                    fallbackResId = portFallbackResId,
                                    imageVersion = imageVersion,
                                    dimAlpha = dimAlpha,
                                    cornerRadius = 18.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(210.dp)
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = paliString(R.string.common_portrait),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        ChangeAndRecropRow(
                            canRecrop = canRecrop,
                            onChangeWallpaper = onChangeWallpaper,
                            onRecropWallpaper = onRecropWallpaper
                        )
                    }

                    RightScrollablePane(
                        modifier = Modifier
                            .weight(0.95f)
                            .fillMaxHeight(),
                        content = controlsContent
                    )
                }
            }
        }

        // 2. PLEGABLE ABIERTO
        isFoldableOpen -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .padding(horizontal = 24.dp)
            ) {
                StaticEditorTopBar(title = title, onBack = onBack)

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 8.dp, bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(32.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.95f)
                            .fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        if (activeScheduleLabel != null) {
                            ActiveSchedulePill(label = activeScheduleLabel)
                            Spacer(modifier = Modifier.height(10.dp))
                        }

                        WallpaperPreviewCard(
                            selectedUri = portUri,
                            fallbackResId = portFallbackResId,
                            imageVersion = imageVersion,
                            dimAlpha = dimAlpha,
                            cornerRadius = 22.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 280.dp)
                                .aspectRatio(1.02f)
                        )

                        Spacer(modifier = Modifier.height(18.dp))

                        Button(
                            onClick = onChangeWallpaper,
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 260.dp)
                                .height(48.dp),
                            shape = RoundedCornerShape(24.dp)
                        ) {
                            Text(
                                text = paliString(R.string.editor_change_wallpaper),
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        FilledTonalButton(
                            onClick = onRecropWallpaper,
                            enabled = canRecrop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 260.dp)
                                .height(46.dp),
                            shape = RoundedCornerShape(24.dp)
                        ) {
                            PaliCropIcon(
                                modifier = Modifier.size(18.dp),
                                tint = LocalContentColor.current
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = paliString(R.string.editor_adjust),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    RightScrollablePane(
                        modifier = Modifier
                            .weight(1.05f)
                            .fillMaxHeight(),
                        content = controlsContent
                    )
                }
            }
        }

        // 3. TELÉFONO / TABLET VERTICAL / PLEGABLE CERRADO
        else -> {
            val scrollState = rememberScrollState()
            val thresholdPx = with(LocalDensity.current) { 36.dp.toPx() }
            val showBackPill by remember {
                derivedStateOf { scrollState.value > thresholdPx }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 560.dp)
                            .verticalScroll(scrollState)
                            .padding(horizontal = 20.dp)
                            .padding(bottom = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        PaliScrollableTitleSlot(title = title)

                        if (activeScheduleLabel != null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            ActiveSchedulePill(label = activeScheduleLabel)
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        WallpaperPreviewCard(
                            selectedUri = portUri,
                            fallbackResId = portFallbackResId,
                            imageVersion = imageVersion,
                            dimAlpha = dimAlpha,
                            showDualCropBadge = isTablet && landUri != null && portUri != null,
                            cornerRadius = 22.dp,
                            modifier = Modifier
                                .width(176.dp)
                                .aspectRatio(9f / 16f)
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        ChangeAndRecropRow(
                            canRecrop = canRecrop,
                            onChangeWallpaper = onChangeWallpaper,
                            onRecropWallpaper = onRecropWallpaper
                        )

                        Spacer(modifier = Modifier.height(20.dp))

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            content = controlsContent
                        )
                    }
                }

                PaliTopFadeAndBackOverlay(
                    showBackPill = showBackPill,
                    onBack = onBack,
                    modifier = Modifier.align(Alignment.TopStart)
                )
            }
        }
    }
}

@Composable
private fun ActiveSchedulePill(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

@Composable
private fun StaticEditorTopBar(
    title: String,
    onBack: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            PaliBackIcon(
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}

@Composable
private fun RightScrollablePane(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val bgColor = MaterialTheme.colorScheme.background
    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(top = 8.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(bgColor, Color.Transparent)
                    )
                )
        )
    }
}

@Composable
private fun ChangeAndRecropRow(
    canRecrop: Boolean,
    onChangeWallpaper: () -> Unit,
    onRecropWallpaper: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Button(
            onClick = onChangeWallpaper,
            shape = RoundedCornerShape(24.dp),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
        ) {
            Text(
                text = paliString(R.string.editor_change_wallpaper),
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .alpha(if (canRecrop) 1f else 0.42f)
                .background(MaterialTheme.colorScheme.secondaryContainer)
                .clickable(enabled = canRecrop, onClick = onRecropWallpaper),
            contentAlignment = Alignment.Center
        ) {
            PaliCropIcon(
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

@Composable
private fun ParallaxStepperRow(
    label: String,
    value: Int,
    minValue: Int,
    maxValue: Int,
    onValueChange: (Int) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            StepperCircleButton(
                symbol = "−",
                enabled = value > minValue,
                onClick = { onValueChange((value - 1).coerceAtLeast(minValue)) }
            )

            Text(
                text = value.toString(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(34.dp)
            )

            StepperCircleButton(
                symbol = "+",
                enabled = value < maxValue,
                onClick = { onValueChange((value + 1).coerceAtMost(maxValue)) }
            )
        }
    }
}

@Composable
private fun StepperCircleButton(
    symbol: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .alpha(if (enabled) 1f else 0.38f)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = symbol,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSecondaryContainer
        )
    }
}

