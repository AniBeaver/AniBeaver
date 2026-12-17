@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package org.anibeaver.anibeaver.ui

import androidx.compose.runtime.*
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.room.RoomDatabase
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import io.github.vinceglb.filekit.FileKit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.anibeaver.anibeaver.api.ApiHandler
import org.anibeaver.anibeaver.api.DesktopApiAuthorizationHandler
import org.anibeaver.anibeaver.api.withLookup
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.Settings
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.core.datastructures.Art
import org.anibeaver.anibeaver.core.datastructures.Reference
import org.anibeaver.anibeaver.core.datastructures.ReleaseSchedule
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.entities.TagEntity
import org.anibeaver.anibeaver.db.entities.toReference
import org.anibeaver.anibeaver.db.getRoomDatabase
import org.anibeaver.anibeaver.db.saveEditorEntry
import org.anibeaver.anibeaver.ui.components.DialogPopupHost
import org.anibeaver.anibeaver.ui.components.DialogState
import org.anibeaver.anibeaver.ui.modals.EditEntryPopup
import org.anibeaver.anibeaver.ui.theme.AniBeaverTheme
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.*

class EditEntryPopupLayoutTest {
    @Test
    fun saveWaitsForSelectedArtworkAndDoesNotAutoSubmit() {
        val selection = CompletableDeferred<Art?>()
        val artwork = Art("custom", "fixture.png")
        withEditor(600, 600, chooseArtwork = { selection.await() }) {
            chooseCover()
            trySaveWhileArtworkPending()
            assertNull(saved, "Save must not submit an older artwork value while the picker is pending")
            selection.complete(artwork)
            render()
            assertNull(saved, "Finishing the artwork operation must not submit the entry")
            activate("Save changes")
            assertEquals(artwork, saved?.coverArt)
        }
    }

    @Test
    fun cancellingTheArtworkSelectionLetsTheUserSaveAgain() {
        val selection = CompletableDeferred<Art?>()
        withEditor(600, 600, chooseArtwork = { selection.await() }) {
            chooseCover()
            trySaveWhileArtworkPending()
            assertNull(saved)
            selection.complete(null)
            render()
            activate("Save changes")
            assertEquals("", assertNotNull(saved).coverArt.localPath)
        }
    }

    @Test
    fun closingTheEditorDiscardsAnUnfinishedArtworkSelection() {
        val selection = CompletableDeferred<Art?>()
        withEditor(600, 600, chooseArtwork = { selection.await() }) {
            chooseCover()
            activate("Cancel")
            assertFalse(isOpen)
            selection.complete(Art("custom", "fixture.png"))
            render()
            assertNull(saved)
        }
    }

    @Test
    fun shortEditorCanReachDescriptionWithoutScrollingAwayActions() = withEditor(480, 180) {
        scrollTo("Description")
        setText("Description", "Edited in a short window")
        assertLabelFits("Cancel")
        activate("Save changes")
        assertEquals("Edited in a short window", saved?.description)
    }

    @Test
    fun narrowEditorKeepsMangaInputsUsable() = withEditor(280, 500, forManga = true) {
        for (label in listOf("Manga name", "Ch. Progress", "Chs. Total", "Rereads", "Status", "Releasing every", "Year")) {
            scrollTo(label)
            assertLabelFits(label)
        }
        scrollTo("Ch. Progress", direction = -1f)
        setText("Ch. Progress", "4")
        activate("Save changes")
        assertEquals(4, saved?.episodesProgress)
        assertEquals(EntryType.Manga, saved?.type)
    }

    @Test
    fun lowestRatingTierSurvivesSavingAndReopening() {
        val settings = Settings(useTiers = true)
        val lowestTier = "T0.1-0.9"
        val entry = withEditor(720, 1200, ratingSettings = settings) {
            scrollTo("Rating")
            assertEquals("No rating", fieldText("Rating"))
            click("Rating")
            scrollTo(lowestTier)
            click(lowestTier)
            awaitMenuClosed(lowestTier)
            activate("Save changes")
            assertNotNull(saved)
        }
        assertTrue(entry.rating in 0.1f..0.9f, "The lowest tier must save a rated value, not the unrated sentinel")
        withEditor(720, 1200, fixture = entry, ratingSettings = settings) {
            scrollTo("Rating")
            assertEquals(lowestTier, fieldText("Rating"))
        }
    }

    @Test
    fun numericRatingKeepsTypedZeroEditable() = withEditor(600, 600) {
        scrollTo("Rating")
        focusField("Rating")
        type("0.5")
        assertEquals("0.5", fieldText("Rating"))

        press(Key.Backspace)
        press(Key.Backspace)
        assertEquals("0", fieldText("Rating"))
        type(".5")
        assertEquals("0.5", fieldText("Rating"))
    }

    @Test
    fun numericRatingCanDecrementToZero() = withEditor(600, 600, fixture = EntryData(title = "Example", rating = 0.5f)) {
        scrollTo("Rating")
        focusField("Rating")
        press(Key.Tab)
        assertTrue(isFocused("+"))
        press(Key.Tab)
        assertTrue(isFocused("-"))
        pressEnter()

        assertEquals("0.0", fieldText("Rating"))
        activate("Save changes")
        assertEquals(0f, assertNotNull(saved).rating)
    }

    @Test
    fun numericRatingHidesNoRatingValuesWithoutChangingTheSavedDraft() {
        for (rating in listOf(-1f, 0f)) {
            withEditor(600, 600, fixture = EntryData(title = "Example", rating = rating)) {
                scrollTo("Rating")
                assertEquals("", fieldText("Rating"))
                activate("Save changes")
                assertEquals(rating, assertNotNull(saved).rating)
            }
        }
    }

    @Test
    fun shortNarrowEditorCanAddAndSaveAManualSeason() = withEditor(300, 220) {
        scrollTo("Seasons")
        activateDescription("Add season")
        activate("Manual season")
        scrollTo("Watched")
        setText("Watched", "3")
        scrollTo("Total")
        setText("Total", "12")
        activate("Save changes")
        val season = assertNotNull(saved).references.single()
        assertEquals("", season.alId)
        assertEquals(3, season.progress)
        assertEquals(12, season.total)
        assertEquals(1, saved?.episodesProgress)
    }

    @Test
    fun editorCompletionFillsOnlyTheSelectedSeason() = withEditor(360, 440, fontScale = 1.3f, fixture = EntryData(
        title = "Grouped anime", episodesProgress = 2, episodesTotal = 40, rewatches = 3,
        references = listOf(
            Reference(note = "First", alId = "42", progress = 3, total = 8, status = Status.Watching),
            Reference(note = "Second", alId = "", progress = 1, total = 12, status = Status.Paused),
        ),
    )) {
        scrollTo("Watched")
        scrollTo("In Progress")
        activate("In Progress")
        click("Completed")
        scrollTo("Watched", direction = -1f)
        assertEquals("8", fieldText("Watched"), "Choosing Completed fills the selected season's known total")
        activate("Save changes")
        val draft = assertNotNull(saved)
        assertEquals(listOf(8, 1), draft.references.map { it.progress })
        assertEquals(listOf(Status.Completed, Status.Paused), draft.references.map { it.status })
        assertEquals(2, draft.episodesProgress)
        assertEquals(3, draft.rewatches)
    }

    @Test
    fun editorCompletionDerivesOverallStatusWithoutFillingTheParentCounter() = withEditor(420, 520, fixture = EntryData(
        title = "Grouped anime", episodesProgress = 2, episodesTotal = 40, rewatches = 3,
        references = listOf(
            Reference(note = "First", alId = "42", progress = 8, total = 8, status = Status.Completed),
            Reference(note = "Last", alId = "", progress = 1, total = 12),
        ),
    )) {
        scrollTo("Set status")
        click("Set status")
        click("Completed")
        awaitMenuClosed("Unset")
        activate("Save changes")
        val draft = assertNotNull(saved)
        assertEquals(Status.Completed, draft.status, "Finishing the last season completes the entry")
        assertEquals(2, draft.episodesProgress)
        assertEquals(40, draft.episodesTotal)
        assertEquals(3, draft.rewatches)
    }

    @Test
    fun editorCompletionKeepsSeasonDerivedStatusReadOnly() = withEditor(360, 440, fixture = EntryData(
        title = "Grouped anime", status = Status.Watching, episodesProgress = 2, episodesTotal = 4,
        references = listOf(Reference(note = "First", alId = "42", progress = 3, total = 8)),
    )) {
        scrollTo("Status")
        assertFalse(isActionEnabled("Status"), "Overall status should not offer a bulk completion action")
        scrollTo("Set by season tracking")
        assertLabelFits("Set by season tracking")
        scrollTo("Ep. Progress", direction = -1f)
        setText("Ep. Progress", "4")
        activate("Save changes")
        val draft = assertNotNull(saved)
        assertEquals(Status.Watching, draft.status, "The independent parent counter must not override season status")
        assertEquals(4, draft.episodesProgress)
        assertEquals(3, draft.references.single().progress)
    }

    @Test
    fun editorCompletionAddingAnUnfinishedSeasonReopensTheEntry() = withEditor(420, 440, fixture = EntryData(
        title = "Grouped anime", status = Status.Completed, episodesProgress = 2,
        references = listOf(Reference(note = "First", alId = "42", progress = 8, total = 8, status = Status.Completed)),
    )) {
        scrollTo("Add season", description = true)
        activateDescription("Add season")
        activate("Manual season")
        awaitMenuClosed("Manual season")
        activate("Save changes")
        val draft = assertNotNull(saved)
        assertEquals(Status.Watching, draft.status)
        assertNull(draft.references.last().progress)
        assertNull(draft.references.last().status)
        assertEquals(2, draft.episodesProgress)
    }

    @Test
    fun editorCompletionAddingTheFirstManualSeasonMovesAStandaloneEntryToPlanning() = withEditor(420, 440, fixture = EntryData(
        title = "Previously standalone", status = Status.Completed, episodesProgress = 14, episodesTotal = 14,
    )) {
        scrollTo("Add season", description = true)
        activateDescription("Add season")
        activate("Manual season")
        awaitMenuClosed("Manual season")
        activate("Save changes")
        val draft = assertNotNull(saved)
        assertEquals(Status.Planning, draft.status, "A newly added manual season is not finished or in progress")
        assertEquals(14, draft.episodesProgress)
        assertNull(draft.references.single().status)
    }

    @Test
    fun editorCompletionLinkingTheOnlyManualSeasonRestoresTheLiveParentFallback() = runBlocking {
        withAniListFixture { provider ->
            provider.searchEpisodeCount.set(12)
            val original = AnimeEntryEntity(animeName = "Standalone anime", status = Status.Completed.id,
                episodesProgress = 2, episodesTotal = 14, rewatches = 3)
            val visibleStatuses = mutableListOf<String>()
            val (parent, seasons) = editAndReopenTrackingEntry(original, api = provider.api) {
                scrollTo("Add season", description = true)
                activateDescription("Add season")
                activate("Manual season")
                awaitMenuClosed("Manual season")
                scrollTo("Set by season tracking", direction = -1f)
                assertTrue(hasVisibleText("Planning"))
                assertFalse(isActionEnabled("Status"))

                scrollTo("Link to AniList", description = true)
                activateDescription("Link to AniList")
                selectFixtureSeason()
                scrollTo("Status", direction = -1f)
                assertTrue(isActionEnabled("Status"), "The existing row now only supplies a catalog link")
                visibleStatuses += fieldText("Status")
                scrollTo("Ep. Progress", direction = -1f)
                setText("Ep. Progress", "14")
                scrollTo("Status")
                visibleStatuses += fieldText("Status")
            }
            assertEquals(listOf("Completed", "Completed", "Completed"), visibleStatuses + Status.fromId(parent.status)?.displayName,
                "The dropdown after linking, after editing the parent count, and the stored parent must agree")
            assertEquals(original.copy(id = parent.id, episodesProgress = 14), parent)
            val season = seasons.single()
            assertEquals("42", season.anilistId)
            assertNull(season.progress)
            assertNull(season.total, "Linking an existing row does not apply the catalog count")
            assertNull(season.status)
            assertEquals(1, provider.requests.get(), "Only the catalog search should contact the fixture")
        }
    }

    @Test
    fun editorCompletionExplicitZeroWithKnownTotalMakesTheNewLinkedSeasonPlanning() = runBlocking {
        withAniListFixture { provider ->
            provider.searchEpisodeCount.set(12)
            val original = AnimeEntryEntity(animeName = "Standalone anime", status = Status.Completed.id,
                episodesProgress = 14, episodesTotal = 14, rewatches = 3)
            var statusIsManual = true
            var showsPlanning = false
            val (parent, seasons) = editAndReopenTrackingEntry(original, api = provider.api) {
                scrollTo("Add season", description = true)
                activateDescription("Add season")
                click("From AniList…")
                selectFixtureSeason()
                scrollTo("Status", direction = -1f)
                assertTrue(isActionEnabled("Status"), "A catalog total without watched progress is not personal tracking")
                assertEquals("Completed", fieldText("Status"))
                scrollTo("Watched")
                assertEquals("", fieldText("Watched"))
                focusField("Watched")
                type("0")
                assertEquals("0", fieldText("Watched"))
                scrollTo("Status", direction = -1f)
                statusIsManual = isActionEnabled("Status")
                showsPlanning = hasVisibleText("Planning") && hasText("Set by season tracking")
            }
            val season = seasons.single()
            assertEquals("42", season.anilistId)
            assertEquals(0, season.progress)
            assertEquals(12, season.total)
            assertNull(season.status, "Derived Planning is not an explicit per-season status")
            assertEquals(Triple(false, true, Status.Planning), Triple(statusIsManual, showsPlanning, Status.fromId(parent.status)),
                "An explicitly unstarted season should show derived Planning and save it on the parent")
            assertEquals(original.copy(id = parent.id, status = Status.Planning.id), parent)
            assertEquals(1, provider.requests.get(), "Only the catalog search should contact the fixture")
        }
    }

    @Test
    fun editorCompletionUnlinkingAnUntouchedCatalogRowMakesItATrackedManualSeason() = withAniListFixture { provider ->
        val catalog = Reference(note = "Catalog link", alId = "42")
        withEditor(680, 730, fixture = EntryData(title = "Legacy anime", status = Status.Paused,
            references = listOf(catalog)), api = provider.api) {
            scrollTo("Status")
            assertTrue(isActionEnabled("Status"))
            assertEquals("On Hold", fieldText("Status"))
            scrollTo("Manage AniList link", description = true)
            activateDescription("Manage AniList link")
            activate("Unlink")
            awaitMenuClosed("Unlink")
            scrollTo("Status", direction = -1f)
            assertFalse(isActionEnabled("Status"))
            val showsPlanning = hasVisibleText("Planning") && hasText("Set by season tracking")
            activate("Save changes")
            val draft = assertNotNull(saved)
            assertEquals(true to Status.Planning, showsPlanning to draft.status,
                "Unlinking alone makes the blank row an intentional manual season")
            assertEquals(listOf(catalog.copy(alId = "", linkRevision = catalog.linkRevision + 1)), draft.references)
            assertEquals(0, provider.requests.get(), "Unlink is local")
        }
    }

    @Test
    fun editorCompletionPreservesLegacyStatusAfterRenameReorderAndCatalogTotals() = runBlocking {
        withAniListFixture { provider ->
            provider.failMetadata.set(false)
            val original = AnimeEntryEntity(animeName = "Legacy anime", status = Status.Paused.id,
                episodesProgress = 2, episodesTotal = 31, rewatches = 3)
            val (parent, seasons) = editAndReopenTrackingEntry(original, api = provider.api, references = listOf(
                ReferenceEntity(entryId = 0, note = "Linked", anilistId = "42", orderIndex = 0, progress = 12),
                ReferenceEntity(entryId = 0, note = "Manual", anilistId = "", orderIndex = 1, progress = 8, total = 8),
            )) {
                scrollTo("Updates when you edit season tracking")
                assertTrue(hasVisibleText("On Hold"))
                scrollTo("Anime Name", direction = -1f)
                setText("Anime Name", "Renamed legacy anime")
                scrollTo("Move Down", description = true)
                activateDescription("Move Down")
                scrollTo("AniList metadata", direction = -1f)
                activate("AniList metadata")
                awaitText("Choose fields to apply")
                val choice = "Season 2: 12 episodes"
                scrollTo(choice)
                activate(choice)
                activate("Apply selected fields")
                activate("Yes")
                scrollTo("Updates when you edit season tracking", direction = -1f)
                assertTrue(hasVisibleText("On Hold"))
                assertFalse(isActionEnabled("Status"))
            }
            assertEquals(original.copy(id = parent.id, animeName = "Renamed legacy anime"), parent)
            assertEquals(listOf("Manual", "Linked"), seasons.map { it.note })
            assertEquals(listOf(8, 12), seasons.map { it.total })
            assertEquals(listOf(8, 12), seasons.map { it.progress })
            assertTrue(seasons.all { it.status == null })
            assertEquals(1, provider.requests.get())
        }
    }

    @Test
    fun editorCompletionRetypingASeasonTotalPreservesTheExplicitSeasonAndParentStatus() = runBlocking {
        val original = AnimeEntryEntity(animeName = "Paused season", status = Status.Paused.id)
        var showsOnHold = false
        val (parent, seasons) = editAndReopenTrackingEntry(original, references = listOf(
            ReferenceEntity(entryId = 0, note = "Manual", anilistId = "", orderIndex = 0,
                progress = 3, total = 12, status = Status.Paused.id),
        )) {
            scrollTo("Total")
            selectFieldText("Total")
            type("1")
            assertEquals("1", fieldText("Total"))
            assertTrue(hasVisibleText("Completed"), "The temporarily satisfied total must still complete immediately")
            type("2")
            assertEquals("12", fieldText("Total"))
            scrollTo("Season name", direction = -1f)
            focusField("Season name")
            scrollTo("Set by season tracking", direction = -1f)
            showsOnHold = hasVisibleText("On Hold")
        }
        val season = seasons.single()
        assertEquals(3, season.progress)
        assertEquals(12, season.total)
        assertEquals(Triple(true, Status.Paused, Status.Paused),
            Triple(showsOnHold, season.status?.let(Status::fromId), Status.fromId(parent.status)),
            "Retyping the original total must restore visible On Hold and preserve both stored statuses")
    }

    @Test
    fun editorCompletionRetypingAParentTotalPreservesTheManualParentStatus() = runBlocking {
        val original = AnimeEntryEntity(animeName = "Dropped standalone anime", status = Status.Dropped.id,
            episodesProgress = 3, episodesTotal = 12)
        var visibleStatus = ""
        val (parent, seasons) = editAndReopenTrackingEntry(original) {
            scrollTo("Eps Total")
            selectFieldText("Eps Total")
            type("1")
            assertEquals("1", fieldText("Eps Total"))
            scrollTo("Status")
            assertEquals("Completed", fieldText("Status"))
            type("2")
            assertEquals("12", fieldText("Eps Total"))
            scrollTo("Anime Name", direction = -1f)
            focusField("Anime Name")
            scrollTo("Status")
            visibleStatus = fieldText("Status")
        }
        assertEquals("Dropped" to Status.Dropped, visibleStatus to Status.fromId(parent.status),
            "Retyping the original total must restore Dropped after blur and save it to the parent")
        assertEquals(original.copy(id = parent.id), parent)
        assertTrue(seasons.isEmpty())
    }

    @Test
    fun editorCompletionADistinctCountEditCanReopenANewlyCompletedSeason() = withEditor(680, 730, fixture = EntryData(
        title = "Paused season", status = Status.Paused,
        references = listOf(Reference(note = "Manual", alId = "", progress = 3, total = 12, status = Status.Paused)),
    )) {
        scrollTo("Total")
        selectFieldText("Total")
        type("3")
        assertTrue(hasVisibleText("Completed"))
        scrollTo("Watched", direction = -1f)
        selectFieldText("Watched")
        type("2")
        assertTrue(hasVisibleText("In Progress"), "An independent progress edit can reopen a completed season")
        activate("Save changes")
        assertEquals(Status.Watching, saved?.references?.single()?.status)
        assertEquals(Status.Watching, saved?.status)
    }

    @Test
    fun editorCompletionADistinctCountEditCanReopenANewlyCompletedParent() = withEditor(680, 730, fixture = EntryData(
        title = "Paused standalone anime", status = Status.Paused, episodesProgress = 3, episodesTotal = 12,
    )) {
        scrollTo("Eps Total")
        selectFieldText("Eps Total")
        type("3")
        scrollTo("Status")
        assertEquals("Completed", fieldText("Status"))
        scrollTo("Ep. Progress", direction = -1f)
        selectFieldText("Ep. Progress")
        type("2")
        scrollTo("Status")
        assertEquals("In Progress", fieldText("Status"), "An independent progress edit can reopen a completed parent")
        activate("Save changes")
        assertEquals(Status.Watching, saved?.status)
    }

    @Test
    fun editorCompletionRetypingTheSameTotalLeavesTheDraftClean() {
        val standalone = EntryData(title = "Standalone anime", status = Status.Dropped, episodesProgress = 3, episodesTotal = 12)
        val grouped = EntryData(title = "Legacy anime", status = Status.Dropped,
            references = listOf(Reference(note = "Manual", alId = "", progress = 3, total = 12, status = Status.Paused)))
        for ((entry, label) in listOf(standalone to "Eps Total", grouped to "Total")) {
            withEditor(680, 730, fixture = entry) {
                scrollTo(label)
                selectFieldText(label)
                type("1")
                type("2")
                assertEquals("12", fieldText(label))
                activate("Cancel")
                assertFalse(isOpen, "Restoring $label and the explicit statuses must not trigger a discard prompt")
                assertNull(saved)
            }
        }
    }

    @Test
    fun editorCompletionRemovingTheOnlyUnfinishedSeasonCompletesTheEntry() = withEditor(480, 600, fixture = EntryData(
        title = "Grouped anime", status = Status.Watching, episodesProgress = 2,
        references = listOf(
            Reference(note = "First", alId = "42", progress = 8, total = 8, status = Status.Completed),
            Reference(note = "Last", alId = "", progress = 1, total = 12, status = Status.Watching),
        ),
    )) {
        scrollTo("Remove Last", description = true)
        activateDescription("Remove Last")
        activate("Save changes")
        val draft = assertNotNull(saved)
        assertEquals(Status.Completed, draft.status)
        assertEquals("First", draft.references.single().note)
        assertEquals(2, draft.episodesProgress)
    }

    @Test
    fun editorCompletionRemovingACatalogOnlyLinkPreservesLegacyStatus() = runBlocking {
        val original = AnimeEntryEntity(animeName = "Legacy anime", status = Status.Dropped.id,
            episodesProgress = 2, episodesTotal = 20, rewatches = 3)
        val watched = ReferenceEntity(entryId = 0, note = "Watched season", anilistId = "41", orderIndex = 0,
            progress = 8, total = 8, status = Status.Completed.id)
        val catalog = ReferenceEntity(entryId = 0, note = "Catalog only", anilistId = "42", orderIndex = 1, total = 12)
        var showsDropped = false
        val (parent, seasons) = editAndReopenTrackingEntry(original, references = listOf(watched, catalog)) {
            scrollTo("Remove Catalog only", description = true)
            activateDescription("Remove Catalog only")
            scrollTo("Status", direction = -1f)
            showsDropped = hasVisibleText("Dropped")
        }
        val survivor = seasons.single()
        assertEquals(watched.copy(id = survivor.id, entryId = parent.id), survivor)
        assertEquals(Status.Dropped.id, parent.status, "Removing only the catalog row must not complete the parent on save")
        assertEquals(original.copy(id = parent.id), parent)
        assertTrue(showsDropped, "The editor must still show the legacy status after removal")
    }

    @Test
    fun editorCompletionAddingACatalogOnlyLinkPreservesLegacyStatus() = runBlocking {
        withAniListFixture { provider ->
            provider.searchEpisodeCount.set(12)
            val original = AnimeEntryEntity(animeName = "Legacy anime", status = Status.Dropped.id,
                episodesProgress = 2, episodesTotal = 20, rewatches = 3)
            val watched = ReferenceEntity(entryId = 0, note = "Watched season", anilistId = "41", orderIndex = 0,
                progress = 8, total = 8, status = Status.Completed.id)
            var showsDropped = false
            val (parent, seasons) = editAndReopenTrackingEntry(original, references = listOf(watched), api = provider.api) {
                scrollTo("Add season", description = true)
                activateDescription("Add season")
                click("From AniList…")
                selectFixtureSeason()
                scrollTo("Status", direction = -1f)
                showsDropped = hasVisibleText("Dropped")
            }
            assertEquals(2, seasons.size)
            assertEquals(watched.copy(id = seasons[0].id, entryId = parent.id), seasons[0])
            assertEquals(ReferenceEntity(id = seasons[1].id, entryId = parent.id, note = "Fixture Season",
                anilistId = "42", name = "Fixture Season", orderIndex = 1, total = 12), seasons[1])
            assertEquals(Status.Dropped.id, parent.status, "Adding only a catalog row must not reopen the parent on save")
            assertEquals(original.copy(id = parent.id), parent)
            assertTrue(showsDropped, "The editor must still show the legacy status after addition")
            assertEquals(1, provider.requests.get(), "Only the catalog search should contact the fixture")
        }
    }

    @Test
    fun editorCompletionReclassifiesAfterAnExistingLinkGainsOrLosesTracking() = runBlocking {
        val original = AnimeEntryEntity(animeName = "Legacy anime", status = Status.Dropped.id,
            episodesProgress = 2, episodesTotal = 20, rewatches = 3)
        val watched = ReferenceEntity(entryId = 0, note = "Watched season", anilistId = "41", orderIndex = 1,
            progress = 8, total = 8, status = Status.Completed.id)
        for ((before, after) in listOf(null to 0, 0 to null)) {
            val catalog = ReferenceEntity(entryId = 0, note = "Catalog link", anilistId = "42", orderIndex = 0,
                progress = before, total = 12)
            val (parent, seasons) = editAndReopenTrackingEntry(original, references = listOf(catalog, watched)) {
                scrollTo("Watched")
                assertEquals(before?.toString().orEmpty(), fieldText("Watched"))
                setText("Watched", after?.toString().orEmpty())
            }
            assertEquals(2, seasons.size)
            assertEquals(catalog.copy(id = seasons[0].id, entryId = parent.id, progress = after), seasons[0])
            assertEquals(watched.copy(id = seasons[1].id, entryId = parent.id), seasons[1])
            assertEquals(original.copy(id = parent.id, status = Status.Watching.id), parent,
                "Editing Watched from $before to $after re-derives the parent, but the other row alone cannot complete it")
        }
    }

    @Test
    fun editorCompletionDoesNotReclassifyLegacySeasonStatusOnARename() {
        val part = Reference(note = "Old season", alId = "42", progress = 8, total = 8, status = Status.Completed)
        val entry = EntryData(title = "Original", status = Status.Paused, episodesProgress = 2, references = listOf(part))
        withEditor(420, 440, fixture = entry) {
            scrollTo("Updates when you edit season tracking")
            assertTrue(hasVisibleText("Updates when you edit season tracking"))
            scrollTo("Anime Name", direction = -1f)
            setText("Anime Name", "Renamed")
            activate("Save changes")
            assertEquals(entry.copy(title = "Renamed"), saved)
        }
    }

    @Test
    fun editorCompletionTypingSeasonProgressThroughTheTotalDoesNotRewriteInput() = withEditor(560, 520, fixture = EntryData(
        title = "Ongoing anime", references = listOf(Reference(note = "First", alId = "", total = 1)),
    )) {
        scrollTo("Watched")
        focusField("Watched")
        type("1")
        assertTrue(hasText("Completed"), "Reaching the positive total completes the season immediately")
        type("2")
        assertEquals("12", fieldText("Watched"), "An automatic status change must not consume the second digit")
        activate("Save changes")
        assertEquals(Status.Completed, saved?.references?.single()?.status)
        assertEquals(12, saved?.references?.single()?.progress)
    }

    @Test
    fun editorCompletionLoweringSeasonProgressReopensThePart() = withEditor(560, 520, fixture = EntryData(
        title = "Completed anime", status = Status.Completed,
        references = listOf(Reference(note = "First", alId = "", progress = 12, total = 12, status = Status.Completed)),
    )) {
        scrollTo("Watched")
        focusField("Watched")
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        press(Key.Backspace)
        assertEquals("1", fieldText("Watched"))
        assertTrue(hasText("In Progress"), "The season status should visibly reopen when progress is lowered")
        activate("Save changes")
        assertEquals(Status.Watching, saved?.references?.single()?.status)
        assertEquals(Status.Watching, saved?.status)
    }

    @Test
    fun editorCompletionEditingAStandaloneMangaTotalCanCompleteTheParent() = withEditor(520, 520, forManga = true, fixture = EntryData(
        title = "Manga", type = EntryType.Manga, episodesProgress = 12, episodesTotal = 20, rewatches = 4,
        references = listOf(Reference(note = "Metadata", alId = "42")),
    )) {
        scrollTo("Chs. Total")
        setText("Chs. Total", "12")
        activate("Save changes")
        assertEquals(Status.Completed, saved?.status)
        assertEquals(12, saved?.episodesProgress)
        assertEquals(4, saved?.rewatches)
        assertNull(saved?.references?.single()?.status)
    }

    @Test
    fun editorCompletionTypingParentProgressThroughTheTotalDoesNotRewriteInput() = withEditor(560, 520, forManga = true, fixture = EntryData(
        title = "Manga", type = EntryType.Manga, episodesProgress = 3, episodesTotal = 1, rewatches = 4,
        references = listOf(Reference(note = "Metadata", alId = "42")),
    )) {
        scrollTo("Ch. Progress")
        focusField("Ch. Progress")
        press(Key.DirectionRight)
        press(Key.Backspace)
        assertEquals("", fieldText("Ch. Progress"), "A cleared tracking field must stay empty while the user types a replacement")
        type("12")
        assertEquals("12", fieldText("Ch. Progress"))
        scrollTo("Status")
        assertEquals("Completed", fieldText("Status"))
        click("Status")
        click("On Hold")
        awaitMenuClosed("Planning")
        activate("Save changes")
        assertEquals(Status.Paused, saved?.status)
        assertEquals(12, saved?.episodesProgress)
        assertEquals(4, saved?.rewatches)
        assertNull(saved?.references?.single()?.status)
    }

    @Test
    fun editorCompletionKeepsMetadataOnlyAnimeStatusManual() {
        val catalog = Reference(note = "Metadata", alId = "42")
        withEditor(440, 520, fixture = EntryData(
            title = "Standalone anime", episodesProgress = 2, episodesTotal = 6, references = listOf(catalog),
        )) {
            scrollTo("Status")
            click("Status")
            click("Completed")
            awaitMenuClosed("Planning")
            scrollTo("Ep. Progress", direction = -1f)
            assertEquals("6", fieldText("Ep. Progress"))
            activate("Save changes")
            assertEquals(Status.Completed, saved?.status)
            assertEquals(listOf(catalog), saved?.references)
        }
    }

    @Test
    fun editorCompletionDoesNotInferFromZeroButLetsTheUserFinishTheSeason() = withEditor(480, 520, fixture = EntryData(
        title = "Unknown length", status = Status.Planning,
        references = listOf(Reference(note = "First", alId = "", total = 0)),
    )) {
        scrollTo("Watched")
        setText("Watched", "0")
        assertFalse(hasText("Completed"))
        scrollTo("Set status")
        click("Set status")
        click("Completed")
        awaitMenuClosed("Unset")
        activate("Save changes")
        assertEquals(Status.Completed, saved?.status)
        val season = assertNotNull(saved).references.single()
        assertEquals(Status.Completed, season.status)
        assertEquals(0, season.progress)
    }

    @Test
    fun editorCompletionSavesLatestStatusBeforeTheNextComposeFrame() = withEditor(560, 520, fixture = EntryData(
        title = "Grouped anime", references = listOf(Reference(note = "First", alId = "", total = 12)),
    )) {
        scrollTo("Watched")
        setText("Watched", "12", renderAfter = false)
        click("Save changes")
        val draft = assertNotNull(saved)
        assertEquals(Status.Completed, draft.references.single().status)
        assertEquals(Status.Completed, draft.status, "Save must read the same draft for overall and season status")
    }

    @Test
    fun editorCompletionPersistsTheExactSeasonThroughTheGuardedSave() = withAniListFixture { provider ->
        val directory = Files.createTempDirectory("editor-completion-").toFile()
        val path = directory.resolve("library.db").absolutePath
        try {
            val parent = AnimeEntryEntity(animeName = "Grouped anime", status = Status.Watching.id,
                episodesProgress = 2, episodesTotal = 50, rewatches = 6)
            val seed = runBlocking {
                withDatabase(path) { db ->
                    assertNotNull(db.saveEditorEntry(parent, emptyList(), listOf(
                        ReferenceEntity(entryId = 0, note = "Season", anilistId = "42", name = "Untouched catalog link",
                            orderIndex = 0, isPriority = true, progress = 13, total = 12, status = Status.Completed.id),
                        ReferenceEntity(entryId = 0, note = "Season", anilistId = "", orderIndex = 1, progress = 4, total = 8),
                    ), expectedRevision = null))
                }
            }
            val entry = EntryData(title = parent.animeName, releaseYear = parent.releaseYear,
                releasingEvery = ReleaseSchedule.Irregular, status = Status.Watching,
                episodesProgress = parent.episodesProgress, episodesTotal = parent.episodesTotal, rewatches = parent.rewatches,
                references = seed.references.map { it.toReference() }, trackingRevision = seed.revision)
            withEditor(420, 480, fixture = entry, api = provider.api, databasePath = path) {
                scrollTo("Set status")
                click("Set status")
                click("Completed")
                awaitMenuClosed("Unset")
                activate("Save changes")
                val model = AnimeViewModel()
                val writer = AnimeViewModel::class.java.getDeclaredField("database").run {
                    isAccessible = true
                    get(model) as AppDatabase
                }
                val result = CompletableDeferred<EditorSaveResult>()
                try {
                    model.upsertAnimeEntry(seed.id, assertNotNull(saved).copy(trackingRevision = seed.revision)) {
                        result.complete(it)
                    }
                    assertEquals(EditorSaveResult.Saved, runBlocking { kotlinx.coroutines.withTimeout(5_000) { result.await() } })
                } finally {
                    model.viewModelScope.cancel()
                    writer.close()
                    EntriesController.clearAllEntries()
                }
            }
            val reopened = runBlocking {
                withDatabase(path) { db ->
                    val stored = db.getDao().getAll().single()
                    assertEquals(parent.copy(id = seed.id, status = Status.Completed.id), stored)
                    val parts = db.referenceDao().getByEntryId(seed.id)
                    assertEquals(listOf(seed.references[0], seed.references[1].copy(progress = 8, status = Status.Completed.id)), parts)
                    entry.copy(status = assertNotNull(Status.fromId(stored.status)), references = parts.map { it.toReference() })
                }
            }
            withEditor(600, 620, fixture = reopened, api = provider.api) {
                scrollTo("Set by season tracking")
                assertLabelFits("Set by season tracking")
                assertFalse(isActionEnabled("Status"))
                activate("Cancel")
                assertNull(saved)
            }
            assertEquals(0, provider.requests.get(), "Completion and Save are local operations")
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun newManualMangaPartStartsWithEditableChapterFields() = withEditor(600, 600, forManga = true) {
        scrollTo("Add reference", description = true)
        activateDescription("Add reference")
        activate("Manual reference")
        scrollTo("Read")
        assertEquals("", fieldText("Read"))
        scrollTo("Ch. Total")
        assertEquals("", fieldText("Ch. Total"))
        setText("Read", "3")
        activate("Save changes")
        val part = assertNotNull(saved).references.single()
        assertEquals("", part.alId)
        assertEquals(3, part.progress)
        assertNull(part.total)
    }

    @Test
    fun unlinkedMangaPartKeepsChapterFieldsAfterClearingTheOnlyCount() = withAniListFixture { provider ->
        val part = Reference(note = "Main story", alId = "42", name = "Fixture Manga", isPriority = true, total = 24)
        val entry = EntryData(title = "My manga", type = EntryType.Manga, episodesProgress = 7, references = listOf(part))
        withEditor(600, 600, forManga = true, fixture = entry, api = provider.api) {
            scrollTo("Manage AniList link", description = true)
            activateDescription("Manage AniList link")
            activate("Unlink")
            scrollTo("Link to AniList", description = true)
            scrollTo("Ch. Total")
            assertEquals("24", fieldText("Ch. Total"))
            assertEquals("", fieldText("Read"))

            setText("Ch. Total", "")
            assertTrue(hasVisibleText("Ch. Total"), "Clearing the last count must not hide chapter tracking")
            assertEquals("", fieldText("Ch. Total"))
            assertEquals("", fieldText("Read"))
            setText("Ch. Total", "30")
            setText("Read", "5")
            setText("Ch. Total", "")
            assertEquals("5", fieldText("Read"))
            setText("Ch. Total", "32")

            activate("Save changes")
            val draft = assertNotNull(saved)
            val edited = draft.references.single()
            assertEquals("", edited.alId)
            assertEquals("", edited.name)
            assertFalse(edited.isPriority)
            assertEquals(part.note, edited.note)
            assertEquals(5, edited.progress)
            assertEquals(32, edited.total)
            assertEquals(7, draft.episodesProgress)
            assertEquals(0, provider.requests.get(), "Unlinking and editing locally must not contact AniList")
        }
    }

    @Test
    fun compactEditorPlacesMetadataReviewWithSeasonActions() = withAniListFixture { provider ->
        val link = Reference(note = "Season", alId = "42", name = "Fixture Season")
        withEditor(300, 320, fixture = EntryData(title = "My draft", references = listOf(link)), api = provider.api) {
            assertFalse(hasVisibleText("Preview AniList metadata"), "Metadata review should not precede the title")
            assertLabelFits("Anime Name")
            scrollTo("Seasons")
            scrollTo("AniList metadata")
            assertLabelFits("AniList metadata")
            assertTrue(hasVisibleText("Seasons"), "Metadata review belongs in the season header")
            assertLabelFits("Save changes")
            assertEquals(0, provider.requests.get(), "Opening the editor should not fetch metadata")
        }
    }

    @Test
    fun forwardTabFromAiringScheduleReachesSeasonMetadataBeforeDescription() {
        val link = Reference(note = "Season", alId = "42", name = "Fixture Season")
        withEditor(300, 320, fixture = EntryData(title = "My draft", references = listOf(link))) {
            scrollTo("Airing every")
            focusField("Airing every")
            assertTrue(isFocused("Airing every"))

            repeat(8) {
                press(Key.Tab)
                if (isFocused("AniList metadata")) {
                    assertLabelFits("AniList metadata")
                    return@withEditor
                }
                assertFalse(isFocused("Description"), "Forward Tab reached Description before AniList metadata")
            }
            fail("Forward Tab did not reach AniList metadata from Airing every")
        }
    }

    @Test
    fun artworkSitsBesideTheTitleInTheEditorHeader() {
        for ((width, height, fontScale) in listOf(Triple(300, 350, 1.3f), Triple(900, 840, 1f))) {
            withEditor(width, height, fixture = EntryData(title = "The Long Evening at the Observatory"), fontScale = fontScale) {
                capture("artwork-header-$width")
                val name = editableBounds("Anime Name")
                val cover = descriptionBounds("Choose cover artwork")
                val banner = descriptionBounds("Choose banner artwork")
                assertEquals(2f / 3f, cover.width / cover.height, .02f, "Cover should be portrait (2:3)")
                assertEquals(3f, banner.width / banner.height, .1f, "Banner should be landscape (3:1)")
                assertEquals(cover.width, banner.width)
                assertTrue(cover.right <= name.left && banner.right <= name.left, "Artwork should sit to the left of the name")
                assertTrue(cover.top < name.bottom && name.top < cover.bottom, "Cover and name should share the first row")
                assertEquals(cover.left, banner.left)
                assertTrue(cover.bottom <= banner.top && banner.height < cover.height, "Keep the banner compact and below the cover")
                assertLabelFits("Cover")
                assertLabelFits("Banner")
                val rating = editableBounds("Rating")
                assertTrue(name.bottom <= rating.top && rating.top < banner.bottom, "The existing rating fills the space beside the artwork")
                assertTrue(banner.right <= rating.left)
                val tagsHeading = assertLabelFits("Tags")
                assertEquals(cover.left, tagsHeading.left)
                assertTrue(banner.bottom <= tagsHeading.top, "The full-width tags section starts below the artwork")
                val save = actionBounds("Save changes")
                tabFromNameToTags()
                awaitFullField("Personal tags")
                assertEquals(cover.left, editableBounds("Personal tags").left)
                assertEquals(save, actionBounds("Save changes"), "The footer stays pinned during keyboard navigation")
            }
        }
    }

    @Test
    fun personalTagsAreReachableFromTheTitleAndAcceptAnExistingMatch() = withEditorTags {
        TagsController.addTag("Science fiction", "#ffffff", TagType.GENRE)
        val second = TagsController.addTag("Science fantasy", "#ffffff", TagType.GENRE)
        withEditor(300, 320) {
            assertLabelFits("Anime Name")
            tabFromNameToTags()
            awaitFullField("Personal tags")
            assertLabelFits("Personal tags")
            type("sci")
            press(Key.DirectionDown)
            press(Key.Tab)
            assertFalse(hasText("New Tag"))
            assertEquals("", fieldText("Personal tags"))
            assertTrue(hasText("Science fantasy"))
            activate("Save changes")
            assertEquals(listOf(second), assertNotNull(saved).genreIds)
        }
    }

    @Test
    fun cancellingTagCreationRetainsTheTypedNameForAnotherTry() = withEditorTags {
        withEditor(300, 380) {
            scrollTo("Create tag")
            assertLabelFits("Create tag")
            focusField("Personal tags")
            type("Weekend queue")
            pressEnter()
            assertEquals("Weekend queue", fieldText("Tag Name"))
            click("Dismiss/Close")
            assertEquals("Weekend queue", fieldText("Personal tags"))
            assertTrue(TagsController.tags.isEmpty(), "Closing the create dialog must not create a tag")
            focusField("Personal tags")
            pressEnter()
            click("Confirm/Create/Apply")
            assertTrue(hasText("Weekend queue"))
            assertEquals("", fieldText("Personal tags"))
            val tag = TagsController.tags.single()
            assertEquals("Weekend queue", tag.name)
            activate("Save changes")
            assertEquals(listOf(tag.id), assertNotNull(saved).genreIds)
        }
    }

    @Test
    fun existingChipsDoNotPushPersonalTagEntryBehindAppliedTags() = withEditorTags {
        val tags = List(16) { TagsController.addTag("Long personal tag ${it + 1}", "#ffffff", TagType.GENRE) }
        withEditor(300, 320, fixture = EntryData(title = "My draft", genreIds = tags), fontScale = 1.3f) {
            assertLabelFits("Anime Name")
            tabFromNameToTags()
            awaitFullField("Personal tags")
            assertLabelFits("Personal tags")
            val field = editableBounds("Personal tags")
            if (hasVisibleText("Long personal tag 1")) {
                assertTrue(field.bottom <= assertLabelFits("Long personal tag 1").top)
            }
            scrollTo("Create tag")
            assertLabelFits("Create tag")
            assertLabelFits("Save changes")
        }
    }

    @Test
    fun shortNarrowEditorOffersStudioAssignmentBeforeSeasons() = withEditorTags {
        val personal = List(8) { TagsController.addTag("Personal collection ${it + 1}", "#bfcdb3", TagType.GENRE) }
        val studio = TagsController.addTag("Studio North", "#b5d0e6", TagType.STUDIO)
        val entry = EntryData(title = "The Long Evening", genreIds = personal, episodesProgress = 3, episodesTotal = 12,
            references = listOf(Reference(note = "First season", alId = "", progress = 2, total = 6)))
        withEditor(300, 220, fixture = entry, fontScale = 1.3f) {
            capture("short-start")
            val cancel = actionBounds("Cancel")
            val save = actionBounds("Save changes")
            assertTrue(cancel.right <= save.left)
            assertEquals(cancel.top, save.top)
            tabFromNameToTags()
            awaitFullField("Personal tags")
            assertLabelFits("Personal tags")
            capture("short-personal-focus")
            scrollTo("Studio", before = "Seasons")
            focusField("Studio")
            awaitFullField("Studio")
            capture("short-studio-focus")
            type("North")
            pressEnter()
            assertEquals("", fieldText("Studio"))
            scrollTo("Studio North")
            capture("short-studio-assigned")
            assertEquals(cancel, actionBounds("Cancel"))
            assertEquals(save, actionBounds("Save changes"))
            activate("Save changes")
            assertEquals(entry.copy(studioIds = listOf(studio)), saved)
        }
    }

    @Test
    fun wideEditorAlignsPopulatedTagInputsWithTheFormGutter() = withEditorTags {
        val personal = List(9) { TagsController.addTag("Personal collection ${it + 1}", "#bfcdb3", TagType.GENRE) }
        val author = TagsController.addTag("E. Example", "#b5d0e6", TagType.AUTHOR)
        val entry = EntryData(title = "The Long Evening", type = EntryType.Manga, genreIds = personal, authorIds = listOf(author),
            episodesProgress = 3, episodesTotal = 12, references = listOf(Reference(note = "First volume", alId = "")))
        withEditor(900, 840, forManga = true, fixture = entry, fontScale = 1.3f) {
            capture("wide-start")
            val title = editableBounds("Manga name")
            val tagField = editableBounds("Personal tags")
            val cover = descriptionBounds("Choose cover artwork")
            assertEquals(cover.left, tagField.left, "Tag entry should align with the form's left edge below the cover")
            assertTrue(title.left > tagField.left)
            val section = assertLabelFits("Tags")
            assertTrue(title.bottom <= section.top && section.bottom <= tagField.top)
            assertEquals(tagField.left, editableBounds("Author").left)
            val firstChip = assertLabelFits("Personal collection 1")
            val lastChip = assertLabelFits("Personal collection 9")
            assertTrue(firstChip.top >= tagField.bottom && lastChip.top > firstChip.top, "Applied tags should wrap under the input")
            assertTrue(editableBounds("Author").bottom < assertLabelFits("Tracking").top)
            assertLabelFits("Create author")
            scrollTo("Ch. Progress")
            assertLabelFits("Ch. Progress")
            scrollTo("Author", direction = -1f)
            focusField("Author")
            type("New author")
            pressEnter()
            assertEquals("New author", fieldText("Tag Name"))
            click("Dismiss/Close")
            assertEquals("New author", fieldText("Author"))
            assertEquals(personal.size + 1, TagsController.tags.size)
            focusField("Author")
            pressEnter()
            click("Confirm/Create/Apply")
            assertEquals("", fieldText("Author"))
            val created = TagsController.tags.single { it.name == "New author" }
            assertEquals(TagType.AUTHOR, created.type)
            activate("Save changes")
            assertEquals(entry.copy(authorIds = listOf(author, created.id)), saved)
        }
    }

    @Test
    fun compactMangaEditorKeepsMetadataBesideTheReferenceControlsAtLargerText() = withAniListFixture { provider ->
        val entry = EntryData(title = "Fixture manga", type = EntryType.Manga,
            references = listOf(Reference(note = "Reference", alId = "42")))
        withEditor(300, 380, forManga = true, fixture = entry, api = provider.api, fontScale = 1.5f) {
            assertLabelFits("Manga name")
            scrollTo("Personal tags")
            assertLabelFits("Personal tags")
            scrollTo("AniList references")
            assertLabelFits("AniList references")
            scrollTo("AniList metadata")
            assertLabelFits("AniList metadata")
            assertTrue(hasVisibleText("AniList references"))
            assertEquals(0, provider.requests.get())
        }
    }

    @Test
    fun cancelClosesShortNarrowEditorWithoutSaving() = withEditor(280, 180) {
        activate("Cancel")
        assertFalse(isOpen)
        assertNull(saved)
    }

    @Test
    fun cancelAndEscapeProtectTheDraftButKeepEditingAndDiscardAreExplicit() = withEditor(420, 460) {
        setText("Anime Name", "A drafted change")
        activate("Cancel")
        assertTrue(isOpen, "Cancel should not silently discard edited data")
        assertTrue(hasText("Discard changes?"))
        activate("Keep editing")
        assertEquals("A drafted change", fieldText("Anime Name"))
        press(Key.Escape)
        assertTrue(hasText("Discard changes?"))
        activate("Discard draft")
        assertFalse(isOpen)
        assertNull(saved)
    }

    @Test
    fun newEntryStartsWithNoInventedYearScheduleProgressOrRewatches() = withAniListFixture { provider ->
        withEditor(500, 520, fixture = null, api = provider.api) {
            assertFalse(isActionEnabled("Create entry"))
            setText("Anime Name", "Local title")
            activate("Create entry")
            val draft = assertNotNull(saved)
            assertEquals("", draft.releaseYear)
            assertEquals(ReleaseSchedule.Irregular, draft.releasingEvery)
            assertEquals(0, draft.episodesProgress)
            assertEquals(0, draft.episodesTotal)
            assertEquals(0, draft.rewatches)
        }
        assertEquals(0, provider.requests.get())
    }

    @Test
    fun normalAndWideEditorsKeepProgressPickersInOneRow() {
        for (width in listOf(600, 900)) {
            withEditor(width, 600) {
                scrollTo("Ep. Progress")
                val positions = listOf("Ep. Progress", "Eps Total", "Rewatches").map { label ->
                    assertLabelFits(label)
                }
                assertEquals(1, positions.map { it.top }.distinct().size)
                assertTrue(positions.zipWithNext().all { (left, right) -> left.right < right.left })
            }
        }
    }

    @Test
    fun offlineCreateAndReopenKeepsManualSeason() = withAniListFixture { provider ->
        val directory = Files.createTempDirectory("editor-offline-").toFile()
        val database = directory.resolve("library.db").absolutePath
        try {
            withEditor(600, 600, fixture = null, api = provider.api) {
                setText("Anime Name", "Offline entry")
                scrollTo("Seasons")
                assertFalse(hasText("AniList metadata"))
                assertTrue(hasText("Use + to add a season from AniList, or link an existing season, to choose metadata."))
                activateDescription("Add season")
                activate("Manual season")
                scrollTo("Season name")
                setText("Season name", "Local season")
                scrollTo("Watched")
                setText("Watched", "3")
                activate("Create entry")
                val draft = assertNotNull(saved)
                runBlocking {
                    withDatabase(database) { db ->
                        assertNotNull(db.saveEditorEntry(
                            AnimeEntryEntity(animeName = draft.title.orEmpty()),
                            emptyList(),
                            draft.references.mapIndexed { index, ref -> ReferenceEntity(
                                entryId = 0, note = ref.note, anilistId = ref.alId, orderIndex = index, progress = ref.progress,
                            ) },
                            expectedRevision = null,
                        ))
                    }
                }
            }
            val reopened = runBlocking {
                withDatabase(database) { db ->
                    val row = db.getDao().getAll().single()
                    EntryData(title = row.animeName, references = db.referenceDao().getByEntryId(row.id).map { it.toReference() })
                }
            }
            withEditor(600, 600, fixture = reopened, api = provider.api) {
                assertEquals("Offline entry", fieldText("Anime Name"))
                scrollTo("Season name")
                assertEquals("Local season", fieldText("Season name"))
                scrollTo("Watched")
                assertEquals("3", fieldText("Watched"))
                activate("Cancel")
            }
            assertEquals(0, provider.requests.get(), "Local editing must make no AniList requests")
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun cancelLinkPickerThenAddLinkedSeasonAndReorderWithoutLosingManualTracking() = runBlocking {
        withAniListFixture { provider ->
            provider.searchEpisodeCount.set(12)
            val original = Reference(note = "Manual", alId = "", progress = 3)
            withEditor(600, 600, fixture = EntryData(title = "My draft", episodesTotal = 30, references = listOf(original)), api = provider.api) {
                scrollTo("Seasons")
                activateDescription("Add season")
                click("From AniList…")
                awaitText("Search AniList for anime")
                activate("Cancel")
                assertEquals(0, provider.requests.get())
                scrollTo("Season name")
                assertEquals("Manual", fieldText("Season name"))
                scrollTo("Seasons", direction = -1f)
                activateDescription("Add season")
                click("From AniList…")
                awaitText("Search AniList for anime")
                setSearchText("Fixture")
                awaitText("Fixture Season")
                pressEnter()
                scrollTo("AniList: Fixture Season · default artwork source")
                activateDescription("Move Up")
                scrollTo("Total", direction = -1f, editableText = "12")
                scrollTo("Seasons", direction = -1f)
                activateDescription("Add season")
                activate("Manual season")
                scrollTo("Remove Season", description = true)
                activateDescription("Remove Season")
                activate("Save changes")
                val references = assertNotNull(saved).references
                assertEquals(listOf("42", ""), references.map { it.alId })
                assertEquals(12, references.first().total, "The selected season should start with its known AniList count")
                assertNull(references.first().progress, "Catalog data cannot imply personal progress")
                assertEquals(original, references.last())
                assertEquals(30, saved?.episodesTotal, "Season metadata must not replace the entry total")
                assertTrue(provider.requestedSearchEpisodes.get(), "Ask the real catalog endpoint for the episode count")
                assertEquals(1, provider.requests.get(), "Reuse the search result instead of making a second request")
            }
        }
    }

    @Test
    fun linkingAnExistingSeasonDoesNotReplaceItsEditedCounts() = runBlocking {
        withAniListFixture { provider ->
            provider.searchEpisodeCount.set(12)
            val manual = Reference(note = "My cut", alId = "", progress = 2, total = 8)
            withEditor(600, 600, fixture = EntryData(title = "My draft", references = listOf(manual)), api = provider.api) {
                scrollTo("Link to AniList", description = true)
                activateDescription("Link to AniList")
                awaitText("Search AniList for anime")
                setSearchText("Fixture")
                awaitText("Fixture Season")
                pressEnter()
                awaitText("AniList metadata")
                activate("Save changes")
                val part = assertNotNull(saved).references.single()
                assertEquals(manual.copy(alId = "42", name = "Fixture Season", linkRevision = manual.linkRevision + 1), part)
                assertEquals(1, provider.requests.get())
            }
        }
    }

    @Test
    fun unavailableEpisodeCountLeavesNewSeasonTotalUnknown() = runBlocking {
        for (count in listOf(null, 0, -1)) withAniListFixture { provider ->
            provider.searchEpisodeCount.set(count)
            withEditor(600, 600, fixture = EntryData(title = "My draft"), api = provider.api) {
                scrollTo("Seasons")
                activateDescription("Add season")
                click("From AniList…")
                awaitText("Search AniList for anime")
                setSearchText("Fixture")
                awaitText("Fixture Season")
                pressEnter()
                awaitText("AniList metadata")
                activate("Save changes")
                val part = assertNotNull(saved).references.single()
                assertEquals("42", part.alId)
                assertNull(part.total, "Catalog count $count does not specify a total")
                assertEquals(1, provider.requests.get())
            }
        }
    }

    @Test
    fun firstLinkedSeasonCanBePinnedBeforeReordering() {
        val first = Reference(note = "First season", alId = "42", name = "Artwork season", progress = 3)
        val second = Reference(note = "Second season", alId = "43", name = "Other season", progress = 1)
        withEditor(600, 600, fixture = EntryData(title = "My draft", references = listOf(first, second))) {
            scrollTo("AniList: Artwork season · default artwork source")
            activateDescription("Manage AniList link", inRow = "First season")
            assertTrue(hasText("Prefer for artwork"), "The current fallback must still offer an explicit pin")
            click("Prefer for artwork")
            scrollTo("Move Down", direction = -1f, description = true)
            activateDescription("Move Down")
            scrollTo("AniList: Artwork season · preferred for artwork")
            activate("Save changes")
            assertEquals(listOf(second, first.copy(isPriority = true)), assertNotNull(saved).references)
        }
    }

    @Test
    fun failedLookupAndApplyingOnlyAnExplicitFieldPreserveTheDraft() = runBlocking {
        withAniListFixture { provider ->
            val linked = Reference(note = "Season", alId = "42", name = "Fixture Season", progress = 3)
            val entry = EntryData(title = "Original", episodesTotal = 20, releasingEvery = ReleaseSchedule.Thursday, references = listOf(linked))
            withEditor(600, 600, fixture = entry, api = provider.api) {
                setText("Anime Name", "My local draft")
                scrollTo("AniList metadata")
                activate("AniList metadata")
                awaitText("Retry AniList")
                assertFalse(hasText("Apply selected fields"))
                activate("Back to entry")
                scrollTo("Anime Name", direction = -1f)
                assertEquals("My local draft", fieldText("Anime Name"))
                provider.failMetadata.set(false)
                scrollTo("AniList metadata")
                activate("AniList metadata")
                awaitText("Choose fields to apply")
                assertFalse(isActionEnabled("Apply selected fields"), "Existing drafts start with no replacement fields selected")
                scrollTo("Linked episodes: 12")
                activate("Linked episodes: 12")
                activate("Apply selected fields")
                activate("Yes")
                scrollTo("Anime Name", direction = -1f)
                assertEquals("My local draft", fieldText("Anime Name"))
                activate("Save changes")
                val draft = assertNotNull(saved)
                assertEquals("My local draft", draft.title)
                assertEquals(12, draft.episodesTotal)
                assertEquals(ReleaseSchedule.Thursday, draft.releasingEvery)
                assertEquals(listOf(linked), draft.references)
                assertEquals(2, provider.requests.get())
            }
        }
    }


    @Test
    fun checkingAllMetadataKeepsTheDraftWeekdayWhenAiringIsUnknown() {
        val upcoming = Instant.now().plusSeconds(86_400).epochSecond
        withLookup(
            """{"data":{"Media":{"id":42,"type":"ANIME","status":"RELEASING","episodes":12,
                "nextAiringEpisode":{"airingAt":$upcoming}}}}""",
        ) { api, requests ->
            val entry = EntryData(title = "My draft", episodesTotal = 20, releasingEvery = ReleaseSchedule.Thursday,
                references = listOf(Reference(note = "Season", alId = "42", name = "Fixture Season")))
            withEditor(600, 600, fixture = entry, api = api) {
                scrollTo("AniList metadata")
                activate("AniList metadata")
                awaitText("Choose fields to apply")
                scrollTo("Check all")
                activate("Check all")
                val airingIsUnavailable = hasText("Airing: Unknown") && !isActionEnabled("Airing: Unknown")
                activate("Apply selected fields")
                activate("Yes")
                activate("Save changes")

                val draft = assertNotNull(saved)
                assertEquals(12, draft.episodesTotal, "Check all must still apply the known episode total")
                assertEquals(ReleaseSchedule.Thursday, draft.releasingEvery)
                assertTrue(airingIsUnavailable, "An unknown weekday must not be offered as a replacement")
                assertEquals(1, requests.size)
            }
        }
    }

    @Test
    fun metadataReviewAddsOnlySelectedTagsAndRetainsDraftAndLegacyTagsAfterReopen() = runBlocking {
        withEditorTags {
            withAniListFixture { provider ->
                provider.failMetadata.set(false)
                val legacy = TagsController.addTag("Legacy personal", "#ffcc99", TagType.GENRE)
                val duplicateLegacy = TagsController.addTag("Already normalized", "#abcdef", TagType.GENRE)
                val unselected = TagsController.addTag("Shared community tag", "#99ff99", TagType.GENRE)
                val personal = TagsController.addTag("Watch together", "#ffffff", TagType.GENRE)
                val entry = EntryData(title = "My draft", genreIds = listOf(unselected, duplicateLegacy),
                    tagIds = listOf(legacy, duplicateLegacy),
                    references = listOf(Reference(note = "Season", alId = "42", name = "Fixture Season")))
                withEditor(420, 550, fixture = entry, api = provider.api) {
                    setText("Anime Name", "My edited title")
                    focusField("Personal tags")
                    type("Watch")
                    pressEnter()
                    focusField("Personal tags")
                    type("Custom queue")
                    click("Create tag")
                    click("Confirm/Create/Apply")
                    val custom = TagsController.tags.single { it.name == "Custom queue" }.id
                    val initialIds = setOf(legacy, duplicateLegacy, unselected, personal, custom)
                    focusField("Personal tags")
                    type("Not yet applied")

                    scrollTo("AniList metadata")
                    activate("AniList metadata")
                    awaitText("Choose fields to apply")
                    scrollTo("Unchecked suggestion")
                    activate("Unchecked suggestion")
                    activate("Back to entry")
                    assertNull(saved)
                    assertEquals(initialIds, TagsController.tags.map { it.id }.toSet(),
                        "Cancelling a selection must not create a tag")
                    scrollTo("Personal tags", direction = -1f)
                    assertEquals("Not yet applied", fieldText("Personal tags"))

                    scrollTo("AniList metadata")
                    activate("AniList metadata")
                    awaitText("Choose fields to apply")
                    scrollTo("Unchecked suggestion")
                    activate("Unchecked suggestion") // Clear the selection retained by the review dialog.
                    scrollTo("Imported genre", direction = -1f)
                    activate("Imported genre")
                    activate("Apply selected fields")
                    activate("Yes")
                    scrollTo("Personal tags", direction = -1f)
                    assertEquals("Not yet applied", fieldText("Personal tags"))
                    activate("Save changes")

                    val draft = assertNotNull(saved)
                    val imported = TagsController.tags.single { it.name == "Imported genre" }.id
                    val expectedIds = initialIds + imported
                    assertEquals("My edited title", draft.title)
                    assertEquals(expectedIds, draft.genreIds.toSet())
                    assertEquals(draft.genreIds.distinct(), draft.genreIds)
                    assertEquals(emptyList(), draft.tagIds, "Legacy tag IDs are normalized into genre membership")
                    assertFalse(TagsController.tags.any { it.name == "Unchecked suggestion" })
                    assertFalse(TagsController.tags.any { it.name == "Not yet applied" })
                    assertEquals(1, provider.requests.get(), "Reopening the same review uses the explicit cached preview")
                    assertDraftTagsAfterReopen(entry, draft, expectedIds)
                }
            }
        }
    }

    @Test
    fun selectedLinkedSeasonTotalSurvivesReopenWithoutChangingOtherTracking() = runBlocking {
        withEditorTags {
            withAniListFixture { provider ->
                provider.failMetadata.set(false)
                provider.mediaById.set(mapOf(
                    42 to """{"id":42,"type":"ANIME","episodes":12,"title":{"english":"Provider title"}}""",
                    43 to """{"id":43,"type":"ANIME","episodes":null}""",
                    44 to """{"id":44,"type":"ANIME","episodes":6}""",
                ))
                val tag = TagsController.addTag("Local tag", "#abcdef", TagType.GENRE)
                val storedTag = TagEntity(id = tag, name = "Local tag", color = "#abcdef", type = TagType.GENRE)
                val directory = Files.createTempDirectory("editor-linked-total-").toFile()
                val database = directory.resolve("library.db").absolutePath
                try {
                    val parent = AnimeEntryEntity(animeName = "My draft", description = "My notes", rating = -1f,
                        status = Status.Paused.id, episodesTotal = 28, episodesProgress = 18, genreTagIds = listOf(tag))
                    val seeded = withDatabase(database) { db ->
                        assertNotNull(db.saveEditorEntry(parent, listOf(storedTag), listOf(
                            ReferenceEntity(entryId = 0, note = "Manual", anilistId = "", orderIndex = 0, progress = 2, total = 9),
                            ReferenceEntity(entryId = 0, note = "Linked", anilistId = "42", orderIndex = 1,
                                progress = 12, total = 15, status = Status.Paused.id),
                            ReferenceEntity(entryId = 0, note = "Unknown", anilistId = "43", orderIndex = 2, total = 4),
                            ReferenceEntity(entryId = 0, note = "Too short", anilistId = "44", orderIndex = 3, progress = 7, total = 8),
                        ), expectedRevision = null))
                    }
                    val entry = EntryData(title = parent.animeName, description = parent.description, rating = parent.rating,
                        status = Status.Paused, episodesTotal = parent.episodesTotal, episodesProgress = parent.episodesProgress,
                        genreIds = listOf(tag), references = seeded.references.map { it.toReference() })
                    val draft = withEditor(300, 220, fixture = entry, api = provider.api, fontScale = 1.3f) {
                        scrollTo("AniList metadata")
                        activate("AniList metadata")
                        awaitText("Choose fields to apply")
                        assertFalse(isActionEnabled("Apply selected fields"))
                        awaitText("Linked episode total is unknown.")
                        assertFalse(hasText("Season 1 · Manual"))
                        val choice = "Season 2: 12 episodes"
                        assertEquals(ToggleableState.Off, checkboxState(choice))
                        scrollTo(choice)
                        activate(choice)
                        assertEquals(ToggleableState.On, checkboxState(choice))
                        assertTrue(hasText("Episode total unknown on AniList."))
                        assertTrue(hasText("6 episodes is below your progress (7)."))
                        assertFalse(isActionEnabled("Season 4: 6 episodes"))
                        activate("Apply selected fields")
                        activate("Yes")
                        activate("Save changes")
                        assertNotNull(saved)
                    }
                    val expected = entry.references.map { if (it.alId == "42") it.copy(total = 12) else it }
                    assertEquals(entry.copy(references = expected), draft)
                    assertEquals(listOf(storedTag.id), TagsController.tags.map { it.id })
                    withDatabase(database) { db ->
                        assertNotNull(db.saveEditorEntry(parent.copy(id = seeded.id, animeName = draft.title.orEmpty(),
                            description = draft.description, rating = draft.rating, status = draft.status.id,
                            episodesTotal = draft.episodesTotal, episodesProgress = draft.episodesProgress, genreTagIds = draft.genreIds),
                            listOf(storedTag), draft.references.mapIndexed { index, ref ->
                                ReferenceEntity(id = ref.persistedId, entryId = seeded.id, note = ref.note, name = ref.name,
                                    anilistId = ref.alId, orderIndex = index, isPriority = ref.isPriority,
                                    progress = ref.progress, total = ref.total, status = ref.status?.id)
                            }, expectedRevision = seeded.revision))
                    }
                    withDatabase(database) { db ->
                        val (row, tags) = db.tagDao().getEntriesWithTags().single()
                        assertEquals(parent.copy(id = seeded.id), row)
                        assertEquals(listOf(storedTag), tags)
                        assertEquals(expected, db.referenceDao().getByEntryId(seeded.id).map { it.toReference() })
                    }
                    assertEquals(3, provider.requests.get())
                } finally {
                    directory.deleteRecursively()
                }
            }
        }
    }

    @Test
    fun quickAddStillOpensReviewWithTheSelectedSearchTitleAndInitialFields() = runBlocking {
        withAniListFixture { provider ->
            provider.failMetadata.set(false)
            withEditor(600, 600, fixture = null, api = provider.api, quickAddTitle = "Fixture Season") {
                awaitText("Choose fields to apply")
                assertTrue(hasText("Fixture Season"))
                assertTrue(isActionEnabled("Apply selected fields"), "Quick Add still starts with metadata selected")
                activate("Apply selected fields")
                activate("Yes")
                assertEquals("Fixture Season", fieldText("Anime Name"))
                activate("Create entry")
                val draft = assertNotNull(saved)
                assertEquals("Fixture Season", draft.title)
                assertEquals(12, draft.episodesTotal)
                assertEquals("42", draft.references.single().alId)
                assertNull(draft.references.single().total, "Quick Add must not preselect a part total")
                assertEquals(1, provider.requests.get())
            }
        }
    }

    @Test
    fun mangaPreviewShowsOnlyKnownCatalogDetailsAndAppliesOneChapterTotal() = runBlocking {
        withAniListFixture { provider ->
            provider.failMetadata.set(false)
            provider.mediaById.set(mapOf(
                42 to """{"id":42,"type":"MANGA","chapters":63,"volumes":8,"format":"MANGA","meanScore":87}""",
                43 to """{"id":43,"type":"MANGA","chapters":0,"volumes":0,"format":null,"meanScore":0}""",
            ))
            val known = Reference(note = "Main story", alId = "42", progress = 5, total = 61)
            val unknown = Reference(note = "Side story", alId = "43", total = 20)
            val entry = EntryData(title = "My manga", type = EntryType.Manga, episodesTotal = 84, episodesProgress = 5,
                rating = 9.5f, references = listOf(known, unknown))
            withEditor(380, 300, forManga = true, fixture = entry, api = provider.api) {
                scrollTo("AniList metadata")
                activate("AniList metadata")
                awaitText("Choose fields to apply")
                assertTrue(hasText("Manga · Volumes: 8 · AniList community score: 87%"))
                assertFalse(hasText("Volumes: 0"))
                assertFalse(hasText("AniList community score: 0%"))
                assertTrue(hasText("Chapter total unknown on AniList."))
                assertTrue(hasText("Linked chapter total is unknown."))
                val choice = "Part 1: 63 chapters"
                assertEquals(ToggleableState.Off, checkboxState(choice))
                scrollTo(choice)
                activate(choice)
                activate("Apply selected fields")
                activate("Yes")
                scrollTo("Ch. Total")
                assertEquals("63", fieldText("Ch. Total"))
                activate("Save changes")
                assertEquals(entry.copy(references = listOf(known.copy(total = 63), unknown)), saved)
                assertEquals(2, provider.requests.get())
            }
        }
    }

    @Test
    fun aLinkedEntryTotalBelowEntryProgressIsNotOffered() = runBlocking {
        withAniListFixture { provider ->
            provider.failMetadata.set(false)
            val linked = Reference(note = "Season", alId = "42", progress = 3)
            val entry = EntryData(title = "My draft", episodesTotal = 18, episodesProgress = 13, references = listOf(linked))
            withEditor(420, 420, fixture = entry, api = provider.api) {
                scrollTo("AniList metadata")
                activate("AniList metadata")
                awaitText("Linked episode total (12) is below your entry progress (13).")
                assertFalse(hasText("Linked episodes: 12"))
                val choice = "Season 1: 12 episodes"
                scrollTo(choice)
                activate(choice)
                activate("Apply selected fields")
                activate("Yes")
                activate("Save changes")
                assertEquals(entry.copy(references = listOf(linked.copy(total = 12))), saved)
            }
        }
    }

    @Test
    fun duplicateNumericAliasesHaveReadOnlyCatalogDetailsButNoPartChoice() = runBlocking {
        withAniListFixture { provider ->
            provider.failMetadata.set(false)
            provider.mediaById.set(mapOf(
                42 to """{"id":42,"type":"ANIME","episodes":12,"duration":24,"format":"TV","meanScore":75}""",
                43 to """{"id":43,"type":"ANIME","episodes":8,"duration":null,"format":"TV_SHORT"}""",
            ))
            val first = Reference(note = "First", alId = "0042", progress = 4)
            val duplicate = Reference(note = "Alias", alId = "42", total = 2)
            val other = Reference(note = "Other", alId = "43", total = 9)
            val entry = EntryData(title = "My anime", references = listOf(first, duplicate, other))
            withEditor(420, 420, fixture = entry, api = provider.api) {
                scrollTo("AniList metadata")
                activate("AniList metadata")
                awaitText("Choose fields to apply")
                assertTrue(hasText("TV · Approx. runtime: 4h 48m · AniList community score: 75%"))
                assertTrue(hasText("TV short"), "An episode count without a duration must not show an approximate runtime")
                assertTrue(hasText("Total not offered: this link or part is duplicated."))
                assertFalse(hasText("Season 1: 12 episodes"))
                assertFalse(hasText("Season 2: 12 episodes"))
                assertTrue(hasText("Linked episodes: 20"), "Legacy entry aggregate deduplicates the two aliases")
                val choice = "Season 3: 8 episodes"
                scrollTo(choice)
                activate(choice)
                activate("Apply selected fields")
                activate("Yes")
                activate("Save changes")
                assertEquals(entry.copy(references = listOf(first, duplicate, other.copy(total = 8))), saved)
                assertEquals(2, provider.requests.get())
            }
        }
    }

    private suspend fun assertDraftTagsAfterReopen(original: EntryData, draft: EntryData, expected: Set<Int>) {
        val directory = Files.createTempDirectory("editor-tags-").toFile()
        val database = directory.resolve("library.db").absolutePath
        try {
            fun tagsFor(ids: List<Int>) = TagsController.tags.filter { it.id in ids }
                .map { TagEntity(id = it.id, name = it.name, color = it.color, type = it.type) }
            withDatabase(database) { db ->
                val initialIds = (original.genreIds + original.tagIds).distinct()
                val seeded = assertNotNull(db.saveEditorEntry(
                    AnimeEntryEntity(animeName = original.title.orEmpty(), genreTagIds = initialIds),
                    tagsFor(initialIds), emptyList(), expectedRevision = null,
                ))
                assertNotNull(db.saveEditorEntry(
                    AnimeEntryEntity(id = seeded.id, animeName = draft.title.orEmpty(), genreTagIds = draft.genreIds),
                    tagsFor(draft.genreIds), emptyList(), expectedRevision = seeded.revision,
                ))
            }
            withDatabase(database) { db ->
                val (entry, tags) = db.tagDao().getEntriesWithTags().single()
                assertEquals(draft.title, entry.animeName)
                assertEquals(expected, tags.map { it.id }.toSet())
                assertEquals("#ffcc99", tags.single { it.name == "Legacy personal" }.color)
                assertEquals("#99ff99", tags.single { it.name == "Shared community tag" }.color)
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    private suspend fun <T> withDatabase(path: String, block: suspend (AppDatabase) -> T): T {
        val db = getRoomDatabase(Room.databaseBuilder<AppDatabase>(path))
        try {
            return block(db)
        } finally {
            db.close()
        }
    }

    private suspend fun editAndReopenTrackingEntry(
        parent: AnimeEntryEntity,
        references: List<ReferenceEntity> = emptyList(),
        api: ApiHandler? = null,
        edit: suspend Editor.() -> Unit,
    ): Pair<AnimeEntryEntity, List<ReferenceEntity>> {
        val directory = Files.createTempDirectory("editor-tracking-").toFile()
        val path = directory.resolve("library.db").absolutePath
        try {
            val seed = withDatabase(path) { db ->
                assertNotNull(db.saveEditorEntry(parent, emptyList(), references, expectedRevision = null))
            }
            val entry = EntryData(title = parent.animeName, releaseYear = parent.releaseYear,
                status = assertNotNull(Status.fromId(parent.status)), episodesProgress = parent.episodesProgress,
                episodesTotal = parent.episodesTotal, rewatches = parent.rewatches,
                references = seed.references.map { it.toReference() }, trackingRevision = seed.revision)
            withEditor(680, 730, fixture = entry, api = api, databasePath = path) {
                edit()
                activate("Save changes")
                val draft = assertNotNull(saved)
                val model = AnimeViewModel()
                val writer = AnimeViewModel::class.java.getDeclaredField("database").run {
                    isAccessible = true
                    get(model) as AppDatabase
                }
                try {
                    val result = CompletableDeferred<EditorSaveResult>()
                    model.upsertAnimeEntry(seed.id, draft.copy(trackingRevision = seed.revision)) { result.complete(it) }
                    assertEquals(EditorSaveResult.Saved, kotlinx.coroutines.withTimeout(5_000) { result.await() })
                } finally {
                    model.viewModelScope.cancel()
                    writer.close()
                    EntriesController.clearAllEntries()
                }
            }
            return withDatabase(path) { db ->
                db.getDao().getAll().single() to db.referenceDao().getByEntryId(seed.id)
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    private class AniListFixture : AutoCloseable {
        val failMetadata = AtomicBoolean(true)
        val mediaById = AtomicReference<Map<Int, String>>(emptyMap())
        val requests = AtomicInteger()
        val searchEpisodeCount = AtomicReference<Int?>(null)
        val requestedSearchEpisodes = AtomicBoolean(false)
        private val unexpectedRequest = AtomicReference<String?>(null)
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val api = ApiHandler(DesktopApiAuthorizationHandler(), "http://127.0.0.1:${server.address.port}/")

        init {
            server.createContext("/") { exchange ->
                exchange.use {
                    val request = Json.parseToJsonElement(it.requestBody.bufferedReader().readText()).jsonObject
                    val query = request["query"]?.jsonPrimitive?.contentOrNull.orEmpty().trimStart()
                    val variables = request.getValue("variables").jsonObject
                    requests.incrementAndGet()
                    val authenticated = it.requestHeaders.getFirst("Authorization") != null
                    if (it.requestMethod != "POST" || authenticated || !query.startsWith("query ") ||
                        (!variables.containsKey("search") && !variables.containsKey("id"))) {
                        unexpectedRequest.set("${it.requestMethod} ${query.lineSequence().firstOrNull()} ${variables.keys}, authenticated=$authenticated")
                        it.sendResponseHeaders(400, -1)
                        return@createContext
                    }
                    val body = when {
                        variables.containsKey("search") -> {
                            val requestedEpisodes = query.lineSequence().any { it.trim() == "episodes" }
                            requestedSearchEpisodes.set(requestedEpisodes)
                            val episodeField = if (requestedEpisodes) ",\"episodes\":${searchEpisodeCount.get()}" else ""
                            """{"data":{"Page":{"media":[{"id":42,"title":{"english":"Fixture Season","native":null}$episodeField}]}}}"""
                        }
                        failMetadata.get() -> """{"errors":[{"message":"fixture offline"}]}"""
                        else -> {
                            val id = variables.getValue("id").jsonPrimitive.content.toInt()
                            val media = mediaById.get()[id]?.let { configured ->
                                // Only return format if requested; a fixture must not invent unqueried fields.
                                val item = Json.parseToJsonElement(configured).jsonObject
                                if (query.lineSequence().none { it.trim() == "format" }) {
                                    kotlinx.serialization.json.JsonObject(item - "format").toString()
                                } else configured
                            } ?: """{"id":42,"type":"ANIME","episodes":12,"title":{"english":"Provider title"},"genres":["Imported genre"],"tags":[{"name":"Shared community tag","rank":95},{"name":"Unchecked suggestion","rank":90}]}"""
                            """{"data":{"Media":$media}}"""
                        }
                    }.encodeToByteArray()
                    it.responseHeaders.set("Content-Type", "application/json")
                    it.sendResponseHeaders(200, body.size.toLong())
                    it.responseBody.write(body)
                }
            }
            server.start()
        }

        override fun close() {
            api.client?.close()
            server.stop(0)
            assertNull(unexpectedRequest.get(), "The editor may only send unauthenticated GraphQL queries")
        }
    }

    private inline fun withAniListFixture(test: (AniListFixture) -> Unit) = AniListFixture().use(test)

    private inline fun withEditorTags(test: () -> Unit) {
        TagsController.clear()
        try {
            test()
        } finally {
            TagsController.clear()
        }
    }

    private inline fun <T> withEditor(
        width: Int, height: Int, forManga: Boolean = false,
        noinline chooseArtwork: suspend () -> Art? = { error("Unexpected artwork picker") },
        fixture: EntryData? = EntryData(title = "Example", episodesProgress = 1, episodesTotal = 12,
            type = if (forManga) EntryType.Manga else EntryType.Anime),
        api: ApiHandler? = null,
        quickAddTitle: String? = null,
        fontScale: Float = 1f,
        ratingSettings: Settings = Settings(),
        databasePath: String? = null,
        test: Editor.() -> T,
    ): T {
        FileKit.init(appId = "AniBeaver-EditEntryPopupLayoutTest")
        startKoin { modules(module {
            api?.let { handler -> single<ApiHandler> { handler } }
            databasePath?.let { path -> single<RoomDatabase.Builder<AppDatabase>> { Room.databaseBuilder<AppDatabase>(path) } }
        }) }
        try {
            return Editor(width, height, forManga, chooseArtwork, fixture, quickAddTitle, fontScale, ratingSettings).use(test)
        } finally {
            DialogState.dismiss()
            stopKoin()
        }
    }

    private class Editor(
        val width: Int, val height: Int, forManga: Boolean, chooseArtwork: suspend () -> Art?, fixture: EntryData?,
        quickAddTitle: String?, fontScale: Float, ratingSettings: Settings,
    ) : AutoCloseable {
        var saved: EntryData? = null
            private set
        private var show by mutableStateOf(true)
        val isOpen get() = show
        private val owners = mutableListOf<SemanticsOwner>()
        private val scene = CanvasLayersComposeScene(
            size = IntSize(width, height), density = Density(1f, fontScale), coroutineContext = Dispatchers.Unconfined,
            platformContext = object : PlatformContext by PlatformContext.Empty {
                override val windowInfo = object : WindowInfo by PlatformContext.Empty.windowInfo {
                    override val containerSize = IntSize(width, height)
                }
                override val semanticsOwnerListener = object : PlatformContext.SemanticsOwnerListener {
                    override fun onSemanticsOwnerAppended(semanticsOwner: SemanticsOwner) { owners += semanticsOwner }
                    override fun onSemanticsOwnerRemoved(semanticsOwner: SemanticsOwner) { owners -= semanticsOwner }
                    override fun onSemanticsChange(semanticsOwner: SemanticsOwner) = Unit
                    override fun onLayoutChange(semanticsOwner: SemanticsOwner, semanticsNodeId: Int) = Unit
                }
            }
        )
        private val surface = Surface.makeRasterN32Premul(width, height)
        private var time = 0L

        init {
            scene.setContent {
                AniBeaverTheme(darkTheme = true) {
                    EditEntryPopup(show, { show = false }, { saved = it; show = false }, quickAddTitle != null,
                        if (quickAddTitle != null) "42" else "", fixture, forManga, chooseArtwork = chooseArtwork,
                        aniListSearchTitle = quickAddTitle, ratingSettings = ratingSettings)
                    DialogPopupHost()
                }
            }
            render()
        }

        fun render() = repeat(5) {
            time += 16_000_000L
            scene.render(surface.canvas.asComposeCanvas(), time)
        }

        private fun nodes(merged: Boolean = false) = owners.last().getAllSemanticsNodes(mergingEnabled = merged)
        private fun SemanticsNode.hasText(label: String) = config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }
        private fun SemanticsNode.visible() = boundsInRoot.width > 0 && boundsInRoot.height > 0

        fun assertLabelFits(label: String): androidx.compose.ui.geometry.Rect {
            val node = assertNotNull(nodes().firstOrNull { it.hasText(label) && it.visible() }, "$label is not visible at ${width}×$height dp")
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
            val layout = layouts.single()
            assertEquals(1, layout.lineCount, "$label wraps at ${width}×$height dp")
            return node.boundsInRoot
        }

        fun scrollTo(
            label: String, direction: Float = 1f, description: Boolean = false,
            editableText: String? = null, before: String? = null,
        ) {
            repeat(100) {
                if (before != null) assertFalse(hasVisibleText(before), "$label must be reachable before $before")
                if (nodes(merged = editableText != null).any { (if (description) label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    else it.hasText(label)) && (editableText == null || it.config.getOrNull(SemanticsProperties.EditableText)?.text == editableText) &&
                    it.boundsInRoot.height >= 12f && it.visible() }) return
                val scroll = nodes().first { it.config.contains(SemanticsActions.ScrollBy) }
                assertTrue(scroll.config[SemanticsActions.ScrollBy].action!!.invoke(0f, direction * 28f))
                render()
            }
            val bounds = nodes().filter { it.hasText(label) }.map { it.boundsInRoot }
            val offsets = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) }
                .map { "${it.value()}/${it.maxValue()}" }
            fail("Scrolling did not reveal $label at ${width}×$height dp: bounds=$bounds, scroll=$offsets")
        }

        fun actionBounds(label: String): Rect {
            val bounds = nodes(merged = true).first {
                it.hasText(label) && it.config.contains(SemanticsActions.OnClick) && it.visible()
            }.boundsInRoot
            assertTrue(bounds.height >= 40f && bounds.width >= 48f, "$label is clipped: $bounds")
            return bounds
        }

        fun descriptionBounds(label: String): Rect {
            val node = assertNotNull(nodes(merged = true).firstOrNull {
                label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() && it.visible() &&
                    it.config.contains(SemanticsActions.OnClick)
            }, "$label is not visible without scrolling at ${width}×$height dp")
            assertEquals(node.size.height.toFloat(), node.boundsInRoot.height, "$label is vertically clipped")
            assertEquals(node.size.width.toFloat(), node.boundsInRoot.width, "$label is horizontally clipped")
            return node.boundsInRoot
        }

        private fun editable(label: String): SemanticsNode = assertNotNull(nodes(merged = true).firstOrNull {
            it.hasText(label) && it.config.contains(SemanticsActions.SetText) && it.visible()
        }, "$label is not a visible field")

        fun editableBounds(label: String): Rect = editable(label).boundsInRoot

        fun awaitFullField(label: String) {
            repeat(8) {
                val field = editable(label)
                if (field.boundsInRoot.height == field.size.height.toFloat()) return
                render()
            }
            val field = editable(label)
            assertEquals(field.size.height.toFloat(), field.boundsInRoot.height, "$label is vertically clipped")
        }

        fun capture(name: String) {
            val directory = System.getenv("ANIBEAVER_EDITOR_SCREENSHOTS")?.let { java.io.File(it) } ?: return
            directory.mkdirs()
            surface.makeImageSnapshot().use { image ->
                assertNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { data ->
                    directory.resolve("$name.png").writeBytes(data.bytes)
                }
            }
        }

        fun activate(label: String) {
            assertLabelFits(label)
            val button = nodes(merged = true).first { it.hasText(label) && it.config.contains(SemanticsActions.OnClick) && it.visible() }
            assertTrue(button.config[SemanticsActions.RequestFocus].action!!.invoke())
            render()
            pressEnter()
        }

        fun click(label: String) {
            assertLabelFits(label)
            val node = nodes(merged = true).first { it.hasText(label) && it.visible() && it.config.contains(SemanticsActions.OnClick) }
            assertTrue(node.config[SemanticsActions.OnClick].action!!.invoke())
            render()
        }

        fun pressEnter() = press(Key.Enter)

        fun press(key: Key) {
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
            render()
        }

        fun type(text: String) {
            text.forEach { char ->
                val event = java.awt.event.KeyEvent(
                    java.awt.Canvas(), java.awt.event.KeyEvent.KEY_TYPED,
                    0L, 0, java.awt.event.KeyEvent.VK_UNDEFINED, char,
                )
                scene.sendKeyEvent(KeyEvent(Key.Unknown, KeyEventType.Unknown, char.code, nativeEvent = event))
                render()
            }
        }

        fun hasText(label: String) = nodes().any { it.hasText(label) }
        fun awaitMenuClosed(label: String) {
            repeat(20) {
                if (!isActionEnabled(label)) return
                render()
            }
            fail("Menu item $label is still visible after selection")
        }
        fun hasVisibleText(label: String) = nodes().any { it.hasText(label) && it.visible() }

        suspend fun awaitText(label: String) {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (!hasText(label) && System.nanoTime() < deadline) {
                kotlinx.coroutines.delay(10)
                render()
            }
            assertTrue(hasText(label), "Timed out waiting for $label; layers=" + owners.map { owner ->
                owner.getAllSemanticsNodes(mergingEnabled = false)
                    .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map(AnnotatedString::text) }
            })
        }

        fun fieldText(label: String) = nodes(merged = true).first { it.hasText(label) && it.visible() }
            .config[SemanticsProperties.EditableText].text

        fun focusField(label: String) {
            val field = nodes(merged = true).first {
                it.hasText(label) && it.config.contains(SemanticsActions.RequestFocus) && it.visible()
            }
            assertTrue(field.config[SemanticsActions.RequestFocus].action!!.invoke())
            render()
        }

        fun isFocused(label: String) = nodes(merged = true).any {
            it.hasText(label) && it.config.getOrNull(SemanticsProperties.Focused) == true
        }

        fun tabFromNameToTags() {
            focusField("Anime Name")
            assertTrue(isFocused("Anime Name"))
            press(Key.Tab)
            assertTrue(isFocused("Rating"), "Rating follows the title in the header")
            repeat(3) {
                if (isFocused("Personal tags")) return
                press(Key.Tab)
            }
            assertTrue(isFocused("Personal tags"), "Tab through the header must reach personal tags")
        }

        fun checkboxState(label: String) = nodes(merged = true).singleOrNull {
            it.hasText(label) && it.config.getOrNull(SemanticsProperties.Role) == Role.Checkbox
        }?.config?.getOrNull(SemanticsProperties.ToggleableState)

        fun isActionEnabled(label: String) = nodes(merged = true).any {
            it.hasText(label) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)
        }

        fun activateDescription(label: String, inRow: String? = null) {
            val actions = nodes(merged = true).filter {
                label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() && it.visible() &&
                    it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)
            }
            val rowTop = inRow?.let { note -> nodes(merged = true).first {
                it.config.getOrNull(SemanticsProperties.EditableText)?.text == note
            }.boundsInRoot.top }
            val button = if (rowTop == null) actions.firstOrNull() else actions.minByOrNull {
                kotlin.math.abs(it.boundsInRoot.top - rowTop)
            }
            assertNotNull(button, "$label is not a visible action")
            assertTrue(button.config[SemanticsActions.OnClick].action!!.invoke())
            render()
        }

        fun chooseCover() {
            scrollTo("Choose cover artwork", description = true)
            val button = nodes(merged = true).first {
                it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().contains("Choose cover artwork") && it.visible()
            }
            assertTrue(button.config[SemanticsActions.OnClick].action!!.invoke())
            render()
        }

        fun trySaveWhileArtworkPending() {
            val button = nodes(merged = true).first { it.hasText("Save changes") && it.visible() }
            button.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
            render()
        }

        fun setSearchText(query: String) {
            val field = nodes(merged = true).single { it.config.contains(SemanticsActions.SetText) }
            assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(query)))
            render()
        }

        suspend fun selectFixtureSeason() {
            awaitText("Search AniList for anime")
            setSearchText("Fixture")
            awaitText("Fixture Season")
            pressEnter()
            awaitText("AniList metadata")
        }

        fun selectFieldText(label: String) {
            focusField(label)
            val field = editable(label)
            assertTrue(field.config[SemanticsActions.SetSelection].action!!.invoke(0, fieldText(label).length, false))
            render()
        }

        fun setText(label: String, value: String, renderAfter: Boolean = true) {
            val field = nodes(merged = true).first { it.hasText(label) && it.config.contains(SemanticsActions.SetText) && it.visible() }
            assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value)))
            if (renderAfter) render()
        }

        override fun close() {
            scene.close()
            surface.close()
        }
    }
}