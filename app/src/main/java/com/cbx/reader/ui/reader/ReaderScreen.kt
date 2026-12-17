package com.cbx.reader.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.ViewDay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cbx.reader.data.coil.ComicPageRequest
import com.cbx.reader.domain.model.ReadingMode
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
    var isCurrentPageZoomed by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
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
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = uiState.errorMessage ?: "Error desconocido",
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium
                    )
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

                // Top HUD bar
                AnimatedVisibility(
                    visible = uiState.isHudVisible,
                    enter = fadeIn() + slideInVertically { -it },
                    exit = fadeOut() + slideOutVertically { -it },
                    modifier = Modifier.align(Alignment.TopCenter)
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
                                    contentDescription = "Volver"
                                )
                            }
                        },
                        actions = {
                            IconButton(onClick = { viewModel.toggleReadingMode() }) {
                                Icon(
                                    imageVector = if (uiState.readingMode == ReadingMode.HORIZONTAL) {
                                        Icons.Default.ViewDay
                                    } else {
                                        Icons.Default.SwapHoriz
                                    },
                                    contentDescription = if (uiState.readingMode == ReadingMode.HORIZONTAL) {
                                        "Cambiar a modo Webtoon"
                                    } else {
                                        "Cambiar a modo horizontal"
                                    }
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Black.copy(alpha = 0.80f),
                            titleContentColor = Color.White,
                            navigationIconContentColor = Color.White,
                            actionIconContentColor = Color.White
                        ),
                        modifier = Modifier.statusBarsPadding()
                    )
                }

                // Bottom HUD bar with page slider
                AnimatedVisibility(
                    visible = uiState.isHudVisible,
                    enter = fadeIn() + slideInVertically { it },
                    exit = fadeOut() + slideOutVertically { it },
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    ReaderBottomBar(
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
        }
    }
}

@Composable
private fun ReaderBottomBar(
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
            .background(Color.Black.copy(alpha = 0.80f))
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Página ${displayedPage + 1} / $totalPages",
                color = Color.White,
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
