package com.cbx.reader.ui.navigation

import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.cbx.reader.CbxApplication
import com.cbx.reader.R
import com.cbx.reader.ui.history.HistoryScreen
import com.cbx.reader.ui.history.HistoryViewModel
import com.cbx.reader.ui.library.LibraryScreen
import com.cbx.reader.ui.library.LibraryViewModel
import com.cbx.reader.ui.reader.ReaderScreen
import com.cbx.reader.ui.reader.ReaderViewModel
import com.cbx.reader.ui.settings.SettingsScreen
import com.cbx.reader.ui.settings.SettingsViewModel

private object Routes {
    const val LIBRARY = "library"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    const val READER = "reader/{comicUri}"

    fun reader(uri: Uri): String {
        val encoded = Base64.encodeToString(
            uri.toString().toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return "reader/$encoded"
    }
}

private data class BottomTab(
    val route: String,
    @StringRes val labelRes: Int,
    val icon: ImageVector
)

private val bottomTabs = listOf(
    BottomTab(Routes.LIBRARY, R.string.nav_library, Icons.Default.CollectionsBookmark),
    BottomTab(Routes.HISTORY, R.string.nav_history, Icons.Default.History),
    BottomTab(Routes.SETTINGS, R.string.nav_settings, Icons.Default.Settings)
)

@Composable
fun CbxNavGraph() {
    val navController = rememberNavController()
    val app = LocalContext.current.applicationContext as CbxApplication
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = currentRoute in setOf(Routes.LIBRARY, Routes.HISTORY, Routes.SETTINGS)

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    bottomTabs.forEach { tab ->
                        NavigationBarItem(
                            selected = currentRoute == tab.route,
                            onClick = {
                                navController.navigate(tab.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = stringResource(tab.labelRes)
                                )
                            },
                            label = { Text(stringResource(tab.labelRes)) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = if (showBottomBar) {
                Modifier.padding(bottom = innerPadding.calculateBottomPadding())
            } else {
                Modifier
            }
        ) {
            NavHost(
                navController = navController,
                startDestination = Routes.LIBRARY
            ) {
                composable(Routes.LIBRARY) {
                    val libraryViewModel: LibraryViewModel = viewModel(
                        factory = LibraryViewModel.Factory(app.comicRepository)
                    )
                    LibraryScreen(
                        viewModel = libraryViewModel,
                        onComicClick = { uri ->
                            navController.navigate(Routes.reader(uri))
                        }
                    )
                }

                composable(Routes.HISTORY) {
                    val historyViewModel: HistoryViewModel = viewModel(
                        factory = HistoryViewModel.Factory(app.comicRepository)
                    )
                    HistoryScreen(
                        viewModel = historyViewModel,
                        onHistoryClick = { uri ->
                            navController.navigate(Routes.reader(uri))
                        }
                    )
                }

                composable(Routes.SETTINGS) {
                    val settingsViewModel: SettingsViewModel = viewModel(
                        factory = SettingsViewModel.Factory(app.comicRepository)
                    )
                    SettingsScreen(viewModel = settingsViewModel)
                }

                composable(
                    route = Routes.READER,
                    arguments = listOf(
                        navArgument("comicUri") { type = NavType.StringType }
                    )
                ) { backStackEntry ->
                    val encodedUri = backStackEntry.arguments?.getString("comicUri") ?: return@composable
                    val decodedString = String(
                        Base64.decode(encodedUri, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
                        Charsets.UTF_8
                    )
                    val comicUri = Uri.parse(decodedString)

                    val readerViewModel: ReaderViewModel = viewModel(
                        factory = ReaderViewModel.Factory(
                            comicUri = comicUri,
                            repository = app.comicRepository,
                            readerFactory = app.readerFactory,
                            onReaderClosed = { app.pruneComicPagesAsync() },
                            onPrefetchPages = { uri, fileName, pages, mode ->
                                app.prefetchComicPages(uri, fileName, pages, mode)
                            }
                        )
                    )
                    ReaderScreen(
                        viewModel = readerViewModel,
                        onBackClick = { navController.popBackStack() }
                    )
                }
            }
        }
    }
}
