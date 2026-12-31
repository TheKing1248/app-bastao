package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Test

class SignalTest {
    @Test fun degraus() {
        assertEquals(listOf(Signal.STRONG, Signal.STRONG, Signal.GOOD, Signal.GOOD, Signal.WEAK), listOf(-40, -67, -68, -80, -81).map { Signal.of(it) })
    }

    @Test fun naoFicaPulandoNoLimite() {
        assertEquals(Signal.STRONG, Signal.of(-70, Signal.STRONG))
        assertEquals(Signal.GOOD, Signal.of(-71, Signal.STRONG))
        assertEquals(Signal.GOOD, Signal.of(-65, Signal.GOOD))
        assertEquals(Signal.STRONG, Signal.of(-64, Signal.GOOD))
        assertEquals(Signal.GOOD, Signal.of(-83, Signal.GOOD))
        assertEquals(Signal.WEAK, Signal.of(-84, Signal.GOOD))
        assertEquals(Signal.WEAK, Signal.of(-78, Signal.WEAK))
        assertEquals(Signal.GOOD, Signal.of(-77, Signal.WEAK))
        assertEquals(Signal.WEAK, Signal.of(-95, Signal.STRONG))
    }
}
