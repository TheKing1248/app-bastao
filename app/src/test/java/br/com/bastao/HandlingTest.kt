package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** Os mesmos casos de testes/test_manejo.py, no programa do computador. */
class HandlingTest {
    private val today = Calendar.getInstance().apply { clear(); set(2026, Calendar.DECEMBER, 22) }
    private fun refused(work: () -> Unit) = assertThrows(HandlingRefused::class.java) { work() }.message.orEmpty()

    @Test fun etapas() {
        assertEquals(listOf(0, 8, 10), HandlingRules.parseDays("D0, D8 e D10"))
        for (bad in listOf("", "8", "7, 9", "0, 100", "0, 99999999999")) refused { HandlingRules.parseDays(bad) }
        val iatf = Iatf("a", "IATF", listOf(0, 8, 10), parseDay("2026-12-22"))
        assertEquals("01/01/2027", formatDay(iatf.planned(10)))
    }

    @Test fun proximaEtapaEFim() {
        fun stages(vararg done: Set<Long>) = done.mapIndexed { i, d -> IatfStage(listOf(0, 8, 10)[i], d, done[0]) }
        assertEquals(8, HandlingRules.nextDay(stages(setOf(1, 2), emptySet(), emptySet())))
        assertEquals(10, HandlingRules.nextDay(stages(setOf(1, 2), setOf(1), setOf(1))))
        assertFalse(HandlingRules.isOver(stages(setOf(1, 2), setOf(1), setOf(1))))
        assertTrue(HandlingRules.isOver(stages(setOf(1, 2), setOf(1), setOf(1, 2, 3))))
        assertFalse(HandlingRules.isOver(stages(emptySet(), emptySet(), emptySet())))
    }

    /** Pente fino de 30/12/2026: a etapa começada e incompleta continua sendo a próxima, e quem pulou uma é avisado. */
    @Test fun etapaAtrasadaEPulada() {
        val all = setOf(1L, 2L, 3L)
        val half = listOf(IatfStage(0, all, all), IatfStage(8, setOf(1L), all), IatfStage(10, emptySet(), all))
        assertEquals("o D8 ficou pela metade", 8, HandlingRules.nextDay(half))
        assertEquals(10, HandlingRules.nextDay(half.map { if (it.day == 8) it.copy(done = all) else it }))
        assertEquals(listOf(8), HandlingRules.skippedDays(half, 10, 2L))
        assertEquals(emptyList<Int>(), HandlingRules.skippedDays(half, 10, 1L))
        assertEquals("quem não passou no D0 não pulou nada", emptyList<Int>(), HandlingRules.skippedDays(half, 10, 9L))
    }

    @Test fun pesoEResultado() {
        for ((typed, value) in listOf("402" to "402", "402.50" to "402,5", " 30,25 KG" to "30,25", "400,00" to "400")) {
            assertEquals(value, HandlingRules.parseValue(HandlingType.WEIGHING, typed))
        }
        for (bad in listOf("", "9", "4000", "901025000195597")) refused { HandlingRules.parseValue(HandlingType.WEIGHING, bad) }
        assertEquals("Prenha", HandlingRules.parseValue(HandlingType.DIAGNOSIS, "prenha"))
        for (bad in listOf("talvez", "", "prenha 400", "prenha 0")) refused { HandlingRules.parseValue(HandlingType.DIAGNOSIS, bad) }
        assertEquals("Prenha 60 dias", HandlingRules.parseValue(HandlingType.DIAGNOSIS, "p 60"))
    }

    /** Os mesmos casos de testes/test_modos.py. */
    @Test fun respostasComVariasPartes() {
        fun check(type: HandlingType, typed: List<String>, value: String, shown: String) {
            assertEquals(value, HandlingRules.parseValue(type, typed))
            assertEquals("lido de volta", value, HandlingRules.parseValue(type, value))
            assertEquals(shown, HandlingRules.valueText(type, value))
        }
        check(HandlingType.BIRTH, listOf("12", ""), "12", "cria 12")
        check(HandlingType.BIRTH, listOf("", ""), "Sem número", "Sem número")
        check(HandlingType.BODY_SCORE, listOf("3,50"), "3,5", "3,5")
        check(HandlingType.OVARIES, listOf("", "CL / 2"), "- / CL 2", "direito CL 2")
        check(HandlingType.MILKING, listOf("8", "6,50", ""), "8 / 6,5", "8 kg, 6,5 kg")
        for ((type, typed) in listOf(
            HandlingType.BODY_SCORE to listOf("6"), HandlingType.BODY_SCORE to listOf(""), HandlingType.MILKING to listOf("", "5"),
            HandlingType.OVARIES to listOf("", ""), HandlingType.TONE to listOf("1", "2"), HandlingType.GENETICS to listOf("")
        )) refused { HandlingRules.parseValue(type, typed) }
    }

    @Test fun todoTipoEstaNoMenu() {
        assertEquals(HandlingType.LISTABLE.toSet(), (HandlingType.MAIN + HandlingType.MORE + HandlingType.OTHER).toSet())
        assertEquals("Informe o touro.", HandlingRules.missingField(HandlingType.MATING, HandlingFields()))
        assertEquals("Genética Ultrassom", HandlingRules.title(HandlingType.GENETICS, HandlingFields(product = "Ultrassom"), 0))
        assertEquals("Escore corporal", HandlingRules.title(HandlingType.BODY_SCORE, HandlingFields(), 0))
    }

    @Test fun machoEForaDoRebanho() {
        val bull = Animal(1, sex = "M")
        assertTrue(refused { HandlingRules.checkAnimal(HandlingType.IATF, bull) }.contains("macho"))
        HandlingRules.checkAnimal(HandlingType.VACCINE, bull)
        refused { HandlingRules.checkAnimal(HandlingType.VACCINE, Animal(1, status = "vendido")) }
    }

    @Test fun categoriaDizOSexo() {
        fun checked(category: String, sex: String = "") = Profile.checked(Profile(category, sex), today).let { it.category to it.sex }
        assertEquals("Tourinho" to "M", checked("tourinho"))
        assertEquals("Bezerra" to "F", checked("Bezerro", "F"))
        assertEquals("Outra" to "", checked("Outra"))
        assertTrue(refused { checked("Vaca", "M") }.contains("Vaca é fêmea"))
    }

    @Test fun nascimentoEIdade() {
        for ((typed, birth) in listOf(
            "" to "", "8 meses" to "04/2026", "2 anos" to "12/2024", "1 ano e 3 meses" to "09/2025", "10 dias" to "12/12/2026",
            "5/3/2025" to "05/03/2025", "3/2025" to "03/2025", "2025" to "2025"
        )) assertEquals(typed, birth, Age.normalize(typed, today))
        for (bad in listOf("abc", "31/02/2025", "2027", "1970", "anos")) refused { Age.normalize(bad, today) }
        for ((birth, age) in listOf(
            "" to "", "04/2026" to "8 meses", "23/12/2025" to "11 meses", "22/12/2025" to "1 ano", "09/2024" to "2 anos e 3 meses",
            "2024" to "cerca de 2 anos", "2026" to "menos de 1 ano", "20/12/2026" to "menos de 1 mês"
        )) assertEquals(birth, age, Age.describe(birth, today))
    }

    @Test fun perfilPorCimaDoOutro() =
        assertEquals(Profile("Vaca", "F"), Profile(category = "Vaca").over(Profile("Novilha", "F")))

    @Test fun descricaoIgualADoComputador() {
        fun handling(type: HandlingType, f: HandlingFields, iatf: Iatf? = null, day: Int = 0) =
            Handling(1, "k", type, f, iatf, day, Farm(1, "F"), "", 0, 0, null, false, false, 0)
        val iatf = Iatf("k", "IATF 12/12/2026", listOf(0, 8, 10), 0)
        assertEquals("IATF D10 · IATF 12/12/2026 · sêmen Touro X · inseminador João",
            handling(HandlingType.IATF, HandlingFields(semen = "Touro X", inseminator = "João"), iatf, 10).describe())
        assertEquals("Remédio Cydectin · 5 ml · verme", handling(HandlingType.MEDICINE, HandlingFields(product = "Cydectin", dose = "5 ml", reason = "verme")).describe())
        assertEquals("Cura Umbigo · Spray", handling(HandlingType.CURE, HandlingFields(reason = "Umbigo", product = "Spray")).describe())
        assertEquals("Pesagem · 402,5 kg", handling(HandlingType.WEIGHING, HandlingFields()).describe("402,5"))
    }
}
