package br.com.bastao

/**
 * Uma tela de consulta por cima da tarefa: o Histórico, um dia de curral ou a ficha de um animal. Voltar desce uma
 * de cada vez; uma leitura com manejo aberto fecha todas, porque ali a leitura grava.
 */
sealed class Sheet {
    object History : Sheet()

    /** [finished]: acabou de ser finalizado, e a tela é o resumo do trabalho. [missed]: mostra só quem faltou. */
    data class Job(val key: String, val finished: Boolean = false, val missed: Boolean = false) : Sheet()
    data class OfAnimal(val id: Long) : Sheet()

    /** Para a tela voltar ao mesmo lugar quando o Android a recria. */
    fun pack(): String = when (this) {
        History -> "h"
        is Job -> "j${if (finished) 1 else 0}${if (missed) 1 else 0}$key"
        is OfAnimal -> "a$id"
    }

    companion object {
        fun unpack(text: String): Sheet? = when (text.firstOrNull()) {
            'h' -> History
            'j' -> if (text.length < 3) null else Job(text.drop(3), text[1] == '1', text[2] == '1')
            'a' -> text.drop(1).toLongOrNull()?.let(::OfAnimal)
            else -> null
        }
    }
}
