package com.cbx.reader.ui.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.cbx.reader.R
import com.cbx.reader.data.archive.ArchiveCacheManager
import com.cbx.reader.data.coil.ComicPageRequest
import com.cbx.reader.domain.model.Comic
import com.cbx.reader.ui.theme.CbxSpacing
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onComicClick: (Uri) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showFabMenu by remember { mutableStateOf(false) }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            Log.d("CBX_SCAN", "Carpeta seleccionada desde ACTION_OPEN_DOCUMENT_TREE: $uri")
            takePersistableTreePermission(context, uri)
            viewModel.onFolderSelected(uri)
        } else {
            Log.d("CBX_SCAN", "Selección de carpeta cancelada (uri == null)")
        }
    }

    LaunchedEffect(uiState.errorMessage) {
        val message = uiState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearError()
    }

    BackHandler(
        enabled = uiState.selectedTab == LibraryTab.DIRECTORIES || uiState.currentPath.isNotEmpty()
    ) {
        if (uiState.selectedTab == LibraryTab.DIRECTORIES) {
            viewModel.selectTab(LibraryTab.LIBRARY)
        } else {
            viewModel.navigateUp()
        }
    }

    val pendingBundle = uiState.pendingBundleComic
    if (pendingBundle != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissBundleDialog() },
            title = { Text(pendingBundle.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.library_bundle_prompt))
                    Button(
                        onClick = { viewModel.extractBundleToTemp() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.library_extract_temp_and_read))
                    }
                    OutlinedButton(
                        onClick = { viewModel.extractBundleToCurrentFolder() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.library_extract_to_current_folder))
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { viewModel.dismissBundleDialog() }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (uiState.isExtracting) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.library_extracting_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(
                        progress = { uiState.extractionProgress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = stringResource(
                            R.string.library_extract_progress_percent,
                            (uiState.extractionProgress * 100).toInt()
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {}
        )
    }

    val extractedList = uiState.extractedTempComics
    if (extractedList != null) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissExtractedList() },
            title = { Text(stringResource(R.string.library_extracted_comics_title)) },
            text = {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(extractedList, key = { it.uri.toString() }) { item ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.dismissExtractedList()
                                    onComicClick(item.uri)
                                },
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.MenuBook,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissExtractedList() }) {
                    Text(stringResource(R.string.action_close))
                }
            }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    val titleText = if (uiState.currentPath.isEmpty()) {
                        stringResource(R.string.app_name)
                    } else {
                        uiState.currentPath.substringAfterLast('/')
                    }
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    if (uiState.currentPath.isNotEmpty()) {
                        IconButton(onClick = { viewModel.navigateUp() }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.library_previous_folder)
                            )
                        }
                    }
                },
                actions = {
                    if (uiState.hasFolderSelected) {
                        IconButton(
                            onClick = { viewModel.rescanFolder() },
                            enabled = !uiState.isScanning
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.library_rescan_folder)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        },
        floatingActionButton = {
            Box {
                FloatingActionButton(
                    onClick = {
                        if (uiState.hasFolderSelected) {
                            showFabMenu = true
                        } else {
                            folderPickerLauncher.launch(null)
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = stringResource(R.string.library_add_or_rescan)
                    )
                }

                DropdownMenu(
                    expanded = showFabMenu,
                    onDismissRequest = { showFabMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.library_select_folder)) },
                        leadingIcon = {
                            Icon(Icons.Default.FolderOpen, contentDescription = null)
                        },
                        onClick = {
                            showFabMenu = false
                            folderPickerLauncher.launch(null)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.library_rescan_folder)) },
                        leadingIcon = {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                        },
                        enabled = !uiState.isScanning,
                        onClick = {
                            showFabMenu = false
                            viewModel.rescanFolder()
                        }
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (uiState.isScanning) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (uiState.hasFolderSelected) {
                AddressBar(
                    rootName = uiState.rootFolderName,
                    currentPath = uiState.currentPath,
                    onSegmentClick = { targetPath -> viewModel.openFolder(targetPath) },
                    onNavigateUp = { viewModel.navigateUp() }
                )

                LibrarySectionTabs(
                    selectedTab = uiState.selectedTab,
                    onSelectTab = { tab -> viewModel.selectTab(tab) }
                )
            }

            when {
                uiState.folderAccessError != null -> {
                    FolderPermissionLostState(
                        reason = uiState.folderAccessError
                            ?: stringResource(R.string.library_permission_lost_default),
                        onReauthorize = { folderPickerLauncher.launch(null) }
                    )
                }

                !uiState.hasFolderSelected -> {
                    EmptyLibraryState(
                        hasFolderSelected = false,
                        canNavigateUp = false,
                        onSelectFolder = { folderPickerLauncher.launch(null) },
                        onRescan = { viewModel.rescanFolder() },
                        onNavigateUp = { }
                    )
                }

                uiState.selectedTab == LibraryTab.DIRECTORIES -> {
                    DirectoriesTabContent(
                        directories = uiState.allDirectories,
                        rootFolderName = uiState.rootFolderName,
                        currentPath = uiState.currentPath,
                        isScanning = uiState.isScanning,
                        onDirectoryClick = { path -> viewModel.openFolder(path) },
                        onSelectRootFolder = { folderPickerLauncher.launch(null) },
                        onRescan = { viewModel.rescanFolder() }
                    )
                }

                uiState.subfolders.isEmpty() && uiState.comics.isEmpty() && !uiState.isScanning -> {
                    EmptyLibraryState(
                        hasFolderSelected = true,
                        canNavigateUp = uiState.currentPath.isNotEmpty(),
                        onSelectFolder = { folderPickerLauncher.launch(null) },
                        onRescan = { viewModel.rescanFolder() },
                        onNavigateUp = { viewModel.navigateUp() }
                    )
                }

                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 144.dp),
                        contentPadding = PaddingValues(CbxSpacing.md),
                        horizontalArrangement = Arrangement.spacedBy(CbxSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(CbxSpacing.lg),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(
                            items = uiState.subfolders,
                            key = { "folder:${it.fullRelativePath}" },
                            span = { GridItemSpan(maxLineSpan) }
                        ) { folder ->
                            FolderListRow(
                                folder = folder,
                                onClick = { viewModel.openFolder(folder.fullRelativePath) }
                            )
                        }

                        items(
                            items = uiState.comics,
                            key = { it.uri.toString() }
                        ) { comic ->
                            ComicGridCard(
                                comic = comic,
                                onClick = { viewModel.onComicClicked(comic, onComicClick) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddressBar(
    rootName: String,
    currentPath: String,
    onSegmentClick: (String) -> Unit,
    onNavigateUp: () -> Unit
) {
    val segments = remember(currentPath) {
        if (currentPath.isEmpty()) emptyList() else currentPath.split('/')
    }
    val listState = rememberLazyListState()

    LaunchedEffect(currentPath) {
        val lastIndex = segments.size
        if (lastIndex >= 0) {
            listState.animateScrollToItem(lastIndex)
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary
                )

                LazyRow(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    item(key = "root") {
                        val isAtRoot = currentPath.isEmpty()
                        Text(
                            text = rootName,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isAtRoot) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isAtRoot) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                            },
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onSegmentClick("") }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        )
                    }

                    itemsIndexed(segments) { index, segment ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "/",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                            )
                            val targetPath = segments.take(index + 1).joinToString("/")
                            val isLast = index == segments.lastIndex
                            Text(
                                text = segment,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (isLast) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onSegmentClick(targetPath) }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                if (currentPath.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.small)
                            .clickable(onClick = onNavigateUp)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowUpward,
                            contentDescription = stringResource(R.string.library_go_up_level),
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.library_go_up),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibrarySectionTabs(
    selectedTab: LibraryTab,
    onSelectTab: (LibraryTab) -> Unit
) {
    PrimaryTabRow(
        selectedTabIndex = if (selectedTab == LibraryTab.LIBRARY) 0 else 1,
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.primary
    ) {
        Tab(
            selected = selectedTab == LibraryTab.LIBRARY,
            onClick = { onSelectTab(LibraryTab.LIBRARY) },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CollectionsBookmark,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(stringResource(R.string.library_tab_library))
                }
            }
        )
        Tab(
            selected = selectedTab == LibraryTab.DIRECTORIES,
            onClick = { onSelectTab(LibraryTab.DIRECTORIES) },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(stringResource(R.string.library_tab_directories))
                }
            }
        )
    }
}

@Composable
private fun DirectoriesTabContent(
    directories: List<LibraryFolder>,
    rootFolderName: String,
    currentPath: String,
    isScanning: Boolean,
    onDirectoryClick: (String) -> Unit,
    onSelectRootFolder: () -> Unit,
    onRescan: () -> Unit
) {
    if (directories.isEmpty() && !isScanning) {
        EmptyLibraryState(
            hasFolderSelected = true,
            canNavigateUp = false,
            onSelectFolder = onSelectRootFolder,
            onRescan = onRescan,
            onNavigateUp = { }
        )
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(vertical = CbxSpacing.sm),
        modifier = Modifier.fillMaxSize()
    ) {
        items(
            items = directories,
            key = { "dir:${it.fullRelativePath}" }
        ) { folder ->
            val depth = if (folder.fullRelativePath.isEmpty()) {
                0
            } else {
                folder.fullRelativePath.count { it == '/' } + 1
            }
            val displayPath = if (folder.fullRelativePath.isEmpty()) {
                stringResource(R.string.library_root_suffix, rootFolderName)
            } else {
                "$rootFolderName / ${folder.fullRelativePath.replace("/", " / ")}"
            }
            val isSelected = folder.fullRelativePath == currentPath

            DirectoryExplorerRow(
                folder = folder,
                subtitle = displayPath,
                depth = depth,
                isSelected = isSelected,
                onClick = { onDirectoryClick(folder.fullRelativePath) }
            )
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f)
            )
        }
    }
}

@Composable
private fun DirectoryExplorerRow(
    folder: LibraryFolder,
    subtitle: String,
    depth: Int,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val startIndent = (depth.coerceAtMost(4) * 12).dp
    val rowBackground = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.background
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBackground)
            .clickable(onClick = onClick)
            .padding(
                start = CbxSpacing.lg + startIndent,
                end = CbxSpacing.lg,
                top = CbxSpacing.md,
                bottom = CbxSpacing.md
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CbxSpacing.md)
    ) {
        Icon(
            imageVector = if (isSelected) Icons.Default.FolderOpen else Icons.Default.Folder,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = folder.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val countLabel = if (folder.comicCount == 1) {
                stringResource(R.string.library_comic_count_singular)
            } else {
                stringResource(R.string.library_comic_count_plural, folder.comicCount)
            }
            Text(
                text = stringResource(R.string.library_directory_subtitle_format, subtitle, countLabel),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = if (isSelected) Icons.Default.Check else Icons.Default.ChevronRight,
            contentDescription = null,
            tint = if (isSelected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}

@Composable
private fun FolderListRow(
    folder: LibraryFolder,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .clickable(onClick = onClick)
            .padding(horizontal = CbxSpacing.md, vertical = CbxSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CbxSpacing.md)
    ) {
        Icon(
            imageVector = Icons.Default.Folder,
            contentDescription = null,
            modifier = Modifier.size(26.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = folder.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val countLabel = if (folder.comicCount == 1) {
                stringResource(R.string.library_comic_count_singular)
            } else {
                stringResource(R.string.library_comic_count_plural, folder.comicCount)
            }
            Text(
                text = countLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ComicGridCard(
    comic: Comic,
    onClick: () -> Unit
) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
                    shape = MaterialTheme.shapes.small
                ),
            contentAlignment = Alignment.Center
        ) {
            if (comic.isBundle) {
                Icon(
                    imageVector = Icons.Default.FolderZip,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(CbxSpacing.xs),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = stringResource(R.string.library_collection_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = CbxSpacing.sm, vertical = CbxSpacing.xs)
                    )
                }
            } else {
                val cachedThumb = remember(comic.uri) {
                    File(
                        context.cacheDir,
                        "thumbnails/${ArchiveCacheManager.sha256Short(comic.uri.toString())}.jpg"
                    ).takeIf { it.exists() && it.length() > 0L }
                }
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(
                            cachedThumb ?: ComicPageRequest(
                                comicUri = comic.uri,
                                pageIndex = 0,
                                fileNameHint = comic.fileName,
                                isCover = true
                            )
                        )
                        .crossfade(true)
                        .size(400, 600)
                        .build(),
                    contentDescription = comic.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        Column(
            modifier = Modifier.padding(top = CbxSpacing.sm, bottom = CbxSpacing.xs)
        ) {
            Text(
                text = comic.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                minLines = 2
            )

            Spacer(modifier = Modifier.height(CbxSpacing.xs))

            if (comic.isBundle) {
                Text(
                    text = stringResource(R.string.library_collection_compressed),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                LinearProgressIndicator(
                    progress = { comic.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(MaterialTheme.shapes.small),
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )

                Spacer(modifier = Modifier.height(CbxSpacing.xs))

                if (comic.totalPages > 0) {
                    val currentDisplay = (comic.lastReadPage + 1).coerceAtMost(comic.totalPages)
                    Text(
                        text = stringResource(R.string.library_pages_progress, currentDisplay, comic.totalPages),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = stringResource(R.string.library_tap_to_open),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun FolderPermissionLostState(
    reason: String,
    onReauthorize: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(CbxSpacing.xl),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CbxSpacing.md)
        ) {
            Icon(
                imageVector = Icons.Default.FolderOpen,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.error
            )
            Text(
                text = stringResource(R.string.library_permission_lost_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center
            )
            Text(
                text = reason,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(CbxSpacing.xs))
            Button(
                onClick = onReauthorize,
                shape = MaterialTheme.shapes.small
            ) {
                Icon(
                    imageVector = Icons.Default.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.size(CbxSpacing.sm))
                Text(stringResource(R.string.library_reauthorize_folder))
            }
        }
    }
}

@Composable
private fun EmptyLibraryState(
    hasFolderSelected: Boolean,
    canNavigateUp: Boolean,
    onSelectFolder: () -> Unit,
    onRescan: () -> Unit,
    onNavigateUp: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.MenuBook,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = when {
                    canNavigateUp -> stringResource(R.string.library_empty_subfolder_title)
                    hasFolderSelected -> stringResource(R.string.library_empty_folder_title)
                    else -> stringResource(R.string.library_empty_title)
                },
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center
            )
            Text(
                text = when {
                    canNavigateUp -> stringResource(R.string.library_empty_subfolder_subtitle)
                    hasFolderSelected -> stringResource(R.string.library_empty_folder_subtitle)
                    else -> stringResource(R.string.library_empty_subtitle)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(CbxSpacing.xs))
            if (canNavigateUp) {
                Button(onClick = onNavigateUp) {
                    Icon(
                        imageVector = Icons.Default.ArrowUpward,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.size(CbxSpacing.sm))
                    Text(stringResource(R.string.library_go_up_level))
                }
            } else {
                Button(onClick = onSelectFolder) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.size(CbxSpacing.sm))
                    Text(
                        stringResource(
                            if (hasFolderSelected) R.string.library_change_folder else R.string.library_select_folder
                        )
                    )
                }
                if (hasFolderSelected) {
                    Button(onClick = onRescan) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(CbxSpacing.sm))
                        Text(stringResource(R.string.library_rescan))
                    }
                }
            }
        }
    }
}

private fun takePersistableTreePermission(context: Context, uri: Uri) {
    val contentResolver = context.contentResolver
    try {
        contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION
        )
        Log.d("CBX_SCAN", "Permiso persistente READ otorgado para $uri")
    } catch (e: Exception) {
        Log.e("CBX_SCAN", "Error tomando permiso persistente READ para $uri", e)
    }

    try {
        contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        Log.d("CBX_SCAN", "Permiso persistente READ | WRITE otorgado para $uri")
    } catch (_: Exception) {
        // Algunos proveedores solo otorgan lectura; READ ya fue tomado arriba
    }
}
