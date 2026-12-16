package org.anibeaver.anibeaver.core.imports

import io.github.vinceglb.filekit.source
import io.github.vinceglb.filekit.withScopedAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.asInputStream
import kotlinx.io.buffered
import org.anibeaver.anibeaver.core.FileController
import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.core.datastructures.Status
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.text.Normalizer
import java.util.zip.GZIPInputStream
import javax.xml.parsers.SAXParserFactory

internal const val MAL_MAX_BYTES = 16 * 1024 * 1024
private const val MAX_ROWS = 20_000
private const val MAX_DEPTH = 32
private const val MAX_FIELD_LENGTH = 4_096

internal data class MalImportRow(
    val category: EntryType,
    val malId: Int,
    val title: String,
    val status: Status,
    val progress: Int,
    val total: Int,
)

internal data class MalExport(
    val candidates: List<MalImportRow>,
    val rowCount: Int,
    val duplicates: Int,
    val ambiguous: Int,
    val invalid: Int,
)

internal class MalExportException(message: String, cause: Throwable? = null) : IOException(message, cause)

internal suspend fun chooseMalExport(): MalExport? {
    val file = FileController.chooseFile(listOf("xml", "gz")) ?: return null
    return withContext(Dispatchers.IO) {
        file.withScopedAccess { selected ->
            selected.source().buffered().asInputStream().use(::parseMalExport)
        }
    }
}

internal fun malTitleKey(title: String): String = Normalizer.normalize(title, Normalizer.Form.NFC)
    .lowercase().trim().splitToSequence(WHITESPACE).filter(String::isNotEmpty).joinToString(" ")

private val WHITESPACE = Regex("[\\s\\p{Z}]+")

internal fun parseMalExport(input: InputStream): MalExport {
    val handler = ExportHandler()
    // The caller owns the input; still close the gzip decoder to release its inflater.
    val buffered = BufferedInputStream(object : FilterInputStream(input) {
        override fun close() = Unit
    })
    buffered.mark(2)
    val gzipped = buffered.read() == 0x1f && buffered.read() == 0x8b
    buffered.reset()
    try {
        val reader = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
        // Reject the declaration itself and also prevent external resolution independently.
        reader.setFeature("http://xml.org/sax/features/external-general-entities", false)
        reader.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
        reader.entityResolver = handler
        reader.errorHandler = handler
        reader.contentHandler = handler
        if (gzipped) {
            MalGzipInput(buffered).use { reader.parse(InputSource(LimitedInput(it))) }
        } else {
            reader.parse(InputSource(LimitedInput(buffered)))
        }
    } catch (e: SAXException) {
        val rejection = e.exception as? MalExportException
        throw rejection ?: MalExportException("Not a supported MyAnimeList XML export.", e)
    } catch (e: IOException) {
        if (!gzipped || e is MalExportException) throw e
        throw MalExportException("Could not decompress the MyAnimeList gzip export.", e)
    }
    return handler.finish()
}

private class MalGzipInput(input: InputStream) : GZIPInputStream(input) {
    override fun read(bytes: ByteArray, offset: Int, length: Int): Int = try {
        super.read(bytes, offset, length)
    } catch (e: EOFException) {
        // SAX may interpret EOFException as a normal end of document after the root closes.
        throw MalExportException("The MyAnimeList gzip export is truncated.", e)
    }
}

private class LimitedInput(private val input: InputStream) : InputStream() {
    private var remaining = MAL_MAX_BYTES

    override fun read(): Int {
        val byte = input.read()
        if (byte != -1) consume(1)
        return byte
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        val read = input.read(bytes, offset, minOf(length, remaining + 1))
        if (read > 0) consume(read)
        return read
    }

    private fun consume(size: Int) {
        remaining -= size
        if (remaining < 0) throw MalExportException("The XML export exceeds the 16 MiB limit.")
    }
}

private enum class Section(val element: String, val category: EntryType, val id: String, val title: String, val total: String, val progress: String) {
    ANIME("anime", EntryType.Anime, "series_animedb_id", "series_title", "series_episodes", "my_watched_episodes"),
    MANGA("manga", EntryType.Manga, "manga_mangadb_id", "manga_title", "manga_chapters", "my_read_chapters");

    val fields = setOf(id, title, total, progress, "my_status")
}

private class ExportHandler : DefaultHandler2() {
    private data class SourceRow(val category: EntryType, val id: Int?, val titleKey: String?, val candidate: MalImportRow?)

    private var depth = 0
    private var section: Section? = null
    private var field: String? = null
    private var hasHeader = false
    private var malformedRow = false
    private val text = StringBuilder()
    private val fields = hashMapOf<String, String>()
    private val rows = mutableListOf<SourceRow>()

    override fun startDTD(name: String?, publicId: String?, systemId: String?) = reject("DTD declarations are not allowed.")
    override fun resolveEntity(publicId: String?, systemId: String?): InputSource = reject("External entities are not allowed.")
    override fun resolveEntity(name: String?, publicId: String?, baseURI: String?, systemId: String?): InputSource =
        reject("External entities are not allowed.")

    override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
        depth++
        if (depth > MAX_DEPTH) reject("The XML export is nested too deeply.")
        if (depth == 1 && (uri.isNotEmpty() || localName != "myanimelist")) {
            reject("Choose a MyAnimeList anime or manga XML export.")
        }
        if (depth == 2 && uri.isEmpty()) {
            if (localName == "myinfo") hasHeader = true
            section = Section.entries.firstOrNull { it.element == localName }
            if (section != null && rows.size == MAX_ROWS) reject("The XML export exceeds the 20,000-row limit.")
        }
        if (depth == 3 && uri.isEmpty() && section?.fields?.contains(localName) == true) {
            field = localName
            text.clear()
        } else if (field != null) {
            malformedRow = true
        }
    }

    override fun characters(chars: CharArray, start: Int, length: Int) {
        if (field == null || depth != 3) return
        if (length > MAX_FIELD_LENGTH - text.length) reject("An XML field exceeds the 4,096-character limit.")
        text.append(chars, start, length)
    }

    override fun endElement(uri: String, localName: String, qName: String) {
        if (depth == 3) {
            field?.let { name -> if (fields.put(name, text.toString()) != null) malformedRow = true }
            field = null
        }
        if (depth == 2) {
            section?.let { category -> rows += readRow(category) }
            section = null
            fields.clear()
            malformedRow = false
        }
        depth--
    }

    private fun readRow(section: Section): SourceRow {
        val id = fields[section.id]?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        val title = fields[section.title]?.trim().orEmpty()
        val titleKey = malTitleKey(title).takeIf(String::isNotEmpty)
        val status = when (fields["my_status"]?.trim()?.lowercase()) {
            "watching", "reading" -> Status.Watching
            "completed" -> Status.Completed
            "on-hold", "on hold" -> Status.Paused
            "dropped" -> Status.Dropped
            "plan to watch", "plan to read" -> Status.Planning
            else -> null
        }
        val progress = number(section.progress)
        val total = number(section.total)
        val candidate = if (malformedRow || id == null || titleKey == null || status == null || progress == null || total == null) null
        else MalImportRow(section.category, id, title, status, progress, total)
        return SourceRow(section.category, id, titleKey, candidate)
    }

    private fun number(name: String): Int? {
        val value = fields[name]?.trim().orEmpty()
        return if (value.isEmpty()) 0 else value.toIntOrNull()?.takeIf { it >= 0 }
    }

    fun finish(): MalExport {
        if (!hasHeader && rows.isEmpty()) throw MalExportException("Choose a MyAnimeList anime or manga XML export.")
        val conflictingIds = rows.filter { it.id != null }.groupBy { it.category to it.id }
            .filterValues { matches -> matches.any { it.candidate != matches.first().candidate } }.keys
        val conflictingTitles = rows.filter { it.titleKey != null }.groupBy { it.category to it.titleKey }
            .filterValues { matches -> matches.any { it.id != matches.first().id } }.keys
        val seen = hashSetOf<Pair<EntryType, Int>>()
        val candidates = mutableListOf<MalImportRow>()
        var duplicates = 0
        var ambiguous = 0
        var invalid = 0
        for (row in rows) {
            val candidate = row.candidate
            if (candidate == null) {
                invalid++
                continue
            }
            val id = candidate.category to candidate.malId
            when {
                id in conflictingIds || row.category to row.titleKey in conflictingTitles -> ambiguous++
                !seen.add(id) -> duplicates++
                else -> candidates += candidate
            }
        }
        return MalExport(candidates, rows.size, duplicates, ambiguous, invalid)
    }

    private fun reject(message: String): Nothing = throw SAXException(MalExportException(message))
}
