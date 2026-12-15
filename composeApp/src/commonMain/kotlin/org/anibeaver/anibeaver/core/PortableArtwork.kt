package org.anibeaver.anibeaver.core

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException
import java.util.Base64
import java.util.UUID

internal const val MAX_IMAGE_BYTES = 10 * 1024 * 1024
private const val MAX_TOTAL_BYTES = 64 * 1024 * 1024
internal const val MAX_BACKUP_FILE_BYTES = 128 * 1024 * 1024
internal expect val supportsPortableArtwork: Boolean
internal class ArtworkBackupLimitException(message: String) : IllegalArgumentException(message)
internal class ArtworkSizeException : IOException("Artwork exceeds the 10 MiB per-image limit.")

internal fun InputStream.readArtworkBytes(): ByteArray {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = read(buffer, 0, minOf(buffer.size, MAX_IMAGE_BYTES + 1 - bytes.size()))
        if (count == -1) return bytes.toByteArray()
        if (bytes.size() + count > MAX_IMAGE_BYTES) throw ArtworkSizeException()
        bytes.write(buffer, 0, count)
    }
}
private val assetKey = Regex("[a-f0-9-]{36}\\.(jpg|jpeg|png|webp|gif|img)")
private val extensions = setOf("jpg", "jpeg", "png", "webp", "gif")

internal fun ExportData.withPortableArtwork(imagesDir: Path): ExportData {
    val root = imagesDir.toAbsolutePath().normalize()
    return bundleArtwork(
        resolve = { path ->
            val file = Path.of(path).toAbsolutePath().normalize()
            file.takeIf { it.parent == root && Files.isRegularFile(it, NOFOLLOW_LINKS) }
        },
        open = { Files.newInputStream(it, NOFOLLOW_LINKS) },
        keySeed = { it.fileName.toString() },
    )
}

/** Only for current database snapshots, never for paths from a selected backup. */
internal fun ExportData.withRecoveryArtwork(): ExportData = bundleArtwork(
    resolve = { path ->
        val file = Path.of(path).toAbsolutePath()
        // Current artwork can be visible via an external path or symlink. Missing files
        // have no bytes to preserve; other I/O failures must abort recovery.
        try {
            file.takeIf { Files.readAttributes(it, BasicFileAttributes::class.java).isRegularFile }
        } catch (_: NoSuchFileException) {
            null
        }
    },
    open = { Files.newInputStream(it) },
    keySeed = { it.toString() },
)

private fun ExportData.bundleArtwork(
    resolve: (String) -> Path?,
    open: (Path) -> java.io.InputStream,
    keySeed: (Path) -> String,
): ExportData {
    val keysByPath = mutableMapOf<Path, String>()
    val assets = linkedMapOf<String, String>()
    var total = 0

    fun include(path: String): String {
        if (path.isBlank()) return ""
        val file = resolve(path) ?: return ""
        return keysByPath.getOrPut(file) {
            val ext = file.fileName.toString().substringAfterLast('.', "").lowercase().takeIf { it in extensions } ?: "img"
            val bytes = try {
                open(file).use { it.readArtworkBytes() }
            } catch (_: ArtworkSizeException) {
                throw ArtworkBackupLimitException("Artwork exceeds the per-image backup size limit.")
            }
            total += bytes.size
            if (total > MAX_TOTAL_BYTES) throw ArtworkBackupLimitException("Artwork exceeds the total backup size limit.")
            val key = "${UUID.nameUUIDFromBytes(keySeed(file).encodeToByteArray())}.$ext"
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
    return materializeArtwork(imagesDir, decodePortableArtwork(), onCreated)
}

internal fun ExportData.decodePortableArtwork(): Map<String, ByteArray> {
    if (!usesPortableArtwork) return emptyMap()
    var total = 0
    val referenced = entries.flatMap { listOf(it.coverArtLocalPath, it.bannerArtLocalPath) }.filter { it.isNotEmpty() }.toSet()
    require(referenced == artwork.keys && referenced.all(assetKey::matches)) { "Invalid artwork references in backup." }
    return artwork.mapValues { (_, encoded) ->
        require(encoded.length <= (MAX_IMAGE_BYTES + 2) / 3 * 4) { "Artwork is too large." }
        Base64.getDecoder().decode(encoded).also { bytes ->
            require(bytes.size <= MAX_IMAGE_BYTES) { "Artwork is too large." }
            total += bytes.size
            require(total <= MAX_TOTAL_BYTES) { "Backup artwork is too large." }
        }
    }
}

internal val ExportData.usesPortableArtwork get() = version == 2 || portableArtwork || artwork.isNotEmpty()

internal fun String.isRemoteArtwork(): Boolean {
    val scheme = runCatching { java.net.URI(this).scheme?.lowercase() }.getOrNull()
    return scheme == "https" || scheme == "http"
}

internal fun ExportData.materializeArtwork(
    imagesDir: Path,
    decoded: Map<String, ByteArray>,
    onCreated: (Path) -> Unit,
): ExportData {
    fun remoteDestination(source: String): String {
        return if (source.isRemoteArtwork()) {
            imagesDir.resolve("restored-${UUID.randomUUID()}.img").toAbsolutePath().toString()
        } else ""
    }

    if (!usesPortableArtwork) {
        val root = imagesDir.toAbsolutePath().normalize()
        fun existingManagedPath(path: String, source: String): String {
            val file = path.takeIf { it.isNotBlank() }?.let { runCatching { Path.of(it).toAbsolutePath().normalize() }.getOrNull() }
            return if (file != null && file.parent == root && !Files.isSymbolicLink(file)) file.toString() else remoteDestination(source)
        }
        return copy(entries = entries.map { entry ->
            entry.copy(coverArtLocalPath = existingManagedPath(entry.coverArtLocalPath, entry.coverArtSource), bannerArtLocalPath = existingManagedPath(entry.bannerArtLocalPath, entry.bannerArtSource))
        })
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
