package br.com.bastao

/** Os manejos do programa do computador (inventario/manejo.py). [key] é o nome no banco dele. */
enum class HandlingType(val key: String, val title: String) {
    IATF("iatf", "IATF"),
    MEDICINE("remedio", "Remédio"),
    VACCINE("vacina", "Vacina"),
    CURE("cura", "Cura"),
    WEIGHING("pesagem", "Pesagem"),
    DIAGNOSIS("diagnostico", "Diagnóstico"),
    OTHER("outro", "Outro");

    /** Cada animal tem o seu valor, pedido depois da leitura. */
    val hasValue get() = this == WEIGHING || this == DIAGNOSIS
    val onlyFemales get() = this == IATF || this == DIAGNOSIS

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key }
    }
}

/** Uma inseminação em etapas. O [key] é o mesmo nos dois programas. */
data class Iatf(val key: String, val name: String, val days: List<Int>, val d0: Long) {
    fun planned(day: Int): Long = HandlingRules.addDays(d0, day)
}

/** O que se escreve ao começar um manejo. */
data class HandlingFields(
    val name: String = "",
    val product: String = "",
    val dose: String = "",
    /** Para que foi o remédio ou, na cura, o que foi curado. */
    val reason: String = "",
    /** Sêmen e inseminador: só na última etapa da IATF. */
    val semen: String = "",
    val inseminator: String = "",
    val note: String = "",
)

data class Handling(
    val id: Long,
    val key: String,
    val type: HandlingType,
    val fields: HandlingFields,
    val iatf: Iatf?,
    val day: Int,
    val farm: Farm,
    /** Para os animais que ainda não têm perfil. */
    val category: String,
    /** O dia em que foi feito, à meia-noite. */
    val date: Long,
    val startedAt: Long,
    /** Nulo: em andamento. */
    val finishedAt: Long?,
    /** Já saiu num arquivo: não pode mais ser continuado. */
    val sent: Boolean,
    val received: Boolean,
    val animals: Int,
) {
    /** O nome curto: "IATF D8", "Vacina Raiva", "Castração". */
    val title: String
        get() = when (type) {
            HandlingType.IATF -> "IATF D$day"
            HandlingType.OTHER -> fields.name
            HandlingType.WEIGHING, HandlingType.DIAGNOSIS -> type.title
            HandlingType.CURE -> "${type.title} ${fields.reason}"
            else -> "${type.title} ${fields.product}"
        }

    /** O manejo por inteiro, como na linha do tempo do computador. [value] é o do animal. */
    fun describe(value: String = ""): String = listOf(
        title, HandlingRules.valueText(type, value), iatf?.name.orEmpty(),
        if (type == HandlingType.MEDICINE || type == HandlingType.VACCINE) "" else fields.product, fields.dose,
        if (type == HandlingType.CURE) "" else fields.reason,
        if (fields.semen.isEmpty()) "" else "sêmen ${fields.semen}",
        if (fields.inseminator.isEmpty()) "" else "inseminador ${fields.inseminator}", fields.note
    ).filter { it.isNotEmpty() }.joinToString(" · ")
}

data class HandlingItem(
    val id: Long,
    val animalId: Long,
    val chip: String,
    val visual: String,
    val brand: String,
    val value: String,
    val doneAt: Long,
    val rawLine: String,
) {
    val label: Label get() = Label.of(visual, brand, chip).let { if (it.number.isEmpty()) Label("Animal nº", "$animalId") else it }
}

/** Uma etapa da IATF: quantos passaram e quantos eram esperados. */
data class IatfStage(val day: Int, val done: Set<Long>, val expected: Set<Long>)

enum class HandlingResult { DONE, NEW_ANIMAL, NOT_IN_D0, ALREADY_DONE }

/** Recusado; a mensagem é para o usuário. */
class HandlingRefused(message: String) : Exception(message)

/** As regras de inventario/manejo.py. O computador confere tudo de novo quando recebe. */
object HandlingRules {
    const val DEFAULT_DAYS = "0, 8, 10"
    const val PREGNANT = "Prenha"
    const val EMPTY = "Vazia"
    private const val DAY = 24 * 60 * 60 * 1000L

    /** Meio-dia de [day] dias depois, de volta à meia-noite: o horário de verão não muda o dia. */
    fun addDays(date: Long, day: Int): Long = midnight(date + day * DAY + DAY / 2)

    fun midnight(time: Long): Long = java.util.Calendar.getInstance().run {
        timeInMillis = time
        for (f in intArrayOf(java.util.Calendar.HOUR_OF_DAY, java.util.Calendar.MINUTE, java.util.Calendar.SECOND, java.util.Calendar.MILLISECOND)) set(f, 0)
        timeInMillis
    }

    /** "D0, D8 e D10" vira 0, 8, 10. */
    fun parseDays(text: String): List<Int> {
        val days = Regex("\\d+").findAll(text).map { it.value.toIntOrNull() ?: Int.MAX_VALUE }.toSortedSet().toList()
        if (days.size < 2 || days.first() != 0 || days.last() > 90) {
            throw HandlingRefused("Informe os dias das etapas, começando do 0. Por exemplo: 0, 8, 10.")
        }
        return days
    }

    private val WEIGHT = Regex("(\\d{1,4})(?:[.,](\\d{1,2}))?\\s*(?:kg)?", RegexOption.IGNORE_CASE)

    /** "402,50 kg" vira "402,5". */
    fun parseValue(type: HandlingType, text: String): String {
        if (type == HandlingType.DIAGNOSIS) {
            return listOf(PREGNANT, EMPTY).firstOrNull { it.equals(text.trim(), ignoreCase = true) }
                ?: throw HandlingRefused("Responda prenha ou vazia.")
        }
        val (kilos, rest) = WEIGHT.matchEntire(text.trim())?.destructured ?: throw HandlingRefused(WEIGHT_HELP)
        if (kilos.toInt() !in 10..1500) throw HandlingRefused(WEIGHT_HELP)
        val decimals = rest.trimEnd('0')
        return kilos.toInt().toString() + if (decimals.isEmpty()) "" else ",$decimals"
    }

    private const val WEIGHT_HELP = "Digite o peso em kg, entre 10 e 1500."

    fun valueText(type: HandlingType, value: String) =
        if (type == HandlingType.WEIGHING && value.isNotEmpty()) "$value kg" else value

    /** O que falta para começar, ou nulo. */
    fun missingField(type: HandlingType, f: HandlingFields): String? = when {
        type == HandlingType.MEDICINE && f.product.isEmpty() -> "Informe o remédio."
        type == HandlingType.VACCINE && f.product.isEmpty() -> "Informe a vacina."
        type == HandlingType.CURE && f.reason.isEmpty() -> "Informe o que foi curado."
        type == HandlingType.OTHER && f.name.isEmpty() -> "Informe o nome do manejo."
        else -> null
    }

    /** Recusa quem não pode entrar no manejo. */
    fun checkAnimal(type: HandlingType, animal: Animal) {
        if (animal.status != Animal.IN_HERD) throw HandlingRefused("Consta como ${animal.status}")
        if (type.onlyFemales && animal.sex == Profile.MALE) throw HandlingRefused("É macho. ${type.title} é só para fêmea.")
    }

    /** A primeira etapa que ninguém fez ainda; se todas já têm alguém, a última. */
    fun nextDay(stages: List<IatfStage>): Int = (stages.firstOrNull { it.done.isEmpty() } ?: stages.last()).day

    /** Acaba quando todos os que passaram no D0 passaram também na última etapa. */
    fun isOver(stages: List<IatfStage>): Boolean =
        stages.last().done.isNotEmpty() && stages.last().done.containsAll(stages.last().expected)
}
