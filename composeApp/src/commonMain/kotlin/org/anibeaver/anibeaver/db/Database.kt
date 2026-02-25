package org.anibeaver.anibeaver.db

import androidx.room.*
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import org.anibeaver.anibeaver.core.datastructures.TagType
import org.anibeaver.anibeaver.db.daos.AnimeEntryDao
import org.anibeaver.anibeaver.db.daos.ReferenceDao
import org.anibeaver.anibeaver.db.daos.TagDao
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity
import org.anibeaver.anibeaver.db.entities.EntryTagEntity
import org.anibeaver.anibeaver.db.entities.ReferenceEntity
import org.anibeaver.anibeaver.db.entities.TagEntity


@Database(
    entities = [
        AnimeEntryEntity::class,
        TagEntity::class,
        EntryTagEntity::class,
        ReferenceEntity::class
    ],
    version = 8
)
@TypeConverters(DatabaseConverters::class)
@ConstructedBy(AppDatabaseConstructor::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun getDao(): AnimeEntryDao
    abstract fun tagDao(): TagDao
    abstract fun referenceDao(): ReferenceDao
}

class DatabaseConverters {
    @TypeConverter
    fun fromTagType(value: TagType?): String? = value?.name

    @TypeConverter
    fun toTagType(value: String?): TagType? = value?.let { TagType.valueOf(it) }

    @TypeConverter
    fun fromIntList(list: List<Int>?): String? = list?.joinToString(",")

    @TypeConverter
    fun toIntList(csv: String?): List<Int> = csv
        ?.takeIf { it.isNotBlank() }
        ?.split(",")
        ?.mapNotNull { it.toIntOrNull() }
        ?: emptyList()
}

// The Room compiler generates the `actual` implementations.
@Suppress("KotlinNoActualForExpect")
expect object AppDatabaseConstructor : RoomDatabaseConstructor<AppDatabase> {
    override fun initialize(): AppDatabase
}

val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
    override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
        // Step 1: Update all CUSTOM tags to GENRE in TagEntity
        connection.prepare("UPDATE TagEntity SET type = ? WHERE type = ?").use { statement ->
            statement.bindText(1, "GENRE")
            statement.bindText(2, "CUSTOM")
            statement.step()
        }

        // Step 2: Create new table without customTagIds
        connection.prepare(
            """
            CREATE TABLE IF NOT EXISTS AnimeEntryEntity_new (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                animeName TEXT NOT NULL,
                releaseYear TEXT NOT NULL,
                description TEXT NOT NULL,
                rating REAL NOT NULL,
                status INTEGER NOT NULL,
                releasingEvery INTEGER NOT NULL,
                coverArtSource TEXT NOT NULL,
                coverArtLocalPath TEXT NOT NULL,
                bannerArtSource TEXT NOT NULL,
                bannerArtLocalPath TEXT NOT NULL,
                studioTagIds TEXT NOT NULL,
                authorTagIds TEXT NOT NULL,
                genreTagIds TEXT NOT NULL,
                episodesTotal INTEGER NOT NULL,
                episodesProgress INTEGER NOT NULL,
                rewatches INTEGER NOT NULL,
                type INTEGER NOT NULL
            )
        """.trimIndent()
        ).use { it.step() }

        // Step 3: Copy data, merging customTagIds into genreTagIds
        connection.prepare(
            """
            INSERT INTO AnimeEntryEntity_new 
            SELECT id, animeName, releaseYear, description, rating, status, releasingEvery,
                   coverArtSource, coverArtLocalPath, bannerArtSource, bannerArtLocalPath,
                   studioTagIds, authorTagIds, genreTagIds,
                   episodesTotal, episodesProgress, rewatches, type
            FROM AnimeEntryEntity
        """.trimIndent()
        ).use { it.step() }

        // Step 4: Drop old table
        connection.prepare("DROP TABLE AnimeEntryEntity").use { it.step() }

        // Step 5: Rename new table
        connection.prepare("ALTER TABLE AnimeEntryEntity_new RENAME TO AnimeEntryEntity").use { it.step() }
    }
}

fun getRoomDatabase(
    builder: RoomDatabase.Builder<AppDatabase>
): AppDatabase {
    return builder
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addMigrations(MIGRATION_7_8)
        .build()
}