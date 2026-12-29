package com.example.export

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import androidx.core.graphics.scale
import androidx.core.net.toUri
import com.example.listing.ListingExpertRules
import com.example.model.BatchCardItem
import com.example.model.LinkedInventoryUrl
import com.example.model.MarketplacePlatform
import com.example.model.SheetColumnFormat
import com.example.model.SheetWorkspaceConfig
import com.example.model.TradingCard
import com.example.model.formatUsdCents
import com.example.spreadsheet.BuiltInSheetColumn
import com.example.spreadsheet.EvaluatedWorkbook
import com.example.spreadsheet.SheetValue
import com.example.spreadsheet.WorkbookEvaluator
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

object CsvAndShareExporter {

    fun exportInventoryXlsxShareIntent(
        context: Context,
        cards: List<TradingCard>,
        config: SheetWorkspaceConfig = SheetWorkspaceConfig(),
        linkedUrls: List<LinkedInventoryUrl> = emptyList(),
    ): Result<Intent> = runCatching {
        val dir = File(context.cacheDir, "exports").apply { if (!exists()) mkdirs() }
        val file = File(dir, "cardsync_inventory_${System.currentTimeMillis()}.xlsx")
        val workbook = WorkbookEvaluator.evaluate(cards, config)
        FileOutputStream(file).use { out ->
            ExcelXlsxWorkbook.writeWorkbook(
                outputStream = out,
                workbook = workbook,
                linkedUrls = linkedUrls,
                imageProvider = { card -> readCardJpegForXlsx(card) },
            )
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = MIME_XLSX
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "CardSync Workbook (${cards.size} cards)")
            clipData = ClipData.newRawUri("CardSync Workbook", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(intent, "Open in Excel / Google Sheets (.xlsx)")
    }

    fun writeInventoryXlsxToUri(
        context: Context,
        destinationUri: Uri,
        cards: List<TradingCard>,
        config: SheetWorkspaceConfig = SheetWorkspaceConfig(),
        linkedUrls: List<LinkedInventoryUrl> = emptyList(),
    ): Result<Unit> = runCatching {
        val workbook = WorkbookEvaluator.evaluate(cards, config)
        context.contentResolver.openOutputStream(destinationUri)?.use { out ->
            ExcelXlsxWorkbook.writeWorkbook(
                outputStream = out,
                workbook = workbook,
                linkedUrls = linkedUrls,
                imageProvider = { card -> readCardJpegForXlsx(card) },
            )
        } ?: throw IllegalStateException("Unable to open destination file for writing.")
    }

    fun exportInventoryCsv(
        context: Context,
        cards: List<TradingCard>,
        config: SheetWorkspaceConfig = SheetWorkspaceConfig(),
        includeFormulas: Boolean = true,
    ): Result<Intent> = runCatching {
        val dir = File(context.cacheDir, "exports").apply { if (!exists()) mkdirs() }
        val file = File(dir, "cardsync_inventory_${System.currentTimeMillis()}.csv")
        val workbook = WorkbookEvaluator.evaluate(cards, config)
        file.writeText(buildCsvText(workbook, includeFormulas = includeFormulas))

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "CardSync Inventory Spreadsheet (${cards.size} cards)")
            clipData = ClipData.newRawUri("CardSync Inventory CSV", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(intent, "Export Inventory Spreadsheet (CSV)")
    }

    fun writeInventoryCsvToUri(
        context: Context,
        destinationUri: Uri,
        cards: List<TradingCard>,
        config: SheetWorkspaceConfig = SheetWorkspaceConfig(),
        includeFormulas: Boolean = false,
    ): Result<Unit> = runCatching {
        val workbook = WorkbookEvaluator.evaluate(cards, config)
        context.contentResolver.openOutputStream(destinationUri)?.use { out ->
            out.write(buildCsvText(workbook, includeFormulas = includeFormulas).toByteArray(Charsets.UTF_8))
        } ?: throw IllegalStateException("Unable to open CSV destination.")
    }

    fun buildCsvText(
        workbook: EvaluatedWorkbook,
        includeFormulas: Boolean = true,
    ): String {
        val cols = workbook.columns.filter {
            it.builtIn != BuiltInSheetColumn.ACTION && it.builtIn != BuiltInSheetColumn.PHOTO
        }
        val header = cols.joinToString(",") { escapeCsv(it.header, neutralizeFormula = true) }
        val body = workbook.rows.map { row ->
            cols.joinToString(",") { col ->
                val cell = row.cells.getOrNull(col.index)
                val out = when {
                    cell == null -> ""
                    includeFormulas && cell.isFormula ->
                        "=" + WorkbookEvaluator.toPortableExcelFormula(cell.raw, row.rowNumber)
                    cell.value is SheetValue.NumberVal && col.format == SheetColumnFormat.CURRENCY ->
                        cell.value.value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()
                    cell.value is SheetValue.NumberVal ->
                        cell.value.value.stripTrailingZeros().toPlainString()
                    else -> cell.value.asString()
                }
                escapeCsv(out, neutralizeFormula = !includeFormulas || !(cell?.isFormula == true))
            }
        }
        return (listOf(header) + body).joinToString("\n")
    }

    fun parseCsvToWorkbook(csvText: String, userId: String): ImportedWorkbookData {
        val rows = parseRfc4180Csv(csvText)
        return ExcelXlsxWorkbook.mapStringRowsToCards(rows, userId)
    }

    fun parseRfc4180Csv(input: String): List<List<String>> {
        val clean = input.removePrefix("\uFEFF")
        val delimiter = detectCsvDelimiter(clean)
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        val n = clean.length
        while (i < n) {
            val c = clean[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < n && clean[i + 1] == '"') {
                        field.append('"')
                        i += 2
                    } else {
                        inQuotes = false
                        i++
                    }
                } else {
                    field.append(c)
                    i++
                }
            } else {
                when (c) {
                    '"' -> { inQuotes = true; i++ }
                    delimiter -> { currentRow.add(field.toString()); field.setLength(0); i++ }
                    '\r' -> {
                        currentRow.add(field.toString()); field.setLength(0)
                        if (currentRow.any { it.isNotEmpty() }) rows.add(currentRow.toList())
                        currentRow.clear()
                        i += if (i + 1 < n && clean[i + 1] == '\n') 2 else 1
                    }
                    '\n' -> {
                        currentRow.add(field.toString()); field.setLength(0)
                        if (currentRow.any { it.isNotEmpty() }) rows.add(currentRow.toList())
                        currentRow.clear()
                        i++
                    }
                    else -> { field.append(c); i++ }
                }
            }
        }
        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(field.toString())
            if (currentRow.any { it.isNotEmpty() }) rows.add(currentRow.toList())
        }
        return rows
    }

    private fun detectCsvDelimiter(text: String): Char {
        var commas = 0
        var semis = 0
        var tabs = 0
        var inQuotes = false
        for (ch in text) {
            if (ch == '"') {
                inQuotes = !inQuotes
            } else if (!inQuotes) {
                if (ch == '\n' || ch == '\r') {
                    if (commas > 0 || semis > 0 || tabs > 0) break
                } else {
                    when (ch) {
                        ',' -> commas++
                        ';' -> semis++
                        '\t' -> tabs++
                    }
                }
            }
        }
        return when {
            tabs > commas && tabs >= semis -> '\t'
            semis > commas -> ';'
            else -> ','
        }
    }

    fun saveImportedCardImage(context: Context, imageBytes: ByteArray): Pair<String, String>? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return null

            var sample = 1
            while (maxOf(srcW / sample, srcH / sample) > 1600) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, decodeOpts) ?: return null
            try {
                val dir = File(context.filesDir, "cards").apply { if (!exists()) mkdirs() }
                val file = File(dir, "imported_${System.currentTimeMillis()}_${(Math.random() * 10000).toInt()}.png")
                FileOutputStream(file).use { out ->
                    decoded.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                val thumbB64 = encodeThumbnailBase64(decoded)
                file.absolutePath to thumbB64
            } finally {
                decoded.recycle()
            }
        }.getOrNull()
    }

    private fun readCardJpegForXlsx(card: TradingCard): ByteArray? {
        val localFile = card.imageLocalPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
        if (localFile != null) {
            runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(localFile.absolutePath, opts)
                val maxSide = maxOf(opts.outWidth, opts.outHeight).coerceAtLeast(1)
                var sample = 1
                while (maxSide / (sample * 2) >= 240) sample *= 2
                val bmp = BitmapFactory.decodeFile(
                    localFile.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                ) ?: return@runCatching null
                try {
                    compressThumbJpeg(bmp, maxLongEdge = 240, quality = 82)
                } finally {
                    bmp.recycle()
                }
            }.getOrNull()?.let { return it }
        }
        if (card.thumbnailBase64.isNotBlank()) {
            return runCatching { Base64.decode(card.thumbnailBase64, Base64.DEFAULT) }.getOrNull()
        }
        return null
    }

    private fun encodeThumbnailBase64(bitmap: Bitmap): String {
        val bytes = compressThumbJpeg(bitmap, maxLongEdge = 220, quality = 80)
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun compressThumbJpeg(bitmap: Bitmap, maxLongEdge: Int, quality: Int): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val scale = minOf(maxLongEdge.toFloat() / maxOf(w, 1), maxLongEdge.toFloat() / maxOf(h, 1), 1f)
        val scaled = if (scale < 1f) {
            bitmap.scale((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
        } else bitmap
        return try {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            out.toByteArray()
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    fun buildPlatformListingShareIntent(
        context: Context,
        card: TradingCard,
        platform: MarketplacePlatform,
    ): Intent {
        val listingText = buildString {
            appendLine(card.title)
            appendLine("Price: ${formatUsdCents(card.listedPriceCents.takeIf { it > 0 } ?: card.medianPriceCents)}")
            appendLine("Condition: ${card.condition}")
            appendLine("Description: ${card.formattedDescription}")
            if (card.tags.isNotEmpty()) {
                appendLine("Tags: ${card.tags.joinToString(" ") { "#${it.replace(" ", "")}" }}")
            }
        }

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("${platform.displayName} Listing", listingText))

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_SUBJECT, card.title)
            putExtra(Intent.EXTRA_TEXT, listingText)

            val imgFile = card.imageLocalPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
            if (imgFile != null) {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", imgFile)
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("${platform.displayName} Card Photo", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                type = "text/plain"
            }
        }
        return Intent.createChooser(sendIntent, "Cross-list to ${platform.displayName}")
    }

    fun buildListingPackageShareIntent(
        context: Context,
        title: String,
        priceCents: Long,
        condition: String,
        description: String,
        tags: List<String>,
        imageLocalPath: String,
        backImageLocalPath: String = "",
    ): Intent {
        val cleanTitle = title.trim().ifBlank { "Trading Card" }
        val listingText = buildString {
            appendLine(cleanTitle)
            if (priceCents > 0L) appendLine("Price: ${formatUsdCents(priceCents)}")
            if (condition.isNotBlank()) appendLine("Condition: $condition")
            if (description.isNotBlank()) appendLine(description)
            val cleanTags = tags.map { it.trim().replace(" ", "") }.filter { it.isNotBlank() }
            if (cleanTags.isNotEmpty()) {
                appendLine(cleanTags.joinToString(" ") { "#$it" })
            }
        }.trim()

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("CardSync Listing", listingText))

        val frontFile = imageLocalPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
        val backFile = backImageLocalPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
        val uris = ArrayList<Uri>(2).apply {
            if (frontFile != null) add(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", frontFile))
            if (backFile != null) add(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", backFile))
        }

        val sendIntent = if (uris.size > 1) {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_SUBJECT, cleanTitle)
                putExtra(Intent.EXTRA_TEXT, listingText)
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                clipData = ClipData.newRawUri("CardSync Card Photos", uris.first()).also { clip ->
                    uris.drop(1).forEach { extraUri -> clip.addItem(ClipData.Item(extraUri)) }
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND).apply {
                putExtra(Intent.EXTRA_SUBJECT, cleanTitle)
                putExtra(Intent.EXTRA_TEXT, listingText)
                if (uris.isNotEmpty()) {
                    val firstUri = uris.first()
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, firstUri)
                    clipData = ClipData.newRawUri("CardSync Card Photo", firstUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } else {
                    type = "text/plain"
                }
            }
        }
        return Intent.createChooser(sendIntent, "Export Card Listing & Photo")
    }

    fun exportBatchReviewReportJson(
        context: Context,
        items: List<BatchCardItem>,
    ): Result<Intent> = runCatching {
        val dir = File(context.cacheDir, "exports").apply { if (!exists()) mkdirs() }
        val file = File(dir, "cardsync_bulk_report_${System.currentTimeMillis()}.json")
        file.writeText(ListingExpertRules.buildBulkReviewJson(items), Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "CardSync Batch Review Report (${items.size} cards)")
            clipData = ClipData.newRawUri("CardSync Batch Review Report", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(intent, "Export Bulk Review Report (JSON)")
    }

    fun buildOpenMarketplaceIntent(platform: MarketplacePlatform): Intent =
        Intent(Intent.ACTION_VIEW, platform.webUrl.toUri())

    fun openExternalUrl(context: Context, rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        val uri = runCatching { trimmed.toUri() }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") return false
        return runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        }.isSuccess
    }

    private fun escapeCsv(value: String, neutralizeFormula: Boolean): String {
        val safe = if (neutralizeFormula && value.isNotEmpty() && value.first() in setOf('=', '+', '-', '@', '\t', '\r')) {
            "'$value"
        } else {
            value
        }
        val escaped = safe.replace("\"", "\"\"")
        return "\"$escaped\""
    }
}
