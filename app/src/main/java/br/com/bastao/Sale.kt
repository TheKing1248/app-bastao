package br.com.bastao

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/** Como o preço foi combinado. As chaves são as do computador (inventario/preco.py). */
enum class PriceKind(val key: String, val title: String, private val after: String) {
    ARROBA("arroba", "Por arroba", "a arroba"),
    KG("kg", "Por kg vivo", "o kg"),
    HEAD("cabeca", "Por cabeça", "por cabeça");

    fun describe(cents: Long) = "${SalePrice.money(cents)} $after"
}

/**
 * O preço de uma venda e a conta de cada animal, em centavos e sem vírgula flutuante. O total é a soma dos valores já
 * arredondados: a lista sempre fecha com ele. As contas são as de inventario/preco.py; mudou lá, mude aqui.
 */
data class SalePrice(
    val kind: PriceKind, val cents: Long,
    /** Rendimento de carcaça em %, só na arroba. */
    val yieldPercent: BigDecimal? = null,
) {
    /** "arroba:32000:50", "kg:1050" ou "cabeca:350000": como fica no banco e no arquivo. */
    val stored get() = listOfNotNull(kind.key, cents.toString(), yieldPercent?.let(::plain)).joinToString(":")

    /** "R$ 320,00 a arroba (50%)" */
    val short get() = kind.describe(cents) + yieldPercent?.let { " (${plain(it).replace('.', ',')}%)" }.orEmpty()

    /** Os centavos de um animal; nulo se falta o peso. */
    fun valueOf(kg: BigDecimal?): Long? = when {
        kind == PriceKind.HEAD -> cents
        kg == null -> null
        kind == PriceKind.KG -> (kg * BigDecimal(cents)).setScale(0, RoundingMode.HALF_UP).toLong()
        else -> (kg * checkNotNull(yieldPercent) * BigDecimal(cents)).divide(BigDecimal(100 * KG_PER_ARROBA), 0, RoundingMode.HALF_UP).toLong()
    }

    fun arrobas(kg: BigDecimal): BigDecimal? =
        yieldPercent?.let { (kg * it).divide(BigDecimal(100 * KG_PER_ARROBA), 2, RoundingMode.HALF_UP) }

    companion object {
        const val DEFAULT_YIELD = "50"
        private const val KG_PER_ARROBA = 15
        private val THOUSANDS = Regex("\\d{1,3}(\\.\\d{3})+(,\\d{1,2})?")
        private val MONEY = Regex("\\d{1,7}([.,]\\d{1,2})?")
        private val YIELD = Regex("\\d{2}(\\.\\d{1,2})?")

        /** O que a pessoa escreveu; vazio é um preço ainda não combinado. Lança [HandlingRefused]. */
        fun parse(kind: PriceKind, text: String, yieldText: String): SalePrice? {
            var clean = text.replace(Regex("[R$\\s]"), "")
            if (clean.isEmpty()) return null
            if (THOUSANDS.matches(clean)) clean = clean.replace(".", "")
            if (!MONEY.matches(clean)) throw HandlingRefused("Escreva o preço assim: 320,00.")
            val cents = BigDecimal(clean.replace(',', '.')).movePointRight(2).toLong()
            if (cents == 0L) throw HandlingRefused("O preço não pode ser zero.")
            if (kind != PriceKind.ARROBA) return SalePrice(kind, cents)
            val percent = yieldText.replace("%", "").replace(',', '.').trim().ifEmpty { DEFAULT_YIELD }
            if (!YIELD.matches(percent) || BigDecimal(percent) !in BigDecimal(40)..BigDecimal(70)) {
                throw HandlingRefused("O rendimento de carcaça vai de 40 a 70%.")
            }
            return SalePrice(kind, cents, BigDecimal(percent))
        }

        /** O contrário de [stored]. */
        fun open(stored: String): SalePrice? {
            val parts = stored.split(":")
            val kind = PriceKind.entries.firstOrNull { it.key == parts[0] } ?: return null
            return SalePrice(kind, parts[1].toLong(), parts.getOrNull(2)?.let(::BigDecimal))
        }

        /** 132050 -> "R$ 1.320,50" */
        fun money(cents: Long): String = "R$ " + String.format(Locale("pt", "BR"), "%,d", cents / 100) + ",%02d".format(Locale.ROOT, cents % 100)

        fun plain(number: BigDecimal): String = number.stripTrailingZeros().toPlainString()
    }
}

/** O peso de um animal, sempre em kg e guardado como no computador: "402,5". */
object SaleWeight {
    const val MIN = 20
    const val MAX = 2000
    private val TYPED = Regex("\\d{1,4}(\\.\\d{1,2})?")

    /** Lança [HandlingRefused] se não é um peso. */
    fun parse(text: String): String {
        val clean = text.trim().lowercase().removeSuffix("kg").trim().replace(',', '.')
        if (!TYPED.matches(clean) || !fits(BigDecimal(clean))) throw HandlingRefused("Escreva o peso em kg, de $MIN a $MAX.")
        return write(BigDecimal(clean))
    }

    fun fits(kg: BigDecimal) = kg >= BigDecimal(MIN) && kg <= BigDecimal(MAX)

    fun write(kg: BigDecimal): String = SalePrice.plain(kg.setScale(2, RoundingMode.HALF_EVEN)).replace('.', ',')

    fun read(stored: String): BigDecimal? = stored.replace(',', '.').ifEmpty { null }?.let(::BigDecimal)

    /** Para a tela: "3.210,5", com uma casa só quando precisa. */
    fun show(kg: BigDecimal): String {
        val rounded = kg.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros()
        return String.format(Locale("pt", "BR"), if (rounded.scale() > 0) "%,.1f" else "%,.0f", rounded)
    }
}

/** O que foi combinado com o comprador. */
data class SaleDeal(
    val farm: String, val buyer: String = "", val price: SalePrice? = null, val date: Long = 0, val document: String = "", val note: String = ""
)

/** Uma venda. [key] é a mesma no computador. [finishedAt] é nulo enquanto ela está em andamento. */
data class Sale(
    val id: Long, val key: String, val farm: Farm, val buyer: String, val price: SalePrice?, val date: Long, val document: String,
    val note: String, val startedAt: Long, val finishedAt: Long?, val sent: Boolean = false, val received: Boolean = false
)

/** Um animal da venda, como estava quando passou. [kg] é "402,5" ou vazio. */
data class SaleItem(
    val id: Long, val animalId: Long, val chip: String, val visual: String, val brand: String, val kg: String, val fromScale: Boolean,
    val passedAt: Long, val rawLine: String = ""
) {
    val weight get() = SaleWeight.read(kg)
    val label get() = Label.of(visual, brand, chip).let { if (it.number.isEmpty()) Label("Animal nº", "$animalId") else it }
}

class SaleSummary(items: List<SaleItem>, price: SalePrice?) {
    private val weights = items.mapNotNull { it.weight }
    val animals = items.size
    val unweighed = animals - weights.size
    val kg: BigDecimal = weights.fold(BigDecimal.ZERO, BigDecimal::add)
    val average: BigDecimal? = if (weights.isEmpty()) null else kg.divide(BigDecimal(weights.size), 1, RoundingMode.HALF_UP)
    val arrobas: BigDecimal? = price?.arrobas(kg)

    /** Os centavos; nulo se o preço não foi combinado. */
    val value: Long? = price?.let { p -> items.sumOf { p.valueOf(it.weight) ?: 0L } }
}
