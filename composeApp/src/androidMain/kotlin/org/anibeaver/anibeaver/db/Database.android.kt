package org.anibeaver.anibeaver.db

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase

internal actual fun libraryDatabaseFolder(): String? = null

fun getDatabaseBuilder(context: Context): RoomDatabase.Builder<AppDatabase> {
    val appContext = context.applicationContext
    val dbFile = appContext.getDatabasePath("my_room.db")
    return Room.databaseBuilder<AppDatabase>(
        context = appContext,
        name = dbFile.absolutePath
    )
}
