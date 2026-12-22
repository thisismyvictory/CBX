package com.cbx.reader.ui.reader

import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.cbx.reader.R
import com.cbx.reader.data.coil.ComicPageRequest
import com.cbx.reader.ui.theme.CbxSpacing

/**
 * Displays a single comic page with pinch-to-zoom, double-tap zoom, pan when zoomed,
 * center single-tap to toggle the reader HUD, and per-page loading/error states.
 * Single-finger swipes pass through to the parent pager/list when not zoomed.
 */
@Composable
fun ZoomableComicPage(
    request: ComicPageRequest,
    contentScale: ContentScale,
    modifier: Modifier = Modifier,
    onCenterTap: () -> Unit,
    onZoomChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var scale by remember(request.comicUri, request.pageIndex) { mutableFloatStateOf(1f) }
    var offset by remember(request.comicUri, request.pageIndex) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var retryAttempt by remember(request.comicUri, request.pageIndex) { mutableIntStateOf(0) }

    val isWebtoon = contentScale == ContentScale.FillWidth
    val placeholderModifier = if (isWebtoon) {
        Modifier
            .fillMaxWidth()
            .heightIn(min = 320.dp)
    } else {
        Modifier.fillMaxSize()
    }

    LaunchedEffect(scale) {
        onZoomChanged(scale > 1.01f)
    }

    fun clampOffset(target: Offset, targetScale: Float): Offset {
        if (targetScale <= 1f || containerSize == IntSize.Zero) return Offset.Zero
        val maxX = (containerSize.width * (targetScale - 1f)) / 2f
        val maxY = (containerSize.height * (targetScale - 1f)) / 2f
        return Offset(
            x = target.x.coerceIn(-maxX, maxX),
            y = target.y.coerceIn(-maxY, maxY)
        )
    }

    Box(
        modifier = modifier
            .onSizeChanged { containerSize = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        if (scale > 1.01f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val targetScale = 2.5f
                            val centerX = containerSize.width / 2f
                            val centerY = containerSize.height / 2f
                            val rawOffset = Offset(
                                x = (centerX - tapOffset.x) * (targetScale - 1f),
                                y = (centerY - tapOffset.y) * (targetScale - 1f)
                            )
                            scale = targetScale
                            offset = clampOffset(rawOffset, targetScale)
                        }
                    },
                    onTap = { tapOffset ->
                        val width = containerSize.width.toFloat()
                        if (width <= 0f || (tapOffset.x / width) in 0.2f..0.8f) {
                            onCenterTap()
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        if (pointerCount >= 2 || scale > 1.01f) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()

                            if (pointerCount >= 2 || panChange != Offset.Zero) {
                                val newScale = (scale * zoomChange).coerceIn(1f, 4f)
                                val newOffset = if (newScale > 1.01f) {
                                    clampOffset(offset + panChange, newScale)
                                } else {
                                    Offset.Zero
                                }
                                scale = newScale
                                offset = newOffset

                                event.changes.forEach { change ->
                                    if (change.positionChanged()) {
                                        change.consume()
                                    }
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val configuration = LocalConfiguration.current
        val density = LocalDensity.current
        val targetWidthPx = remember(configuration.screenWidthDp, density.density) {
            with(density) { configuration.screenWidthDp.dp.roundToPx() }.coerceIn(480, 1600)
        }
        val targetHeightPx = remember(configuration.screenHeightDp, targetWidthPx, density.density, isWebtoon) {
            val screenH = with(density) { configuration.screenHeightDp.dp.roundToPx() }.coerceIn(720, 2560)
            if (isWebtoon) (targetWidthPx * 3).coerceAtMost(3200) else screenH
        }

        val imageModel = remember(request, retryAttempt, isWebtoon, targetWidthPx, targetHeightPx) {
            var loadStartMs = 0L
            ImageRequest.Builder(context)
                .data(request)
                .size(targetWidthPx, targetHeightPx)
                // Software bitmaps: avoids black frames with hardware bitmaps under graphicsLayer zoom/pan.
                .allowHardware(false)
                .setParameter("cbx_retry", retryAttempt)
                .precision(Precision.INEXACT)
                .listener(
                    onStart = {
                        loadStartMs = System.currentTimeMillis()
                        Log.d("CBX_READER", "Coil start pág=${request.pageIndex} (${targetWidthPx}x${targetHeightPx})")
                    },
                    onSuccess = { _, result ->
                        val elapsed = System.currentTimeMillis() - loadStartMs
                        Log.d(
                            "CBX_READER",
                            "Coil ok pág=${request.pageIndex} source=${result.dataSource} en ${elapsed}ms"
                        )
                    },
                    onError = { _, result ->
                        val elapsed = System.currentTimeMillis() - loadStartMs
                        val t = result.throwable
                        val ext = request.fileNameHint?.substringAfterLast('.', "")?.lowercase().orEmpty()
                        val hint = if (t is OutOfMemoryError || t.message?.contains("too large", true) == true) {
                            " [MEMORIA/TEXTURA: bitmap demasiado grande para ${targetWidthPx}x${targetHeightPx}]"
                        } else {
                            ""
                        }
                        Log.e(
                            "CBX_READER",
                            "Coil error pág=${request.pageIndex} ext=.$ext en ${elapsed}ms: " +
                                "${t.javaClass.name}: ${t.message}$hint",
                            t
                        )
                    }
                )
                .build()
        }

        SubcomposeAsyncImage(
            model = imageModel,
            contentDescription = stringResource(R.string.reader_page_content_description, request.pageIndex + 1),
            contentScale = contentScale,
            loading = {
                Box(
                    modifier = placeholderModifier,
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            },
            error = {
                Box(
                    modifier = placeholderModifier.padding(CbxSpacing.lg),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(CbxSpacing.md)
                    ) {
                        Icon(
                            imageVector = Icons.Default.BrokenImage,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.6f),
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = stringResource(R.string.reader_page_load_error, request.pageIndex + 1),
                            color = Color.White.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center
                        )
                        OutlinedButton(
                            onClick = { retryAttempt++ },
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = Color.White
                            )
                        ) {
                            Text(stringResource(R.string.action_retry))
                        }
                    }
                }
            },
            modifier = Modifier
                .then(
                    if (isWebtoon) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier.fillMaxSize()
                    }
                )
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
        )
    }
}
