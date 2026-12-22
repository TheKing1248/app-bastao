package br.com.bastao

import org.json.JSONArray
import org.json.JSONObject

/**
 * O que sai do celular. O formato está em docs/DOCUMENTO_TECNICO.md; no computador, quem lê é
 * inventario/armazenamento/celular.py.
 */
object TransferFile {
    const val FORMAT = "celular-para-o-computador"

    /** O arquivo para o Inventário de Brincos: o que foi feito no campo e ele ainda não confirmou. */
    fun forComputer(
        sessions: List<Pair<Session, List<Reading>>>, edits: List<Pair<String, TagInfo>>,
        countings: List<Pair<Counting, List<CountItem>>>, now: Long
    ): String = Envelope.wrap(
        FORMAT, JSONObject()
            .put("gerado_em", formatDate(now))
            .put("sessoes", array(sessions) { (session, readings) -> session(session, readings) })
            .put("cadastros", array(edits) { (key, info) ->
                compact(
                    "tag" to key, "numero_visual" to info.visualNumber, "descricao" to info.description,
                    "local" to info.place, "observacao" to info.note, "alterado_em" to formatDate(info.updatedAt)
                )
            })
            .put("contagens", array(countings) { (counting, items) -> counting(counting, items) })
    )

    private fun session(s: Session, readings: List<Reading>) = compact(
        "modo" to s.mode.key, "nome" to s.name, "inicio" to formatDate(s.startedAt),
        "fim" to formatDate(checkNotNull(s.finishedAt))
    ).put("leituras", array(readings.sortedBy { it.id }) { r ->
        compact(
            "tag" to r.key, "lido_em" to formatDate(r.readAt), "motivo" to r.reason, "lote" to r.lot,
            "local" to r.place, "temperatura" to r.temperature?.toString().orEmpty(), "tipo_chip" to r.chipType,
            "linha_do_bastao" to r.rawLine
        )
    })

    private fun counting(c: Counting, items: List<CountItem>) = compact(
        "nome" to c.name, "fazenda" to c.farm.name, "lote" to c.lot, "responsavel" to c.responsible,
        "inicio" to formatDate(c.startedAt), "fim" to formatDate(checkNotNull(c.finishedAt))
    ).put("fazenda_nova", c.farm.isLocal).put("itens", array(items.sortedBy { it.id }) { i ->
        compact(
            "chip" to i.chip, "visual" to i.visual, "marca_fogo" to i.brand, "lido_em" to formatDate(i.readAt),
            "resultado" to i.result.key, "detalhe" to i.detail, "linha_do_bastao" to i.rawLine
        ).apply {
            // O número de um animal cadastrado aqui não diz nada para o computador.
            if (i.isNew) put("novo", true) else put("animal", i.animalId)
        }
    })

    private fun <T> array(items: List<T>, write: (T) -> JSONObject) = JSONArray(items.map(write))

    /** Campo vazio fica de fora. */
    private fun compact(vararg fields: Pair<String, String>) = JSONObject().apply {
        for ((name, value) in fields) if (value.isNotEmpty()) put(name, value)
    }

    private class Column(val name: String, val value: (Session, Reading, TagInfo) -> String)

    // As colunas chip, lido_em, alterado_em e linha_do_bastao são as que o computador usa para reconhecer
    // esta planilha e avisar que ela não é o arquivo de troca.
    private val COLUMNS = listOf(
        Column("chip") { _, r, _ -> r.key },
        Column("modo") { s, _, _ -> s.mode.key },
        Column("sessao") { s, _, _ -> s.name },
        Column("resultado") { _, r, _ -> r.result.key },
        Column("numero_visual") { _, _, i -> i.visualNumber },
        Column("descricao") { _, _, i -> i.description },
        Column("lote") { _, r, _ -> r.lot },
        Column("local") { _, r, i -> i.place.ifEmpty { r.place } },
        Column("observacao") { _, _, i -> i.note },
        Column("lido_em") { _, r, _ -> formatDate(r.readAt) },
        Column("alterado_em") { _, r, i -> formatDate(maxOf(r.readAt, i.updatedAt)) },
        Column("temperatura") { _, r, _ -> r.temperature?.toString().orEmpty() },
        Column("tipo_chip") { _, r, _ -> r.chipType },
        Column("codigo") { _, r, _ -> VerificationCode.received(r.rawLine) },
        Column("linha_do_bastao") { _, r, _ -> r.rawLine },
    )

    /** Planilha para abrir no Excel em português: ponto e vírgula e BOM. */
    fun spreadsheet(sessions: List<Pair<Session, List<Reading>>>, info: (String) -> TagInfo): String {
        val header = COLUMNS.joinToString(";", prefix = "\uFEFF", postfix = "\r\n") { it.name }
        return sessions.flatMap { (s, readings) -> readings.sortedBy { it.id }.map { s to it } }
            .joinToString("", prefix = header) { (session, reading) ->
                val extra = info(reading.key)
                COLUMNS.joinToString(";", postfix = "\r\n") { quote(text(it.value(session, reading, extra))) }
            }
    }

    /** Uma linha só, e sem deixar o Excel interpretar o texto como fórmula. */
    private fun text(value: String): String {
        val line = value.replace(Regex("\\s*[\\r\\n]+\\s*"), " ")
        return if (line.firstOrNull() in listOf('=', '+', '-', '@', '\t')) "'$line" else line
    }

    private fun quote(value: String) =
        if (value.any { it == ';' || it == '"' }) "\"" + value.replace("\"", "\"\"") + "\"" else value
}
