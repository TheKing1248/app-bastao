package br.com.bastao

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/** As mesmas contas de testes/test_venda.py, no computador. */
class SaleTest {
    private fun price(kind: PriceKind, text: String, percent: String = "") = checkNotNull(SalePrice.parse(kind, text, percent))
    private fun kg(text: String) = BigDecimal(text)
    private fun item(id: Long, kg: String) = SaleItem(id, id, "", "V-AMARELO-$id", "", kg, true, 0)

    @Test fun precoVaiEVolta() {
        assertEquals("arroba:32000:50", price(PriceKind.ARROBA, "R$ 320,00").stored)
        assertEquals("arroba:32000:52.5", price(PriceKind.ARROBA, "320", "52,5%").stored)
        assertEquals("cabeca:350000", price(PriceKind.HEAD, "3.500").stored)
        assertEquals("kg:1050", price(PriceKind.KG, "10,5").stored)
        for (stored in listOf("arroba:32000:52.5", "kg:1050", "cabeca:350000")) assertEquals(stored, SalePrice.open(stored)?.stored)
        assertNull(SalePrice.open(""))
        assertNull(SalePrice.parse(PriceKind.KG, " ", ""))
        assertEquals("R$ 320,00 a arroba (52,5%)", SalePrice.open("arroba:32000:52.5")?.short)
    }

    @Test fun precoErradoERecusado() {
        for (bad in listOf("0", "abc", "1,234", "-5")) assertThrows(HandlingRefused::class.java) { price(PriceKind.KG, bad) }
        for (bad in listOf("39", "71", "x")) assertThrows(HandlingRefused::class.java) { price(PriceKind.ARROBA, "320", bad) }
    }

    @Test fun contaDeCadaAnimal() {
        assertEquals(429333L, price(PriceKind.ARROBA, "320").valueOf(kg("402.5")))
        assertEquals(422625L, price(PriceKind.KG, "10,50").valueOf(kg("402.5")))
        assertEquals(350000L, price(PriceKind.HEAD, "3500").valueOf(null))
        assertNull(price(PriceKind.KG, "10").valueOf(null))
        assertEquals("R$ 1.234.567,08", SalePrice.money(123456708))
    }

    @Test fun totalEASomaDosArredondados() {
        val sum = SaleSummary(listOf(item(1, "401"), item(2, "401"), item(3, "")), price(PriceKind.ARROBA, "320"))
        assertEquals(2 * 427733L, sum.value)
        assertEquals(3, sum.animals)
        assertEquals(1, sum.unweighed)
        assertEquals("802", SaleWeight.show(sum.kg))
        assertEquals("401", SaleWeight.show(checkNotNull(sum.average)))
        assertNull(SaleSummary(listOf(item(1, "401")), null).value)
    }

    @Test fun pesoDigitado() {
        assertEquals("402,5", SaleWeight.parse(" 402.50 kg"))
        assertEquals("400", SaleWeight.parse("400"))
        for (bad in listOf("19", "2001", "", "4o2", "1.234,5")) assertThrows(HandlingRefused::class.java) { SaleWeight.parse(bad) }
        assertEquals("402,5", HandlingRules.checkedWeight("402,5"))
        assertEquals("1.234,5", SaleWeight.show(kg("1234.50")))
    }

    @Test fun vendaNoArquivo() {
        val sale = Sale(1, "abc", Farm(-1, "Sul"), "Zé", price(PriceKind.KG, "10"), 0, "", "", 1000, 2000)
        val text = TransferFile.forComputer(emptyList(), emptyList(), emptyList(), 0, sales = listOf(sale to listOf(
            SaleItem(1, 7, "982000000000001", "", "", "402,5", true, 1500), SaleItem(2, -3, "", "", "77", "", false, 1600)
        )))
        val sent = Envelope.open(TransferFile.FORMAT, text).getJSONArray("vendas").getJSONObject(0)
        assertEquals("kg:1000", sent.getString("preco"))
        assertTrue(sent.getBoolean("fazenda_nova"))
        assertFalse(sent.has("fazenda_numero"))
        val (first, second) = List(2) { sent.getJSONArray("animais").getJSONObject(it) }
        assertEquals(7L, first.getLong("animal"))
        assertEquals("402,5", first.getString("kg"))
        assertTrue(first.getBoolean("da_balanca"))
        assertFalse(second.has("animal") || second.has("kg") || second.has("da_balanca"))
        assertEquals("77", second.getString("marca_fogo"))
        assertTrue(JSONObject(text).length() > 0)
    }

    @Test fun pesagemSemNumero() {
        val items = listOf("180", "202,5", "150").mapIndexed { i, kg -> WeighingItem(i + 1L, i + 1, kg, i != 1, 1000L + i) }
        val sum = WeighingSummary(items)
        assertEquals("3 532,5 177,5", "${sum.animals} ${SaleWeight.show(sum.kg)} ${SaleWeight.show(checkNotNull(sum.average))}")
        assertNull(WeighingSummary(emptyList()).average)
        val text = TransferFile.forComputer(emptyList(), emptyList(), emptyList(), 0, weighings = listOf(Weighing(1, "abc", "", 1000, 2000) to items.reversed()))
        val sent = Envelope.open(TransferFile.FORMAT, text).getJSONArray("pesagens").getJSONObject(0)
        assertFalse(sent.has("nome"))
        val weights = List(3) { sent.getJSONArray("pesos").getJSONObject(it) }
        assertEquals(listOf("180", "202,5", "150"), weights.map { it.getString("kg") })
        assertEquals(listOf(true, false, true), weights.map { it.optBoolean("da_balanca") })
    }
}
