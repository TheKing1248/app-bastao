package br.com.bastao

import java.util.Calendar
import java.util.Locale

/** O que se pode mudar no perfil de um animal. Campo vazio não apaga o que está no computador. */
data class Profile(
    val category: String = "",
    /** M, F ou vazio. */
    val sex: String = "",
    /** 15/03/2025, 03/2025 ou 2025. */
    val birth: String = "",
    val breed: String = "",
    val brand: String = "",
) {
    companion object {
        const val MALE = "M"
        const val FEMALE = "F"

        /** A categoria já diz o sexo; a lista é a de inventario/rebanho.py. */
        private val SEX_OF_CATEGORY = linkedMapOf(
            "Bezerro" to MALE, "Bezerra" to FEMALE, "Garrote" to MALE, "Novilha" to FEMALE, "Vaca" to FEMALE,
            "Boi" to MALE, "Tourinho" to MALE, "Touro" to MALE
        )
        val CATEGORIES = SEX_OF_CATEGORY.keys.toList()
        fun sexName(sex: String) = when (sex) { MALE -> "Macho"; FEMALE -> "Fêmea"; else -> "" }

        /** Preenche o sexo pela categoria e recusa a combinação errada, como "vaca macho". */
        fun checked(p: Profile, today: Calendar = Calendar.getInstance()): Profile {
            var category = CATEGORIES.firstOrNull { it.equals(p.category, ignoreCase = true) } ?: p.category
            if (category == "Bezerro" && p.sex == FEMALE) category = "Bezerra"
            val right = SEX_OF_CATEGORY[category]
            if (right != null && p.sex.isNotEmpty() && p.sex != right) {
                throw HandlingRefused("$category é ${sexName(right).lowercase()}. Confira a categoria e o sexo.")
            }
            return p.copy(category = category, sex = right ?: p.sex, birth = Age.normalize(p.birth, today))
        }
    }
}

/** Junta e compara perfis campo a campo; vazio é "nada escrito". */
object Profiles {
    private fun combine(a: Profile, b: Profile, pick: (String, String) -> String) = Profile(
        pick(a.category, b.category), pick(a.sex, b.sex), pick(a.birth, b.birth), pick(a.breed, b.breed), pick(a.brand, b.brand)
    )

    /** [top] por cima de [base]. */
    fun merge(top: Profile, base: Profile) = combine(top, base) { t, b -> t.ifEmpty { b } }

    /** Só os campos de [new] que são diferentes. */
    fun changes(new: Profile, old: Profile) = combine(new, old) { n, o -> if (n == o) "" else n }

    /** O que ainda falta o computador aceitar: o que lá está vazio ou é mais antigo. A marca de lá nunca muda. */
    fun pending(edit: Profile, there: Profile, isNewer: Boolean): Profile =
        combine(edit, there) { e, t -> if (e == t || t.isNotEmpty() && !isNewer) "" else e }
            .let { if (there.brand.isEmpty()) it else it.copy(brand = "") }
}

/** Nascimento e idade, com as regras de inventario/idade.py. */
object Age {
    private const val HELP = "Escreva o nascimento (15/03/2025, 03/2025 ou 2025) ou a idade (8 meses, 2 anos)."
    private val AGE = Regex("(?:(\\d{1,2})\\s*(?:anos?|a))?\\s*(?:e\\s*)?(?:(\\d{1,3})\\s*(?:m[eê]s(?:es)?|m))?")
    private val DAYS = Regex("(\\d{1,3})\\s*(?:dias?|d)")

    /** Dia, mês e ano; dia e mês são 0 quando não se sabe. */
    private class Birth(val day: Int, val month: Int, val year: Int)

    private fun read(text: String): Birth? {
        val parts = text.trim().split('/', '.', '-')
        if (parts.size > 3 || parts.any { p -> p.isEmpty() || p.length > 4 || !p.all(Char::isDigit) } || parts.last().length != 4) return null
        val numbers = parts.map(String::toInt)
        val birth = Birth(if (numbers.size == 3) numbers[0] else 0, if (numbers.size >= 2) numbers[numbers.size - 2] else 0, numbers.last())
        val valid = Calendar.getInstance().run {
            isLenient = false
            clear()
            set(birth.year, (if (numbers.size >= 2) birth.month else 1) - 1, if (numbers.size == 3) birth.day else 1)
            try { timeInMillis; birth.year > 0 } catch (_: IllegalArgumentException) { false }
        }
        return birth.takeIf { valid }
    }

    private fun Calendar.monthNumber() = get(Calendar.YEAR) * 12 + get(Calendar.MONTH)
    private fun format(pattern: String, vararg n: Int) = String.format(Locale.ROOT, pattern, *n.toTypedArray())

    /** O nascimento ou a idade que se digitou, como nascimento. */
    fun normalize(typed: String, today: Calendar = Calendar.getInstance()): String {
        val text = typed.trim().lowercase().replace(Regex("\\s+"), " ")
        if (text.isEmpty()) return ""
        val birth = read(text)
        if (birth == null) {
            DAYS.matchEntire(text)?.let { m ->
                val day = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, -m.groupValues[1].toInt()) }
                return format("%02d/%02d/%d", day.get(Calendar.DAY_OF_MONTH), day.get(Calendar.MONTH) + 1, day.get(Calendar.YEAR))
            }
            val (years, months) = AGE.matchEntire(text)?.destructured ?: throw HandlingRefused(HELP)
            if (years.isEmpty() && months.isEmpty()) throw HandlingRefused(HELP)
            val month = today.monthNumber() - (years.toIntOrNull() ?: 0) * 12 - (months.toIntOrNull() ?: 0)
            return format("%02d/%d", month % 12 + 1, month / 12)
        }
        val now = today.get(Calendar.YEAR) * 10000 + (today.get(Calendar.MONTH) + 1) * 100 + today.get(Calendar.DAY_OF_MONTH)
        if (birth.year * 10000 + maxOf(birth.month, 1) * 100 + maxOf(birth.day, 1) > now) {
            throw HandlingRefused("O nascimento não pode ser no futuro.")
        }
        if (birth.year < 1980) throw HandlingRefused("Confira o ano do nascimento.")
        return when {
            birth.month == 0 -> birth.year.toString()
            birth.day == 0 -> format("%02d/%d", birth.month, birth.year)
            else -> format("%02d/%02d/%d", birth.day, birth.month, birth.year)
        }
    }

    /** "8 meses", "2 anos e 3 meses"; vazio se não der para saber. */
    fun describe(text: String, today: Calendar = Calendar.getInstance()): String {
        val birth = read(text) ?: return ""
        if (birth.month == 0) {
            val years = today.get(Calendar.YEAR) - birth.year
            return when { years < 0 -> ""; years == 0 -> "menos de 1 ano"; years == 1 -> "cerca de 1 ano"; else -> "cerca de $years anos" }
        }
        val notYet = birth.day > 0 && today.get(Calendar.DAY_OF_MONTH) < birth.day
        val total = today.monthNumber() - birth.year * 12 - (birth.month - 1) - if (notYet) 1 else 0
        if (total < 0) return ""
        val years = when (total / 12) { 0 -> ""; 1 -> "1 ano"; else -> "${total / 12} anos" }
        val months = when (total % 12) { 0 -> ""; 1 -> "1 mês"; else -> "${total % 12} meses" }
        return listOf(years, months).filter { it.isNotEmpty() }.joinToString(" e ").ifEmpty { "menos de 1 mês" }
    }
}
