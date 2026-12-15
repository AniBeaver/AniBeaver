package org.anibeaver.anibeaver.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.vinceglb.filekit.absolutePath
import androidx.room.RoomDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.ExportController
import org.anibeaver.anibeaver.core.ImageController
import org.anibeaver.anibeaver.core.materializeArtwork
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.EntryData
import org.anibeaver.anibeaver.core.datastructures.FilterData
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.db.createStandaloneTag
import org.anibeaver.anibeaver.db.daos.TagDao
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.EntryTagEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.entities.TagEntity
import org.anibeaver.anibeaver.db.getRoomDatabase
import org.anibeaver.anibeaver.db.readLibrarySnapshot
import org.anibeaver.anibeaver.db.restoreLibrary
import org.anibeaver.anibeaver.db.saveEntry
import org.anibeaver.anibeaver.ui.components.showAlert
import org.anibeaver.anibeaver.ui.modals.defaultFilterData
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.nio.file.Path
import java.nio.file.Files

class AnimeViewModel(
) : ViewModel(), KoinComponent {
    private val databaseBuilder: RoomDatabase.Builder<AppDatabase> by inject()
    private val database = getRoomDatabase(databaseBuilder)
    val animeDao = database.getDao()
    private val tagDao: TagDao = database.tagDao()
    private val referenceDao = database.referenceDao()
    private val artworkRestoreLock = Mutex()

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
        viewModelScope.launch {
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
                )
            )
        }
    }

    fun upsertAnimeEntry(entryId: Int?, entryData: EntryData) {
        viewModelScope.launch {
            val allTagIds = entryData.tagIds + entryData.studioIds + entryData.authorIds + entryData.genreIds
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
                studioTagIds = entryData.studioIds,
                authorTagIds = entryData.authorIds,
                genreTagIds = entryData.genreIds + entryData.tagIds,
                episodesTotal = entryData.episodesTotal,
                episodesProgress = entryData.episodesProgress,
                rewatches = entryData.rewatches,
                type = entryData.type.id,
            )
            val referenceEntities = entryData.references.mapIndexed { index, ref ->
                ReferenceEntity(
                    entryId = 0,
                    note = ref.note,
                    anilistId = ref.alId,
                    name = ref.name,
                    orderIndex = index,
                    isPriority = ref.isPriority
                )
            }
            val dbEntryId = try {
                database.saveEntry(entity, tagsToUpsert, referenceEntities)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showAlert("Could not save the entry. No library changes were saved.")
                return@launch
            }

            EntriesController.updateEntry(dbEntryId, entryData)
            EntriesController.entriesVersion++ // resort
        }
    }

    fun deleteAnimeEntry(entryId: Int?) {
        if (entryId == null) return

        viewModelScope.launch {
            animeDao.deleteById(entryId.toLong())
            EntriesController.deleteEntry(entryId)
        }
    }

    fun addStandaloneTag(name: String, color: String, type: TagType) {
        viewModelScope.launch {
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
        viewModelScope.launch {
            val tag = tagDao.getTagById(tagId)
            if (tag != null) {
                tagDao.deleteTag(tag)
            }
        }
    }

    fun updateTagType(tagId: Int, oldType: TagType, newType: TagType) {
        viewModelScope.launch {
            tagDao.upsertTag(
                TagEntity(
                    id = tagId,
                    name = TagsController.tags.first { it.id == tagId }.name,
                    color = TagsController.tags.first { it.id == tagId }.color,
                    type = newType
                )
            )

            val allEntries = animeDao.getAll()
            allEntries.forEach { entry ->
                val affectedEntry = when (oldType) {
                    TagType.GENRE -> tagId in entry.genreTagIds
                    TagType.STUDIO -> tagId in entry.studioTagIds
                    TagType.AUTHOR -> tagId in entry.authorTagIds
                }

                if (affectedEntry) {
                    val updatedEntry = entry.copy(
                        genreTagIds = when {
                            oldType == TagType.GENRE -> entry.genreTagIds - tagId
                            newType == TagType.GENRE -> entry.genreTagIds + tagId
                            else -> entry.genreTagIds
                        },
                        studioTagIds = when {
                            oldType == TagType.STUDIO -> entry.studioTagIds - tagId
                            newType == TagType.STUDIO -> entry.studioTagIds + tagId
                            else -> entry.studioTagIds
                        },
                        authorTagIds = when {
                            oldType == TagType.AUTHOR -> entry.authorTagIds - tagId
                            newType == TagType.AUTHOR -> entry.authorTagIds + tagId
                            else -> entry.authorTagIds
                        }
                    )
                    animeDao.upsert(updatedEntry)

                    tagDao.clearEntryTags(entry.id)
                    val tagLinks = sequence {
                        updatedEntry.genreTagIds.forEach { yield(EntryTagEntity(entry.id, it)) }
                        updatedEntry.studioTagIds.forEach { yield(EntryTagEntity(entry.id, it)) }
                        updatedEntry.authorTagIds.forEach { yield(EntryTagEntity(entry.id, it)) }
                    }.toList()
                    tagDao.upsertEntryTags(tagLinks)
                }
            }
        }
    }

    fun updateTag(tagId: Int, name: String, color: String, type: TagType) {
        viewModelScope.launch {
            tagDao.upsertTag(
                TagEntity(
                    id = tagId,
                    name = name,
                    color = color,
                    type = type
                )
            )
        }
    }

    fun deleteAllEntries() {
        viewModelScope.launch {
            animeDao.deleteAll()
            EntriesController.clearAllEntries()
        }
    }

    //TODO: is this all (IMPORT/EXPORT funct) really supposed to be here? Maybe ExportController instead
    suspend fun exportEntries(): String? {
        val (entries, references, tags) = database.readLibrarySnapshot()
        return ExportController.exportToFile(entries, references, tags)
    }

    suspend fun createBackup() {
        val (entries, references, tags) = database.readLibrarySnapshot()
        ExportController.createBackup(entries, references, tags)
    }

    suspend fun cleanUpUnusedArtwork() = artworkRestoreLock.withLock {
        val usedPaths = animeDao.getAll().flatMap { listOf(it.coverArtLocalPath, it.bannerArtLocalPath) }.toSet()
        ImageController.cleanUpImagesDir(usedPaths)
    }

    suspend fun importEntries(): Result<Unit> {
        val importResult = ExportController.importFromFile()
        if (importResult.isFailure) {
            return Result.failure(importResult.exceptionOrNull()!!)
        }

        val exportData = importResult.getOrNull()!!

        return try {
            artworkRestoreLock.withLock {
                val createdArtwork = mutableListOf<Path>()
                val restored = if (org.anibeaver.anibeaver.core.supportsPortableArtwork) withContext(Dispatchers.IO) {
                    exportData.materializeArtwork(Path.of(ImageController.imagesDir.absolutePath())) { createdArtwork.add(it) }
                } else exportData
                try {
                    database.restoreLibrary(restored)
                } catch (e: CancellationException) {
                    // Commit may already have succeeded; database-backed cleanup can reclaim unused files.
                    throw e
                } catch (e: Exception) {
                    withContext(Dispatchers.IO) {
                        createdArtwork.forEach { runCatching { Files.deleteIfExists(it) } }
                    }
                    throw e
                }
                EntriesController.clearAllEntries()
                reloadTagsAndEntries()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun reloadTagsAndEntries() {
        TagsController.clear()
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
            val references = referenceDao.getByEntryId(entry.id).map {
                println("[DEBUG] Loading reference: note='${it.note}', alId='${it.anilistId}', name='${it.name}'")
                org.anibeaver.anibeaver.core.datastructures.Reference(
                    note = it.note,
                    alId = it.anilistId,
                    name = it.name,
                    isPriority = it.isPriority
                )
            }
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
                    references = references
                )
            )
        }
    }
}