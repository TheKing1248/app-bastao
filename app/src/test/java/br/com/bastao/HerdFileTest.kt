package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HerdFileTest {
    private val file = """{"formato":"rebanho-para-o-celular","versao":1,"gerado_em":"2026-12-22 10:00:00",
        "fazendas":[{"id":1,"nome":"Boa Vista"}],
        "animais":[{"id":7,"chip":"076000012345678","visual":"V-AMARELO-0123","marca_fogo":"","nome":"Mimosa",
        "sexo":"F","categoria":"Vaca","raca":"","fazenda_id":1,"lote":"A","pasto":"","situacao":"vendido"},
        {"id":8,"fazenda_id":""}]}"""

    @Test
    fun `le fazendas e animais`() {
        val herd = HerdFile.parse("\uFEFF$file")!!
        assertEquals(listOf(Farm(1, "Boa Vista")), herd.farms)
        val animal = Animal(7, "076000012345678", "V-AMARELO-0123", "", "Mimosa", "Vaca", 1, "A", "", "vendido")
        assertEquals(listOf(animal, Animal(8)), herd.animals)
    }

    @Test
    fun `recusa outros arquivos`() {
        assertNull(HerdFile.parse("chip;lido_em"))
        assertNull(HerdFile.parse(file.take(200)))
        assertNull(HerdFile.parse(file.replace("\"versao\":1", "\"versao\":2")))
        assertNull(HerdFile.parse(file.replace("rebanho-para-o-celular", "celular-para-o-computador")))
    }
}
