package org.anibeaver.anibeaver.db

import androidx.room.TransactionScope
import androidx.room.deferredTransaction
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.core.imports.MalExport
import org.anibeaver.anibeaver.core.imports.MalImportRow
import org.anibeaver.anibeaver.core.imports.malTitleKey
import org.anibeaver.anibeaver.db.entities.AnimeEntryEntity

internal class MalImportPreview internal constructor(
    val source: MalExport,
    val additions: List<MalImportRow>,
    val existing: Int,
    val ambiguous: Int,
)

internal data class MalAddedEntry(val id: Int, val row: MalImportRow, val revision: String)
internal data class MalImportResult(val added: List<MalAddedEntry>, val noLongerMissing: Int)

internal suspend fun AppDatabase.previewMalImport(source: MalExport): MalImportPreview =
    useReaderConnection { reader -> reader.deferredTransaction {
        val titles = localTitles()
        val additions = source.candidates.filter { titles[it.localKey] == null }
        val existing = source.candidates.count { titles[it.localKey] == false }
        val ambiguous = source.candidates.size - additions.size - existing
        MalImportPreview(source, additions, existing, ambiguous)
    } }

internal suspend fun AppDatabase.appendMalImport(preview: MalImportPreview): MalImportResult =
    useWriterConnection { writer -> writer.immediateTransaction {
        val titles = localTitles()
        // Do not promote rows that were skipped in the reviewed preview even if a match was since removed.
        val seen = titles.keys.toMutableSet()
        val missing = preview.additions.filter { seen.add(it.localKey) }
        val added = missing.map { row ->
            val generated = getDao().upsert(AnimeEntryEntity(
                animeName = row.title,
                releaseYear = "",
                status = row.status.id,
                episodesProgress = row.progress,
                episodesTotal = row.total,
                type = row.category.id,
            ))
            check(generated in 1..Int.MAX_VALUE.toLong()) { "The library cannot allocate another entry ID." }
            val id = generated.toInt()
            MalAddedEntry(id, row, checkNotNull(getDao().trackingRevision(progressKey(id, null))))
        }
        MalImportResult(added, preview.additions.size - missing.size)
    } }

private val MalImportRow.localKey get() = category.id to malTitleKey(title)

// Same title/category is enough to skip, never enough to link. Compare both library titles
// and named parts. Multiple distinct matches are ambiguous, even inside the same group.
private suspend fun TransactionScope<*>.localTitles(): Map<Pair<Int, String>, Boolean> {
    val titles = mutableMapOf<Pair<Int, String>, Boolean>()
    val firstParent = mutableMapOf<Pair<Int, String>, Int>()
    val namedParts = mutableSetOf<Pair<Int, String>>()
    usePrepared("""
        SELECT type, animeName, id, 0 FROM AnimeEntryEntity
        UNION ALL
        SELECT a.type, r.name, a.id, 1 FROM ReferenceEntity r JOIN AnimeEntryEntity a ON a.id = r.entryId
    """) { rows ->
        while (rows.step()) {
            val category = rows.getLong(0).toInt()
            if (EntryType.fromId(category) == null) continue
            val title = malTitleKey(rows.getText(1))
            if (title.isEmpty()) continue
            val key = category to title
            val id = rows.getLong(2).toInt()
            val previousParent = firstParent.putIfAbsent(key, id)
            val repeatedPart = rows.getLong(3) == 1L && !namedParts.add(key)
            titles[key] = titles[key] == true || (previousParent != null && previousParent != id) || repeatedPart
        }
    }
    return titles
}
