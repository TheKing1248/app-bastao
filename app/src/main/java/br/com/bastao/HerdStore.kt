package br.com.bastao

import android.database.sqlite.SQLiteDatabase

/** O rebanho trazido do computador e as contagens feitas no celular. */
class HerdStore(private val helper: Database) {

    // --- rebanho

    /**
     * Troca o rebanho inteiro pelo do arquivo e marca as contagens que o computador já recebeu. Os animais
     * cadastrados no celular continuam enquanto a contagem deles não chegar lá. As contagens não mudam.
     */
    fun replaceHerd(file: ComputerFile) {
        val herd = file.herd
        val finished = finishedCountings()
        helper.transaction { db ->
            for (c in finished) {
                val received = (c.name to c.startedAt.toSeconds()) in file.receivedCountings
                db.update("counting", values("received" to received), "id = ?", arrayOf(c.id.toString()))
            }
            val localFarms = farms().filter { it.isLocal }
            for (h in helper.query("SELECT id, key FROM handling") { it.getLong(0) to it.getString(1) }) {
                db.update("handling", values("received" to (h.second in file.receivedHandlings)), "id = ?", arrayOf(h.first.toString()))
            }
            val local = animals("id < 0")
            val waiting = animals("id < 0 AND (id IN (SELECT i.animal_id FROM count_item i " +
                "JOIN counting c ON c.id = i.counting_id WHERE c.received = 0) OR id IN (SELECT i.animal_id " +
                "FROM handling_item i JOIN handling h ON h.id = i.handling_id WHERE h.received = 0) OR id IN (SELECT i.animal_id " +
                "FROM sale_item i JOIN sale s ON s.id = i.sale_id WHERE s.received = 0))")
            val known = HashMap<String, Animal>()
            // A marca de fogo de um vendido pode ser usada de novo: entre os dois, vale o que está no rebanho.
            for (a in herd.animals.sortedBy { it.status != Animal.IN_HERD }) for (identity in a.identities()) known.getOrPut(identity) { a }
            // O animal criado aqui que o computador já conhece passa a ter o número de lá nos manejos e no perfil.
            for (a in local) {
                val there = a.identities().firstNotNullOfOrNull(known::get) ?: continue
                val ids = arrayOf<Any>(there.id, a.id)
                db.execSQL("UPDATE OR IGNORE handling_item SET animal_id = ? WHERE animal_id = ?", ids)
                db.execSQL("UPDATE OR IGNORE sale_item SET animal_id = ? WHERE animal_id = ?", ids)
                db.execSQL("UPDATE OR IGNORE profile_edit SET animal_id = ? WHERE animal_id = ?", ids)
            }
            val kept = waiting.filter { a -> a.identities().none { it in known } }
            db.delete("farm", null, null)
            db.delete("animal", null, null)
            for (f in herd.farms) insertFarm(db, f)
            for (a in herd.animals) insertAnimal(db, a)
            for (a in kept) {
                val farm = localFarms.firstOrNull { it.id == a.farmId }
                val sameFarm = herd.farms.firstOrNull { it.name.equals(farm?.name, ignoreCase = true) }
                insertAnimal(db, if (sameFarm == null) a else a.copy(farmId = sameFarm.id))
                if (sameFarm == null && farm != null) insertFarm(db, farm)
            }
            // De uma contagem ou de um manejo à espera do computador, mesmo sem animal nenhum nela.
            for (f in localFarms) if (herd.farms.none { it.name.equals(f.name, ignoreCase = true) }) insertFarm(db, f)
            dropOrphans(db)
            restoreEdits(db, herd.animals, file.receivedEdits)
        }
    }

    /** O que foi escrito aqui vale por cima do que veio, até o computador confirmar que recebeu. */
    private fun restoreEdits(db: SQLiteDatabase, fromComputer: List<Animal>, received: Set<String>) {
        for (key in received) db.delete("profile_edit", "edit_key = ?", arrayOf(key))
        val there = fromComputer.associateBy { it.id }
        for ((id, edit) in edits()) {
            val animal = there[id]
            if (animal == null) {
                if (id > 0) db.delete("profile_edit", "animal_id = ?", arrayOf(id.toString()))
                continue
            }
            // A marca de fogo do computador nunca muda por aqui.
            updateProfile(db, id, Profile.of(edit.changed).over(animal.profile).copy(brand = animal.brand.ifEmpty { edit.changed.last() }))
        }
    }

    /** O que mudou no perfil de cada animal e o computador ainda não confirmou. */
    fun edits(): List<Pair<Long, Edit>> =
        query("SELECT animal_id, category, sex, birth, breed, brand, changed_at, edit_key, before FROM profile_edit ORDER BY changed_at") {
            it.getLong(0) to Edit(it.getString(7), List(5) { i -> it.getString(1 + i) }, Edit.unpack(it.getString(8)), it.getLong(6))
        }

    private fun insertEdit(db: SQLiteDatabase, id: Long, edit: Edit) {
        val p = Profile.of(edit.changed)
        db.insertWithOnConflict(
            "profile_edit", null, values(
                "animal_id" to id, "category" to p.category, "sex" to p.sex, "birth" to p.birth, "breed" to p.breed,
                "brand" to p.brand, "changed_at" to edit.changedAt, "edit_key" to edit.key, "before" to Edit.pack(edit.before)
            ), SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    private fun updateProfile(db: SQLiteDatabase, id: Long, p: Profile) {
        db.update(
            "animal", values("category" to p.category, "sex" to p.sex, "birth" to p.birth, "breed" to p.breed, "brand" to p.brand),
            "id = ?", arrayOf(id.toString())
        )
    }

    /**
     * Grava o que foi escrito no perfil. Campo vazio não apaga, e a marca de fogo só entra em quem não tem:
     * são as regras do computador. Lança [HandlingRefused] se algo não confere.
     */
    fun saveProfile(animal: Animal, typed: Profile, now: Long) {
        val brand = if (animal.brand.isEmpty()) typed.brand else animal.brand
        if (animal.brand.isEmpty() && brand.isNotEmpty() && animals("UPPER(brand) = ? AND id <> ? AND status = ?", brand.uppercase(), animal.id, Animal.IN_HERD).isNotEmpty()) {
            throw HandlingRefused("A marca de fogo $brand já é de outro animal.")
        }
        // Trocar só a categoria troca também o sexo que ela dizia.
        val sex = if (typed.category != animal.category && typed.sex == animal.sex) "" else typed.sex
        val new = Profile.checked(typed.copy(sex = sex, brand = brand)).over(animal.profile)
        if (new == animal.profile) return
        val before = edits().firstOrNull { it.first == animal.id }?.second ?: Edit.none(Profile.FIELDS)
        val edit = before.next(animal.profile.values, new.values, now) ?: return
        helper.transaction { db ->
            updateProfile(db, animal.id, new)
            insertEdit(db, animal.id, edit)
        }
    }

    private fun Animal.identities() = listOf(chip, visual, brand.uppercase()).filter { it.isNotEmpty() }

    private fun insertFarm(db: SQLiteDatabase, f: Farm) {
        db.insertWithOnConflict("farm", null, values("id" to f.id, "name" to f.name), SQLiteDatabase.CONFLICT_IGNORE)
    }

    private fun insertAnimal(db: SQLiteDatabase, a: Animal) {
        db.insertOrThrow(
            "animal", null, values(
                "id" to a.id, "chip" to a.chip, "visual" to a.visual, "brand" to a.brand, "name" to a.name,
                "category" to a.category, "farm_id" to a.farmId, "lot" to a.lot, "paddock" to a.paddock,
                "status" to a.status, "sex" to a.sex, "breed" to a.breed, "birth" to a.birth, "updated_at" to a.updatedAt
            )
        )
    }

    /** A fazenda com este nome; se não existe, uma nova, que o computador também vai cadastrar. */
    fun farmNamed(name: String): Farm =
        farms().firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: Farm(nextLocalId("farm"), name).also { insertFarm(helper.writableDatabase, it) }

    /** Cadastra o animal na fazenda e no lote da contagem. */
    fun register(counting: Counting, chip: String = "", visual: String = "", brand: String = ""): Animal =
        Animal(nextLocalId("animal"), chip, visual, brand, farmId = counting.farm.id, lot = counting.lot)
            .also { insertAnimal(helper.writableDatabase, it) }

    /** Cria o perfil de um chip lido num manejo, na fazenda dele. */
    fun register(
        handling: Handling, chip: String = "", visual: String = "", brand: String = "", female: Boolean = handling.type.onlyFemales
    ): Animal {
        val sex = Profile.checked(Profile(category = handling.category)).sex
        return Animal(
            nextLocalId("animal"), chip, visual, brand, category = handling.category, farmId = handling.farm.id,
            sex = sex.ifEmpty { if (female) Profile.FEMALE else "" }
        ).also { insertAnimal(helper.writableDatabase, it) }
    }

    /** Cria o perfil de um chip lido numa venda, na fazenda dela. */
    fun register(sale: Sale, chip: String = "", visual: String = "", brand: String = ""): Animal =
        Animal(nextLocalId("animal"), chip, visual, brand, farmId = sale.farm.id).also { insertAnimal(helper.writableDatabase, it) }

    // Os números de contagens antigas não podem voltar a ser usados: elas ainda apontam para eles.
    private fun nextLocalId(table: String): Long {
        val used = if (table == "farm") "SELECT farm_id FROM counting UNION ALL SELECT farm_id FROM handling UNION ALL SELECT farm_id FROM sale"
        else "SELECT animal_id FROM count_item UNION ALL SELECT animal_id FROM handling_item UNION ALL SELECT animal_id FROM sale_item"
        return query("SELECT MIN(0, (SELECT MIN(id) FROM (SELECT id FROM $table UNION ALL $used UNION ALL SELECT 0))) - 1") {
            it.getLong(0)
        }.single()
    }

    /** Um animal cadastrado aqui some junto com a última leitura dele. */
    fun dropOrphans(db: SQLiteDatabase) {
        db.execSQL("DELETE FROM animal WHERE id < 0 AND id NOT IN (SELECT animal_id FROM count_item WHERE animal_id IS NOT NULL) " +
            "AND id NOT IN (SELECT animal_id FROM handling_item) AND id NOT IN (SELECT animal_id FROM sale_item)")
        db.execSQL("DELETE FROM profile_edit WHERE animal_id < 0 AND animal_id NOT IN (SELECT id FROM animal)")
        db.execSQL("DELETE FROM farm WHERE id < 0 AND id NOT IN (SELECT farm_id FROM counting) AND id NOT IN (SELECT farm_id FROM handling) " +
            "AND id NOT IN (SELECT farm_id FROM sale) AND id NOT IN (SELECT farm_id FROM animal)")
    }

    fun farms(): List<Farm> = query("SELECT id, name FROM farm ORDER BY name COLLATE NOCASE") {
        Farm(it.getLong(0), it.getString(1))
    }

    fun lots(farmId: Long): List<String> = query(
        "SELECT DISTINCT lot FROM animal WHERE farm_id = ? AND status = ? AND lot <> '' ORDER BY lot COLLATE NOCASE",
        farmId, Animal.IN_HERD
    ) { it.getString(0) }

    /** Os lotes de todas as fazendas, para sugerir. */
    fun allLots(): List<String> =
        query("SELECT DISTINCT lot FROM animal WHERE lot <> '' ORDER BY lot COLLATE NOCASE") { it.getString(0) }

    /** Os animais que passaram nestes manejos. */
    fun handledIn(job: String): Map<Long, Animal> = animals(
        "id IN (SELECT i.animal_id FROM handling_item i JOIN handling h ON h.id = i.handling_id WHERE h.job = ?)", job
    ).associateBy { it.id }

    fun move(db: SQLiteDatabase, animalId: Long, farmId: Long, lot: String) {
        db.update("animal", values("farm_id" to farmId, "lot" to lot), "id = ?", arrayOf(animalId.toString()))
    }

    /** O brinco vai para o lugar do que era do mesmo tipo: chip por chip, número por número. */
    fun setTag(db: SQLiteDatabase, animalId: Long, key: String, numbered: Boolean) {
        db.update("animal", values((if (numbered) "visual" else "chip") to key), "id = ?", arrayOf(animalId.toString()))
    }

    /** O animal que tem este chip ou este brinco numerado. */
    fun animalByTag(key: String): Animal? =
        animals(if (key.startsWith("V-")) "visual = ?" else "chip = ?", key).firstOrNull()

    fun animal(id: Long): Animal? = animals("id = ?", id).firstOrNull()

    fun hasAnimals(farmId: Long) = animals("farm_id = ?", farmId).isNotEmpty()

    /**
     * Animais com este chip, número do brinco (de qualquer cor) ou marca de fogo; os do rebanho primeiro.
     * Sem um número igual, aceita diferença nos zeros à esquerda.
     */
    /** Os que estão no rebanho, os do computador primeiro. */
    /** O rótulo de cada animal, também dos que já saíram do rebanho. */
    fun labels(): Map<Long, Label> = animals("1 = 1").associate { it.id to it.label }

    fun all(): List<Animal> = animals("status = ?", Animal.IN_HERD).sortedBy { it.isLocal }

    /** O que mais ajuda a reconhecer o animal, além do que já está grande na tela: "Vaca · 4 anos · marca 77 · lote Dez". */
    fun whoIs(a: Animal): String = listOf(
        a.category, Age.describe(a.birth), if (a.brand.isEmpty() || a.visual.isEmpty()) "" else "marca ${a.brand}",
        if (a.lot.isEmpty()) "" else lotLabel(a.lot)
    ).filter { it.isNotEmpty() }.joinToString(" · ")

    fun find(text: String): List<Animal> {
        val clean = text.replace(Regex("[\\s.\\-_/]"), "").uppercase()
        if (clean.isEmpty()) return emptyList()
        val short = clean.trimStart('0')
        val near = animals("chip = ? OR brand <> '' OR visual <> ''", clean).filter { a ->
            a.keys().any { it.trimStart('0') == short }
        }
        return near.filter { clean in it.keys() }.ifEmpty { near }.sortedBy { it.status != Animal.IN_HERD }
    }

    private fun Animal.keys() =
        listOf(chip, brand.uppercase(), visual.substringAfterLast('-')).filter { it.isNotEmpty() }

    private fun animals(where: String, vararg args: Any): List<Animal> = query(
        "SELECT id, chip, visual, brand, name, category, farm_id, lot, paddock, status, sex, breed, birth, updated_at FROM animal WHERE $where ORDER BY id",
        *args
    ) {
        Animal(
            it.getLong(0), it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5),
            it.getLong(6), it.getString(7), it.getString(8), it.getString(9),
            it.getString(10), it.getString(11), it.getString(12), it.getLong(13)
        )
    }

    /** Onde o animal consta: "Vaca · Boa Vista · lote L1". */
    fun describe(animal: Animal): String = listOf(
        animal.category,
        farmName(animal.farmId).orEmpty(),
        animal.lot.let { if (it.isEmpty()) "" else lotLabel(it) },
        animal.status.let { if (it == Animal.IN_HERD) "" else it },
    ).filter { it.isNotEmpty() }.joinToString(" · ")

    fun farmOf(animal: Animal): String = farmName(animal.farmId).orEmpty()

    private fun farmName(id: Long): String? =
        query("SELECT name FROM farm WHERE id = ?", id) { it.getString(0) }.firstOrNull()

    // --- contagens

    fun openCounting(): Counting? = countings("finished_at IS NULL").firstOrNull()

    /** A mais recente primeiro. */
    fun finishedCountings(): List<Counting> = countings("finished_at IS NOT NULL")

    /** As que o computador ainda não confirmou, na ordem em que foram feitas. */
    fun countingsToSend(): List<Counting> = countings("finished_at IS NOT NULL AND received = 0").reversed()

    private fun countings(where: String): List<Counting> = query(
        "SELECT id, name, farm_id, farm_name, lot, responsible, started_at, finished_at, registers " +
            "FROM counting WHERE $where ORDER BY id DESC"
    ) {
        Counting(
            it.getLong(0), it.getString(1), Farm(it.getLong(2), it.getString(3)), it.getString(4), it.getString(5),
            it.getLong(6), if (it.isNull(7)) null else it.getLong(7), it.getInt(8) != 0
        )
    }

    fun start(name: String, farm: Farm, lot: String, responsible: String, registers: Boolean, now: Long) {
        check(openCounting() == null)
        helper.writableDatabase.insertOrThrow(
            "counting", null, values(
                "name" to name, "farm_id" to farm.id, "farm_name" to farm.name, "lot" to lot,
                "responsible" to responsible, "started_at" to now, "registers" to registers
            )
        )
    }

    /** Um animal passou pela contagem. Devolve nulo se ele já tinha sido lido. */
    fun countAnimal(counting: Counting, animal: Animal, rawLine: String, now: Long): CountItem? {
        if (exists("SELECT 1 FROM count_item WHERE counting_id = ? AND animal_id = ?", counting.id, animal.id)) return null
        val (result, detail) = CountRules.evaluate(animal, counting.farm.id, counting.lot, ::farmName)
        return insertItem(helper.writableDatabase, counting.id, animal, animal.chip, result, detail, rawLine, now)
    }

    /** Um chip que não está em nenhum animal. Devolve nulo se ele já tinha sido lido. */
    fun countUnknownChip(counting: Counting, chip: String, rawLine: String, now: Long): CountItem? {
        if (exists("SELECT 1 FROM count_item WHERE counting_id = ? AND chip = ?", counting.id, chip)) return null
        return insertItem(helper.writableDatabase, counting.id, null, chip, CountResult.NO_ANIMAL, "", rawLine, now)
    }

    private fun insertItem(
        db: SQLiteDatabase, countingId: Long, animal: Animal?, chip: String, result: CountResult, detail: String,
        rawLine: String, now: Long
    ): CountItem {
        val name = animal?.label?.oneLine ?: Tag(chip).formatted
        val id = db.insertOrThrow(
            "count_item", null, values(
                "counting_id" to countingId, "animal_id" to animal?.id, "chip" to chip,
                "visual" to animal?.visual.orEmpty(), "brand" to animal?.brand.orEmpty(), "label" to name,
                "read_at" to now, "result" to result.key, "detail" to detail, "raw_line" to rawLine
            )
        )
        return CountItem(
            id, animal?.id, chip, animal?.visual.orEmpty(), animal?.brand.orEmpty(), name, now, result, detail, rawLine
        )
    }

    fun deleteItem(id: Long) = helper.transaction { db ->
        db.delete("count_item", "id = ?", arrayOf(id.toString()))
        dropOrphans(db)
    }

    fun deleteCounting(id: Long) = helper.transaction { db ->
        db.delete("counting", "id = ?", arrayOf(id.toString()))
        dropOrphans(db)
    }

    /** Tudo o que foi lido, o mais recente primeiro; numa contagem finalizada, também quem faltou. */
    fun items(countingId: Long): List<CountItem> = query(
        "SELECT id, animal_id, chip, visual, brand, label, read_at, result, detail, raw_line " +
            "FROM count_item WHERE counting_id = ? ORDER BY id DESC", countingId
    ) { c ->
        CountItem(
            c.getLong(0), if (c.isNull(1)) null else c.getLong(1), c.getString(2), c.getString(3), c.getString(4),
            c.getString(5), c.getLong(6), CountResult.entries.first { it.key == c.getString(7) }, c.getString(8),
            c.getString(9)
        )
    }

    /** Quem deveria estar ali e ainda não foi lido. */
    fun missing(counting: Counting): List<Animal> {
        val seen = query("SELECT animal_id FROM count_item WHERE counting_id = ? AND animal_id IS NOT NULL", counting.id) {
            it.getLong(0)
        }.toSet()
        return animals("farm_id = ?", counting.farm.id)
            .filter { it.id !in seen && CountRules.isExpected(it, counting.farm.id, counting.lot) }
    }

    fun summary(counting: Counting): CountSummary {
        val results = items(counting.id).groupingBy { it.result }.eachCount()
        val counted = results[CountResult.COUNTED] ?: 0
        val missing =
            if (counting.finishedAt == null) missing(counting).size else results[CountResult.MISSING] ?: 0
        val others = results.filterKeys { it != CountResult.COUNTED && it != CountResult.MISSING }.values.sum()
        return CountSummary(counted + missing, counted, missing, others)
    }

    /** Fecha a contagem e grava a lista de quem faltou, que não muda mais. */
    fun finish(counting: Counting, now: Long) {
        val missing = missing(counting)
        helper.transaction { db ->
            for (a in missing) insertItem(db, counting.id, a, a.chip, CountResult.MISSING, "", "", now)
            db.update("counting", values("finished_at" to now), "id = ?", arrayOf(counting.id.toString()))
        }
    }

    // --- SQL

    private fun exists(sql: String, vararg args: Any) = query(sql, *args) { true }.isNotEmpty()

    private fun <T> query(sql: String, vararg args: Any, read: (android.database.Cursor) -> T): List<T> =
        helper.query(sql, *args, read = read)
}
