package br.com.bastao

import org.json.JSONException
import org.json.JSONObject

data class Farm(val id: Long, val name: String)

/** Um animal do rebanho, como estava no computador quando o arquivo foi gerado. */
data class Animal(
    val id: Long,
    val chip: String = "",
    /** Chave do brinco numerado no computador: V-COR-NÚMERO. */
    val visual: String = "",
    val brand: String = "",
    val name: String = "",
    val category: String = "",
    val farmId: Long = 0,
    val lot: String = "",
    val paddock: String = "",
    val status: String = IN_HERD,
) {
    /** O que se lê no animal: o brinco numerado, a marca de fogo ou o chip. */
    val label: String
        get() = when {
            visual.isNotEmpty() -> visualLabel(visual)
            brand.isNotEmpty() -> "Marca $brand"
            chip.length == 15 -> Tag(chip).formatted
            else -> "Animal nº $id"
        }

    companion object {
        const val IN_HERD = "rebanho"

        /** V-AMARELO-0123 vira "Amarelo 0123". */
        fun visualLabel(key: String): String {
            val parts = key.split('-', limit = 3)
            if (parts.size != 3 || parts[0] != "V") return key
            return parts[1].lowercase().replaceFirstChar { it.uppercase() } + " " + parts[2]
        }
    }
}

data class Herd(val farms: List<Farm>, val animals: List<Animal>)

/** Arquivo que o programa do computador gera em "Levar o rebanho para o celular". */
object HerdFile {
    private const val FORMAT = "rebanho-para-o-celular"
    private const val VERSION = 1

    /** Devolve nulo se o texto não é um arquivo de rebanho que este app entende. */
    fun parse(text: String): Herd? = try {
        val root = JSONObject(text.removePrefix("\uFEFF"))
        if (root.getString("formato") != FORMAT || root.getInt("versao") != VERSION) null else read(root)
    } catch (_: JSONException) {
        null
    }

    private fun read(root: JSONObject): Herd {
        val farms = root.getJSONArray("fazendas").let { list ->
            List(list.length()) { i -> list.getJSONObject(i).let { Farm(it.getLong("id"), it.getString("nome")) } }
        }
        val animals = root.getJSONArray("animais").let { list ->
            List(list.length()) { i ->
                val a = list.getJSONObject(i)
                Animal(
                    a.getLong("id"), a.optString("chip"), a.optString("visual"), a.optString("marca_fogo"),
                    a.optString("nome"), a.optString("categoria"), a.optLong("fazenda_id"), a.optString("lote"),
                    a.optString("pasto"), a.optString("situacao", Animal.IN_HERD)
                )
            }
        }
        return Herd(farms.distinctBy { it.id }, animals.distinctBy { it.id })
    }
}
