package com.skeler.scanely.core.pdfeditor.form

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormScriptsTest {

    private fun shown(script: String, value: String) = FormFormat.parse(script)!!.shown(value)

    private fun field(name: String, value: String = "", calculate: String = "", format: String = "") = FormField(
        name = name,
        type = FormFieldType.TEXT,
        label = name,
        value = value,
        widgets = emptyList(),
        format = FormFormat.parse(format),
        calculation = FormCalculation.parse(calculate)
    )

    @Test
    fun `numbers are written the way the form asks`() {
        assertEquals("1,234.50", shown("AFNumber_Format(2, 0, 0, 0, \"\", true);", "1234.5"))
        assertEquals("1.234,50", shown("AFNumber_Format(2,2,0,0,\"\",false )", "1234.5"))
        assertEquals("1234,5", shown("AFNumber_Format(1, 3, 0, 0, \"\", false);", "1234.5"))
        assertEquals("($1,234.57)", shown("AFNumber_Format(2, 0, 2, 0, \"$\", true);", "-1234.567"))
        assertEquals("-12 €", shown("AFNumber_Format(0, 3, 0, 0, \" \\u20ac\", false);", "-12"))
        assertEquals("0.00", shown("AFNumber_Format(2, 0, 0, 0, \"\", false);", "-0.001"))
        assertEquals("12.5%", shown("AFPercent_Format(1, 0);", "0.125"))
    }

    @Test
    fun `words in a number field stay as typed`() {
        assertEquals("N/A", shown("AFNumber_Format(2, 0, 0, 0, \"\", true);", "N/A"))
        assertEquals("12 approx", shown("AFNumber_Format(2, 0, 0, 0, \"\", true);", "12 approx"))
        assertEquals("12 approx", storedNumber("12 approx", FormFormat.parse("AFNumber_Format(2,0,0,0,\"\",true)")))
    }

    @Test
    fun `phone, postcode and social security numbers get their marks`() {
        assertEquals("(212) 555-0100", shown("AFSpecial_Format(2);", "2125550100"))
        assertEquals("555-0100", shown("AFSpecial_Format(2);", "5550100"))
        assertEquals("123-45-6789", shown("AFSpecial_Format(3);", "123456789"))
        assertEquals("+212 6 00 00 00 00", shown("AFSpecial_Format(2);", "+212 6 00 00 00 00"))
    }

    @Test
    fun `dates follow the form's layout`() {
        assertEquals("05/03/2026", printDate("dd/mm/yyyy", 2026, 3, 5))
        assertEquals("3/5/26", printDate("m/d/yy", 2026, 3, 5))
        assertEquals("5-Mar-2026", printDate("d-mmm-yyyy", 2026, 3, 5))
        assertEquals("March 5, 2026", printDate("mmmm d, yyyy", 2026, 3, 5))
        assertEquals(FormFormat.Date("mm/dd/yy"), FormFormat.parse("AFDate_Format(2);"))
        assertEquals(FormFormat.Date("dd.mm.yyyy"), FormFormat.parse("AFDate_FormatEx(\"dd.mm.yyyy\");"))
    }

    @Test
    fun `numbers are understood as typed in any country`() {
        fun read(text: String, decimal: Char = '.') = parseNumber(text, decimal)?.let(::plain)
        assertEquals("1234.5", read("1,234.5"))
        assertEquals("1234.5", read("1.234,5"))
        assertEquals("1234567", read("1.234.567"))
        assertEquals("1234", read("1,234"))
        assertEquals("1.234", read("1,234", ','))
        assertEquals("12.5", read("12,5"))
        assertEquals("1234.5", read("1 234,50 €"))
        assertEquals("125.5", read("١٢٥٫٥"))
        assertEquals("-40", read("(40)"))
        assertNull(read("none"))
    }

    @Test
    fun `only scripts that are plain arithmetic are followed`() {
        assertNull(FormCalculation.parse(""))
        assertNull(FormCalculation.parse("this.resetForm([\"Text2\"]); event.value = 1;"))
        assertNull(FormCalculation.parse("event.value = getField(\"a\").value > 3 ? 1 : 0"))
        assertNull(FormCalculation.parse("event.value = (getField(\"a\").value + 1"))
        assertNull(FormCalculation.parse("if (x) event.value = 3;"))
        assertNull(FormFormat.parse("foo();"))
    }

    @Test
    fun `a formula keeps the usual order of arithmetic`() {
        val form = PdfForm(
            listOf(
                field("a"),
                field("b"),
                field("net", calculate = "event.value = (this.getField(\"a\").value - Number(getField('b').value)) * 0.5 + 1;"),
                field("ratio", calculate = "/** BVCALC a / b EVCALC **/event.value=whatever()")
            )
        )
        assertEquals("4", form.withTotals(mapOf("a" to "10", "b" to "4"))["net"])
        assertEquals("2.5", form.withTotals(mapOf("a" to "10", "b" to "4"))["ratio"])
        assertNull("nothing is divided by zero", form.withTotals(mapOf("a" to "10", "b" to "0"))["ratio"])
    }

    /** As in a French tax form: totals feed other totals, in the form's order and not the page's. */
    @Test
    fun `a total feeds the next one`() {
        val form = PdfForm(
            listOf(
                field("T.21", calculate = "/** BVCALC T\\.TOTREM - T\\.COTDED - N\\.10 EVCALC **/x"),
                field("N.10"),
                field("N.REM1"),
                field("N.REM2"),
                field("X.minus1", "-1"),
                field("T.TOTREM", "0", "AFSimple_Calculate(\"SUM\", new Array (\"N.REM1\", \"N.REM2\"));"),
                field("T.COTDED", calculate = "AFSimple_Calculate(\"PRD\", new Array (\"N.10\", \"X.minus1\"));")
            ),
            order = listOf("T.TOTREM", "T.COTDED", "T.21")
        )
        val values = form.withTotals(mapOf("N.REM1" to "1500.25", "N.REM2" to "99.75", "N.10" to "100"))
        assertEquals("1600", values["T.TOTREM"])
        assertEquals("-100", values["T.COTDED"])
        assertEquals("1600", values["T.21"])
    }

    @Test
    fun `only the plain rule for hiding a field is followed`() {
        val rule = "event.target.hidden = (this.getField(\"N.1\").value==\"\" && this.getField('N.2').value == '');"
        assertEquals(listOf("N.1", "N.2"), hiddenWhileEmpty(rule))
        assertEquals(emptyList<String>(), hiddenWhileEmpty(""))
        assertEquals(emptyList<String>(), hiddenWhileEmpty(rule.replace("&&", "||")))
        assertEquals(emptyList<String>(), hiddenWhileEmpty("event.target.hidden = true;"))
        assertEquals(emptyList<String>(), hiddenWhileEmpty(rule + "app.alert(1);"))
    }

    @Test
    fun `totals leave the rest alone`() {
        val sum = "AFSimple_Calculate(\"SUM\", new Array (\"n\"));"
        val form = PdfForm(listOf(field("n.1"), field("n.2", "2"), field("total", "2", sum), field("other")))

        assertEquals(emptyMap<String, String>(), form.withTotals(emptyMap()))
        assertEquals(mapOf("other" to "x"), form.withTotals(mapOf("other" to "x")))
        assertEquals("a group stands for its fields", "5", form.withTotals(mapOf("n.1" to "3"))["total"])
        assertEquals("typed by hand it stands", "9", form.withTotals(mapOf("n.1" to "3", "total" to "9"))["total"])
        assertEquals("all emptied", "", form.withTotals(mapOf("n.2" to ""))["total"])
    }
}
