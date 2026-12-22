package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferFileTest {
    private val raw = "UFDXB    901 025000195597*BBC5"
    private fun row(batch: String = "Lote 1", info: TagInfo = TagInfo()) =
        ExportRow(batch, Reading(1, Tag("901025000195597"), 1_000_000_000_000L, "FDXB", raw, info))
    private fun lines(vararg rows: ExportRow) = TransferFile.build(rows.toList()).split("\r\n")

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
}
