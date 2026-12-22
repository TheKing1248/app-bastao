package br.com.bastao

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
    val label: Label get() = Label.of(visual, brand, chip).let { if (it.number.isEmpty()) Label("Animal nº", "$id") else it }

    companion object {
        const val IN_HERD = "rebanho"
    }
}

data class Herd(val farms: List<Farm>, val animals: List<Animal>)

/** Arquivo que o programa do computador gera em "Levar o rebanho para o celular". */
object HerdFile {
    private const val FORMAT = "rebanho-para-o-celular"

    /** Lança [RejectedFile] se o arquivo não é o do rebanho ou não chegou inteiro. */
    fun parse(text: String): Herd = read(Envelope.open(FORMAT, text))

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
