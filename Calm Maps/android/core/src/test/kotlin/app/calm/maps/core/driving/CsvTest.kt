package app.calm.maps.core.driving

import kotlin.test.Test
import kotlin.test.assertEquals

class CsvTest {

    @Test
    fun readsPlainAndQuotedFields() {
        val text = "a,b,c\n1,\"Hume Highway, between A and B\",3\n"
        assertEquals(
            listOf(listOf("a", "b", "c"), listOf("1", "Hume Highway, between A and B", "3")),
            parseCsv(text),
        )
    }

    @Test
    fun handlesEscapedQuotesCrlfBomAndEmptyFields() {
        val text = "\uFEFFname,note\r\n\"O\"\"Riordan St\",\r\n,x\r\n"
        assertEquals(
            listOf(listOf("name", "note"), listOf("O\"Riordan St", ""), listOf("", "x")),
            parseCsv(text),
        )
    }

    @Test
    fun keepsLineBreaksInsideQuotes() {
        assertEquals(listOf(listOf("a\nb", "c")), parseCsv("\"a\nb\",c"))
    }

    @Test
    fun skipsBlankLines() {
        assertEquals(listOf(listOf("a"), listOf("b")), parseCsv("a\n\nb\n\n"))
    }
}
