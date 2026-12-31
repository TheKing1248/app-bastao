package br.com.bastao

import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Onde o peso está numa mensagem da balança: em qual canal, em que posição, escrito de que jeito e dividido por quanto.
 * O texto guardado ("canal|jeito|posição|divisor") é o mesmo do computador, em inventario/balanca/aprendiz.py.
 */
data class WeightRule(val source: String, val kind: String, val at: Int, val divisor: Int) {
    val stored get() = "$source|$kind|$at|$divisor"

    /** O peso em kg, ou null se a mensagem não tem um neste lugar. */
    fun read(bytes: ByteArray): Double? {
        val raw = if (kind == TEXT) number(bytes) else binary(bytes)
        return raw?.div(divisor)?.takeIf { it.isFinite() && it in -MAX_KG..MAX_KG }
    }

    private fun number(bytes: ByteArray): Double? {
        if (bytes.any { it !in 32..126 && it.toInt() !in intArrayOf(9, 10, 13) }) return null
        return NUMBER.findAll(String(bytes, Charsets.US_ASCII)).elementAtOrNull(at)?.value?.replace(',', '.')?.toDoubleOrNull()
    }

    private fun binary(bytes: ByteArray): Double? {
        val size = kind[1].digitToInt()
        if (at + size > bytes.size) return null
        val little = kind[2] == 'l'
        if (kind[0] == 'f') {
            return ByteBuffer.wrap(bytes, at, size).order(if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN).float.toDouble()
        }
        var value = 0L
        for (i in 0 until size) value = value shl 8 or (bytes[at + if (little) size - 1 - i else i].toLong() and 0xff)
        // Dois bytes contam sem sinal; os maiores, com sinal.
        if (size > 2 && value shr (size * 8 - 1) != 0L) value -= 1L shl (size * 8)
        return value.toDouble()
    }

    companion object {
        const val TEXT = "txt"
        private const val MAX_KG = 3000.0
        private val NUMBER = Regex("-?\\d+(?:[.,]\\d+)?")
        private val WHOLE = listOf("u2l", "u2b", "i3l", "i3b", "i4l", "i4b")
        private val REAL = listOf("f4l", "f4b")
        private val DIVISORS = listOf(1, 2, 5, 10, 20, 100, 200, 1000)
        /** Uma mensagem comprida não é só um peso, e procurar nela toda levaria a coincidências. */
        private const val MAX_AT = 40

        fun allFor(source: String, bytes: ByteArray): Sequence<WeightRule> = sequence {
            for (at in 0 until minOf(bytes.size, MAX_AT)) {
                for (kind in WHOLE) for (d in DIVISORS) yield(WeightRule(source, kind, at, d))
                for (kind in REAL) yield(WeightRule(source, kind, at, 1))
                for (d in listOf(1, 10, 100)) yield(WeightRule(source, TEXT, at, d))
            }
        }

        fun parse(stored: String): WeightRule? {
            val parts = stored.split('|')
            if (parts.size != 4 || parts[1] !in WHOLE + REAL + TEXT) return null
            val at = parts[2].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            return WeightRule(parts[0], parts[1], at, parts[3].toIntOrNull()?.takeIf { it > 0 } ?: return null)
        }
    }
}

/** As regras que explicam a balança. Onde duas discordam não há peso: nenhuma das duas está provada. */
class WeightRules(val rules: List<WeightRule>) {
    val stored get() = rules.joinToString(";") { it.stored }

    fun reads(source: String) = rules.any { it.source == source }

    fun read(source: String, bytes: ByteArray): BigDecimal? {
        val values = rules.filter { it.source == source }.mapNotNull { it.read(bytes) }
        val first = values.firstOrNull() ?: return null
        if (values.any { abs(it - first) > SAME_KG }) return null
        return BigDecimal(first).setScale(1, RoundingMode.HALF_UP)
    }

    companion object {
        const val SAME_KG = 0.5

        fun parse(stored: String): WeightRules? =
            stored.split(';').mapNotNull(WeightRule::parse).takeIf { it.isNotEmpty() }?.let(::WeightRules)
    }
}

/**
 * Descobre o formato da balança pelos pesos que a pessoa lê no visor e digita. Uma regra só é aceita quando explica três
 * pesos bem diferentes; mesmo assim, quem a põe para valer é a pessoa.
 */
class ScaleLearner {
    private val now = HashMap<String, ByteArray>()
    private val samples = ArrayDeque<Pair<Map<String, ByteArray>, Double>>()

    /** Os pesos digitados que a proposta explica, para mostrar a quem decide. */
    var proof = emptyList<Double>()
        private set

    fun received(source: String, bytes: ByteArray) { now[source] = bytes }

    /** A pessoa digitou o que o visor mostra. Devolve as regras, quando já dá para propor. */
    fun typed(kg: Double): WeightRules? {
        if (now.isEmpty() || kg < MIN_KG) return null
        samples += HashMap(now) to kg
        while (samples.size > MAX_SAMPLES) samples.removeFirst()
        return propose()
    }

    fun reset() {
        now.clear()
        samples.clear()
        proof = emptyList()
    }

    private fun propose(): WeightRules? {
        val (latest, _) = samples.last()
        val explained = latest.flatMap { (source, bytes) -> WeightRule.allFor(source, bytes) }
            .map { rule -> rule to samples.filter { (seen, kg) -> seen[rule.source]?.let(rule::read)?.let { abs(it - kg) <= WeightRules.SAME_KG } == true }.map { it.second } }
            .filter { (_, kgs) -> kgs.size * 3 >= samples.size * 2 && different(kgs) >= PROOFS }
        val best = explained.maxByOrNull { it.second.size } ?: return null
        proof = best.second.distinct()
        return WeightRules(explained.filter { it.second.size == best.second.size && it.first.source == best.first.source }.map { it.first })
    }

    /** Quantos pesos longe um do outro há aqui: três animais de peso parecido não provam nada. */
    private fun different(kgs: List<Double>): Int {
        var count = 0
        var last = -1000.0
        for (kg in kgs.sorted()) if (kg - last >= APART_KG) { count++; last = kg }
        return count
    }

    private companion object {
        const val MIN_KG = 20.0
        const val APART_KG = 5.0
        const val PROOFS = 3
        const val MAX_SAMPLES = 12
    }
}

/** O formato descoberto não diz se o peso está firme: firme é o que não muda por dois segundos. */
class Settling(private val clock: () -> Long) {
    private var from: BigDecimal? = null
    private var last: BigDecimal? = null
    private var since = 0L

    fun receive(kg: BigDecimal): Weight {
        val start = from
        if (start == null || (kg - start).abs() > SWING) {
            from = kg
            since = clock()
        }
        last = kg
        return Weight(kg, clock() - since >= STILL_MS)
    }

    /** A balança pode só avisar quando o peso muda: calada, ela continua com o último. */
    fun again(): Weight? = last?.let { Weight(it, clock() - since >= STILL_MS) }

    fun reset() {
        from = null
        last = null
    }

    private companion object {
        val SWING: BigDecimal = BigDecimal.ONE
        const val STILL_MS = 2000L
    }
}
