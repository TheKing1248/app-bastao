package br.com.bastao

import org.json.JSONArray
import java.util.UUID

/**
 * O que foi escrito no celular sobre um brinco ou um animal e o computador ainda não confirmou.
 * Os valores seguem a ordem de [TagInfo.FIELDS] ou [Profile.FIELDS]; em [changed], vazio é o que não mudou.
 */
data class Edit(
    /** Identifica a edição nos dois programas: ela só sai daqui quando o computador devolve esta chave. */
    val key: String,
    val changed: List<String>,
    /** O valor do computador que o celular conhecia. É com ele que o computador sabe se os dois lados mudaram. */
    val before: List<String>,
    val changedAt: Long,
) {
    /**
     * Junta o que acabou de ser escrito. [shown] é o que estava na tela. Nulo se não sobrou nada para mandar.
     * A chave é nova: a anterior pode já ter chegado ao computador sem estes valores.
     */
    fun next(shown: List<String>, typed: List<String>, now: Long): Edit? {
        val fields = typed.indices.map { i ->
            when {
                typed[i].isEmpty() -> "" to ""
                typed[i] == shown[i] -> changed[i] to before[i]
                changed[i].isEmpty() -> typed[i] to shown[i]
                else -> typed[i] to before[i]
            }
        }
        if (fields.all { it.first.isEmpty() }) return null
        return Edit(newKey(), fields.map { it.first }, fields.map { it.second }, now)
    }

    companion object {
        fun none(fields: List<String>) = Edit("", fields.map { "" }, fields.map { "" }, 0)
        fun newKey() = UUID.randomUUID().toString().replace("-", "")

        /** Como [before] fica no banco. */
        fun pack(values: List<String>): String = JSONArray(values).toString()
        fun unpack(text: String): List<String> = JSONArray(text).let { a -> List(a.length(), a::getString) }
    }
}
