package com.example.smarttransitions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Version label displayed in Settings footer and Easter Egg dialog
internal const val PALIWALLS_VERSION_LABEL = "Paliwalls v1.0"

@Composable
fun SettingsScreen(
    config: PaliwallsConfig,
    themeMode: AppThemeMode,
    languageMode: AppLanguageMode,
    onBack: () -> Unit,
    onBatterySaverChange: (Boolean) -> Unit,
    onLightModeChange: (Boolean) -> Unit,
    onOpenThemePicker: () -> Unit,
    onOpenLanguagePicker: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onSetLiveWallpaper: () -> Unit,
    onTriggerEasterEgg: () -> Unit
) {
    val scrollState = rememberScrollState()
    val thresholdPx = with(LocalDensity.current) { 36.dp.toPx() }
    val showBackPill by remember {
        derivedStateOf { scrollState.value > thresholdPx }
    }

    var easterEggTapCount by remember { mutableIntStateOf(0) }
    var lastEasterEggTapMs by remember { mutableLongStateOf(0L) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            val minContentHeight = maxHeight

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 620.dp)
                        .heightIn(min = minContentHeight)
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    // Main Settings content
                    Column(modifier = Modifier.fillMaxWidth()) {
                        PaliScrollableTitleSlot(title = paliString(R.string.settings_title))

                        Spacer(modifier = Modifier.height(14.dp))

                        PaliSectionCard {
                            SimpleSwitchRow(
                                title = paliString(R.string.settings_battery_saver_title),
                                description = paliString(R.string.settings_battery_saver_desc),
                                checked = config.batterySaverEnabled,
                                onCheckedChange = onBatterySaverChange
                            )

                            PaliHorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                            SimpleSwitchRow(
                                title = paliString(R.string.settings_lite_mode_title),
                                description = paliString(R.string.settings_lite_mode_desc),
                                checked = config.lightModeEnabled,
                                onCheckedChange = onLightModeChange
                            )

                            PaliHorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                            // Theme selector (System / Light / Dark)
                            SettingsValuePickerRow(
                                title = paliString(R.string.settings_theme),
                                valueLabel = paliString(themeMode.labelRes),
                                onClick = onOpenThemePicker
                            )

                            PaliHorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                            // Language selector (System / Español / English)
                            SettingsValuePickerRow(
                                title = paliString(R.string.settings_language),
                                valueLabel = paliString(languageMode.labelRes),
                                onClick = onOpenLanguagePicker
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        PaliSectionCard {
                            SettingsActionRow(
                                title = paliString(R.string.settings_export_title),
                                description = paliString(R.string.settings_export_desc),
                                onClick = onExportBackup
                            )

                            PaliHorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                            SettingsActionRow(
                                title = paliString(R.string.settings_import_title),
                                description = paliString(R.string.settings_import_desc),
                                onClick = onImportBackup
                            )
                        }

                        Spacer(modifier = Modifier.height(18.dp))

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
                    }

                    // Discrete footer with Easter Egg (3 consecutive taps)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 36.dp, bottom = 22.dp)
                            .clickable(
                                indication = null,
                                interactionSource = remember { MutableInteractionSource() }
                            ) {
                                val now = System.currentTimeMillis()
                                if (now - lastEasterEggTapMs <= 2000L) {
                                    easterEggTapCount++
                                } else {
                                    easterEggTapCount = 1
                                }
                                lastEasterEggTapMs = now

                                if (easterEggTapCount >= 3) {
                                    easterEggTapCount = 0
                                    onTriggerEasterEgg()
                                }
                            },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = PALIWALLS_VERSION_LABEL,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = paliString(R.string.settings_author),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        PaliTopFadeAndBackOverlay(
            showBackPill = showBackPill,
            onBack = onBack,
            modifier = Modifier.align(Alignment.TopStart)
        )
    }
}

@Composable
private fun SettingsValuePickerRow(
    title: String,
    valueLabel: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium
            )
        }
        PaliChevronRightIcon(
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SettingsActionRow(
    title: String,
    description: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 16.sp
            )
        }
        PaliChevronRightIcon(
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

