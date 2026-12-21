package com.example.smarttransitions

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import androidx.compose.foundation.interaction.MutableInteractionSource

@Composable
fun HomeHubScreen(
    config: PaliwallsConfig,
    formFactor: DeviceFormFactor,
    isFolded: Boolean,
    isLandscape: Boolean,
    scheduleSlotCount: Int,
    scheduleSlots: List<WallpaperScheduleSlot>,
    scheduleThumbVersion: Int,
    currentMinutesOfDay: Int,
    hasUnsavedChanges: Boolean,
    isLiveWallpaperActive: Boolean,
    onOpenLockEditor: () -> Unit,
    onOpenHomeEditor: () -> Unit,
    onTitleTap: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleSchedule: (Boolean) -> Unit,
    onOpenScheduleDialog: () -> Unit,
    onToggleCharging: (Boolean) -> Unit,
    onOpenChargingDialog: () -> Unit,
    onSaveChanges: () -> Unit,
    onSetLiveWallpaper: () -> Unit
) {
    val activeSlot = remember(
        config.scheduleEnabled,
        scheduleSlots,
        scheduleSlotCount,
        currentMinutesOfDay
    ) {
        if (config.scheduleEnabled) {
            resolveActiveScheduleSlot(scheduleSlots, scheduleSlotCount, currentMinutesOfDay)
        } else {
            null
        }
    }

    val mainLockPortUri = remember(config.lockUriStr) { config.lockUriStr?.let { Uri.parse(it) } }
    val mainHomePortUri = remember(config.homeUriStr) { config.homeUriStr?.let { Uri.parse(it) } }
    val mainLockLandUri = remember(config.lockLandUriStr) { config.lockLandUriStr?.let { Uri.parse(it) } }
    val mainHomeLandUri = remember(config.homeLandUriStr) { config.homeLandUriStr?.let { Uri.parse(it) } }

    val lockPortUri = remember(activeSlot, mainLockPortUri, scheduleThumbVersion) {
        activeSlot?.lockPortraitPath
            ?.let { File(it) }
            ?.takeIf { it.exists() }
            ?.let { Uri.fromFile(it) }
            ?: mainLockPortUri
    }
    val lockLandUri = remember(activeSlot, mainLockLandUri, mainLockPortUri, scheduleThumbVersion) {
        val slotLand = activeSlot?.lockLandscapePath?.let { File(it) }?.takeIf { it.exists() }
        val slotPort = activeSlot?.lockPortraitPath?.let { File(it) }?.takeIf { it.exists() }
        when {
            slotLand != null -> Uri.fromFile(slotLand)
            slotPort != null -> Uri.fromFile(slotPort)
            else -> mainLockLandUri
        }
    }

    val homePortUri = remember(activeSlot, mainHomePortUri, scheduleThumbVersion) {
        activeSlot?.homePortraitPath
            ?.let { File(it) }
            ?.takeIf { it.exists() }
            ?.let { Uri.fromFile(it) }
            ?: mainHomePortUri
    }
    val homeLandUri = remember(activeSlot, mainHomeLandUri, mainHomePortUri, scheduleThumbVersion) {
        val slotLand = activeSlot?.homeLandscapePath?.let { File(it) }?.takeIf { it.exists() }
        val slotPort = activeSlot?.homePortraitPath?.let { File(it) }?.takeIf { it.exists() }
        when {
            slotLand != null -> Uri.fromFile(slotLand)
            slotPort != null -> Uri.fromFile(slotPort)
            else -> mainHomeLandUri
        }
    }

    val isTablet = formFactor == DeviceFormFactor.TABLET
    val isFoldable = formFactor == DeviceFormFactor.FOLDABLE
    val isTabletLandscape = isTablet && isLandscape
    val isFoldableOpen = isFoldable && !isFolded

    val modeBadge = when (formFactor) {
        DeviceFormFactor.TABLET -> paliString(R.string.badge_tablet_lp)
        DeviceFormFactor.FOLDABLE -> if (isFolded) {
            paliString(R.string.badge_foldable_cover)
        } else {
            paliString(R.string.badge_foldable_inner)
        }
        DeviceFormFactor.PHONE -> null
    }

    val scheduleDescription = when {
        config.scheduleEnabled && activeSlot != null ->
            paliString(R.string.hub_schedule_active_slot, activeSlot.index + 1, scheduleSlotCount)
        config.scheduleEnabled ->
            paliString(R.string.hub_schedule_active_count, scheduleSlotCount)
        else ->
            paliString(R.string.hub_schedule_inactive_desc)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = if (isTabletLandscape) 28.dp else 20.dp)
    ) {
        // Encabezado superior: PALIWALLS (tocable 7 veces para el Easter Egg) + etiqueta de modo + ⚙️
        HomeHubHeader(
            modeBadge = modeBadge,
            onTitleTap = onTitleTap,
            onOpenSettings = onOpenSettings
        )

        Spacer(modifier = Modifier.height(10.dp))

        when {
            // 1. TABLET EN HORIZONTAL (2 columnas con H + V visibles en tarjetas agrupadas)
            isTabletLandscape -> {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1.18f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = paliString(R.string.hub_current_wallpapers),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        TabletGroupedWallpaperCard(
                            title = paliString(R.string.common_lock),
                            landUri = lockLandUri ?: lockPortUri,
                            portUri = lockPortUri,
                            landFallbackResId = R.drawable.fondo_prueba_land,
                            portFallbackResId = R.drawable.fondo_prueba,
                            imageVersion = scheduleThumbVersion,
                            onClick = onOpenLockEditor
                        )

                        TabletGroupedWallpaperCard(
                            title = paliString(R.string.common_home),
                            landUri = homeLandUri ?: homePortUri,
                            portUri = homePortUri,
                            landFallbackResId = R.drawable.fondo_inicio_land,
                            portFallbackResId = R.drawable.fondo_inicio,
                            imageVersion = scheduleThumbVersion,
                            onClick = onOpenHomeEditor
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(0.92f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Spacer(modifier = Modifier.height(30.dp))
                            HubQuickControlsCard(
                                scheduleEnabled = config.scheduleEnabled,
                                scheduleDescription = scheduleDescription,
                                onToggleSchedule = onToggleSchedule,
                                onOpenScheduleDialog = onOpenScheduleDialog,
                                chargingEnabled = config.chargingEnabled,
                                onToggleCharging = onToggleCharging,
                                onOpenChargingDialog = onOpenChargingDialog
                            )
                        }

                        Column(modifier = Modifier.padding(top = 20.dp)) {
                            HubActionButtons(
                                hasUnsavedChanges = hasUnsavedChanges,
                                isLiveWallpaperActive = isLiveWallpaperActive,
                                onSaveChanges = onSaveChanges,
                                onSetLiveWallpaper = onSetLiveWallpaper
                            )
                        }
                    }
                }
            }

            // 2. PLEGABLE ABIERTO (2 columnas: Bloqueo e Inicio cuadrados 100% visibles sin scroll)
            isFoldableOpen -> {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(32.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = paliString(R.string.hub_current_wallpapers),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        FoldableSquarePreviewBlock(
                            title = paliString(R.string.common_lock),
                            uri = lockPortUri,
                            fallbackResId = R.drawable.fondo_prueba,
                            imageVersion = scheduleThumbVersion,
                            onClick = onOpenLockEditor,
                            modifier = Modifier.weight(1f)
                        )

                        FoldableSquarePreviewBlock(
                            title = paliString(R.string.common_home),
                            uri = homePortUri,
                            fallbackResId = R.drawable.fondo_inicio,
                            imageVersion = scheduleThumbVersion,
                            onClick = onOpenHomeEditor,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Spacer(modifier = Modifier.height(30.dp))
                            HubQuickControlsCard(
                                scheduleEnabled = config.scheduleEnabled,
                                scheduleDescription = scheduleDescription,
                                onToggleSchedule = onToggleSchedule,
                                onOpenScheduleDialog = onOpenScheduleDialog,
                                chargingEnabled = config.chargingEnabled,
                                onToggleCharging = onToggleCharging,
                                onOpenChargingDialog = onOpenChargingDialog
                            )
                        }

                        Column(modifier = Modifier.padding(top = 20.dp)) {
                            HubActionButtons(
                                hasUnsavedChanges = hasUnsavedChanges,
                                isLiveWallpaperActive = isLiveWallpaperActive,
                                onSaveChanges = onSaveChanges,
                                onSetLiveWallpaper = onSetLiveWallpaper
                            )
                        }
                    }
                }
            }

            // 3. TELÉFONO / TABLET VERTICAL / PLEGABLE CERRADO
            else -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 560.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 22.dp)
                    ) {
                        Text(
                            text = paliString(R.string.hub_current_wallpapers),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = paliString(R.string.common_lock),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                WallpaperPreviewCard(
                                    selectedUri = lockPortUri,
                                    fallbackResId = R.drawable.fondo_prueba,
                                    imageVersion = scheduleThumbVersion,
                                    showDualCropBadge = isTablet && lockLandUri != null && lockPortUri != null,
                                    showConfigureFooter = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(9f / 16f),
                                    onClick = onOpenLockEditor
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = paliString(R.string.common_home),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                WallpaperPreviewCard(
                                    selectedUri = homePortUri,
                                    fallbackResId = R.drawable.fondo_inicio,
                                    imageVersion = scheduleThumbVersion,
                                    showDualCropBadge = isTablet && homeLandUri != null && homePortUri != null,
                                    showConfigureFooter = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(9f / 16f),
                                    onClick = onOpenHomeEditor
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(18.dp))

                        HubQuickControlsCard(
                            scheduleEnabled = config.scheduleEnabled,
                            scheduleDescription = scheduleDescription,
                            onToggleSchedule = onToggleSchedule,
                            onOpenScheduleDialog = onOpenScheduleDialog,
                            chargingEnabled = config.chargingEnabled,
                            onToggleCharging = onToggleCharging,
                            onOpenChargingDialog = onOpenChargingDialog
                        )

                        Spacer(modifier = Modifier.height(22.dp))

                        HubActionButtons(
                            hasUnsavedChanges = hasUnsavedChanges,
                            isLiveWallpaperActive = isLiveWallpaperActive,
                            onSaveChanges = onSaveChanges,
                            onSetLiveWallpaper = onSetLiveWallpaper
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeHubHeader(
    modeBadge: String?,
    onTitleTap: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val titleInteractionSource = remember { MutableInteractionSource() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "PALIWALLS",
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.sp,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                modifier = Modifier.clickable(
                    interactionSource = titleInteractionSource,
                    indication = null,
                    onClick = onTitleTap
                )
            )

            if (modeBadge != null) {
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = modeBadge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                .clickable(onClick = onOpenSettings),
            contentAlignment = Alignment.Center
        ) {
            PaliSettingsIcon(
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TabletGroupedWallpaperCard(
    title: String,
    landUri: Uri?,
    portUri: Uri?,
    landFallbackResId: Int,
    portFallbackResId: Int,
    imageVersion: Int,
    onClick: () -> Unit
) {
    val cardShape = RoundedCornerShape(22.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                shape = cardShape
            )
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = paliString(R.string.common_configure),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(2.dp))
                PaliChevronRightIcon(
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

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
                    selectedUri = landUri,
                    fallbackResId = landFallbackResId,
                    imageVersion = imageVersion,
                    cornerRadius = 16.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(144.dp)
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
                    cornerRadius = 16.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(144.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = paliString(R.string.common_portrait),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun FoldableSquarePreviewBlock(
    title: String,
    uri: Uri?,
    fallbackResId: Int,
    imageVersion: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(6.dp))
        WallpaperPreviewCard(
            selectedUri = uri,
            fallbackResId = fallbackResId,
            imageVersion = imageVersion,
            showConfigureFooter = true,
            cornerRadius = 20.dp,
            modifier = Modifier
                .weight(1f)
                .aspectRatio(1.02f, matchHeightConstraintsFirst = true),
            onClick = onClick
        )
    }
}

@Composable
private fun HubQuickControlsCard(
    scheduleEnabled: Boolean,
    scheduleDescription: String,
    onToggleSchedule: (Boolean) -> Unit,
    onOpenScheduleDialog: () -> Unit,
    chargingEnabled: Boolean,
    onToggleCharging: (Boolean) -> Unit,
    onOpenChargingDialog: () -> Unit
) {
    PaliSectionCard(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
    ) {
        SplitSwitchRow(
            title = paliString(R.string.hub_scheduled_wallpapers),
            description = scheduleDescription,
            checked = scheduleEnabled,
            onCheckedChange = onToggleSchedule,
            onContentClick = onOpenScheduleDialog
        )

        PaliHorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

        SplitSwitchRow(
            title = paliString(R.string.hub_charging_animation),
            description = paliString(R.string.hub_charging_animation_desc),
            checked = chargingEnabled,
            onCheckedChange = onToggleCharging,
            onContentClick = onOpenChargingDialog
        )
    }
}

@Composable
private fun HubActionButtons(
    hasUnsavedChanges: Boolean,
    isLiveWallpaperActive: Boolean,
    onSaveChanges: () -> Unit,
    onSetLiveWallpaper: () -> Unit
) {
    val saveBgColor by animateColorAsState(
        targetValue = if (hasUnsavedChanges) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        animationSpec = tween(durationMillis = 220),
        label = "saveBg"
    )
    val saveContentColor by animateColorAsState(
        targetValue = if (hasUnsavedChanges) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
        },
        animationSpec = tween(durationMillis = 220),
        label = "saveText"
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AnimatedVisibility(
            visible = hasUnsavedChanges,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Text(
                text = paliString(R.string.hub_unsaved_changes),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 10.dp)
            )
        }

        AnimatedVisibility(
            visible = !isLiveWallpaperActive,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onSetLiveWallpaper,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        text = paliString(R.string.hub_set_wallpaper),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }

        Button(
            onClick = onSaveChanges,
            enabled = hasUnsavedChanges,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = saveBgColor,
                contentColor = saveContentColor,
                disabledContainerColor = saveBgColor,
                disabledContentColor = saveContentColor
            )
        ) {
            Text(
                text = if (hasUnsavedChanges) {
                    paliString(R.string.hub_save_changes)
                } else {
                    paliString(R.string.hub_all_saved)
                },
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}