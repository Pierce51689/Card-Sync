package com.example.spreadsheet

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToLong

private const val MAX_TEXT_OUTPUT = 1000
private const val MILLIS_PER_DAY = 86_400_000L

internal fun dispatchExtraFunction(
    name: String,
    args: List<ArgExpr>,
    state: FormulaEvalState,
): SheetValue? = when (name) {
    // --- Card-Pricing & Standard Financial ---
    "ROI" -> {
        // ROI(netProceedsOrProfit, cost) -> if 2 args assume (value - cost) / cost
        val a = args.getOrNull(0)?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state).toBigDecimalOrNull() }
            ?: return SheetValue.ErrorVal("#VALUE!")
        val b = args.getOrNull(1)?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state).toBigDecimalOrNull() }
            ?: return SheetValue.ErrorVal("#VALUE!")
        if (b.compareTo(BigDecimal.ZERO) == 0) SheetValue.ErrorVal("#DIV/0!")
        else SheetValue.ofBigDecimal(a.subtract(b, SHEET_MATH_CONTEXT).divide(b, SHEET_MATH_CONTEXT), percentHint = true)
    }
    "MARGIN" -> {
        val rev = args.getOrNull(0)?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state).toBigDecimalOrNull() }
            ?: return SheetValue.ErrorVal("#VALUE!")
        val cost = args.getOrNull(1)?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state).toBigDecimalOrNull() }
            ?: return SheetValue.ErrorVal("#VALUE!")
        if (rev.compareTo(BigDecimal.ZERO) == 0) SheetValue.ErrorVal("#DIV/0!")
        else SheetValue.ofBigDecimal(rev.subtract(cost, SHEET_MATH_CONTEXT).divide(rev, SHEET_MATH_CONTEXT), percentHint = true)
    }
    "MARKUP" -> {
        val cost = args.getOrNull(0)?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state).toBigDecimalOrNull() }
            ?: return SheetValue.ErrorVal("#VALUE!")
        val pct = args.getOrNull(1)?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state).toBigDecimalOrNull() }
            ?: return SheetValue.ErrorVal("#VALUE!")
        SheetValue.ofBigDecimal(cost.multiply(BigDecimal.ONE.add(pct, SHEET_MATH_CONTEXT), SHEET_MATH_CONTEXT))
    }
    "PROFIT", "NETPROFIT" -> {
        val ask = argDouble(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val cost = argDouble(args, 1, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val fees = argDouble(args, 2, state) ?: 0.0
        val qty = argDouble(args, 3, state) ?: 1.0
        SheetValue.ofDouble((ask - cost - fees) * qty)
    }
    "BREAKEVEN" -> {
        val cost = argDouble(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val feeRate = argDouble(args, 1, state) ?: 0.1325
        val fixed = argDouble(args, 2, state) ?: 0.30
        if (feeRate >= 1.0) SheetValue.ErrorVal("#DIV/0!")
        else SheetValue.ofDouble((cost + fixed) / (1.0 - feeRate))
    }
    "EBAYFEE" -> unaryDouble(args, state) { if (it <= 0.0) SheetValue.NumberVal(BigDecimal.ZERO) else SheetValue.ofDouble(round2(it * 0.1325 + 0.30)) }
    "TCGFEE" -> unaryDouble(args, state) { if (it <= 0.0) SheetValue.NumberVal(BigDecimal.ZERO) else SheetValue.ofDouble(round2(it * 0.1025 + 0.30)) }
    "MERCARIFEE" -> unaryDouble(args, state) { if (it <= 0.0) SheetValue.NumberVal(BigDecimal.ZERO) else SheetValue.ofDouble(round2(it * 0.10)) }
    "PMT" -> evalPmt(args, state)
    "FV" -> evalFv(args, state)
    "PV" -> evalPv(args, state)
    "NPV" -> evalNpv(args, state)
    "IRR" -> evalIrr(args, state)
    "NPER" -> evalNper(args, state)
    "RATE" -> evalRate(args, state)
    "SLN" -> {
        val c = argDouble(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val s = argDouble(args, 1, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val l = argDouble(args, 2, state) ?: return SheetValue.ErrorVal("#VALUE!")
        if (l == 0.0) SheetValue.ErrorVal("#DIV/0!") else SheetValue.ofDouble((c - s) / l)
    }
    "EFFECT" -> binaryDouble(args, state) { nom, npery ->
        if (npery < 1.0 || nom <= 0.0) SheetValue.ErrorVal("#NUM!")
        else SheetValue.ofDouble((1.0 + nom / npery).pow(npery) - 1.0)
    }
    "NOMINAL" -> binaryDouble(args, state) { eff, npery ->
        if (npery < 1.0 || eff <= 0.0) SheetValue.ErrorVal("#NUM!")
        else SheetValue.ofDouble(npery * ((1.0 + eff).pow(1.0 / npery) - 1.0))
    }

    // --- Logical ---
    "TRUE" -> SheetValue.BoolVal(true)
    "FALSE" -> SheetValue.BoolVal(false)
    "NOT" -> {
        val v = args.singleOrNull()?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state) }
            ?: return SheetValue.ErrorVal("#VALUE!")
        if (v is SheetValue.ErrorVal) v
        else SheetValue.BoolVal(!(v.asBooleanOrNull() ?: return SheetValue.ErrorVal("#VALUE!")))
    }
    "XOR" -> {
        var acc = false
        for (arg in args) {
            for (v in SpreadsheetFormulaEngine.expandArgValues(arg, state)) {
                if (v is SheetValue.ErrorVal) return v
                if (v.asBooleanOrNull() == true) acc = !acc
            }
        }
        SheetValue.BoolVal(acc)
    }
    "ISBLANK" -> SheetValue.BoolVal(args.singleOrNull()?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state) is SheetValue.Empty } == true)
    "ISNUMBER" -> SheetValue.BoolVal(args.singleOrNull()?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state) is SheetValue.NumberVal } == true)
    "ISTEXT" -> SheetValue.BoolVal(args.singleOrNull()?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state) is SheetValue.TextVal } == true)
    "ISERROR" -> SheetValue.BoolVal(args.singleOrNull()?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state) is SheetValue.ErrorVal } == true)
    "ISNA" -> {
        val v = args.singleOrNull()?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state) }
        SheetValue.BoolVal(v is SheetValue.ErrorVal && v.code == "#N/A")
    }
    "ISLOGICAL" -> SheetValue.BoolVal(args.singleOrNull()?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state) is SheetValue.BoolVal } == true)
    "ISEVEN" -> unaryDouble(args, state) { SheetValue.BoolVal(it.toLong() % 2L == 0L) }
    "ISODD" -> unaryDouble(args, state) { SheetValue.BoolVal(it.toLong() % 2L != 0L) }
    "N" -> unaryDouble(args, state) { SheetValue.ofDouble(it) }
    "T" -> {
        val v = args.singleOrNull()?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state) }
        SheetValue.TextVal((v as? SheetValue.TextVal)?.value.orEmpty())
    }

    // --- Text & Regex ---
    "CONCAT", "CONCATENATE" -> {
        val sb = StringBuilder()
        for (arg in args) {
            for (v in SpreadsheetFormulaEngine.expandArgValues(arg, state)) {
                if (v is SheetValue.ErrorVal) return v
                sb.append(v.asString())
                if (sb.length >= MAX_TEXT_OUTPUT) return SheetValue.TextVal(sb.substring(0, MAX_TEXT_OUTPUT))
            }
        }
        SheetValue.TextVal(sb.toString())
    }
    "TEXTJOIN" -> {
        if (args.size < 3) return SheetValue.ErrorVal("#VALUE!")
        val delim = SpreadsheetFormulaEngine.evalArgScalar(args[0], state).asString()
        val ignoreEmpty = SpreadsheetFormulaEngine.evalArgScalar(args[1], state).asBooleanOrNull() ?: true
        val parts = ArrayList<String>()
        for (arg in args.drop(2)) {
            for (v in SpreadsheetFormulaEngine.expandArgValues(arg, state)) {
                if (v is SheetValue.ErrorVal) return v
                val s = v.asString()
                if (!ignoreEmpty || s.isNotEmpty()) parts.add(s)
            }
        }
        SheetValue.TextVal(parts.joinToString(delim).take(MAX_TEXT_OUTPUT))
    }
    "LEFT" -> {
        val s = argStr(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val n = (argDouble(args, 1, state)?.toInt() ?: 1).coerceAtLeast(0)
        SheetValue.TextVal(s.take(n))
    }
    "RIGHT" -> {
        val s = argStr(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val n = (argDouble(args, 1, state)?.toInt() ?: 1).coerceAtLeast(0)
        SheetValue.TextVal(s.takeLast(n))
    }
    "MID" -> {
        val s = argStr(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val startRaw = argDouble(args, 1, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val lenRaw = argDouble(args, 2, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val start = startRaw.toLong() - 1L
        val len = lenRaw.toLong()
        if (start < 0L || len < 0L) SheetValue.ErrorVal("#VALUE!")
        else if (start >= s.length.toLong()) SheetValue.TextVal("")
        else {
            val end = minOf(start + len, s.length.toLong()).toInt()
            SheetValue.TextVal(s.substring(start.toInt(), end))
        }
    }
    "LEN" -> SheetValue.ofBigDecimal(BigDecimal((argStr(args, 0, state) ?: "").length))
    "UPPER" -> SheetValue.TextVal((argStr(args, 0, state) ?: "").uppercase(Locale.US))
    "LOWER" -> SheetValue.TextVal((argStr(args, 0, state) ?: "").lowercase(Locale.US))
    "PROPER" -> SheetValue.TextVal(
        (argStr(args, 0, state) ?: "").lowercase(Locale.US)
            .split(Regex("\\s+"))
            .joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.US) } }
    )
    "TRIM" -> SheetValue.TextVal((argStr(args, 0, state) ?: "").trim().replace(Regex("\\s+"), " "))
    "CLEAN" -> SheetValue.TextVal((argStr(args, 0, state) ?: "").filter { it.code >= 32 })
    "SUBSTITUTE" -> {
        val text = argStr(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val old = argStr(args, 1, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val rep = argStr(args, 2, state) ?: return SheetValue.ErrorVal("#VALUE!")
        if (old.isEmpty()) SheetValue.TextVal(text)
        else SheetValue.TextVal(text.replace(old, rep).take(MAX_TEXT_OUTPUT))
    }
    "REPLACE" -> {
        val text = argStr(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val startRaw = argDouble(args, 1, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val countRaw = argDouble(args, 2, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val start = startRaw.toLong() - 1L
        val count = countRaw.toLong()
        val rep = argStr(args, 3, state) ?: return SheetValue.ErrorVal("#VALUE!")
        if (start < 0L || count < 0L) SheetValue.ErrorVal("#VALUE!")
        else {
            val s = start.coerceAtMost(text.length.toLong()).toInt()
            val e = (s.toLong() + count).coerceAtMost(text.length.toLong()).toInt()
            SheetValue.TextVal((text.substring(0, s) + rep + text.substring(e)).take(MAX_TEXT_OUTPUT))
        }
    }
    "FIND", "SEARCH" -> {
        val needle = argStr(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val hay = argStr(args, 1, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val start = (argDouble(args, 2, state)?.toInt() ?: 1) - 1
        if (start < 0 || start > hay.length) SheetValue.ErrorVal("#VALUE!")
        else {
            val idx = hay.indexOf(needle, startIndex = start, ignoreCase = name == "SEARCH")
            if (idx < 0) SheetValue.ErrorVal("#VALUE!") else SheetValue.ofBigDecimal(BigDecimal(idx + 1))
        }
    }
    "VALUE" -> {
        val s = argStr(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val bd = parseNumericText(s) ?: return SheetValue.ErrorVal("#VALUE!")
        SheetValue.ofBigDecimal(bd)
    }
    "TEXT" -> {
        val v = args.getOrNull(0)?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state) }
            ?: return SheetValue.ErrorVal("#VALUE!")
        val fmt = (argStr(args, 1, state) ?: "").trim()
        val bd = v.toBigDecimalOrNull() ?: return SheetValue.TextVal(v.asString())
        val formatted = when {
            fmt.contains('$') -> formatNumber(bd, com.example.model.SheetColumnFormat.CURRENCY)
            fmt.contains('%') -> formatNumber(bd, com.example.model.SheetColumnFormat.PERCENT)
            else -> formatNumber(bd, com.example.model.SheetColumnFormat.NUMBER)
        }
        SheetValue.TextVal(formatted)
    }
    "REPT" -> {
        val s = argStr(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val n = argDouble(args, 1, state)?.toInt() ?: return SheetValue.ErrorVal("#VALUE!")
        if (n < 0) SheetValue.ErrorVal("#VALUE!")
        else if (s.isEmpty() || n == 0) SheetValue.TextVal("")
        else SheetValue.TextVal(s.repeat(minOf(n, MAX_TEXT_OUTPUT / s.length + 1)).take(MAX_TEXT_OUTPUT))
    }
    "EXACT" -> SheetValue.BoolVal((argStr(args, 0, state) ?: "") == (argStr(args, 1, state) ?: ""))
    "SPLIT" -> {
        val s = argStr(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val d = argStr(args, 1, state) ?: ","
        SheetValue.TextVal(if (d.isEmpty()) s else s.split(d).firstOrNull().orEmpty())
    }
    "REGEXMATCH" -> safeRegex(argStr(args, 1, state)) { rx ->
        SheetValue.BoolVal(rx.containsMatchIn(argStr(args, 0, state) ?: ""))
    }
    "REGEXEXTRACT" -> safeRegex(argStr(args, 1, state)) { rx ->
        val m = rx.find(argStr(args, 0, state) ?: "")
        if (m == null) SheetValue.ErrorVal("#N/A")
        else SheetValue.TextVal(if (m.groupValues.size > 1) m.groupValues[1] else m.value)
    }
    "REGEXREPLACE" -> safeRegex(argStr(args, 1, state)) { rx ->
        val src = argStr(args, 0, state) ?: ""
        val rep = argStr(args, 2, state) ?: ""
        SheetValue.TextVal(rx.replace(src, rep).take(MAX_TEXT_OUTPUT))
    }
    "HYPERLINK" -> {
        val url = argStr(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
        val label = argStr(args, 1, state)?.takeIf { it.isNotBlank() } ?: url
        SheetValue.TextVal(label)
    }
    "IMAGE" -> {
        val url = argStr(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
        SheetValue.TextVal(url)
    }
    "SPARKLINE" -> {
        val bars = "▁▂▃▄▅▆▇█"
        collectNumbers(listOfNotNull(args.firstOrNull()), state, false).foldResult { nums ->
            if (nums.isEmpty()) SheetValue.TextVal("")
            else {
                val ds = nums.take(24).map { it.toDouble() }.filter { it.isFinite() }
                if (ds.isEmpty()) SheetValue.TextVal("")
                else {
                    val lo = ds.min()
                    val span = (ds.max() - lo).takeIf { it > 0.0 } ?: 1.0
                    SheetValue.TextVal(ds.joinToString("") { v ->
                        bars[((v - lo) / span * (bars.length - 1)).toInt().coerceIn(0, bars.lastIndex)].toString()
                    })
                }
            }
        }
    }

    // --- Lookup & Reference ---
    "VLOOKUP" -> evalVLookup(args, state)
    "HLOOKUP" -> evalHLookup(args, state)
    "XLOOKUP" -> evalXLookup(args, state)
    "INDEX" -> evalIndex(args, state)
    "MATCH" -> evalMatch(args, state)
    "CHOOSE" -> {
        val idx = argDouble(args, 0, state)?.toInt() ?: return SheetValue.ErrorVal("#VALUE!")
        if (idx < 1 || idx >= args.size) SheetValue.ErrorVal("#VALUE!")
        else SpreadsheetFormulaEngine.evalArgScalar(args[idx], state)
    }
    "ROW" -> SheetValue.ofBigDecimal(BigDecimal(
        when (val a = args.firstOrNull()) {
            null -> state.currentCoord.row
            is ArgExpr.CellArg -> a.coord.row
            is ArgExpr.RangeArg -> a.range.top
            else -> return SheetValue.ErrorVal("#VALUE!")
        }
    ))
    "COLUMN" -> SheetValue.ofBigDecimal(BigDecimal(
        when (val a = args.firstOrNull()) {
            null -> state.currentCoord.col + 1
            is ArgExpr.CellArg -> a.coord.col + 1
            is ArgExpr.RangeArg -> a.range.left + 1
            else -> return SheetValue.ErrorVal("#VALUE!")
        }
    ))
    "ROWS" -> SheetValue.ofBigDecimal(BigDecimal((args.firstOrNull() as? ArgExpr.RangeArg)?.range?.rowCount ?: 1))
    "COLUMNS" -> SheetValue.ofBigDecimal(BigDecimal((args.firstOrNull() as? ArgExpr.RangeArg)?.range?.colCount ?: 1))
    "UNIQUE" -> {
        val first = args.firstOrNull()?.let { SpreadsheetFormulaEngine.expandArgValues(it, state) }.orEmpty()
            .distinctBy { it.asString().lowercase(Locale.US) }
        first.firstOrNull() ?: SheetValue.Empty
    }
    "SORT" -> {
        val asc = args.getOrNull(2)?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state).asBooleanOrNull() } ?: true
        val vals = args.firstOrNull()?.let { SpreadsheetFormulaEngine.expandArgValues(it, state) }.orEmpty()
        val sorted = vals.sortedWith { a, b -> if (asc) compareSheetValues(a, b) else compareSheetValues(b, a) }
        sorted.firstOrNull() ?: SheetValue.Empty
    }
    "FILTER" -> {
        if (args.size < 2) return SheetValue.ErrorVal("#VALUE!")
        val vals = SpreadsheetFormulaEngine.expandArgValues(args[0], state)
        val conds = SpreadsheetFormulaEngine.expandArgValues(args[1], state)
        val found = vals.indices.firstOrNull { i -> conds.getOrNull(i)?.asBooleanOrNull() == true }
        if (found != null) vals[found]
        else args.getOrNull(2)?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state) } ?: SheetValue.ErrorVal("#N/A")
    }

    // --- Date & Time (Excel serial epoch 1899-12-30, API-24 Calendar safe) ---
    "TODAY" -> SheetValue.ofBigDecimal(BigDecimal(calendarToExcelSerial(GregorianCalendar())))
    "NOW" -> SheetValue.ofDouble(calendarToExcelSerial(GregorianCalendar()).toDouble())
    "DATE" -> {
        val y = argDouble(args, 0, state)?.toInt() ?: return SheetValue.ErrorVal("#VALUE!")
        val m = argDouble(args, 1, state)?.toInt() ?: return SheetValue.ErrorVal("#VALUE!")
        val d = argDouble(args, 2, state)?.toInt() ?: return SheetValue.ErrorVal("#VALUE!")
        val cal = GregorianCalendar(y, m - 1, d)
        SheetValue.ofBigDecimal(BigDecimal(calendarToExcelSerial(cal)))
    }
    "YEAR" -> dateField(args, state, Calendar.YEAR)
    "MONTH" -> unaryDouble(args, state) { SheetValue.ofBigDecimal(BigDecimal(excelSerialToCalendar(it.toInt()).get(Calendar.MONTH) + 1)) }
    "DAY" -> dateField(args, state, Calendar.DAY_OF_MONTH)
    "WEEKDAY" -> dateField(args, state, Calendar.DAY_OF_WEEK)
    "DAYS" -> binaryDouble(args, state) { end, start ->
        val diff = end - start
        if (!diff.isFinite()) SheetValue.ErrorVal("#NUM!")
        else SheetValue.ofBigDecimal(BigDecimal(diff.roundToLong()))
    }
    "EDATE" -> binaryDouble(args, state) { serial, months ->
        val cal = excelSerialToCalendar(serial.toInt())
        cal.add(Calendar.MONTH, months.toInt())
        SheetValue.ofBigDecimal(BigDecimal(calendarToExcelSerial(cal)))
    }
    "EOMONTH" -> binaryDouble(args, state) { serial, months ->
        val cal = excelSerialToCalendar(serial.toInt())
        cal.add(Calendar.MONTH, months.toInt())
        cal.set(Calendar.DAY_OF_MONTH, cal.getActualMaximum(Calendar.DAY_OF_MONTH))
        SheetValue.ofBigDecimal(BigDecimal(calendarToExcelSerial(cal)))
    }
    "DATEDIF" -> {
        val s = argDouble(args, 0, state)?.toInt() ?: return SheetValue.ErrorVal("#VALUE!")
        val e = argDouble(args, 1, state)?.toInt() ?: return SheetValue.ErrorVal("#VALUE!")
        val unit = (argStr(args, 2, state) ?: "D").uppercase(Locale.US)
        if (e < s) SheetValue.ErrorVal("#NUM!")
        else when (unit) {
            "D" -> SheetValue.ofBigDecimal(BigDecimal(e - s))
            "M" -> {
                val cs = excelSerialToCalendar(s)
                val ce = excelSerialToCalendar(e)
                val months = (ce.get(Calendar.YEAR) - cs.get(Calendar.YEAR)) * 12 + (ce.get(Calendar.MONTH) - cs.get(Calendar.MONTH))
                SheetValue.ofBigDecimal(BigDecimal(months))
            }
            "Y" -> {
                val cs = excelSerialToCalendar(s)
                val ce = excelSerialToCalendar(e)
                SheetValue.ofBigDecimal(BigDecimal(ce.get(Calendar.YEAR) - cs.get(Calendar.YEAR)))
            }
            else -> SheetValue.ErrorVal("#NUM!")
        }
    }
    else -> null
}

private fun round2(v: Double): Double =
    BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).toDouble()

private fun argDouble(args: List<ArgExpr>, idx: Int, state: FormulaEvalState): Double? =
    args.getOrNull(idx)?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state).toDoubleOrNull() }

private fun argStr(args: List<ArgExpr>, idx: Int, state: FormulaEvalState): String? {
    val v = args.getOrNull(idx)?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state) } ?: return null
    return if (v is SheetValue.ErrorVal) null else v.asString()
}

private inline fun safeRegex(pattern: String?, block: (Regex) -> SheetValue): SheetValue {
    if (pattern == null || pattern.length > 160) return SheetValue.ErrorVal("#VALUE!")
    return try { block(Regex(pattern)) } catch (_: Exception) { SheetValue.ErrorVal("#VALUE!") }
}

private fun evalPmt(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    val rate = argDouble(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
    val nper = argDouble(args, 1, state) ?: return SheetValue.ErrorVal("#VALUE!")
    val pv = argDouble(args, 2, state) ?: return SheetValue.ErrorVal("#VALUE!")
    val fv = argDouble(args, 3, state) ?: 0.0
    if (nper == 0.0) return SheetValue.ErrorVal("#DIV/0!")
    if (rate == 0.0) return SheetValue.ofDouble(-(pv + fv) / nper)
    val factor = (1.0 + rate).pow(nper)
    return SheetValue.ofDouble(-(pv * factor + fv) * rate / (factor - 1.0))
}

private fun evalFv(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    val rate = argDouble(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
    val nper = argDouble(args, 1, state) ?: return SheetValue.ErrorVal("#VALUE!")
    val pmt = argDouble(args, 2, state) ?: return SheetValue.ErrorVal("#VALUE!")
    val pv = argDouble(args, 3, state) ?: 0.0
    if (rate == 0.0) return SheetValue.ofDouble(-(pv + pmt * nper))
    val factor = (1.0 + rate).pow(nper)
    return SheetValue.ofDouble(-(pv * factor + pmt * (factor - 1.0) / rate))
}

private fun evalPv(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    val rate = argDouble(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
    val nper = argDouble(args, 1, state) ?: return SheetValue.ErrorVal("#VALUE!")
    val pmt = argDouble(args, 2, state) ?: return SheetValue.ErrorVal("#VALUE!")
    val fv = argDouble(args, 3, state) ?: 0.0
    if (rate == 0.0) return SheetValue.ofDouble(-(fv + pmt * nper))
    val factor = (1.0 + rate).pow(nper)
    return SheetValue.ofDouble(-(fv + pmt * (factor - 1.0) / rate) / factor)
}

private fun evalNpv(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    val rate = argDouble(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
    return collectNumbers(args.drop(1), state, includeDirectText = true).foldResult { flows ->
        var total = 0.0
        flows.forEachIndexed { idx, bd -> total += bd.toDouble() / (1.0 + rate).pow(idx + 1) }
        SheetValue.ofDouble(total)
    }
}

private fun evalIrr(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    if (args.isEmpty()) return SheetValue.ErrorVal("#VALUE!")
    var guess = argDouble(args, 1, state) ?: 0.1
    return collectNumbers(listOf(args[0]), state, false).foldResult { nums ->
        val cfs = nums.map { it.toDouble() }
        if (cfs.size < 2) return@foldResult SheetValue.ErrorVal("#NUM!")
        repeat(60) {
            if (!guess.isFinite() || guess <= -1.0) return@foldResult SheetValue.ErrorVal("#NUM!")
            var npv = 0.0
            var dNpv = 0.0
            cfs.forEachIndexed { t, cf ->
                val denom = (1.0 + guess).pow(t)
                npv += cf / denom
                if (t > 0) dNpv -= t * cf / (denom * (1.0 + guess))
            }
            if (!dNpv.isFinite() || abs(dNpv) < 1e-12) return@foldResult SheetValue.ErrorVal("#NUM!")
            val next = guess - npv / dNpv
            if (!next.isFinite()) return@foldResult SheetValue.ErrorVal("#NUM!")
            if (abs(next - guess) < 1e-9) return@foldResult SheetValue.ofDouble(next)
            guess = next
        }
        SheetValue.ErrorVal("#NUM!")
    }
}

private fun evalNper(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    val rate = argDouble(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
    val pmt = argDouble(args, 1, state) ?: return SheetValue.ErrorVal("#VALUE!")
    val pv = argDouble(args, 2, state) ?: return SheetValue.ErrorVal("#VALUE!")
    val fv = argDouble(args, 3, state) ?: 0.0
    if (rate == 0.0) return if (pmt == 0.0) SheetValue.ErrorVal("#DIV/0!") else SheetValue.ofDouble(-(pv + fv) / pmt)
    val num = pmt - fv * rate
    val den = pv * rate + pmt
    if (den == 0.0 || num / den <= 0.0) return SheetValue.ErrorVal("#NUM!")
    return SheetValue.ofDouble(ln(num / den) / ln(1.0 + rate))
}

private fun evalRate(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    val nper = argDouble(args, 0, state) ?: return SheetValue.ErrorVal("#VALUE!")
    val pmt = argDouble(args, 1, state) ?: return SheetValue.ErrorVal("#VALUE!")
    val pv = argDouble(args, 2, state) ?: return SheetValue.ErrorVal("#VALUE!")
    val fv = argDouble(args, 3, state) ?: 0.0
    if (nper <= 0.0) return SheetValue.ErrorVal("#NUM!")
    var r = argDouble(args, 5, state) ?: 0.1
    if (!r.isFinite() || abs(r) < 1e-9) r = 0.1
    repeat(60) {
        if (!r.isFinite() || r <= -1.0 || abs(r) < 1e-12) return SheetValue.ErrorVal("#NUM!")
        val f = (1.0 + r).pow(nper)
        val y = pv * f + pmt * (f - 1.0) / r + fv
        val dy = pv * nper * (1.0 + r).pow(nper - 1.0) + pmt * (nper * r * (1.0 + r).pow(nper - 1.0) - (f - 1.0)) / (r * r)
        if (!y.isFinite() || !dy.isFinite() || abs(dy) < 1e-12) return SheetValue.ErrorVal("#NUM!")
        val next = r - y / dy
        if (!next.isFinite()) return SheetValue.ErrorVal("#NUM!")
        if (abs(next - r) < 1e-9) return SheetValue.ofDouble(next)
        r = next
    }
    return SheetValue.ErrorVal("#NUM!")
}

private fun evalVLookup(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    if (args.size !in 3..4) return SheetValue.ErrorVal("#VALUE!")
    val key = SpreadsheetFormulaEngine.evalArgScalar(args[0], state)
    val range = (args[1] as? ArgExpr.RangeArg)?.range ?: return SheetValue.ErrorVal("#REF!")
    val colIdx = (argDouble(args, 2, state)?.toInt() ?: return SheetValue.ErrorVal("#VALUE!")) - 1
    val approx = args.getOrNull(3)?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state).asBooleanOrNull() } ?: true
    val matrix = SpreadsheetFormulaEngine.expandRangeMatrix(range, state)
    if (matrix.isEmpty() || colIdx < 0 || colIdx >= matrix.first().size) return SheetValue.ErrorVal("#REF!")
    var bestRow: List<SheetValue>? = null
    for (row in matrix) {
        val cmp = compareSheetValues(row.first(), key)
        if (cmp == 0) return row[colIdx]
        if (approx && cmp < 0) bestRow = row
    }
    return bestRow?.getOrNull(colIdx) ?: SheetValue.ErrorVal("#N/A")
}

private fun evalHLookup(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    if (args.size !in 3..4) return SheetValue.ErrorVal("#VALUE!")
    val key = SpreadsheetFormulaEngine.evalArgScalar(args[0], state)
    val range = (args[1] as? ArgExpr.RangeArg)?.range ?: return SheetValue.ErrorVal("#REF!")
    val rowIdx = (argDouble(args, 2, state)?.toInt() ?: return SheetValue.ErrorVal("#VALUE!")) - 1
    val approx = args.getOrNull(3)?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state).asBooleanOrNull() } ?: true
    val matrix = SpreadsheetFormulaEngine.expandRangeMatrix(range, state)
    if (rowIdx < 0 || rowIdx >= matrix.size) return SheetValue.ErrorVal("#REF!")
    val header = matrix.first()
    var bestCol = -1
    for (c in header.indices) {
        val cmp = compareSheetValues(header[c], key)
        if (cmp == 0) return matrix[rowIdx][c]
        if (approx && cmp < 0) bestCol = c
    }
    return if (bestCol >= 0) matrix[rowIdx][bestCol] else SheetValue.ErrorVal("#N/A")
}

private fun evalXLookup(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    if (args.size < 3) return SheetValue.ErrorVal("#VALUE!")
    val key = SpreadsheetFormulaEngine.evalArgScalar(args[0], state)
    val lookup = SpreadsheetFormulaEngine.expandArgValues(args[1], state)
    val ret = SpreadsheetFormulaEngine.expandArgValues(args[2], state)
    val idx = lookup.indexOfFirst { compareSheetValues(it, key) == 0 }
    return if (idx in ret.indices) ret[idx]
    else args.getOrNull(3)?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state) } ?: SheetValue.ErrorVal("#N/A")
}

private fun evalIndex(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    if (args.size !in 2..3) return SheetValue.ErrorVal("#VALUE!")
    val range = (args[0] as? ArgExpr.RangeArg)?.range ?: return SheetValue.ErrorVal("#REF!")
    val r = (argDouble(args, 1, state)?.toInt() ?: return SheetValue.ErrorVal("#VALUE!")) - 1
    val c = (argDouble(args, 2, state)?.toInt() ?: 1) - 1
    val matrix = SpreadsheetFormulaEngine.expandRangeMatrix(range, state)
    return matrix.getOrNull(r)?.getOrNull(c) ?: SheetValue.ErrorVal("#REF!")
}

private fun evalMatch(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    if (args.size !in 2..3) return SheetValue.ErrorVal("#VALUE!")
    val key = SpreadsheetFormulaEngine.evalArgScalar(args[0], state)
    val vals = SpreadsheetFormulaEngine.expandArgValues(args[1], state)
    val idx = vals.indexOfFirst { compareSheetValues(it, key) == 0 }
    return if (idx >= 0) SheetValue.ofBigDecimal(BigDecimal(idx + 1)) else SheetValue.ErrorVal("#N/A")
}

private fun calendarToExcelSerial(cal: Calendar): Long {
    val epoch = GregorianCalendar(1899, Calendar.DECEMBER, 30, 0, 0, 0)
    val target = GregorianCalendar(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH))
    return (target.timeInMillis - epoch.timeInMillis + MILLIS_PER_DAY / 2) / MILLIS_PER_DAY
}

private fun excelSerialToCalendar(serial: Int): Calendar =
    GregorianCalendar(1899, Calendar.DECEMBER, 30).apply {
        add(Calendar.DAY_OF_YEAR, serial.coerceIn(-700_000, 3_000_000))
    }

private fun dateField(args: List<ArgExpr>, state: FormulaEvalState, field: Int): SheetValue =
    unaryDouble(args, state) { SheetValue.ofBigDecimal(BigDecimal(excelSerialToCalendar(it.toInt()).get(field))) }
