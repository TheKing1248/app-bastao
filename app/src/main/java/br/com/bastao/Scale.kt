package br.com.bastao

import java.math.BigDecimal

/** Um peso que a balança mandou, em kg. */
data class Weight(val kg: BigDecimal, val stable: Boolean)

/**
 * O que a balança S3 (Datamars / Tru-Test) manda. O texto "[402.5]" (firme) ou "[U402.5]" (ainda balançando) é o que ela
 * responde pelo cabo. O que ela manda por Bluetooth ainda não foi visto: só este formato vira peso, e o resto fica no
 * [ScaleLog]. Nunca adivinhe um formato aqui, porque um peso errado entraria calado na venda.
 */
class ScaleParser {
    private var rest = ""

    fun feed(bytes: ByteArray): List<Weight> {
        rest += String(bytes, Charsets.ISO_8859_1)
        var end = 0
        val weights = ANSWER.findAll(rest).map { m ->
            end = m.range.last + 1
            Weight(BigDecimal(m.groupValues[2]), m.groupValues[1].isEmpty())
        }.toList()
        rest = rest.drop(end).takeLast(MAX_REST)
        return weights
    }

    fun reset() { rest = "" }

    private companion object {
        val ANSWER = Regex("\\[\\s*([Uu]?)\\s*(-?\\d{1,5}(?:\\.\\d{1,3})?)\\s*]")
        const val MAX_REST = 64
    }
}

/**
 * Quem está em cima da balança. Um peso serve para um animal só: depois de usado, o próximo só vale quando a balança
 * esvaziar. Sem isso, o peso de um animal entraria no seguinte. É a classe Plataforma do computador.
 */
class Platform {
    /** O último peso, para mostrar. */
    var now: Weight? = null
        private set
    private var before: Weight? = null

    /** O animal que está em cima já foi gravado. */
    var used = false
        private set

    val isEmpty get() = now.let { it == null || it.kg < EMPTY }

    /** O peso que pode ser gravado agora: dois firmes seguidos e iguais, porque o primeiro ainda pode ser do animal subindo. */
    val firm: BigDecimal?
        get() {
            val a = before ?: return null
            val b = now ?: return null
            if (used || !a.stable || !b.stable || b.kg < EMPTY) return null
            return b.kg.takeIf { (a.kg - b.kg).abs() <= SWING }
        }

    fun receive(weight: Weight) {
        before = now
        now = weight
        if (weight.kg < EMPTY) used = false
    }

    /** A balança mandou algo que não se entende: não há peso agora, mas quem está em cima continua o mesmo. */
    fun lose() {
        now = null
        before = null
    }

    /** Esquece o que viu: a balança caiu ou foi trocada. */
    fun reset() {
        now = null
        before = null
        used = false
    }

    /** Quem está em cima vai ser pesado de novo. */
    fun release() {
        used = false
        before = null
    }

    /** O peso de quem está em cima foi gravado, pela balança ou digitado: não pode ir para o próximo animal. */
    fun occupy() {
        if (!isEmpty) used = true
    }

    private companion object {
        val EMPTY = BigDecimal(20)
        val SWING = BigDecimal(2)
    }
}

/**
 * Tudo o que a balança mostrou e mandou, para descobrir o formato dela na primeira ligação. Não guarda nada do animal.
 * O começo (os serviços) fica sempre; das mensagens ficam as últimas, e as repetidas em seguida são só contadas.
 */
class ScaleLog(private val clock: () -> Long = System::currentTimeMillis) {
    private val head = ArrayDeque<String>()
    private val data = ArrayDeque<String>()
    private var last = ""
    private var repeats = 0

    val isEmpty get() = head.isEmpty() && data.isEmpty()

    fun start(name: String) {
        head.clear()
        data.clear()
        last = ""
        repeats = 0
        head += "${formatDate(clock())} balança: $name"
    }

    fun service(line: String) {
        if (head.size < MAX_HEAD && line !in head) head += line
    }

    fun received(source: String, bytes: ByteArray) {
        val text = bytes.joinToString("") { b -> (b.toInt() and 0xff).let { if (it in 32..126) it.toChar().toString() else "." } }
        add("$source ${bytes.joinToString(" ") { "%02X".format(it) }} |$text|")
    }

    /** O peso que a pessoa viu e digitou: comparado com o que chegou na mesma hora, mostra o formato. */
    fun typed(kg: String) = add("DIGITADO $kg kg")

    fun event(text: String) = add(text)

    private fun add(line: String) {
        if (line == last) {
            repeats++
            data[data.size - 1] = data.last().substringBefore(REPEATED) + REPEATED + "${repeats + 1} vezes"
            return
        }
        last = line
        repeats = 0
        data += formatDate(clock()).drop(11) + " " + line
        while (data.size > MAX_DATA) data.removeFirst()
    }

    override fun toString() = (head + data).joinToString("\n")

    private companion object {
        const val MAX_HEAD = 120
        const val MAX_DATA = 600
        const val REPEATED = "  ×"
    }
}
