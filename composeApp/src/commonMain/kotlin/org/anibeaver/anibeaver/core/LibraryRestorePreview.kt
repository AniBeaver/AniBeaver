package org.anibeaver.anibeaver.core

import org.anibeaver.anibeaver.core.datastructures.EntryType
import java.nio.file.Path

internal data class LibraryRestoreSummary(
    val entries: Int,
    val anime: Int,
    val manga: Int,
    val tags: Int,
    val references: Int,
    val bundledArtwork: Int,
    val remoteArtworkSlots: Int,
    val legacyArtworkPaths: Boolean,
    val artworkOmittedOnThisPlatform: Boolean = false,
)

/** Holds the exact data inspected from the picker, with no dependency on the source file. */
internal class LibraryRestorePreview private constructor(
    private val backup: ExportData,
    private val artwork: Map<String, ByteArray>,
    val summary: LibraryRestoreSummary,
) {
    fun restoreData(imagesDir: Path?, onCreated: (Path) -> Unit): ExportData {
        require(imagesDir != null || artwork.isEmpty()) { "No destination is available for bundled artwork." }
        if (imagesDir != null) return backup.materializeArtwork(imagesDir, artwork, onCreated)
        // Never keep unchecked paths or content URIs on platforms without a managed
        // materializer: the image loader can both read and write to the stored path.
        return backup.copy(entries = backup.entries.map {
            it.copy(coverArtLocalPath = "", bannerArtLocalPath = "")
        })
    }

    companion object {
        fun inspect(json: String, portableArtworkSupported: Boolean): LibraryRestorePreview {
            val backup = ExportController.importFromJson(json)
            require(portableArtworkSupported || backup.artwork.isEmpty()) {
                "This platform does not support restoring bundled artwork."
            }
            // Empty artwork maps also validate portable references, without using Base64.
            val artwork = backup.decodePortableArtwork()
            val slots = backup.entries.flatMap { entry ->
                listOf(entry.coverArtLocalPath to entry.coverArtSource, entry.bannerArtLocalPath to entry.bannerArtSource)
            }
            val summary = LibraryRestoreSummary(
                entries = backup.entries.size,
                anime = backup.entries.count { it.type == EntryType.Anime.id },
                manga = backup.entries.count { it.type == EntryType.Manga.id },
                tags = backup.tags.size,
                references = backup.entries.sumOf { it.references.size },
                bundledArtwork = artwork.size,
                remoteArtworkSlots = if (portableArtworkSupported) {
                    slots.count { (path, source) -> path !in artwork && source.isRemoteArtwork() }
                } else 0,
                legacyArtworkPaths = !backup.usesPortableArtwork && slots.any { (path, _) -> path.isNotBlank() },
                artworkOmittedOnThisPlatform = !portableArtworkSupported &&
                    slots.any { (path, source) -> path.isNotBlank() || source.isRemoteArtwork() },
            )
            // Portable references are in the entries; the retained decoded assets replace the encoded map.
            return LibraryRestorePreview(backup.copy(artwork = emptyMap(), portableArtwork = backup.usesPortableArtwork), artwork, summary)
        }
    }
}
