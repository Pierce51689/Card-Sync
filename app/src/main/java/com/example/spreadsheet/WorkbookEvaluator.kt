package com.example.spreadsheet

import com.example.model.SheetWorkspaceConfig
import com.example.model.TradingCard
import java.math.BigDecimal
import java.util.Locale

data class EvaluatedCell(
    val coord: CellCoord,
    val raw: String,
    val value: SheetValue,
    val isFormula: Boolean,
    val isCustomOverride: Boolean,
)

data class EvaluatedRow(
    val card: TradingCard,
    /** 1-based Excel row index (first card is row 2). */
    val rowNumber: Int,
    val cells: List<EvaluatedCell>,
)

data class EvaluatedWorkbook(
    val columns: List<ResolvedColumn>,
    val rows: List<EvaluatedRow>,
    val totalsRowNumber: Int,
    val totals: List<EvaluatedCell>,
    val variables: Map<String, String>,
) {
    fun getCell(coord: CellCoord): EvaluatedCell? {
        if (coord.row == totalsRowNumber) return totals.getOrNull(coord.col)
        val rowIdx = coord.row - 2
        return rows.getOrNull(rowIdx)?.cells?.getOrNull(coord.col)
    }

    fun columnIndexByKey(key: String): Int =
        columns.indexOfFirst { it.key.equals(key, ignoreCase = true) }
}

/**
 * Evaluates a live [List] of [TradingCard] rows + [SheetWorkspaceConfig] into an Excel/Google Sheets
 * compatible 2D workbook with row-local pricing formulas, named variables, and a sticky totals row.
 */
object WorkbookEvaluator {

    fun buildColumns(config: SheetWorkspaceConfig): List<ResolvedColumn> {
        val builtIns = BuiltInSheetColumn.entries.mapIndexed { idx, col ->
            ResolvedColumn(
                index = idx,
                key = col.key,
                header = col.header,
                widthDp = col.widthDp,
                format = col.format,
                builtIn = col,
                isCustom = false,
            )
        }
        val customs = config.parsedCustomColumns().mapIndexed { idx, spec ->
            ResolvedColumn(
                index = builtIns.size + idx,
                key = spec.id,
                header = spec.label,
                widthDp = spec.widthDp,
                format = spec.format,
                builtIn = null,
                isCustom = true,
            )
        }
        return builtIns + customs
    }

    fun defaultFormulaFor(col: BuiltInSheetColumn, row: Int): String? = when (col) {
        BuiltInSheetColumn.TOTAL_COST -> "=L$row*M$row"
        BuiltInSheetColumn.EST_FEES -> "=IF(O$row>0,ROUND(O$row*FEE_RATE+PAYMENT_FIXED,2),0)"
        BuiltInSheetColumn.NET_PROFIT -> "=(O$row-M$row-Q$row)*L$row"
        BuiltInSheetColumn.ROI -> "=IF(P$row>0,R$row/P$row,0)"
        BuiltInSheetColumn.MARGIN -> "=IF(O$row*L$row>0,R$row/(O$row*L$row),0)"
        else -> null
    }

    fun rawCellString(card: TradingCard, col: ResolvedColumn, rowNumber: Int): Pair<String, Boolean> {
        val override = card.cellFormulas[col.key]
        if (!override.isNullOrBlank()) return override to true

        if (col.isCustom) {
            return card.customCells[col.key].orEmpty() to false
        }

        return when (val b = col.builtIn) {
            BuiltInSheetColumn.PHOTO -> "" to false
            BuiltInSheetColumn.TITLE -> card.title to false
            BuiltInSheetColumn.CHARACTER -> card.characterOrPlayer to false
            BuiltInSheetColumn.SET -> card.cardSet to false
            BuiltInSheetColumn.YEAR -> card.releaseYear.toString() to false
            BuiltInSheetColumn.NUMBER -> card.cardNumber to false
            BuiltInSheetColumn.CONDITION -> card.condition to false
            BuiltInSheetColumn.CATEGORY -> card.category to false
            BuiltInSheetColumn.GAME -> card.sportOrGame to false
            BuiltInSheetColumn.DESCRIPTION -> card.formattedDescription to false
            BuiltInSheetColumn.SKU -> card.sku to false
            BuiltInSheetColumn.QTY -> card.quantity.toString() to false
            BuiltInSheetColumn.COST -> centsToPlain(card.costBasisCents) to false
            BuiltInSheetColumn.MEDIAN -> centsToPlain(card.medianPriceCents) to false
            BuiltInSheetColumn.ASK -> centsToPlain(card.listedPriceCents) to false
            BuiltInSheetColumn.TOTAL_COST,
            BuiltInSheetColumn.EST_FEES,
            BuiltInSheetColumn.NET_PROFIT,
            BuiltInSheetColumn.ROI,
            BuiltInSheetColumn.MARGIN -> (defaultFormulaFor(b, rowNumber) ?: "") to false
            BuiltInSheetColumn.URL -> card.listingUrl to false
            BuiltInSheetColumn.TAGS -> card.tags.joinToString(", ") to false
            BuiltInSheetColumn.STATUS -> card.listingStatus to false
            BuiltInSheetColumn.ACTION, null -> "" to false
        }
    }

    fun totalFormulaFor(col: ResolvedColumn, lastDataRow: Int): String {
        if (lastDataRow < 2) {
            return if (col.builtIn == BuiltInSheetColumn.TITLE) "TOTAL (0)" else ""
        }
        val letter = col.letter
        return when (col.builtIn) {
            BuiltInSheetColumn.TITLE -> "TOTAL (${lastDataRow - 1})"
            BuiltInSheetColumn.QTY,
            BuiltInSheetColumn.TOTAL_COST,
            BuiltInSheetColumn.NET_PROFIT -> "=SUM(${letter}2:${letter}$lastDataRow)"
            BuiltInSheetColumn.COST -> "=AVERAGE(${letter}2:${letter}$lastDataRow)"
            BuiltInSheetColumn.MEDIAN -> "=SUMPRODUCT(L2:L$lastDataRow,N2:N$lastDataRow)"
            BuiltInSheetColumn.ASK -> "=SUMPRODUCT(L2:L$lastDataRow,O2:O$lastDataRow)"
            BuiltInSheetColumn.EST_FEES -> "=SUMPRODUCT(L2:L$lastDataRow,Q2:Q$lastDataRow)"
            BuiltInSheetColumn.ROI -> {
                val totRow = lastDataRow + 1
                "=IF(P$totRow>0,R$totRow/P$totRow,0)"
            }
            BuiltInSheetColumn.MARGIN -> {
                val totRow = lastDataRow + 1
                "=IF(O$totRow>0,R$totRow/O$totRow,0)"
            }
            else -> ""
        }
    }

    fun evaluate(
        cards: List<TradingCard>,
        config: SheetWorkspaceConfig,
    ): EvaluatedWorkbook {
        val columns = buildColumns(config)
        val variables = config.effectiveVariables()
        val lastDataRow = cards.size + 1
        val totalsRowNumber = cards.size + 2
        val memo = HashMap<CellCoord, SheetValue>(cards.size * columns.size + 32)
        val resolvingVars = HashSet<String>()

        lateinit var grid: SheetGridSource
        grid = object : SheetGridSource {
            override fun getRawCell(coord: CellCoord): String {
                val col = columns.getOrNull(coord.col) ?: return ""
                if (coord.row == 1) return col.header
                if (coord.row == totalsRowNumber) return totalFormulaFor(col, lastDataRow)
                val card = cards.getOrNull(coord.row - 2) ?: return ""
                return rawCellString(card, col, coord.row).first
            }

            override fun getVariable(name: String, currentRow: Int): SheetValue? {
                val upper = name.uppercase(Locale.US)
                // Row-local convenience aliases matching Excel/Sheets column names
                if (currentRow in 2..totalsRowNumber) {
                    val aliasCol = when (upper) {
                        "QTY", "QUANTITY" -> BuiltInSheetColumn.QTY
                        "COST", "COST_BASIS" -> BuiltInSheetColumn.COST
                        "MEDIAN", "MARKET" -> BuiltInSheetColumn.MEDIAN
                        "ASK", "PRICE", "LISTED" -> BuiltInSheetColumn.ASK
                        "TOTAL_COST" -> BuiltInSheetColumn.TOTAL_COST
                        "FEES", "EST_FEES" -> BuiltInSheetColumn.EST_FEES
                        "PROFIT", "NET_PROFIT" -> BuiltInSheetColumn.NET_PROFIT
                        "YEAR" -> BuiltInSheetColumn.YEAR
                        else -> null
                    }
                    if (aliasCol != null) {
                        return SpreadsheetFormulaEngine.evaluateCell(CellCoord(currentRow, aliasCol.ordinal), grid, memo)
                    }
                }
                val varRaw = variables.entries.firstOrNull { it.key.equals(upper, ignoreCase = true) }?.value
                    ?: return null
                if (!resolvingVars.add(upper)) return SheetValue.ErrorVal("#CIRC!")
                return try {
                    SpreadsheetFormulaEngine.evaluateExpression(varRaw, grid, CellCoord(currentRow, 0), memo)
                } finally {
                    resolvingVars.remove(upper)
                }
            }

            override fun maxRow(): Int = totalsRowNumber
            override fun maxCol(): Int = (columns.size - 1).coerceAtLeast(0)
        }

        val evalRows = cards.mapIndexed { idx, card ->
            val rowNum = idx + 2
            val cells = columns.map { col ->
                val coord = CellCoord(rowNum, col.index)
                val (raw, isOverride) = rawCellString(card, col, rowNum)
                val value = SpreadsheetFormulaEngine.evaluateCell(coord, grid, memo)
                EvaluatedCell(
                    coord = coord,
                    raw = raw,
                    value = value,
                    isFormula = raw.trim().startsWith("="),
                    isCustomOverride = isOverride,
                )
            }
            EvaluatedRow(card = card, rowNumber = rowNum, cells = cells)
        }

        val totalCells = columns.map { col ->
            val coord = CellCoord(totalsRowNumber, col.index)
            val raw = totalFormulaFor(col, lastDataRow)
            val value = SpreadsheetFormulaEngine.evaluateCell(coord, grid, memo)
            EvaluatedCell(
                coord = coord,
                raw = raw,
                value = value,
                isFormula = raw.startsWith("="),
                isCustomOverride = false,
            )
        }

        return EvaluatedWorkbook(
            columns = columns,
            rows = evalRows,
            totalsRowNumber = totalsRowNumber,
            totals = totalCells,
            variables = variables,
        )
    }

    /**
     * Translates CardSync row-local convenience variable aliases (QTY, COST, MEDIAN, ASK, FEES)
     * into explicit A1 cell refs so exported Excel (.xlsx) & Google Sheets workbooks compute natively.
     */
    fun toPortableExcelFormula(rawFormula: String, rowNumber: Int): String {
        val body = rawFormula.trim().removePrefix("=")
        val replacements = listOf(
            "QUANTITY" to "L$rowNumber",
            "QTY" to "L$rowNumber",
            "COST_BASIS" to "M$rowNumber",
            "COST" to "M$rowNumber",
            "MEDIAN" to "N$rowNumber",
            "MARKET" to "N$rowNumber",
            "PRICE" to "O$rowNumber",
            "LISTED" to "O$rowNumber",
            "ASK" to "O$rowNumber",
            "EST_FEES" to "Q$rowNumber",
            "FEES" to "Q$rowNumber",
            "NET_PROFIT" to "R$rowNumber",
            "PROFIT" to "R$rowNumber",
        )
        // Only replace outside quoted string literals
        val out = StringBuilder(body.length + 16)
        var i = 0
        while (i < body.length) {
            if (body[i] == '"') {
                out.append(body[i++])
                while (i < body.length) {
                    out.append(body[i])
                    if (body[i++] == '"') break
                }
            } else if (body[i].isLetter() || body[i] == '_') {
                val start = i
                while (i < body.length && (body[i].isLetterOrDigit() || body[i] == '_')) i++
                val token = body.substring(start, i)
                val isCall = i < body.length && body[i] == '('
                val mapped = if (!isCall) replacements.firstOrNull { it.first.equals(token, ignoreCase = true) }?.second else null
                out.append(mapped ?: token)
            } else {
                out.append(body[i++])
            }
        }
        return out.toString()
    }

    private fun centsToPlain(cents: Long): String {
        if (cents == 0L) return "0.00"
        return BigDecimal.valueOf(cents).movePointLeft(2).toPlainString()
    }
}
