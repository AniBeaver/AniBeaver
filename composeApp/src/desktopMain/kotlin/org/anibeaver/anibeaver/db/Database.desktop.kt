package org.anibeaver.anibeaver.db

import androidx.room.Room
import androidx.room.RoomDatabase
import java.io.File

fun getDatabaseBuilder(): RoomDatabase.Builder<AppDatabase> {
    val dbFile = desktopDatabaseFile()
    dbFile.parentFile?.mkdirs()
    return Room.databaseBuilder<AppDatabase>(
        name = dbFile.absolutePath,
    )
}

internal fun desktopDatabaseFile(): File = File(getAppDataDirectory(), "anibeaver.db")

internal actual fun libraryDatabaseFolder(): String? = desktopDatabaseFile().absoluteFile.parent

private fun getAppDataDirectory(): File {
    val os = System.getProperty("os.name").lowercase()
    val userHome = System.getProperty("user.home")

    return when {
        os.contains("win") -> {
            val appData = System.getenv("APPDATA") ?: "$userHome\\AppData\\Roaming"
            File(appData, "AniBeaver")
        }

        os.contains("mac") -> {
            File(userHome, "Library/Application Support/AniBeaver")
        }

        else -> {
            File(userHome, ".anibeaver")
        }
    }
}

