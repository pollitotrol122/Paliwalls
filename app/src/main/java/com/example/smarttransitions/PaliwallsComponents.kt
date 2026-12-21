package com.example.smarttransitions

import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil.request.ImageRequest

// ─────────────────────────────────────────────────────────────────────────────
// Íconos vectoriales ligeros en Canvas (sin depender de material-icons-extended)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun PaliBackIcon(
    modifier: Modifier = Modifier.size(22.dp),
    tint: Color = LocalContentColor.current
) {
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = size.minDimension * 0.11f, cap = StrokeCap.Round)
        val cy = size.height * 0.5f
        val leftX = size.width * 0.22f
        val rightX = size.width * 0.78f
        val headOffset = size.minDimension * 0.26f

        drawLine(tint, Offset(leftX, cy), Offset(rightX, cy), strokeWidth = stroke.width, cap = StrokeCap.Round)
        drawLine(tint, Offset(leftX, cy), Offset(leftX + headOffset, cy - headOffset), strokeWidth = stroke.width, cap = StrokeCap.Round)
        drawLine(tint, Offset(leftX, cy), Offset(leftX + headOffset, cy + headOffset), strokeWidth = stroke.width, cap = StrokeCap.Round)
    }
}

@Composable
fun PaliSettingsIcon(
    modifier: Modifier = Modifier.size(22.dp),
    tint: Color = LocalContentColor.current
) {
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension * 0.32f
        val strokeW = size.minDimension * 0.10f

        drawCircle(color = tint, radius = r * 0.42f, center = Offset(cx, cy), style = Stroke(width = strokeW))
        drawCircle(color = tint, radius = r, center = Offset(cx, cy), style = Stroke(width = strokeW))

        val teeth = 8
        for (i in 0 until teeth) {
            val angle = (i * 2.0 * PI / teeth)
            val x1 = cx + (r * 0.98f * cos(angle)).toFloat()
            val y1 = cy + (r * 0.98f * sin(angle)).toFloat()
            val x2 = cx + (r * 1.38f * cos(angle)).toFloat()
            val y2 = cy + (r * 1.38f * sin(angle)).toFloat()
            drawLine(tint, Offset(x1, y1), Offset(x2, y2), strokeWidth = strokeW * 1.15f, cap = StrokeCap.Round)
        }
    }
}

@Composable
fun PaliTuneIcon(
    modifier: Modifier = Modifier.size(20.dp),
    tint: Color = LocalContentColor.current
) {
    Canvas(modifier = modifier) {
        val strokeW = size.minDimension * 0.10f
        val pad = size.width * 0.14f
        val endX = size.width - pad
        val knobR = size.minDimension * 0.11f

        val rows = listOf(
            0.25f to 0.36f,
            0.50f to 0.68f,
            0.75f to 0.42f
        )
        rows.forEach { (yFrac, knobFrac) ->
            val y = size.height * yFrac
            val kx = pad + (endX - pad) * knobFrac
            drawLine(tint, Offset(pad, y), Offset(kx - knobR * 1.1f, y), strokeWidth = strokeW, cap = StrokeCap.Round)
            drawLine(tint, Offset(kx + knobR * 1.1f, y), Offset(endX, y), strokeWidth = strokeW, cap = StrokeCap.Round)
            drawCircle(tint, radius = knobR, center = Offset(kx, y), style = Stroke(width = strokeW))
        }
    }
}

@Composable
fun PaliCropIcon(
    modifier: Modifier = Modifier.size(20.dp),
    tint: Color = LocalContentColor.current
) {
    Canvas(modifier = modifier) {
        val strokeW = size.minDimension * 0.10f
        val p1 = size.minDimension * 0.16f
        val p2 = size.minDimension * 0.30f
        val p3 = size.minDimension * 0.70f
        val p4 = size.minDimension * 0.84f

        // L izquierda-abajo
        drawLine(tint, Offset(p2, p1), Offset(p2, p3), strokeWidth = strokeW, cap = StrokeCap.Round)
        drawLine(tint, Offset(p2, p3), Offset(p4, p3), strokeWidth = strokeW, cap = StrokeCap.Round)

        // L arriba-derecha
        drawLine(tint, Offset(p1, p2), Offset(p3, p2), strokeWidth = strokeW, cap = StrokeCap.Round)
        drawLine(tint, Offset(p3, p2), Offset(p3, p4), strokeWidth = strokeW, cap = StrokeCap.Round)
    }
}

@Composable
fun PaliChevronRightIcon(
    modifier: Modifier = Modifier.size(18.dp),
    tint: Color = LocalContentColor.current
) {
    Canvas(modifier = modifier) {
        val strokeW = size.minDimension * 0.12f
        val cx = size.width * 0.54f
        val cy = size.height * 0.5f
        val d = size.minDimension * 0.24f
        drawLine(tint, Offset(cx - d * 0.6f, cy - d), Offset(cx + d * 0.4f, cy), strokeWidth = strokeW, cap = StrokeCap.Round)
        drawLine(tint, Offset(cx + d * 0.4f, cy), Offset(cx - d * 0.6f, cy + d), strokeWidth = strokeW, cap = StrokeCap.Round)
    }
}

@Composable
fun PaliSearchIcon(
    modifier: Modifier = Modifier.size(20.dp),
    tint: Color = LocalContentColor.current
) {
    Canvas(modifier = modifier) {
        val strokeW = size.minDimension * 0.11f
        val center = Offset(size.width * 0.44f, size.height * 0.44f)
        val radius = size.minDimension * 0.27f
        drawCircle(tint, radius = radius, center = center, style = Stroke(width = strokeW))
        val start = Offset(center.x + radius * 0.72f, center.y + radius * 0.72f)
        val end = Offset(size.width * 0.84f, size.height * 0.84f)
        drawLine(tint, start, end, strokeWidth = strokeW, cap = StrokeCap.Round)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Tarjetas contenedoras y divisores seguros en Material 3
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun PaliSectionCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 22.dp,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                shape = shape
            )
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun PaliHorizontalDivider(
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// Filas de controles (Fila dividida estilo One UI + Switch simple)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun SplitSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onContentClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onContentClick)
                .padding(vertical = 10.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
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
            Spacer(modifier = Modifier.width(6.dp))
            PaliChevronRightIcon(
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Box(
            modifier = Modifier
                .width(1.dp)
                .height(30.dp)
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f))
        )

        Spacer(modifier = Modifier.width(12.dp))

        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
fun SimpleSwitchRow(
    title: String,
    description: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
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
            if (!description.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 16.sp
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Tarjeta de Vista Previa de Wallpaper (usa preview_default.jpg solo la 1ra vez)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun WallpaperPreviewCard(
    selectedUri: Uri?,
    modifier: Modifier = Modifier,
    fallbackResId: Int = R.drawable.preview_default,
    imageVersion: Int = 0,
    dimAlpha: Float = 0f,
    showDualCropBadge: Boolean = false,
    showConfigureFooter: Boolean = false,
    cornerRadius: Dp = 20.dp,
    onClick: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(cornerRadius)
    val clickModifier = if (onClick != null) {
        Modifier.clickable(onClick = onClick)
    } else {
        Modifier
    }
    val context = LocalContext.current
    val imageModel = remember(selectedUri, fallbackResId, imageVersion) {
        if (selectedUri == null) {
            fallbackResId
        } else {
            ImageRequest.Builder(context)
                .data(selectedUri)
                .memoryCacheKey("${selectedUri}_v$imageVersion")
                .diskCacheKey("${selectedUri}_v$imageVersion")
                .crossfade(true)
                .build()
        }
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                shape = shape
            )
            .then(clickModifier)
    ) {
        AsyncImage(
            model = imageModel,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        // ... el resto de WallpaperPreviewCard queda exactamente igual

        if (dimAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = dimAlpha.coerceIn(0f, 0.85f)))
            )
        }

        if (showDualCropBadge) {
            Text(
                text = paliString(R.string.common_lp_badge),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.58f))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }

        if (showConfigureFooter) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.45f),
                                Color.Black.copy(alpha = 0.78f)
                            )
                        )
                    )
                    .padding(top = 22.dp, bottom = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = paliString(R.string.common_configure),
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Selector con botón circular Tune + Control de Oscurecimiento con marca en 20%
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun SelectorWithTuneRow(
    title: String,
    description: String,
    selectedLabel: String,
    onSelectClick: () -> Unit,
    onTuneClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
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
        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val pillShape = RoundedCornerShape(16.dp)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(pillShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = pillShape
                    )
                    .clickable(onClick = onSelectClick)
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = selectedLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                PaliChevronRightIcon(
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .clickable(onClick = onTuneClick),
                contentAlignment = Alignment.Center
            ) {
                PaliTuneIcon(
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
}

@Composable
fun DimmingControlSection(
    dimLevel: Float,
    onDimLevelChange: (Float) -> Unit,
    keepInLightMode: Boolean,
    onKeepInLightModeChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val pct = (dimLevel * 100).toInt()
    val headerText = if (pct == 0) {
        paliString(R.string.dimming_off)
    } else {
        paliString(R.string.dimming_percent, pct)
    }
    val markerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = headerText,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (kotlin.math.abs(dimLevel - 0.20f) > 0.005f) {
                TextButton(
                    onClick = { onDimLevelChange(0.20f) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp)
                ) {
                    Text("20%", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        // Slider con marca vertical sutil en el 20% recomendado (1/3 del rango 0..60%)
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
            ) {
                val trackPad = 10.dp.toPx()
                val usableWidth = (size.width - trackPad * 2f).coerceAtLeast(1f)
                val markerX = trackPad + usableWidth * (0.20f / 0.60f)
                drawLine(
                    color = markerColor,
                    start = Offset(markerX, size.height * 0.14f),
                    end = Offset(markerX, size.height * 0.86f),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
            Slider(
                value = dimLevel,
                onValueChange = onDimLevelChange,
                valueRange = 0f..0.60f,
                modifier = Modifier.fillMaxWidth()
            )
        }

        SimpleSwitchRow(
            title = paliString(R.string.dimming_keep_light_title),
            description = paliString(R.string.dimming_keep_light_desc),
            checked = keepInLightMode,
            onCheckedChange = onKeepInLightModeChange
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Encabezado con título que sube con el scroll + flecha fija con círculo y fade
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun PaliScrollableTitleSlot(
    title: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Espacio reservado para la flechita fija de arriba a la izquierda
        Spacer(modifier = Modifier.width(52.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun PaliTopFadeAndBackOverlay(
    showBackPill: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor = MaterialTheme.colorScheme.background
    val pillColor by animateColorAsState(
        targetValue = if (showBackPill) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.94f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = 200),
        label = "backPillBg"
    )
    val iconTint by animateColorAsState(
        targetValue = if (showBackPill) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onBackground
        },
        animationSpec = tween(durationMillis = 200),
        label = "backPillTint"
    )

    Box(modifier = modifier.fillMaxWidth()) {
        // Degradado superior sutil del mismo color de Material You antes de la barra de estado
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            bgColor,
                            bgColor.copy(alpha = 0.72f),
                            Color.Transparent
                        )
                    )
                )
        )

        Box(
            modifier = Modifier
                .padding(start = 16.dp, top = 6.dp)
                .size(44.dp)
                .clip(CircleShape)
                .background(pillColor)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            PaliBackIcon(
                modifier = Modifier.size(22.dp),
                tint = iconTint
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Pop-up genérico de selección (Título + Descripción)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun OptionPickerDialog(
    title: String,
    options: List<SelectableOption>,
    selectedPrefValue: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.90f)
                .widthIn(max = 460.dp)
                .heightIn(max = 580.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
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
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                options.forEach { option ->
                    val isSelected = option.prefValue == selectedPrefValue
                    val itemShape = RoundedCornerShape(16.dp)
                    val containerColor = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.40f)
                    }
                    val borderColor = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Color.Transparent
                    }
                    val titleColor = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                    val descColor = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.80f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(itemShape)
                            .background(containerColor)
                            .border(width = 1.5.dp, color = borderColor, shape = itemShape)
                            .clickable {
                                onSelect(option.prefValue)
                                onDismiss()
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = null
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = option.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = titleColor
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = option.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = descColor,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) {
                    Text(paliString(R.string.common_close))
                }
            }
        }
    }
}

