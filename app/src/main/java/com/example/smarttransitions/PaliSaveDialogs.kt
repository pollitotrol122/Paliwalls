package com.example.smarttransitions

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale

private val LIVE_ILLEGAL_CHARS = Regex("[\\\\/:*?\"<>|\\x00-\\x1F]")

@Composable
fun PaliSaveExportDialog(
    onDismiss: () -> Unit,
    onConfirm: (PaliSaveExportOptions) -> Unit
) {
    val defaultBaseName = remember { PaliSaveManager.defaultExportBaseName() }
    var rawName by remember { mutableStateOf("") }
    var includeMedia by remember { mutableStateOf(true) }

    val effectiveBase = remember(rawName, defaultBaseName) {
        if (rawName.isBlank()) defaultBaseName else PaliSaveManager.sanitizeBaseName(rawName)
    }
    val previewFileName = "$effectiveBase${PaliSaveManager.FILE_EXTENSION}"

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 460.dp)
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
                text = paliString(R.string.palisave_export_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = paliString(R.string.palisave_file_name),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(6.dp))

            OutlinedTextField(
                value = rawName,
                onValueChange = { input ->
                    rawName = LIVE_ILLEGAL_CHARS.replace(input, "")
                },
                placeholder = {
                    Text(
                        text = defaultBaseName,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = paliString(R.string.palisave_saved_as, previewFileName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(14.dp))
            PaliHorizontalDivider()
            Spacer(modifier = Modifier.height(10.dp))

            SimpleSwitchRow(
                title = paliString(R.string.palisave_include_images),
                description = paliString(R.string.palisave_include_images_desc),
                checked = includeMedia,
                onCheckedChange = { includeMedia = it }
            )

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) {
                    Text(paliString(R.string.common_cancel), fontWeight = FontWeight.Medium)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        onConfirm(
                            PaliSaveExportOptions(
                                fileName = effectiveBase,
                                includeMedia = includeMedia
                            )
                        )
                    },
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(paliString(R.string.common_save), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun PaliSaveProgressDialog(
    message: String
) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth(0.84f)
                .widthIn(max = 360.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(24.dp)
                )
                .padding(horizontal = 22.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                strokeWidth = 3.dp
            )
            Spacer(modifier = Modifier.width(16.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
fun PaliSaveImportDialog(
    preview: PaliSavePreview,
    onDismiss: () -> Unit,
    onConfirm: (PaliSaveImportSelection) -> Unit
) {
    var applyAnimations by remember(preview) { mutableStateOf(preview.hasAnimations) }
    var applySettings by remember(preview) { mutableStateOf(preview.hasSettings) }
    var applyMainWallpapers by remember(preview) { mutableStateOf(preview.hasMainWallpapers) }
    val allSlotIndices = remember(preview) { preview.scheduleSlots.map { it.index }.toSet() }
    var selectedSlots by remember(preview) { mutableStateOf(allSlotIndices) }

    val hasSchedule = preview.scheduleSlots.isNotEmpty()
    val scheduleMasterChecked = hasSchedule && selectedSlots.isNotEmpty()
    val canAccept = (applyAnimations && preview.hasAnimations) ||
        (applySettings && preview.hasSettings) ||
        (applyMainWallpapers && preview.hasMainWallpapers) ||
        selectedSlots.isNotEmpty()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 480.dp)
                .heightIn(max = 650.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(28.dp)
                )
                .padding(20.dp)
        ) {
            // Fixed header
            Text(
                text = paliString(R.string.palisave_import_title, preview.displayName),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Scrollable selection body
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (preview.isTampered) {
                    TamperedWarningBanner()
                }

                // 1. Animations
                ImportCategoryRow(
                    title = paliString(R.string.palisave_cat_animations),
                    subtitle = if (preview.hasAnimations) {
                        paliString(R.string.palisave_cat_animations_desc)
                    } else {
                        paliString(R.string.palisave_not_included)
                    },
                    checked = applyAnimations && preview.hasAnimations,
                    enabled = preview.hasAnimations,
                    onCheckedChange = { applyAnimations = it }
                )

                // 2. Settings
                ImportCategoryRow(
                    title = paliString(R.string.palisave_cat_settings),
                    subtitle = if (preview.hasSettings) {
                        paliString(R.string.palisave_cat_settings_desc)
                    } else {
                        paliString(R.string.palisave_not_included)
                    },
                    checked = applySettings && preview.hasSettings,
                    enabled = preview.hasSettings,
                    onCheckedChange = { applySettings = it }
                )

                // 3. Main Wallpapers
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f))
                        .alpha(if (preview.hasMainWallpapers) 1f else 0.48f)
                        .clickable(enabled = preview.hasMainWallpapers) {
                            applyMainWallpapers = !applyMainWallpapers
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = applyMainWallpapers && preview.hasMainWallpapers,
                            onCheckedChange = { applyMainWallpapers = it },
                            enabled = preview.hasMainWallpapers
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = paliString(R.string.palisave_cat_wallpapers),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (preview.hasMainWallpapers && preview.mainHasLandscapeCrop) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    TabletCropBadge()
                                }
                            }
                            if (!preview.hasMainWallpapers) {
                                Text(
                                    text = paliString(R.string.palisave_not_included),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (preview.hasMainWallpapers) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 6.dp, bottom = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            ImportWallpaperThumb(
                                label = paliString(R.string.common_lock),
                                bitmap = preview.mainLockThumb,
                                modifier = Modifier.weight(1f)
                            )
                            ImportWallpaperThumb(
                                label = paliString(R.string.common_home),
                                bitmap = preview.mainHomeThumb,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // 4. Scheduled Wallpapers
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f))
                        .alpha(if (hasSchedule) 1f else 0.48f)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = hasSchedule) {
                                selectedSlots = if (scheduleMasterChecked) emptySet() else allSlotIndices
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = scheduleMasterChecked,
                            onCheckedChange = { checked ->
                                selectedSlots = if (checked) allSlotIndices else emptySet()
                            },
                            enabled = hasSchedule
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = paliString(R.string.palisave_cat_schedules),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (hasSchedule) {
                                    paliString(R.string.palisave_cat_schedules_desc)
                                } else {
                                    paliString(R.string.palisave_not_included)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (hasSchedule) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            preview.scheduleSlots.forEachIndexed { listIdx, slot ->
                                val isSlotChecked = slot.index in selectedSlots
                                val toggleSlot = {
                                    selectedSlots = if (isSlotChecked) {
                                        selectedSlots - slot.index
                                    } else {
                                        selectedSlots + slot.index
                                    }
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f))
                                        .border(
                                            width = 1.dp,
                                            color = if (isSlotChecked) {
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                            } else {
                                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                            },
                                            shape = RoundedCornerShape(14.dp)
                                        )
                                        .clickable(onClick = toggleSlot)
                                        .padding(horizontal = 8.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = isSlotChecked,
                                        onCheckedChange = { toggleSlot() }
                                    )

                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(horizontal = 4.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = paliString(R.string.palisave_schedule_slot, listIdx + 1),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            if (slot.hasLandscapeCrop) {
                                                Spacer(modifier = Modifier.width(6.dp))
                                                TabletCropBadge()
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            CompactSlotThumb(
                                                label = paliString(R.string.common_lock),
                                                bitmap = slot.lockThumb
                                            )
                                            CompactSlotThumb(
                                                label = paliString(R.string.common_home),
                                                bitmap = slot.homeThumb
                                            )
                                        }
                                    }

                                    Text(
                                        text = String.format(Locale.US, "%02d:%02d", slot.hour, slot.minute),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(end = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Fixed footer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) {
                    Text(paliString(R.string.common_cancel), fontWeight = FontWeight.Medium)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    enabled = canAccept,
                    onClick = {
                        onConfirm(
                            PaliSaveImportSelection(
                                applyAnimations = applyAnimations && preview.hasAnimations,
                                applySettings = applySettings && preview.hasSettings,
                                applyMainWallpapers = applyMainWallpapers && preview.hasMainWallpapers,
                                selectedScheduleSlotIndices = selectedSlots
                            )
                        )
                    },
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(paliString(R.string.common_accept), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun TamperedWarningBanner() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.errorContainer)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.55f),
                shape = RoundedCornerShape(16.dp)
            )
            .padding(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        WarningTriangleIcon(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp),
            tint = MaterialTheme.colorScheme.onErrorContainer
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = paliString(R.string.palisave_tamper_warning),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onErrorContainer,
            lineHeight = 17.sp
        )
    }
}

@Composable
private fun ImportCategoryRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f))
            .alpha(if (enabled) 1f else 0.48f)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
        Spacer(modifier = Modifier.width(6.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 16.sp
            )
        }
    }
}

@Composable
private fun ImportWallpaperThumb(
    label: String,
    bitmap: Bitmap?,
    modifier: Modifier = Modifier
) {
    val imageBitmap = remember(bitmap) {
        bitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(14.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = paliString(R.string.palisave_no_image),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun CompactSlotThumb(
    label: String,
    bitmap: Bitmap?
) {
    val imageBitmap = remember(bitmap) {
        bitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .width(46.dp)
                .height(72.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(10.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            if (imageBitmap != null) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = "—",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun TabletCropBadge() {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TabletMiniIcon(
            modifier = Modifier.size(12.dp),
            tint = MaterialTheme.colorScheme.onSecondaryContainer
        )
        Spacer(modifier = Modifier.width(3.dp))
        Text(
            text = paliString(R.string.common_lp_badge_compact),
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSecondaryContainer
        )
    }
}

@Composable
private fun TabletMiniIcon(
    modifier: Modifier = Modifier,
    tint: Color
) {
    Canvas(modifier = modifier) {
        val stroke = size.minDimension * 0.13f
        val padX = size.width * 0.08f
        val padY = size.height * 0.16f
        drawRoundRect(
            color = tint,
            topLeft = Offset(padX, padY),
            size = Size(size.width - padX * 2f, size.height - padY * 2f),
            cornerRadius = CornerRadius(size.minDimension * 0.18f, size.minDimension * 0.18f),
            style = Stroke(width = stroke)
        )
        drawCircle(
            color = tint,
            radius = size.minDimension * 0.08f,
            center = Offset(size.width * 0.80f, size.height * 0.50f)
        )
    }
}

@Composable
private fun WarningTriangleIcon(
    modifier: Modifier = Modifier,
    tint: Color
) {
    Canvas(modifier = modifier) {
        val stroke = size.minDimension * 0.10f
        val path = Path().apply {
            moveTo(size.width * 0.50f, size.height * 0.10f)
            lineTo(size.width * 0.92f, size.height * 0.86f)
            lineTo(size.width * 0.08f, size.height * 0.86f)
            close()
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawLine(
            color = tint,
            start = Offset(size.width * 0.50f, size.height * 0.36f),
            end = Offset(size.width * 0.50f, size.height * 0.60f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawCircle(
            color = tint,
            radius = stroke * 0.60f,
            center = Offset(size.width * 0.50f, size.height * 0.74f)
        )
    }
}
