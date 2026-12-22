package br.com.bastao

import java.io.ByteArrayOutputStream
import java.util.Calendar

/**
 * Comandos do bastão RFID_UART (docs/DATA_E_HORA_DO_BASTAO.md, no repositório inventario-brincos).
 *
 * Pedido: 0A FF TAMANHO COMANDO [dados] CONFERÊNCIA. Resposta: 0B 00 TAMANHO [dados] CONFERÊNCIA.
 *
 * O 0x42 apaga a memória do bastão: só sai por [BleConnection.eraseStored], depois de a pessoa confirmar.
 * Nunca inclua o 0x23, que grava campos ainda desconhecidos.
 */
enum class ReaderCommand(private val code: Int, private val responseSize: Int?, val timeoutMs: Long = 2000) {
    SET_CLOCK(0x20, 1),
    BATTERY(0x25, 2),
    COUNT_STORED(0x40, 5),
    /** A resposta deste nunca foi vista: qualquer uma serve, e quem diz se apagou é a contagem seguinte. */
    ERASE_STORED(0x42, null, 10_000);

    fun request(now: Calendar): ByteArray {
        val data = if (this == SET_CLOCK) {
            intArrayOf(
                now[Calendar.YEAR] % 100, now[Calendar.MONTH] + 1, now[Calendar.DAY_OF_MONTH],
                now[Calendar.HOUR_OF_DAY], now[Calendar.MINUTE], now[Calendar.SECOND]
            )
        } else {
            intArrayOf()
        }
        val body = intArrayOf(0x0A, 0xFF, data.size + 2, code) + data
        return (body + (-body.sum() and 0xFF)).map { it.toByte() }.toByteArray()
    }

    /** A resposta não diz a que comando pertence; o tamanho evita aceitar a de outro que chegou atrasada. */
    fun accepts(response: ByteArray) =
        responseSize == null || response.size == responseSize && response[0].toInt() == 0

    companion object {
        /** Quantas leituras estão guardadas: 4 bytes, o mais alto primeiro. */
        fun storedCount(response: ByteArray): Long =
            response.drop(1).fold(0L) { total, byte -> total * 256 + (byte.toInt() and 0xFF) }
    }
}

/** No que deu o pedido de apagar as leituras guardadas no bastão. */
sealed interface EraseResult {
    data object Erased : EraseResult
    /** Nada foi apagado: a quantidade mudou depois da pergunta. */
    data class Changed(val count: Long) : EraseResult
    data class Remaining(val count: Long) : EraseResult
    /** Nada foi enviado. */
    data object NotSent : EraseResult
    /** O comando saiu, e o bastão não respondeu. */
    data object Unconfirmed : EraseResult
}

/** Separa as respostas do bastão, que são binárias, do texto das leituras. */
class ResponseSplitter {
    private val frame = ArrayList<Byte>()

    class Result(val text: ByteArray, val responses: List<ByteArray>)

    /** As respostas saem só com os dados, sem cabeçalho e sem conferência. */
    fun feed(bytes: ByteArray): Result {
        val text = ByteArrayOutputStream()
        val responses = mutableListOf<ByteArray>()
        for (byte in bytes) {
            if (frame.isEmpty() && byte.toInt() != START) {
                text.write(byte.toInt())
                continue
            }
            frame.add(byte)
            if (!possible()) {
                // Não era uma resposta: devolve ao texto o que veio depois do primeiro byte.
                frame.drop(1).forEach { text.write(it.toInt()) }
                frame.clear()
            } else if (frame.size > 2 && frame.size == frame[2] + 3) {
                if (frame.sumOf { it.toInt() } and 0xFF == 0) {
                    responses.add(frame.subList(3, frame.size - 1).toByteArray())
                }
                frame.clear()
            }
        }
        return Result(text.toByteArray(), responses)
    }

    private fun possible() =
        (frame.size < 2 || frame[1].toInt() == 0) && (frame.size < 3 || frame[2] in 2..MAX_SIZE)

    /** Depois de uma pausa, o pedaço de resposta que ficou não vai mais se completar. */
    fun reset() = frame.clear()

    private companion object {
        const val START = 0x0B
        const val MAX_SIZE = 32
    }
}
