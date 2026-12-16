package org.anibeaver.anibeaver.core

import com.sun.net.httpserver.HttpServer
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.assertNotNull

class ArtworkDownloadTest {
    @Test
    fun attachmentRejectsOversizeFilesWithoutLeavingAnArtworkCopy() = withArtworkDirectory { root ->
        val smallImage = byteArrayOf(1, 2, 3)
        val source = Files.write(root.resolve("local.png"), smallImage)
        val art = assertNotNull(ImageController.chooseAndResaveNewArt { PlatformFile(source.toString()) })
        assertContentEquals(smallImage, Files.readAllBytes(Path.of(art.localPath)))
        val oversized = Files.write(root.resolve("oversized.png"), ByteArray(10 * 1024 * 1024 + 1))
        assertFailsWith<IOException> { ImageController.chooseAndResaveNewArt { PlatformFile(oversized.toString()) } }
        Files.list(root.resolve("images")).use { assertTrue(it.count() == 1L) }
    }

    @Test
    fun capsDownloadBytesEvenWhenTheResponseDoesNotDeclareItsLength() = withArtworkDirectory { root ->
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val smallImage = byteArrayOf(1, 2, 3)
        server.createContext("/cover.png") { exchange ->
            exchange.use {
                it.responseHeaders.set("Content-Type", "image/png")
                it.sendResponseHeaders(200, 0)
                it.responseBody.write(smallImage)
            }
        }
        server.createContext("/oversized.png") { exchange ->
            exchange.use {
                it.responseHeaders.set("Content-Type", "image/png")
                it.sendResponseHeaders(200, 0)
                val chunk = ByteArray(1024 * 1024)
                try { repeat(11) { _ -> it.responseBody.write(chunk) } } catch (_: IOException) { }
            }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val art = ImageController.downloadNewArt("$baseUrl/cover.png")
            assertContentEquals(smallImage, Files.readAllBytes(Path.of(art.localPath)))
            assertTrue(Path.of(art.localPath).startsWith(root))
            assertFailsWith<IOException> { ImageController.downloadNewArt("$baseUrl/oversized.png") }
            Files.list(root.resolve("images")).use { assertTrue(it.count() == 1L) }
        } finally {
            server.stop(0)
        }
    }
}

internal fun withArtworkDirectory(test: suspend (Path) -> Unit) = runBlocking {
    val root = Files.createTempDirectory("anibeaver-artwork-io-")
    val previousAppId = runCatching { FileKit.appId }.getOrNull()
    try {
        FileKit.init("AniBeaver-ArtworkIOTest", root.toFile(), root.toFile())
        test(root)
    } finally {
        FileKit.init(previousAppId ?: "AniBeaver-DesktopTest")
        Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
    }
}
