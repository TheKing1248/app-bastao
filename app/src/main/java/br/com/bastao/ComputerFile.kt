package br.com.bastao

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** O arquivo que o programa do computador gera em "Levar o rebanho". */
class ComputerFile(
    val herd: Herd,
    val tags: List<StockTag>,
    /** O que o computador já recebeu do celular: (modo, início em segundos). */
    val receivedSessions: Set<Pair<String, Long>>,
    /** (nome, início em segundos). */
    val receivedCountings: Set<Pair<String, Long>>,
    /** As chaves dos manejos que o computador tem. */
    val receivedHandlings: Set<String> = emptySet(),
    /** As IATFs em andamento, com os animais que passaram em cada etapa. */
    val iatfs: List<Pair<Iatf, Map<Int, List<Long>>>> = emptyList(),
    /** Os últimos manejos de cada animal: dia e texto. */
    val history: Map<Long, List<Pair<Long, String>>> = emptyMap(),
    /** O que já foi escrito em cada campo: "doses", "produtos.vacina". */
    val suggestions: Map<String, List<String>> = emptyMap(),
    /** As chaves das edições que o computador tem, já aplicadas ou à espera de uma escolha. */
    val receivedEdits: Set<String> = emptySet(),
    /** Quantas diferenças entre os dois ainda esperam uma escolha no computador. */
    val divergences: Int = 0,
    /** As listas de manejos guardadas no computador, a mais nova primeiro. */
    val lists: List<SavedList> = emptyList(),
    /** As que foram apagadas lá, ou que ele não quis. */
    val deletedLists: Set<String> = emptySet(),
    /** Os pontos da fazenda que estão no computador. */
    val points: List<FieldPoint> = emptyList(),
    val deletedPoints: Set<String> = emptySet(),
    /** As chaves das vendas que o computador tem. */
    val receivedSales: Set<String> = emptySet(),
    /** As chaves das pesagens sem número que o computador tem. */
    val receivedWeighings: Set<String> = emptySet(),
    /** Todos os manejos que o computador tem, para o Histórico. Nulo: o programa de lá é anterior a isto. */
    val doneHandlings: List<ComputerHandling>? = null,
) {
    companion object {
        private const val FORMAT = "rebanho-para-o-celular"

        /** Lança [RejectedFile] se o arquivo não é este ou não chegou inteiro. */
        fun parse(text: String): ComputerFile = try {
            read(Envelope.open(FORMAT, text))
        } catch (_: JSONException) { // falta um campo ou ele não é do tipo certo
            throw RejectedFile(FileProblem.CORRUPTED)
        } catch (_: NumberFormatException) {
            throw RejectedFile(FileProblem.CORRUPTED)
        }

        private fun read(root: JSONObject) =
            ComputerFile(
                Herd(
                    root.list("fazendas") { Farm(it.getLong("id"), it.getString("nome")) }.distinctBy { it.id },
                    root.list("animais", ::animal).distinctBy { it.id }
                ),
                root.list("brincos", ::tag).distinctBy { it.key },
                root.list("sessoes_recebidas") { it.getString("modo") to parseDate(it.getString("inicio")).toSeconds() }.toSet(),
                root.list("contagens_recebidas") { it.getString("nome") to parseDate(it.getString("inicio")).toSeconds() }.toSet(),
                root.getJSONArray("manejos_recebidos").strings().toSet(),
                root.list("iatfs", ::iatf),
                root.getJSONObject("manejos_do_animal").let { all ->
                    all.keys().asSequence().associate { id ->
                        id.toLong() to all.list(id) { parseDay(it.getString("data")) to it.getString("texto") }
                    }
                },
                suggestions(root.getJSONObject("sugestoes")),
                root.getJSONArray("edicoes_recebidas").strings().toSet(),
                root.getInt("divergencias"),
                root.list("conjuntos") { SavedList(it.getString("chave"), it.optString("nome"), SavedList.fromJson(it.getJSONArray("itens"))) },
                root.getJSONArray("conjuntos_apagados").strings().toSet(),
                root.list("pontos", ::point),
                root.getJSONArray("pontos_apagados").strings().toSet(),
                // Um programa do computador anterior à venda não manda este campo: as vendas daqui continuam à espera.
                root.optJSONArray("vendas_recebidas")?.strings().orEmpty().toSet(),
                root.optJSONArray("pesagens_recebidas")?.strings().orEmpty().toSet(),
                // Um programa do computador anterior ao Histórico não manda este campo: o celular mostra só o que foi feito nele.
                root.optJSONArray("manejos_feitos")?.let { all -> List(all.length()) { doneHandling(all.getJSONObject(it)) } },
            )

        private fun doneHandling(m: JSONObject) = ComputerHandling(
            m.getString("chave"), m.optString("lote"), m.getString("tipo"), m.getString("titulo"), m.optString("produto"),
            parseDay(m.getString("data")), m.optString("fazenda"),
            m.getJSONArray("animais").let { all -> List(all.length()) { all.getJSONArray(it).let { a -> a.getLong(0) to a.optString(1) } } }
        )

        private fun animal(a: JSONObject) = Animal(
            a.getLong("id"), a.optString("chip"), a.optString("visual"), a.optString("marca_fogo"),
            a.optString("nome"), a.optString("categoria"), a.optLong("fazenda_id"), a.optString("lote"),
            a.optString("pasto"), a.optString("situacao", Animal.IN_HERD),
            a.optString("sexo"), a.optString("raca"), a.optString("nascimento"), parseDate(a.optString("atualizado_em"))
        )

        private fun point(p: JSONObject) = FieldPoint(
            p.getString("chave"), p.getString("tipo"), p.optString("observacao"), p.optString("fazenda"), false, p.getDouble("latitude"),
            p.getDouble("longitude"), p.getDouble("precisao"), parseDate(p.getString("marcado_em")), sent = true, fromComputer = true
        )

        private fun iatf(i: JSONObject): Pair<Iatf, Map<Int, List<Long>>> {
            val days = i.getJSONArray("dias").let { d -> List(d.length(), d::getInt) }
            if (days.isEmpty()) throw JSONException("IATF sem etapas")
            val stages = i.getJSONObject("etapas")
            return Iatf(i.getString("chave"), i.getString("nome"), days, parseDay(i.getString("d0"))) to
                days.associateWith { day -> stages.optJSONArray("$day")?.let { a -> List(a.length(), a::getLong) }.orEmpty() }
        }

        private fun suggestions(s: JSONObject): Map<String, List<String>> = buildMap {
            for (field in SuggestedField.entries) {
                if (field != SuggestedField.PRODUCT) put(field.key, s.optJSONArray(field.key)?.strings().orEmpty())
            }
            val products = s.optJSONObject(SuggestedField.PRODUCT.key) ?: return@buildMap
            for (type in HandlingType.entries) {
                put("${SuggestedField.PRODUCT.key}.${type.key}", products.optJSONArray(type.key)?.strings().orEmpty())
            }
        }

        private fun JSONArray.strings() = List(length(), ::getString)

        private fun tag(t: JSONObject) = StockTag(
            t.getString("tag"), t.getString("status"), t.optString("lote"),
            TagInfo(
                t.optString("numero_visual"), t.optString("descricao"), t.optString("local"), t.optString("observacao"),
                parseDate(t.optString("atualizado_em"))
            )
        )

        private fun <T> JSONObject.list(name: String, read: (JSONObject) -> T): List<T> {
            val array: JSONArray = getJSONArray(name)
            return List(array.length()) { read(array.getJSONObject(it)) }
        }
    }
}

/** Um manejo que está no computador: [job] junta os que foram feitos no mesmo dia de curral; [animals] é (número do animal, valor). */
class ComputerHandling(
    val key: String, val job: String, val type: String, val title: String, val product: String, val date: Long, val farm: String,
    val animals: List<Pair<Long, String>>,
)

// O formato de data do banco do computador.
private fun dateFormat() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

fun formatDate(millis: Long): String = dateFormat().format(Date(millis))

/** Zero se não é uma data. */
fun parseDate(text: String): Long = try {
    dateFormat().parse(text)?.time ?: 0
} catch (_: java.text.ParseException) {
    0
}

/** O dia de um manejo no arquivo: AAAA-MM-DD, à meia-noite daqui. */
fun parseDay(text: String): Long = parseDate("$text 00:00:00")
fun dayKey(millis: Long): String = formatDate(millis).take(10)

/** Como se lê: 22/12/2026. */
fun formatDay(millis: Long): String = SimpleDateFormat("dd/MM/yyyy", Locale.US).format(Date(millis))

fun Long.toSeconds() = this / 1000
