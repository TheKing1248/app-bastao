package br.com.bastao

/** Os manejos do programa do computador (inventario/manejo.py). [key] é o nome no banco dele. */
enum class HandlingType(val key: String, val title: String) {
    IATF("iatf", "IATF"),
    MEDICINE("remedio", "Remédio"),
    VACCINE("vacina", "Vacina"),
    CURE("cura", "Cura"),
    WEIGHING("pesagem", "Pesagem"),
    DIAGNOSIS("diagnostico", "Diagnóstico"),
    BIRTH("parto", "Parto"),
    /** Põe o animal num lote da fazenda do trabalho. */
    PLACE("lugar", "Lote"),
    /** Monta natural; o touro fica no produto. */
    MATING("monta", "Monta natural"),
    BODY_SCORE("escore", "Escore corporal"),
    TONE("tonus", "Tônus uterino"),
    OVARIES("ovarios", "Ovários"),
    MUCUS("muco", "Muco e marca de bastão"),
    /** O procedimento fica no produto. */
    GENETICS("genetica", "Genética"),
    MILKING("ordenha", "Ordenha"),
    OTHER("outro", "Outro"),
    /** O animal ganha um brinco novo e continua o mesmo. É sempre num animal só, nunca na lista. */
    SWAP("troca", "Troca de brinco");

    /** Cada animal tem o seu valor, pedido depois da leitura. */
    val hasValue get() = this in HandlingRules.VALUES
    val onlyFemales get() = this in FEMALE_ONLY

    /** Começa sem perguntar nada. */
    val asksNothing get() = hasValue && this != GENETICS

    companion object {
        /** Os que podem ser feitos em todos os animais. */
        val LISTABLE = entries - SWAP

        /** Os que a tela mostra de cara; os outros ficam em "Mais manejos…". */
        val MAIN = listOf(IATF, MEDICINE, VACCINE, CURE, WEIGHING, DIAGNOSIS, BIRTH, PLACE)
        val MORE = LISTABLE - MAIN.toSet() - OTHER
        private val FEMALE_ONLY = setOf(IATF, DIAGNOSIS, BIRTH, MATING, TONE, OVARIES, MUCUS, MILKING)

        fun of(key: String) = entries.firstOrNull { it.key == key }
    }
}

/** Uma parte do valor de cada animal. [limits] é nulo quando é texto; [shown] é como se lê, com %s no lugar do valor. */
class ValuePart(val label: String, val limits: IntRange? = null, val required: Boolean = false, val shown: String = "%s")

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
    /** O trabalho: os manejos feitos juntos têm a mesma chave. */
    val job: String = "",
    /** Os próximos animais também recebem este manejo. */
    val inList: Boolean = true,
) {
    /** O nome curto: "IATF D8", "Vacina Raiva", "Castração". */
    val title: String get() = HandlingRules.title(type, fields, day)

    fun planned() = Planned(type, fields, iatf, day, iatf?.days ?: HandlingRules.parseDays(HandlingRules.DEFAULT_DAYS))

    /** O manejo por inteiro, como na linha do tempo do computador. [value] é o do animal. */
    fun describe(value: String = ""): String = listOf(
        title, HandlingRules.valueText(type, value), iatf?.name.orEmpty(), if (type == HandlingType.PLACE) farm.name else "",
        if (type in HandlingRules.PRODUCT_IN_TITLE) "" else fields.product, fields.dose,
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
    /** Como o animal estava antes do lote ou da troca de brinco. */
    val before: Before? = null,
    val handlingId: Long = 0,
) {
    val label: Label get() = Label.of(visual, brand, chip).let { if (it.number.isEmpty()) Label("Animal nº", "$animalId") else it }
}

/** O lugar do animal antes do lote; na troca, a situação que o brinco novo tinha no estoque. */
data class Before(val farmId: Long = 0, val lot: String = "", val tagStatus: String = "") {
    fun pack(): String = org.json.JSONArray(listOf(farmId, lot, tagStatus)).toString()

    companion object {
        fun unpack(text: String): Before? =
            if (text.isEmpty()) null else org.json.JSONArray(text).let { Before(it.getLong(0), it.getString(1), it.getString(2)) }
    }
}

/** O que aconteceu com um animal que passou. */
class Passed(
    /** Nulo enquanto o perfil espera a primeira resposta. */
    val animal: Animal?,
    val results: Set<HandlingResult>,
    /** Os que não puderam ser feitos nele, com o motivo. */
    val refused: List<Pair<Handling, String>>,
    /** Os que ainda pedem uma resposta: o peso, o resultado. */
    val asks: List<Handling>,
    val repeated: Boolean,
)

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

    /** O que se pergunta de cada animal. Os rótulos e os limites são os de VALORES, em inventario/manejo.py. */
    val VALUES: Map<HandlingType, List<ValuePart>> = mapOf(
        HandlingType.WEIGHING to listOf(ValuePart("Peso em kg", 10..1500, true, "%s kg")),
        HandlingType.DIAGNOSIS to listOf(ValuePart("Prenha ou vazia", required = true)),
        HandlingType.BIRTH to listOf(ValuePart("Número da cria", shown = "cria %s"), ValuePart("Segunda cria", shown = "cria %s")),
        HandlingType.BODY_SCORE to listOf(ValuePart("Escore, de 1 a 5", 1..5, true)),
        HandlingType.TONE to listOf(ValuePart("Tônus, de 1 a 5", 1..5, true)),
        HandlingType.OVARIES to listOf(ValuePart("Ovário esquerdo", shown = "esquerdo %s"), ValuePart("Ovário direito", shown = "direito %s")),
        HandlingType.MUCUS to listOf(ValuePart("Muco", shown = "muco %s"), ValuePart("Marca de bastão", shown = "marca %s")),
        HandlingType.GENETICS to listOf(ValuePart("Escore ou resultado", required = true)),
        HandlingType.MILKING to listOf(
            ValuePart("1ª ordenha, em kg", 0..80, true, "%s kg"), ValuePart("2ª ordenha", 0..80, shown = "%s kg"),
            ValuePart("3ª ordenha", 0..80, shown = "%s kg")
        ),
    )
    val PRODUCT_IN_TITLE = setOf(HandlingType.MEDICINE, HandlingType.VACCINE, HandlingType.MATING, HandlingType.GENETICS)

    /** Nomes do tipo Outro, a um toque. */
    val READY = listOf("Cio", "Aborto", "Castração", "Desmame")
    private const val NO_NUMBER = "Sem número"
    private const val LONGEST = 60
    private val NUMBER_TYPED = Regex("(\\d{1,4})(?:[.,](\\d{1,2}))?\\s*(?:kg)?", RegexOption.IGNORE_CASE)
    private val RESULT_TYPED = Regex("(?:(p|prenha|prenhe)(?:,? (\\d{1,3})(?: dias?)?)?|(v|vazia))", RegexOption.IGNORE_CASE)

    /** "402,50 kg" vira "402,5". O que tem mais de uma parte vem separado por barra; a vazia no meio vira "-". */
    fun parseValue(type: HandlingType, text: String): String =
        if (type == HandlingType.DIAGNOSIS) parseResult(clean(text)) else parseValue(type, text.split("/"))

    /** O mesmo, com uma resposta para cada parte. */
    fun parseValue(type: HandlingType, answers: List<String>): String {
        val parts = VALUES.getValue(type)
        val typed = answers.map { clean(it.replace("/", " ")).let { t -> if (t == "-" || t == NO_NUMBER) "" else t } }
        if (typed.size > parts.size) throw HandlingRefused("Há respostas a mais.")
        val read = parts.mapIndexed { i, part -> parsePart(part, typed.getOrElse(i) { "" }) }
        if (read.all { it.isEmpty() }) {
            // A cria ainda sem brinco.
            if (type == HandlingType.BIRTH) return NO_NUMBER
            throw HandlingRefused("Preencha ao menos um campo.")
        }
        return read.dropLastWhile { it.isEmpty() }.joinToString(" / ") { it.ifEmpty { "-" } }
    }

    private fun clean(text: String) = text.trim().replace(Regex("\\s+"), " ")

    private fun parseResult(text: String): String {
        val help = "Responda prenha ou vazia. Na prenha, a gestação vai até 300 dias."
        val (_, days, empty) = RESULT_TYPED.matchEntire(text)?.destructured ?: throw HandlingRefused(help)
        if (empty.isNotEmpty()) return EMPTY
        if (days.isEmpty()) return PREGNANT
        if (days.toInt() !in 1..300) throw HandlingRefused(help)
        return "$PREGNANT ${days.toInt()} dias"
    }

    private fun parsePart(part: ValuePart, text: String): String {
        if (text.isEmpty() && !part.required) return ""
        val limits = part.limits
        if (limits == null) {
            if (text.isEmpty()) throw HandlingRefused("Preencha: ${part.label.lowercase()}.")
            return text.take(LONGEST)
        }
        val help = "${part.label}: digite um número entre ${limits.first} e ${limits.last}."
        val (whole, rest) = NUMBER_TYPED.matchEntire(text)?.destructured ?: throw HandlingRefused(help)
        if ("$whole.${rest.ifEmpty { "0" }}".toDouble() !in limits.first.toDouble()..limits.last.toDouble()) throw HandlingRefused(help)
        val decimals = rest.trimEnd('0')
        return whole.toInt().toString() + if (decimals.isEmpty()) "" else ",$decimals"
    }

    fun valueText(type: HandlingType, value: String): String {
        if (value.isEmpty() || value == NO_NUMBER) return value
        if (type == HandlingType.SWAP) return "novo: ${tagText(value)}"
        val parts = VALUES[type] ?: return value
        return value.split(" / ").zip(parts).filter { it.first != "-" }.joinToString(", ") { (text, part) -> part.shown.replace("%s", text) }
    }

    /** Um peso da balança, com o mesmo limite do digitado. Lança [HandlingRefused]. */
    fun checkedWeight(kg: String): String = parseValue(HandlingType.WEIGHING, kg)

    /** O que ficou gravado num animal, curto: "402 kg", "Prenha", "Escore corporal 3,5", "Vacina Raiva". */
    fun doneText(handling: Handling, value: String): String {
        if (!handling.type.hasValue) return handling.title
        val text = valueText(handling.type, value)
        if (handling.type == HandlingType.WEIGHING || handling.type == HandlingType.DIAGNOSIS) return text
        return "${handling.title} ${text.replaceFirstChar(Char::lowercase)}"
    }

    /** Como o computador escreve um brinco. */
    fun tagText(key: String) = if (key.startsWith("V-")) Label.ofTag(key).oneLine else Tag(key).formatted

    const val CHIP = "chip"
    const val NUMBER = "número"
    const val LOST = "Perdido"
    const val DAMAGED = "Estragado"

    /** A situação do brinco antigo no estoque. */
    fun statusOfOld(reason: String) = if (reason == LOST) "perdido" else "removido"

    fun title(type: HandlingType, f: HandlingFields, day: Int): String = when (type) {
        HandlingType.IATF -> "IATF D$day"
        HandlingType.OTHER -> f.name
        HandlingType.CURE -> "${type.title} ${f.reason}"
        HandlingType.PLACE -> "${type.title} ${f.name}"
        HandlingType.SWAP -> if (f.name == NUMBER) type.title else "Troca de chip"
        else -> if (type.asksNothing) type.title else "${type.title} ${f.product}"
    }

    /** O que falta para começar, ou nulo. */
    fun missingField(type: HandlingType, f: HandlingFields): String? = when {
        type == HandlingType.MEDICINE && f.product.isEmpty() -> "Informe o remédio."
        type == HandlingType.VACCINE && f.product.isEmpty() -> "Informe a vacina."
        type == HandlingType.CURE && f.reason.isEmpty() -> "Informe o que foi curado."
        type == HandlingType.PLACE && f.name.isEmpty() -> "Informe o lote."
        type == HandlingType.MATING && f.product.isEmpty() -> "Informe o touro."
        type == HandlingType.GENETICS && f.product.isEmpty() -> "Informe o procedimento."
        type == HandlingType.OTHER && f.name.isEmpty() -> "Informe o nome do manejo."
        else -> null
    }

    /** Recusa quem não pode entrar no manejo. */
    fun checkAnimal(type: HandlingType, animal: Animal) {
        if (animal.status != Animal.IN_HERD) throw HandlingRefused("Consta como ${animal.status}")
        if (type.onlyFemales && animal.sex == Profile.MALE) throw HandlingRefused("É macho. ${type.title} é só para fêmea.")
    }

    /** A última etapa começada, enquanto faltar animal nela; senão a primeira que ninguém fez; se todas têm alguém, a última. */
    fun nextDay(stages: List<IatfStage>): Int {
        val started = stages.lastOrNull { it.done.isNotEmpty() }
        if (started != null && started.day > 0 && !started.done.containsAll(started.expected)) return started.day
        return (stages.firstOrNull { it.done.isEmpty() } ?: stages.last()).day
    }

    /** As etapas anteriores a [day] que este animal, que passou no D0, não fez. */
    fun skippedDays(stages: List<IatfStage>, day: Int, animalId: Long): List<Int> =
        if (stages.firstOrNull()?.done?.contains(animalId) != true) emptyList()
        else stages.filter { it.day in 1 until day && animalId !in it.done }.map { it.day }

    /** Acaba quando todos os que passaram no D0 passaram também na última etapa. */
    fun isOver(stages: List<IatfStage>): Boolean =
        stages.last().done.isNotEmpty() && stages.last().done.containsAll(stages.last().expected)
}
