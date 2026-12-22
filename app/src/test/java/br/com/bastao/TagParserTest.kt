package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TagParserTest {
    private fun number(line: String) = TagParser.parse(line)?.number

    // Os quatro exemplos do manual do Tru-Test XRS2: todos são o mesmo chip.
    @Test fun formatosDoManualTruTest() {
        val expected = "985155000012939"
        assertEquals(expected, number("985 155000012939"))
        assertEquals(expected, number("985155000012939"))
        assertEquals(expected, number("8000F66416B8808B"))
        assertEquals(expected, number("1000000985155000012939"))
    }

    // Linha real do bastão RFID_UART, registrada pelo programa do computador.
    @Test fun bastaoRfidUart() {
        assertEquals("901025000195597", number("UFDXB    901 025000195597*BBC5"))
        assertNull(number("UFDXB *1234567890123456"))
        assertNull(number("901 0250001955971"))
    }

    @Test fun paisComQuatroDigitos() = assertEquals("982000123456789", number("0982 000123456789"))

    @Test fun mantemZeroDoCodigoDoBrasil() = assertEquals("076000012345678", number("076000012345678"))

    @Test fun ignoraTextoEmVolta() {
        assertEquals("982000001088420", number("LA 00000 0 982 000001088420"))
        assertEquals("982000001088420", number("982000001088420;21/12/2026;14:05:33"))
        assertEquals("982000001088420", number("21/12/2026 14:05:33 982000001088420"))
    }

    @Test fun recusaOQueNaoEChip() {
        assertNull(number(""))
        assertNull(number("OK"))
        assertNull(number("98215500001293"))
        assertNull(number("000155000012939"))
        assertNull(number("985999999999999")) // maior que 38 bits
        assertNull(number("0000F66416B8808B")) // chip não marcado como animal
    }
}
