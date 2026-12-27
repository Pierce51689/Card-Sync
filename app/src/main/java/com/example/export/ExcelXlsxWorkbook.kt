package com.example.export

import com.example.model.CardCategory
import com.example.model.CardCondition
import com.example.model.LinkedInventoryUrl
import com.example.model.LinkedUrlStatus
import com.example.model.ListingStatus
import com.example.model.SheetColumnFormat
import com.example.model.SheetColumnSpec
import com.example.model.TradingCard
import com.example.spreadsheet.BuiltInSheetColumn
import com.example.spreadsheet.EvaluatedWorkbook
import com.example.spreadsheet.ResolvedColumn
import com.example.spreadsheet.SheetValue
import com.example.spreadsheet.WorkbookEvaluator
import com.example.spreadsheet.colIndexToLetters
import com.example.spreadsheet.parseCellRef
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ImportedCardRow(
    val card: TradingCard,
    val embeddedImageBytes: ByteArray? = null,
)

data class ImportedWorkbookData(
    val cards: List<ImportedCardRow>,
    val customColumns: List<SheetColumnSpec> = emptyList(),
    val variables: Map<String, String> = emptyMap(),
    val linkedUrls: List<LinkedInventoryUrl> = emptyList(),
)

private const val MAX_ZIP_ENTRIES = 300
private const val MAX_TOTAL_UNCOMPRESSED_BYTES = 16L * 1024L * 1024L
private const val MAX_SINGLE_ENTRY_BYTES = 8L * 1024L * 1024L
private const val MAX_IMPORT_ROWS = 500
private const val MAX_EMBEDDED_IMAGES = 150

const val MIME_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

/**
 * Pure-Kotlin OOXML (.xlsx) workbook writer and reader compatible with Microsoft Excel and
 * Google Sheets, preserving live formulas, named variables, linked URLs, styles, and embedded
 * card photos anchored inside column A cells.
 */
object ExcelXlsxWorkbook {

    private data class EmbeddedPhoto(
        val mediaIndex: Int,
        val rowZeroBased: Int,
        val jpegBytes: ByteArray,
    )

    fun writeWorkbook(
        outputStream: OutputStream,
        workbook: EvaluatedWorkbook,
        linkedUrls: List<LinkedInventoryUrl> = emptyList(),
        imageProvider: (TradingCard) -> ByteArray? = { null },
    ) {
        val exportColumns = workbook.columns.filter { it.builtIn != BuiltInSheetColumn.ACTION }
        val sortedVars = workbook.variables.entries.sortedBy { it.key.uppercase(Locale.US) }

        val photos = mutableListOf<EmbeddedPhoto>()
        workbook.rows.forEachIndexed { idx, row ->
            if (photos.size < MAX_EMBEDDED_IMAGES) {
                val bytes = imageProvider(row.card)
                if (bytes != null && bytes.isNotEmpty() && bytes.size <= 512 * 1024) {
                    photos.add(EmbeddedPhoto(mediaIndex = photos.size + 1, rowZeroBased = idx + 1, jpegBytes = bytes))
                }
            }
        }

        ZipOutputStream(outputStream).use { zip ->
            zip.putUtf8("[Content_Types].xml", buildContentTypes(hasPhotos = photos.isNotEmpty()))
            zip.putUtf8("_rels/.rels", buildRootRels())
            zip.putUtf8("xl/workbook.xml", buildWorkbookXml(sortedVars.map { it.key }))
            zip.putUtf8("xl/_rels/workbook.xml.rels", buildWorkbookRels())
            zip.putUtf8("xl/styles.xml", buildStylesXml())
            zip.putUtf8(
                "xl/worksheets/sheet1.xml",
                buildInventorySheetXml(workbook, exportColumns, hasPhotos = photos.isNotEmpty()),
            )
            zip.putUtf8("xl/worksheets/sheet2.xml", buildLinkedUrlsSheetXml(linkedUrls))
            zip.putUtf8("xl/worksheets/sheet3.xml", buildVariablesSheetXml(sortedVars))

            if (photos.isNotEmpty()) {
                zip.putUtf8("xl/worksheets/_rels/sheet1.xml.rels", buildSheet1Rels())
                zip.putUtf8("xl/drawings/drawing1.xml", buildDrawingXml(photos))
                zip.putUtf8("xl/drawings/_rels/drawing1.xml.rels", buildDrawingRels(photos))
                for (photo in photos) {
                    zip.putNextEntry(ZipEntry("xl/media/image${photo.mediaIndex}.jpg"))
                    zip.write(photo.jpegBytes)
                    zip.closeEntry()
                }
            }
        }
    }

    fun readWorkbook(
        inputStream: InputStream,
        userId: String,
    ): Result<ImportedWorkbookData> = runCatching {
        val entries = HashMap<String, ByteArray>()
        var totalBytes = 0L
        var entryCount = 0

        ZipInputStream(inputStream).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_ZIP_ENTRIES) {
                    throw IllegalArgumentException("Spreadsheet archive has too many entries (max $MAX_ZIP_ENTRIES).")
                }
                val name = entry.name.replace('\\', '/').trimStart('/')
                if (entry.name.contains("..") || entry.name.startsWith("/") || entry.name.startsWith("\\")) {
                    throw SecurityException("Rejected unsafe archive path in spreadsheet.")
                }
                if (!entry.isDirectory && isRelevantXlsxEntry(name)) {
                    val data = readBoundedBytes(zis, MAX_SINGLE_ENTRY_BYTES)
                    totalBytes += data.size
                    if (totalBytes > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                        throw IllegalArgumentException("Spreadsheet file exceeds maximum uncompressed size (16 MB).")
                    }
                    entries[name.lowercase(Locale.US)] = data
                }
                zis.closeEntry()
            }
        }

        val sharedStrings = entries["xl/sharedstrings.xml"]?.let(::parseSharedStrings).orEmpty()
        val sheetPaths = parseSheetPaths(entries["xl/workbook.xml"], entries["xl/_rels/workbook.xml.rels"])
        val inventoryEntryName = sheetPaths.entries
            .firstOrNull { it.key.equals("Inventory", ignoreCase = true) }?.value
            ?: sheetPaths.values.firstOrNull()
            ?: entries.keys.filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }.sorted().firstOrNull()
            ?: "xl/worksheets/sheet1.xml"

        val inventoryXml = entries[inventoryEntryName.lowercase(Locale.US)]
            ?: throw IllegalArgumentException("No worksheet data found inside .xlsx archive.")
        val rawGrid = parseWorksheetCells(inventoryXml, sharedStrings)
        val rowImages = extractDrawingImages(entries, inventoryEntryName)

        val (cards, customCols) = mapRawGridToCards(
            grid = rawGrid,
            rowImages = rowImages,
            userId = userId,
        )

        val variables = sheetPaths.entries
            .firstOrNull { it.key.equals("Variables", ignoreCase = true) }?.value
            ?.let { entries[it.lowercase(Locale.US)] }
            ?.let { parseVariablesGrid(parseWorksheetCells(it, sharedStrings)) }
            .orEmpty()

        val linkedUrls = sheetPaths.entries
            .firstOrNull { it.key.equals("Linked URLs", ignoreCase = true) }?.value
            ?.let { entries[it.lowercase(Locale.US)] }
            ?.let { parseLinkedUrlsGrid(parseWorksheetCells(it, sharedStrings), userId) }
            .orEmpty()

        ImportedWorkbookData(
            cards = cards,
            customColumns = customCols,
            variables = variables,
            linkedUrls = linkedUrls,
        )
    }

    private data class RawImportedCell(
        val text: String,
        val formula: String? = null,
    )

    internal fun mapStringRowsToCards(
        rows: List<List<String>>,
        userId: String,
    ): ImportedWorkbookData {
        val grid = HashMap<Int, MutableMap<Int, RawImportedCell>>()
        rows.take(MAX_IMPORT_ROWS + 1).forEachIndexed { rIdx, cols ->
            val rowMap = HashMap<Int, RawImportedCell>()
            cols.forEachIndexed { cIdx, value ->
                val trimmed = value.trim()
                val formula = if (trimmed.startsWith("=")) trimmed else null
                rowMap[cIdx] = RawImportedCell(text = trimmed, formula = formula)
            }
            grid[rIdx + 1] = rowMap
        }
        val (cards, customCols) = mapRawGridToCards(grid, emptyMap(), userId)
        return ImportedWorkbookData(cards = cards, customColumns = customCols)
    }

    private fun mapRawGridToCards(
        grid: Map<Int, Map<Int, RawImportedCell>>,
        rowImages: Map<Int, ByteArray>,
        userId: String,
    ): Pair<List<ImportedCardRow>, List<SheetColumnSpec>> {
        val headerRow = grid[1] ?: return emptyList<ImportedCardRow>() to emptyList()
        val maxCol = (headerRow.keys.maxOrNull() ?: return emptyList<ImportedCardRow>() to emptyList()).coerceAtMost(60)

        val builtInByCol = HashMap<Int, BuiltInSheetColumn>()
        val customByCol = HashMap<Int, SheetColumnSpec>()
        val customSpecs = mutableListOf<SheetColumnSpec>()

        for (c in 0..maxCol) {
            val header = headerRow[c]?.text?.trim().orEmpty()
            if (header.isBlank()) continue
            val mapped = matchHeaderToBuiltIn(header)
            if (mapped != null) {
                if (mapped !in builtInByCol.values) builtInByCol[c] = mapped
            } else if (!header.equals("Cross-List", ignoreCase = true) && !header.equals("1-Click List", ignoreCase = true)) {
                val safeId = "col_" + header.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').take(24)
                    .ifBlank { colIndexToLetters(c).lowercase(Locale.US) }
                if (customSpecs.size < 20 && customSpecs.none { it.id == safeId }) {
                    val fmt = when {
                        header.contains('$') || header.contains("price", true) || header.contains("cost", true) || header.contains("fee", true) || header.contains("profit", true) -> SheetColumnFormat.CURRENCY
                        header.contains('%') || header.contains("roi", true) || header.contains("margin", true) || header.contains("rate", true) -> SheetColumnFormat.PERCENT
                        header.contains("url", true) || header.contains("link", true) -> SheetColumnFormat.URL
                        else -> SheetColumnFormat.TEXT
                    }
                    val spec = SheetColumnSpec(id = safeId, label = header.take(40), widthDp = 132, format = fmt)
                    customByCol[c] = spec
                    customSpecs.add(spec)
                }
            }
        }

        val sortedRowNums = grid.keys.filter { it >= 2 }.sorted().take(MAX_IMPORT_ROWS)
        val out = mutableListOf<ImportedCardRow>()
        for (r in sortedRowNums) {
            val row = grid[r].orEmpty()
            val allText = row.values.joinToString("") { it.text.trim() }
            val hasImg = rowImages.containsKey(r)
            if (allText.isBlank() && !hasImg) continue

            fun cell(col: BuiltInSheetColumn): RawImportedCell? {
                val idx = builtInByCol.entries.firstOrNull { it.value == col }?.key ?: return null
                return row[idx]
            }

            val rawTitle = cell(BuiltInSheetColumn.TITLE)?.text.orEmpty().trim()
            if (rawTitle.startsWith("TOTAL (", ignoreCase = true) || rawTitle.equals("TOTAL", ignoreCase = true)) {
                continue
            }

            val character = cell(BuiltInSheetColumn.CHARACTER)?.text.orEmpty().trim().ifBlank { rawTitle }
            val title = rawTitle.ifBlank { character }.ifBlank { if (hasImg) "Imported Card $r" else continue }
            val set = cell(BuiltInSheetColumn.SET)?.text.orEmpty().trim().ifBlank { "Base Set" }
            val year = cell(BuiltInSheetColumn.YEAR)?.text?.toDoubleOrNull()?.toLong()?.coerceIn(1850L, 2100L) ?: 2024L
            val number = cell(BuiltInSheetColumn.NUMBER)?.text.orEmpty().trim()
            val condition = CardCondition.fromLabel(cell(BuiltInSheetColumn.CONDITION)?.text).label
            val category = CardCategory.fromLabel(cell(BuiltInSheetColumn.CATEGORY)?.text).label
            val game = cell(BuiltInSheetColumn.GAME)?.text.orEmpty().trim().ifBlank {
                if (category == CardCategory.SPORTS.label) "Sports" else "Pokemon"
            }
            val desc = cell(BuiltInSheetColumn.DESCRIPTION)?.text.orEmpty().trim()
                .ifBlank { "$character $year $set edition in $condition condition" }
                .take(1200)
            val sku = cell(BuiltInSheetColumn.SKU)?.text.orEmpty().trim()
            val qty = cell(BuiltInSheetColumn.QTY)?.text?.toDoubleOrNull()?.toLong()?.coerceIn(0L, 100_000L) ?: 1L
            val costCents = parseCents(cell(BuiltInSheetColumn.COST)?.text)
            val medianCents = parseCents(cell(BuiltInSheetColumn.MEDIAN)?.text)
            val askCents = parseCents(cell(BuiltInSheetColumn.ASK)?.text)
            val rawUrl = cell(BuiltInSheetColumn.URL)?.text.orEmpty().trim()
            val listingUrl = if (rawUrl.startsWith("https://", true) || rawUrl.startsWith("http://", true)) rawUrl.take(600) else ""
            val tags = cell(BuiltInSheetColumn.TAGS)?.text.orEmpty()
                .split(",", ";")
                .map { it.trim().removePrefix("#").lowercase(Locale.US) }
                .filter { it.isNotBlank() }
                .distinct()
                .take(15)
            val status = ListingStatus.fromName(cell(BuiltInSheetColumn.STATUS)?.text).name

            val formulas = LinkedHashMap<String, String>()
            for ((cIdx, bCol) in builtInByCol) {
                val f = row[cIdx]?.formula?.trim() ?: continue
                if (!f.startsWith("=")) continue
                val defaultF = WorkbookEvaluator.defaultFormulaFor(bCol, r)
                if (defaultF == null || !f.equals(defaultF, ignoreCase = true)) {
                    formulas[bCol.key] = f.take(500)
                }
            }

            val customCells = LinkedHashMap<String, String>()
            for ((cIdx, spec) in customByCol) {
                val c = row[cIdx] ?: continue
                val stored = c.formula?.takeIf { it.startsWith("=") } ?: c.text
                if (stored.isNotBlank()) customCells[spec.id] = stored.take(500)
            }

            val card = TradingCard(
                userId = userId,
                title = title.take(160),
                characterOrPlayer = character.ifBlank { title }.take(120),
                cardSet = set.take(120),
                releaseYear = year,
                cardNumber = number.take(40),
                condition = condition,
                category = category,
                sportOrGame = game.take(60),
                formattedDescription = desc,
                tags = tags,
                sku = sku.take(80),
                quantity = qty,
                costBasisCents = costCents,
                medianPriceCents = medianCents,
                previousMedianCents = medianCents,
                listedPriceCents = if (askCents > 0L) askCents else medianCents,
                listingStatus = status,
                listingUrl = listingUrl,
                cellFormulas = formulas,
                customCells = customCells,
            )
            out.add(ImportedCardRow(card = card, embeddedImageBytes = rowImages[r]))
        }
        return out to customSpecs
    }

    private fun matchHeaderToBuiltIn(header: String): BuiltInSheetColumn? {
        val h = header.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")
        return when {
            h in setOf("photo", "image", "img", "picture", "thumbnail") -> BuiltInSheetColumn.PHOTO
            h in setOf("title", "cardname", "name", "item", "producttitle", "listingtitle") -> BuiltInSheetColumn.TITLE
            h in setOf("cardplayer", "playercharacter", "character", "player", "pokemon") -> BuiltInSheetColumn.CHARACTER
            h in setOf("set", "cardset", "edition", "series", "expansion") -> BuiltInSheetColumn.SET
            h in setOf("year", "releaseyear") -> BuiltInSheetColumn.YEAR
            h in setOf("card", "cardnumber", "number", "no", "num", "collectornumber") -> BuiltInSheetColumn.NUMBER
            h in setOf("condition", "cond", "grade") -> BuiltInSheetColumn.CONDITION
            h in setOf("category", "cat", "type") -> BuiltInSheetColumn.CATEGORY
            h in setOf("gamesport", "sportgame", "game", "sport", "tcg", "franchise") -> BuiltInSheetColumn.GAME
            h in setOf("description", "desc", "listingdescription", "standarddescription", "notes", "body") -> BuiltInSheetColumn.DESCRIPTION
            h in setOf("sku", "stockcode", "barcode", "itemcode") -> BuiltInSheetColumn.SKU
            h in setOf("qty", "quantity", "stock", "count", "onhand", "inventory") -> BuiltInSheetColumn.QTY
            h in setOf("cost", "costbasis", "costusd", "costbasisusd", "buyprice", "purchaseprice", "paid") -> BuiltInSheetColumn.COST
            h in setOf("median", "medianusd", "medianprice", "medianpriceusd", "market", "marketprice", "value", "comp") -> BuiltInSheetColumn.MEDIAN
            h in setOf("ask", "askusd", "askprice", "askingprice", "askingpriceusd", "price", "listprice", "listedprice", "sellprice") -> BuiltInSheetColumn.ASK
            h in setOf("totalcost", "totalcostusd") -> BuiltInSheetColumn.TOTAL_COST
            h in setOf("estfees", "fees", "fee", "estimatedfees") -> BuiltInSheetColumn.EST_FEES
            h in setOf("netprofit", "profit", "net") -> BuiltInSheetColumn.NET_PROFIT
            h in setOf("roi", "roipct", "roipercent") -> BuiltInSheetColumn.ROI
            h in setOf("margin", "marginpct", "marginpercent", "profitmargin") -> BuiltInSheetColumn.MARGIN
            h in setOf("url", "linkedurl", "listingurl", "link", "storeurl", "weburl", "producturl") -> BuiltInSheetColumn.URL
            h in setOf("tags", "tag", "labels", "keywords") -> BuiltInSheetColumn.TAGS
            h in setOf("status", "listingstatus", "state") -> BuiltInSheetColumn.STATUS
            else -> null
        }
    }

    private fun parseCents(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val cleaned = raw.trim().replace("$", "").replace(",", "")
        return cleaned.toDoubleOrNull()?.let { Math.round(it * 100.0) }?.coerceIn(0L, 1_000_000_000L) ?: 0L
    }

    // --- XML Writers ---

    private fun buildContentTypes(hasPhotos: Boolean): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""")
        append("""<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""")
        append("""<Default Extension="xml" ContentType="application/xml"/>""")
        if (hasPhotos) {
            append("""<Default Extension="jpg" ContentType="image/jpeg"/>""")
        }
        append("""<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""")
        append("""<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""")
        append("""<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""")
        append("""<Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""")
        append("""<Override PartName="/xl/worksheets/sheet3.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""")
        if (hasPhotos) {
            append("""<Override PartName="/xl/drawings/drawing1.xml" ContentType="application/vnd.openxmlformats-officedocument.drawing+xml"/>""")
        }
        append("</Types>")
    }

    private fun buildRootRels(): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
            """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>""" +
            """</Relationships>"""

    private fun buildWorkbookXml(variableNames: List<String>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""")
        append("<sheets>")
        append("""<sheet name="Inventory" sheetId="1" r:id="rId1"/>""")
        append("""<sheet name="Linked URLs" sheetId="2" r:id="rId2"/>""")
        append("""<sheet name="Variables" sheetId="3" r:id="rId3"/>""")
        append("</sheets>")
        if (variableNames.isNotEmpty()) {
            append("<definedNames>")
            variableNames.forEachIndexed { idx, name ->
                val clean = name.replace(Regex("[^A-Za-z0-9_]"), "_")
                if (clean.isNotEmpty() && clean.first().isLetter()) {
                    append("""<definedName name="${xmlEsc(clean)}">Variables!${'$'}B${'$'}${idx + 2}</definedName>""")
                }
            }
            append("</definedNames>")
        }
        append("</workbook>")
    }

    private fun buildWorkbookRels(): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
            """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>""" +
            """<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>""" +
            """<Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet3.xml"/>""" +
            """<Relationship Id="rId4" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""" +
            """</Relationships>"""

    private fun buildStylesXml(): String = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <numFmts count="2">
    <numFmt numFmtId="164" formatCode="&quot;$&quot;#,##0.00;(&quot;$&quot;#,##0.00);&quot;$&quot;0.00"/>
    <numFmt numFmtId="165" formatCode="0.0%"/>
  </numFmts>
  <fonts count="4">
    <font><sz val="11"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><color rgb="FF0F172A"/><name val="Calibri"/></font>
    <font><u/><sz val="11"/><color rgb="FF1D4ED8"/><name val="Calibri"/></font>
  </fonts>
  <fills count="4">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF1E3A8A"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFEDF2F7"/></patternFill></fill>
  </fills>
  <borders count="2">
    <border><left/><right/><top/><bottom/><diagonal/></border>
    <border><top style="thin"><color rgb="FFCBD5E1"/></top><bottom style="double"><color rgb="FF0F172A"/></bottom></border>
  </borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="9">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
    <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/>
    <xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>
    <xf numFmtId="165" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>
    <xf numFmtId="3" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>
    <xf numFmtId="0" fontId="2" fillId="3" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1"/>
    <xf numFmtId="164" fontId="2" fillId="3" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyNumberFormat="1"/>
    <xf numFmtId="165" fontId="2" fillId="3" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyNumberFormat="1"/>
    <xf numFmtId="0" fontId="3" fillId="0" borderId="0" xfId="0" applyFont="1"/>
  </cellXfs>
</styleSheet>"""

    private fun buildInventorySheetXml(
        workbook: EvaluatedWorkbook,
        exportColumns: List<ResolvedColumn>,
        hasPhotos: Boolean,
    ): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""")
        append("""<sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>""")
        append("<cols>")
        exportColumns.forEachIndexed { idx, col ->
            val excelWidth = (col.widthDp / 6.8).coerceIn(10.0, 48.0)
            append("""<col min="${idx + 1}" max="${idx + 1}" width="${String.format(Locale.US, "%.1f", excelWidth)}" customWidth="1"/>""")
        }
        append("</cols><sheetData>")

        // Header row 1
        append("""<row r="1" ht="24" customHeight="1">""")
        exportColumns.forEachIndexed { idx, col ->
            val ref = "${colIndexToLetters(idx)}1"
            append("""<c r="$ref" s="1" t="inlineStr"><is><t>${xmlEsc(col.header)}</t></is></c>""")
        }
        append("</row>")

        // Data rows 2..N+1
        workbook.rows.forEach { evalRow ->
            val r = evalRow.rowNumber
            val rowHt = if (hasPhotos) " ht=\"58\" customHeight=\"1\"" else ""
            append("""<row r="$r"$rowHt>""")
            exportColumns.forEachIndexed { cIdx, col ->
                val ref = "${colIndexToLetters(cIdx)}$r"
                val cell = evalRow.cells.getOrNull(col.index)
                if (cell == null || col.builtIn == BuiltInSheetColumn.PHOTO) {
                    if (cell != null && cell.isFormula) {
                        appendCellXml(ref, cell.raw, cell.value, col.format, r, isTotal = false)
                    }
                } else {
                    appendCellXml(ref, cell.raw, cell.value, col.format, r, isTotal = false)
                }
            }
            append("</row>")
        }

        // Totals row
        val totRow = workbook.totalsRowNumber
        append("""<row r="$totRow" ht="24" customHeight="1">""")
        exportColumns.forEachIndexed { cIdx, col ->
            val ref = "${colIndexToLetters(cIdx)}$totRow"
            val cell = workbook.totals.getOrNull(col.index)
            if (cell != null && cell.raw.isNotBlank()) {
                appendCellXml(ref, cell.raw, cell.value, col.format, totRow, isTotal = true)
            } else {
                append("""<c r="$ref" s="5"/>""")
            }
        }
        append("</row></sheetData>")

        if (exportColumns.isNotEmpty() && workbook.rows.isNotEmpty()) {
            val lastRef = "${colIndexToLetters(exportColumns.lastIndex)}${workbook.rows.size + 1}"
            append("""<autoFilter ref="A1:$lastRef"/>""")
        }
        if (hasPhotos) {
            append("""<drawing r:id="rId1"/>""")
        }
        append("</worksheet>")
    }

    private fun StringBuilder.appendCellXml(
        ref: String,
        raw: String,
        value: SheetValue,
        format: SheetColumnFormat,
        rowNumber: Int,
        isTotal: Boolean,
    ) {
        val style = when {
            isTotal && format == SheetColumnFormat.CURRENCY -> 6
            isTotal && format == SheetColumnFormat.PERCENT -> 7
            isTotal -> 5
            format == SheetColumnFormat.CURRENCY -> 2
            format == SheetColumnFormat.PERCENT -> 3
            format == SheetColumnFormat.URL -> 8
            format == SheetColumnFormat.NUMBER && value is SheetValue.NumberVal && value.value.stripTrailingZeros().scale() <= 0 -> 4
            else -> 0
        }
        val trimmed = raw.trim()
        if (trimmed.startsWith("=")) {
            val portable = WorkbookEvaluator.toPortableExcelFormula(trimmed, rowNumber)
            when (value) {
                is SheetValue.NumberVal -> {
                    val d = value.value.toDouble()
                    if (d.isFinite()) {
                        append("""<c r="$ref" s="$style"><f>${xmlEsc(portable)}</f><v>${value.value.toString()}</v></c>""")
                    } else {
                        append("""<c r="$ref" s="$style" t="str"><f>${xmlEsc(portable)}</f><v>${xmlEsc(value.formatForDisplay(format))}</v></c>""")
                    }
                }
                is SheetValue.BoolVal -> append("""<c r="$ref" s="$style" t="b"><f>${xmlEsc(portable)}</f><v>${if (value.value) 1 else 0}</v></c>""")
                is SheetValue.ErrorVal -> append("""<c r="$ref" s="$style" t="e"><f>${xmlEsc(portable)}</f><v>${xmlEsc(value.code)}</v></c>""")
                else -> append("""<c r="$ref" s="$style" t="str"><f>${xmlEsc(portable)}</f><v>${xmlEsc(value.asString())}</v></c>""")
            }
            return
        }

        when (value) {
            is SheetValue.Empty -> if (style != 0) append("""<c r="$ref" s="$style"/>""")
            is SheetValue.NumberVal -> {
                val d = value.value.toDouble()
                if (d.isFinite()) {
                    append("""<c r="$ref" s="$style"><v>${value.value.toPlainString()}</v></c>""")
                } else {
                    append("""<c r="$ref" s="$style" t="inlineStr"><is><t>${xmlEsc(value.formatForDisplay(format))}</t></is></c>""")
                }
            }
            is SheetValue.BoolVal -> append("""<c r="$ref" s="$style" t="b"><v>${if (value.value) 1 else 0}</v></c>""")
            else -> {
                val text = raw
                if (text.isNotEmpty()) {
                    val spaceAttr = if (text.first().isWhitespace() || text.last().isWhitespace()) """ xml:space="preserve"""" else ""
                    append("""<c r="$ref" s="$style" t="inlineStr"><is><t$spaceAttr>${xmlEsc(text)}</t></is></c>""")
                }
            }
        }
    }

    private fun buildLinkedUrlsSheetXml(urls: List<LinkedInventoryUrl>): String = buildString {
        val headers = listOf("Label", "URL", "Platform", "Tracked Qty", "Tracked Price", "Status", "Last Summary", "Notes")
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
        append("""<row r="1">""")
        headers.forEachIndexed { i, h ->
            append("""<c r="${colIndexToLetters(i)}1" s="1" t="inlineStr"><is><t>${xmlEsc(h)}</t></is></c>""")
        }
        append("</row>")
        urls.forEachIndexed { idx, item ->
            val r = idx + 2
            append("""<row r="$r">""")
            val vals = listOf(
                item.label,
                item.url,
                item.platformHint,
                item.trackedQuantity.toString(),
                String.format(Locale.US, "%.2f", item.trackedPriceCents / 100.0),
                item.lastStatus,
                item.lastSummary,
                item.notes,
            )
            vals.forEachIndexed { i, v ->
                val ref = "${colIndexToLetters(i)}$r"
                when (i) {
                    3 -> append("""<c r="$ref" s="4"><v>$v</v></c>""")
                    4 -> append("""<c r="$ref" s="2"><v>$v</v></c>""")
                    1 -> append("""<c r="$ref" s="8" t="inlineStr"><is><t>${xmlEsc(v)}</t></is></c>""")
                    else -> append("""<c r="$ref" t="inlineStr"><is><t>${xmlEsc(v)}</t></is></c>""")
                }
            }
            append("</row>")
        }
        append("</sheetData></worksheet>")
    }

    private fun buildVariablesSheetXml(vars: List<Map.Entry<String, String>>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
        append("""<row r="1"><c r="A1" s="1" t="inlineStr"><is><t>Variable</t></is></c><c r="B1" s="1" t="inlineStr"><is><t>Value</t></is></c><c r="C1" s="1" t="inlineStr"><is><t>Usage</t></is></c></row>""")
        vars.forEachIndexed { idx, (k, v) ->
            val r = idx + 2
            append("""<row r="$r"><c r="A$r" t="inlineStr"><is><t>${xmlEsc(k)}</t></is></c>""")
            val num = v.trim().toDoubleOrNull()
            if (num != null && num.isFinite()) {
                append("""<c r="B$r"><v>${v.trim()}</v></c>""")
            } else {
                append("""<c r="B$r" t="inlineStr"><is><t>${xmlEsc(v)}</t></is></c>""")
            }
            append("""<c r="C$r" t="inlineStr"><is><t>Use directly in formulas as =${xmlEsc(k)}</t></is></c></row>""")
        }
        append("</sheetData></worksheet>")
    }

    private fun buildSheet1Rels(): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
            """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/drawing" Target="../drawings/drawing1.xml"/>""" +
            """</Relationships>"""

    private fun buildDrawingRels(photos: List<EmbeddedPhoto>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
        for (p in photos) {
            append("""<Relationship Id="rId${p.mediaIndex}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/image${p.mediaIndex}.jpg"/>""")
        }
        append("</Relationships>")
    }

    private fun buildDrawingXml(photos: List<EmbeddedPhoto>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<xdr:wsDr xmlns:xdr="http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""")
        for (p in photos) {
            val r = p.rowZeroBased
            append("""<xdr:twoCellAnchor editAs="oneCell">""")
            append("""<xdr:from><xdr:col>0</xdr:col><xdr:colOff>57150</xdr:colOff><xdr:row>$r</xdr:row><xdr:rowOff>38100</xdr:rowOff></xdr:from>""")
            append("""<xdr:to><xdr:col>0</xdr:col><xdr:colOff>552450</xdr:colOff><xdr:row>$r</xdr:row><xdr:rowOff>700000</xdr:rowOff></xdr:to>""")
            append("""<xdr:pic><xdr:nvPicPr><xdr:cNvPr id="${p.mediaIndex}" name="Card ${p.mediaIndex}"/><xdr:cNvPicPr><a:picLocks noChangeAspect="1"/></xdr:cNvPicPr></xdr:nvPicPr>""")
            append("""<xdr:blipFill><a:blip r:embed="rId${p.mediaIndex}"/><a:stretch><a:fillRect/></a:stretch></xdr:blipFill>""")
            append("""<xdr:spPr><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></xdr:spPr></xdr:pic><xdr:clientData/></xdr:twoCellAnchor>""")
        }
        append("</xdr:wsDr>")
    }

    // --- Safe XML Readers ---

    private fun isRelevantXlsxEntry(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower == "xl/workbook.xml" ||
            lower == "xl/_rels/workbook.xml.rels" ||
            lower == "xl/sharedstrings.xml" ||
            (lower.startsWith("xl/worksheets/") && lower.endsWith(".xml")) ||
            (lower.startsWith("xl/worksheets/_rels/") && lower.endsWith(".rels")) ||
            lower.startsWith("xl/drawings/") ||
            lower.startsWith("xl/media/")
    }

    private fun readBoundedBytes(zis: ZipInputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = zis.read(buf)
            if (n < 0) break
            if (n == 0) continue
            total += n
            if (total > maxBytes) throw IllegalArgumentException("Spreadsheet entry exceeds size limit.")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun newSafeParser(xmlBytes: ByteArray): XmlPullParser {
        val preview = String(xmlBytes, 0, minOf(xmlBytes.size, 8192), StandardCharsets.UTF_8)
        if (preview.contains("<!DOCTYPE", ignoreCase = true) || preview.contains("<!ENTITY", ignoreCase = true)) {
            throw SecurityException("Rejected unsafe XML document type declaration.")
        }
        val factory = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://xmlpull.org/v1/doc/features.html#process-docdecl", false) }
        }
        return factory.newPullParser().apply {
            setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
        }
    }

    private fun parseSharedStrings(xmlBytes: ByteArray): List<String> {
        val parser = newSafeParser(xmlBytes)
        val out = mutableListOf<String>()
        var inSi = false
        var inRPh = false
        var inT = false
        val sb = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "si" -> { inSi = true; inRPh = false; sb.setLength(0) }
                    "rPh" -> if (inSi) inRPh = true
                    "t" -> if (inSi && !inRPh) inT = true
                }
                XmlPullParser.TEXT -> if (inSi && !inRPh && inT) sb.append(parser.text.orEmpty())
                XmlPullParser.END_TAG -> when (parser.name) {
                    "t" -> inT = false
                    "rPh" -> inRPh = false
                    "si" -> { inSi = false; inRPh = false; out.add(sb.toString()) }
                }
            }
            event = parser.next()
        }
        return out
    }

    private fun resolveXlsxTarget(baseDir: String, rawTarget: String): String {
        val cleaned = rawTarget.replace('\\', '/').trim()
        val combined = if (cleaned.startsWith("/")) cleaned.trimStart('/') else "$baseDir$cleaned"
        val parts = ArrayDeque<String>()
        for (seg in combined.split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeLast()
                else -> parts.addLast(seg)
            }
        }
        return parts.joinToString("/").lowercase(Locale.US)
    }

    private fun parseSheetPaths(workbookXml: ByteArray?, relsXml: ByteArray?): LinkedHashMap<String, String> {
        val relMap = HashMap<String, String>()
        if (relsXml != null) {
            val p = newSafeParser(relsXml)
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && p.name == "Relationship") {
                    val id = p.getAttributeValue(null, "Id").orEmpty()
                    val target = p.getAttributeValue(null, "Target").orEmpty()
                    if (id.isNotBlank() && target.isNotBlank()) {
                        relMap[id] = resolveXlsxTarget("xl/", target)
                    }
                }
                ev = p.next()
            }
        }
        val out = LinkedHashMap<String, String>()
        if (workbookXml != null) {
            val p = newSafeParser(workbookXml)
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && p.name == "sheet") {
                    val name = p.getAttributeValue(null, "name").orEmpty()
                    var rId = ""
                    for (i in 0 until p.attributeCount) {
                        if (p.getAttributeName(i) == "id") rId = p.getAttributeValue(i).orEmpty()
                    }
                    val path = relMap[rId]
                    if (name.isNotBlank() && path != null) out[name] = path
                }
                ev = p.next()
            }
        }
        return out
    }

    private fun parseWorksheetCells(
        xmlBytes: ByteArray,
        sharedStrings: List<String>,
    ): Map<Int, Map<Int, RawImportedCell>> {
        val parser = newSafeParser(xmlBytes)
        val grid = HashMap<Int, MutableMap<Int, RawImportedCell>>()
        var curRow = 0
        var curCol = -1
        var curType = ""
        var inF = false
        var inV = false
        var inT = false
        val fBuf = StringBuilder()
        val vBuf = StringBuilder()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> {
                        curRow = parser.getAttributeValue(null, "r")?.toIntOrNull() ?: (curRow + 1)
                        curCol = -1
                    }
                    "c" -> {
                        val ref = parser.getAttributeValue(null, "r")
                        val parsed = ref?.let(::parseCellRef)
                        if (parsed != null) {
                            curRow = parsed.row
                            curCol = parsed.col
                        } else {
                            curCol++
                        }
                        curType = parser.getAttributeValue(null, "t").orEmpty()
                        fBuf.setLength(0)
                        vBuf.setLength(0)
                    }
                    "f" -> inF = true
                    "v" -> inV = true
                    "t" -> inT = true
                }
                XmlPullParser.TEXT -> {
                    val txt = parser.text.orEmpty()
                    if (inF) fBuf.append(txt)
                    else if (inV || inT) vBuf.append(txt)
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "f" -> inF = false
                    "v" -> inV = false
                    "t" -> inT = false
                    "c" -> {
                        if (curRow in 1..(MAX_IMPORT_ROWS + 2) && curCol >= 0) {
                            val rawVal = vBuf.toString()
                            val resolved = when (curType) {
                                "s" -> rawVal.toIntOrNull()?.let { sharedStrings.getOrNull(it) }.orEmpty()
                                "b" -> if (rawVal == "1") "TRUE" else "FALSE"
                                else -> rawVal
                            }
                            val formula = fBuf.toString().trim().takeIf { it.isNotEmpty() }?.let { "=$it" }
                            if (resolved.isNotEmpty() || formula != null) {
                                grid.getOrPut(curRow) { HashMap() }[curCol] = RawImportedCell(resolved, formula)
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }
        return grid
    }

    private fun extractDrawingImages(
        entries: Map<String, ByteArray>,
        inventorySheetPath: String,
    ): Map<Int, ByteArray> {
        val sheetFile = inventorySheetPath.substringAfterLast('/')
        val sheetRelsKey = "xl/worksheets/_rels/$sheetFile.rels".lowercase(Locale.US)
        var drawingPath = "xl/drawings/drawing1.xml"
        entries[sheetRelsKey]?.let { sheetRelsXml ->
            runCatching {
                val p = newSafeParser(sheetRelsXml)
                var ev = p.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG && p.name == "Relationship") {
                        val type = p.getAttributeValue(null, "Type").orEmpty()
                        val target = p.getAttributeValue(null, "Target").orEmpty()
                        if (type.endsWith("/drawing", ignoreCase = true) && target.isNotBlank()) {
                            drawingPath = resolveXlsxTarget("xl/worksheets/", target)
                            break
                        }
                    }
                    ev = p.next()
                }
            }
        }
        val drawingXml = entries[drawingPath] ?: return emptyMap()
        val drawingDir = drawingPath.substringBeforeLast('/', "")
        val drawingFile = drawingPath.substringAfterLast('/')
        val relsKey = if (drawingDir.isBlank()) "_rels/$drawingFile.rels" else "$drawingDir/_rels/$drawingFile.rels"
        val relsXml = entries[relsKey] ?: return emptyMap()
        val relToMedia = HashMap<String, String>()
        runCatching {
            val rp = newSafeParser(relsXml)
            var ev = rp.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && rp.name == "Relationship") {
                    val id = rp.getAttributeValue(null, "Id").orEmpty()
                    val target = rp.getAttributeValue(null, "Target").orEmpty()
                    if (id.isNotBlank() && target.isNotBlank()) {
                        val base = if (drawingDir.isBlank()) "" else "$drawingDir/"
                        relToMedia[id] = resolveXlsxTarget(base, target)
                    }
                }
                ev = rp.next()
            }
        }
        val out = HashMap<Int, ByteArray>()
        runCatching {
            val dp = newSafeParser(drawingXml)
            var inAnchor = false
            var inFrom = false
            var inRow = false
            var anchorRow = -1
            var anchorEmbed = ""
            var ev = dp.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> when (dp.name) {
                        "twoCellAnchor", "oneCellAnchor" -> { inAnchor = true; anchorRow = -1; anchorEmbed = "" }
                        "from" -> if (inAnchor) inFrom = true
                        "row" -> if (inFrom) inRow = true
                        "blip" -> if (inAnchor) {
                            for (i in 0 until dp.attributeCount) {
                                if (dp.getAttributeName(i) == "embed") anchorEmbed = dp.getAttributeValue(i).orEmpty()
                            }
                        }
                    }
                    XmlPullParser.TEXT -> if (inRow) anchorRow = dp.text.orEmpty().trim().toIntOrNull() ?: -1
                    XmlPullParser.END_TAG -> when (dp.name) {
                        "row" -> inRow = false
                        "from" -> inFrom = false
                        "twoCellAnchor", "oneCellAnchor" -> {
                            if (anchorRow >= 1 && anchorEmbed.isNotBlank()) {
                                val bytes = relToMedia[anchorEmbed]?.let { entries[it] }
                                if (bytes != null) out[anchorRow + 1] = bytes
                            }
                            inAnchor = false
                        }
                    }
                }
                ev = dp.next()
            }
        }
        return out
    }

    private fun parseVariablesGrid(grid: Map<Int, Map<Int, RawImportedCell>>): Map<String, String> = buildMap {
        for (r in grid.keys.filter { it >= 2 }.sorted().take(40)) {
            val row = grid[r] ?: continue
            val k = row[0]?.text?.trim().orEmpty().uppercase(Locale.US).replace(Regex("[^A-Z0-9_]"), "_")
            val v = row[1]?.formula ?: row[1]?.text?.trim().orEmpty()
            if (k.isNotBlank() && k.first().isLetter() && v.isNotBlank()) put(k, v)
        }
    }

    private fun parseLinkedUrlsGrid(
        grid: Map<Int, Map<Int, RawImportedCell>>,
        userId: String,
    ): List<LinkedInventoryUrl> = buildList {
        for (r in grid.keys.filter { it >= 2 }.sorted().take(100)) {
            val row = grid[r] ?: continue
            val label = row[0]?.text?.trim().orEmpty()
            val url = row[1]?.text?.trim().orEmpty()
            if (url.startsWith("https://", true) || url.startsWith("http://", true)) {
                add(
                    LinkedInventoryUrl(
                        userId = userId,
                        label = label.ifBlank { "Imported URL" }.take(100),
                        url = url.take(600),
                        platformHint = row[2]?.text?.trim().orEmpty().ifBlank { "Custom" }.take(40),
                        trackedQuantity = row[3]?.text?.toDoubleOrNull()?.toLong()?.coerceAtLeast(0L) ?: 0L,
                        trackedPriceCents = parseCents(row[4]?.text),
                        lastStatus = LinkedUrlStatus.fromName(row[5]?.text).name,
                        lastSummary = row[6]?.text?.trim().orEmpty().take(240),
                        notes = row[7]?.text?.trim().orEmpty().take(400),
                    )
                )
            }
        }
    }

    private fun ZipOutputStream.putUtf8(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        write(content.toByteArray(StandardCharsets.UTF_8))
        closeEntry()
    }

    private fun xmlEsc(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> if (ch.code >= 0x20 || ch == '\n' || ch == '\r' || ch == '\t') append(ch)
            }
        }
    }
}
