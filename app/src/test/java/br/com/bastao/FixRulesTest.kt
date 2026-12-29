package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class FixRulesTest {
    private val tap = 100_000L
    private fun fix(accuracy: Float, at: Long) = Fix(-15.8, -47.86, accuracy, at)
    private fun decide(after: Long, vararg fixes: Fix) = FixRules.decide(fixes.toList(), tap, tap + after)
    private fun saved(after: Long, vararg fixes: Fix) = (decide(after, *fixes) as? FixRules.Save)?.fix

    @Test fun precisaoBoaMarcaNaHora() {
        val good = fix(10f, tap - 1_000)
        assertSame(good, saved(0, fix(18f, tap - 2_000), good))
    }

    @Test fun posicaoDeAntesDoToqueNaoVale() {
        assertNull(saved(0, fix(3f, tap - 3_001)))
        assertNull(FixRules.best(listOf(fix(3f, tap - 3_001)), tap))
    }

    @Test fun precisaoFracaEsperaEFicaComAMelhor() {
        val best = fix(20f, tap + 4_000)
        val fixes = arrayOf(fix(48f, tap), best, fix(30f, tap + 9_000))
        assertSame(FixRules.Wait, decide(14_999, *fixes))
        assertSame(best, saved(15_000, *fixes))
    }

    @Test fun muitoRuimNuncaMarca() {
        assertSame(FixRules.Wait, decide(119_999, fix(51f, tap)))
        assertSame(FixRules.GiveUp, decide(120_000, fix(51f, tap)))
        assertSame(FixRules.GiveUp, decide(120_000))
    }

    @Test fun escreveEArredonda() {
        assertEquals(listOf("±1 m", "±4 m", "±13 m"), listOf(0.2, 4.4, 12.6).map(FixRules::describe))
        assertEquals(-15.7939871, FixRules.round(-15.79398706, 7), 0.0)
    }

    @Test fun tipoEscritoAproveitaOQueJaExiste() {
        assertEquals("Mata-burro", PointTypes.clean("  mata-burro "))
        assertEquals("Pedra grande", PointTypes.clean("pedra  GRANDE", listOf("Pedra grande")))
        assertEquals("Pedra preta", PointTypes.clean("pedra preta"))
        assertEquals("", PointTypes.clean("  "))
        assertEquals(PointTypes.MAX_TYPE, PointTypes.clean("x".repeat(60)).length)
    }
}
