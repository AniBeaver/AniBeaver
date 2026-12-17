package org.anibeaver.anibeaver


import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.ui.AnimeViewModel
import org.anibeaver.anibeaver.ui.CommandPalette
import org.anibeaver.anibeaver.ui.EntriesScreen
import org.anibeaver.anibeaver.ui.InfoScreen
import org.anibeaver.anibeaver.ui.LIBRARY_REFRESH_REQUIRED
import org.anibeaver.anibeaver.ui.PaletteAction
import org.anibeaver.anibeaver.ui.SettingsScreen
import org.anibeaver.anibeaver.ui.commandPaletteShortcutModifier
import org.anibeaver.anibeaver.ui.components.DialogPopupHost
import org.anibeaver.anibeaver.ui.components.DialogState
import org.anibeaver.anibeaver.ui.components.anilist_searchbar.SearchOverlay
import org.anibeaver.anibeaver.ui.components.anilist_searchbar.SearchSuggestion
import org.anibeaver.anibeaver.ui.components.showAlert
import org.anibeaver.anibeaver.ui.layout.BottomNavBar
import org.anibeaver.anibeaver.ui.layout.Sidebar
import org.anibeaver.anibeaver.ui.modals.EditEntrySessionPopup
import org.anibeaver.anibeaver.ui.modals.EntryEditorSession
import org.anibeaver.anibeaver.ui.theme.AniBeaverTheme
import org.jetbrains.compose.ui.tooling.preview.Preview

@Composable
@Preview
fun App(
    navController: NavHostController? = rememberNavController(),
    darkTheme: Boolean = true,
    activityKiller: () -> Unit,
    windowSizeClass: WindowSizeClass
) {
    if (navController == null) {
        return
    }

    val showSidebar by remember(windowSizeClass) {
        derivedStateOf {
            windowSizeClass.widthSizeClass > WindowWidthSizeClass.Compact
        }
    }

    val paddingValues by remember(showSidebar) {
        derivedStateOf {
            if (showSidebar) {
                PaddingValues(horizontal = 32.dp, vertical = 24.dp)
            } else {
                PaddingValues(horizontal = 16.dp, vertical = 24.dp)
            }
        }
    }

    // On app start, populate the EntryController with the entries from the database
    // While our app is open, the EntryController is the source of truth for entries
    remember { AppViewModel() }
    val sharedAnimeViewModel: AnimeViewModel = remember { AnimeViewModel() }

    var activeEditor by remember { mutableStateOf<EntryEditorSession?>(null) }
    var quickSearch by remember { mutableStateOf<EntryQuickSearch?>(null) }
    var showCommandPalette by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { activeEditor = null; quickSearch = null; showCommandPalette = false } }

    fun openEditor(
        forManga: Boolean,
        entryId: Int? = null,
        initial: EntryData? = null,
        quickAdd: SearchSuggestion? = null,
    ) {
        if (activeEditor != null || quickSearch != null || showCommandPalette) return
        if (!sharedAnimeViewModel.libraryCacheAvailable) {
            showAlert(LIBRARY_REFRESH_REQUIRED)
            return
        }
        activeEditor = EntryEditorSession(forManga, entryId, initial, quickAdd)
    }

    fun openQuickSearch(forManga: Boolean) {
        if (activeEditor != null || quickSearch != null || showCommandPalette) return
        if (!sharedAnimeViewModel.libraryCacheAvailable) {
            showAlert(LIBRARY_REFRESH_REQUIRED)
            return
        }
        quickSearch = EntryQuickSearch(forManga)
    }

    val destination by navController.currentBackStackEntryAsState()
    // Track the observable destination for rendering, but check the live entry for next-frame races.
    fun isCurrent(entry: NavBackStackEntry) = destination === entry && navController.currentBackStackEntry === entry
    fun canOpenCardEditor() = activeEditor == null && quickSearch == null && !showCommandPalette

    AniBeaverTheme(darkTheme = darkTheme) {
        Scaffold(
            modifier = commandPaletteShortcutModifier(
                enabled = !showCommandPalette &&
                    (!sharedAnimeViewModel.libraryCacheAvailable || canOpenCardEditor()) &&
                    DialogState.currentDialog == null,
                onOpen = {
                    if (!sharedAnimeViewModel.libraryCacheAvailable || canOpenCardEditor()) {
                        showCommandPalette = true
                    }
                },
            ),
        ) { padding ->
            Row {
                if (showSidebar) {
                    Sidebar(
                        navController,
                        onCreateEntry = { forManga -> openEditor(forManga) },
                        onQuickSearch = { forManga, _ -> openQuickSearch(forManga) }
                    )
                }

                Column(
                    modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Box(modifier = Modifier.weight(1f).padding(padding)) {
                        NavHost(
                            navController = navController, startDestination = Screens.Anime.name, enterTransition = {
                                slideIntoContainer(
                                    AnimatedContentTransitionScope.SlideDirection.Start, tween(700)
                                )
                            }, exitTransition = {
                                slideOutOfContainer(
                                    AnimatedContentTransitionScope.SlideDirection.Start, tween(700)
                                )
                            }, popEnterTransition = {
                                slideIntoContainer(
                                    AnimatedContentTransitionScope.SlideDirection.End, tween(700)
                                )
                            }, popExitTransition = {
                                slideOutOfContainer(
                                    AnimatedContentTransitionScope.SlideDirection.End, tween(700)
                                )
                            }, modifier = Modifier.fillMaxSize()
                        ) {
//                            composable(route = Screens.Home.name) {
//                                HomeScreen(navController, sharedAnimeViewModel)
//                            }
                            composable(route = Screens.Anime.name) { entry ->
                                EntriesScreen(
                                    forManga = false,
                                    viewModel = sharedAnimeViewModel,
                                    onAddManual = { if (isCurrent(entry)) openEditor(forManga = false) },
                                    onAddFromAniList = { if (isCurrent(entry)) openQuickSearch(forManga = false) },
                                    showAddActions = !showSidebar,
                                    isCurrentDestination = { isCurrent(entry) },
                                    canOpenEditor = ::canOpenCardEditor,
                                )
                            }
                            composable(route = Screens.Manga.name) { entry ->
                                EntriesScreen(
                                    forManga = true,
                                    viewModel = sharedAnimeViewModel,
                                    onAddManual = { if (isCurrent(entry)) openEditor(forManga = true) },
                                    onAddFromAniList = { if (isCurrent(entry)) openQuickSearch(forManga = true) },
                                    showAddActions = !showSidebar,
                                    isCurrentDestination = { isCurrent(entry) },
                                    canOpenEditor = ::canOpenCardEditor,
                                )
                            }
                            composable(route = Screens.Info.name) {
                                Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                    InfoScreen(paddingValues)
                                }
                            }
                            composable(route = Screens.Settings.name) {
                                Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                    SettingsScreen(sharedAnimeViewModel)
                                }
                            }
//                            composable(route = Screens.Account.name) {
//                                AccountScreen(paddingValues, windowSizeClass)
//                            }
                        }
                    }

                    if (!showSidebar) {
                        Box(
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            BottomNavBar(navController)
                        }
                    }
                }
            }

            activeEditor?.takeIf { sharedAnimeViewModel.libraryCacheAvailable }?.let { editor ->
                EditEntrySessionPopup(
                    editor, sharedAnimeViewModel,
                    isCurrent = { activeEditor === editor },
                    onClose = { activeEditor = null },
                )
            }

            quickSearch?.takeIf { sharedAnimeViewModel.libraryCacheAvailable }?.let { search ->
                SearchOverlay(
                    type = if (search.forManga) "MANGA" else "ANIME",
                    onDismiss = { if (quickSearch === search) quickSearch = null },
                    onSelect = { id, title ->
                        if (quickSearch === search) {
                            quickSearch = null
                            openEditor(search.forManga, quickAdd = SearchSuggestion(id, title))
                        }
                    }
                )
            }

            DialogPopupHost()
        }

        if (showCommandPalette) {
            CommandPalette(onDismiss = { showCommandPalette = false }) action@{ action ->
                if (!showCommandPalette) return@action
                showCommandPalette = false
                when (action) {
                    is PaletteAction.Navigate -> if (navController.currentDestination?.route != action.screen.name) {
                        navController.navigate(action.screen.name)
                    }
                    is PaletteAction.Add -> openEditor(action.forManga)
                    is PaletteAction.Edit -> EntriesController.getEntryDataById(action.id)?.let { initial ->
                        openEditor(initial.type == EntryType.Manga, action.id, initial)
                    }
                }
            }
        }
    }
}

private class EntryQuickSearch(val forManga: Boolean)