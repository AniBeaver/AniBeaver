package org.anibeaver.anibeaver.core

import io.github.vinceglb.filekit.*
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.openDirectoryPicker
import io.github.vinceglb.filekit.dialogs.openFilePicker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

object FileController {
    suspend fun chooseFile(extensions: List<String>): PlatformFile? {
        return FileKit.openFilePicker(
            mode = FileKitMode.Single,
            type = FileKitType.File(extensions)
        )
    }

    suspend fun chooseDirectory(): PlatformFile? {
        return FileKit.openDirectoryPicker()
    }

    suspend fun textToFile(file: PlatformFile, text: String) {
        file.write(text.toByteArray())
    }

    suspend fun textToFile(file: PlatformFile): String {
        return file.readBytes().decodeToString()
    }

    fun listFiles(directory: PlatformFile, filter: (PlatformFile) -> Boolean = { true }): List<PlatformFile> {
        if (!directory.exists()) {
            return emptyList()
        }

        val dirFile = java.io.File(directory.path)
        val files = dirFile.listFiles() ?: return emptyList()

        return files
            .filter { it.isFile }
            .map { PlatformFile(it.absolutePath) }
            .filter { filter(it) }
    }

    fun deleteFile(file: PlatformFile): Boolean {
        return try {
            java.io.File(file.path).delete()
        } catch (_: Exception) {
            false
        }
    }

    fun createDirectory(directory: PlatformFile) {
        if (!directory.exists()) {
            directory.createDirectories()
        }
    }

    fun openFolderInExplorer(folderPath: String) {
        try {
            Runtime.getRuntime().exec(arrayOf(folderLauncher(), folderPath))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun openFileInExplorer(filePath: String) {
        try {
            val file = java.io.File(filePath)
            val parentPath = file.parent ?: return
            openFolderInExplorer(parentPath)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun getAppFilesDirectory(): String = FileKit.filesDir.path

    /** Used by Settings so a failed file-manager launch can be shown in the UI. */
    suspend fun revealDataFolder(folderPath: String): Unit = withContext(Dispatchers.IO) {
        val directory = File(folderPath).absoluteFile
        if (!directory.isDirectory) throw IOException("Folder does not exist: $directory")

        val launcher = folderLauncher()
        val process = ProcessBuilder(launcher, directory.path)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        process.outputStream.close()
        // Explorer can return a nonzero exit code even when it opens the folder.
        if (launcher != "explorer.exe" && process.waitFor(3, TimeUnit.SECONDS) && process.exitValue() != 0) {
            throw IOException("$launcher could not open $directory")
        }
    }

    private fun folderLauncher(): String {
        val os = System.getProperty("os.name").lowercase()
        return when {
            os.contains("win") -> "explorer.exe"
            os.contains("mac") -> "open"
            else -> "xdg-open"
        }
    }
}

