package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvExportTest {
    @Test fun geraColunas() {
        val lines = CsvExport.build("Curral \"A\"", listOf(Reading(1, Tag("076000012345678"), 0L))).split("\r\n")
        assertEquals("\uFEFFnumero;numero_formatado;data;hora;lote", lines[0])
        assertTrue(lines[1].startsWith("076000012345678;076 000012345678;"))
        assertTrue(lines[1].endsWith(";\"Curral \"\"A\"\"\""))
    }

    @Test fun nomeDoLoteNaoViraFormula() =
        assertTrue(CsvExport.build("=1+1", listOf(Reading(1, Tag("076000012345678"), 0L))).contains("\"'=1+1\""))
}
