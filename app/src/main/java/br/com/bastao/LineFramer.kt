package br.com.bastao

/** Junta os pedaços recebidos por Bluetooth em linhas completas. */
class LineFramer {
    private val buffer = StringBuilder()

    @Synchronized
    fun feed(bytes: ByteArray, length: Int): List<String> {
        val lines = mutableListOf<String>()
        for (i in 0 until length) {
            val c = (bytes[i].toInt() and 0xFF).toChar()
            when {
                c == '\t' -> buffer.append(' ')
                c < ' ' -> take()?.let(lines::add) // CR, LF, STX, ETX...
                else -> buffer.append(c)
            }
            if (buffer.length >= MAX_LINE) take()?.let(lines::add)
        }
        return lines
    }

    /**
     * Alguns bastões não mandam fim de linha. Depois de uma pausa, entrega o que
     * está no buffer, mas só se já for uma leitura completa.
     */
    @Synchronized
    fun flushIfComplete(): String? =
        buffer.toString().let { line ->
            val complete = TagParser.parse(line) != null && VerificationCode.check(line) != Verification.INVALID
            if (complete) take() else null
        }

    @Synchronized
    fun reset() = buffer.setLength(0)

    private fun take(): String? {
        val line = buffer.toString().trim()
        buffer.setLength(0)
        return line.ifEmpty { null }
    }

    private companion object { const val MAX_LINE = 512 }
}
