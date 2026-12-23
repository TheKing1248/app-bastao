package br.com.bastao

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchLimitTest {
    private val limit = SearchLimit()
    private val end = SearchLimit.LIMIT_MS

    @Test
    fun paraDepoisDoPrazoForaDaTela() {
        assertFalse(limit.reached(false, ConnectionState.CONNECTING, 1000))
        assertFalse(limit.reached(false, ConnectionState.CONNECTING, 1000 + end - 1))
        assertTrue(limit.reached(false, ConnectionState.CONNECTING, 1000 + end))
    }

    @Test
    fun naTelaNuncaPara() {
        assertFalse(limit.reached(true, ConnectionState.CONNECTING, 0))
        assertFalse(limit.reached(true, ConnectionState.CONNECTING, 10 * end))
    }

    @Test
    fun voltarATelaOuConectarRecomecaOPrazo() {
        for ((visible, state) in listOf(true to ConnectionState.CONNECTING, false to ConnectionState.CONNECTED)) {
            limit.reached(false, ConnectionState.CONNECTING, 0)
            assertFalse(limit.reached(visible, state, end))
            assertFalse(limit.reached(false, ConnectionState.CONNECTING, end + 1))
            assertFalse(limit.reached(false, ConnectionState.CONNECTING, 2 * end))
            assertTrue(limit.reached(false, ConnectionState.CONNECTING, 2 * end + 1))
            limit.reached(true, ConnectionState.DISCONNECTED, 2 * end + 2)
        }
    }
}
