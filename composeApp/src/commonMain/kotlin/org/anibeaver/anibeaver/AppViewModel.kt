package org.anibeaver.anibeaver

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.RoomDatabase
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import org.anibeaver.anibeaver.core.EntriesController
import org.anibeaver.anibeaver.core.ExportController
import org.anibeaver.anibeaver.core.SettingsController
import org.anibeaver.anibeaver.core.TagsController
import org.anibeaver.anibeaver.core.datastructures.*
import org.anibeaver.anibeaver.db.AppDatabase
import org.anibeaver.anibeaver.db.daos.TagDao
import org.anibeaver.anibeaver.db.entities.toReference
import org.anibeaver.anibeaver.db.getRoomDatabase
import org.anibeaver.anibeaver.db.readLibrarySnapshot
import org.anibeaver.anibeaver.db.progressKey
import org.anibeaver.anibeaver.ui.libraryWriteLock
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class AppViewModel(
) : ViewModel(), KoinComponent {
    private val databaseBuilder: RoomDatabase.Builder<AppDatabase> by inject()
    private val database = getRoomDatabase(databaseBuilder)
    private val animeDao = database.getDao()
    private val tagDao: TagDao = database.tagDao()
    private val referenceDao = database.referenceDao()
    val entryController = EntriesController
    val entries = entryController.entries

    init {
        viewModelScope.launch {
            SettingsController.loadSettings()
            libraryWriteLock.withLock {
                loadTags()
                getAnimeEntries()
            }
            performAutoBackup()
            startPeriodicBackup()
        }
    }

    private suspend fun loadTags() {
        TagsController.clear()
        val tags = tagDao.getAllTags()
        TagsController.addAllTags(tags.map { tag ->
            Tag(
                name = tag.name,
                color = tag.color,
                type = tag.type,
                id = tag.id
            )
        })
    }

    private suspend fun getAnimeEntries() {
        val entryRelations = tagDao.getEntriesWithTags()
        val tagsByEntry = entryRelations.associateBy { it.entry.id }
        val entries = animeDao.getAll()

        for (entry in entries) {
            if (entryController.entries.any { it.id == entry.id }) continue
            val relation = tagsByEntry[entry.id]
            val references = referenceDao.getByEntryId(entry.id).map { it.toReference() }

            entryController.addEntry(
                entry.id,
                EntryData(
                    title = entry.animeName,
                    releaseYear = entry.releaseYear,
                    studioIds = relation?.tagsByType(TagType.STUDIO)?.map { it.id } ?: emptyList(),
                    authorIds = relation?.tagsByType(TagType.AUTHOR)?.map { it.id } ?: emptyList(),
                    genreIds = relation?.tagsByType(TagType.GENRE)?.map { it.id } ?: emptyList(),
                    description = entry.description,
                    rating = entry.rating,
                    status = Status.fromId(entry.status) ?: EntryData().status,
                    releasingEvery = ReleaseSchedule.fromId(entry.releasingEvery) ?: EntryData().releasingEvery,
                    tagIds = emptyList(),
                    coverArt = Art(source = entry.coverArtSource, localPath = entry.coverArtLocalPath),
                    bannerArt = Art(source = entry.bannerArtSource, localPath = entry.bannerArtLocalPath),
                    episodesTotal = entry.episodesTotal,
                    episodesProgress = entry.episodesProgress,
                    rewatches = entry.rewatches,
                    type = EntryType.fromId(entry.type) ?: EntryData().type,
                    references = references,
                    trackingRevision = animeDao.trackingRevision(progressKey(entry.id, null)),
                )
            )
        }
    }

    private suspend fun performAutoBackup() {
        try {
            val (entries, references, tags) = database.readLibrarySnapshot()
            ExportController.autoBackupIfNeeded(entries, references, tags)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun startPeriodicBackup() {
        viewModelScope.launch {
            while (isActive) {
                val intervalMinutes = SettingsController.getBackupIntervalMinutes()
                delay(intervalMinutes * 60 * 1000L)
                performAutoBackup()
            }
        }
    }
}