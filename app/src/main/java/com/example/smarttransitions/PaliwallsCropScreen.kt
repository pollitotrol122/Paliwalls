package com.example.smarttransitions

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun PaliwallsCropScreen(
    sourcePath: String,
    destPath: String,
    targetWidthPx: Int,
    targetHeightPx: Int,
    title: String,
    onCancel: () -> Unit,
    onConfirm: (Uri) -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    var baseBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var workingBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var rotationSteps by remember { mutableIntStateOf(0) }
    var loadError by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var userScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    BackHandler(enabled = !isSaving) {
        onCancel()
    }

    // Carga segura en memoria con corrección EXIF
    LaunchedEffect(sourcePath, targetWidthPx, targetHeightPx) {
        loadError = false
        baseBitmap = null
        workingBitmap = null
        rotationSteps = 0
        userScale = 1f
        panOffset = Offset.Zero

        val loaded = withContext(Dispatchers.IO) {
            decodeOrientedBitmap(sourcePath, targetWidthPx, targetHeightPx)
        }
        if (loaded == null) {
            loadError = true
        } else {
            baseBitmap = loaded
            workingBitmap = loaded
        }
    }

    // Aplica rotación de 90° cuando el usuario toca "Rotar"
    LaunchedEffect(baseBitmap, rotationSteps) {
        val base = baseBitmap ?: return@LaunchedEffect
        workingBitmap = if (rotationSteps % 4 == 0) {
            base
        } else {
            withContext(Dispatchers.Default) {
                rotateBitmap(base, (rotationSteps % 4) * 90f)
            }
        }
        userScale = 1f
        panOffset = Offset.Zero
    }

    val safeTargetW = targetWidthPx.coerceAtLeast(1)
    val safeTargetH = targetHeightPx.coerceAtLeast(1)
    val targetAspect = safeTargetW.toFloat() / safeTargetH.toFloat()

    // Cálculo exacto del marco de recorte centrado dentro del área disponible
    val padX = with(density) { 22.dp.toPx() }
    val padY = with(density) { 18.dp.toPx() }

    val vpW = viewportSize.width.toFloat()
    val vpH = viewportSize.height.toFloat()

    val cropW: Float
    val cropH: Float
    if (vpW > padX * 2f && vpH > padY * 2f) {
        val availW = vpW - padX * 2f
        val availH = vpH - padY * 2f
        if (availW / availH > targetAspect) {
            cropH = availH
            cropW = cropH * targetAspect
        } else {
            cropW = availW
            cropH = cropW / targetAspect
        }
    } else {
        cropW = 0f
        cropH = 0f
    }

    val cropLeft = (vpW - cropW) / 2f
    val cropTop = (vpH - cropH) / 2f
    val cropCenterX = vpW / 2f
    val cropCenterY = vpH / 2f

    val bitmap = workingBitmap
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }

    val baseScale = remember(bitmap, cropW, cropH) {
        if (bitmap != null && cropW > 0f && cropH > 0f) {
            max(cropW / bitmap.width.toFloat(), cropH / bitmap.height.toFloat())
        } else {
            1f
        }
    }

    fun clampOffset(candidate: Offset, scaleValue: Float): Offset {
        if (bitmap == null || cropW <= 0f || cropH <= 0f) return Offset.Zero
        val dispScale = baseScale * scaleValue
        val drawnW = bitmap.width * dispScale
        val drawnH = bitmap.height * dispScale
        val maxX = ((drawnW - cropW) / 2f).coerceAtLeast(0f)
        val maxY = ((drawnH - cropH) / 2f).coerceAtLeast(0f)
        return Offset(
            x = candidate.x.coerceIn(-maxX, maxX),
            y = candidate.y.coerceIn(-maxY, maxY)
        )
    }

    // Reajusta offset si cambia el tamaño de pantalla (rotación / plegable)
    LaunchedEffect(cropW, cropH, baseScale) {
        panOffset = clampOffset(panOffset, userScale)
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val surfaceVariantColor = MaterialTheme.colorScheme.surfaceVariant
    val onSurfaceVariantColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
    ) {
        // Barra superior Material You con botones circulares X y ✓ bien separados de la barra de estado
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .alpha(if (isSaving) 0.45f else 1f)
                    .background(surfaceVariantColor.copy(alpha = 0.85f))
                    .clickable(enabled = !isSaving, onClick = onCancel),
                contentAlignment = Alignment.Center
            ) {
                PaliCloseIcon(
                    modifier = Modifier.size(20.dp),
                    tint = onSurfaceVariantColor
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${safeTargetW} × ${safeTargetH} px",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            val canConfirm = bitmap != null && cropW > 0f && cropH > 0f && !isSaving
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .alpha(if (canConfirm) 1f else 0.45f)
                    .background(primaryColor)
                    .clickable(enabled = canConfirm) {
                        val currentBmp = bitmap ?: return@clickable
                        isSaving = true
                        val currentScale = userScale
                        val currentOffset = panOffset
                        val dispScale = baseScale * currentScale
                        val drawnW = currentBmp.width * dispScale
                        val drawnH = currentBmp.height * dispScale
                        val imgLeft = cropCenterX + currentOffset.x - drawnW / 2f
                        val imgTop = cropCenterY + currentOffset.y - drawnH / 2f

                        val srcLeft = (cropLeft - imgLeft) / dispScale
                        val srcTop = (cropTop - imgTop) / dispScale
                        val srcW = cropW / dispScale
                        val srcH = cropH / dispScale

                        scope.launch {
                            val savedUri = withContext(Dispatchers.IO) {
                                saveExactResolutionCrop(
                                    source = currentBmp,
                                    srcLeft = srcLeft,
                                    srcTop = srcTop,
                                    srcWidth = srcW,
                                    srcHeight = srcH,
                                    targetWidth = safeTargetW,
                                    targetHeight = safeTargetH,
                                    destPath = destPath
                                )
                            }
                            isSaving = false
                            if (savedUri != null) {
                                onConfirm(savedUri)
                            } else {
                                onCancel()
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        color = onPrimaryColor,
                        strokeWidth = 2.4.dp,
                        modifier = Modifier.size(20.dp)
                    )
                } else {
                    PaliCheckIcon(
                        modifier = Modifier.size(21.dp),
                        tint = onPrimaryColor
                    )
                }
            }
        }

        // Lienzo interactivo de recorte
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { viewportSize = it },
            contentAlignment = Alignment.Center
        ) {
            when {
                loadError -> {
                    Text(
                        text = paliString(R.string.crop_load_error),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                imageBitmap == null || bitmap == null -> {
                    CircularProgressIndicator(color = primaryColor)
                }

                else -> {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(bitmap, cropW, cropH, baseScale) {
                                detectTransformGestures { centroid, pan, zoom, _ ->
                                    if (isSaving) return@detectTransformGestures
                                    val newScale = (userScale * zoom).coerceIn(1f, 5f)
                                    val zoomFactor = newScale / userScale
                                    val relCentroid = Offset(
                                        x = centroid.x - cropCenterX,
                                        y = centroid.y - cropCenterY
                                    )
                                    val candidateOffset = Offset(
                                        x = relCentroid.x - (relCentroid.x - panOffset.x) * zoomFactor + pan.x,
                                        y = relCentroid.y - (relCentroid.y - panOffset.y) * zoomFactor + pan.y
                                    )
                                    userScale = newScale
                                    panOffset = clampOffset(candidateOffset, newScale)
                                }
                            }
                    ) {
                        val dispScale = baseScale * userScale
                        val drawnW = bitmap.width * dispScale
                        val drawnH = bitmap.height * dispScale
                        val imgLeft = cropCenterX + panOffset.x - drawnW / 2f
                        val imgTop = cropCenterY + panOffset.y - drawnH / 2f

                        clipRect {
                            drawImage(
                                image = imageBitmap,
                                dstOffset = IntOffset(imgLeft.roundToInt(), imgTop.roundToInt()),
                                dstSize = IntSize(
                                    drawnW.roundToInt().coerceAtLeast(1),
                                    drawnH.roundToInt().coerceAtLeast(1)
                                )
                            )
                        }

                        if (cropW > 0f && cropH > 0f) {
                            val scrimColor = Color.Black.copy(alpha = 0.62f)
                            val cropRight = cropLeft + cropW
                            val cropBottom = cropTop + cropH

                            // Máscara oscura alrededor del recuadro exacto
                            drawRect(scrimColor, Offset(0f, 0f), Size(size.width, cropTop))
                            drawRect(
                                scrimColor,
                                Offset(0f, cropBottom),
                                Size(size.width, (size.height - cropBottom).coerceAtLeast(0f))
                            )
                            drawRect(scrimColor, Offset(0f, cropTop), Size(cropLeft, cropH))
                            drawRect(
                                scrimColor,
                                Offset(cropRight, cropTop),
                                Size((size.width - cropRight).coerceAtLeast(0f), cropH)
                            )

                            // Cuadrícula de tercios (3x3)
                            val gridColor = Color.White.copy(alpha = 0.34f)
                            val gridStroke = 1.dp.toPx()
                            for (i in 1..2) {
                                val gx = cropLeft + cropW * (i / 3f)
                                val gy = cropTop + cropH * (i / 3f)
                                drawLine(gridColor, Offset(gx, cropTop), Offset(gx, cropBottom), strokeWidth = gridStroke)
                                drawLine(gridColor, Offset(cropLeft, gy), Offset(cropRight, gy), strokeWidth = gridStroke)
                            }

                            // Borde fino del marco
                            val borderStroke = 1.5.dp.toPx()
                            drawLine(Color.White.copy(alpha = 0.85f), Offset(cropLeft, cropTop), Offset(cropRight, cropTop), strokeWidth = borderStroke)
                            drawLine(Color.White.copy(alpha = 0.85f), Offset(cropLeft, cropBottom), Offset(cropRight, cropBottom), strokeWidth = borderStroke)
                            drawLine(Color.White.copy(alpha = 0.85f), Offset(cropLeft, cropTop), Offset(cropLeft, cropBottom), strokeWidth = borderStroke)
                            drawLine(Color.White.copy(alpha = 0.85f), Offset(cropRight, cropTop), Offset(cropRight, cropBottom), strokeWidth = borderStroke)

                            // Esquinas acentuadas con el color primario de Material You
                            val cornerLen = 20.dp.toPx().coerceAtMost(cropW * 0.25f).coerceAtMost(cropH * 0.25f)
                            val cornerStroke = 3.5.dp.toPx()
                            // Superior izquierda
                            drawLine(primaryColor, Offset(cropLeft, cropTop), Offset(cropLeft + cornerLen, cropTop), cornerStroke, StrokeCap.Round)
                            drawLine(primaryColor, Offset(cropLeft, cropTop), Offset(cropLeft, cropTop + cornerLen), cornerStroke, StrokeCap.Round)
                            // Superior derecha
                            drawLine(primaryColor, Offset(cropRight, cropTop), Offset(cropRight - cornerLen, cropTop), cornerStroke, StrokeCap.Round)
                            drawLine(primaryColor, Offset(cropRight, cropTop), Offset(cropRight, cropTop + cornerLen), cornerStroke, StrokeCap.Round)
                            // Inferior izquierda
                            drawLine(primaryColor, Offset(cropLeft, cropBottom), Offset(cropLeft + cornerLen, cropBottom), cornerStroke, StrokeCap.Round)
                            drawLine(primaryColor, Offset(cropLeft, cropBottom), Offset(cropLeft, cropBottom - cornerLen), cornerStroke, StrokeCap.Round)
                            // Inferior derecha
                            drawLine(primaryColor, Offset(cropRight, cropBottom), Offset(cropRight - cornerLen, cropBottom), cornerStroke, StrokeCap.Round)
                            drawLine(primaryColor, Offset(cropRight, cropBottom), Offset(cropRight, cropBottom - cornerLen), cornerStroke, StrokeCap.Round)
                        }
                    }
                }
            }
        }

        // Controles inferiores limpios (Rotar 90°, indicador de zoom y Restablecer)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            FilledTonalButton(
                onClick = { rotationSteps = (rotationSteps + 1) % 4 },
                enabled = bitmap != null && !isSaving,
                shape = RoundedCornerShape(20.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
            ) {
                PaliRotateIcon(
                    modifier = Modifier.size(18.dp),
                    tint = LocalContentColor.current
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(paliString(R.string.crop_rotate), fontWeight = FontWeight.SemiBold)
            }

            Text(
                text = "${(userScale * 100).roundToInt()}%",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val isModified = userScale > 1.005f || panOffset != Offset.Zero
            FilledTonalButton(
                onClick = {
                    userScale = 1f
                    panOffset = Offset.Zero
                },
                enabled = bitmap != null && isModified && !isSaving,
                shape = RoundedCornerShape(20.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(paliString(R.string.crop_center), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Íconos ligeros propios del recortador (X, ✓, Rotar)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun PaliCloseIcon(
    modifier: Modifier = Modifier.size(20.dp),
    tint: Color = LocalContentColor.current
) {
    Canvas(modifier = modifier) {
        val strokeW = size.minDimension * 0.12f
        val p1 = size.minDimension * 0.24f
        val p2 = size.minDimension * 0.76f
        drawLine(tint, Offset(p1, p1), Offset(p2, p2), strokeWidth = strokeW, cap = StrokeCap.Round)
        drawLine(tint, Offset(p2, p1), Offset(p1, p2), strokeWidth = strokeW, cap = StrokeCap.Round)
    }
}

@Composable
private fun PaliCheckIcon(
    modifier: Modifier = Modifier.size(20.dp),
    tint: Color = LocalContentColor.current
) {
    Canvas(modifier = modifier) {
        val strokeW = size.minDimension * 0.12f
        val p1 = Offset(size.width * 0.20f, size.height * 0.52f)
        val p2 = Offset(size.width * 0.42f, size.height * 0.74f)
        val p3 = Offset(size.width * 0.82f, size.height * 0.28f)
        drawLine(tint, p1, p2, strokeWidth = strokeW, cap = StrokeCap.Round)
        drawLine(tint, p2, p3, strokeWidth = strokeW, cap = StrokeCap.Round)
    }
}

@Composable
private fun PaliRotateIcon(
    modifier: Modifier = Modifier.size(18.dp),
    tint: Color = LocalContentColor.current
) {
    Canvas(modifier = modifier) {
        val strokeW = size.minDimension * 0.12f
        val pad = size.minDimension * 0.18f
        val arcSize = Size(size.width - pad * 2f, size.height - pad * 2f)
        drawArc(
            color = tint,
            startAngle = -50f,
            sweepAngle = 285f,
            useCenter = false,
            topLeft = Offset(pad, pad),
            size = arcSize,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokeW, cap = StrokeCap.Round)
        )
        // Punta de flecha arriba a la derecha
        val tip = Offset(size.width * 0.78f, size.height * 0.26f)
        drawLine(tint, tip, Offset(tip.x - size.width * 0.20f, tip.y - size.height * 0.04f), strokeW, StrokeCap.Round)
        drawLine(tint, tip, Offset(tip.x + size.width * 0.02f, tip.y + size.height * 0.20f), strokeW, StrokeCap.Round)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Decodificación segura + EXIF + Exportación a la resolución exacta de pantalla
// ─────────────────────────────────────────────────────────────────────────────

private fun decodeOrientedBitmap(
    sourcePath: String,
    targetWidthPx: Int,
    targetHeightPx: Int
): Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourcePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        // Mantiene alta nitidez (hasta ~3840px por lado) evitando picos de RAM en fotos 8K
        val desiredMaxSide = max(max(targetWidthPx, targetHeightPx) * 2, 2400).coerceAtMost(3840)
        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) >= desiredMaxSide &&
            bounds.outHeight / (sampleSize * 2) >= desiredMaxSide
        ) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeFile(sourcePath, decodeOpts) ?: return null

        val exifMatrix = Matrix()
        val orientation = try {
            ExifInterface(sourcePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> exifMatrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> exifMatrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> exifMatrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> exifMatrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> exifMatrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                exifMatrix.postRotate(90f)
                exifMatrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                exifMatrix.postRotate(270f)
                exifMatrix.postScale(-1f, 1f)
            }
        }

        if (exifMatrix.isIdentity) {
            raw
        } else {
            val oriented = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, exifMatrix, true)
            if (oriented != raw) raw.recycle()
            oriented
        }
    } catch (_: Exception) {
        null
    }
}

private fun rotateBitmap(source: Bitmap, degrees: Float): Bitmap {
    val matrix = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
}

private fun saveExactResolutionCrop(
    source: Bitmap,
    srcLeft: Float,
    srcTop: Float,
    srcWidth: Float,
    srcHeight: Float,
    targetWidth: Int,
    targetHeight: Int,
    destPath: String
): Uri? {
    return try {
        val left = srcLeft.roundToInt().coerceIn(0, (source.width - 1).coerceAtLeast(0))
        val top = srcTop.roundToInt().coerceIn(0, (source.height - 1).coerceAtLeast(0))
        val width = srcWidth.roundToInt().coerceIn(1, (source.width - left).coerceAtLeast(1))
        val height = srcHeight.roundToInt().coerceIn(1, (source.height - top).coerceAtLeast(1))

        val outBitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(outBitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val srcRect = Rect(left, top, left + width, top + height)
        val dstRect = Rect(0, 0, targetWidth, targetHeight)
        canvas.drawBitmap(source, srcRect, dstRect, paint)

        val outFile = File(destPath)
        outFile.parentFile?.mkdirs()
        FileOutputStream(outFile).use { stream ->
            outBitmap.compress(Bitmap.CompressFormat.JPEG, 94, stream)
        }
        outBitmap.recycle()
        Uri.fromFile(outFile)
    } catch (_: Exception) {
        null
    }
}

