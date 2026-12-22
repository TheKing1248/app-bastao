package br.com.bastao

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * O que sai do celular. O formato está em docs/DOCUMENTO_TECNICO.md; no computador, quem lê é
 * inventario/armazenamento/celular.py.
 */
object TransferFile {
    private class Column(val name: String, val value: (ExportRow) -> String)

    private val COLUMNS = listOf(
        Column("chip") { it.reading.tag.number },
        Column("numero_visual") { it.reading.info.visualNumber },
        Column("descricao") { it.reading.info.description },
        Column("lote") { it.batch },
        Column("local") { it.reading.info.place },
        Column("observacao") { it.reading.info.note },
        Column("lido_em") { date(it.reading.readAt) },
        Column("alterado_em") { date(maxOf(it.reading.readAt, it.reading.info.updatedAt)) },
        Column("temperatura") { it.reading.temperature?.toString().orEmpty() },
        Column("tipo_chip") { it.reading.chipType },
        Column("codigo") { VerificationCode.received(it.reading.rawLine) },
        Column("linha_do_bastao") { it.reading.rawLine },
    )

    /** O arquivo para o Inventário de Brincos: todas as leituras e as contagens finalizadas. */
    fun forComputer(rows: List<ExportRow>, countings: List<Pair<Counting, List<CountItem>>>, now: Long): String =
        JSONObject()
            .put("formato", "celular-para-o-computador")
            .put("versao", 1)
            .put("gerado_em", date(now))
            .put("leituras", JSONArray(rows.map { row ->
                JSONObject().apply { for (c in COLUMNS) c.value(row).let { if (it.isNotEmpty()) put(c.name, it) } }
            }))
            .put("contagens", JSONArray(countings.map { (counting, items) -> counting(counting, items) }))
            .toString(1)

    private fun counting(c: Counting, items: List<CountItem>) = JSONObject()
        .put("nome", c.name)
        .put("fazenda", c.farm.name)
        .put("lote", c.lot)
        .put("responsavel", c.responsible)
        .put("inicio", date(c.startedAt))
        .put("fim", date(checkNotNull(c.finishedAt)))
        .put("itens", JSONArray(items.sortedBy { it.id }.map { i ->
            JSONObject()
                .put("animal", i.animalId)
                .put("chip", i.chip)
                .put("visual", i.visual)
                .put("marca_fogo", i.brand)
                .put("lido_em", date(i.readAt))
                .put("resultado", i.result.key)
                .put("detalhe", i.detail)
                .put("linha_do_bastao", i.rawLine)
        }))

    /**
     * Planilha para abrir no Excel em português: ponto e vírgula e BOM. Coluna toda vazia fica de fora,
     * porque o programa do computador anterior ao celular.py apagaria o que já tem com ela.
     */
    fun spreadsheet(rows: List<ExportRow>): String {
        val columns = COLUMNS.filter { c -> c.name in REQUIRED || rows.any { c.value(it).isNotEmpty() } }
        val header = columns.joinToString(";", prefix = "\uFEFF", postfix = "\r\n") { it.name }
        return rows.joinToString("", prefix = header) { row ->
            columns.joinToString(";", postfix = "\r\n") { quote(text(it.value(row))) }
        }
    }

    private val REQUIRED = setOf("chip", "lido_em", "alterado_em", "linha_do_bastao")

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
