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
        val root = content(TransferFile.forComputer(listOf(session to listOf(reading())), listOf(chip to TagInfo("=1", updatedAt = start)), emptyList(), 0))
        val sent = root.getJSONArray("sessoes").getJSONObject(0)
        assertEquals("saida", sent.getString("modo"))
        assertFalse(sent.has("nome"))
        val first = sent.getJSONArray("leituras").getJSONObject(0)
        assertEquals(listOf(chip, "vendido", raw), listOf("tag", "motivo", "linha_do_bastao").map(first::getString))
        val edit = root.getJSONArray("cadastros").getJSONObject(0)
        assertEquals("=1", edit.getString("numero_visual"))
        assertFalse(edit.has("observacao"))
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
}
