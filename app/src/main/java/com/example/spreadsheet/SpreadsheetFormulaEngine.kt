package com.example.spreadsheet

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.pow

private const val MAX_EVAL_DEPTH = 64
private const val MAX_TOKENS = 512
private const val MAX_RANGE_CELLS = 50_000

interface SheetGridSource {
    fun getRawCell(coord: CellCoord): String
    fun getVariable(name: String, currentRow: Int): SheetValue?
    fun maxRow(): Int
    fun maxCol(): Int
}

internal class FormulaEvalState(
    val grid: SheetGridSource,
    val memo: MutableMap<CellCoord, SheetValue> = hashMapOf(),
    val visiting: MutableSet<CellCoord> = hashSetOf(),
    val locals: Map<String, SheetValue> = emptyMap(),
    val currentCoord: CellCoord = CellCoord(2, 0),
    val depth: Int = 0,
) {
    fun child(
        coord: CellCoord = currentCoord,
        extraLocals: Map<String, SheetValue> = emptyMap(),
    ): FormulaEvalState = FormulaEvalState(
        grid = grid,
        memo = memo,
        visiting = visiting,
        locals = if (extraLocals.isEmpty()) locals else locals + extraLocals,
        currentCoord = coord,
        depth = depth + 1,
    )
}

internal sealed interface ArgExpr {
    data class RangeArg(val range: CellRange) : ArgExpr
    data class CellArg(val coord: CellCoord) : ArgExpr
    data class NodeArg(val node: Expr) : ArgExpr
}

internal sealed interface Expr {
    data class Literal(val value: SheetValue) : Expr
    data class CellRefExpr(val coord: CellCoord) : Expr
    data class IdentExpr(val name: String) : Expr
    data class UnaryExpr(val op: String, val operand: Expr) : Expr
    data class PostfixPercent(val operand: Expr) : Expr
    data class BinaryExpr(val op: String, val left: Expr, val right: Expr) : Expr
    data class CallExpr(val name: String, val args: List<ArgExpr>) : Expr
    data class RangeExpr(val range: CellRange) : Expr
}

/**
 * Recursive-descent Excel & Google Sheets formula engine backed by 34-digit arbitrary-exponent
 * BigDecimal arithmetic with circular-reference detection and lazy branching.
 */
object SpreadsheetFormulaEngine {

    fun evaluateCell(
        coord: CellCoord,
        grid: SheetGridSource,
        memo: MutableMap<CellCoord, SheetValue> = hashMapOf(),
    ): SheetValue {
        val state = FormulaEvalState(grid = grid, memo = memo, currentCoord = coord)
        return evalCellInternal(coord, state)
    }

    fun evaluateExpression(
        raw: String,
        grid: SheetGridSource,
        currentCoord: CellCoord = CellCoord(2, 0),
        memo: MutableMap<CellCoord, SheetValue> = hashMapOf(),
    ): SheetValue {
        val state = FormulaEvalState(grid = grid, memo = memo, currentCoord = currentCoord)
        return evalRawString(raw, state)
    }

    internal fun evalCellInternal(coord: CellCoord, state: FormulaEvalState): SheetValue {
        state.memo[coord]?.let { return it }
        if (coord in state.visiting) return SheetValue.ErrorVal("#CIRC!")
        if (state.depth > MAX_EVAL_DEPTH) return SheetValue.ErrorVal("#REF!")

        state.visiting.add(coord)
        val result = try {
            val raw = state.grid.getRawCell(coord)
            evalRawString(raw, state.child(coord = coord))
        } finally {
            state.visiting.remove(coord)
        }
        state.memo[coord] = result
        return result
    }

    internal fun evalRawString(raw: String, state: FormulaEvalState): SheetValue {
        if (raw.isEmpty()) return SheetValue.Empty
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return SheetValue.Empty
        if (!trimmed.startsWith("=")) {
            if (trimmed.equals("TRUE", ignoreCase = true)) return SheetValue.BoolVal(true)
            if (trimmed.equals("FALSE", ignoreCase = true)) return SheetValue.BoolVal(false)
            if (trimmed.startsWith("#") && trimmed.length in 3..8 && (trimmed.endsWith("!") || trimmed.endsWith("?"))) {
                return SheetValue.ErrorVal(trimmed.uppercase(Locale.US))
            }
            val looksNumeric = !trimmed.startsWith("0") || trimmed.length == 1 || trimmed.startsWith("0.")
            if (looksNumeric && !trimmed.contains("/") && !trimmed.contains("-")) {
                parseNumericText(trimmed)?.let {
                    return SheetValue.ofBigDecimal(it, percentHint = trimmed.endsWith("%"))
                }
            } else if (trimmed.startsWith("-") && !trimmed.drop(1).contains("-")) {
                parseNumericText(trimmed)?.let {
                    return SheetValue.ofBigDecimal(it, percentHint = trimmed.endsWith("%"))
                }
            }
            return SheetValue.TextVal(raw)
        }

        val formulaBody = trimmed.substring(1).trim()
        if (formulaBody.isEmpty()) return SheetValue.Empty
        return try {
            val tokens = tokenize(formulaBody)
            if (tokens.size > MAX_TOKENS) return SheetValue.ErrorVal("#VALUE!")
            val parser = Parser(tokens)
            val expr = parser.parseExpression()
            if (parser.current().type != TokenType.EOF) return SheetValue.ErrorVal("#ERROR!")
            evalExpr(expr, state)
        } catch (e: ParseException) {
            SheetValue.ErrorVal(e.errorCode)
        } catch (_: ArithmeticException) {
            SheetValue.ErrorVal("#NUM!")
        } catch (_: Exception) {
            SheetValue.ErrorVal("#VALUE!")
        }
    }

    internal fun evalArgScalar(arg: ArgExpr, state: FormulaEvalState): SheetValue = when (arg) {
        is ArgExpr.CellArg -> evalCellInternal(arg.coord, state)
        is ArgExpr.NodeArg -> evalExpr(arg.node, state)
        is ArgExpr.RangeArg -> evalCellInternal(CellCoord(arg.range.top, arg.range.left), state)
    }

    internal fun expandArgValues(arg: ArgExpr, state: FormulaEvalState): List<SheetValue> = when (arg) {
        is ArgExpr.CellArg -> listOf(evalCellInternal(arg.coord, state))
        is ArgExpr.NodeArg -> listOf(evalExpr(arg.node, state))
        is ArgExpr.RangeArg -> {
            val r = arg.range
            val boundedBottom = minOf(r.bottom, maxOf(state.grid.maxRow(), r.top))
            val boundedRight = minOf(r.right, maxOf(state.grid.maxCol(), r.left))
            val count = (boundedBottom - r.top + 1L) * (boundedRight - r.left + 1L)
            if (count > MAX_RANGE_CELLS) {
                listOf(SheetValue.ErrorVal("#NUM!"))
            } else {
                buildList(count.toInt().coerceAtLeast(0)) {
                    for (row in r.top..boundedBottom) {
                        for (col in r.left..boundedRight) {
                            add(evalCellInternal(CellCoord(row, col), state))
                        }
                    }
                }
            }
        }
    }

    internal fun expandRangeMatrix(range: CellRange, state: FormulaEvalState): List<List<SheetValue>> {
        val boundedBottom = minOf(range.bottom, maxOf(state.grid.maxRow(), range.top))
        val boundedRight = minOf(range.right, maxOf(state.grid.maxCol(), range.left))
        val count = (boundedBottom - range.top + 1L) * (boundedRight - range.left + 1L)
        if (count > MAX_RANGE_CELLS) return emptyList()
        return (range.top..boundedBottom).map { row ->
            (range.left..boundedRight).map { col ->
                evalCellInternal(CellCoord(row, col), state)
            }
        }
    }

    internal fun evalExpr(expr: Expr, state: FormulaEvalState): SheetValue {
        if (state.depth > MAX_EVAL_DEPTH) return SheetValue.ErrorVal("#REF!")
        return when (expr) {
            is Expr.Literal -> expr.value
            is Expr.CellRefExpr -> evalCellInternal(expr.coord, state)
            is Expr.RangeExpr -> evalCellInternal(CellCoord(expr.range.top, expr.range.left), state)
            is Expr.IdentExpr -> resolveIdentifier(expr.name, state)
            is Expr.UnaryExpr -> {
                val v = evalExpr(expr.operand, state)
                if (v is SheetValue.ErrorVal) return v
                val bd = v.toBigDecimalOrNull() ?: return SheetValue.ErrorVal("#VALUE!")
                if (expr.op == "-") SheetValue.ofBigDecimal(bd.negate()) else SheetValue.ofBigDecimal(bd)
            }
            is Expr.PostfixPercent -> {
                val v = evalExpr(expr.operand, state)
                if (v is SheetValue.ErrorVal) return v
                val bd = v.toBigDecimalOrNull() ?: return SheetValue.ErrorVal("#VALUE!")
                SheetValue.ofBigDecimal(bd.divide(BigDecimal(100), SHEET_MATH_CONTEXT), percentHint = true)
            }
            is Expr.BinaryExpr -> evalBinary(expr.op, expr.left, expr.right, state)
            is Expr.CallExpr -> evalFunction(expr.name.uppercase(Locale.US), expr.args, state)
        }
    }

    private fun resolveIdentifier(name: String, state: FormulaEvalState): SheetValue {
        val upper = name.uppercase(Locale.US)
        if (upper == "TRUE") return SheetValue.BoolVal(true)
        if (upper == "FALSE") return SheetValue.BoolVal(false)
        if (upper == "PI") return SheetValue.ofBigDecimal(BIG_PI)
        if (upper == "E") return SheetValue.ofBigDecimal(BIG_E)
        state.locals[upper]?.let { return it }
        state.grid.getVariable(upper, state.currentCoord.row)?.let { return it }
        parseCellRef(upper)?.let { return evalCellInternal(it, state) }
        return SheetValue.ErrorVal("#NAME?")
    }

    private fun evalBinary(op: String, leftExpr: Expr, rightExpr: Expr, state: FormulaEvalState): SheetValue {
        val left = evalExpr(leftExpr, state)
        if (left is SheetValue.ErrorVal) return left
        val right = evalExpr(rightExpr, state)
        if (right is SheetValue.ErrorVal) return right

        if (op == "&") {
            val combined = left.asString() + right.asString()
            return SheetValue.TextVal(combined.take(4000))
        }
        if (op in setOf("=", "<>", "!=", "<", "<=", ">", ">=")) {
            val cmp = compareSheetValues(left, right)
            val matched = when (op) {
                "=" -> cmp == 0
                "<>", "!=" -> cmp != 0
                "<" -> cmp < 0
                "<=" -> cmp <= 0
                ">" -> cmp > 0
                ">=" -> cmp >= 0
                else -> false
            }
            return SheetValue.BoolVal(matched)
        }

        val a = left.toBigDecimalOrNull() ?: return SheetValue.ErrorVal("#VALUE!")
        val b = right.toBigDecimalOrNull() ?: return SheetValue.ErrorVal("#VALUE!")
        return when (op) {
            "+" -> SheetValue.ofBigDecimal(a.add(b, SHEET_MATH_CONTEXT))
            "-" -> SheetValue.ofBigDecimal(a.subtract(b, SHEET_MATH_CONTEXT))
            "*" -> SheetValue.ofBigDecimal(a.multiply(b, SHEET_MATH_CONTEXT))
            "/" -> {
                if (b.compareTo(BigDecimal.ZERO) == 0) SheetValue.ErrorVal("#DIV/0!")
                else SheetValue.ofBigDecimal(a.divide(b, SHEET_MATH_CONTEXT))
            }
            "^" -> bigPower(a, b)
            else -> SheetValue.ErrorVal("#VALUE!")
        }
    }

    private fun evalFunction(name: String, args: List<ArgExpr>, state: FormulaEvalState): SheetValue {
        // Lazy branching & scoping functions first
        when (name) {
            "IF" -> {
                if (args.size !in 2..3) return SheetValue.ErrorVal("#VALUE!")
                val cond = evalArgScalar(args[0], state)
                if (cond is SheetValue.ErrorVal) return cond
                val truthy = cond.asBooleanOrNull() ?: return SheetValue.ErrorVal("#VALUE!")
                return if (truthy) evalArgScalar(args[1], state)
                else if (args.size == 3) evalArgScalar(args[2], state)
                else SheetValue.BoolVal(false)
            }
            "IFS" -> {
                if (args.size < 2 || args.size % 2 != 0) return SheetValue.ErrorVal("#VALUE!")
                for (i in args.indices step 2) {
                    val cond = evalArgScalar(args[i], state)
                    if (cond is SheetValue.ErrorVal) return cond
                    if (cond.asBooleanOrNull() == true) return evalArgScalar(args[i + 1], state)
                }
                return SheetValue.ErrorVal("#N/A")
            }
            "IFERROR" -> {
                if (args.size !in 1..2) return SheetValue.ErrorVal("#VALUE!")
                val primary = evalArgScalar(args[0], state)
                return if (primary is SheetValue.ErrorVal) {
                    if (args.size == 2) evalArgScalar(args[1], state) else SheetValue.Empty
                } else primary
            }
            "IFNA" -> {
                if (args.size != 2) return SheetValue.ErrorVal("#VALUE!")
                val primary = evalArgScalar(args[0], state)
                return if (primary is SheetValue.ErrorVal && primary.code == "#N/A") evalArgScalar(args[1], state) else primary
            }
            "SWITCH" -> {
                if (args.size < 3) return SheetValue.ErrorVal("#VALUE!")
                val target = evalArgScalar(args[0], state)
                if (target is SheetValue.ErrorVal) return target
                var i = 1
                while (i + 1 < args.size) {
                    val candidate = evalArgScalar(args[i], state)
                    if (candidate !is SheetValue.ErrorVal && compareSheetValues(target, candidate) == 0) {
                        return evalArgScalar(args[i + 1], state)
                    }
                    i += 2
                }
                return if (args.size % 2 == 0) evalArgScalar(args.last(), state) else SheetValue.ErrorVal("#N/A")
            }
            "AND" -> {
                if (args.isEmpty()) return SheetValue.ErrorVal("#VALUE!")
                var sawBool = false
                for (arg in args) {
                    for (v in expandArgValues(arg, state)) {
                        if (v is SheetValue.ErrorVal) return v
                        if (v is SheetValue.Empty || v is SheetValue.TextVal) continue
                        sawBool = true
                        if (v.asBooleanOrNull() == false) return SheetValue.BoolVal(false)
                    }
                }
                return if (sawBool) SheetValue.BoolVal(true) else SheetValue.ErrorVal("#VALUE!")
            }
            "OR" -> {
                if (args.isEmpty()) return SheetValue.ErrorVal("#VALUE!")
                var sawBool = false
                for (arg in args) {
                    for (v in expandArgValues(arg, state)) {
                        if (v is SheetValue.ErrorVal) return v
                        if (v is SheetValue.Empty || v is SheetValue.TextVal) continue
                        sawBool = true
                        if (v.asBooleanOrNull() == true) return SheetValue.BoolVal(true)
                    }
                }
                return if (sawBool) SheetValue.BoolVal(false) else SheetValue.ErrorVal("#VALUE!")
            }
            "LET" -> {
                if (args.size < 3 || args.size % 2 == 0) return SheetValue.ErrorVal("#VALUE!")
                var scoped = state
                for (i in 0 until args.size - 1 step 2) {
                    val nameNode = (args[i] as? ArgExpr.NodeArg)?.node as? Expr.IdentExpr
                        ?: return SheetValue.ErrorVal("#NAME?")
                    val boundVal = evalArgScalar(args[i + 1], scoped)
                    if (boundVal is SheetValue.ErrorVal) return boundVal
                    scoped = scoped.child(extraLocals = mapOf(nameNode.name.uppercase(Locale.US) to boundVal))
                }
                return evalArgScalar(args.last(), scoped)
            }
        }
        return dispatchMathAndStatFunction(name, args, state)
            ?: dispatchExtraFunction(name, args, state)
            ?: SheetValue.ErrorVal("#NAME?")
    }
}

internal val BIG_PI = BigDecimal("3.141592653589793238462643383279503")
internal val BIG_E = BigDecimal("2.718281828459045235360287471352662")

internal fun compareSheetValues(a: SheetValue, b: SheetValue): Int {
    if (a is SheetValue.Empty && b is SheetValue.Empty) return 0
    val na = if (a is SheetValue.NumberVal || a is SheetValue.Empty) a.toBigDecimalOrNull() else null
    val nb = if (b is SheetValue.NumberVal || b is SheetValue.Empty) b.toBigDecimalOrNull() else null
    if (na != null && nb != null) return na.compareTo(nb)
    if (a is SheetValue.BoolVal && b is SheetValue.BoolVal) return a.value.compareTo(b.value)
    return a.asString().compareTo(b.asString(), ignoreCase = true)
}

internal fun bigPower(base: BigDecimal, exp: BigDecimal): SheetValue {
    if (exp.compareTo(BigDecimal.ZERO) == 0) return SheetValue.NumberVal(BigDecimal.ONE)
    if (base.compareTo(BigDecimal.ZERO) == 0) {
        return if (exp.signum() < 0) SheetValue.ErrorVal("#DIV/0!") else SheetValue.NumberVal(BigDecimal.ZERO)
    }
    val strippedExp = exp.stripTrailingZeros()
    if (strippedExp.scale() <= 0) {
        val longExp = try {
            strippedExp.longValueExact()
        } catch (_: ArithmeticException) {
            return SheetValue.ErrorVal("#NUM!")
        }
        if (kotlin.math.abs(longExp) > 10_000_000L) return SheetValue.ErrorVal("#NUM!")
        return try {
            val result = powBySquaring(base, kotlin.math.abs(longExp))
            if (longExp < 0L) {
                SheetValue.ofBigDecimal(BigDecimal.ONE.divide(result, SHEET_MATH_CONTEXT))
            } else {
                SheetValue.ofBigDecimal(result)
            }
        } catch (_: ArithmeticException) {
            SheetValue.ErrorVal("#NUM!")
        }
    }
    val bd = base.toDouble()
    val ed = exp.toDouble()
    if (!bd.isFinite() || !ed.isFinite()) return SheetValue.ErrorVal("#NUM!")
    if (bd < 0.0) return SheetValue.ErrorVal("#NUM!")
    return SheetValue.ofDouble(bd.pow(ed))
}

private fun powBySquaring(base: BigDecimal, exp: Long): BigDecimal {
    var result = BigDecimal.ONE
    var factor = base.round(SHEET_MATH_CONTEXT)
    var e = exp
    while (e > 0L) {
        if ((e and 1L) == 1L) {
            result = result.multiply(factor, SHEET_MATH_CONTEXT)
        }
        e = e shr 1
        if (e > 0L) {
            factor = factor.multiply(factor, SHEET_MATH_CONTEXT)
        }
    }
    return result
}

internal fun bigSqrt(x: BigDecimal): BigDecimal {
    if (x.compareTo(BigDecimal.ZERO) == 0) return BigDecimal.ZERO
    // Newton-Raphson in 34-digit precision, works even for astronomical values
    val approxExp = (x.precision() - x.scale() - 1) / 2
    var guess = BigDecimal.ONE.movePointRight(approxExp)
    if (guess.compareTo(BigDecimal.ZERO) == 0) guess = BigDecimal.ONE
    val two = BigDecimal(2)
    repeat(120) {
        val next = guess.add(x.divide(guess, SHEET_MATH_CONTEXT), SHEET_MATH_CONTEXT)
            .divide(two, SHEET_MATH_CONTEXT)
        if (next.compareTo(guess) == 0) return next
        guess = next
    }
    return guess.round(SHEET_MATH_CONTEXT)
}

internal fun roundBig(value: BigDecimal, digits: Int, mode: RoundingMode): BigDecimal =
    value.setScale(digits.coerceIn(-300, 300), mode)

// --- Tokenizer & Parser ---

private enum class TokenType {
    NUMBER, STRING, IDENT, OP, LPAREN, RPAREN, COMMA, COLON, EOF
}

private data class Token(val type: TokenType, val text: String)

private class ParseException(val errorCode: String) : RuntimeException(errorCode)

private fun tokenize(input: String): List<Token> {
    val tokens = ArrayList<Token>(32)
    var i = 0
    val n = input.length
    while (i < n) {
        val c = input[i]
        when {
            c.isWhitespace() -> i++
            c == '"' -> {
                i++
                val sb = StringBuilder()
                while (i < n) {
                    if (input[i] == '"') {
                        if (i + 1 < n && input[i + 1] == '"') {
                            sb.append('"')
                            i += 2
                        } else {
                            i++
                            break
                        }
                    } else {
                        sb.append(input[i++])
                    }
                }
                tokens.add(Token(TokenType.STRING, sb.toString()))
            }
            c.isDigit() || (c == '.' && i + 1 < n && input[i + 1].isDigit()) -> {
                val start = i
                while (i < n && (input[i].isDigit() || input[i] == '.')) i++
                if (i < n && (input[i] == 'e' || input[i] == 'E')) {
                    val saved = i
                    i++
                    if (i < n && (input[i] == '+' || input[i] == '-')) i++
                    val digitStart = i
                    while (i < n && input[i].isDigit()) i++
                    if (i == digitStart) i = saved
                }
                tokens.add(Token(TokenType.NUMBER, input.substring(start, i)))
            }
            c.isLetter() || c == '_' || c == '$' -> {
                val start = i
                while (i < n && (input[i].isLetterOrDigit() || input[i] == '_' || input[i] == '$' || input[i] == '.')) i++
                // Skip optional sheet qualifier like Sheet1!A1 -> take token after '!'
                if (i < n && input[i] == '!') {
                    i++
                    val refStart = i
                    while (i < n && (input[i].isLetterOrDigit() || input[i] == '_' || input[i] == '$')) i++
                    tokens.add(Token(TokenType.IDENT, input.substring(refStart, i)))
                } else {
                    tokens.add(Token(TokenType.IDENT, input.substring(start, i)))
                }
            }
            c == '(' -> { tokens.add(Token(TokenType.LPAREN, "(")); i++ }
            c == ')' -> { tokens.add(Token(TokenType.RPAREN, ")")); i++ }
            c == ',' -> { tokens.add(Token(TokenType.COMMA, ",")); i++ }
            c == ':' -> { tokens.add(Token(TokenType.COLON, ":")); i++ }
            i + 1 < n && input.substring(i, i + 2) in setOf("<>", "!=", "<=", ">=") -> {
                tokens.add(Token(TokenType.OP, input.substring(i, i + 2)))
                i += 2
            }
            c in setOf('+', '-', '*', '/', '^', '&', '%', '=', '<', '>') -> {
                tokens.add(Token(TokenType.OP, c.toString()))
                i++
            }
            else -> throw ParseException("#ERROR!")
        }
    }
    tokens.add(Token(TokenType.EOF, ""))
    return tokens
}

private class Parser(private val tokens: List<Token>) {
    private var pos = 0

    fun current(): Token = tokens.getOrElse(pos) { Token(TokenType.EOF, "") }
    private fun advance(): Token = tokens[pos++]
    private fun matchOp(vararg ops: String): String? {
        val t = current()
        if (t.type == TokenType.OP && t.text in ops) {
            pos++
            return t.text
        }
        return null
    }

    fun parseExpression(): Expr = parseComparison()

    private fun parseComparison(): Expr {
        var left = parseConcat()
        while (true) {
            val op = matchOp("=", "<>", "!=", "<", "<=", ">", ">=") ?: break
            left = Expr.BinaryExpr(op, left, parseConcat())
        }
        return left
    }

    private fun parseConcat(): Expr {
        var left = parseAdditive()
        while (matchOp("&") != null) {
            left = Expr.BinaryExpr("&", left, parseAdditive())
        }
        return left
    }

    private fun parseAdditive(): Expr {
        var left = parseMultiplicative()
        while (true) {
            val op = matchOp("+", "-") ?: break
            left = Expr.BinaryExpr(op, left, parseMultiplicative())
        }
        return left
    }

    private fun parseMultiplicative(): Expr {
        var left = parsePower()
        while (true) {
            val op = matchOp("*", "/") ?: break
            left = Expr.BinaryExpr(op, left, parsePower())
        }
        return left
    }

    private fun parsePower(): Expr {
        val base = parseUnary()
        return if (matchOp("^") != null) {
            Expr.BinaryExpr("^", base, parsePower()) // Right-associative
        } else {
            base
        }
    }

    private fun parseUnary(): Expr {
        val op = matchOp("+", "-")
        return if (op != null) {
            Expr.UnaryExpr(op, parseUnary())
        } else {
            parsePostfix()
        }
    }

    private fun parsePostfix(): Expr {
        var expr = parsePrimary()
        while (matchOp("%") != null) {
            expr = Expr.PostfixPercent(expr)
        }
        return expr
    }

    private fun parsePrimary(): Expr {
        val t = current()
        return when (t.type) {
            TokenType.NUMBER -> {
                advance()
                val bd = try { BigDecimal(t.text) } catch (_: NumberFormatException) { throw ParseException("#NUM!") }
                Expr.Literal(SheetValue.ofBigDecimal(bd))
            }
            TokenType.STRING -> {
                advance()
                Expr.Literal(SheetValue.TextVal(t.text))
            }
            TokenType.LPAREN -> {
                advance()
                val inner = parseExpression()
                if (current().type != TokenType.RPAREN) throw ParseException("#ERROR!")
                advance()
                inner
            }
            TokenType.IDENT -> {
                advance()
                if (current().type == TokenType.LPAREN) {
                    advance()
                    val args = mutableListOf<ArgExpr>()
                    if (current().type != TokenType.RPAREN) {
                        while (true) {
                            val expr = parseExpression()
                            args.add(
                                when (expr) {
                                    is Expr.RangeExpr -> ArgExpr.RangeArg(expr.range)
                                    is Expr.CellRefExpr -> ArgExpr.CellArg(expr.coord)
                                    else -> ArgExpr.NodeArg(expr)
                                }
                            )
                            if (current().type == TokenType.COMMA) {
                                advance()
                            } else {
                                break
                            }
                        }
                    }
                    if (current().type != TokenType.RPAREN) throw ParseException("#ERROR!")
                    advance()
                    Expr.CallExpr(t.text, args)
                } else {
                    val startCoord = parseCellRef(t.text)
                    if (startCoord != null && current().type == TokenType.COLON) {
                        advance()
                        val endTok = current()
                        if (endTok.type != TokenType.IDENT) throw ParseException("#REF!")
                        advance()
                        val endCoord = parseCellRef(endTok.text) ?: throw ParseException("#REF!")
                        Expr.RangeExpr(CellRange(startCoord, endCoord))
                    } else if (startCoord != null) {
                        Expr.CellRefExpr(startCoord)
                    } else {
                        Expr.IdentExpr(t.text)
                    }
                }
            }
            else -> throw ParseException("#ERROR!")
        }
    }
}
