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
) {
    companion object {
        private const val FORMAT = "rebanho-para-o-celular"

        /** Lança [RejectedFile] se o arquivo não é este ou não chegou inteiro. */
        fun parse(text: String): ComputerFile = try {
            read(Envelope.open(FORMAT, text))
        } catch (_: JSONException) { // falta um campo ou ele não é do tipo certo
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
            )

        private fun animal(a: JSONObject) = Animal(
            a.getLong("id"), a.optString("chip"), a.optString("visual"), a.optString("marca_fogo"),
            a.optString("nome"), a.optString("categoria"), a.optLong("fazenda_id"), a.optString("lote"),
            a.optString("pasto"), a.optString("situacao", Animal.IN_HERD)
        )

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

// O formato de data do banco do computador.
private fun dateFormat() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

fun formatDate(millis: Long): String = dateFormat().format(Date(millis))

/** Zero se não é uma data. */
fun parseDate(text: String): Long = try {
    dateFormat().parse(text)?.time ?: 0
} catch (_: java.text.ParseException) {
    0
}

fun Long.toSeconds() = this / 1000
