package br.com.bastao

/**
 * Decide quando parar de procurar o bastão com o aplicativo fora da tela, para não gastar bateria à toa.
 * O prazo começa quando o aplicativo está fora da tela e sem conexão ao mesmo tempo: no curral, o celular
 * vai no bolso e o bastão some por alguns minutos.
 */
class SearchLimit {
    private var since: Long? = null

    /** [now] em milissegundos, num relógio que não para com o celular dormindo. Devolve true se o prazo acabou. */
    fun reached(visible: Boolean, state: ConnectionState, now: Long): Boolean {
        if (visible || state != ConnectionState.CONNECTING) {
            since = null
            return false
        }
        val start = since ?: now.also { since = it }
        return now - start >= LIMIT_MS
    }

    companion object {
        const val LIMIT_MS = 10 * 60_000L
    }
}
