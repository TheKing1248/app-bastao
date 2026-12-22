package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** As mesmas regras de inventario/estoque.py, no programa do computador. */
class StockResultTest {
    private fun results(mode: Mode, known: Boolean = true) =
        listOf(null, "ativo", "vendido", "aplicado").map { StockResult.evaluate(mode, it, known) }

    @Test fun entrada() = assertEquals(
        listOf(StockResult.ADDED, StockResult.ALREADY_IN, StockResult.READDED, StockResult.ON_ANIMAL), results(Mode.ENTRY)
    )

    @Test fun saida() = assertEquals(
        listOf(StockResult.NOT_REGISTERED, StockResult.REMOVED, StockResult.ALREADY_OUT, StockResult.ON_ANIMAL), results(Mode.EXIT)
    )

    @Test fun conferencia() = assertEquals(
        listOf(StockResult.NOT_REGISTERED, StockResult.FOUND, StockResult.INACTIVE, StockResult.INACTIVE), results(Mode.CHECK)
    )

    @Test fun semOEstoqueDoComputadorSoAnota() {
        assertEquals(StockResult.NOTED, StockResult.evaluate(Mode.EXIT, null, false))
        assertEquals(StockResult.NOTED, StockResult.evaluate(Mode.CHECK, null, false))
        assertEquals(StockResult.ADDED, StockResult.evaluate(Mode.ENTRY, null, false))
    }

    @Test fun chaveDoBrincoNumerado() {
        assertEquals("V-AMARELO-01A2", NumberedTag.key("Amarelo", " 01.a-2 "))
        assertNull(NumberedTag.key("Azul", " "))
        assertNull(NumberedTag.key("Azul", "12é"))
        assertNull(NumberedTag.key("Azul", "1".repeat(21)))
        assertEquals(Label("Azul", "9", "Azul"), Label.ofTag("V-AZUL-9"))
    }
}
