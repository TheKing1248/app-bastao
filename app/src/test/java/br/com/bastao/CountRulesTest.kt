package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CountRulesTest {
    private val farms = mapOf(1L to "Boa Vista", 2L to "Santa Rita")
    private val animal = Animal(10, visual = "V-AMARELO-0123", farmId = 1, lot = "Lote A")

    private fun evaluate(farm: Long, lot: String, a: Animal = animal) = CountRules.evaluate(a, farm, lot, farms::get)

    @Test
    fun `mesma fazenda e lote, sem diferenciar maiusculas`() {
        assertEquals(CountResult.COUNTED to "", evaluate(1, "LOTE a"))
        assertEquals(CountResult.COUNTED to "", evaluate(1, ""))
        assertTrue(CountRules.isExpected(animal, 1, "lote A"))
    }

    @Test
    fun `os de fora dizem onde constam`() {
        assertEquals(CountResult.OTHER_LOT to "consta no lote Lote A", evaluate(1, "B"))
        assertEquals(CountResult.OTHER_LOT to "consta no lote (sem lote)", evaluate(1, "B", animal.copy(lot = "")))
        assertEquals(CountResult.OTHER_FARM to "consta em Boa Vista", evaluate(2, ""))
        assertEquals(CountResult.OTHER_FARM to "consta em (sem fazenda)", evaluate(1, "", animal.copy(farmId = 0)))
    }

    @Test
    fun `vendido ou morto nao e esperado`() {
        assertFalse(CountRules.isExpected(animal.copy(status = "vendido"), 1, ""))
        assertFalse(CountRules.isExpected(animal, 2, ""))
    }

    @Test
    fun `rotulo usa o que se le no animal`() {
        assertEquals(Label("Amarelo", "0123", "Amarelo"), animal.label)
        assertEquals("Amarelo 0123", animal.label.oneLine)
        assertEquals(Label("Marca de fogo", "77"), Animal(1, brand = "77").label)
        assertEquals(Label("901 025000", "195597"), Animal(1, chip = "901025000195597").label)
        assertEquals("Animal nº 1", Animal(1).label.oneLine)
    }
}
