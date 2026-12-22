package br.com.bastao

/** O que o código de verificação diz sobre uma linha do bastão. */
enum class Verification { VALID, INVALID, NOT_SENT }

/**
 * Código que o bastão RFID_UART põe depois do "*": um CRC-16 (polinômio 0x1021, valor
 * inicial 0x1D0F) da linha inteira até o "*", inclusive.
 *
 *     UFDXB    901 025000195597*BBC5
 *
 * É a mesma conta do programa do computador (inventario/bastao/protocolo.py).
 */
object VerificationCode {
    private val CODE = Regex("[0-9A-Fa-f]{4}")
    // As linhas do RFID_UART sempre trazem o código: sem ele, a linha chegou cortada.
    private val ALWAYS_HAS_CODE = Regex("^U(FDX|HDX)")

    fun compute(textUpToAsterisk: String): String {
        var crc = 0x1D0F
        for (byte in textUpToAsterisk.toByteArray(Charsets.ISO_8859_1)) {
            crc = crc xor ((byte.toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = (if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1) and 0xFFFF
            }
        }
        return crc.toString(16).uppercase().padStart(4, '0')
    }

    /** O código recebido, ou vazio se a linha não traz nenhum. */
    fun received(line: String): String = line.substringAfter('*', "").uppercase()

    fun check(line: String): Verification {
        if ('*' !in line) {
            return if (ALWAYS_HAS_CODE.containsMatchIn(line)) Verification.INVALID else Verification.NOT_SENT
        }
        val code = received(line)
        val valid = CODE.matches(code) && code == compute(line.substringBefore('*') + "*")
        return if (valid) Verification.VALID else Verification.INVALID
    }
}
