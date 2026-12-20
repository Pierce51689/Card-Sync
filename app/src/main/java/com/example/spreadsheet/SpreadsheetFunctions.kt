package com.example.spreadsheet

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh
import kotlin.random.Random

internal fun dispatchMathAndStatFunction(
    name: String,
    args: List<ArgExpr>,
    state: FormulaEvalState,
): SheetValue? = when (name) {
    // --- Aggregation & Math ---
    "SUM" -> collectNumbers(args, state, includeDirectText = true).foldResult { nums ->
        SheetValue.ofBigDecimal(nums.fold(BigDecimal.ZERO) { acc, v -> acc.add(v, SHEET_MATH_CONTEXT) })
    }
    "PRODUCT" -> collectNumbers(args, state, includeDirectText = true).foldResult { nums ->
        if (nums.isEmpty()) SheetValue.NumberVal(BigDecimal.ZERO)
        else SheetValue.ofBigDecimal(nums.fold(BigDecimal.ONE) { acc, v -> acc.multiply(v, SHEET_MATH_CONTEXT) })
    }
    "SUMSQ" -> collectNumbers(args, state, includeDirectText = true).foldResult { nums ->
        SheetValue.ofBigDecimal(
            nums.fold(BigDecimal.ZERO) { acc, v -> acc.add(v.multiply(v, SHEET_MATH_CONTEXT), SHEET_MATH_CONTEXT) }
        )
    }
    "SUMPRODUCT" -> evalSumProduct(args, state)
    "SUMIF" -> evalSumOrAvgOrCountIf(args, state, mode = IfAggMode.SUM)
    "AVERAGEIF" -> evalSumOrAvgOrCountIf(args, state, mode = IfAggMode.AVG)
    "COUNTIF" -> evalSumOrAvgOrCountIf(args, state, mode = IfAggMode.COUNT)
    "SUMIFS" -> evalAggIfs(args, state, mode = IfsMode.SUM)
    "MINIFS" -> evalAggIfs(args, state, mode = IfsMode.MIN)
    "MAXIFS" -> evalAggIfs(args, state, mode = IfsMode.MAX)

    "ABS" -> unaryBig(args, state) { SheetValue.ofBigDecimal(it.abs()) }
    "SIGN" -> unaryBig(args, state) { SheetValue.ofBigDecimal(BigDecimal(it.signum())) }
    "ROUND" -> binaryBig(args, state, defaultSecond = BigDecimal.ZERO) { v, d ->
        SheetValue.ofBigDecimal(roundBig(v, d.toInt(), RoundingMode.HALF_UP))
    }
    "ROUNDUP" -> binaryBig(args, state, defaultSecond = BigDecimal.ZERO) { v, d ->
        SheetValue.ofBigDecimal(roundBig(v, d.toInt(), RoundingMode.UP))
    }
    "ROUNDDOWN", "TRUNC" -> binaryBig(args, state, defaultSecond = BigDecimal.ZERO) { v, d ->
        SheetValue.ofBigDecimal(roundBig(v, d.toInt(), RoundingMode.DOWN))
    }
    "INT" -> unaryBig(args, state) { SheetValue.ofBigDecimal(it.setScale(0, RoundingMode.FLOOR)) }
    "MROUND" -> binaryBig(args, state) { v, m ->
        if (m.compareTo(BigDecimal.ZERO) == 0) SheetValue.NumberVal(BigDecimal.ZERO)
        else if (v.signum() != 0 && v.signum() != m.signum()) SheetValue.ErrorVal("#NUM!")
        else SheetValue.ofBigDecimal(v.divide(m, SHEET_MATH_CONTEXT).setScale(0, RoundingMode.HALF_UP).multiply(m, SHEET_MATH_CONTEXT))
    }
    "FLOOR", "FLOOR.MATH" -> binaryBig(args, state, defaultSecond = BigDecimal.ONE) { v, s ->
        if (s.compareTo(BigDecimal.ZERO) == 0) SheetValue.ErrorVal("#DIV/0!")
        else SheetValue.ofBigDecimal(v.divide(s, SHEET_MATH_CONTEXT).setScale(0, RoundingMode.FLOOR).multiply(s, SHEET_MATH_CONTEXT))
    }
    "CEILING", "CEILING.MATH" -> binaryBig(args, state, defaultSecond = BigDecimal.ONE) { v, s ->
        if (s.compareTo(BigDecimal.ZERO) == 0) SheetValue.ErrorVal("#DIV/0!")
        else SheetValue.ofBigDecimal(v.divide(s, SHEET_MATH_CONTEXT).setScale(0, RoundingMode.CEILING).multiply(s, SHEET_MATH_CONTEXT))
    }
    "MOD" -> binaryBig(args, state) { v, d ->
        if (d.compareTo(BigDecimal.ZERO) == 0) SheetValue.ErrorVal("#DIV/0!")
        else {
            val q = v.divide(d, SHEET_MATH_CONTEXT).setScale(0, RoundingMode.FLOOR)
            SheetValue.ofBigDecimal(v.subtract(q.multiply(d, SHEET_MATH_CONTEXT), SHEET_MATH_CONTEXT))
        }
    }
    "QUOTIENT" -> binaryBig(args, state) { v, d ->
        if (d.compareTo(BigDecimal.ZERO) == 0) SheetValue.ErrorVal("#DIV/0!")
        else SheetValue.ofBigDecimal(v.divideToIntegralValue(d, SHEET_MATH_CONTEXT))
    }
    "EVEN" -> unaryBig(args, state) { v ->
        val two = java.math.BigInteger.valueOf(2L)
        val up = v.abs().setScale(0, RoundingMode.CEILING).toBigInteger()
        val even = if (up.mod(two) == java.math.BigInteger.ZERO) up else up.add(java.math.BigInteger.ONE)
        val res = BigDecimal(even)
        SheetValue.ofBigDecimal(if (v.signum() < 0) res.negate() else res)
    }
    "ODD" -> unaryBig(args, state) { v ->
        if (v.compareTo(BigDecimal.ZERO) == 0) SheetValue.NumberVal(BigDecimal.ONE)
        else {
            val two = java.math.BigInteger.valueOf(2L)
            val up = v.abs().setScale(0, RoundingMode.CEILING).toBigInteger()
            val odd = if (up.mod(two) != java.math.BigInteger.ZERO) up else up.add(java.math.BigInteger.ONE)
            val res = BigDecimal(odd)
            SheetValue.ofBigDecimal(if (v.signum() < 0) res.negate() else res)
        }
    }
    "POWER", "POW" -> binaryBig(args, state) { a, b -> bigPower(a, b) }
    "SQRT" -> unaryBig(args, state) {
        if (it.signum() < 0) SheetValue.ErrorVal("#NUM!") else SheetValue.ofBigDecimal(bigSqrt(it))
    }
    "CBRT" -> unaryDouble(args, state) { SheetValue.ofDouble(cbrt(it)) }
    "EXP" -> unaryDouble(args, state) { SheetValue.ofDouble(exp(it)) }
    "LN" -> unaryDouble(args, state) { if (it <= 0.0) SheetValue.ErrorVal("#NUM!") else SheetValue.ofDouble(ln(it)) }
    "LOG10" -> unaryDouble(args, state) { if (it <= 0.0) SheetValue.ErrorVal("#NUM!") else SheetValue.ofDouble(log10(it)) }
    "LOG" -> binaryDouble(args, state, defaultSecond = 10.0) { v, base ->
        if (v <= 0.0 || base <= 0.0 || base == 1.0) SheetValue.ErrorVal("#NUM!")
        else SheetValue.ofDouble(ln(v) / ln(base))
    }
    "FACT" -> unaryBig(args, state) { v ->
        val n = v.setScale(0, RoundingMode.FLOOR).toLong()
        if (n < 0L || n > 2000L) SheetValue.ErrorVal("#NUM!")
        else {
            var acc = BigDecimal.ONE
            for (k in 2L..n) acc = acc.multiply(BigDecimal.valueOf(k), SHEET_MATH_CONTEXT)
            SheetValue.ofBigDecimal(acc)
        }
    }
    "COMBIN" -> binaryBig(args, state) { nBd, kBd ->
        val n = nBd.setScale(0, RoundingMode.FLOOR).toLong()
        val k = kBd.setScale(0, RoundingMode.FLOOR).toLong()
        if (n < 0 || k < 0 || k > n || n > 10_000) SheetValue.ErrorVal("#NUM!")
        else {
            val r = minOf(k, n - k)
            var res = BigDecimal.ONE
            for (i in 1L..r) {
                res = res.multiply(BigDecimal.valueOf(n - r + i), SHEET_MATH_CONTEXT)
                    .divide(BigDecimal.valueOf(i), SHEET_MATH_CONTEXT)
            }
            SheetValue.ofBigDecimal(res.setScale(0, RoundingMode.HALF_UP))
        }
    }
    "PERMUT" -> binaryBig(args, state) { nBd, kBd ->
        val n = nBd.setScale(0, RoundingMode.FLOOR).toLong()
        val k = kBd.setScale(0, RoundingMode.FLOOR).toLong()
        if (n < 0 || k < 0 || k > n || n > 2_000) SheetValue.ErrorVal("#NUM!")
        else {
            var res = BigDecimal.ONE
            for (i in 0L until k) res = res.multiply(BigDecimal.valueOf(n - i), SHEET_MATH_CONTEXT)
            SheetValue.ofBigDecimal(res)
        }
    }
    "GCD" -> collectNumbers(args, state, includeDirectText = true).foldResult { nums ->
        if (nums.isEmpty()) SheetValue.ErrorVal("#VALUE!")
        else {
            var g = nums.first().setScale(0, RoundingMode.FLOOR).toBigInteger()
            if (g.signum() < 0) return@foldResult SheetValue.ErrorVal("#NUM!")
            for (n in nums.drop(1)) {
                val bi = n.setScale(0, RoundingMode.FLOOR).toBigInteger()
                if (bi.signum() < 0) return@foldResult SheetValue.ErrorVal("#NUM!")
                g = g.gcd(bi)
            }
            SheetValue.ofBigDecimal(BigDecimal(g))
        }
    }
    "LCM" -> collectNumbers(args, state, includeDirectText = true).foldResult { nums ->
        if (nums.isEmpty()) SheetValue.ErrorVal("#VALUE!")
        else {
            var acc = nums.first().setScale(0, RoundingMode.FLOOR).toBigInteger()
            if (acc.signum() < 0) return@foldResult SheetValue.ErrorVal("#NUM!")
            for (n in nums.drop(1)) {
                val bi = n.setScale(0, RoundingMode.FLOOR).toBigInteger()
                if (bi.signum() < 0) return@foldResult SheetValue.ErrorVal("#NUM!")
                acc = if (acc == java.math.BigInteger.ZERO || bi == java.math.BigInteger.ZERO) {
                    java.math.BigInteger.ZERO
                } else {
                    acc.divide(acc.gcd(bi)).multiply(bi)
                }
            }
            SheetValue.ofBigDecimal(BigDecimal(acc))
        }
    }

    // --- Constants & Trigonometry ---
    "PI" -> SheetValue.ofBigDecimal(BIG_PI)
    "SIN" -> unaryDouble(args, state) { SheetValue.ofDouble(sin(it)) }
    "COS" -> unaryDouble(args, state) { SheetValue.ofDouble(cos(it)) }
    "TAN" -> unaryDouble(args, state) { SheetValue.ofDouble(tan(it)) }
    "ASIN" -> unaryDouble(args, state) { if (it !in -1.0..1.0) SheetValue.ErrorVal("#NUM!") else SheetValue.ofDouble(asin(it)) }
    "ACOS" -> unaryDouble(args, state) { if (it !in -1.0..1.0) SheetValue.ErrorVal("#NUM!") else SheetValue.ofDouble(acos(it)) }
    "ATAN" -> unaryDouble(args, state) { SheetValue.ofDouble(atan(it)) }
    "ATAN2" -> binaryDouble(args, state) { x, y -> SheetValue.ofDouble(atan2(y, x)) }
    "SINH" -> unaryDouble(args, state) { SheetValue.ofDouble(sinh(it)) }
    "COSH" -> unaryDouble(args, state) { SheetValue.ofDouble(cosh(it)) }
    "TANH" -> unaryDouble(args, state) { SheetValue.ofDouble(tanh(it)) }
    "DEGREES" -> unaryDouble(args, state) { SheetValue.ofDouble(it * 180.0 / PI) }
    "RADIANS" -> unaryDouble(args, state) { SheetValue.ofDouble(it * PI / 180.0) }
    "HYPOT" -> binaryDouble(args, state) { a, b -> SheetValue.ofDouble(hypot(a, b)) }
    "RAND" -> SheetValue.ofDouble(Random.nextDouble())
    "RANDBETWEEN" -> binaryDouble(args, state) { lo, hi ->
        val a = lo.toLong()
        val b = hi.toLong()
        if (a > b || b == Long.MAX_VALUE) SheetValue.ErrorVal("#NUM!")
        else SheetValue.ofBigDecimal(BigDecimal(Random.nextLong(a, b + 1L)))
    }

    // --- Statistical ---
    "AVERAGE", "AVG" -> collectNumbers(args, state, includeDirectText = true).foldResult { nums ->
        if (nums.isEmpty()) SheetValue.ErrorVal("#DIV/0!")
        else {
            val sum = nums.fold(BigDecimal.ZERO) { acc, v -> acc.add(v, SHEET_MATH_CONTEXT) }
            SheetValue.ofBigDecimal(sum.divide(BigDecimal(nums.size), SHEET_MATH_CONTEXT))
        }
    }
    "MEDIAN" -> collectNumbers(args, state, includeDirectText = true).foldResult { nums ->
        if (nums.isEmpty()) SheetValue.ErrorVal("#NUM!")
        else {
            val sorted = nums.sorted()
            val mid = sorted.size / 2
            val res = if (sorted.size % 2 == 1) sorted[mid]
            else sorted[mid - 1].add(sorted[mid], SHEET_MATH_CONTEXT).divide(BigDecimal(2), SHEET_MATH_CONTEXT)
            SheetValue.ofBigDecimal(res)
        }
    }
    "MODE", "MODE.SNGL" -> collectNumbers(args, state, includeDirectText = true).foldResult { nums ->
        val counts = nums.groupingBy { it.stripTrailingZeros() }.eachCount()
        val best = counts.maxByOrNull { it.value }
        if (best == null || best.value < 2) SheetValue.ErrorVal("#N/A") else SheetValue.ofBigDecimal(best.key)
    }
    "MIN" -> collectNumbers(args, state, includeDirectText = true).foldResult { nums ->
        SheetValue.ofBigDecimal(nums.minOrNull() ?: BigDecimal.ZERO)
    }
    "MAX" -> collectNumbers(args, state, includeDirectText = true).foldResult { nums ->
        SheetValue.ofBigDecimal(nums.maxOrNull() ?: BigDecimal.ZERO)
    }
    "COUNT" -> {
        var count = 0
        for (arg in args) {
            for (v in SpreadsheetFormulaEngine.expandArgValues(arg, state)) {
                if (v is SheetValue.NumberVal) count++
            }
        }
        SheetValue.ofBigDecimal(BigDecimal(count))
    }
    "COUNTA" -> {
        var count = 0
        for (arg in args) {
            for (v in SpreadsheetFormulaEngine.expandArgValues(arg, state)) {
                if (v !is SheetValue.Empty && !(v is SheetValue.TextVal && v.value.isEmpty())) count++
            }
        }
        SheetValue.ofBigDecimal(BigDecimal(count))
    }
    "COUNTBLANK" -> {
        var count = 0
        for (arg in args) {
            for (v in SpreadsheetFormulaEngine.expandArgValues(arg, state)) {
                if (v is SheetValue.Empty || (v is SheetValue.TextVal && v.value.isEmpty())) count++
            }
        }
        SheetValue.ofBigDecimal(BigDecimal(count))
    }
    "VAR", "VAR.S" -> variance(args, state, sample = true, sqrtOut = false)
    "VARP", "VAR.P" -> variance(args, state, sample = false, sqrtOut = false)
    "STDEV", "STDEV.S" -> variance(args, state, sample = true, sqrtOut = true)
    "STDEVP", "STDEV.P" -> variance(args, state, sample = false, sqrtOut = true)
    "LARGE" -> evalNth(args, state, descending = true)
    "SMALL" -> evalNth(args, state, descending = false)
    "PERCENTILE", "PERCENTILE.INC" -> evalPercentile(args, state)
    "QUARTILE", "QUARTILE.INC" -> evalQuartile(args, state)
    "GEOMEAN" -> collectDoubles(args, state) { ds ->
        if (ds.isEmpty() || ds.any { it <= 0.0 }) SheetValue.ErrorVal("#NUM!")
        else SheetValue.ofDouble(exp(ds.sumOf { ln(it) } / ds.size))
    }
    "HARMEAN" -> collectDoubles(args, state) { ds ->
        if (ds.isEmpty() || ds.any { it <= 0.0 }) SheetValue.ErrorVal("#NUM!")
        else SheetValue.ofDouble(ds.size / ds.sumOf { 1.0 / it })
    }
    "CORREL", "SLOPE", "INTERCEPT" -> evalRegression(name, args, state)
    "RANK", "RANK.EQ" -> evalRank(args, state)
    else -> null
}

internal sealed interface CollectResult {
    data class Ok(val values: List<BigDecimal>) : CollectResult
    data class Err(val error: SheetValue.ErrorVal) : CollectResult
}

internal inline fun CollectResult.foldResult(block: (List<BigDecimal>) -> SheetValue): SheetValue = when (this) {
    is CollectResult.Err -> error
    is CollectResult.Ok -> block(values)
}

internal fun collectNumbers(args: List<ArgExpr>, state: FormulaEvalState, includeDirectText: Boolean): CollectResult {
    val out = ArrayList<BigDecimal>()
    for (arg in args) {
        val isRange = arg is ArgExpr.RangeArg || arg is ArgExpr.CellArg
        for (v in SpreadsheetFormulaEngine.expandArgValues(arg, state)) {
            when (v) {
                is SheetValue.ErrorVal -> return CollectResult.Err(v)
                is SheetValue.NumberVal -> out.add(v.value)
                is SheetValue.Empty -> Unit
                is SheetValue.BoolVal -> if (!isRange) out.add(if (v.value) BigDecimal.ONE else BigDecimal.ZERO)
                is SheetValue.TextVal -> if (!isRange && includeDirectText) {
                    val parsed = parseNumericText(v.value) ?: return CollectResult.Err(SheetValue.ErrorVal("#VALUE!"))
                    out.add(parsed)
                }
            }
        }
    }
    return CollectResult.Ok(out)
}

private inline fun collectDoubles(args: List<ArgExpr>, state: FormulaEvalState, block: (List<Double>) -> SheetValue): SheetValue =
    collectNumbers(args, state, includeDirectText = true).foldResult { nums ->
        val ds = nums.map { it.toDouble() }
        if (ds.any { !it.isFinite() }) SheetValue.ErrorVal("#NUM!") else block(ds)
    }

private inline fun unaryBig(args: List<ArgExpr>, state: FormulaEvalState, block: (BigDecimal) -> SheetValue): SheetValue {
    if (args.size != 1) return SheetValue.ErrorVal("#VALUE!")
    val v = SpreadsheetFormulaEngine.evalArgScalar(args[0], state)
    if (v is SheetValue.ErrorVal) return v
    val bd = v.toBigDecimalOrNull() ?: return SheetValue.ErrorVal("#VALUE!")
    return block(bd)
}

private inline fun binaryBig(
    args: List<ArgExpr>,
    state: FormulaEvalState,
    defaultSecond: BigDecimal? = null,
    block: (BigDecimal, BigDecimal) -> SheetValue,
): SheetValue {
    if (args.size == 1 && defaultSecond != null) {
        val a = SpreadsheetFormulaEngine.evalArgScalar(args[0], state)
        if (a is SheetValue.ErrorVal) return a
        return block(a.toBigDecimalOrNull() ?: return SheetValue.ErrorVal("#VALUE!"), defaultSecond)
    }
    if (args.size != 2) return SheetValue.ErrorVal("#VALUE!")
    val a = SpreadsheetFormulaEngine.evalArgScalar(args[0], state)
    if (a is SheetValue.ErrorVal) return a
    val b = SpreadsheetFormulaEngine.evalArgScalar(args[1], state)
    if (b is SheetValue.ErrorVal) return b
    val ab = a.toBigDecimalOrNull() ?: return SheetValue.ErrorVal("#VALUE!")
    val bb = b.toBigDecimalOrNull() ?: return SheetValue.ErrorVal("#VALUE!")
    return block(ab, bb)
}

internal inline fun unaryDouble(args: List<ArgExpr>, state: FormulaEvalState, block: (Double) -> SheetValue): SheetValue {
    if (args.size != 1) return SheetValue.ErrorVal("#VALUE!")
    val v = SpreadsheetFormulaEngine.evalArgScalar(args[0], state)
    if (v is SheetValue.ErrorVal) return v
    val d = v.toDoubleOrNull() ?: return SheetValue.ErrorVal("#VALUE!")
    return block(d)
}

internal inline fun binaryDouble(
    args: List<ArgExpr>,
    state: FormulaEvalState,
    defaultSecond: Double? = null,
    block: (Double, Double) -> SheetValue,
): SheetValue {
    if (args.size == 1 && defaultSecond != null) {
        val a = SpreadsheetFormulaEngine.evalArgScalar(args[0], state)
        if (a is SheetValue.ErrorVal) return a
        return block(a.toDoubleOrNull() ?: return SheetValue.ErrorVal("#VALUE!"), defaultSecond)
    }
    if (args.size != 2) return SheetValue.ErrorVal("#VALUE!")
    val a = SpreadsheetFormulaEngine.evalArgScalar(args[0], state)
    if (a is SheetValue.ErrorVal) return a
    val b = SpreadsheetFormulaEngine.evalArgScalar(args[1], state)
    if (b is SheetValue.ErrorVal) return b
    val ad = a.toDoubleOrNull() ?: return SheetValue.ErrorVal("#VALUE!")
    val bd = b.toDoubleOrNull() ?: return SheetValue.ErrorVal("#VALUE!")
    return block(ad, bd)
}

private fun variance(args: List<ArgExpr>, state: FormulaEvalState, sample: Boolean, sqrtOut: Boolean): SheetValue =
    collectDoubles(args, state) { ds ->
        val denom = if (sample) ds.size - 1 else ds.size
        if (denom <= 0) SheetValue.ErrorVal("#DIV/0!")
        else {
            val mean = ds.average()
            val v = ds.sumOf { (it - mean).pow(2) } / denom
            SheetValue.ofDouble(if (sqrtOut) sqrt(v) else v)
        }
    }

private fun evalSumProduct(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    if (args.isEmpty()) return SheetValue.ErrorVal("#VALUE!")
    val lists = args.map { SpreadsheetFormulaEngine.expandArgValues(it, state) }
    val size = lists.first().size
    if (lists.any { it.size != size }) return SheetValue.ErrorVal("#VALUE!")
    var total = BigDecimal.ZERO
    for (i in 0 until size) {
        var prod = BigDecimal.ONE
        for (list in lists) {
            val v = list[i]
            if (v is SheetValue.ErrorVal) return v
            val bd = v.toStrictBigDecimalOrNull() ?: BigDecimal.ZERO
            prod = prod.multiply(bd, SHEET_MATH_CONTEXT)
        }
        total = total.add(prod, SHEET_MATH_CONTEXT)
    }
    return SheetValue.ofBigDecimal(total)
}

internal fun matchesCriteria(candidate: SheetValue, criteria: SheetValue): Boolean {
    val raw = criteria.asString().trim()
    val ops = listOf(">=", "<=", "<>", "!=", ">", "<", "=")
    for (op in ops) {
        if (raw.startsWith(op)) {
            val rhsText = raw.substring(op.length).trim()
            val rhsVal = parseNumericText(rhsText)?.let { SheetValue.ofBigDecimal(it) } ?: SheetValue.TextVal(rhsText)
            val cmp = compareSheetValues(candidate, rhsVal)
            return when (op) {
                ">=" -> cmp >= 0
                "<=" -> cmp <= 0
                "<>", "!=" -> cmp != 0
                ">" -> cmp > 0
                "<" -> cmp < 0
                "=" -> cmp == 0
                else -> false
            }
        }
    }
    if (raw.contains('*') || raw.contains('?')) {
        val pattern = Regex("^" + Regex.escape(raw).replace("\\*", ".*").replace("\\?", ".") + "$", RegexOption.IGNORE_CASE)
        return pattern.matches(candidate.asString())
    }
    return compareSheetValues(candidate, criteria) == 0
}

private enum class IfAggMode { SUM, AVG, COUNT }

private fun evalSumOrAvgOrCountIf(args: List<ArgExpr>, state: FormulaEvalState, mode: IfAggMode): SheetValue {
    if (mode == IfAggMode.COUNT && args.size != 2) return SheetValue.ErrorVal("#VALUE!")
    if (mode != IfAggMode.COUNT && args.size !in 2..3) return SheetValue.ErrorVal("#VALUE!")
    val rangeVals = SpreadsheetFormulaEngine.expandArgValues(args[0], state)
    val criteria = SpreadsheetFormulaEngine.evalArgScalar(args[1], state)
    if (criteria is SheetValue.ErrorVal) return criteria
    val sumVals = if (args.size == 3) SpreadsheetFormulaEngine.expandArgValues(args[2], state) else rangeVals
    var sum = BigDecimal.ZERO
    var count = 0
    for (i in rangeVals.indices) {
        if (matchesCriteria(rangeVals[i], criteria)) {
            if (mode == IfAggMode.COUNT) {
                count++
            } else {
                val target = sumVals.getOrNull(i)?.toStrictBigDecimalOrNull()
                if (target != null) {
                    sum = sum.add(target, SHEET_MATH_CONTEXT)
                    count++
                }
            }
        }
    }
    return when (mode) {
        IfAggMode.SUM -> SheetValue.ofBigDecimal(sum)
        IfAggMode.COUNT -> SheetValue.ofBigDecimal(BigDecimal(count))
        IfAggMode.AVG -> if (count == 0) SheetValue.ErrorVal("#DIV/0!") else SheetValue.ofBigDecimal(sum.divide(BigDecimal(count), SHEET_MATH_CONTEXT))
    }
}

private enum class IfsMode { SUM, MIN, MAX }

private fun evalAggIfs(args: List<ArgExpr>, state: FormulaEvalState, mode: IfsMode): SheetValue {
    if (args.size < 3 || args.size % 2 == 0) return SheetValue.ErrorVal("#VALUE!")
    val targets = SpreadsheetFormulaEngine.expandArgValues(args[0], state)
    val pairs = (1 until args.size step 2).map { i ->
        SpreadsheetFormulaEngine.expandArgValues(args[i], state) to SpreadsheetFormulaEngine.evalArgScalar(args[i + 1], state)
    }
    val matched = ArrayList<BigDecimal>()
    for (i in targets.indices) {
        val ok = pairs.all { (vals, crit) -> i < vals.size && matchesCriteria(vals[i], crit) }
        if (ok) targets[i].toStrictBigDecimalOrNull()?.let { matched.add(it) }
    }
    if (matched.isEmpty()) return SheetValue.NumberVal(BigDecimal.ZERO)
    return when (mode) {
        IfsMode.SUM -> SheetValue.ofBigDecimal(matched.fold(BigDecimal.ZERO) { a, b -> a.add(b, SHEET_MATH_CONTEXT) })
        IfsMode.MIN -> SheetValue.ofBigDecimal(matched.min())
        IfsMode.MAX -> SheetValue.ofBigDecimal(matched.max())
    }
}

private fun evalNth(args: List<ArgExpr>, state: FormulaEvalState, descending: Boolean): SheetValue {
    if (args.size != 2) return SheetValue.ErrorVal("#VALUE!")
    val k = SpreadsheetFormulaEngine.evalArgScalar(args[1], state).toDoubleOrNull()?.toInt()
        ?: return SheetValue.ErrorVal("#VALUE!")
    return collectNumbers(listOf(args[0]), state, includeDirectText = false).foldResult { nums ->
        val sorted = if (descending) nums.sortedDescending() else nums.sorted()
        if (k < 1 || k > sorted.size) SheetValue.ErrorVal("#NUM!") else SheetValue.ofBigDecimal(sorted[k - 1])
    }
}

private fun evalPercentile(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    if (args.size != 2) return SheetValue.ErrorVal("#VALUE!")
    val p = SpreadsheetFormulaEngine.evalArgScalar(args[1], state).toDoubleOrNull() ?: return SheetValue.ErrorVal("#VALUE!")
    if (p !in 0.0..1.0) return SheetValue.ErrorVal("#NUM!")
    return collectDoubles(listOf(args[0]), state) { ds ->
        if (ds.isEmpty()) SheetValue.ErrorVal("#NUM!")
        else {
            val s = ds.sorted()
            val idx = p * (s.size - 1)
            val lo = floor(idx).toInt()
            val hi = minOf(lo + 1, s.size - 1)
            val frac = idx - lo
            SheetValue.ofDouble(s[lo] + frac * (s[hi] - s[lo]))
        }
    }
}

private fun evalQuartile(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    if (args.size != 2) return SheetValue.ErrorVal("#VALUE!")
    val q = SpreadsheetFormulaEngine.evalArgScalar(args[1], state).toDoubleOrNull() ?: return SheetValue.ErrorVal("#VALUE!")
    val p = round(q) / 4.0
    if (p !in 0.0..1.0) return SheetValue.ErrorVal("#NUM!")
    return evalPercentile(listOf(args[0], ArgExpr.NodeArg(Expr.Literal(SheetValue.ofDouble(p)))), state)
}

private fun evalRegression(name: String, args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    if (args.size != 2) return SheetValue.ErrorVal("#VALUE!")
    val ys = SpreadsheetFormulaEngine.expandArgValues(args[0], state).mapNotNull { it.toStrictBigDecimalOrNull()?.toDouble() }
    val xs = SpreadsheetFormulaEngine.expandArgValues(args[1], state).mapNotNull { it.toStrictBigDecimalOrNull()?.toDouble() }
    val n = minOf(xs.size, ys.size)
    if (n < 2) return SheetValue.ErrorVal("#DIV/0!")
    val xMean = xs.take(n).average()
    val yMean = ys.take(n).average()
    var num = 0.0
    var denX = 0.0
    var denY = 0.0
    for (i in 0 until n) {
        val dx = xs[i] - xMean
        val dy = ys[i] - yMean
        num += dx * dy
        denX += dx * dx
        denY += dy * dy
    }
    return when (name) {
        "CORREL" -> if (denX == 0.0 || denY == 0.0) SheetValue.ErrorVal("#DIV/0!") else SheetValue.ofDouble(num / sqrt(denX * denY))
        "SLOPE" -> if (denX == 0.0) SheetValue.ErrorVal("#DIV/0!") else SheetValue.ofDouble(num / denX)
        else -> if (denX == 0.0) SheetValue.ErrorVal("#DIV/0!") else SheetValue.ofDouble(yMean - (num / denX) * xMean)
    }
}

private fun evalRank(args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
    if (args.size !in 2..3) return SheetValue.ErrorVal("#VALUE!")
    val target = SpreadsheetFormulaEngine.evalArgScalar(args[0], state).toBigDecimalOrNull()
        ?: return SheetValue.ErrorVal("#VALUE!")
    val asc = args.getOrNull(2)?.let { SpreadsheetFormulaEngine.evalArgScalar(it, state).toDoubleOrNull() ?: 0.0 } != 0.0
    return collectNumbers(listOf(args[1]), state, includeDirectText = false).foldResult { nums ->
        val sorted = if (asc) nums.sorted() else nums.sortedDescending()
        val idx = sorted.indexOfFirst { abs(it.compareTo(target)) == 0 }
        if (idx < 0) SheetValue.ErrorVal("#N/A") else SheetValue.ofBigDecimal(BigDecimal(idx + 1))
    }
}
