package org.anibeaver.anibeaver.core

import io.github.vinceglb.filekit.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.asInputStream
import kotlinx.io.buffered
import kotlinx.io.readByteArray
import org.anibeaver.anibeaver.core.datastructures.Art
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.UUID

object ImageController {
    val imagesDir get() = FileKit.filesDir / "images"
    private val artworkClient by lazy {
        HttpClient(CIO) {
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = 5_000
                socketTimeoutMillis = 5_000
                requestTimeoutMillis = 20_000
            }
        }
    }

    private fun imageExtension(extension: String): String {
        val lower = extension.lowercase()
        return if (lower in setOf("jpg", "jpeg", "png", "webp", "gif")) ".$lower" else ".img"
    }

    private suspend fun downloadImageBytes(link: String): ByteArray {
        require(link.isRemoteArtwork()) { "Artwork must use an HTTP or HTTPS URL." }
        return withTimeoutOrNull(20_000) {
            artworkClient.prepareGet(link).execute { response ->
                if (!response.status.isSuccess()) throw IOException("Artwork download failed (HTTP ${response.status.value}).")
                val bytes = response.bodyAsChannel().readRemaining(MAX_IMAGE_BYTES.toLong() + 1).readByteArray()
                if (bytes.size > MAX_IMAGE_BYTES) throw ArtworkSizeException()
                bytes
            }
        } ?: throw IOException("Artwork download timed out.")
    }

    suspend fun chooseAndResaveNewArt(): Art? = chooseAndResaveNewArt {
        FileController.chooseFile(listOf("jpg", "jpeg", "png", "webp"))
    }

    internal suspend fun chooseAndResaveNewArt(choose: suspend () -> PlatformFile?): Art? {
        val chosen = choose() ?: return null
        return withContext(Dispatchers.IO) {
            val bytes = chosen.withScopedAccess { selected ->
                selected.source().buffered().asInputStream().use { it.readArtworkBytes() }
            }
            saveNewArt("custom", imageExtension(chosen.extension), bytes)
        }
    }

    suspend fun downloadNewArt(link: String): Art {
        if (link.isBlank()) return Art("empty", "")
        val imageBytes = downloadImageBytes(link)
        return withContext(Dispatchers.IO) {
            val extension = URI(link).path.orEmpty().substringAfterLast('/').substringAfterLast('.', "")
            saveNewArt(link, imageExtension(extension), imageBytes)
        }
    }

    private suspend fun saveNewArt(source: String, extension: String, bytes: ByteArray): Art {
        val root = imagesDir
        FileController.createDirectory(root)
        val destination = root / "${UUID.randomUUID()}$extension"
        writeNewImage(File(destination.absolutePath()), bytes)
        return Art(source, destination.path)
    }

    private suspend fun writeNewImage(file: File, bytes: ByteArray) {
        currentCoroutineContext().ensureActive()
        if (!file.createNewFile()) throw IOException("Artwork destination already exists.")
        try {
            file.writeBytes(bytes)
            currentCoroutineContext().ensureActive()
        } catch (failure: Exception) {
            file.delete()
            throw failure
        }
    }

    suspend fun ensureImageExists(art: Art): PlatformFile? {
        if (art.localPath.isBlank()) return null
        val localFile = PlatformFile(art.localPath)
        if (localFile.exists()) return localFile
        if (!art.source.isRemoteArtwork()) return null

        return try {
            val destination = File(art.localPath)
            val managedDir = imagesDir
            val managedRoot = withContext(Dispatchers.IO) { File(managedDir.absolutePath()).canonicalFile }
            val isManaged = withContext(Dispatchers.IO) {
                destination.parentFile?.canonicalFile == managedRoot && destination.canonicalFile.parentFile == managedRoot
            }
            if (!isManaged) return null
            val bytes = downloadImageBytes(art.source)
            withContext(Dispatchers.IO) {
                FileController.createDirectory(managedDir)
                // A second view may have repaired the same file while we were downloading it.
                if (!destination.exists()) writeNewImage(destination, bytes)
                localFile
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
}
