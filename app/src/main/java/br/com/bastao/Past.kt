package br.com.bastao

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Um manejo de um dia de curral já feito: "Vacina Raiva". */
class PastPart(val type: HandlingType, val title: String, val product: String) {
    /** Ao lado de outros, só o que distingue: "Raiva" no lugar de "Vacina Raiva". */
    val short: String get() = if ((type == HandlingType.VACCINE || type == HandlingType.MEDICINE) && product.isNotEmpty()) product else title
}

/** Um animal que passou. [values] acompanha as partes do trabalho: nulo é o que ele não recebeu. */
class PastAnimal(val id: Long, val label: Label, val values: List<String?>)

/**
 * Um dia de curral já feito: as vacinas e a pesagem feitas juntas são um só. Vem do computador ou, enquanto ele
 * não recebeu, do que foi feito aqui ([local]).
 */
class PastJob(
    val key: String, val date: Long, val farm: String, val parts: List<PastPart>, val animals: List<PastAnimal>,
    val local: List<Handling> = emptyList(),
) {
    /** O computador ainda não tem. */
    val pending get() = local.any { !it.received }
    val canContinue get() = local.isNotEmpty() && local.none { it.sent || it.received } && local.any { it.type != HandlingType.SWAP }
    val types get() = parts.map { it.type }.distinct()

    /** "Vacina Aftosa" ou, com mais de um, "Raiva · Polivalente · Pesagem". Com [only], só os desse tipo. */
    fun title(only: HandlingType? = null): String {
        val shown = parts.filter { only == null || it.type == only }
        return if (parts.size == 1) parts.single().title else shown.map { it.short }.distinct().joinToString(" · ")
    }

    /** O mesmo, com quantos receberam o que nem todos receberam: "Raiva · Polivalente 29 · Pesagem". */
    val partsLine: String get() = parts.withIndex().joinToString(" · ") { (i, p) ->
        val got = animals.count { it.values[i] != null }
        (if (parts.size == 1) p.title else p.short) + if (got < animals.size) " $got" else ""
    }

    private fun valuesOf(type: HandlingType): List<String> =
        parts.withIndex().filter { it.value.type == type }.flatMap { (i, _) -> animals.mapNotNull { it.values[i] } }

    /** A média dos pesos, ou nulo se não houve pesagem. */
    val averageKg: Int? get() = valuesOf(HandlingType.WEIGHING).mapNotNull(::kg).takeIf { it.isNotEmpty() }?.average()?.roundToInt()
    val pregnant get() = valuesOf(HandlingType.DIAGNOSIS).count { it.startsWith(HandlingRules.PREGNANT) }
    val empty get() = valuesOf(HandlingType.DIAGNOSIS).count { it.startsWith(HandlingRules.EMPTY) }

    /** O que cada animal tem de seu: "390 kg", "Prenha 90 dias". */
    fun answers(animal: PastAnimal): String = parts.withIndex().mapNotNull { (i, p) ->
        val value = animal.values[i] ?: return@mapNotNull null
        if (!p.type.hasValue && p.type != HandlingType.SWAP) return@mapNotNull null
        val text = HandlingRules.valueText(p.type, value)
        if (p.type == HandlingType.WEIGHING || p.type == HandlingType.DIAGNOSIS || p.type == HandlingType.SWAP) text else "${p.short} $text"
    }.filter { it.isNotEmpty() }.joinToString(" · ")

    /** O que este animal deixou de receber: "sem Polivalente". */
    fun lacks(animal: PastAnimal): String =
        parts.withIndex().filter { animal.values[it.index] == null }.joinToString(" · ") { "sem ${it.value.short}" }

    companion object {
        fun kg(value: String): Double? = value.substringBefore(" ").replace(',', '.').toDoubleOrNull()
    }
}

/** Um dia na ficha do animal: o que ele recebeu e, se foi pesado, o peso. */
class AnimalDay(val date: Long, val texts: List<String>, val kg: Double?)

/** Quem não passou num dia de curral: os do mesmo lote de quem passou. */
class Missed(val animals: List<Animal>, val lots: List<String>)

object PastRules {
    private const val DAY = 24 * 60 * 60 * 1000L

    /** Depois disto, quem mudou de lote já não diz nada sobre aquele dia. */
    const val MISSED_DAYS = 7

    /** "Hoje", "Ontem", "Seg 28/12" na última semana, "18/12" neste ano e "27/09/25" nos outros. */
    fun dayText(date: Long, now: Long): String {
        val today = HandlingRules.midnight(now)
        val days = ((today - HandlingRules.midnight(date)) / DAY.toDouble()).roundToInt()
        val pt = Locale("pt", "BR")
        fun same(field: Int) = Calendar.getInstance().apply { timeInMillis = date }.get(field) == Calendar.getInstance().apply { timeInMillis = now }.get(field)
        return when {
            days == 0 -> "Hoje"
            days == 1 -> "Ontem"
            days in 2..6 -> SimpleDateFormat("EEE dd/MM", pt).format(Date(date)).replace(".", "").replaceFirstChar { it.uppercase() }
            same(Calendar.YEAR) -> SimpleDateFormat("dd/MM", pt).format(Date(date))
            else -> SimpleDateFormat("dd/MM/yy", pt).format(Date(date))
        }
    }

    /** "ganhou 60 kg em 59 dias", ou vazio com uma pesagem só. [days]: a mais recente primeiro. */
    fun gain(days: List<AnimalDay>): String {
        val weighed = days.filter { it.kg != null }
        if (weighed.size < 2) return ""
        val (last, before) = weighed[0] to weighed[1]
        val kg = (last.kg!! - before.kg!!).roundToInt()
        val span = ((last.date - before.date) / DAY.toDouble()).roundToInt()
        if (span <= 0) return ""
        val verb = if (kg > 0) "ganhou" else if (kg < 0) "perdeu" else return "mesmo peso de $span dias atrás"
        return "$verb ${kotlin.math.abs(kg)} kg em $span ${if (span == 1) "dia" else "dias"}"
    }

    /** "390 kg": sem casas quando é inteiro. */
    fun kgText(kg: Double): String = (if (kg == Math.floor(kg)) kg.toInt().toString() else kg.toString().replace('.', ',')) + " kg"

    /**
     * Quem faltou: animais do rebanho, na fazenda do trabalho, nos lotes de quem passou, e só nos lotes em que pelo
     * menos a metade passou (uma vacina em sete bezerras de três lotes não acusa o resto do rebanho). Manejo só de
     * fêmea compara com fêmeas. É o lote de hoje, por isso só vale nos primeiros dias.
     */
    fun missed(job: PastJob, herd: List<Animal>, farmId: Long?, now: Long): Missed {
        val none = Missed(emptyList(), emptyList())
        if (farmId == null || now - job.date > MISSED_DAYS * DAY) return none
        val passed = job.animals.map { it.id }.toSet()
        val females = job.parts.any { it.type.onlyFemales }
        val candidates = herd.filter { it.status == Animal.IN_HERD && it.farmId == farmId && it.lot.isNotEmpty() && !(females && it.sex == Profile.MALE) }
        val lots = candidates.groupBy { it.lot.lowercase() }.filter { (_, all) ->
            val there = all.count { it.id in passed }
            there > 0 && there * 2 >= all.size && there < all.size
        }
        val animals = lots.values.flatten().filter { it.id !in passed }
        return Missed(animals, lots.values.map { it.first().lot })
    }
}
