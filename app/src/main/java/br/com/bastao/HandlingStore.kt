package br.com.bastao

import android.database.sqlite.SQLiteDatabase
import java.util.UUID

/**
 * Os manejos feitos no celular, as IATFs em andamento e o que o computador contou de cada animal.
 * O que veio do computador só muda quando chega um arquivo dele; o que foi feito aqui soma por cima
 * até ele confirmar que recebeu.
 */
class HandlingStore(private val helper: Database, private val herd: HerdStore) {

    // --- o que vem do computador

    /** Chame depois de [HerdStore.replaceHerd]: os animais criados aqui já têm o número do computador, e o que ele
     * já recebeu está marcado. */
    fun replace(file: ComputerFile) = helper.transaction { db ->
        db.execSQL("DELETE FROM iatf WHERE key NOT IN (SELECT iatf_key FROM handling WHERE received = 0)")
        db.delete("iatf_done", null, null)
        db.delete("animal_history", null, null)
        db.delete("suggestion", null, null)
        for ((iatf, stages) in file.iatfs) {
            insertIatf(db, iatf, fromComputer = true)
            for ((day, animals) in stages) for (animal in animals) {
                db.insertOrThrow("iatf_done", null, values("iatf_key" to iatf.key, "day" to day, "animal_id" to animal))
            }
        }
        for ((animal, lines) in file.history) for ((date, text) in lines) {
            db.insertOrThrow("animal_history", null, values("animal_id" to animal, "date" to date, "text" to text))
        }
        for ((kind, options) in file.suggestions) for (text in options) {
            db.insertOrThrow("suggestion", null, values("kind" to kind, "text" to text))
        }
    }

    private fun insertIatf(db: SQLiteDatabase, iatf: Iatf, fromComputer: Boolean) {
        db.insertWithOnConflict(
            "iatf", null, values(
                "key" to iatf.key, "name" to iatf.name, "days" to iatf.days.joinToString(","), "d0" to iatf.d0,
                "from_computer" to fromComputer
            ), SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    // --- IATF

    /** As que ainda têm etapa por fazer, a mais nova primeiro. */
    fun ongoingIatfs(): List<Pair<Iatf, List<IatfStage>>> =
        iatfs("1 = 1").map { it to stages(it) }.filterNot { HandlingRules.isOver(it.second) }

    private fun iatfs(where: String, vararg args: Any) =
        helper.query("SELECT key, name, days, d0 FROM iatf WHERE $where ORDER BY d0 DESC, rowid DESC", *args) {
            Iatf(it.getString(0), it.getString(1), it.getString(2).split(",").map(String::toInt), it.getLong(3))
        }

    fun stages(iatf: Iatf): List<IatfStage> {
        val expected = doneIn(iatf.key, 0)
        return iatf.days.map { IatfStage(it, doneIn(iatf.key, it), expected) }
    }

    /** Quem já passou na etapa, no computador ou aqui. */
    private fun doneIn(iatfKey: String, day: Int): Set<Long> = helper.query(
        "SELECT animal_id FROM iatf_done WHERE iatf_key = ? AND day = ? UNION " +
            "SELECT i.animal_id FROM handling_item i JOIN handling h ON h.id = i.handling_id " +
            "WHERE h.received = 0 AND h.iatf_key = ? AND h.day = ?", iatfKey, day, iatfKey, day
    ) { it.getLong(0) }.toSet()

    /** Quem passou no D0 e ainda não nesta etapa. */
    fun missing(handling: Handling): List<Animal> {
        val iatf = handling.iatf ?: return emptyList()
        if (handling.day == 0) return emptyList()
        return (doneIn(iatf.key, 0) - doneIn(iatf.key, handling.day)).mapNotNull(herd::animal)
            .filter { it.status == Animal.IN_HERD }
    }

    // --- manejos

    fun open(): Handling? = handlings("h.finished_at IS NULL").firstOrNull()

    /** O mais recente primeiro. */
    fun finished(): List<Handling> = handlings("h.finished_at IS NOT NULL")

    /** Os que o computador ainda não confirmou, na ordem em que foram feitos. */
    fun toSend(): List<Handling> = handlings("h.finished_at IS NOT NULL AND h.received = 0").reversed()

    private fun handlings(where: String, vararg args: Any): List<Handling> = helper.query(
        "SELECT h.id, h.key, h.type, h.name, h.product, h.dose, h.reason, h.semen, h.inseminator, h.note, h.iatf_key, " +
            "h.iatf_name, h.iatf_days, h.iatf_d0, h.day, h.farm_id, h.farm_name, h.category, h.date, h.started_at, " +
            "h.finished_at, h.sent, h.received, (SELECT COUNT(*) FROM handling_item i WHERE i.handling_id = h.id) " +
            "FROM handling h WHERE $where ORDER BY h.id DESC", *args
    ) { c ->
        val type = checkNotNull(HandlingType.of(c.getString(2)))
        Handling(
            c.getLong(0), c.getString(1), type,
            HandlingFields(c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getString(7), c.getString(8), c.getString(9)),
            if (type != HandlingType.IATF) null
            else Iatf(c.getString(10), c.getString(11), c.getString(12).split(",").map(String::toInt), c.getLong(13)),
            c.getInt(14), Farm(c.getLong(15), c.getString(16)), c.getString(17), c.getLong(18), c.getLong(19),
            if (c.isNull(20)) null else c.getLong(20), c.getInt(21) != 0, c.getInt(22) != 0, c.getInt(23)
        )
    }

    /**
     * Começa um manejo. Uma IATF sem [iatf] é nova: [days] são as etapas dela, e [date] é o D0.
     * Lança [HandlingRefused] com o que falta.
     */
    fun start(
        type: HandlingType, chooseFarm: () -> Farm, date: Long, typed: HandlingFields, category: String, now: Long,
        iatf: Iatf? = null, day: Int = 0, days: String = HandlingRules.DEFAULT_DAYS
    ) {
        check(open() == null)
        HandlingRules.missingField(type, typed)?.let { throw HandlingRefused(it) }
        if (date > now) throw HandlingRefused("A data não pode ser no futuro.")
        val profile = Profile.checked(Profile(category = category))
        if (type.onlyFemales && profile.sex == Profile.MALE) throw HandlingRefused("${type.title} é só para fêmea.")
        val protocol = when {
            type != HandlingType.IATF -> null
            iatf != null -> iatf
            else -> Iatf(newKey(), typed.name.ifEmpty { "IATF ${formatDay(date)}" }, HandlingRules.parseDays(days), date)
        }
        if (iatf != null && day > 0 && date <= iatf.d0) {
            throw HandlingRefused("O D$day tem de ser depois do D0, que foi em ${formatDay(iatf.d0)}.")
        }
        // Só a inseminação, a última etapa, tem sêmen e inseminador.
        val last = protocol != null && day == protocol.days.last()
        val fields = typed.copy(
            name = if (type == HandlingType.OTHER) typed.name else "",
            semen = if (last) typed.semen else "", inseminator = if (last) typed.inseminator else ""
        )
        helper.transaction { db ->
            val farm = chooseFarm()
            if (protocol != null && iatf == null) insertIatf(db, protocol, fromComputer = false)
            db.insertOrThrow(
                "handling", null, values(
                    "key" to newKey(), "type" to type.key, "name" to fields.name, "product" to fields.product,
                    "dose" to fields.dose, "reason" to fields.reason, "semen" to fields.semen,
                    "inseminator" to fields.inseminator, "note" to fields.note, "iatf_key" to protocol?.key.orEmpty(),
                    "iatf_name" to protocol?.name.orEmpty(), "iatf_days" to protocol?.days?.joinToString(",").orEmpty(),
                    "iatf_d0" to (protocol?.d0 ?: 0L), "day" to day, "farm_id" to farm.id, "farm_name" to farm.name,
                    "category" to profile.category, "date" to date, "started_at" to now
                )
            )
        }
    }

    private fun newKey() = UUID.randomUUID().toString().replace("-", "")

    /** O animal já passou neste manejo ou, na IATF, nesta etapa. */
    fun alreadyDone(handling: Handling, animal: Animal): Boolean =
        handling.iatf?.let { animal.id in doneIn(it.key, handling.day) }
            ?: helper.query("SELECT 1 FROM handling_item WHERE handling_id = ? AND animal_id = ?", handling.id, animal.id) { true }.isNotEmpty()

    /** Grava que o animal passou. Lança [HandlingRefused] se ele não pode entrar. */
    fun record(handling: Handling, animal: Animal, rawLine: String, now: Long, value: String = "", isNew: Boolean = false): HandlingResult {
        HandlingRules.checkAnimal(handling.type, animal)
        val checked = if (handling.type.hasValue) HandlingRules.parseValue(handling.type, value) else ""
        if (alreadyDone(handling, animal)) return HandlingResult.ALREADY_DONE
        val outOfD0 = handling.iatf != null && handling.day > 0 && animal.id !in doneIn(handling.iatf.key, 0)
        helper.writableDatabase.insertOrThrow(
            "handling_item", null, values(
                "handling_id" to handling.id, "animal_id" to animal.id, "chip" to animal.chip, "visual" to animal.visual,
                "brand" to animal.brand, "value" to checked, "done_at" to now, "raw_line" to rawLine
            )
        )
        return when {
            isNew -> HandlingResult.NEW_ANIMAL
            outOfD0 -> HandlingResult.NOT_IN_D0
            else -> HandlingResult.DONE
        }
    }

    fun items(handlingId: Long): List<HandlingItem> = helper.query(
        "SELECT id, animal_id, chip, visual, brand, value, done_at, raw_line FROM handling_item WHERE handling_id = ? ORDER BY id DESC",
        handlingId
    ) {
        HandlingItem(
            it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5), it.getLong(6), it.getString(7)
        )
    }

    fun deleteItem(id: Long) = helper.transaction { db ->
        db.delete("handling_item", "id = ?", arrayOf(id.toString()))
        herd.dropOrphans(db)
    }

    /** Sem nenhum animal, o manejo é apagado. */
    fun finish(handling: Handling, now: Long) {
        if (items(handling.id).isEmpty()) return delete(handling.id)
        helper.writableDatabase.update("handling", values("finished_at" to now), "id = ?", arrayOf(handling.id.toString()))
    }

    /** Só vale enquanto ele não saiu num arquivo. */
    fun reopen(handling: Handling) {
        check(!handling.sent && !handling.received && open() == null)
        helper.writableDatabase.update("handling", values("finished_at" to null), "id = ?", arrayOf(handling.id.toString()))
    }

    fun markSent(handlings: List<Handling>) = handlings.forEach {
        helper.writableDatabase.update("handling", values("sent" to true), "id = ?", arrayOf(it.id.toString()))
    }

    fun delete(id: Long) = helper.transaction { db ->
        db.delete("handling", "id = ?", arrayOf(id.toString()))
        db.execSQL("DELETE FROM iatf WHERE from_computer = 0 AND key NOT IN (SELECT iatf_key FROM handling)")
        herd.dropOrphans(db)
    }

    // --- consulta

    /** Os manejos de um animal, o mais recente primeiro: "22/12/2026 · Vacina Raiva". */
    fun history(animalId: Long): List<String> {
        val here = helper.query(
            "SELECT i.handling_id, i.value FROM handling_item i JOIN handling h ON h.id = i.handling_id " +
                "WHERE i.animal_id = ? AND h.received = 0", animalId
        ) { it.getLong(0) to it.getString(1) }.map { (id, value) ->
            val h = handlings("h.id = ?", id).single()
            h.date to h.describe(value)
        }
        val there = helper.query("SELECT date, text FROM animal_history WHERE animal_id = ? ORDER BY rowid", animalId) {
            it.getLong(0) to it.getString(1)
        }
        return (here + there).sortedByDescending { it.first }.map { (date, text) -> "${formatDay(date)} · $text" }
    }

    /** O que já foi escrito num campo, para sugerir: primeiro o que foi escrito aqui. */
    fun suggestions(field: SuggestedField, type: HandlingType? = null): List<String> {
        val filter = if (type == null) "" else "AND type = '${type.key}'"
        val here = helper.query("SELECT DISTINCT ${field.column} FROM handling WHERE ${field.column} <> '' $filter ORDER BY id DESC") { it.getString(0) }
        val kind = field.key + if (type == null) "" else ".${type.key}"
        return (here + helper.query("SELECT text FROM suggestion WHERE kind = ? ORDER BY rowid", kind) { it.getString(0) })
            .distinctBy { it.lowercase() }
    }
}

/** [key] é o nome no arquivo do computador. */
enum class SuggestedField(val key: String, val column: String) {
    PRODUCT("produtos", "product"), DOSE("doses", "dose"), REASON("motivos", "reason"), NAME("nomes", "name"),
    SEMEN("semens", "semen"), INSEMINATOR("inseminadores", "inseminator")
}
