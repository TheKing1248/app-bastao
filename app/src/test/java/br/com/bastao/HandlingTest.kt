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

    @Test fun pesoEResultado() {
        for ((typed, value) in listOf("402" to "402", "402.50" to "402,5", " 30,25 KG" to "30,25", "400,00" to "400")) {
            assertEquals(value, HandlingRules.parseValue(HandlingType.WEIGHING, typed))
        }
        for (bad in listOf("", "9", "4000", "901025000195597")) refused { HandlingRules.parseValue(HandlingType.WEIGHING, bad) }
        assertEquals("Prenha", HandlingRules.parseValue(HandlingType.DIAGNOSIS, "prenha"))
        refused { HandlingRules.parseValue(HandlingType.DIAGNOSIS, "talvez") }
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

    @Test fun edicaoDoPerfilContraOComputador() {
        val edit = Profile(category = "Vaca", breed = "Nelore", brand = "77")
        assertEquals(edit, Profiles.pending(edit, Profile(category = "Novilha"), isNewer = true))
        assertEquals(Profile(breed = "Nelore", brand = "77"), Profiles.pending(edit, Profile(category = "Novilha"), isNewer = false))
        assertEquals(Profile(), Profiles.pending(edit, Profile("Vaca", breed = "Nelore", brand = "88"), isNewer = true))
        assertEquals(Profile(category = "Vaca", sex = "F"), Profiles.merge(Profile(category = "Vaca"), Profile("Novilha", "F")))
        assertEquals(Profile(category = "Vaca"), Profiles.changes(Profile("Vaca", "F"), Profile("Novilha", "F")))
    }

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
