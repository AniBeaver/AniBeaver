package org.anibeaver.anibeaver.core

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.Base64
import java.util.UUID

private const val MAX_IMAGE_BYTES = 10 * 1024 * 1024
private const val MAX_TOTAL_BYTES = 64 * 1024 * 1024
internal const val MAX_BACKUP_FILE_BYTES = 128 * 1024 * 1024
internal expect val supportsPortableArtwork: Boolean
internal class ArtworkBackupLimitException(message: String) : IllegalArgumentException(message)
private val assetKey = Regex("[a-f0-9-]{36}\\.(jpg|jpeg|png|webp|gif|img)")
private val extensions = setOf("jpg", "jpeg", "png", "webp", "gif")

internal fun ExportData.withPortableArtwork(imagesDir: Path): ExportData {
    val keysByPath = mutableMapOf<Path, String>()
    val assets = linkedMapOf<String, String>()
    var total = 0
    val root = imagesDir.toAbsolutePath().normalize()

    fun include(path: String): String {
        if (path.isBlank()) return ""
        val file = Path.of(path).toAbsolutePath().normalize()
        if (file.parent != root || !Files.isRegularFile(file, NOFOLLOW_LINKS)) return ""
        return keysByPath.getOrPut(file) {
            val ext = file.fileName.toString().substringAfterLast('.', "").lowercase().takeIf { it in extensions } ?: "img"
            val bytes = Files.newInputStream(file, NOFOLLOW_LINKS).use { it.readNBytes(MAX_IMAGE_BYTES + 1) }
            if (bytes.size > MAX_IMAGE_BYTES) throw ArtworkBackupLimitException("Artwork exceeds the per-image backup size limit.")
            total += bytes.size
            if (total > MAX_TOTAL_BYTES) throw ArtworkBackupLimitException("Artwork exceeds the total backup size limit.")
            val key = "${UUID.nameUUIDFromBytes(file.fileName.toString().encodeToByteArray())}.$ext"
            assets[key] = Base64.getEncoder().encodeToString(bytes)
            key
        }
    }

    val portableEntries = entries.map { entry ->
        entry.copy(coverArtLocalPath = include(entry.coverArtLocalPath), bannerArtLocalPath = include(entry.bannerArtLocalPath))
    }
    return copy(entries = portableEntries, version = if (version == 3) 3 else 2, artwork = assets, portableArtwork = true)
}

internal fun ExportData.materializeArtwork(imagesDir: Path, onCreated: (Path) -> Unit = {}): ExportData {
    fun remoteDestination(source: String): String {
        val scheme = runCatching { java.net.URI(source).scheme?.lowercase() }.getOrNull()
        return if (scheme == "https" || scheme == "http") {
            imagesDir.resolve("restored-${UUID.randomUUID()}.img").toAbsolutePath().toString()
        } else ""
    }

    if (version == 1 || version == 3 && !portableArtwork && artwork.isEmpty()) {
        val root = imagesDir.toAbsolutePath().normalize()
        fun existingManagedPath(path: String, source: String): String {
            val file = path.takeIf { it.isNotBlank() }?.let { runCatching { Path.of(it).toAbsolutePath().normalize() }.getOrNull() }
            return if (file != null && file.parent == root && !Files.isSymbolicLink(file)) file.toString() else remoteDestination(source)
        }
        return copy(entries = entries.map { entry ->
            entry.copy(coverArtLocalPath = existingManagedPath(entry.coverArtLocalPath, entry.coverArtSource), bannerArtLocalPath = existingManagedPath(entry.bannerArtLocalPath, entry.bannerArtSource))
        })
    }
    var total = 0
    val referenced = entries.flatMap { listOf(it.coverArtLocalPath, it.bannerArtLocalPath) }.filter { it.isNotEmpty() }.toSet()
    require(referenced == artwork.keys && referenced.all(assetKey::matches)) { "Invalid artwork references in backup." }
    val decoded = artwork.mapValues { (_, encoded) ->
        require(encoded.length <= (MAX_IMAGE_BYTES + 2) / 3 * 4) { "Artwork is too large." }
        Base64.getDecoder().decode(encoded).also { bytes ->
            require(bytes.size <= MAX_IMAGE_BYTES) { "Artwork is too large." }
            total += bytes.size
            require(total <= MAX_TOTAL_BYTES) { "Backup artwork is too large." }
        }
    }
    val created = mutableListOf<Path>()
    try {
        if (decoded.isNotEmpty()) Files.createDirectories(imagesDir)
        val restored = decoded.mapValues { (key, bytes) ->
            val path = Files.createTempFile(imagesDir, "restored-", ".${key.substringAfterLast('.')}")
            created.add(path)
            Files.write(path, bytes)
            onCreated(path)
            path.toAbsolutePath().toString()
        }
        fun restoredPath(key: String, source: String): String = restored[key] ?: remoteDestination(source)
        return copy(artwork = emptyMap(), portableArtwork = false, entries = entries.map { entry ->
            entry.copy(
                coverArtLocalPath = restoredPath(entry.coverArtLocalPath, entry.coverArtSource),
                bannerArtLocalPath = restoredPath(entry.bannerArtLocalPath, entry.bannerArtSource),
            )
        })
    } catch (failure: Exception) {
        created.forEach { runCatching { Files.deleteIfExists(it) } }
        throw failure
    }
}
