package org.anibeaver.anibeaver.core

import org.anibeaver.anibeaver.core.datastructures.EntryType
import org.anibeaver.anibeaver.core.datastructures.Status
import org.anibeaver.anibeaver.core.imports.MAL_MAX_BYTES
import org.anibeaver.anibeaver.core.imports.MalExportException
import org.anibeaver.anibeaver.core.imports.parseMalExport
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MalExportTest {
    @Test
    fun duplicateAndConflictingRowsDoNotChooseAnArbitraryWinner() {
        val copy = anime(1, "Repeat")
        val export = parse(copy + copy + anime(2, "Shared") + anime(3, "shared") +
            anime(4, "Conflicting ID") + anime(4, "Another name") + anime(5, "Bad progress", progress = "-1") +
            anime(6, "Incomplete pair") + anime(6, "Incomplete pair", status = "unknown") +
            manga(2, "Shared", "Plan to Read"))
        assertEquals(listOf(EntryType.Anime to "Repeat", EntryType.Manga to "Shared"),
            export.candidates.map { it.category to it.title })
        assertEquals(10, export.rowCount)
        assertEquals(1, export.duplicates)
        assertEquals(5, export.ambiguous)
        assertEquals(2, export.invalid)
    }

    @Test
    fun mapsMangaStatusesAndProgressWithoutInventingTotals() {
        val export = parse(manga(10, "Planning", "Plan to Read") + manga(11, "Paused", "On-Hold") +
            manga(12, "Dropped", "Dropped") + manga(13, "Complete &amp; done", "Completed"))
        assertEquals(listOf(Status.Planning, Status.Paused, Status.Dropped, Status.Completed), export.candidates.map { it.status })
        assertEquals(listOf(8, 8, 8, 8), export.candidates.map { it.progress })
        assertTrue(export.candidates.all { it.total == 0 })
        assertEquals("Complete & done", export.candidates.last().title)
    }

    @Test
    fun onlyRecognizedExportShapeIsAccepted() {
        assertFailsWith<MalExportException> { parseMalExport("<library/>".byteInputStream()) }
        assertFailsWith<MalExportException> { parseMalExport("<myanimelist><other/></myanimelist>".byteInputStream()) }
        assertFailsWith<MalExportException> { parseMalExport("<myanimelist><anime>".byteInputStream()) }
        assertTrue(parse("<myinfo><user_export_type>1</user_export_type></myinfo>").candidates.isEmpty())
    }

    @Test
    fun rejectsEvenAnEmptyDtdDeclaration() {
        val error = assertFailsWith<MalExportException> {
            parseMalExport("<!DOCTYPE myanimelist><myanimelist/>".byteInputStream())
        }
        assertTrue(error.message.orEmpty().contains("DTD"))
    }

    @Test
    fun boundsFileSizeAndNestingAndFieldLength() {
        val bytes = ByteArray(MAL_MAX_BYTES + 1) { 32 }
        "<myanimelist>".toByteArray().copyInto(bytes)
        "</myanimelist>".toByteArray().copyInto(bytes, bytes.size - "</myanimelist>".length)
        val oversized = assertFailsWith<MalExportException> { parseMalExport(bytes.inputStream()) }
        assertTrue(oversized.message.orEmpty().contains("16 MiB"))
        val nested = assertFailsWith<MalExportException> { parse("<metadata>".repeat(32) + "</metadata>".repeat(32)) }
        assertTrue(nested.message.orEmpty().contains("deeply"))
        val long = assertFailsWith<MalExportException> { parse(anime(1, "a".repeat(4_097))) }
        assertTrue(long.message.orEmpty().contains("4,096"))
    }

    @Test
    fun readsGzippedMalExportsLikePlainXml() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <myanimelist><myinfo><user_export_type>1</user_export_type></myinfo>
            ${anime(1, "星 &amp; Moon")}</myanimelist>""".encodeToByteArray()
        val export = parseMalExport(gzip(xml).inputStream())
        assertEquals(parseMalExport(xml.inputStream()), export)
        assertEquals("星 & Moon", export.candidates.single().title)
    }

    @Test
    fun gzipLimitCountsExpandedBytesIncludingTrailingWhitespace() {
        val xml = "<myanimelist><myinfo/></myanimelist>".encodeToByteArray()
        val oversized = ByteArray(MAL_MAX_BYTES + 1) { 32 }.also { xml.copyInto(it) }
        val atLimit = gzip(oversized.copyOf(MAL_MAX_BYTES))
        assertEquals(0, parseMalExport(atLimit.inputStream()).rowCount)

        val compressed = gzip(oversized)
        assertTrue(compressed.size < MAL_MAX_BYTES)
        val error = assertFailsWith<MalExportException> { parseMalExport(compressed.inputStream()) }
        assertTrue(error.message.orEmpty().contains("16 MiB"))
    }

    @Test
    fun gzipDoesNotBypassDtdRejection() {
        val compressed = gzip("<!DOCTYPE myanimelist><myanimelist><myinfo/></myanimelist>".encodeToByteArray())
        val error = assertFailsWith<MalExportException> { parseMalExport(compressed.inputStream()) }
        assertTrue(error.message.orEmpty().contains("DTD"))
    }

    @Test
    fun rejectsTruncatedGzipAfterTheXmlRoot() {
        val compressed = gzip("<myanimelist><myinfo/></myanimelist>".encodeToByteArray())
        val error = assertFailsWith<MalExportException> {
            parseMalExport(compressed.copyOf(compressed.size - 4).inputStream())
        }
        assertTrue(error.message.orEmpty().contains("gzip"))
    }

    private fun gzip(xml: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        GZIPOutputStream(this).use { it.write(xml) }
    }.toByteArray()

    private fun parse(rows: String) = parseMalExport("<myanimelist>$rows</myanimelist>".byteInputStream())
    private fun anime(id: Int, title: String, status: String = "Watching", progress: String = "2") =
        """<anime><series_animedb_id>$id</series_animedb_id><series_title>$title</series_title>
            <my_watched_episodes>$progress</my_watched_episodes><my_status>$status</my_status></anime>"""
    private fun manga(id: Int, title: String, status: String) =
        """<manga><manga_mangadb_id>$id</manga_mangadb_id><manga_title>$title</manga_title>
            <my_read_chapters>8</my_read_chapters><my_status>$status</my_status></manga>"""
}
