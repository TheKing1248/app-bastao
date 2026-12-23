package br.com.bastao

import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Um manejo por fazer: o que se escreve ao começar, ou um item de uma lista guardada. */
data class Planned(
    val type: HandlingType,
    val fields: HandlingFields = HandlingFields(),
    /** Nula numa IATF nova, e sempre nula numa lista guardada, que só diz a etapa. */
    val iatf: Iatf? = null,
    val day: Int = 0,
    val days: List<Int> = HandlingRules.parseDays(HandlingRules.DEFAULT_DAYS),
) {
    val title get() = HandlingRules.title(type, fields, day)

    /** O que faz dois itens serem o mesmo manejo. */
    fun identity(): List<String> =
        listOf(type.key, if (type == HandlingType.IATF) "$day" else "") +
            listOf(fields.name, fields.product, fields.dose, fields.reason).map { it.lowercase() }
}

/** Os manejos que são feitos de uma vez, como "Compra de gado". O [key] é o mesmo nos dois programas. */
data class SavedList(val key: String, val name: String, val items: List<Planned>) {
    val titles get() = items.joinToString(" + ") { it.title }
    val title get() = name.ifEmpty { titles }
    val iatf get() = items.firstOrNull { it.type == HandlingType.IATF }

    fun identity() = identityOf(items)

    companion object {
        /** A ordem dos manejos não importa. */
        fun identityOf(items: List<Planned>): Set<List<String>> = items.map { it.identity() }.toSet()

        /** A diferença para a lista [base], como "Compra de gado sem Vacina Raiva + Pesagem", se for mais curta que a lista toda. */
        fun shortName(items: List<Planned>, base: SavedList?): String {
            val full = items.joinToString(" + ") { it.title }
            if (base == null) return full
            val here = identityOf(items)
            val without = base.items.filter { it.identity() !in here }.joinToString(" e ") { it.title }
            val with = items.filter { it.identity() !in base.identity() }.joinToString("") { " + ${it.title}" }
            val short = base.name + (if (without.isEmpty()) "" else " sem $without") + with
            return if (short.length < full.length) short else full
        }

        fun toJson(items: List<Planned>) = JSONArray(items.map { i ->
            JSONObject().put("tipo", i.type.key).apply {
                val f = i.fields
                for ((name, value) in listOf("nome" to f.name, "produto" to f.product, "dose" to f.dose, "motivo" to f.reason)) {
                    if (value.isNotEmpty()) put(name, value)
                }
                if (i.type == HandlingType.IATF) put("dia", i.day).put("dias", JSONArray(i.days))
            }
        })

        fun fromJson(items: JSONArray): List<Planned> = List(items.length()) { n ->
            val i = items.getJSONObject(n)
            val type = HandlingType.of(i.getString("tipo")) ?: throw JSONException("manejo desconhecido")
            val fields = HandlingFields(i.optString("nome"), i.optString("produto"), i.optString("dose"), i.optString("motivo"))
            if (type != HandlingType.IATF) Planned(type, fields)
            else Planned(type, fields, day = i.getInt("dia"), days = i.getJSONArray("dias").let { d -> List(d.length(), d::getInt) })
        }
    }
}

/**
 * As listas guardadas. Uma lista nunca muda: alterar é apagar e criar outra, para não haver conflito com o computador.
 * A apagada continua aqui, marcada, até ele confirmar.
 */
class ListStore(private val helper: Database) {

    /** As que têm nome primeiro e, entre elas, a mais nova. */
    fun all(): List<SavedList> = lists("deleted = 0 ORDER BY name = '', rowid DESC")

    private fun lists(where: String) = helper.query("SELECT key, name, items FROM saved_list WHERE $where") {
        SavedList(it.getString(0), it.getString(1), SavedList.fromJson(JSONArray(it.getString(2))))
    }

    /** O que o computador ainda não tem: as novas e as chaves das apagadas. */
    fun toSend(): Pair<List<SavedList>, List<String>> =
        lists("deleted = 0 AND from_computer = 0 ORDER BY rowid") to
            helper.query("SELECT key FROM saved_list WHERE deleted = 1") { it.getString(0) }

    /** Lança [HandlingRefused] se a lista não serve. [instead] é a que está sendo alterada. */
    fun save(name: String, items: List<Planned>, instead: SavedList? = null): SavedList {
        if (items.isEmpty()) throw HandlingRefused("Escolha pelo menos um manejo.")
        if (items.count { it.type == HandlingType.IATF } > 1) throw HandlingRefused("A lista só pode ter uma etapa de IATF.")
        if (SavedList.identityOf(items).size < items.size) throw HandlingRefused("O mesmo manejo está duas vezes na lista.")
        val clean = name.trim().replace(Regex("\\s+"), " ")
        if (clean.isNotEmpty() && all().any { it.key != instead?.key && it.name.equals(clean, ignoreCase = true) }) {
            throw HandlingRefused("Já há uma lista chamada “$clean”.")
        }
        val list = SavedList(Edit.newKey(), clean, items)
        helper.transaction { db ->
            instead?.let { delete(it) }
            insert(db, list, fromComputer = false)
        }
        return list
    }

    /** As usadas num trabalho que terminou, se ainda não há uma igual. */
    fun saveUsed(used: List<List<Planned>>) {
        for (items in used) if (items.size > 1 && all().none { it.identity() == SavedList.identityOf(items) }) save("", items)
    }

    fun delete(list: SavedList) {
        helper.writableDatabase.update("saved_list", values("deleted" to true), "key = ?", arrayOf(list.key))
    }

    /** As do computador substituem as de antes. As feitas aqui ficam até aparecerem lá, ou ele dizer que não as quer. */
    fun replace(db: SQLiteDatabase, file: ComputerFile) {
        val deletedHere = toSend().second.toSet()
        db.delete("saved_list", "from_computer = 1 AND deleted = 0", null)
        for (key in file.deletedLists) db.delete("saved_list", "key = ?", arrayOf(key))
        // O arquivo traz a mais nova primeiro.
        for (list in file.lists.reversed()) if (list.key !in deletedHere) insert(db, list, fromComputer = true)
    }

    private fun insert(db: SQLiteDatabase, list: SavedList, fromComputer: Boolean) {
        db.insertWithOnConflict(
            "saved_list", null, values(
                "key" to list.key, "name" to list.name, "items" to SavedList.toJson(list.items).toString(), "from_computer" to fromComputer
            ), SQLiteDatabase.CONFLICT_REPLACE
        )
    }
}
