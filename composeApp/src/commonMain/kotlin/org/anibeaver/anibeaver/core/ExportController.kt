package org.anibeaver.anibeaver.core

import io.github.vinceglb.filekit.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.core.datastructures.ReleaseSchedule
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.db.LibrarySnapshot
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.entities.TagEntity

// A restore must not jump either Int allocator to the edge of exhaustion. Leave room
// for one million subsequent allocations per table, even for a single sparse imported ID.
private const val MAX_RESTORABLE_ID = Int.MAX_VALUE - 1_000_000

@Serializable
data class ExportData(
    val entries: List<ExportEntry>,
    val tags: List<ExportTag>,
    val version: Int = 1,
    val artwork: Map<String, String> = emptyMap(),
    val portableArtwork: Boolean = false,
) {
    init {
        require(version in 1..3) { "Unsupported backup version." }
        require(entries.none { it.id == 0 }) { "The backup contains an entry without a persisted ID." }
        require(entries.map { it.id }.toSet().size == entries.size) {
            "The backup contains duplicate entry IDs."
        }
    }
}

internal fun ExportData.validateRestoreMetadata() {
    require(entries.all { it.id in 1..MAX_RESTORABLE_ID }) {
        "The backup contains an entry ID outside the safe restore range (1–$MAX_RESTORABLE_ID)."
    }
    require(tags.all { it.id in 1..MAX_RESTORABLE_ID }) {
        "The backup contains a tag ID outside the safe restore range (1–$MAX_RESTORABLE_ID)."
    }
    require(tags.mapTo(mutableSetOf()) { it.id }.size == tags.size) {
        "The backup contains duplicate tag IDs."
    }
    require(tags.all { tag -> TagType.entries.any { it.name == tag.type } }) {
        "The backup contains an unknown tag type."
    }
    val tagIds = tags.mapTo(mutableSetOf()) { it.id }
    for (entry in entries) {
        require(EntryType.fromId(entry.type) != null) { "Unknown type for entry ${entry.id}." }
        require(Status.fromId(entry.status) != null) { "Unknown status for entry ${entry.id}." }
        require(ReleaseSchedule.fromId(entry.releasingEvery) != null) { "Unknown release schedule for entry ${entry.id}." }
        require((entry.genreTagIds + entry.studioTagIds + entry.authorTagIds).all { it in tagIds }) {
            "The backup refers to missing tags."
        }
    }
}

internal fun ExportData.normalizeBetaTags(): ExportData {
    if (version != 1 || usesPortableArtwork) {
        require(entries.none { it.customTagIds.isNotEmpty() }) { "Unexpected legacy custom tags in this backup version." }
        return this
    }

    val normalizedTags = tags.map { if (it.type == "CUSTOM") it.copy(type = TagType.GENRE.name) else it }
    val tagIds = normalizedTags.mapTo(mutableSetOf()) { it.id }
    val genreIds = normalizedTags.filter { it.type == TagType.GENRE.name }.mapTo(mutableSetOf()) { it.id }
    return copy(tags = normalizedTags, entries = entries.map { entry ->
        // Match the schema 7 migration: merge only surviving genre/custom memberships.
        entry.copy(
            genreTagIds = (entry.genreTagIds.filter { it in tagIds } + entry.customTagIds.filter { it in genreIds }).distinct(),
            studioTagIds = entry.studioTagIds.filter { it in tagIds },
            authorTagIds = entry.authorTagIds.filter { it in tagIds },
            customTagIds = emptyList(),
        )
    })
}

@Serializable
data class ExportEntry(
    val id: Int,
    val title: String,
    val releaseYear: String,
    val description: String,
    val rating: Float,
    val status: Int,
    val releasingEvery: Int,
    val coverArtSource: String,
    val coverArtLocalPath: String,
    val bannerArtSource: String,
    val bannerArtLocalPath: String,
    val studioTagIds: List<Int>,
    val authorTagIds: List<Int>,
    val genreTagIds: List<Int>,
    val episodesTotal: Int,
    val episodesProgress: Int,
    val rewatches: Int,
    val type: Int,
    val references: List<ExportReference>,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val customTagIds: List<Int> = emptyList(),
)

@Serializable
data class ExportReference(
    val note: String,
    val anilistId: String,
    val name: String = "",
    val orderIndex: Int,
    val isPriority: Boolean = false,
    val progress: Int? = null,
    val total: Int? = null,
    val status: Int? = null,
) {
    init {
        require(progress == null || progress >= 0) { "Season progress must be nonnegative." }
        require(total == null || total >= 0) { "Season total must be nonnegative." }
        require(status == null || Status.fromId(status) != null) { "Unknown season status." }
    }
}

@Serializable
data class ExportTag(
    val id: Int,
    val name: String,
    val color: String,
    val type: String
)

object ExportController {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val backupLock = Mutex()

    private val backupsDir get() = FileKit.filesDir / "backups"
    private val lastBackupHashFile get() = backupsDir / ".last_backup_hash"

    suspend fun writeJsonToFile(file: PlatformFile, jsonString: String) {
        FileController.textToFile(file, jsonString)
    }

    suspend fun readJsonFromFile(file: PlatformFile): String {
        return FileController.textToFile(file)
    }

    fun convertToExportData(
        entries: List<AnimeEntryEntity>,
        references: Map<Int, List<ReferenceEntity>>,
        tags: List<TagEntity>
    ): ExportData {
        val exportEntries = entries.map { entry ->
            ExportEntry(
                id = entry.id,
                title = entry.animeName,
                releaseYear = entry.releaseYear,
                description = entry.description,
                rating = entry.rating,
                status = entry.status,
                releasingEvery = entry.releasingEvery,
                coverArtSource = entry.coverArtSource,
                coverArtLocalPath = entry.coverArtLocalPath,
                bannerArtSource = entry.bannerArtSource,
                bannerArtLocalPath = entry.bannerArtLocalPath,
                studioTagIds = entry.studioTagIds,
                authorTagIds = entry.authorTagIds,
                genreTagIds = entry.genreTagIds,
                episodesTotal = entry.episodesTotal,
                episodesProgress = entry.episodesProgress,
                rewatches = entry.rewatches,
                type = entry.type,
                references = references[entry.id]?.map { ref ->
                    ExportReference(
                        note = ref.note,
                        anilistId = ref.anilistId,
                        name = ref.name,
                        orderIndex = ref.orderIndex,
                        isPriority = ref.isPriority,
                        progress = ref.progress,
                        total = ref.total,
                        status = ref.status,
                    )
                } ?: emptyList()
            )
        }

        val exportTags = tags.map { tag ->
            ExportTag(
                id = tag.id,
                name = tag.name,
                color = tag.color,
                type = tag.type.name
            )
        }

        return ExportData(
            entries = exportEntries,
            tags = exportTags,
            // Reserve version 1's permissive tag repair for historical exports.
            version = 3,
        )
    }

    fun exportToJson(exportData: ExportData): String {
        return json.encodeToString(exportData)
    }

    fun importFromJson(jsonString: String): ExportData {
        return json.decodeFromString<ExportData>(jsonString).normalizeBetaTags().also { it.validateRestoreMetadata() }
    }

    fun convertFromExportData(
        exportData: ExportData
    ): Pair<List<AnimeEntryEntity>, Map<Int, List<ReferenceEntity>>> {
        val entries = exportData.entries.map { exportEntry ->
            AnimeEntryEntity(
                id = exportEntry.id,
                animeName = exportEntry.title,
                releaseYear = exportEntry.releaseYear,
                description = exportEntry.description,
                rating = exportEntry.rating,
                status = exportEntry.status,
                releasingEvery = exportEntry.releasingEvery,
                coverArtSource = exportEntry.coverArtSource,
                coverArtLocalPath = exportEntry.coverArtLocalPath,
                bannerArtSource = exportEntry.bannerArtSource,
                bannerArtLocalPath = exportEntry.bannerArtLocalPath,
                studioTagIds = exportEntry.studioTagIds,
                authorTagIds = exportEntry.authorTagIds,
                genreTagIds = exportEntry.genreTagIds,
                episodesTotal = exportEntry.episodesTotal,
                episodesProgress = exportEntry.episodesProgress,
                rewatches = exportEntry.rewatches,
                type = exportEntry.type
            )
        }

        val referencesMap = exportData.entries.associate { exportEntry ->
            exportEntry.id to exportEntry.references.map { ref ->
                ReferenceEntity(
                    entryId = exportEntry.id,
                    note = ref.note,
                    anilistId = ref.anilistId,
                    name = ref.name,
                    orderIndex = ref.orderIndex,
                    isPriority = ref.isPriority,
                    progress = ref.progress,
                    total = ref.total,
                    status = ref.status,
                )
            }
        }

        return Pair(entries, referencesMap)
    }

    fun convertTagsFromExportData(exportTags: List<ExportTag>): List<TagEntity> {
        return exportTags.map { exportTag ->
            TagEntity(
                id = exportTag.id,
                name = exportTag.name,
                color = exportTag.color,
                type = TagType.valueOf(exportTag.type)
            )
        }
    }

    private fun portableJson(entries: List<AnimeEntryEntity>, references: Map<Int, List<ReferenceEntity>>, tags: List<TagEntity>): String {
        val data = convertToExportData(entries, references, tags)
        val portable = if (supportsPortableArtwork) data.withPortableArtwork(Path.of(ImageController.imagesDir.absolutePath())) else data
        return checkedBackupJson(portable)
    }

    private fun checkedBackupJson(data: ExportData): String {
        val json = exportToJson(data)
        if (json.encodeToByteArray().size > MAX_BACKUP_FILE_BYTES) throw ArtworkBackupLimitException("Backup file is too large.")
        return json
    }

    suspend fun exportToFile(
        entries: List<AnimeEntryEntity>,
        referencesMap: Map<Int, List<ReferenceEntity>>,
        tags: List<TagEntity>,
    ): String? {
        val directory = FileController.chooseDirectory() ?: return null
        return withContext(Dispatchers.IO) {
            val json = portableJson(entries, referencesMap, tags)
            if (supportsPortableArtwork) {
                writeAtomically(Path.of(directory.absolutePath()), "anibeaver_export", json).toString()
            } else {
                val file = directory / "anibeaver_export_${System.currentTimeMillis()}.json"
                writeJsonToFile(file, json)
                file.path
            }
        }
    }

    internal suspend fun inspectRestoreFile(): Result<LibraryRestorePreview?> {
        return try {
            val file = FileController.chooseFile(listOf("json")) ?: return Result.success(null)
            val preview = withContext(Dispatchers.IO) {
                val bytes = if (supportsPortableArtwork) {
                    Files.newInputStream(Path.of(file.absolutePath())).use { it.readNBytes(MAX_BACKUP_FILE_BYTES + 1) }
                } else {
                    file.readBytes()
                }
                require(bytes.size <= MAX_BACKUP_FILE_BYTES) { "Backup file is too large." }
                val json = bytes.decodeToString(throwOnInvalidSequence = true)
                LibraryRestorePreview.inspect(json, supportsPortableArtwork)
            }
            Result.success(preview)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // Android has no durable publisher, and the Windows default JVM provider does
    // not support opening directories for the required flush. Runtime I/O failures
    // on otherwise supported platforms are still checked during publication.
    internal val recoveryUnavailableReason: String?
        get() = when {
            !supportsPortableArtwork -> "Durable recovery backups are not supported on this platform."
            System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true) ->
                "Durable recovery backups are not supported on Windows."
            else -> null
        }

    internal suspend fun createRecoveryBackup(snapshot: LibrarySnapshot): String = withContext(Dispatchers.IO) {
        recoveryUnavailableReason?.let { error(it) }
        // Keep recovery files separate so the next periodic run cannot rotate them away.
        val directory = Path.of(backupsDir.absolutePath()).resolve("recovery")
        writeRecoveryBackup(directory, snapshot)
    }

    internal fun writeRecoveryBackup(directory: Path, snapshot: LibrarySnapshot): String {
        require(directory.fileSystem == FileSystems.getDefault()) { "Recovery backups require the local filesystem provider." }
        val (entries, references, tags) = snapshot
        val data = convertToExportData(entries, references, tags).also { it.validateRestoreMetadata() }
            .withRecoveryArtwork()
        val json = checkedBackupJson(data)
        return publishDurableRecovery(Files.createDirectories(directory).toRealPath(), json).toString()
    }

    private fun syncRecoveryDirectory(directory: Path) {
        try {
            FileChannel.open(directory, READ).use { it.force(true) }
        } catch (e: Exception) {
            throw java.io.IOException("Could not sync the recovery backup directory: $directory.", e)
        }
    }

    private fun publishDurableRecovery(directory: Path, json: String): Path {
        // Preflight directory sync before writing anything. In particular, the default
        // Windows JVM provider may not allow a channel to be opened on a directory.
        val directories = generateSequence(directory) { it.parent }.toList()
        directories.forEach(::syncRecoveryDirectory)
        val temporary = Files.createTempFile(directory, ".recovery-", ".tmp")
        try {
            FileChannel.open(temporary, WRITE).use { channel ->
                val bytes = ByteBuffer.wrap(json.encodeToByteArray())
                while (bytes.hasRemaining()) channel.write(bytes)
                channel.force(true)
            }
            val published = directory.resolve("recovery_${System.currentTimeMillis()}_${UUID.randomUUID()}.json")
            Files.move(temporary, published, ATOMIC_MOVE)
            // Persist the rename AND any freshly created ancestors. Retry the whole chain
            // even if a prior failed attempt left visible but unsynced directories behind.
            directories.forEach(::syncRecoveryDirectory)
            return published
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    suspend fun createBackup(
        entries: List<AnimeEntryEntity>,
        referencesMap: Map<Int, List<ReferenceEntity>>,
        tags: List<TagEntity>,
    ) = saveBackup(entries, referencesMap, tags, force = true)

    suspend fun autoBackupIfNeeded(
        entries: List<AnimeEntryEntity>,
        referencesMap: Map<Int, List<ReferenceEntity>>,
        tags: List<TagEntity>,
    ) = saveBackup(entries, referencesMap, tags, force = false)

    private suspend fun saveBackup(
        entries: List<AnimeEntryEntity>,
        references: Map<Int, List<ReferenceEntity>>,
        tags: List<TagEntity>,
        force: Boolean,
    ) = withContext(Dispatchers.IO) {
        backupLock.withLock {
            val json = try {
                portableJson(entries, references, tags)
            } catch (e: ArtworkBackupLimitException) {
                if (force) throw e
                // Keep periodic library recovery working even when artwork exceeds the portable limit.
                exportToJson(convertToExportData(entries, references, tags)).also {
                    require(it.encodeToByteArray().size <= MAX_BACKUP_FILE_BYTES) { "Library metadata exceeds the backup size limit." }
                }
            }
            val digest = MessageDigest.getInstance("SHA-256").digest(json.encodeToByteArray())
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            val directory = java.io.File(backupsDir.absolutePath())
            val hashFile = java.io.File(lastBackupHashFile.absolutePath())
            val lastHash = runCatching { hashFile.readText() }.getOrNull()
            val oldFiles = FileController.listFiles(backupsDir) { it.name.startsWith("backup_") && it.name.endsWith(".json") }
                .sortedBy { it.name }
            if (!force && digest == lastHash && oldFiles.isNotEmpty()) return@withLock
            FileController.createDirectory(backupsDir)
            if (supportsPortableArtwork) {
                writeAtomically(directory.toPath(), "backup", json)
            } else {
                val temporary = java.io.File.createTempFile(".backup-", ".tmp", directory)
                try {
                    temporary.writeText(json)
                    check(temporary.renameTo(java.io.File(directory, "backup_${System.currentTimeMillis()}_${UUID.randomUUID()}.json"))) {
                        "Could not publish the backup file."
                    }
                } finally {
                    temporary.delete()
                }
            }
            val excess = (oldFiles.size + 1 - SettingsController.getMaxBackupsToKeep().coerceAtLeast(1)).coerceAtLeast(0)
            oldFiles.take(excess).forEach(FileController::deleteFile)
            hashFile.writeText(digest)
        }
    }

    private fun writeAtomically(directory: Path, prefix: String, json: String): Path {
        val temp = Files.createTempFile(directory, ".$prefix-", ".tmp")
        try {
            Files.writeString(temp, json)
            val file = directory.resolve("${prefix}_${System.currentTimeMillis()}_${UUID.randomUUID()}.json")
            return Files.move(temp, file, ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
