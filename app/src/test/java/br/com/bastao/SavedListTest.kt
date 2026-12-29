package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Os mesmos casos de testes/test_manejo_em_lote.py, no programa do computador. */
class SavedListTest {
    private val lot = Planned(HandlingType.PLACE, HandlingFields("Compra"))
    private val rabies = Planned(HandlingType.VACCINE, HandlingFields(product = "Raiva"))
    private val weighing = Planned(HandlingType.WEIGHING)
    private val purchase = SavedList("a", "Compra de gado", listOf(lot, rabies))

    @Test fun nomes() {
        assertEquals("Compra de gado", purchase.title)
        assertEquals("Lote Compra + Vacina Raiva", SavedList("b", "", purchase.items).title)
        assertEquals("Compra de gado + Pesagem", SavedList.shortName(purchase.items + weighing, purchase))
        assertEquals("Pesagem", SavedList.shortName(listOf(weighing), purchase))
        assertEquals("Lote Compra + Pesagem", SavedList.shortName(listOf(lot, weighing), null))
    }

    @Test fun aOrdemNaoImporta() {
        assertEquals(purchase.identity(), SavedList.identityOf(purchase.items.reversed()))
        assertEquals(rabies.identity(), Planned(HandlingType.VACCINE, HandlingFields(product = "raiva")).identity())
        assertNotEquals(purchase.identity(), SavedList.identityOf(listOf(lot)))
    }
}
