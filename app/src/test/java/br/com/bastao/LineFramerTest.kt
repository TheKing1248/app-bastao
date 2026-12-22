package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LineFramerTest {
    private val framer = LineFramer()
    private fun feed(s: String) = s.toByteArray().let { framer.feed(it, it.size) }

    @Test fun juntaPedacos() {
        assertEquals(emptyList<String>(), feed("985 1550"))
        assertEquals(listOf("985 155000012939"), feed("00012939\r\n"))
    }

    @Test fun separaVariasLeiturasNoMesmoPacote() =
        assertEquals(listOf("982000001088420", "982000001088421"), feed("982000001088420\r\n982000001088421\r"))

    @Test fun removeStxEtx() = assertEquals(listOf("982000001088420"), feed("\u0002982000001088420\u0003"))

    @Test fun semFimDeLinhaSoEntregaNumeroCompleto() {
        feed("1000000985155000")
        assertNull(framer.flushIfComplete())
        feed("012939")
        assertEquals("1000000985155000012939", framer.flushIfComplete())
        assertNull(framer.flushIfComplete())
    }

    // Sem isto, uma pausa antes do código gravaria a leitura sem conferir.
    @Test fun esperaOCodigoDeVerificacao() {
        feed("UFDXB    901 025000195597")
        assertNull(framer.flushIfComplete())
        assertEquals(listOf("UFDXB    901 025000195597*BBC5"), feed("*BBC5\r"))
    }
}
