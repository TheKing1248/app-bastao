package br.com.bastao

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferFileTest {
    private val raw = "UFDXB    901 025000195597*BBC5"
    private fun row(batch: String = "Lote 1", info: TagInfo = TagInfo()) =
        ExportRow(batch, Reading(1, Tag("901025000195597"), 1_000_000_000_000L, "FDXB", raw, info))
    private fun lines(vararg rows: ExportRow) = TransferFile.spreadsheet(rows.toList()).split("\r\n")

    @Test fun colunasVaziasFicamDeFora() {
        val (header, line) = lines(row())
        assertEquals("\uFEFFchip;lote;lido_em;alterado_em;tipo_chip;codigo;linha_do_bastao", header)
        assertTrue(line.startsWith("901025000195597;Lote 1;2001-09-"))
        assertTrue(line.endsWith(";FDXB;BBC5;$raw"))
    }

    @Test fun informacoesExtras() {
        val info = TagInfo("123", "Vaca \"Mimosa\"; prenhe", "Pasto 2", "linha 1\nlinha 2", 1)
        val (header, line) = lines(row(info = info), row())
        assertTrue(header.startsWith("\uFEFFchip;numero_visual;descricao;lote;local;observacao;"))
        assertTrue(line.startsWith("901025000195597;123;\"Vaca \"\"Mimosa\"\"; prenhe\";Lote 1;Pasto 2;linha 1 linha 2;"))
    }

    @Test fun textoNaoViraFormula() = assertTrue(lines(row("=1+1"))[1].startsWith("901025000195597;'=1+1;"))

    @Test fun arquivoParaOComputador() {
        val counting = Counting(1, "Balanço 2026", Farm(1, "Boa Vista"), "A", "", 1_000_000_000_000L, 1_000_000_060_000L)
        val items = listOf(
            CountItem(2, 8, "", "V-AZUL-9", "", "Azul 9", 1_000_000_060_000L, CountResult.MISSING, "", ""),
            CountItem(1, null, "901025000195597", "", "", "", 1_000_000_000_000L, CountResult.NO_ANIMAL, "", raw),
        )
        val root = JSONObject(TransferFile.forComputer(listOf(row(info = TagInfo("=1"))), listOf(counting to items), 0))
        assertEquals("celular-para-o-computador", root.getString("formato"))
        val reading = root.getJSONArray("leituras").getJSONObject(0)
        assertEquals("=1", reading.getString("numero_visual"))
        assertFalse(reading.has("observacao"))
        val count = root.getJSONArray("contagens").getJSONObject(0)
        assertEquals("Boa Vista", count.getString("fazenda"))
        val saved = count.getJSONArray("itens")
        assertEquals("sem_animal", saved.getJSONObject(0).getString("resultado"))
        assertFalse(saved.getJSONObject(0).has("animal"))
        assertEquals("V-AZUL-9", saved.getJSONObject(1).getString("visual"))
    }
}
