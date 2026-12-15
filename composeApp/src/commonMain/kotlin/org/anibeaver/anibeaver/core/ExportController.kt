package org.anibeaver.anibeaver.core

import io.github.vinceglb.filekit.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.entities.TagEntity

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
    val references: List<ExportReference>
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
            version = if (exportEntries.any { entry -> entry.references.any { it.progress != null || it.total != null || it.status != null } }) 3 else 1,
        )
    }

    fun exportToJson(exportData: ExportData): String {
        return json.encodeToString(exportData)
    }

    fun importFromJson(jsonString: String): ExportData {
        return json.decodeFromString<ExportData>(jsonString)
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
        val json = exportToJson(portable)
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

    suspend fun importFromFile(): Result<ExportData> {
        val file = FileController.chooseFile(listOf("json"))
            ?: return Result.failure(Exception("No file selected"))
        return try {
            val data = withContext(Dispatchers.IO) {
                if (supportsPortableArtwork) {
                    val bytes = Files.newInputStream(Path.of(file.absolutePath())).use { it.readNBytes(MAX_BACKUP_FILE_BYTES + 1) }
                    require(bytes.size <= MAX_BACKUP_FILE_BYTES) { "Backup file is too large." }
                    importFromJson(bytes.decodeToString(throwOnInvalidSequence = true))
                } else {
                    importFromJson(readJsonFromFile(file)).also {
                        require(it.artwork.isEmpty() && it.version != 2 && !it.portableArtwork) { "This platform does not support artwork backups yet." }
                    }
                }
            }
            Result.success(data)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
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
