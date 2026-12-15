package org.anibeaver.anibeaver.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.vinceglb.filekit.absolutePath
import androidx.room.RoomDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.ExportController
import org.anibeaver.anibeaver.core.ImageController
import org.anibeaver.anibeaver.core.LibraryRestorePreview
import org.anibeaver.anibeaver.core.supportsPortableArtwork
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.FilterData
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.core.datastructures.withTagMembership
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.core.imports.MalExport
import org.anibeaver.anibeaver.db.MalImportPreview
import org.anibeaver.anibeaver.db.appendMalImport
import org.anibeaver.anibeaver.db.previewMalImport
import org.anibeaver.anibeaver.db.appendAniListAnime
import org.anibeaver.anibeaver.db.previewAniListImport
import org.anibeaver.anibeaver.core.sync.AniListImportRow
import org.anibeaver.anibeaver.core.sync.LocalPart
import org.anibeaver.anibeaver.core.sync.MediaKind
import org.anibeaver.anibeaver.core.sync.MediaKey
import org.anibeaver.anibeaver.core.sync.AniListWatchlistSnapshot
import org.anibeaver.anibeaver.db.AniListPullSelection
import org.anibeaver.anibeaver.db.applyAniListPull
import org.anibeaver.anibeaver.db.previewAniListPull
import org.anibeaver.anibeaver.db.progressKey
import org.anibeaver.anibeaver.db.createStandaloneTag
import org.anibeaver.anibeaver.db.daos.TagDao
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.entities.TagEntity
import org.anibeaver.anibeaver.db.entities.toReference
import org.anibeaver.anibeaver.db.getRoomDatabase
import org.anibeaver.anibeaver.db.readLibrarySnapshot
import org.anibeaver.anibeaver.db.applyLibraryRestore
import org.anibeaver.anibeaver.db.saveEditorEntry
import org.anibeaver.anibeaver.ui.components.showAlert
import org.anibeaver.anibeaver.ui.modals.defaultFilterData
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.nio.file.Path

// Covers Room commits and publication to the shared EntriesController cache.
internal val libraryWriteLock = Mutex()

internal enum class EditorSaveResult { Saved, Conflict, Failed }

class AnimeViewModel(
) : ViewModel(), KoinComponent {
    private val databaseBuilder: RoomDatabase.Builder<AppDatabase> by inject()
    private val database = getRoomDatabase(databaseBuilder)
    val animeDao = database.getDao()
    private val tagDao: TagDao = database.tagDao()
    private val referenceDao = database.referenceDao()
    private val artworkRestoreLock = libraryWriteLock

    internal suspend fun entryTrackingRevision(entryId: Int) = animeDao.trackingRevision(progressKey(entryId, null))

    internal suspend fun <T> withLibraryWrite(block: suspend () -> T): T = libraryWriteLock.withLock { block() }

    val entryController = EntriesController

    private val _animeFilterData = MutableStateFlow<FilterData?>(defaultFilterData)
    val animeFilterData: StateFlow<FilterData?> = _animeFilterData

    private val _mangaFilterData = MutableStateFlow<FilterData?>(defaultFilterData)
    val mangaFilterData: StateFlow<FilterData?> = _mangaFilterData

    private val _animeCollapsedStatuses = MutableStateFlow<Set<Int>>(emptySet())
    val animeCollapsedStatuses: StateFlow<Set<Int>> = _animeCollapsedStatuses

    private val _mangaCollapsedStatuses = MutableStateFlow<Set<Int>>(emptySet())
    val mangaCollapsedStatuses: StateFlow<Set<Int>> = _mangaCollapsedStatuses

    fun updateAnimeFilterData(filterData: FilterData?) {
        _animeFilterData.value = filterData
    }

    fun updateMangaFilterData(filterData: FilterData?) {
        _mangaFilterData.value = filterData
    }

    fun updateAnimeCollapsedStatuses(statuses: Set<Int>) {
        _animeCollapsedStatuses.value = statuses
    }

    fun updateMangaCollapsedStatuses(statuses: Set<Int>) {
        _mangaCollapsedStatuses.value = statuses
    }

    fun saveAnimeEntry() {
        editLibrary {
            val entryId = animeDao.upsert(
                AnimeEntryEntity(
                    animeName = "Plastic Memories",
                    episodesProgress = 12,
                    episodesTotal = 24,
                    status = Status.Watching.id
                )
            )

            entryController.addEntry(
                entryId.toInt(), EntryData(
                    title = "Plastic Memories",
                    episodesProgress = 12,
                    episodesTotal = 24,
                    trackingRevision = entryTrackingRevision(entryId.toInt()),
                )
            )
        }
    }

    internal fun upsertAnimeEntry(
        entryId: Int?,
        entryData: EntryData,
        onComplete: (EditorSaveResult) -> Unit = {
            when (it) {
                EditorSaveResult.Saved -> Unit
                EditorSaveResult.Conflict -> showAlert("This entry changed while you were editing.")
                EditorSaveResult.Failed -> showAlert("Could not save the entry. No library changes were saved.")
            }
        },
    ) {
        editLibrary {
            val allTagIds = (entryData.tagIds + entryData.studioIds + entryData.authorIds + entryData.genreIds).distinct()
            val currentData = allTagIds.fold(entryData) { draft, id ->
                draft.withTagMembership(id, TagsController.tags.firstOrNull { it.id == id }?.type)
            }
            val tagsToUpsert = allTagIds.mapNotNull { tagId ->
                TagsController.tags.firstOrNull { it.id == tagId }?.let { tag ->
                    TagEntity(
                        id = tag.id,
                        name = tag.name,
                        color = tag.color,
                        type = tag.type
                    )
                }
            }
            val entity = AnimeEntryEntity(
                id = entryId ?: 0,
                animeName = entryData.title ?: "",
                releaseYear = entryData.releaseYear,
                description = entryData.description,
                rating = entryData.rating,
                status = entryData.status.id,
                releasingEvery = entryData.releasingEvery.id,
                coverArtSource = entryData.coverArt.source,
                coverArtLocalPath = entryData.coverArt.localPath,
                bannerArtSource = entryData.bannerArt.source,
                bannerArtLocalPath = entryData.bannerArt.localPath,
                studioTagIds = currentData.studioIds,
                authorTagIds = currentData.authorIds,
                genreTagIds = currentData.genreIds,
                episodesTotal = entryData.episodesTotal,
                episodesProgress = entryData.episodesProgress,
                rewatches = entryData.rewatches,
                type = entryData.type.id,
            )
            val referenceEntities = entryData.references.mapIndexed { index, ref ->
                ReferenceEntity(
                    id = ref.persistedId,
                    entryId = 0,
                    note = ref.note,
                    anilistId = ref.alId,
                    name = ref.name,
                    orderIndex = index,
                    isPriority = ref.isPriority,
                    progress = ref.progress,
                    total = ref.total,
                    status = ref.status?.id,
                )
            }
            val saved = try {
                database.saveEditorEntry(entity, tagsToUpsert, referenceEntities, entryData.trackingRevision)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onComplete(EditorSaveResult.Failed)
                return@editLibrary
            }
            if (saved == null) {
                onComplete(EditorSaveResult.Conflict)
                return@editLibrary
            }

            EntriesController.updateEntry(saved.id, currentData.copy(
                trackingRevision = saved.revision, references = saved.references.map(ReferenceEntity::toReference),
            ))
            EntriesController.entriesVersion++ // resort
            onComplete(EditorSaveResult.Saved)
        }
    }

    fun deleteAnimeEntry(entryId: Int?) {
        if (entryId == null) return

        editLibrary {
            animeDao.deleteById(entryId.toLong())
            EntriesController.deleteEntry(entryId)
        }
    }

    fun addStandaloneTag(name: String, color: String, type: TagType) {
        editLibrary {
            try {
                createStandaloneTag(tagDao, name, color, type)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showAlert("Could not save the tag. Please try again.")
            }
        }
    }

    fun deleteTag(tagId: Int) {
        editLibrary {
            try {
                tagDao.deleteTagById(tagId)
                TagsController.removeTagById(tagId)
                EntriesController.applyTagMembershipChange(tagId, null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showAlert("Could not delete the tag.")
            }
        }
    }

    fun updateTag(tagId: Int, name: String? = null, color: String? = null, type: TagType? = null, onComplete: () -> Unit = {}) {
        editLibrary {
            try {
                val existing = TagsController.tags.firstOrNull { it.id == tagId } ?: return@editLibrary
                val updated = existing.copy(name = name ?: existing.name, color = color ?: existing.color, type = type ?: existing.type)
                if (tagDao.updateTagDetails(tagId, updated.name, updated.color, updated.type) == 0) {
                    tagDao.insertTag(TagEntity(tagId, updated.name, updated.color, updated.type))
                }
                TagsController.updateTag(tagId, updated.name, updated.color, updated.type)
                if (existing.type != updated.type) EntriesController.applyTagMembershipChange(tagId, updated.type)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showAlert("Could not update the tag.")
            } finally {
                onComplete()
            }
        }
    }

    fun deleteAllEntries() {
        editLibrary {
            animeDao.deleteAll()
            EntriesController.clearAllEntries()
        }
    }

    private fun editLibrary(block: suspend () -> Unit) {
        viewModelScope.launch { artworkRestoreLock.withLock { block() } }
    }

    suspend fun exportEntries(): String? {
        val (entries, references, tags) = database.readLibrarySnapshot()
        return ExportController.exportToFile(entries, references, tags)
    }

    suspend fun createBackup() {
        val (entries, references, tags) = database.readLibrarySnapshot()
        ExportController.createBackup(entries, references, tags)
    }

    fun cleanUpUnusedArtwork(): String {
        // Legacy exports can live outside the app, so neither the library nor the local
        // backup directory is a complete inventory of references to these files.
        return "No images were deleted. Older backups and exports may still need the original artwork files."
    }

    internal suspend fun inspectLibraryRestore() = ExportController.inspectRestoreFile()

    internal suspend fun applyLibraryRestore(preview: LibraryRestorePreview, createRecoveryBackup: Boolean): Result<String?> {
        return try {
            val recovery = artworkRestoreLock.withLock {
                val path = database.applyLibraryRestore(
                    preview,
                    recoveryBackup = if (createRecoveryBackup) ExportController::createRecoveryBackup else null,
                    imagesDir = if (supportsPortableArtwork) ({ Path.of(ImageController.imagesDir.absolutePath()) }) else null,
                )
                EntriesController.clearAllEntries()
                reloadTagsAndEntries()
                path
            }
            Result.success(recovery)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal suspend fun previewAniListAnime(rows: List<AniListImportRow>) = database.previewAniListImport(rows)

    internal suspend fun previewMalFile(source: MalExport) = database.previewMalImport(source)

    internal suspend fun applyMalFile(preview: MalImportPreview) = withLibraryWrite {
        // Once confirmed, keep cache publication paired with the committed insert even if Settings closes.
        withContext(NonCancellable) {
            database.appendMalImport(preview).also { result ->
                for ((id, row, revision) in result.added) {
                    EntriesController.updateEntry(id, EntryData(
                        title = row.title, releaseYear = "", status = row.status,
                        episodesProgress = row.progress, episodesTotal = row.total,
                        type = row.category, trackingRevision = revision,
                    ))
                }
            }
        }
    }

    internal suspend fun importAniListAnime(rows: List<AniListImportRow>): Int = artworkRestoreLock.withLock {
        val added = database.appendAniListAnime(rows)
        if (added > 0) reloadTagsAndEntries(refreshTags = false)
        added
    }

    internal suspend fun localAniListAnime(): List<LocalPart> {
        val (entries, references) = database.readLibrarySnapshot()
        return entries.filter { it.type == 0 }.flatMap { entry ->
            references[entry.id].orEmpty().mapNotNull { ref ->
                val id = ref.anilistId.toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                val status = when (ref.status?.let(Status::fromId)) {
                    Status.Watching -> "CURRENT"
                    Status.Completed -> "COMPLETED"
                    Status.Paused -> "PAUSED"
                    Status.Dropped -> "DROPPED"
                    Status.Planning -> "PLANNING"
                    null -> null
                }
                LocalPart("${entry.animeName} · ${ref.note}", MediaKey(MediaKind.ANIME, id), ref.progress, status)
            }
        }
    }

    internal suspend fun previewLinkedAniListSeasons(snapshot: AniListWatchlistSnapshot) = database.previewAniListPull(snapshot)

    internal suspend fun pullLinkedAniListSeasons(selections: List<AniListPullSelection>) = artworkRestoreLock.withLock {
        val result = database.applyAniListPull(selections)
        for ((entryId, references) in result.updatedReferences) {
            val entry = EntriesController.getEntryDataById(entryId) ?: continue
            EntriesController.updateEntry(entryId, entry.copy(
                trackingRevision = entryTrackingRevision(entryId), references = references.map(ReferenceEntity::toReference),
            ))
        }
        result
    }

    private suspend fun reloadTagsAndEntries(refreshTags: Boolean = true) {
        if (refreshTags) TagsController.clear()
        val tags = tagDao.getAllTags()
        TagsController.addAllTags(tags.map { tag ->
            org.anibeaver.anibeaver.core.datastructures.Tag(
                name = tag.name,
                color = tag.color,
                type = tag.type,
                id = tag.id
            )
        })

        val entryRelations = tagDao.getEntriesWithTags()
        val tagsByEntry = entryRelations.associateBy { it.entry.id }
        val entries = animeDao.getAll()

        for (entry in entries) {
            if (EntriesController.entries.any { it.id == entry.id }) continue
            val relation = tagsByEntry[entry.id]
            val references = referenceDao.getByEntryId(entry.id).map(ReferenceEntity::toReference)
            EntriesController.addEntry(
                entry.id,
                EntryData(
                    title = entry.animeName,
                    releaseYear = entry.releaseYear,
                    studioIds = relation?.tagsByType(TagType.STUDIO)
                        ?.map { it.id } ?: emptyList(),
                    authorIds = relation?.tagsByType(TagType.AUTHOR)
                        ?.map { it.id } ?: emptyList(),
                    genreIds = relation?.tagsByType(TagType.GENRE)
                        ?.map { it.id } ?: emptyList(),
                    description = entry.description,
                    rating = entry.rating,
                    status = Status.fromId(entry.status) ?: EntryData().status,
                    releasingEvery = org.anibeaver.anibeaver.core.datastructures.ReleaseSchedule.fromId(entry.releasingEvery)
                        ?: EntryData().releasingEvery,
                    tagIds = emptyList(),
                    coverArt = org.anibeaver.anibeaver.core.datastructures.Art(
                        source = entry.coverArtSource,
                        localPath = entry.coverArtLocalPath
                    ),
                    bannerArt = org.anibeaver.anibeaver.core.datastructures.Art(
                        source = entry.bannerArtSource,
                        localPath = entry.bannerArtLocalPath
                    ),
                    episodesTotal = entry.episodesTotal,
                    episodesProgress = entry.episodesProgress,
                    rewatches = entry.rewatches,
                    type = org.anibeaver.anibeaver.core.datastructures.EntryType.fromId(entry.type) ?: EntryData().type,
                    references = references,
                    trackingRevision = entryTrackingRevision(entry.id),
                )
            )
        }
    }
}