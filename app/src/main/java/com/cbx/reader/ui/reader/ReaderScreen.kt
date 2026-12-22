package com.cbx.reader.ui.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ScreenLockLandscape
import androidx.compose.material.icons.filled.ScreenLockPortrait
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.ViewDay
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cbx.reader.R
import com.cbx.reader.data.coil.ComicPageRequest
import com.cbx.reader.domain.model.ReadingMode
import com.cbx.reader.ui.theme.CbxBackground
import com.cbx.reader.ui.theme.CbxOnSurface
import com.cbx.reader.ui.theme.CbxSurface
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    onBackClick: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var isCurrentPageZoomed by remember { mutableStateOf(false) }

    // Lock rotation while reading: start in portrait, change only via the rotate button,
    // and restore whatever orientation the activity had when leaving the reader.
    DisposableEffect(activity) {
        val previousOrientation = activity?.requestedOrientation
            ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose {
            activity?.requestedOrientation = previousOrientation
        }
    }

    LaunchedEffect(uiState.orientationMode, activity) {
        activity?.requestedOrientation = when (uiState.orientationMode) {
            ReaderOrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            ReaderOrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
    }

    LaunchedEffect(uiState.readerBrightness, activity) {
        val window = activity?.window ?: return@LaunchedEffect
        val layoutParams = window.attributes
        layoutParams.screenBrightness = uiState.readerBrightness
        window.attributes = layoutParams
    }

    DisposableEffect(activity) {
        onDispose {
            if (activity != null) {
                val window = activity.window
                val layoutParams = window.attributes
                layoutParams.screenBrightness = -1f
                window.attributes = layoutParams
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CbxBackground)
    ) {
        when {
            uiState.isLoading -> {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            }
            uiState.errorMessage != null -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = uiState.errorMessage ?: stringResource(R.string.reader_unknown_error),
                        color = CbxOnSurface,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onBackClick,
                            border = BorderStroke(1.dp, CbxOnSurface.copy(alpha = 0.4f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = CbxOnSurface
                            )
                        ) {
                            Text(stringResource(R.string.action_back))
                        }
                        Button(onClick = { viewModel.retry() }) {
                            Text(stringResource(R.string.action_retry))
                        }
                    }
                }
            }
            uiState.comicUri != null && uiState.totalPages > 0 -> {
                val comicUri = uiState.comicUri!!
                val totalPages = uiState.totalPages

                val pagerState = rememberPagerState(
                    initialPage = uiState.currentPage.coerceIn(0, totalPages - 1),
                    pageCount = { totalPages }
                )
                val listState = rememberLazyListState(
                    initialFirstVisibleItemIndex = uiState.currentPage.coerceIn(0, totalPages - 1)
                )

                // Sync HorizontalPager page changes to ViewModel
                LaunchedEffect(pagerState, uiState.readingMode) {
                    if (uiState.readingMode == ReadingMode.HORIZONTAL) {
                        pagerState.scrollToPage(uiState.currentPage.coerceIn(0, totalPages - 1))
                        snapshotFlow { pagerState.currentPage }
                            .distinctUntilChanged()
                            .collect { page ->
                                isCurrentPageZoomed = false
                                viewModel.onPageChanged(page)
                            }
                    }
                }

                // Sync LazyColumn scroll position to ViewModel
                LaunchedEffect(listState, uiState.readingMode) {
                    if (uiState.readingMode == ReadingMode.WEBTOON) {
                        listState.scrollToItem(uiState.currentPage.coerceIn(0, totalPages - 1))
                        snapshotFlow { listState.firstVisibleItemIndex }
                            .distinctUntilChanged()
                            .collect { page ->
                                viewModel.onPageChanged(page)
                            }
                    }
                }

                Column(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        when (uiState.readingMode) {
                            ReadingMode.HORIZONTAL -> {
                                HorizontalPager(
                                    state = pagerState,
                                    userScrollEnabled = !isCurrentPageZoomed,
                                    beyondViewportPageCount = 1,
                                    modifier = Modifier.fillMaxSize()
                                ) { pageIndex ->
                                    ZoomableComicPage(
                                        request = ComicPageRequest(
                                            comicUri = comicUri,
                                            pageIndex = pageIndex,
                                            fileNameHint = uiState.fileName
                                        ),
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize(),
                                        onCenterTap = { viewModel.toggleHud() },
                                        onZoomChanged = { zoomed ->
                                            if (pageIndex == pagerState.currentPage) {
                                                isCurrentPageZoomed = zoomed
                                            }
                                        }
                                    )
                                }
                            }
                            ReadingMode.WEBTOON -> {
                                LazyColumn(
                                    state = listState,
                                    userScrollEnabled = !isCurrentPageZoomed,
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    items(
                                        count = totalPages,
                                        key = { it }
                                    ) { pageIndex ->
                                        ZoomableComicPage(
                                            request = ComicPageRequest(
                                                comicUri = comicUri,
                                                pageIndex = pageIndex,
                                                fileNameHint = uiState.fileName
                                            ),
                                            contentScale = ContentScale.FillWidth,
                                            modifier = Modifier.fillMaxWidth(),
                                            onCenterTap = { viewModel.toggleHud() },
                                            onZoomChanged = { zoomed ->
                                                isCurrentPageZoomed = zoomed
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        // Top HUD bar + floating brightness control
                        Column(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                        ) {
                    AnimatedVisibility(
                        visible = uiState.isHudVisible,
                        enter = fadeIn() + slideInVertically { -it },
                        exit = fadeOut() + slideOutVertically { -it }
                    ) {
                        TopAppBar(
                            title = {
                                Text(
                                    text = uiState.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            navigationIcon = {
                                IconButton(onClick = onBackClick) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = stringResource(R.string.action_back)
                                    )
                                }
                            },
                            actions = {
                                IconButton(onClick = { viewModel.toggleOrientation() }) {
                                    val (orientationIcon, orientationDescRes) = when (uiState.orientationMode) {
                                        ReaderOrientationMode.PORTRAIT -> {
                                            Icons.Default.ScreenLockPortrait to R.string.reader_orientation_portrait
                                        }
                                        ReaderOrientationMode.LANDSCAPE -> {
                                            Icons.Default.ScreenLockLandscape to R.string.reader_orientation_landscape
                                        }
                                    }
                                    Icon(
                                        imageVector = orientationIcon,
                                        contentDescription = stringResource(orientationDescRes)
                                    )
                                }

                                IconButton(onClick = { viewModel.toggleBrightnessPanel() }) {
                                    Icon(
                                        imageVector = Icons.Default.WbSunny,
                                        contentDescription = stringResource(R.string.reader_brightness_cd),
                                        tint = if (uiState.isBrightnessPanelVisible || uiState.readerBrightness >= 0f) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            CbxOnSurface
                                        }
                                    )
                                }

                                IconButton(onClick = { viewModel.toggleReadingMode() }) {
                                    Icon(
                                        imageVector = if (uiState.readingMode == ReadingMode.HORIZONTAL) {
                                            Icons.Default.ViewDay
                                        } else {
                                            Icons.Default.SwapHoriz
                                        },
                                        contentDescription = stringResource(
                                            if (uiState.readingMode == ReadingMode.HORIZONTAL) {
                                                R.string.reader_switch_to_webtoon
                                            } else {
                                                R.string.reader_switch_to_horizontal
                                            }
                                        )
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = CbxSurface.copy(alpha = 0.90f),
                                titleContentColor = CbxOnSurface,
                                navigationIconContentColor = CbxOnSurface,
                                actionIconContentColor = CbxOnSurface
                            ),
                            modifier = Modifier.statusBarsPadding()
                        )
                    }

                    AnimatedVisibility(
                        visible = uiState.isHudVisible && uiState.isBrightnessPanelVisible,
                        enter = fadeIn() + slideInVertically { -it / 2 },
                        exit = fadeOut() + slideOutVertically { -it / 2 },
                        modifier = Modifier
                            .align(Alignment.End)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        ReaderBrightnessPanel(
                            brightness = uiState.readerBrightness,
                            onBrightnessPreview = { value -> viewModel.previewReaderBrightness(value) },
                            onBrightnessCommit = { value -> viewModel.setReaderBrightness(value) }
                        )
                    }
                }

                        // Bottom HUD slider bar (toggles on center tap)
                        androidx.compose.animation.AnimatedVisibility(
                            visible = uiState.isHudVisible,
                            enter = fadeIn() + slideInVertically { it },
                            exit = fadeOut() + slideOutVertically { it },
                            modifier = Modifier.align(Alignment.BottomCenter)
                        ) {
                            ReaderHudBottomBar(
                                currentPage = uiState.currentPage,
                                totalPages = totalPages,
                                onJumpToPage = { targetPage ->
                                    viewModel.onPageChanged(targetPage)
                                    coroutineScope.launch {
                                        if (uiState.readingMode == ReadingMode.HORIZONTAL) {
                                            pagerState.scrollToPage(targetPage)
                                        } else {
                                            listState.scrollToItem(targetPage)
                                        }
                                    }
                                }
                            )
                        }
                    }

                    // Always-visible minimal - / + page navigation bar
                    PersistentPageNavBar(
                        currentPage = uiState.currentPage,
                        totalPages = totalPages,
                        onPreviousPage = {
                            val target = (uiState.currentPage - 1).coerceAtLeast(0)
                            if (target != uiState.currentPage) {
                                viewModel.onPageChanged(target)
                                coroutineScope.launch {
                                    if (uiState.readingMode == ReadingMode.HORIZONTAL) {
                                        pagerState.animateScrollToPage(target)
                                    } else {
                                        listState.animateScrollToItem(target)
                                    }
                                }
                            }
                        },
                        onNextPage = {
                            val target = (uiState.currentPage + 1).coerceAtMost(totalPages - 1)
                            if (target != uiState.currentPage) {
                                viewModel.onPageChanged(target)
                                coroutineScope.launch {
                                    if (uiState.readingMode == ReadingMode.HORIZONTAL) {
                                        pagerState.animateScrollToPage(target)
                                    } else {
                                        listState.animateScrollToItem(target)
                                    }
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PersistentPageNavBar(
    currentPage: Int,
    totalPages: Int,
    isRtl: Boolean = false,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit
) {
    val leftAction = if (isRtl) onNextPage else onPreviousPage
    val rightAction = if (isRtl) onPreviousPage else onNextPage
    val leftEnabled = if (isRtl) currentPage < totalPages - 1 else currentPage > 0
    val rightEnabled = if (isRtl) currentPage > 0 else currentPage < totalPages - 1

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(CbxSurface)
            .navigationBarsPadding()
            .height(46.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = leftAction,
            enabled = leftEnabled,
            modifier = Modifier.size(width = 72.dp, height = 46.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Remove,
                contentDescription = stringResource(
                    if (isRtl) R.string.reader_next_page else R.string.reader_previous_page
                ),
                tint = CbxOnSurface.copy(alpha = if (leftEnabled) 0.9f else 0.25f),
                modifier = Modifier.size(20.dp)
            )
        }

        IconButton(
            onClick = rightAction,
            enabled = rightEnabled,
            modifier = Modifier.size(width = 72.dp, height = 46.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = stringResource(
                    if (isRtl) R.string.reader_previous_page else R.string.reader_next_page
                ),
                tint = CbxOnSurface.copy(alpha = if (rightEnabled) 0.9f else 0.25f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun ReaderHudBottomBar(
    currentPage: Int,
    totalPages: Int,
    onJumpToPage: (Int) -> Unit
) {
    var sliderValue by remember(currentPage) { mutableFloatStateOf(currentPage.toFloat()) }
    var isDragging by remember { mutableStateOf(false) }

    val displayedPage = if (isDragging) sliderValue.roundToInt() else currentPage

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(CbxSurface.copy(alpha = 0.90f))
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.reader_page_indicator, displayedPage + 1, totalPages),
                color = CbxOnSurface,
                style = MaterialTheme.typography.bodyMedium
            )
        }

        if (totalPages > 1) {
            Slider(
                value = if (isDragging) sliderValue else currentPage.toFloat(),
                onValueChange = { value ->
                    isDragging = true
                    sliderValue = value
                },
                onValueChangeFinished = {
                    val target = sliderValue.roundToInt().coerceIn(0, totalPages - 1)
                    isDragging = false
                    onJumpToPage(target)
                },
                valueRange = 0f..(totalPages - 1).toFloat(),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ReaderBrightnessPanel(
    brightness: Float,
    onBrightnessPreview: (Float) -> Unit,
    onBrightnessCommit: (Float) -> Unit
) {
    val isAuto = brightness < 0f
    var sliderValue by remember(brightness) {
        mutableFloatStateOf(if (isAuto) 0.5f else brightness.coerceIn(0.05f, 1.0f))
    }
    var isDragging by remember { mutableStateOf(false) }

    val activeValue = if (isDragging) {
        sliderValue
    } else if (isAuto) {
        0.5f
    } else {
        brightness.coerceIn(0.05f, 1.0f)
    }
    val valueLabel = if (!isDragging && isAuto) {
        stringResource(R.string.reader_brightness_auto)
    } else {
        stringResource(R.string.reader_brightness_percent, (activeValue * 100).roundToInt())
    }

    Surface(
        color = CbxSurface.copy(alpha = 0.95f),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, CbxOnSurface.copy(alpha = 0.14f)),
        modifier = Modifier.widthIn(min = 240.dp, max = 320.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.WbSunny,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.reader_brightness_label, valueLabel),
                    color = CbxOnSurface,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = {
                        isDragging = false
                        onBrightnessCommit(-1f)
                    },
                    shape = MaterialTheme.shapes.small,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    border = BorderStroke(
                        1.dp,
                        if (isAuto) MaterialTheme.colorScheme.primary else CbxOnSurface.copy(alpha = 0.35f)
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (isAuto) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)
                        } else {
                            Color.Transparent
                        },
                        contentColor = if (isAuto) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            CbxOnSurface
                        }
                    )
                ) {
                    Text(
                        text = stringResource(R.string.reader_brightness_auto),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            Slider(
                value = activeValue,
                onValueChange = { value ->
                    isDragging = true
                    sliderValue = value
                    onBrightnessPreview(value)
                },
                onValueChangeFinished = {
                    val target = sliderValue.coerceIn(0.05f, 1.0f)
                    isDragging = false
                    onBrightnessCommit(target)
                },
                valueRange = 0.05f..1.0f,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
