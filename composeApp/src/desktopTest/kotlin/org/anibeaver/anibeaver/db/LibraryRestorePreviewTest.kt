package org.anibeaver.anibeaver.db

import androidx.room.Room
import androidx.room.useWriterConnection
import kotlinx.coroutines.runBlocking
import org.anibeaver.anibeaver.core.ExportController
import org.anibeaver.anibeaver.core.ExportData
import org.anibeaver.anibeaver.core.ExportTag
import org.anibeaver.anibeaver.core.LibraryRestorePreview
import org.anibeaver.anibeaver.core.LibraryRestoreSummary
import org.anibeaver.anibeaver.core.withPortableArtwork
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.EntryTagEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.entities.TagEntity
import java.net.URI
import java.nio.channels.FileChannel
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.READ
import kotlin.io.path.deleteIfExists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

class LibraryRestorePreviewTest {
    private val oldTag = TagEntity(1, "Old standalone tag", "#ffffff", TagType.GENRE)
    private val tagsOnlyBackup = ExportData(emptyList(), listOf(ExportTag(2, "New tag", "#ffffff", "GENRE")))

    @Test
    fun releasedBetaExportRestoresCustomTagsAsGenresAfterReopen() = withLibrary { path ->
        checkLegacyRestore(path, "beta-library.json", animeGenreIds = listOf(8, 7))
    }

    @Test
    fun releasedBeta2ExportRestoresOnlyMembershipsPresentInTheFileAfterReopen() = withLibrary { path ->
        checkLegacyRestore(path, "beta2-library.json", animeGenreIds = listOf(8))
    }

    private suspend fun checkLegacyRestore(path: Path, fixture: String, animeGenreIds: List<Int>) {
        val original = AnimeEntryEntity(id = 42, animeName = "Before restore", genreTagIds = listOf(oldTag.id))
        val originalReference = ReferenceEntity(entryId = 42, note = "Original", anilistId = "", orderIndex = 0)
        val images = Files.createDirectory(path.resolveSibling("images"))
        val selected = path.resolveSibling("selected.json")
        checkNotNull(javaClass.getResourceAsStream("/backups/$fixture")).use { Files.copy(it, selected) }
        val before = open(path) { db ->
            db.getDao().upsert(original)
            db.tagDao().upsertTag(oldTag)
            db.tagDao().upsertEntryTags(listOf(EntryTagEntity(original.id, oldTag.id)))
            db.referenceDao().insertAll(listOf(originalReference))
            db.readLibrarySnapshot()
        }

        val preview = LibraryRestorePreview.inspect(Files.readAllBytes(selected).decodeToString(throwOnInvalidSequence = true), true)
        assertEquals(LibraryRestoreSummary(
            entries = 2, anime = 1, manga = 1, tags = 5, references = 3,
            bundledArtwork = 0, remoteArtworkSlots = 1, legacyArtworkPaths = true,
        ), preview.summary)
        open(path) { assertEquals(before, it.readLibrarySnapshot()) }
        assertEquals(0L, Files.list(images).use { it.count() })

        Files.delete(selected)
        open(path) { it.applyLibraryRestore(preview, imagesDir = { images }) }
        open(path) { db ->
            val entries = db.tagDao().getEntriesWithTags().associateBy { it.entry.id }
            assertEquals(setOf(42, 57), entries.keys)
            val anime = entries.getValue(42)
            val manga = entries.getValue(57)
            val remoteDestination = Path.of(anime.entry.coverArtLocalPath)
            assertEquals(images, remoteDestination.parent)
            assertTrue(Files.notExists(remoteDestination)) // restore does not download or materialize foreign artwork
            assertEquals(AnimeEntryEntity(
                id = 42, animeName = "Faux Observatory", releaseYear = "2025",
                description = "Signal from 東京\nSecond line: \"keep this\".", rating = 8.5f, status = 2, releasingEvery = 4,
                coverArtSource = "https://example.invalid/observatory.png", coverArtLocalPath = remoteDestination.toString(),
                bannerArtSource = "custom", genreTagIds = animeGenreIds, studioTagIds = listOf(9), authorTagIds = listOf(11),
                episodesTotal = 12, episodesProgress = 3, rewatches = 2, type = 0,
            ), anime.entry)
            assertEquals(AnimeEntryEntity(
                id = 57, animeName = "纸鹤 Almanac", releaseYear = "2019", description = "Fictional field notes & sketches.",
                status = 1, releasingEvery = 7, coverArtSource = "empty", bannerArtSource = "empty",
                genreTagIds = listOf(7), authorTagIds = listOf(11), episodesTotal = 0, episodesProgress = 19, rewatches = 1, type = 1,
            ), manga.entry)
            assertEquals(animeGenreIds.toSet() + setOf(9, 11), anime.tags.map { it.id }.toSet())
            assertEquals(setOf(7, 11), manga.tags.map { it.id }.toSet())
            assertEquals(listOf(
                TagEntity(7, "Pépites", "#aabbcc", TagType.GENRE),
                TagEntity(8, "Mystery", "#121212", TagType.GENRE),
                TagEntity(9, "Fixture Studio", "#111111", TagType.STUDIO),
                TagEntity(10, "Unused label", "#aaaaaa", TagType.GENRE),
                TagEntity(11, "Fixture Author", "#bbbbbb", TagType.AUTHOR),
            ), db.tagDao().getAllTags().sortedBy { it.id })
            assertEquals(listOf(
                ReferenceEntity(entryId = 42, note = "Special after the prologue", anilistId = "", orderIndex = 0),
                ReferenceEntity(entryId = 42, note = "First broadcast", anilistId = "123", name = "Season one", orderIndex = 1, isPriority = true),
            ), db.referenceDao().getByEntryId(42).map { it.copy(id = 0) })
            assertEquals(listOf(
                ReferenceEntity(entryId = 57, note = "Paper edition", anilistId = "456", name = "Volume one", orderIndex = 0, isPriority = true),
            ), db.referenceDao().getByEntryId(57).map { it.copy(id = 0) })
        }
        assertEquals(0L, Files.list(images).use { it.count() })  // v1 never bundled image bytes
    }

    @Test
    fun legacyCustomListsDoNotDuplicateGenresOrMisclassifyStudios() {
        val backup = currentBackupWithDanglingTags().copy(version = 1)
        val entry = backup.entries.single().copy(customTagIds = listOf(1, 1, 2, 98))
        val json = ExportController.exportToJson(backup.copy(entries = listOf(entry)))
        val restored = ExportController.importFromJson(json).entries.single()
        assertEquals(listOf(1), restored.genreTagIds)
        assertEquals(listOf(2), restored.studioTagIds)
        assertEquals(emptyList(), restored.customTagIds)
    }

    @Test
    fun currentBackupFormatsStillRejectDanglingMemberships() {
        for (version in 2..3) {
            val json = ExportController.exportToJson(currentBackupWithDanglingTags().copy(version = version))
            val error = assertFailsWith<IllegalArgumentException> { LibraryRestorePreview.inspect(json, true) }
            assertContains(error.message.orEmpty(), "missing tags")
        }
    }

    @Test
    fun restoreWithoutPortableSupportDoesNotPersistImportedArtworkPaths() = withLibrary { path ->
        val backup = ExportController.convertToExportData(listOf(AnimeEntryEntity(
            id = 1,
            coverArtLocalPath = path.toString(),
            coverArtSource = "https://example.test/cover.png",
            bannerArtLocalPath = "content://external/artwork.png",
            bannerArtSource = "custom",
        )), emptyMap(), emptyList()).copy(version = 1)
        val preview = LibraryRestorePreview.inspect(ExportController.exportToJson(backup), false)
        assertEquals(0, preview.summary.remoteArtworkSlots)
        open(path) { it.applyLibraryRestore(preview) }
        open(path) { db ->
            val entry = db.getDao().getAll().single()
            assertEquals("", entry.coverArtLocalPath)
            assertEquals("", entry.bannerArtLocalPath)
            assertEquals(backup.entries.single().coverArtSource, entry.coverArtSource)
        }
    }

    @Test
    fun metadataOnlyPortableBackupRestoresWithoutPortableSupport() = withLibrary { path ->
        val backup = ExportController.convertToExportData(
            listOf(AnimeEntryEntity(id = 1, animeName = "No bundled files", coverArtSource = "https://example.test/cover.png")),
            emptyMap(), emptyList(),
        ).withPortableArtwork(path.parent)
        val preview = LibraryRestorePreview.inspect(ExportController.exportToJson(backup), false)
        assertEquals(0, preview.summary.bundledArtwork)
        open(path) { it.applyLibraryRestore(preview) }
        open(path) { db -> assertEquals("No bundled files", db.getDao().getAll().single().animeName) }
    }

    @Test
    fun withoutPortableSupportRejectsBundledBytesAndDanglingAssetReferences() {
        val key = "11111111-1111-1111-1111-111111111111.png"
        val backup = ExportController.convertToExportData(
            listOf(AnimeEntryEntity(id = 1, coverArtLocalPath = key)), emptyMap(), emptyList(),
        ).copy(version = 2)
        val bytes = assertFailsWith<IllegalArgumentException> {
            LibraryRestorePreview.inspect(ExportController.exportToJson(backup.copy(artwork = mapOf(key to "AQ=="))), false)
        }
        assertContains(bytes.message.orEmpty(), "bundled artwork")
        val missing = assertFailsWith<IllegalArgumentException> {
            LibraryRestorePreview.inspect(ExportController.exportToJson(backup), false)
        }
        assertContains(missing.message.orEmpty(), "Invalid artwork references")
    }

    private fun currentBackupWithDanglingTags() = ExportController.convertToExportData(
        listOf(AnimeEntryEntity(id = 42, genreTagIds = listOf(99, 1), studioTagIds = listOf(2, 98), authorTagIds = listOf(97, 3))),
        emptyMap(),
        listOf(oldTag, oldTag.copy(id = 2, type = TagType.STUDIO), oldTag.copy(id = 3, type = TagType.AUTHOR)),
    )

    @Test
    fun restoreAtIdCeilingPreservesIdsAndLeavesBothAllocatorsUsableAfterReopen() = withLibrary { path ->
        val limit = Int.MAX_VALUE - 1_000_000
        val backup = ExportController.convertToExportData(
            listOf(AnimeEntryEntity(id = limit, animeName = "High ID", genreTagIds = listOf(limit))),
            emptyMap(),
            listOf(oldTag.copy(id = limit)),
        )
        val preview = LibraryRestorePreview.inspect(ExportController.exportToJson(backup), portableArtworkSupported = true)
        open(path) { it.applyLibraryRestore(preview) }
        open(path) { db ->
            val restored = db.tagDao().getEntriesWithTags().single()
            assertEquals(limit, restored.entry.id)
            assertEquals(limit, restored.tags.single().id)
            assertEquals(limit.toLong() + 1, db.getDao().upsert(AnimeEntryEntity(animeName = "Next entry")))
            db.tagDao().insertTag(oldTag.copy(id = 0, name = "Next tag"))
            assertEquals(limit + 1, db.tagDao().getAllTags().single { it.name == "Next tag" }.id)
        }
    }

    @Test
    fun confirmedRestoreReplacesTagsEvenWhenCurrentLibraryHasNoEntries() = withLibrary { path ->
        open(path) { db ->
            db.tagDao().upsertTag(oldTag)
            db.restoreLibrary(tagsOnlyBackup)
        }
        open(path) { db ->
            assertEquals(emptyList(), db.getDao().getAll())
            assertEquals(listOf(2), db.tagDao().getAllTags().map { it.id })
        }
    }

    @Test
    fun previewIsReadOnlyAndApplyUsesOriginallyInspectedData() = withLibrary { path ->
        val file = path.resolveSibling("selected.json")
        file.writeText(ExportController.exportToJson(tagsOnlyBackup))
        open(path) { it.tagDao().upsertTag(oldTag) }
        val preview = LibraryRestorePreview.inspect(file.readText(), portableArtworkSupported = true)
        assertEquals(0, preview.summary.entries)
        assertEquals(1, preview.summary.tags)
        open(path) { assertEquals(listOf(oldTag), it.tagDao().getAllTags()) }

        file.writeText("no longer valid JSON")
        open(path) { it.applyLibraryRestore(preview) }
        open(path) { assertEquals(listOf("New tag"), it.tagDao().getAllTags().map { tag -> tag.name }) }
    }

    @Test
    fun recoveryBackupFailureLeavesStandaloneTagsUntouchedAfterReopen() = withLibrary { path ->
        val preview = LibraryRestorePreview.inspect(ExportController.exportToJson(tagsOnlyBackup), true)
        open(path) { db ->
            db.tagDao().upsertTag(oldTag)
            val error = assertFailsWith<RecoveryBackupFailedException> {
                db.applyLibraryRestore(preview, recoveryBackup = { current ->
                    assertEquals(listOf(oldTag), current.tags)
                    assertEquals(emptyList(), current.entries)
                    // A regular database file cannot be used as a backup directory.
                    ExportController.writeRecoveryBackup(path, current)
                })
            }
            assertContains(error.message.orEmpty(), "not replaced")
        }
        open(path) { assertEquals(listOf(oldTag), it.tagDao().getAllTags()) }
    }

    @Test
    fun recoveryDoesNotReplaceLibraryIfItsSnapshotWouldFailRestoreValidation() = withLibrary { path ->
        val preview = LibraryRestorePreview.inspect(ExportController.exportToJson(tagsOnlyBackup), true)
        val exhaustedTag = oldTag.copy(id = Int.MAX_VALUE)
        open(path) { db ->
            db.tagDao().upsertTag(exhaustedTag)
            val failure = assertFailsWith<RecoveryBackupFailedException> {
                db.applyLibraryRestore(preview, recoveryBackup = { current ->
                    ExportController.writeRecoveryBackup(path.resolveSibling("recovery"), current)
                })
            }
            assertContains(failure.cause?.message.orEmpty(), "safe restore range")
            assertTrue(Files.notExists(path.resolveSibling("recovery")))
        }
        open(path) { assertEquals(listOf(exhaustedTag), it.tagDao().getAllTags()) }
    }

    @Test
    fun recoveryRefusesArchiveProviderBeforeReplacingLibrary() = withLibrary { path ->
        val preview = LibraryRestorePreview.inspect(ExportController.exportToJson(tagsOnlyBackup), true)
        FileSystems.newFileSystem(URI.create("jar:${path.resolveSibling("provider.zip").toUri()}"), mapOf("create" to "true")).use { zip ->
            val destination = zip.getPath("/recovery")
            open(path) { db ->
                db.tagDao().upsertTag(oldTag)
                val failure = assertFailsWith<RecoveryBackupFailedException> {
                    db.applyLibraryRestore(preview, recoveryBackup = { current ->
                        ExportController.writeRecoveryBackup(destination, current)
                    })
                }
                assertContains(failure.cause?.message.orEmpty(), "local filesystem")
                assertTrue(Files.notExists(destination))
            }
        }
        open(path) { assertEquals(listOf(oldTag), it.tagDao().getAllTags()) }
    }

    @Test
    fun successfulRecoveryFileContainsOriginalLibraryBeforeReplacement() = withLibrary { path ->
        val preview = LibraryRestorePreview.inspect(ExportController.exportToJson(tagsOnlyBackup), true)
        val destination = path.resolveSibling("backups").resolve("recovery")
        // Probe the native JVM independently so this also exercises refusal where directory
        // channels cannot be synced (e.g. on Windows with the stock JDK provider).
        val supportsDirectorySync = generateSequence(path.parent.toRealPath()) { it.parent }.all { directory ->
            runCatching { FileChannel.open(directory, READ).use { it.force(true) } }.isSuccess
        }
        val managedImages = Files.createDirectory(path.resolveSibling("images"))
        val image = path.resolveSibling("original.png")
        // Same basename in two directories must not collide in the recovery archive.
        val banner = managedImages.resolve("original.png")
        val bytes = byteArrayOf(5, 6, 7, 8)
        val bannerBytes = byteArrayOf(8, 7, 6, 5)
        Files.write(image, bytes)
        Files.write(banner, bannerBytes)
        val recovery = open(path) { db ->
            db.getDao().upsert(AnimeEntryEntity(id = 1, animeName = "Original", coverArtLocalPath = image.toString(), bannerArtLocalPath = banner.toString()))
            db.tagDao().upsertTag(oldTag)
            db.tagDao().upsertEntryTags(listOf(EntryTagEntity(1, 1)))
            val apply = suspend { db.applyLibraryRestore(preview, recoveryBackup = { current ->
                ExportController.writeRecoveryBackup(destination, current)
            }) }
            if (supportsDirectorySync) apply()
            else {
                val failure = assertFailsWith<RecoveryBackupFailedException> { apply() }
                assertContains(failure.cause?.message.orEmpty(), "sync")
                null
            }
        }
        if (!supportsDirectorySync) {
            open(path) { db -> assertEquals("Original", db.getDao().getAll().single().animeName) }
            assertTrue(Files.list(destination).use { it.count() == 0L })
            return@withLibrary
        }
        assertEquals(destination.toRealPath(), Path.of(checkNotNull(recovery)).parent)
        val saved = LibraryRestorePreview.inspect(Path.of(checkNotNull(recovery)).readText(), true)
        assertEquals(2, saved.summary.bundledArtwork)
        Files.delete(image)
        Files.delete(banner)
        open(path) { db ->
            assertEquals(emptyList(), db.getDao().getAll())
            assertEquals(listOf("New tag"), db.tagDao().getAllTags().map { it.name })
            db.applyLibraryRestore(saved, imagesDir = { managedImages })
        }
        open(path) { db ->
            val original = db.tagDao().getEntriesWithTags().single()
            assertEquals("Original", original.entry.animeName)
            assertEquals(listOf(oldTag), original.tags)
            assertContentEquals(bytes, Files.readAllBytes(Path.of(original.entry.coverArtLocalPath)))
            assertContentEquals(bannerBytes, Files.readAllBytes(Path.of(original.entry.bannerArtLocalPath)))
        }
    }

    @Test
    fun oversizedExternalArtworkAbortsBeforeRecoveryPublicationOrReplacement() = withLibrary { path ->
        val externalImage = path.resolveSibling("original.png")
        java.io.RandomAccessFile(externalImage.toFile(), "rw").use { it.setLength(11L * 1024 * 1024) }
        val destination = path.resolveSibling("recovery")
        val preview = LibraryRestorePreview.inspect(ExportController.exportToJson(tagsOnlyBackup), true)
        open(path) { db ->
            db.getDao().upsert(AnimeEntryEntity(id = 1, animeName = "Original", coverArtLocalPath = externalImage.toString()))
            val error = assertFailsWith<RecoveryBackupFailedException> {
                db.applyLibraryRestore(preview, recoveryBackup = { current ->
                    ExportController.writeRecoveryBackup(destination, current)
                })
            }
            assertContains(error.message.orEmpty(), "per-image")
            assertTrue(Files.notExists(destination))
        }
        open(path) { db -> assertEquals(externalImage.toString(), db.getDao().getAll().single().coverArtLocalPath) }
    }

    @Test
    fun malformedArtworkIsRejectedDuringPreview() = withLibrary { path ->
        val key = "11111111-1111-1111-1111-111111111111.png"
        val entry = AnimeEntryEntity(id = 10, animeName = "New", coverArtLocalPath = key)
        val backup = ExportController.convertToExportData(listOf(entry), emptyMap(), emptyList())
            .copy(version = 2, artwork = mapOf(key to "%%%"))
        open(path) { it.tagDao().upsertTag(oldTag) }
        assertFailsWith<IllegalArgumentException> { LibraryRestorePreview.inspect(ExportController.exportToJson(backup), true) }
        open(path) { assertEquals(listOf(oldTag), it.tagDao().getAllTags()) }
    }

    @Test
    fun lateWriteFailureRollsBackEntriesReferencesAndTagsAfterReopen() = withLibrary { path ->
        val image = path.resolveSibling("fixture.png")
        val bytes = byteArrayOf(1, 2, 3, 4)
        Files.write(image, bytes)
        val first = AnimeEntryEntity(id = 10, animeName = "New anime", genreTagIds = listOf(2), coverArtLocalPath = image.toString())
        val backup = ExportController.convertToExportData(
            listOf(first, first.copy(id = 11, animeName = "Fail second", type = 1)),
            mapOf(10 to listOf(ReferenceEntity(entryId = 10, note = "New season", anilistId = "", orderIndex = 0))),
            listOf(oldTag.copy(id = 2, name = "New tag")),
        ).withPortableArtwork(path.parent)
        val preview = LibraryRestorePreview.inspect(ExportController.exportToJson(backup), true)
        assertEquals(2, preview.summary.entries)
        assertEquals(1, preview.summary.anime)
        assertEquals(1, preview.summary.manga)
        assertEquals(1, preview.summary.references)
        assertEquals(1, preview.summary.bundledArtwork)
        open(path) { db ->
            db.getDao().upsert(AnimeEntryEntity(id = 1, animeName = "Original"))
            db.tagDao().upsertTag(oldTag)
            db.tagDao().upsertEntryTags(listOf(EntryTagEntity(1, 1)))
            db.referenceDao().insertAll(listOf(ReferenceEntity(entryId = 1, note = "Original season", anilistId = "", orderIndex = 0)))
            db.useWriterConnection { writer ->
                writer.usePrepared("""
                    CREATE TRIGGER fail_second BEFORE INSERT ON AnimeEntryEntity WHEN NEW.id = 11
                    AND EXISTS (SELECT 1 FROM ReferenceEntity WHERE entryId = 10)
                    BEGIN SELECT RAISE(ABORT, 'late write failure'); END
                """.trimIndent()) { it.step() }
            }
            val failure = assertFails { db.applyLibraryRestore(preview, imagesDir = { path.parent }) }
            assertContains(failure.message.orEmpty(), "The library was not replaced")
            assertContains(failure.message.orEmpty(), "late write failure")
        }
        assertContentEquals(bytes, Files.readAllBytes(image))
        assertTrue(Files.list(path.parent).use { files -> files.noneMatch { it.fileName.toString().startsWith("restored-") } })
        open(path) { db ->
            val existing = db.tagDao().getEntriesWithTags().single()
            assertEquals("Original", existing.entry.animeName)
            assertEquals(listOf(oldTag), existing.tags)
            assertEquals(listOf(oldTag), db.tagDao().getAllTags())
            assertEquals(listOf("Original season"), db.referenceDao().getByEntryId(1).map { it.note })
        }
    }

    private suspend fun <T> open(path: Path, block: suspend (AppDatabase) -> T): T {
        val db = getRoomDatabase(Room.databaseBuilder<AppDatabase>(path.toString()))
        try {
            return block(db)
        } finally {
            db.close()
        }
    }

    private fun withLibrary(test: suspend (Path) -> Unit): Unit = runBlocking {
        val dir = Files.createTempDirectory("anibeaver-restore-")
        try {
            test(dir.resolve("library.db"))
        } finally {
            Files.walk(dir).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { it.deleteIfExists() } }
        }
    }
}
