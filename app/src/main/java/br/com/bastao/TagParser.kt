package br.com.bastao

/** Número de identificação eletrônica ISO 11784: 3 dígitos de país/fabricante + 12 do animal. */
data class Tag(val number: String) {
    val formatted: String get() = number.substring(0, 3) + " " + number.substring(3)
}

/** Brinco sem chip, com número gravado. A chave é a do computador (inventario/identificacao.py). */
object NumberedTag {
    val COLORS = listOf("Amarelo", "Azul", "Vermelho", "Verde", "Laranja", "Branco", "Preto", "Rosa", "Roxo")
    private val NUMBER = Regex("[0-9A-Z]{1,20}")

    /** V-COR-NÚMERO, ou nulo se o número não serve. */
    fun key(color: String, number: String): String? {
        val clean = number.replace(Regex("[\\s.\\-_/]"), "").uppercase()
        return if (NUMBER.matches(clean)) "V-${color.uppercase()}-$clean" else null
    }
}

/**
 * Extrai o número do chip de uma linha enviada pelo bastão.
 *
 * Formatos aceitos:
 *  - 985155000012939          (15 dígitos)
 *  - 985 155000012939         (com espaço ou hífen), com qualquer texto em volta
 *  - 0982 000123456789        (país com 4 dígitos)
 *  - UFDXB    901 025000195597*BBC5\r  (bastão RFID_UART; o que vem após * é verificação)
 *  - 1000000985155000012939   (ISO, com prefixo)
 *  - 8000F66416B8808B         (hexadecimal de 64 bits)
 */
object TagParser {
    private const val MAX_ANIMAL_ID = (1L shl 38) - 1 // a ISO 11784 reserva 38 bits

    private val PLAIN = Regex("""(?<!\d)0?(\d{3})[ \-_.:]?(\d{12})(?!\d)""")
    private val PREFIXED = Regex("""(?<!\d)\d{1,8}(\d{3})(\d{12})(?!\d)""")
    private val CHIP_TYPE = Regex("FDX-?[AB]|HDX", RegexOption.IGNORE_CASE)
    // Só a linha do RFID_UART: "UFDXB    900 000000000001 38.5*CCCC"
    private val TEMPERATURE = Regex("""^U(?:FDX|HDX)\S*\s+\d{3,4}\s+\d{12}\s+(-?\d{1,2}(?:\.\d+)?)\*""")
    private val HEX = Regex("""(?<![0-9A-Fa-f])[0-9A-Fa-f]{16}(?![0-9A-Fa-f])""")

    fun parse(text: String): Tag? {
        val line = text.substringBefore('*')
        for (regex in listOf(PLAIN, PREFIXED)) {
            for (m in regex.findAll(line)) {
                val tag = build(m.groupValues[1].toInt(), m.groupValues[2].toLong())
                if (tag != null) return tag
            }
        }
        for (m in HEX.findAll(line)) {
            val bits = m.value.toULong(16)
            // O primeiro bit indica uso em animais.
            if (bits shr 63 != 1uL) continue
            val country = ((bits shr 38) and 0x3FFuL).toInt()
            build(country, (bits and MAX_ANIMAL_ID.toULong()).toLong())?.let { return it }
        }
        return null
    }

    /** FDXB, HDX... ou vazio, se a linha não diz. */
    fun chipType(line: String): String =
        CHIP_TYPE.find(line)?.value?.uppercase()?.replace("-", "").orEmpty()

    /** Graus Celsius, quando o chip mede temperatura. */
    fun temperature(line: String): Double? = TEMPERATURE.find(line)?.groupValues?.get(1)?.toDouble()

    private fun build(country: Int, animal: Long): Tag? {
        if (country !in 1..999 || animal !in 1..MAX_ANIMAL_ID) return null
        return Tag(country.toString().padStart(3, '0') + animal.toString().padStart(12, '0'))
    }
}
