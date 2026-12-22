package br.com.bastao

/** "lote 3", mas só "Lote A" quando o nome já diz que é um lote. */
fun lotLabel(lot: String) = if (lot.startsWith("lote", ignoreCase = true)) lot else "lote $lot"

data class Counting(
    val id: Long,
    val name: String,
    val farm: Farm,
    /** Vazio: a fazenda inteira. */
    val lot: String,
    val responsible: String,
    val startedAt: Long,
    /** Nulo: em andamento. */
    val finishedAt: Long?,
    /** Chip ou brinco desconhecido vira um animal novo desta fazenda, em vez de um aviso. */
    val registers: Boolean = false,
) {
    val place: String get() = farm.name + if (lot.isEmpty()) "" else ", " + lotLabel(lot)
}

/** Os nomes em [key] são os do banco e dos relatórios do computador (inventario/contagem.py). */
enum class CountResult(val key: String) {
    COUNTED("contado"),
    OTHER_LOT("outro_lote"),
    OTHER_FARM("outra_fazenda"),
    NO_ANIMAL("sem_animal"),
    MISSING("faltando"),
}

data class CountItem(
    val id: Long,
    val animalId: Long?,
    val chip: String,
    val visual: String,
    val brand: String,
    val name: String,
    val readAt: Long,
    val result: CountResult,
    val detail: String,
    val rawLine: String,
) {
    val label: Label get() = Label.of(visual, brand, chip).let { if (it.number.isEmpty()) Label("", name) else it }

    /** O animal foi cadastrado no celular. */
    val isNew get() = animalId != null && animalId < 0
}

data class CountSummary(val expected: Int, val counted: Int, val missing: Int, val others: Int)

/** As regras da contagem, iguais às do programa do computador. */
object CountRules {
    fun isExpected(animal: Animal, farmId: Long, lot: String) =
        animal.status == Animal.IN_HERD && animal.farmId == farmId && (lot.isEmpty() || sameLot(animal.lot, lot))

    /** O resultado de um animal do rebanho que passou pela contagem, e onde ele deveria estar. */
    fun evaluate(animal: Animal, farmId: Long, lot: String, farmName: (Long) -> String?): Pair<CountResult, String> =
        when {
            animal.farmId != farmId ->
                CountResult.OTHER_FARM to "consta em ${farmName(animal.farmId) ?: "(sem fazenda)"}"
            lot.isNotEmpty() && !sameLot(animal.lot, lot) ->
                CountResult.OTHER_LOT to "consta no lote ${animal.lot.ifEmpty { "(sem lote)" }}"
            else -> CountResult.COUNTED to ""
        }

    private fun sameLot(a: String, b: String) = a.equals(b, ignoreCase = true)
}
