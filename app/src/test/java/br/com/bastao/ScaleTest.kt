package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/** As mesmas regras de testes/test_balanca.py, no computador. Nenhuma balança de verdade foi usada. */
class ScaleTest {
    private fun ScaleParser.read(text: String) = feed(text.toByteArray())
    private fun Platform.see(vararg weights: String) = weights.forEach { receive(Weight(BigDecimal(it.removePrefix("U")), !it.startsWith("U"))) }

    @Test fun leOPesoInteiroOuEmPedacos() {
        val parser = ScaleParser()
        assertEquals(listOf(Weight(BigDecimal("402.5"), true), Weight(BigDecimal("-1"), false)), parser.read("[402.5]\r\n[U-1]"))
        assertTrue(parser.read("[40").isEmpty())
        assertEquals(BigDecimal("402"), parser.read("2]").single().kg)
    }

    @Test fun naoAdivinhaOutroFormato() {
        val parser = ScaleParser()
        for (text in listOf("402.5", "402,5 kg\r\n", "\u0000\u0192\u0001", "x".repeat(500))) assertTrue(parser.read(text).isEmpty())
        assertEquals(1, parser.read("[300]").size)
    }

    @Test fun soValeDepoisDeDoisFirmes() {
        val p = Platform()
        p.see("U380", "400"); assertNull(p.firm)
        p.see("401"); assertEquals(BigDecimal("401"), p.firm)
        p.see("U402"); assertNull(p.firm)
        p.see("402", "410"); assertNull(p.firm)
    }

    @Test fun umPesoParaUmAnimal() {
        val p = Platform()
        p.see("400", "400"); p.occupy()
        p.see("400", "400"); assertNull(p.firm)
        p.see("5", "350", "350"); assertEquals(BigDecimal("350"), p.firm)
        p.occupy(); p.release(); assertNull(p.firm)
        p.see("351"); assertEquals(BigDecimal("351"), p.firm)
        p.reset(); assertNull(p.now); assertFalse(p.used)
    }

    @Test fun balancaVaziaNaoFicaOcupada() {
        val p = Platform()
        p.see("3"); p.occupy(); assertFalse(p.used)
        p.see("300", "300"); assertEquals(BigDecimal("300"), p.firm)
    }

    @Test fun registroJuntaRepetidos() {
        val log = ScaleLog { 0 }
        assertTrue(log.isEmpty)
        log.start("S3")
        log.service("serviço 180a")
        repeat(5) { log.received("ffe1", "[U1]".toByteArray()) }
        log.typed("402,5")
        val lines = log.toString().lines()
        assertEquals(4, lines.size)
        assertTrue(lines[2].endsWith("ffe1 5B 55 31 5D |[U1]|  ×5 vezes"))
        assertTrue(lines[3].endsWith("DIGITADO 402,5 kg"))
        repeat(2000) { log.received("ffe1", byteArrayOf(it.toByte())) }
        assertEquals(602, log.toString().lines().size)
        log.start("S3"); assertEquals(1, log.toString().lines().size)
    }

    @Test fun balancaNaoEBastao() {
        assertTrue(ReaderSearch.looksLikeScale("S3-123456"))
        assertTrue(ReaderSearch.looksLikeScale("Tru-Test Weigh Scale"))
        assertFalse(ReaderSearch.looksLikeReader("Datamars Weigh S3"))
        assertTrue(ReaderSearch.looksLikeReader("RFID_UART"))
        assertFalse(ReaderSearch.looksLikeScale("RFID_UART"))
    }
}
