package br.com.bastao

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.GregorianCalendar

class ReaderCommandsTest {
    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()
    private val now = GregorianCalendar(2026, Calendar.DECEMBER, 22, 14, 30, 0)
    private val splitter = ResponseSplitter()

    // Os exemplos vêm da gravação do bastão real.
    @Test fun pedidos() {
        assertArrayEquals(hex("0A FF 08 20 1A 0C 16 0E 1E 00 67"), ReaderCommand.SET_CLOCK.request(now))
        assertArrayEquals(hex("0A FF 02 25 D0"), ReaderCommand.BATTERY.request(now))
    }

    /** O 0x23, que grava campos desconhecidos, não pode aparecer aqui. */
    @Test fun soExistemOsComandosConhecidos() =
        assertEquals(listOf(0x20, 0x25, 0x40, 0x42), ReaderCommand.entries.map { it.request(now)[3].toInt() })

    @Test fun leiturasGuardadas() {
        assertArrayEquals(hex("0A FF 02 40 B5"), ReaderCommand.COUNT_STORED.request(now))
        assertArrayEquals(hex("0A FF 02 42 B3"), ReaderCommand.ERASE_STORED.request(now))
        val response = hex("00 00 00 02 E1")
        assertTrue(ReaderCommand.COUNT_STORED.accepts(response))
        assertFalse(ReaderCommand.COUNT_STORED.accepts(hex("00 64")))
        assertEquals(737L, ReaderCommand.storedCount(response))
        assertEquals(4294967295L, ReaderCommand.storedCount(hex("00 FF FF FF FF")))
    }

    @Test fun respostas() {
        val clock = splitter.feed(hex("0B 00 02 00 F3")).responses.single()
        val battery = splitter.feed(hex("0B 00 03 00 64 8E")).responses.single()
        assertTrue(ReaderCommand.SET_CLOCK.accepts(clock))
        assertTrue(ReaderCommand.BATTERY.accepts(battery))
        assertEquals(100, battery[1].toInt())
        assertFalse(ReaderCommand.BATTERY.accepts(clock))
        assertFalse(ReaderCommand.SET_CLOCK.accepts(byteArrayOf(1)))
    }

    // 13% é o byte 0D, o mesmo do fim de linha.
    @Test fun respostaNoMeioDeUmaLeitura() {
        val a = splitter.feed("UFDXB    901 0250".toByteArray() + hex("0B 00 03 00"))
        val b = splitter.feed(hex("0D E5") + "00195597*BBC5\r".toByteArray())
        assertEquals("UFDXB    901 025000195597*BBC5\r", String(a.text + b.text))
        assertEquals(13, b.responses.single()[1].toInt())
    }

    @Test fun respostaComErroNaoVale() {
        assertTrue(splitter.feed(hex("0B 00 03 00 64 8F")).responses.isEmpty())
        assertEquals("901", String(splitter.feed(hex("0B 39 30 31")).text))
        splitter.feed(hex("0B 00 03"))
        splitter.reset()
        assertEquals("9", String(splitter.feed(hex("39")).text))
    }

    @Test fun temperatura() {
        assertEquals(38.5, TagParser.temperature("UFDXB    900 000000000001 38.5*0000")!!, 0.0)
        assertNull(TagParser.temperature("UFDXB    901 025000195597*BBC5"))
        assertNull(TagParser.temperature("985 155000012939 38.5"))
        assertEquals("900000000000001", TagParser.parse("UFDXB    900 000000000001 38.5*0000")!!.number)
    }
}
