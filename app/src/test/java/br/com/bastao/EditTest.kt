package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditTest {
    private val none = Edit.none(listOf("a", "b", "c"))

    @Test fun `so guarda o que mudou e o valor de antes`() {
        val edit = none.next(shown = listOf("9", "", "Sede"), typed = listOf("9", "Mansa", "Curral"), now = 5)!!
        assertEquals(listOf("", "Mansa", "Curral"), edit.changed)
        assertEquals(listOf("", "", "Sede"), edit.before)
        assertEquals(5L, edit.changedAt)
    }

    @Test fun `editar de novo mantem o valor que era do computador`() {
        val first = none.next(listOf("", "", "Sede"), listOf("", "", "Curral"), 5)!!
        val second = first.next(listOf("", "", "Curral"), listOf("7", "", "Pasto"), 6)!!
        assertEquals(listOf("7", "", "Pasto"), second.changed)
        assertEquals(listOf("", "", "Sede"), second.before)
        assertNotEquals("a primeira pode já ter chegado ao computador", first.key, second.key)
        assertEquals(second.changed, second.next(listOf("7", "", "Pasto"), listOf("7", "", "Pasto"), 7)!!.changed)
    }

    @Test fun `campo apagado nao vai para o computador`() {
        val edit = none.next(listOf("", "", "Sede"), listOf("", "", "Curral"), 5)!!
        assertNull(edit.next(listOf("", "", "Curral"), listOf("", "", ""), 6))
        assertNull(none.next(listOf("9", "", ""), listOf("", "", ""), 6))
    }

    @Test fun `vai e volta do banco`() {
        val values = listOf("", "São \"João\"", "a,b")
        assertEquals(values, Edit.unpack(Edit.pack(values)))
        assertEquals(32, Edit.newKey().length)
    }
}
