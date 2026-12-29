package br.com.bastao

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferFileTest {
    private val raw = "UFDXB    901 025000195597*BBC5"
    private val chip = "901025000195597"
    private val start = 1_000_000_000_000L
    private val session = Session(1, Mode.EXIT, "", start, start + 60_000, sent = false, received = false, done = 1, total = 1)
    private fun reading(lot: String = "Lote 1") =
        Reading(1, chip, start, StockResult.REMOVED, lot, "Curral", "vendido", "FDXB", raw)

    private fun lines(reading: Reading = reading(), info: TagInfo = TagInfo()) =
        TransferFile.spreadsheet(listOf(session to listOf(reading))) { info }.split("\r\n")

    @Test fun planilha() {
        val (header, line) = lines(info = TagInfo("123", "Vaca \"Mimosa\"; prenhe", "", "linha 1\nlinha 2", 1))
        // As colunas pelas quais o computador reconhece e recusa a planilha.
        assertTrue(header.removePrefix("\uFEFF").split(";").containsAll(listOf("chip", "lido_em", "alterado_em", "linha_do_bastao")))
        assertTrue(line.startsWith("$chip;saida;;removido;123;\"Vaca \"\"Mimosa\"\"; prenhe\";Lote 1;Curral;linha 1 linha 2;2001-09-"))
        assertTrue(line.endsWith(";;FDXB;BBC5;$raw"))
    }

    @Test fun textoNaoViraFormula() = assertTrue(lines(reading("=1+1"))[1].contains(";'=1+1;"))

    private fun content(file: String): JSONObject = Envelope.open("celular-para-o-computador", file)

    @Test fun sessoesECadastros() {
        val root = content(TransferFile.forComputer(listOf(session to listOf(reading())), listOf(chip to Edit("cc", listOf("=1", "", "Sede", ""), listOf("", "", "Curral", ""), start)), emptyList(), 0))
        val sent = root.getJSONArray("sessoes").getJSONObject(0)
        assertEquals("saida", sent.getString("modo"))
        assertFalse(sent.has("nome"))
        val first = sent.getJSONArray("leituras").getJSONObject(0)
        assertEquals(listOf(chip, "vendido", raw), listOf("tag", "motivo", "linha_do_bastao").map(first::getString))
        val edit = root.getJSONArray("cadastros").getJSONObject(0)
        assertEquals("=1", edit.getString("numero_visual"))
        assertFalse(edit.has("observacao"))
        assertEquals(listOf("cc", formatDate(start)), listOf("chave", "alterado_em").map(edit::getString))
        val before = edit.getJSONObject("antes")
        assertEquals(setOf("numero_visual", "local"), before.keys().asSequence().toSet())
        assertEquals(listOf("", "Curral"), listOf("numero_visual", "local").map(before::getString))
    }

    @Test fun contagens() {
        val counting = Counting(1, "Balanço 2026", Farm(-1, "Boa Vista"), "A", "", start, start + 60_000)
        val items = listOf(
            CountItem(2, 8, "", "V-AZUL-9", "", "Azul 9", start + 60_000, CountResult.MISSING, "", ""),
            CountItem(1, null, chip, "", "", "", start, CountResult.NO_ANIMAL, "", raw),
            CountItem(3, -4, chip, "", "", "", start, CountResult.COUNTED, "", raw),
        )
        val count = content(TransferFile.forComputer(emptyList(), emptyList(), listOf(counting to items), 0))
            .getJSONArray("contagens").getJSONObject(0)
        assertEquals("Boa Vista", count.getString("fazenda"))
        assertTrue(count.getBoolean("fazenda_nova"))
        val saved = count.getJSONArray("itens")
        assertEquals("sem_animal", saved.getJSONObject(0).getString("resultado"))
        assertFalse(saved.getJSONObject(0).has("animal"))
        assertEquals("V-AZUL-9", saved.getJSONObject(1).getString("visual"))
        assertEquals(8, saved.getJSONObject(1).getInt("animal"))
        assertTrue(saved.getJSONObject(2).getBoolean("novo"))
        assertFalse(saved.getJSONObject(2).has("animal"))
    }

    @Test fun manejosEPerfis() {
        val iatf = Iatf("bb", "IATF 1", listOf(0, 8, 10), parseDay("2026-12-14"))
        val handling = Handling(
            1, "aa", HandlingType.IATF, HandlingFields(product = "P"), iatf, 8, Farm(-1, "Nova"), "Vaca", parseDay("2026-12-22"),
            start, start + 60_000, sent = false, received = false, animals = 2
        )
        val items = listOf(HandlingItem(2, 9, "", "V-AZUL-9", "", "", start, ""), HandlingItem(1, -1, chip, "", "", "", start, raw))
        val profile = Animal(-1, chip, brand = "77", sex = "F") to Edit("dd", Profile("Vaca").values, Profile("Novilha").values, start)
        val root = content(TransferFile.forComputer(emptyList(), emptyList(), emptyList(), 0, listOf(handling to items), listOf(profile)))
        assertEquals("""{"chave":"bb","nome":"IATF 1","d0":"2026-12-14","dias":[0,8,10]}""", JSONObject(root.getJSONArray("iatfs").getJSONObject(0).toString()).let { i ->
            """{"chave":"${i["chave"]}","nome":"${i["nome"]}","d0":"${i["d0"]}","dias":${i["dias"]}}""" })
        val sent = root.getJSONArray("manejos").getJSONObject(0)
        assertEquals(listOf("aa", "iatf", "bb", 8, "Nova", true, "2026-12-22"), listOf("chave", "tipo", "iatf", "dia", "fazenda", "fazenda_nova", "data").map(sent::get))
        val animals = sent.getJSONArray("animais")
        assertEquals(listOf(chip, raw), listOf("chip", "linha_do_bastao").map(animals.getJSONObject(0)::getString))
        assertFalse(animals.getJSONObject(0).has("animal"))
        assertEquals(9L, animals.getJSONObject(1).getLong("animal"))
        val edit = root.getJSONArray("perfis").getJSONObject(0)
        assertEquals(listOf(chip, "77", "Vaca"), listOf("chip", "marca_fogo", "categoria").map(edit::getString))
        assertFalse(edit.has("sexo") || edit.has("animal"))
        assertEquals("Novilha", edit.getJSONObject("antes").getString("categoria"))
    }

    @Test fun pontos() {
        val point = FieldPoint("ab", "Cocho de água", "", "Nova", true, -15.7995, -47.8612, 4.0, parseDate("2026-12-20 08:00:00"))
        val p = content(TransferFile.forComputer(emptyList(), emptyList(), emptyList(), 0, points = listOf(point))).getJSONArray("pontos").getJSONObject(0)
        assertEquals(listOf("ab", "Cocho de água", "Nova", "2026-12-20 08:00:00"), listOf("chave", "tipo", "fazenda", "marcado_em").map(p::getString))
        assertEquals(listOf(-15.7995, -47.8612, 4.0), listOf("latitude", "longitude", "precisao").map(p::getDouble))
        assertEquals(true to false, p.getBoolean("fazenda_nova") to p.has("observacao"))
    }
}
