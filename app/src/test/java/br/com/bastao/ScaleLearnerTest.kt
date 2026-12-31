package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/** As mesmas regras de testes/test_balanca_bluetooth.py, no computador. Os formatos são inventados: o da S3 não é conhecido. */
class ScaleLearnerTest {
    /** Um contador, dois bytes com o peso em décimos, um byte de situação. */
    private fun message(kg: Double, n: Int = 7, state: Int = 1) = (kg * 10).toInt().let { byteArrayOf(n.toByte(), (it and 0xff).toByte(), (it shr 8).toByte(), state.toByte()) }

    private fun teach(vararg kgs: Double, format: (Double, Int) -> ByteArray): WeightRules? {
        val learner = ScaleLearner()
        var found: WeightRules? = null
        kgs.forEachIndexed { i, kg -> learner.received("x", format(kg, i)); found = learner.typed(kg) }
        return found
    }

    @Test fun descobreComTresPesosDiferentes() {
        assertNull(teach(402.5, 351.0) { kg, n -> message(kg, n) })
        assertNull(teach(402.5, 402.0, 403.5, 402.5) { kg, n -> message(kg, n) })
        val rules = checkNotNull(teach(402.5, 351.0, 498.0) { kg, n -> message(kg, n) })
        assertEquals(BigDecimal("377.5"), rules.read("x", message(377.5, 99)))
        assertNull(rules.read("y", message(377.5)))
        assertEquals(rules.stored, WeightRules.parse(rules.stored)?.stored)
    }

    @Test fun descobreOutrosJeitosDeEscrever() {
        val text = checkNotNull(teach(402.5, 351.0, 498.0) { kg, _ -> "S3 $kg kg".toByteArray() })
        assertEquals(BigDecimal("377.5"), text.read("x", "S3 377.5 kg".toByteArray()))
        val real = checkNotNull(teach(402.5, 351.0, 498.0) { kg, _ -> java.nio.ByteBuffer.allocate(5).put(1).putFloat(kg.toFloat()).array() })
        assertEquals(BigDecimal("377.5"), real.read("x", java.nio.ByteBuffer.allocate(5).put(1).putFloat(377.5f).array()))
    }

    @Test fun umPesoDigitadoErradoNaoAtrapalha() {
        val learner = ScaleLearner()
        listOf(402.5 to 402.5, 351.0 to 351.0, 498.0 to 120.0).forEach { (sent, typed) -> learner.received("x", message(sent)); assertNull(learner.typed(typed)) }
        learner.received("x", message(444.0))
        assertNotNull(learner.typed(444.0))
        assertEquals(listOf(402.5, 351.0, 444.0), learner.proof)
    }

    @Test fun oQueNaoEPesoNaoEnsina() {
        assertNull(teach(402.5, 351.0, 498.0, 377.0, 420.0) { _, n -> byteArrayOf(1, 2, n.toByte(), 4, 5, 6) })
        val random = java.util.Random(7)
        repeat(300) { assertNull(teach(402.5, 351.0, 498.0, 377.0) { _, _ -> ByteArray(20).also(random::nextBytes) }) }
    }

    @Test fun regrasQueDiscordamNaoDaoPeso() {
        // Só com pesos abaixo de 655 kg, dois e quatro bytes em centésimos dão o mesmo; acima, discordam.
        fun grams(kg: Double) = java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt((kg * 100).toInt()).array()
        val rules = checkNotNull(teach(402.5, 351.0, 498.0) { kg, _ -> grams(kg) })
        assertEquals(BigDecimal("600.0"), rules.read("x", grams(600.0)))
        assertNull(rules.read("x", grams(700.0)))
    }

    @Test fun firmeEOQueNaoMuda() {
        var now = 0L
        val s = Settling { now }
        assertFalse(s.receive(BigDecimal(400)).stable)
        now = 1000; assertFalse(s.receive(BigDecimal(410)).stable)
        now = 2500; assertFalse(checkNotNull(s.again()).stable)
        now = 3000; assertTrue(checkNotNull(s.again()).stable)
        assertTrue(s.receive(BigDecimal("410.5")).stable)
        assertFalse(s.receive(BigDecimal("300")).stable)
        s.reset(); assertNull(s.again())
    }
}
