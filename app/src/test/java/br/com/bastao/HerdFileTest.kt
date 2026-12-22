package br.com.bastao

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HerdFileTest {
    private val file = Envelope.wrap("rebanho-para-o-celular", JSONObject("""{"gerado_em":"2026-12-22 10:00:00",
        "fazendas":[{"id":1,"nome":"Boa Vista"}],
        "animais":[{"id":7,"chip":"076000012345678","visual":"V-AMARELO-0123","marca_fogo":"","nome":"Mimosa",
        "sexo":"F","categoria":"Vaca","raca":"","fazenda_id":1,"lote":"A","pasto":"","situacao":"vendido"},
        {"id":8,"fazenda_id":""}]}"""))

    @Test
    fun `le fazendas e animais`() {
        val herd = HerdFile.parse("\uFEFF$file")
        assertEquals(listOf(Farm(1, "Boa Vista")), herd.farms)
        val animal = Animal(7, "076000012345678", "V-AMARELO-0123", "", "Mimosa", "Vaca", 1, "A", "", "vendido")
        assertEquals(listOf(animal, Animal(8)), herd.animals)
    }

    private fun problem(text: String) = assertThrows(RejectedFile::class.java) { HerdFile.parse(text) }.problem

    @Test
    fun `recusa outros arquivos`() {
        assertEquals(FileProblem.NOT_OURS, problem("chip;lido_em"))
        assertEquals(FileProblem.NOT_OURS, problem(file.replace("rebanho-para-o-celular", "celular-para-o-computador")))
        assertEquals(FileProblem.OLD_PROGRAM, problem(file.replace("\"versao\": 2", "\"versao\": 1")))
        assertEquals(FileProblem.NEWER_PROGRAM, problem(file.replace("\"versao\": 2", "\"versao\": 3")))
        assertEquals(FileProblem.CORRUPTED, problem(file.take(300)))
        assertEquals(FileProblem.CORRUPTED, problem(file.replace("Boa Vista", "Boa Vesta")))
    }

    @Test
    fun `nenhum byte trocado muda os dados`() {
        val bytes = file.toByteArray()
        val original = HerdFile.parse(file)
        var rejected = 0
        for (i in bytes.indices) {
            val changed = bytes.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            try {
                // Um espaço trocado fora do conteúdo não faz diferença.
                assertEquals(original, HerdFile.parse(changed.decodeToString()))
            } catch (_: RejectedFile) {
                rejected++
            }
        }
        assertTrue(rejected > bytes.size * 9 / 10)
    }

    // O mesmo vetor está em testes/test_celular.py, no programa do computador.
    @Test
    fun `conta igual a do computador`() = assertEquals(
        "0eda766d4c5dc8d2ce0b37d520dc82d2820b419c65c1559107637ba0842a7fff",
        Envelope.checksum("teste", 2, "{\"nome\":\"São João\"}")
    )
}
