package br.com.bastao

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InputStream

class ComputerFileTest {
    private val file = Envelope.wrap("rebanho-para-o-celular", JSONObject("""{"gerado_em":"2026-12-22 10:00:00",
        "fazendas":[{"id":1,"nome":"Boa Vista"}],
        "animais":[{"id":7,"chip":"076000012345678","visual":"V-AMARELO-0123","marca_fogo":"","nome":"Mimosa",
        "sexo":"F","categoria":"Vaca","raca":"Nelore","nascimento":"03/2024","atualizado_em":"2026-12-20 08:00:00","fazenda_id":1,"lote":"A","pasto":"","situacao":"vendido"},
        {"id":8,"fazenda_id":""}],
        "brincos":[{"tag":"V-AZUL-9","numero_visual":"9","descricao":"Mimosa","lote":"L1","local":"Sede","observacao":"",
        "status":"ativo","atualizado_em":"2026-12-22 09:00:00"}],
        "sessoes_recebidas":[{"modo":"saida","inicio":"2026-12-21 08:00:05"}],
        "contagens_recebidas":[{"nome":"Balanço","inicio":"2026-12-21 08:00:05"}],
        "manejos_recebidos":["aa"],"iatfs":[{"chave":"bb","nome":"IATF 1","dias":[0,8,10],"d0":"2026-12-14","etapas":{"0":[7,8],"8":[7],"10":[]}}],
        "manejos_do_animal":{"7":[{"data":"2026-12-14","texto":"IATF D0"}]},
        "sugestoes":{"produtos":{"vacina":["Raiva"]},"doses":["5 ml"],"motivos":[],"nomes":[],"semens":[],"inseminadores":[]},
        "edicoes_recebidas":["cc"],"divergencias":2,"conjuntos_apagados":["dd"],
        "conjuntos":[{"chave":"ee","nome":"Compra","itens":[{"tipo":"lugar","nome":"Dez"},{"tipo":"iatf","dia":8,"dias":[0,8,10]}]}],
        "pontos":[{"chave":"ff","tipo":"Porteira","observacao":"","fazenda":"Boa Vista","latitude":-15.8005,"longitude":-47.8612,"precisao":4,
        "marcado_em":"2026-12-22 07:00:00"}],"pontos_apagados":["gg"]}"""))

    @Test
    fun `le fazendas e animais`() {
        val herd = ComputerFile.parse("\uFEFF$file").herd
        assertEquals(listOf(Farm(1, "Boa Vista")), herd.farms)
        val animal = Animal(7, "076000012345678", "V-AMARELO-0123", "", "Mimosa", "Vaca", 1, "A", "", "vendido", "F", "Nelore", "03/2024", parseDate("2026-12-20 08:00:00"))
        assertEquals(listOf(animal, Animal(8)), herd.animals)
    }

    @Test
    fun `le o estoque e o que o computador ja recebeu`() {
        val read = ComputerFile.parse(file)
        val info = TagInfo("9", "Mimosa", "Sede", "", parseDate("2026-12-22 09:00:00"))
        assertEquals(listOf(StockTag("V-AZUL-9", "ativo", "L1", info)), read.tags)
        val start = parseDate("2026-12-21 08:00:05").toSeconds()
        assertEquals(setOf("saida" to start), read.receivedSessions)
        assertEquals(setOf("Balanço" to start), read.receivedCountings)
        assertEquals(setOf("cc") to 2, read.receivedEdits to read.divergences)
    }

    @Test
    fun `le os manejos`() {
        val read = ComputerFile.parse(file)
        assertEquals(setOf("aa"), read.receivedHandlings)
        val iatf = Iatf("bb", "IATF 1", listOf(0, 8, 10), parseDay("2026-12-14"))
        assertEquals(listOf(iatf to mapOf(0 to listOf(7L, 8L), 8 to listOf(7L), 10 to emptyList())), read.iatfs)
        assertEquals(mapOf(7L to listOf(parseDay("2026-12-14") to "IATF D0")), read.history)
        assertEquals(listOf(listOf("Raiva"), listOf("5 ml"), emptyList()), listOf("produtos.vacina", "doses", "produtos.cura").map(read.suggestions::getValue))
    }

    @Test
    fun `le os manejos feitos no computador e aceita arquivo sem eles`() {
        assertEquals(null, ComputerFile.parse(file).doneHandlings)
        val root = Envelope.open("rebanho-para-o-celular", file).put("manejos_feitos", org.json.JSONArray("""[{"chave":"k1","lote":"j1",
            "tipo":"pesagem","titulo":"Pesagem","produto":"","data":"2026-12-28","fazenda":"Boa Vista","animais":[[7,"390"],[8,""]]}]"""))
        val read = ComputerFile.parse(Envelope.wrap("rebanho-para-o-celular", root)).doneHandlings!!.single()
        assertEquals(listOf("k1", "j1", "pesagem", "Pesagem", "Boa Vista"), listOf(read.key, read.job, read.type, read.title, read.farm))
        assertEquals(listOf(7L to "390", 8L to ""), read.animals)
        assertEquals(parseDay("2026-12-28"), read.date)
    }

    @Test
    fun `le as listas de manejos`() {
        val read = ComputerFile.parse(file)
        val items = listOf(Planned(HandlingType.PLACE, HandlingFields("Dez")), Planned(HandlingType.IATF, day = 8))
        assertEquals(listOf(SavedList("ee", "Compra", items)) to setOf("dd"), read.lists to read.deletedLists)
        assertEquals(items, SavedList.fromJson(SavedList.toJson(items)))
    }

    @Test
    fun `le os pontos da fazenda`() {
        val read = ComputerFile.parse(file)
        val gate = FieldPoint("ff", "Porteira", "", "Boa Vista", false, -15.8005, -47.8612, 4.0, parseDate("2026-12-22 07:00:00"), sent = true, fromComputer = true)
        assertEquals(listOf(gate) to setOf("gg"), read.points to read.deletedPoints)
    }

    private fun problem(text: String) = assertThrows(RejectedFile::class.java) { ComputerFile.parse(text) }.problem

    @Test
    fun `recusa outros arquivos`() {
        assertEquals(FileProblem.NOT_OURS, problem("chip;lido_em"))
        assertEquals(FileProblem.NOT_OURS, problem(file.replace("rebanho-para-o-celular", "celular-para-o-computador")))
        assertEquals(FileProblem.OLD_PROGRAM, problem(file.replace("\"versao\": 7", "\"versao\": 6")))
        assertEquals(FileProblem.NEWER_PROGRAM, problem(file.replace("\"versao\": 7", "\"versao\": 8")))
        assertEquals(FileProblem.CORRUPTED, problem(file.take(300)))
        assertEquals(FileProblem.CORRUPTED, problem(file.replace("Boa Vista", "Boa Vesta")))
    }

    // A soma confere, mas o conteúdo não é o combinado: antes, isto fechava o aplicativo.
    @Test
    fun `recusa arquivo conferido sem os campos`() {
        fun wrapped(content: String) = Envelope.wrap("rebanho-para-o-celular", JSONObject(content))
        assertEquals(FileProblem.CORRUPTED, problem(wrapped("{}")))
        assertEquals(FileProblem.CORRUPTED, problem(wrapped("""{"fazendas":[{"id":"x"}],"animais":[],"brincos":[],
            "sessoes_recebidas":[],"contagens_recebidas":[]}""")))
        assertEquals(FileProblem.CORRUPTED, problem(wrapped("""{"fazendas":[3]}""")))
        val text = "não é JSON"
        val envelope = JSONObject().put("formato", "rebanho-para-o-celular").put("versao", Envelope.VERSION)
            .put("conteudo", text).put("sha256", Envelope.checksum("rebanho-para-o-celular", Envelope.VERSION, text))
        assertEquals(FileProblem.CORRUPTED, problem(envelope.toString()))
    }

    @Test
    fun `arquivo grande demais nao enche a memoria`() {
        var given = 0L
        val endless = object : InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, off: Int, len: Int) = len.also { given += it }
        }
        assertThrows(IOException::class.java) { endless.readFile() }
        assertTrue(given < MAX_FILE_BYTES + 100_000)
        assertEquals("ok", "ok".byteInputStream().readFile().decodeToString())
    }

    @Test
    fun `nenhum byte trocado muda os dados`() {
        val bytes = file.toByteArray()
        val original = ComputerFile.parse(file).herd
        var rejected = 0
        for (i in bytes.indices) {
            val changed = bytes.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            try {
                // Um espaço trocado fora do conteúdo não faz diferença.
                assertEquals(original, ComputerFile.parse(changed.decodeToString()).herd)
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
