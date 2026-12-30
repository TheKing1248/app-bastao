package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** O Histórico: como o dia aparece, o ganho de peso, a pilha de telas e os manejos que vêm do computador. */
class PastTest {
    private val day = 86_400_000L
    private val now = parseDay("2026-12-30") + 10 * 3_600_000L

    @Test
    fun `o dia aparece do jeito que se fala`() {
        assertEquals("Hoje", PastRules.dayText(now, now))
        assertEquals("Ontem", PastRules.dayText(now - day, now))
        assertEquals("Seg 28/12", PastRules.dayText(now - 2 * day, now))
        assertEquals("18/12", PastRules.dayText(now - 12 * day, now))
        assertEquals("27/09/25", PastRules.dayText(parseDay("2025-09-27"), now))
    }

    @Test
    fun `o ganho compara as duas ultimas pesagens`() {
        val days = listOf(AnimalDay(now, listOf("390 kg"), 390.0), AnimalDay(now - 20 * day, listOf("Aftosa"), null), AnimalDay(now - 59 * day, listOf("330 kg"), 330.0))
        assertEquals("ganhou 60 kg em 59 dias", PastRules.gain(days))
        assertEquals("", PastRules.gain(days.take(2)))
        assertEquals("390 kg", PastRules.kgText(390.0))
        assertEquals("390,5 kg", PastRules.kgText(390.5))
    }

    @Test
    fun `a pilha de telas volta ao mesmo lugar`() {
        for (sheet in listOf(Sheet.History, Sheet.Job("abc", finished = true), Sheet.Job("abc", missed = true), Sheet.OfAnimal(-3)))
            assertEquals(sheet, Sheet.unpack(sheet.pack()))
        assertNull(Sheet.unpack(""))
    }
}
