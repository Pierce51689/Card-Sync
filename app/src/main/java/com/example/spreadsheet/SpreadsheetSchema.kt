package com.example.spreadsheet

import com.example.model.SheetColumnFormat
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * 34-digit precision with full 32-bit signed BigDecimal exponent support (up to ~10^±2,147,483,647)
 * so both exact currency math and astronomical numbers compute without IEEE-754 overflow.
 */
val SHEET_MATH_CONTEXT = MathContext(34, RoundingMode.HALF_UP)

data class CellCoord(
    /** 1-based spreadsheet row (row 1 = header, rows 2..N+1 = cards, row N+2 = totals). */
    val row: Int,
    /** 0-based spreadsheet column (0 = A, 1 = B, ..., 25 = Z, 26 = AA). */
    val col: Int,
) {
    fun toA1(): String = "${colIndexToLetters(col)}$row"
}

data class CellRange(
    val start: CellCoord,
    val end: CellCoord,
) {
    val top: Int get() = minOf(start.row, end.row)
    val bottom: Int get() = maxOf(start.row, end.row)
    val left: Int get() = minOf(start.col, end.col)
    val right: Int get() = maxOf(start.col, end.col)
    val rowCount: Int get() = bottom - top + 1
    val colCount: Int get() = right - left + 1
}

fun colIndexToLetters(colIndex: Int): String {
    if (colIndex < 0) return ""
    var n = colIndex + 1
    val sb = StringBuilder()
    while (n > 0) {
        val rem = (n - 1) % 26
        sb.append(('A'.code + rem).toChar())
        n = (n - 1) / 26
    }
    return sb.reverse().toString()
}

fun lettersToColIndex(raw: String): Int {
    val clean = raw.trim().uppercase(Locale.US)
    if (clean.isEmpty()) return -1
    var result = 0
    for (ch in clean) {
        if (ch !in 'A'..'Z') return -1
        result = result * 26 + (ch.code - 'A'.code + 1)
        if (result > 16_384) return -1 // Excel max column XFD
    }
    return result - 1
}

private val CELL_REF_REGEX = Regex("^\\$?([A-Za-z]{1,3})\\$?([1-9][0-9]{0,6})$")

fun parseCellRef(raw: String): CellCoord? {
    val match = CELL_REF_REGEX.matchEntire(raw.trim()) ?: return null
    val col = lettersToColIndex(match.groupValues[1])
    val row = match.groupValues[2].toIntOrNull() ?: return null
    if (col < 0 || row < 1 || row > 1_048_576) return null
    return CellCoord(row = row, col = col)
}

fun parseRangeRef(raw: String): CellRange? {
    val parts = raw.trim().split(":")
    if (parts.size != 2) return null
    val a = parseCellRef(parts[0]) ?: return null
    val b = parseCellRef(parts[1]) ?: return null
    return CellRange(a, b)
}

sealed interface SheetValue {
    data object Empty : SheetValue
    data class NumberVal(val value: BigDecimal, val percentHint: Boolean = false) : SheetValue
    data class TextVal(val value: String) : SheetValue
    data class BoolVal(val value: Boolean) : SheetValue
    data class ErrorVal(val code: String) : SheetValue

    fun asString(): String = when (this) {
        Empty -> ""
        is NumberVal -> formatNumber(value, SheetColumnFormat.NUMBER)
        is TextVal -> value
        is BoolVal -> if (value) "TRUE" else "FALSE"
        is ErrorVal -> code
    }

    fun toBigDecimalOrNull(): BigDecimal? = when (this) {
        Empty -> BigDecimal.ZERO
        is NumberVal -> value
        is BoolVal -> if (value) BigDecimal.ONE else BigDecimal.ZERO
        is TextVal -> parseNumericText(value)
        is ErrorVal -> null
    }

    fun toStrictBigDecimalOrNull(): BigDecimal? = when (this) {
        is NumberVal -> value
        else -> null
    }

    fun toDoubleOrNull(): Double? = when (this) {
        Empty -> 0.0
        is NumberVal -> {
            val d = value.toDouble()
            if (d.isFinite()) d else null
        }
        is BoolVal -> if (value) 1.0 else 0.0
        is TextVal -> parseNumericText(value)?.toDouble()?.takeIf { it.isFinite() }
        is ErrorVal -> null
    }

    fun asBooleanOrNull(): Boolean? = when (this) {
        Empty -> false
        is BoolVal -> value
        is NumberVal -> value.compareTo(BigDecimal.ZERO) != 0
        is TextVal -> when {
            value.equals("TRUE", ignoreCase = true) -> true
            value.equals("FALSE", ignoreCase = true) -> false
            else -> null
        }
        is ErrorVal -> null
    }

    fun formatForDisplay(format: SheetColumnFormat): String = when (this) {
        Empty -> ""
        is ErrorVal -> code
        is BoolVal -> if (value) "TRUE" else "FALSE"
        is TextVal -> value
        is NumberVal -> {
            val effective = if (percentHint && format == SheetColumnFormat.TEXT) SheetColumnFormat.PERCENT else format
            formatNumber(value, effective)
        }
    }

    companion object {
        fun ofDouble(d: Double): SheetValue {
            if (d.isNaN() || d.isInfinite()) return ErrorVal("#NUM!")
            val bd = if (d == 0.0) BigDecimal.ZERO else BigDecimal.valueOf(d).round(SHEET_MATH_CONTEXT)
            return NumberVal(bd)
        }

        fun ofBigDecimal(bd: BigDecimal, percentHint: Boolean = false): SheetValue {
            val normalized = if (bd.compareTo(BigDecimal.ZERO) == 0) BigDecimal.ZERO else bd
            return NumberVal(normalized, percentHint)
        }
    }
}

fun parseNumericText(raw: String): BigDecimal? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val isPercent = trimmed.endsWith("%")
    val body = (if (isPercent) trimmed.dropLast(1) else trimmed)
        .replace("$", "")
        .replace(",", "")
        .trim()
    if (body.isEmpty()) return null
    return try {
        val bd = BigDecimal(body)
        if (isPercent) bd.divide(BigDecimal(100), SHEET_MATH_CONTEXT) else bd
    } catch (_: NumberFormatException) {
        null
    }
}

fun formatNumber(value: BigDecimal, format: SheetColumnFormat): String {
    if (value.compareTo(BigDecimal.ZERO) == 0) {
        return when (format) {
            SheetColumnFormat.CURRENCY -> "$0.00"
            SheetColumnFormat.PERCENT -> "0.0%"
            else -> "0"
        }
    }
    val absVal = value.abs()
    val sciExp = absVal.precision() - absVal.scale() - 1
    val useSci = sciExp >= 12 || sciExp <= -7

    val symbols = DecimalFormatSymbols(Locale.US)
    if (useSci) {
        val sign = if (value.signum() < 0) "-" else ""
        val scaled = absVal.round(MathContext(7, RoundingMode.HALF_UP))
        val mantissa = scaled.movePointLeft(scaled.precision() - scaled.scale() - 1).stripTrailingZeros()
        val exp = scaled.precision() - scaled.scale() - 1
        val prefix = if (format == SheetColumnFormat.CURRENCY) "$" else ""
        val suffix = if (format == SheetColumnFormat.PERCENT) "%" else ""
        val finalExp = if (format == SheetColumnFormat.PERCENT) exp + 2 else exp
        val expSign = if (finalExp >= 0) "+" else ""
        return "$sign$prefix${mantissa.toPlainString()}E$expSign$finalExp$suffix"
    }

    return when (format) {
        SheetColumnFormat.CURRENCY -> {
            val df = DecimalFormat("$#,##0.00;-$#,##0.00", symbols)
            df.format(value.setScale(2, RoundingMode.HALF_UP))
        }
        SheetColumnFormat.PERCENT -> {
            val pct = value.multiply(BigDecimal(100), SHEET_MATH_CONTEXT)
            val df = DecimalFormat("#,##0.#;-#,##0.#", symbols)
            "${df.format(pct.setScale(2, RoundingMode.HALF_UP))}%"
        }
        else -> {
            val rounded = value.stripTrailingZeros()
            if (rounded.scale() <= 0) {
                val df = DecimalFormat("#,##0", symbols)
                df.format(rounded.toBigInteger())
            } else {
                val clampedScale = rounded.scale().coerceAtMost(8)
                val df = DecimalFormat("#,##0." + "#".repeat(clampedScale), symbols)
                df.format(rounded.setScale(clampedScale, RoundingMode.HALF_UP))
            }
        }
    }
}

enum class BuiltInSheetColumn(
    val key: String,
    val header: String,
    val widthDp: Int,
    val format: SheetColumnFormat,
    val editable: Boolean = true,
    val isComputedDefault: Boolean = false,
) {
    PHOTO("photo", "Photo", 68, SheetColumnFormat.TEXT, editable = false),
    TITLE("title", "Title", 168, SheetColumnFormat.TEXT),
    CHARACTER("character", "Card / Player", 140, SheetColumnFormat.TEXT),
    SET("set", "Set", 128, SheetColumnFormat.TEXT),
    YEAR("year", "Year", 74, SheetColumnFormat.NUMBER),
    NUMBER("number", "Card #", 82, SheetColumnFormat.TEXT),
    CONDITION("condition", "Condition", 118, SheetColumnFormat.TEXT),
    CATEGORY("category", "Category", 88, SheetColumnFormat.TEXT),
    GAME("game", "Game / Sport", 112, SheetColumnFormat.TEXT),
    DESCRIPTION("description", "Description", 230, SheetColumnFormat.TEXT),
    SKU("sku", "SKU", 112, SheetColumnFormat.TEXT),
    QTY("qty", "Qty", 68, SheetColumnFormat.NUMBER),
    COST("cost", "Cost $", 96, SheetColumnFormat.CURRENCY),
    MEDIAN("median", "Median $", 100, SheetColumnFormat.CURRENCY),
    ASK("ask", "Ask $", 98, SheetColumnFormat.CURRENCY),
    TOTAL_COST("total_cost", "Total Cost", 106, SheetColumnFormat.CURRENCY, isComputedDefault = true),
    EST_FEES("est_fees", "Est. Fees", 100, SheetColumnFormat.CURRENCY, isComputedDefault = true),
    NET_PROFIT("net_profit", "Net Profit", 108, SheetColumnFormat.CURRENCY, isComputedDefault = true),
    ROI("roi", "ROI %", 86, SheetColumnFormat.PERCENT, isComputedDefault = true),
    MARGIN("margin", "Margin %", 90, SheetColumnFormat.PERCENT, isComputedDefault = true),
    URL("url", "Linked URL", 180, SheetColumnFormat.URL),
    TAGS("tags", "Tags", 156, SheetColumnFormat.TEXT),
    STATUS("status", "Status", 88, SheetColumnFormat.TEXT),
    ACTION("action", "Cross-List", 114, SheetColumnFormat.TEXT, editable = false);

    val letter: String get() = colIndexToLetters(ordinal)

    companion object {
        fun fromKey(key: String): BuiltInSheetColumn? =
            entries.firstOrNull { it.key.equals(key.trim(), ignoreCase = true) }

        fun fromLetter(letter: String): BuiltInSheetColumn? =
            entries.getOrNull(lettersToColIndex(letter))
    }
}

data class ResolvedColumn(
    val index: Int,
    val key: String,
    val header: String,
    val widthDp: Int,
    val format: SheetColumnFormat,
    val builtIn: BuiltInSheetColumn? = null,
    val isCustom: Boolean = false,
) {
    val letter: String get() = colIndexToLetters(index)
    val editable: Boolean get() = builtIn?.editable ?: true
    val isComputedDefault: Boolean get() = builtIn?.isComputedDefault ?: false
}

data class FormulaTemplate(
    val label: String,
    val description: String,
    val buildFormula: (row: Int, lastDataRow: Int) -> String,
)

val QUICK_FORMULA_TEMPLATES: List<FormulaTemplate> = listOf(
    FormulaTemplate("Sum Column", "Add all rows in Ask price") { _, last -> "=SUM(O2:O$last)" },
    FormulaTemplate("Markup +15%", "Price 15% above Median") { r, _ -> "=ROUND(N$r*TARGET_MARKUP,2)" },
    FormulaTemplate("Total Cost", "Qty × Cost basis") { r, _ -> "=L$r*M$r" },
    FormulaTemplate("eBay Fee", "13.25% + \$0.30 fee") { r, _ -> "=EBAYFEE(O$r)" },
    FormulaTemplate("TCGPlayer Fee", "10.25% + \$0.30 fee") { r, _ -> "=TCGFEE(O$r)" },
    FormulaTemplate("Net Profit", "After fees & shipping") { r, _ -> "=(O$r-M$r-Q$r-SHIPPING)*L$r" },
    FormulaTemplate("ROI %", "Return on cost basis") { r, _ -> "=ROI(O$r-Q$r,M$r)" },
    FormulaTemplate("Margin %", "Profit share of ask") { r, _ -> "=MARGIN(O$r-Q$r,M$r)" },
    FormulaTemplate("Breakeven Ask", "Min price to break even") { r, _ -> "=BREAKEVEN(M$r+SHIPPING,FEE_RATE,PAYMENT_FIXED)" },
    FormulaTemplate("Average Ask", "Mean ask across sheet") { _, last -> "=AVERAGE(O2:O$last)" },
    FormulaTemplate("Median Ask", "Median ask across sheet") { _, last -> "=MEDIAN(O2:O$last)" },
    FormulaTemplate("If Profitable", "Label row Gain / Loss") { r, _ -> "=IF(R$r>=0,\"Profit\",\"Loss\")" },
    FormulaTemplate("Auto Description", "Build TCG listing text") { r, _ -> "=TEXTJOIN(\" \",TRUE,C$r,E$r,D$r,F$r,\"-\",G$r,\"Condition\")" },
    FormulaTemplate("Big Power", "Astronomical exact exponent") { _, _ -> "=POWER(10,100)*42" },
    FormulaTemplate("Factorial 100", "Exact 100! scale") { _, _ -> "=FACT(100)" },
)

private val IMAGE_FORMULA_REGEX = Regex("^=\\s*IMAGE\\s*\\(\\s*\"(https?://[^\"]+)\"", RegexOption.IGNORE_CASE)
private val HYPERLINK_FORMULA_REGEX = Regex(
    "^=\\s*HYPERLINK\\s*\\(\\s*\"(https?://[^\"]+)\"(?:\\s*,\\s*\"([^\"]*)\")?\\s*\\)$",
    RegexOption.IGNORE_CASE,
)

fun extractImageFormulaUrl(rawFormula: String): String? =
    IMAGE_FORMULA_REGEX.find(rawFormula.trim())?.groupValues?.getOrNull(1)

fun extractHyperlinkInfo(raw: String, evaluated: SheetValue): Pair<String, String>? {
    val trimmed = raw.trim()
    val match = HYPERLINK_FORMULA_REGEX.matchEntire(trimmed)
    if (match != null) {
        val url = match.groupValues[1]
        val label = match.groupValues.getOrNull(2).orEmpty().ifBlank { url }
        return url to label
    }
    val text = evaluated.asString().trim()
    if (text.startsWith("https://", ignoreCase = true) || text.startsWith("http://", ignoreCase = true)) {
        return text to text
    }
    return null
}
