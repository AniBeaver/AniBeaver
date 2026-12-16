package org.anibeaver.anibeaver.db

import androidx.room.*
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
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

// Only desktop supports revealing the library database in a file manager.
internal expect fun libraryDatabaseFolder(): String?

@Database(
    entities = [
        AnimeEntryEntity::class,
        TagEntity::class,
        EntryTagEntity::class,
        ReferenceEntity::class,
        QuickProgressGuard::class,
        TrackingRevision::class,
    ],
    version = 10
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
    override fun migrate(connection: SQLiteConnection) {
        // Replacing the parent table can cascade-delete its children on this connection.
        connection.execSQL("CREATE TEMP TABLE legacy_tag_links AS SELECT entryId, tagId FROM EntryTagEntity")
        connection.execSQL("CREATE TEMP TABLE legacy_references AS SELECT id, entryId, note, anilistId, name, orderIndex, isPriority FROM ReferenceEntity")
        connection.execSQL("CREATE TEMP TABLE legacy_entry_sequence AS SELECT seq FROM sqlite_sequence WHERE name = 'AnimeEntryEntity'")
        val oldGenreIds = readLegacyGenreIds(connection)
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

        // Merge valid custom tag memberships after rebuilding the entry table.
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

        connection.execSQL("INSERT OR IGNORE INTO EntryTagEntity (entryId, tagId) SELECT entryId, tagId FROM legacy_tag_links")
        connection.execSQL("INSERT OR IGNORE INTO ReferenceEntity (id, entryId, note, anilistId, name, orderIndex, isPriority) SELECT id, entryId, note, anilistId, name, orderIndex, isPriority FROM legacy_references")
        connection.execSQL("INSERT INTO sqlite_sequence (name, seq) SELECT 'AnimeEntryEntity', seq FROM legacy_entry_sequence WHERE NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name = 'AnimeEntryEntity')")
        connection.execSQL("UPDATE sqlite_sequence SET seq = MAX(seq, COALESCE((SELECT seq FROM legacy_entry_sequence), 0)) WHERE name = 'AnimeEntryEntity'")
        restoreLegacyGenreIds(connection, oldGenreIds)
        connection.execSQL("DROP TABLE legacy_tag_links")
        connection.execSQL("DROP TABLE legacy_references")
        connection.execSQL("DROP TABLE legacy_entry_sequence")
    }
}

private data class LegacyGenreIds(val entryId: Long, val genres: List<Int>, val custom: List<Int>)

private fun readLegacyGenreIds(connection: SQLiteConnection): List<LegacyGenreIds> {
    val converter = DatabaseConverters()
    return connection.prepare("SELECT id, genreTagIds, customTagIds FROM AnimeEntryEntity").use { rows ->
        buildList {
            while (rows.step()) {
                add(LegacyGenreIds(rows.getLong(0), converter.toIntList(rows.getText(1)), converter.toIntList(rows.getText(2))))
            }
        }
    }
}

private fun restoreLegacyGenreIds(connection: SQLiteConnection, entries: List<LegacyGenreIds>) {
    val genres = connection.prepare("SELECT id FROM TagEntity WHERE type = 'GENRE'").use { rows ->
        buildSet { while (rows.step()) add(rows.getLong(0).toInt()) }
    }
    connection.prepare("UPDATE AnimeEntryEntity SET genreTagIds = ? WHERE id = ?").use { update ->
        connection.prepare("INSERT OR IGNORE INTO EntryTagEntity (entryId, tagId) VALUES (?, ?)").use { link ->
            for (entry in entries) {
                val customs = entry.custom.filter { it in genres }.distinct()
                val merged = (entry.genres + customs).distinct()
                update.bindText(1, merged.joinToString(","))
                update.bindLong(2, entry.entryId)
                update.step()
                update.reset()
                for (id in customs) {
                    link.bindLong(1, entry.entryId)
                    link.bindLong(2, id.toLong())
                    link.step()
                    link.reset()
                }
            }
        }
    }
}

internal val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE ReferenceEntity ADD COLUMN progress INTEGER")
        connection.execSQL("ALTER TABLE ReferenceEntity ADD COLUMN total INTEGER")
        connection.execSQL("ALTER TABLE ReferenceEntity ADD COLUMN status INTEGER")
    }
}

private val MIGRATION_9_10 = object : androidx.room.migration.Migration(9, 10) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("CREATE TABLE QuickProgressGuard (targetKey TEXT NOT NULL PRIMARY KEY, token TEXT NOT NULL)")
        connection.execSQL("CREATE TABLE TrackingRevision (targetKey TEXT NOT NULL PRIMARY KEY, token TEXT NOT NULL)")
        connection.execSQL("INSERT INTO TrackingRevision SELECT 'entry:' || id, lower(hex(randomblob(16))) FROM AnimeEntryEntity")
        for (field in listOf("progress", "status")) {
            connection.execSQL("INSERT INTO TrackingRevision SELECT '$field:' || id, lower(hex(randomblob(16))) FROM ReferenceEntity")
        }
        installQuickProgressGuards(connection)
        installTrackingRevisions(connection)
    }
}

fun getRoomDatabase(
    builder: RoomDatabase.Builder<AppDatabase>
): AppDatabase {
    return builder
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addMigrations(MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10)
        .addCallback(object : RoomDatabase.Callback() {
            override fun onCreate(connection: SQLiteConnection) {
                installQuickProgressGuards(connection)
                installTrackingRevisions(connection)
            }
        })
        .build()
}