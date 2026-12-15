package org.anibeaver.anibeaver

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE

/** Called once at desktop startup, before initializing anything that can write to the profile. */
internal fun tryAcquireDesktopProfile(databaseFile: File): FileChannel? {
    try {
        val canonicalDatabase = databaseFile.canonicalFile
        val lockPath = canonicalDatabase.toPath().resolveSibling("${canonicalDatabase.name}.lock")
        Files.createDirectories(lockPath.parent)
        val channel = FileChannel.open(lockPath, CREATE, WRITE)
        var acquired = false
        try {
            acquired = channel.tryLock() != null
            return if (acquired) channel else null
        } finally {
            if (!acquired) channel.close()
            // Never unlink the file: another process may already have opened this inode.
        }
    } catch (e: IOException) {
        throw IllegalStateException("Unable to lock the AniBeaver library at ${databaseFile.absolutePath}", e)
    }
}
