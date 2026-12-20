package com.example

import com.example.spreadsheet.CellCoord
import com.example.spreadsheet.SheetGridSource
import com.example.spreadsheet.SheetValue
import com.example.spreadsheet.SpreadsheetFormulaEngine
import com.example.spreadsheet.parseCellRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class SpreadsheetFormulaEngineTest {

    private class MapGrid(
        private val cells: Map<String, String> = emptyMap(),
        private val vars: Map<String, SheetValue> = emptyMap(),
    ) : SheetGridSource {
        override fun getRawCell(coord: CellCoord): String = cells[coord.toA1()].orEmpty()
        override fun getVariable(name: String, currentRow: Int): SheetValue? = vars[name.uppercase()]
        override fun maxRow(): Int = 50
        override fun maxCol(): Int = 26
    }

    private fun eval(formula: String, grid: SheetGridSource = MapGrid(), coord: CellCoord = CellCoord(1, 0)): SheetValue =
        SpreadsheetFormulaEngine.evaluateExpression(formula, grid, coord)

    private fun assertNum(expected: Double, actual: SheetValue, delta: Double = 1e-4) {
        assertTrue("Expected NumberVal for $expected, got $actual", actual is SheetValue.NumberVal)
        assertEquals(expected, (actual as SheetValue.NumberVal).value.toDouble(), delta)
    }

    @Test
    fun `evaluates arithmetic precedence and right-associative exponentiation`() {
        assertNum(14.0, eval("=2+3*4"))
        assertNum(20.0, eval("=(2+3)*4"))
        assertNum(512.0, eval("=2^3^2")) // 2^(3^2) = 2^9 = 512
        assertNum(0.25, eval("=25%"))
        assertNum(-9.0, eval("=-(3^2)"))
        assertNum(9.0, eval("=(-3)^2"))
    }

    @Test
    fun `evaluates astronomical BigDecimal precision without IEEE-754 overflow`() {
        val huge = eval("=10^500")
        assertTrue("Expected NumberVal for 10^500, got $huge", huge is SheetValue.NumberVal)
        assertEquals(0, (huge as SheetValue.NumberVal).value.compareTo(BigDecimal.TEN.pow(500)))

        val mega = eval("=10^10000")
        assertTrue("Expected NumberVal for 10^10000, got $mega", mega is SheetValue.NumberVal)
        val megaStr = (mega as SheetValue.NumberVal).value.toString()
        assertTrue("Expected exponent ~10000, got $megaStr", megaStr.contains("E+10000") || megaStr.length > 9000)

        val prod = eval("=99999999999999999999999999999*99999999999999999999999999999")
        assertTrue(prod is SheetValue.NumberVal)
        assertTrue((prod as SheetValue.NumberVal).value > BigDecimal("9.999999999999999E57"))

        val fact100 = eval("=FACT(100)")
        assertTrue("Expected NumberVal for FACT(100), got $fact100", fact100 is SheetValue.NumberVal)
        val factBd = (fact100 as SheetValue.NumberVal).value
        assertTrue(factBd > BigDecimal("9.3326E157") && factBd < BigDecimal("9.3327E157"))
    }

    @Test
    fun `evaluates EVEN and ODD safely on all Android API levels`() {
        assertNum(2.0, eval("=EVEN(1.2)"))
        assertNum(4.0, eval("=EVEN(4)"))
        assertNum(-4.0, eval("=EVEN(-2.5)"))
        assertNum(3.0, eval("=ODD(2)"))
        assertNum(1.0, eval("=ODD(0)"))
        assertNum(-3.0, eval("=ODD(-2.1)"))
    }

    @Test
    fun `evaluates statistical, range, absolute ref, and named variable functions`() {
        val grid = MapGrid(
            cells = mapOf(
                "A1" to "10",
                "A2" to "20",
                "A3" to "30",
                "A4" to "40",
                "B1" to "2",
                "B2" to "3",
                "B3" to "4",
                "B4" to "5",
                "C1" to "TCG",
                "C2" to "Sports",
                "C3" to "TCG",
                "C4" to "TCG",
            ),
            vars = mapOf("TAX" to SheetValue.NumberVal(BigDecimal("0.10"))),
        )
        assertNum(100.0, eval("=SUM(A1:A4)", grid))
        assertNum(25.0, eval("=AVERAGE(A1:A4)", grid))
        assertNum(25.0, eval("=MEDIAN(A1:A4)", grid))
        assertNum(12.9099, eval("=STDEV(A1:A4)", grid), 1e-3)
        assertNum(400.0, eval("=SUMPRODUCT(A1:A4,B1:B4)", grid))
        assertNum(80.0, eval("=SUMIF(C1:C4,\"TCG\",A1:A4)", grid))
        assertNum(3.0, eval("=COUNTIF(C1:C4,\"TCG\")", grid))
        assertNum(11.0, eval("=\$A\$1*(1+TAX)", grid))
    }

    @Test
    fun `evaluates lookup, logical, LET, card pricing, and financial functions`() {
        val grid = MapGrid(
            cells = mapOf(
                "A1" to "Pikachu", "B1" to "25",
                "A2" to "Charizard", "B2" to "350",
                "A3" to "Mewtwo", "B3" to "80",
            ),
        )
        assertNum(350.0, eval("=VLOOKUP(\"Charizard\",A1:B3,2,FALSE)", grid))
        assertNum(80.0, eval("=XLOOKUP(\"Mewtwo\",A1:A3,B1:B3,0)", grid))
        assertNum(25.0, eval("=INDEX(B1:B3,MATCH(\"Pikachu\",A1:A3,0))", grid))
        assertEquals(SheetValue.TextVal("High"), eval("=IF(100>50,\"High\",\"Low\")"))
        assertEquals(SheetValue.TextVal("Mid"), eval("=IFS(10>50,\"High\",10>5,\"Mid\",TRUE,\"Low\")"))
        assertNum(99.0, eval("=IFERROR(1/0,99)"))
        assertNum(42.0, eval("=LET(x,6,y,7,x*y)"))

        assertNum(0.5, eval("=ROI(150,100)"))
        assertNum(0.5, eval("=MARGIN(200,100)"))
        assertNum(13.55, eval("=EBAYFEE(100)"))
        assertNum((100.0 + 0.30) / (1.0 - 0.1325), eval("=BREAKEVEN(100,0.1325,0.30)"), 1e-3)
        assertNum(-1000.0, eval("=PV(0,10,100)"), 1e-2)
        assertTrue((eval("=PMT(0.05/12,12,1200)") as SheetValue.NumberVal).value.toDouble() < -100.0)
        assertTrue((eval("=FV(0.10,2,0,-100)") as SheetValue.NumberVal).value.toDouble() > 120.9)
    }

    @Test
    fun `evaluates text, regex, REPT cap, date, and error handling`() {
        assertEquals(SheetValue.TextVal("Hello World"), eval("=CONCAT(\"Hello \",\"World\")"))
        assertEquals(SheetValue.TextVal("a, b, c"), eval("=TEXTJOIN(\", \",TRUE,\"a\",\"\",\"b\",\"c\")"))
        assertEquals(SheetValue.TextVal("Pik"), eval("=LEFT(\"Pikachu\",3)"))
        assertEquals(SheetValue.TextVal("kac"), eval("=MID(\"Pikachu\",3,3)"))
        assertEquals(SheetValue.BoolVal(true), eval("""=REGEXMATCH("PSA 10","^PSA\s+\d+$")"""))
        assertEquals(SheetValue.ErrorVal("#DIV/0!"), eval("=5/0"))

        val rept = eval("=REPT(\"x\",50000)")
        assertTrue(rept is SheetValue.ErrorVal || (rept is SheetValue.TextVal && rept.value.length <= 1000))

        assertNum(365.0, eval("=DAYS(DATE(2026,1,1),DATE(2025,1,1))"))
        assertNum(2.0, eval("=DATEDIF(DATE(2024,1,15),DATE(2026,3,15),\"Y\")"))
    }

    @Test
    fun `detects circular cell references`() {
        val grid = MapGrid(mapOf("A1" to "=B1+1", "B1" to "=A1+1"))
        val res = SpreadsheetFormulaEngine.evaluateCell(parseCellRef("A1")!!, grid)
        assertEquals(SheetValue.ErrorVal("#CIRC!"), res)
    }

    @Test
    fun `handles extreme edge cases without crashing or returning NaN`() {
        assertEquals(SheetValue.TextVal("Sync"), eval("=MID(\"CardSync\",5,2147483647)"))
        assertEquals(SheetValue.TextVal("CardX"), eval("=REPLACE(\"CardSync\",5,2147483647,\"X\")"))
        assertEquals(SheetValue.ErrorVal("#NUM!"), eval("=RATE(0,100,-1000)"))
        assertEquals(SheetValue.ErrorVal("#NUM!"), eval("=RATE(10,0,0,0,0,-1)"))
        assertEquals(SheetValue.ErrorVal("#VALUE!"), eval("=MID(\"CardSync\",-5,2)"))
        val randMax = eval("=RANDBETWEEN(2147483647,2147483647)")
        assertNum(2147483647.0, randMax)
        val clampedDate = eval("=YEAR(999999999)")
        assertTrue(clampedDate is SheetValue.NumberVal)
    }
}
