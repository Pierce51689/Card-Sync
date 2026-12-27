package com.example

import com.example.export.CsvAndShareExporter
import com.example.export.ExcelXlsxWorkbook
import com.example.model.LinkedInventoryUrl
import com.example.model.SheetColumnFormat
import com.example.model.SheetColumnSpec
import com.example.model.SheetWorkspaceConfig
import com.example.model.TradingCard
import com.example.spreadsheet.BuiltInSheetColumn
import com.example.spreadsheet.WorkbookEvaluator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExcelXlsxWorkbookTest {

    @Test
    fun `round-trips cards, formulas, custom columns, variables, linked URLs, and embedded photo`() {
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4, 0xFF.toByte(), 0xD9.toByte())
        val customCol = SheetColumnSpec(id = "col_binder", label = "Binder Slot", format = SheetColumnFormat.TEXT)
        val config = SheetWorkspaceConfig(
            id = SheetWorkspaceConfig.DEFAULT_DOC_ID,
            userId = "user_1",
            customColumns = listOf(customCol.encode()),
            namedVariables = mapOf("FEE_RATE" to "0.1325", "SHIPPING_COST" to "4.50"),
        )
        val card = TradingCard(
            id = "c1",
            userId = "user_1",
            title = "Pikachu 60/64",
            characterOrPlayer = "Pikachu",
            cardSet = "Jungle",
            releaseYear = 1999L,
            cardNumber = "60/64",
            condition = "Mint",
            category = "TCG",
            sportOrGame = "Pokemon",
            formattedDescription = "Pikachu 1999 Jungle edition in Mint condition",
            sku = "POK-1999-60",
            quantity = 2L,
            costBasisCents = 1000L,
            medianPriceCents = 2500L,
            listedPriceCents = 2400L,
            listingUrl = "https://example.com/pikachu",
            tags = listOf("pokemon", "jungle"),
            listingStatus = "ACTIVE",
            cellFormulas = mapOf(BuiltInSheetColumn.ASK.key to "=ROUND(N2*0.96,2)"),
            customCells = mapOf("col_binder" to "A-12"),
        )
        val link = LinkedInventoryUrl(
            id = "l1",
            userId = "user_1",
            label = "Store Sheet",
            url = "https://docs.google.com/spreadsheets/d/12345/edit",
            platformHint = "Google Sheets",
            trackedQuantity = 10L,
            trackedPriceCents = 1999L,
        )

        val evaluated = WorkbookEvaluator.evaluate(listOf(card), config)
        val baos = ByteArrayOutputStream()
        ExcelXlsxWorkbook.writeWorkbook(
            outputStream = baos,
            workbook = evaluated,
            linkedUrls = listOf(link),
            imageProvider = { fakeJpeg },
        )
        val xlsxBytes = baos.toByteArray()

        // Inspect ZIP structure
        val zipEntries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(xlsxBytes)).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                zipEntries[e.name] = zis.readBytes()
            }
        }
        assertTrue(zipEntries.containsKey("xl/media/image1.jpg"))
        assertTrue(zipEntries.containsKey("xl/drawings/drawing1.xml"))
        assertArrayEquals(fakeJpeg, zipEntries["xl/media/image1.jpg"])

        val sheet1Xml = String(zipEntries["xl/worksheets/sheet1.xml"]!!, StandardCharsets.UTF_8)
        assertTrue("Expected live formula in sheet1.xml", sheet1Xml.contains("<f>ROUND(N2*0.96,2)</f>"))
        val workbookXml = String(zipEntries["xl/workbook.xml"]!!, StandardCharsets.UTF_8)
        assertTrue("Expected definedNames for FEE_RATE", workbookXml.contains("FEE_RATE"))

        // Read back
        val imported = ExcelXlsxWorkbook.readWorkbook(ByteArrayInputStream(xlsxBytes), "user_1").getOrThrow()
        assertEquals(1, imported.cards.size)
        val restored = imported.cards.first()
        assertEquals("Pikachu 60/64", restored.card.title)
        assertEquals("Pikachu", restored.card.characterOrPlayer)
        assertEquals(1999L, restored.card.releaseYear)
        assertEquals(2L, restored.card.quantity)
        assertEquals("=ROUND(N2*0.96,2)", restored.card.cellFormulas[BuiltInSheetColumn.ASK.key])
        assertEquals("A-12", restored.card.customCells.values.firstOrNull())
        assertEquals("https://example.com/pikachu", restored.card.listingUrl)
        assertArrayEquals(fakeJpeg, restored.embeddedImageBytes)
        assertEquals("0.1325", imported.variables["FEE_RATE"])
        assertEquals("4.50", imported.variables["SHIPPING_COST"])
        assertEquals(1, imported.linkedUrls.size)
        assertEquals("Store Sheet", imported.linkedUrls.first().label)
    }

    @Test
    fun `rejects zip-slip path traversal entries`() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("../evil.txt"))
            zos.write("nope".toByteArray())
            zos.closeEntry()
        }
        val res = ExcelXlsxWorkbook.readWorkbook(ByteArrayInputStream(baos.toByteArray()), "user_1")
        assertTrue("Expected zip-slip payload to fail", res.isFailure)
    }

    @Test
    fun `rejects XML DOCTYPE entity expansion payloads`() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            val xxe = """<?xml version="1.0"?><!DOCTYPE foo [<!ENTITY xxe "bad">]><worksheet/>"""
            zos.write(xxe.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        val res = ExcelXlsxWorkbook.readWorkbook(ByteArrayInputStream(baos.toByteArray()), "user_1")
        assertTrue("Expected DOCTYPE payload to fail", res.isFailure)
    }

    @Test
    fun `reads XLSX with leading-slash rel targets, uppercase sharedStrings, and phonetic rPh tags`() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("xl/workbook.xml"))
            zos.write(
                """<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Inventory" sheetId="1" r:id="rId1"/></sheets></workbook>"""
                    .toByteArray(StandardCharsets.UTF_8)
            )
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("xl/_rels/workbook.xml.rels"))
            zos.write(
                """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="/xl/worksheets/tab1.xml"/></Relationships>"""
                    .toByteArray(StandardCharsets.UTF_8)
            )
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
            zos.write(
                """<?xml version="1.0"?><sst><si><t>Title</t></si><si><t>Charizard</t><rPh sb="0" eb="1"><t>PHONETIC</t></rPh></si></sst>"""
                    .toByteArray(StandardCharsets.UTF_8)
            )
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("xl/worksheets/tab1.xml"))
            zos.write(
                """<?xml version="1.0"?><worksheet><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c></row><row r="2"><c r="A2" t="s"><v>1</v></c></row></sheetData></worksheet>"""
                    .toByteArray(StandardCharsets.UTF_8)
            )
            zos.closeEntry()
        }

        val imported = ExcelXlsxWorkbook.readWorkbook(ByteArrayInputStream(baos.toByteArray()), "user_1").getOrThrow()
        assertEquals(1, imported.cards.size)
        assertEquals("Charizard", imported.cards.first().card.title)
    }

    @Test
    fun `parses semicolon CSV and tab-separated TSV spreadsheets`() {
        val semiCsv = "Title;Set;Year\nCharizard;Base Set;1999\n"
        val semiRows = CsvAndShareExporter.parseRfc4180Csv(semiCsv)
        assertEquals(listOf("Charizard", "Base Set", "1999"), semiRows[1])

        val tsv = "Title\tSet\tYear\nLugia\tNeo Genesis\t2000\n"
        val tsvRows = CsvAndShareExporter.parseRfc4180Csv(tsv)
        assertEquals(listOf("Lugia", "Neo Genesis", "2000"), tsvRows[1])
    }
}
