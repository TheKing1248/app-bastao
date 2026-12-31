package br.com.bastao

/** A força do sinal Bluetooth, em três degraus. Os limites são os mesmos do programa do computador. */
enum class Signal(val label: Int) {
    STRONG(R.string.link_strong), GOOD(R.string.link_good), WEAK(R.string.link_weak);

    companion object {
        private const val STRONG_DBM = -67
        private const val GOOD_DBM = -80
        /** O sinal oscila sozinho: só muda de degrau quando passa do limite por esta folga. */
        private const val SLACK = 3

        /** O degrau de [dbm], sabendo o de [before]. */
        fun of(dbm: Int, before: Signal? = null): Signal {
            fun limit(at: Int, above: Boolean) = if (before == null) at else if (above) at - SLACK else at + SLACK
            return when {
                dbm >= limit(STRONG_DBM, before == STRONG) -> STRONG
                dbm >= limit(GOOD_DBM, before != WEAK) -> GOOD
                else -> WEAK
            }
        }
    }
}
