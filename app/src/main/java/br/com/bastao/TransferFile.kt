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
        sessions: List<Pair<Session, List<Reading>>>, edits: List<Pair<String, Edit>>,
        countings: List<Pair<Counting, List<CountItem>>>, now: Long,
        handlings: List<Pair<Handling, List<HandlingItem>>> = emptyList(),
        profiles: List<Pair<Animal, Edit>> = emptyList(),
        lists: Pair<List<SavedList>, List<String>> = emptyList<SavedList>() to emptyList(),
        points: List<FieldPoint> = emptyList(),
        sales: List<Pair<Sale, List<SaleItem>>> = emptyList(),
        weighings: List<Pair<Weighing, List<WeighingItem>>> = emptyList()
    ): String = Envelope.wrap(
        FORMAT, JSONObject()
            .put("gerado_em", formatDate(now))
            .put("sessoes", array(sessions) { (session, readings) -> session(session, readings) })
            .put("cadastros", array(edits) { (tag, edit) -> compact("tag" to tag).putEdit(edit, TagInfo.FIELDS) })
            .put("contagens", array(countings) { (counting, items) -> counting(counting, items) })
            .put("iatfs", array(handlings.mapNotNull { it.first.iatf }.distinctBy { it.key }) { i ->
                compact("chave" to i.key, "nome" to i.name, "d0" to dayKey(i.d0)).put("dias", JSONArray(i.days))
            })
            .put("manejos", array(handlings) { (handling, items) -> handling(handling, items) })
            .put("perfis", array(profiles) { (animal, edit) ->
                compact("chip" to animal.chip, "visual" to animal.visual, "marca_fogo" to animal.brand)
                    .putEdit(edit, Profile.FIELDS).apply { if (!animal.isLocal) put("animal", animal.id) }
            })
            .put("conjuntos", array(lists.first) { l ->
                JSONObject().put("chave", l.key).put("nome", l.name).put("itens", SavedList.toJson(l.items))
            }.apply { for (key in lists.second) put(JSONObject().put("chave", key).put("apagado", true)) })
            .put("pontos", array(points, ::point))
            .put("vendas", array(sales) { (sale, items) -> sale(sale, items) })
            .put("pesagens", array(weighings) { (weighing, items) -> weighing(weighing, items) })
    )

    /** Só os campos que mudaram. "antes" tem os mesmos campos, com o valor do computador que o celular conhecia. */
    private fun JSONObject.putEdit(edit: Edit, fields: List<String>): JSONObject {
        val before = JSONObject()
        for ((i, field) in fields.withIndex()) if (edit.changed[i].isNotEmpty()) {
            put(field, edit.changed[i])
            before.put(field, edit.before[i])
        }
        return put("chave", edit.key).put("antes", before).put("alterado_em", formatDate(edit.changedAt))
    }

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
    ).put("fazenda_nova", c.farm.isLocal).withFarmNumber(c.farm).put("itens", array(items.sortedBy { it.id }) { i ->
        compact(
            "chip" to i.chip, "visual" to i.visual, "marca_fogo" to i.brand, "lido_em" to formatDate(i.readAt),
            "resultado" to i.result.key, "detalhe" to i.detail, "linha_do_bastao" to i.rawLine
        ).apply {
            // O número de um animal cadastrado aqui não diz nada para o computador.
            if (i.isNew) put("novo", true) else put("animal", i.animalId)
        }
    })

    private fun handling(h: Handling, items: List<HandlingItem>) = compact(
        "chave" to h.key, "tipo" to h.type.key, "nome" to h.fields.name, "produto" to h.fields.product,
        "dose" to h.fields.dose, "motivo" to h.fields.reason, "semen" to h.fields.semen,
        "inseminador" to h.fields.inseminator, "observacao" to h.fields.note, "fazenda" to h.farm.name,
        "categoria" to h.category, "data" to dayKey(h.date), "inicio" to formatDate(h.startedAt),
        "fim" to formatDate(checkNotNull(h.finishedAt)), "lote" to h.job
    ).put("fazenda_nova", h.farm.isLocal).withFarmNumber(h.farm).apply {
        if (h.iatf != null) put("iatf", h.iatf.key).put("dia", h.day)
    }.put("animais", array(items.sortedBy { it.id }) { i ->
        compact(
            "chip" to i.chip, "visual" to i.visual, "marca_fogo" to i.brand, "feito_em" to formatDate(i.doneAt),
            "valor" to i.value, "linha_do_bastao" to i.rawLine
        ).apply {
            if (i.animalId > 0) put("animal", i.animalId)
            // Vazio também diz algo: o animal não tinha lote.
            if (h.type == HandlingType.PLACE && i.before != null) put("lote_antes", i.before.lot)
        }
    })

    private fun point(p: FieldPoint) = compact(
        "chave" to p.key, "tipo" to p.type, "observacao" to p.note, "fazenda" to p.farm, "marcado_em" to formatDate(p.takenAt)
    ).put("fazenda_nova", p.farmIsNew).put("latitude", p.latitude).put("longitude", p.longitude).put("precisao", p.accuracy)

    private fun sale(s: Sale, items: List<SaleItem>) = compact(
        "chave" to s.key, "fazenda" to s.farm.name, "comprador" to s.buyer, "documento" to s.document,
        "preco" to s.price?.stored.orEmpty(), "data" to dayKey(s.date), "observacao" to s.note, "inicio" to formatDate(s.startedAt),
        "fim" to formatDate(checkNotNull(s.finishedAt))
    ).put("fazenda_nova", s.farm.isLocal).withFarmNumber(s.farm).put("animais", array(items.sortedBy { it.id }) { i ->
        compact(
            "chip" to i.chip, "visual" to i.visual, "marca_fogo" to i.brand, "kg" to i.kg, "passou_em" to formatDate(i.passedAt),
            "linha_do_bastao" to i.rawLine
        ).apply {
            if (i.animalId > 0) put("animal", i.animalId)
            if (i.fromScale) put("da_balanca", true)
        }
    })

    private fun weighing(w: Weighing, items: List<WeighingItem>) = compact(
        "chave" to w.key, "nome" to w.name, "inicio" to formatDate(w.startedAt), "fim" to formatDate(checkNotNull(w.finishedAt))
    ).put("pesos", array(items.sortedBy { it.id }) { i ->
        compact("kg" to i.kg, "pesado_em" to formatDate(i.weighedAt)).apply { if (i.fromScale) put("da_balanca", true) }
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

/** O número da fazenda no computador: com ele, mudar o nome dela lá não impede de receber o que foi feito aqui. */
private fun org.json.JSONObject.withFarmNumber(farm: Farm) = apply { if (!farm.isLocal) put("fazenda_numero", farm.id) }
