package br.com.bastao

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Arquivo que leva as leituras para o Inventário de Brincos, no computador.
 *
 * É um CSV com ponto e vírgula e BOM, que também abre no Excel em português. O formato está
 * descrito em docs/DOCUMENTO_TECNICO.md; o outro lado é inventario/armazenamento/celular.py.
 */
object TransferFile {
    private class Column(val name: String, val optional: Boolean, val value: (ExportRow) -> String)

    private val COLUMNS = listOf(
        Column("chip", false) { it.reading.tag.number },
        Column("numero_visual", true) { text(it.reading.info.visualNumber) },
        Column("descricao", true) { text(it.reading.info.description) },
        Column("lote", false) { text(it.batch) },
        Column("local", true) { text(it.reading.info.place) },
        Column("observacao", true) { text(it.reading.info.note) },
        Column("lido_em", false) { date(it.reading.readAt) },
        Column("alterado_em", false) { date(maxOf(it.reading.readAt, it.reading.info.updatedAt)) },
        Column("tipo_chip", false) { it.reading.chipType },
        Column("codigo", false) { VerificationCode.received(it.reading.rawLine) },
        Column("linha_do_bastao", false) { text(it.reading.rawLine) },
    )

    fun build(rows: List<ExportRow>): String {
        // Versões antigas do programa do computador apagam o que já está cadastrado quando a
        // coluna vem vazia. Por isso uma coluna opcional sem nenhum dado fica de fora.
        val columns = COLUMNS.filter { c -> !c.optional || rows.any { c.value(it).isNotEmpty() } }
        return rows.joinToString("", prefix = "\uFEFF" + columns.joinToString(";") { it.name } + "\r\n") { row ->
            columns.joinToString(";") { quote(it.value(row)) } + "\r\n"
        }
    }

    // O mesmo formato de data do banco do computador.
    private fun date(millis: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(millis))

    /** Uma linha só, e sem deixar o Excel interpretar o texto como fórmula. */
    private fun text(value: String): String {
        val line = value.replace(Regex("\\s*[\\r\\n]+\\s*"), " ")
        return if (line.firstOrNull() in listOf('=', '+', '-', '@', '\t')) "'$line" else line
    }

    private fun quote(value: String) =
        if (value.any { it == ';' || it == '"' }) "\"" + value.replace("\"", "\"\"") + "\"" else value
}
