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
import androidx.navigation.compose.rememberNavController
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.ui.AnimeViewModel
import org.anibeaver.anibeaver.ui.CommandPalette
import org.anibeaver.anibeaver.ui.EditorSaveResult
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
import org.anibeaver.anibeaver.ui.modals.EditEntryPopup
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

    var showEntryPopup by remember { mutableStateOf(false) }
    var entryPopupForManga by remember { mutableStateOf(false) }
    var showQuickSearch by remember { mutableStateOf(false) }
    var quickSearchForManga by remember { mutableStateOf(false) }
    var quickAddSelection by remember { mutableStateOf<SearchSuggestion?>(null) }
    var showCommandPalette by remember { mutableStateOf(false) }
    var editingEntryId by remember { mutableStateOf<Int?>(null) }
    var editorBase by remember { mutableStateOf<EntryData?>(null) }
    var editorSaving by remember { mutableStateOf(false) }
    var editorSaveResult by remember { mutableStateOf<EditorSaveResult?>(null) }

    fun closeEditor() {
        showEntryPopup = false
        quickAddSelection = null
        editingEntryId = null
        editorBase = null
        editorSaveResult = null
    }

    fun openEditor(forManga: Boolean, entryId: Int? = null, initial: EntryData? = null) {
        if (!sharedAnimeViewModel.libraryCacheAvailable) {
            showAlert(LIBRARY_REFRESH_REQUIRED)
            return
        }
        editingEntryId = entryId
        editorBase = initial
        entryPopupForManga = forManga
        showEntryPopup = true
    }

    fun openQuickSearch(forManga: Boolean) {
        if (!sharedAnimeViewModel.libraryCacheAvailable) {
            showAlert(LIBRARY_REFRESH_REQUIRED)
            return
        }
        quickSearchForManga = forManga
        showQuickSearch = true
    }

    // An outgoing toolbar can still be clicked while NavHost animates it away.
    fun isCurrent(entry: NavBackStackEntry) = navController.currentBackStackEntry === entry

    AniBeaverTheme(darkTheme = darkTheme) {
        Scaffold(
            modifier = commandPaletteShortcutModifier(
                enabled = !showCommandPalette &&
                    (!sharedAnimeViewModel.libraryCacheAvailable || (!showEntryPopup && !showQuickSearch)) &&
                    DialogState.currentDialog == null,
                onOpen = { showCommandPalette = true },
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
                                )
                            }
                            composable(route = Screens.Manga.name) { entry ->
                                EntriesScreen(
                                    forManga = true,
                                    viewModel = sharedAnimeViewModel,
                                    onAddManual = { if (isCurrent(entry)) openEditor(forManga = true) },
                                    onAddFromAniList = { if (isCurrent(entry)) openQuickSearch(forManga = true) },
                                    showAddActions = !showSidebar,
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

            EditEntryPopup(
                show = showEntryPopup && sharedAnimeViewModel.libraryCacheAvailable,
                onDismiss = { if (!editorSaving) closeEditor() },
                onConfirm = { entryData ->
                    if (!editorSaving && editorSaveResult != EditorSaveResult.Conflict) {
                        editorSaving = true
                        editorSaveResult = null
                        val draft = entryData.copy(trackingRevision = editorBase?.trackingRevision)
                        sharedAnimeViewModel.upsertAnimeEntry(editingEntryId, draft) { result ->
                            editorSaving = false
                            editorSaveResult = result
                            if (result == EditorSaveResult.Saved) closeEditor()
                        }
                    }
                },
                forceShowAutofillPopup = quickAddSelection != null,
                alIdToBePassed = quickAddSelection?.id.orEmpty(),
                aniListSearchTitle = quickAddSelection?.title,
                initialValues = editorBase,
                forManga = entryPopupForManga,
                saving = editorSaving,
                saveConflict = editorSaveResult == EditorSaveResult.Conflict,
                saveFailed = editorSaveResult == EditorSaveResult.Failed,
            )

            if (showQuickSearch && sharedAnimeViewModel.libraryCacheAvailable) {
                SearchOverlay(
                    type = if (quickSearchForManga) "MANGA" else "ANIME",
                    onDismiss = { showQuickSearch = false },
                    onSelect = { id, title ->
                        showQuickSearch = false
                        quickAddSelection = SearchSuggestion(id, title)
                        openEditor(quickSearchForManga)
                    }
                )
            }

            DialogPopupHost()
        }

        if (showCommandPalette) {
            CommandPalette(onDismiss = { showCommandPalette = false }) { action ->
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