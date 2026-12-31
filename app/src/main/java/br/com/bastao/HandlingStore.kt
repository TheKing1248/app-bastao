package br.com.bastao

import android.database.sqlite.SQLiteDatabase

/**
 * Os manejos feitos no celular, as IATFs em andamento e o que o computador contou de cada animal.
 * O que veio do computador só muda quando chega um arquivo dele; o que foi feito aqui soma por cima
 * até ele confirmar que recebeu.
 */
class HandlingStore(
    private val helper: Database, private val herd: HerdStore, private val stock: StockStore, val lists: ListStore
) {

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
        file.doneHandlings?.let { all ->
            db.delete("computer_handling", null, null)
            db.delete("computer_handling_item", null, null)
            db.delete("computer_history", null, null)
            db.insertOrThrow("computer_history", null, values("sent" to 1))
            for (h in all) {
                if (HandlingType.of(h.type) == null) continue // um tipo que este aplicativo ainda não conhece
                db.insertOrThrow("computer_handling", null, values(
                    "key" to h.key, "job" to h.job.ifEmpty { h.key }, "type" to h.type, "title" to h.title, "product" to h.product,
                    "date" to h.date, "farm" to h.farm
                ))
                for ((animal, value) in h.animals) {
                    db.insertOrThrow("computer_handling_item", null, values("handling_key" to h.key, "animal_id" to animal, "value" to value))
                }
            }
        }
        lists.replace(db, file)
        reapply(db)
    }

    /** Os lotes e as trocas de brinco que o computador ainda não recebeu valem por cima do que veio dele,
     * menos quando ele também mudou o animal: aí vale o de lá, como ele mesmo vai decidir. */
    private fun reapply(db: SQLiteDatabase) {
        val waiting = handlings("h.received = 0 AND h.type IN ('lugar', 'troca')").flatMap { h -> items(h.id).map { h to it } }
        for ((h, i) in waiting.sortedBy { it.second.id }) {
            val animal = herd.animal(i.animalId) ?: continue
            val before = i.before ?: continue
            if (h.type == HandlingType.PLACE) {
                val farm = herd.farms().firstOrNull { it.name.equals(h.farm.name, ignoreCase = true) } ?: continue
                if (animal.lot.equals(before.lot, ignoreCase = true)) herd.move(db, animal.id, farm.id, h.fields.name)
            } else {
                val numbered = i.value.startsWith("V-")
                val there = if (numbered) animal.visual else animal.chip
                val free = herd.animalByTag(i.value) == null
                if (free && there == (if (numbered) i.visual else i.chip)) putTag(db, animal.id, there, i.value, h.fields.reason)
            }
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

    /** Os manejos do trabalho em andamento, na ordem em que foram postos. */
    fun openJob(): List<Handling> = handlings("h.finished_at IS NULL").reversed()

    /** O primeiro do trabalho em andamento: a fazenda, a data e a categoria valem para todos. */
    fun open(): Handling? = openJob().firstOrNull()

    /** O mais recente primeiro. */
    fun finished(): List<Handling> = handlings("h.finished_at IS NOT NULL")

    /**
     * Os já feitos, agrupados pelo trabalho: as vacinas e a pesagem do mesmo dia de curral são um manejo só.
     * O mais recente primeiro; dentro de cada um, na ordem em que foram postos.
     */
    fun finishedJobs(): List<List<Handling>> =
        finished().groupBy { it.job.ifEmpty { it.key } }.values.map { it.reversed() }

    /** Os que o computador ainda não confirmou, na ordem em que foram feitos. */
    fun toSend(): List<Handling> = handlings("h.finished_at IS NOT NULL AND h.received = 0").reversed()

    private fun handlings(where: String, vararg args: Any): List<Handling> = helper.query(
        "SELECT h.id, h.key, h.type, h.name, h.product, h.dose, h.reason, h.semen, h.inseminator, h.note, h.iatf_key, " +
            "h.iatf_name, h.iatf_days, h.iatf_d0, h.day, h.farm_id, h.farm_name, h.category, h.date, h.started_at, " +
            "h.finished_at, h.sent, h.received, h.job, h.in_list, (SELECT COUNT(*) FROM handling_item i WHERE i.handling_id = h.id) " +
            "FROM handling h WHERE $where ORDER BY h.id DESC", *args
    ) { c ->
        val type = checkNotNull(HandlingType.of(c.getString(2)))
        Handling(
            c.getLong(0), c.getString(1), type,
            HandlingFields(c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getString(7), c.getString(8), c.getString(9)),
            if (type != HandlingType.IATF) null
            else Iatf(c.getString(10), c.getString(11), c.getString(12).split(",").map(String::toInt), c.getLong(13)),
            c.getInt(14), Farm(c.getLong(15), c.getString(16)), c.getString(17), c.getLong(18), c.getLong(19),
            if (c.isNull(20)) null else c.getLong(20), c.getInt(21) != 0, c.getInt(22) != 0, c.getInt(25), c.getString(23), c.getInt(24) != 0
        )
    }

    /**
     * Começa um trabalho com um ou mais manejos. Uma IATF sem [Planned.iatf] é nova, e [date] é o D0 dela.
     * Lança [HandlingRefused] com o que falta, sem gravar nada.
     */
    fun start(plan: List<Planned>, chooseFarm: () -> Farm, date: Long, category: String, now: Long) {
        if (open() != null) throw HandlingRefused("Já há um manejo em andamento.")
        if (plan.isEmpty()) throw HandlingRefused("Escolha pelo menos um manejo.")
        if (date > now) throw HandlingRefused("A data não pode ser no futuro.")
        val profile = Profile.checked(Profile(category = category))
        plan.firstOrNull { it.type.onlyFemales && profile.sex == Profile.MALE }?.let { throw HandlingRefused("${it.type.title} é só para fêmea.") }
        plan.forEach { check(it, date) }
        helper.transaction { db ->
            val farm = chooseFarm()
            val job = Edit.newKey()
            for (item in plan) insert(db, item, job, farm, date, profile.category, now, inList = true)
        }
    }

    /** Mais um manejo no trabalho em andamento. Se já há um igual, é ele que volta à lista. Devolve o número. */
    fun add(item: Planned, inList: Boolean, now: Long): Long {
        val job = openJob()
        val first = job.firstOrNull() ?: throw HandlingRefused("Comece um manejo primeiro.")
        val same = job.firstOrNull { it.planned().identity() == item.identity() && it.iatf?.key == item.iatf?.key }
        if (same != null) {
            if (inList) setInList(same.id, true)
            return same.id
        }
        if (item.type == HandlingType.IATF && job.any { it.iatf != null }) throw HandlingRefused("Já há uma IATF neste trabalho.")
        check(item, first.date)
        var id = 0L
        helper.transaction { db -> id = insert(db, item, first.job, first.farm, first.date, first.category, now, inList) }
        return id
    }

    /** Troca a lista do trabalho por esta, com os manejos que faltarem. */
    fun addAll(plan: List<Planned>, now: Long) = helper.transaction { useList(plan.map { add(it, inList = true, now = now) }) }

    private fun check(item: Planned, date: Long) {
        HandlingRules.missingField(item.type, item.fields)?.let { throw HandlingRefused(it) }
        if (item.type != HandlingType.IATF) return
        if (item.iatf == null && item.day > 0) throw HandlingRefused("Não há IATF em andamento para o D${item.day}. Ela começa pelo D0.")
        if (item.iatf != null && item.day > 0 && date <= item.iatf.d0) {
            throw HandlingRefused("O D${item.day} tem de ser depois do D0, que foi em ${formatDay(item.iatf.d0)}.")
        }
    }

    private fun insert(
        db: SQLiteDatabase, item: Planned, job: String, farm: Farm, date: Long, category: String, now: Long, inList: Boolean
    ): Long {
        val protocol = when {
            item.type != HandlingType.IATF -> null
            item.iatf != null -> item.iatf
            else -> Iatf(Edit.newKey(), item.fields.name.ifEmpty { "IATF ${formatDay(date)}" }, item.days, date).also { insertIatf(db, it, fromComputer = false) }
        }
        // Só a inseminação, a última etapa, tem sêmen e inseminador.
        val last = protocol != null && item.day == protocol.days.last()
        val fields = item.fields.copy(
            name = if (item.type == HandlingType.IATF) "" else item.fields.name,
            semen = if (last) item.fields.semen else "", inseminator = if (last) item.fields.inseminator else ""
        )
        return db.insertOrThrow(
            "handling", null, values(
                "key" to Edit.newKey(), "type" to item.type.key, "name" to fields.name, "product" to fields.product,
                "dose" to fields.dose, "reason" to fields.reason, "semen" to fields.semen,
                "inseminator" to fields.inseminator, "note" to fields.note, "iatf_key" to protocol?.key.orEmpty(),
                "iatf_name" to protocol?.name.orEmpty(), "iatf_days" to protocol?.days?.joinToString(",").orEmpty(),
                "iatf_d0" to (protocol?.d0 ?: 0L), "day" to item.day, "farm_id" to farm.id, "farm_name" to farm.name,
                "category" to category, "date" to date, "started_at" to now, "job" to job, "in_list" to inList
            )
        )
    }

    // --- a lista dos próximos animais

    /** Quem já passou fica como está. */
    fun setInList(id: Long, inList: Boolean) {
        helper.writableDatabase.update("handling", values("in_list" to inList), "id = ?", arrayOf(id.toString()))
    }

    fun useList(ids: List<Long>) = helper.transaction { for (h in openJob()) setInList(h.id, h.id in ids) }

    private fun noteList(db: SQLiteDatabase, job: String, ids: List<Long>) {
        if (ids.isEmpty()) return
        db.insertWithOnConflict("job_list", null, values("job" to job, "handlings" to ids.sorted().joinToString(",")), SQLiteDatabase.CONFLICT_IGNORE)
    }

    /** As listas com que algum animal passou neste trabalho, na ordem em que surgiram. */
    private fun usedLists(job: List<Handling>): List<List<Handling>> {
        val byId = job.filter { it.type != HandlingType.SWAP }.associateBy { it.id }
        return helper.query("SELECT handlings FROM job_list WHERE job = ? ORDER BY rowid", job.firstOrNull()?.job.orEmpty()) {
            it.getString(0).split(",").mapNotNull { id -> byId[id.toLong()] }
        }.filter { it.isNotEmpty() }.distinct()
    }

    /** As usadas e a de agora, para voltar a uma delas com um toque. */
    fun jobLists(job: List<Handling>): List<List<Handling>> = (usedLists(job) + listOf(current(job))).filter { it.isNotEmpty() }.distinct()

    fun current(job: List<Handling>) = job.filter { it.inList && it.type != HandlingType.SWAP }

    /** O animal já passou neste manejo ou, na IATF, nesta etapa. */
    fun alreadyDone(handling: Handling, animal: Animal): Boolean =
        handling.iatf?.let { animal.id in doneIn(it.key, handling.day) }
            ?: helper.query("SELECT 1 FROM handling_item WHERE handling_id = ? AND animal_id = ?", handling.id, animal.id) { true }.isNotEmpty()

    /**
     * Um animal passou: recebe a lista inteira, menos o que pede uma resposta. Sem [known], o chip cria o perfil.
     * Quem já passou neste trabalho não recebe de novo: o que mudou nele foi de propósito.
     */
    fun pass(known: Animal?, chip: String, rawLine: String, now: Long): Passed {
        val job = openJob()
        val list = current(job)
        if (list.isEmpty()) throw HandlingRefused("Nenhum manejo está ligado. Toque em Mudar.")
        val has = known?.let { itemsOf(job, it.id).filterKeys { h -> h.type != HandlingType.SWAP } }.orEmpty()
        var animal = known
        val results = HashSet<HandlingResult>()
        val refused = ArrayList<Pair<Handling, String>>()
        val asks = ArrayList<Handling>()
        helper.transaction { db ->
            for (h in list) {
                try {
                    animal?.let { HandlingRules.checkAnimal(h.type, it) }
                } catch (e: HandlingRefused) {
                    if (has.isEmpty()) refused += h to e.message.orEmpty()
                    continue
                }
                if (h.type.hasValue) {
                    if (has.keys.none { it.id == h.id }) asks += h
                    continue
                }
                if (has.isNotEmpty()) continue
                val isNew = animal == null
                val passing = animal ?: herd.register(h, chip, female = list.any { it.type.onlyFemales }).also { animal = it }
                results += record(h, passing, rawLine, now, isNew = isNew)
            }
            if (refused.isNotEmpty() && results.isEmpty() && asks.isEmpty()) throw HandlingRefused(refused.first().second)
            if (has.isEmpty()) noteList(db, job.first().job, list.map { it.id })
        }
        return Passed(animal?.let { herd.animal(it.id) }, results, refused, asks, has.isNotEmpty())
    }

    /** Põe ou tira um manejo de um animal só. A lista que ele passou a ter fica à mão para os próximos. */
    fun change(handling: Handling, animal: Animal, done: Boolean, now: Long, value: String = "") = helper.transaction { db ->
        if (done) record(handling, animal, "", now, value) else itemsOf(openJob(), animal.id).entries.firstOrNull { it.key.id == handling.id }?.let { undo(db, handling, it.value) }
        noteList(db, handling.job, itemsOf(openJob(), animal.id).keys.filter { it.type != HandlingType.SWAP }.map { it.id })
        herd.dropOrphans(db)
    }

    /** Tira o animal do trabalho inteiro, do último para o primeiro, para o lote e o brinco voltarem ao que eram. */
    fun remove(animalId: Long) = helper.transaction { db ->
        for ((h, item) in itemsOf(openJob(), animalId).entries.sortedByDescending { it.value.id }) undo(db, h, item)
        herd.dropOrphans(db)
    }

    /** O que foi feito num animal neste trabalho. */
    fun itemsOf(job: List<Handling>, animalId: Long): Map<Handling, HandlingItem> {
        val byId = job.associateBy { it.id }
        return itemsWhere("animal_id = ? AND handling_id IN (${byId.keys.joinToString(",")})", animalId)
            .reversed().associateBy { byId.getValue(it.handlingId) }
    }

    /** Todos os animais do trabalho, o último a passar primeiro. */
    fun passedIn(job: List<Handling>): List<Pair<Long, Map<Handling, HandlingItem>>> {
        val byId = job.associateBy { it.id }
        return itemsWhere("handling_id IN (${byId.keys.joinToString(",")})").groupBy { it.animalId }.map { (animal, items) ->
            animal to items.sortedBy { it.handlingId }.associateBy { byId.getValue(it.handlingId) }
        }
    }

    // --- troca de brinco

    /**
     * O animal continua o mesmo, com outro brinco. [newTag] é um chip ou V-COR-NÚMERO. Sem trabalho em andamento, a
     * troca vira um manejo inteiro, já finalizado, que é devolvido para poder ser desfeito. Lança [HandlingRefused].
     */
    fun swap(animal: Animal, newTag: String, reason: String, rawLine: String, now: Long): Handling? {
        var alone: Handling? = null
        helper.transaction { db -> alone = swap(db, animal, newTag, reason, rawLine, now) }
        return alone
    }

    private fun swap(db: SQLiteDatabase, animal: Animal, newTag: String, reason: String, rawLine: String, now: Long): Handling? {
        val numbered = newTag.startsWith("V-")
        val old = if (numbered) animal.visual else animal.chip
        if (newTag == old) throw HandlingRefused("O animal já está com este brinco.")
        herd.animalByTag(newTag)?.let { throw HandlingRefused("Este brinco já está em ${it.label.oneLine}.") }
        val status = stock.tag(newTag)?.status
        if (status != null && status != TagStatus.IN_STOCK) {
            throw HandlingRefused("Este brinco consta como ${TagStatus.describe(status).lowercase()}. Dê entrada nele antes de usar.")
        }
        val kind = if (numbered) HandlingRules.NUMBER else HandlingRules.CHIP
        val job = openJob()
        if (job.isNotEmpty() && itemsOf(job, animal.id).keys.any { it.type == HandlingType.SWAP && it.fields.name == kind }) {
            throw HandlingRefused("O brinco deste animal já foi trocado neste trabalho. Para corrigir, tire a troca antes.")
        }
        val item = Planned(HandlingType.SWAP, HandlingFields(name = kind, reason = reason))
        val alone = open() == null
        val id = if (alone) {
            val farm = herd.farms().firstOrNull { it.id == animal.farmId } ?: throw HandlingRefused("O animal está sem fazenda.")
            insert(db, item, Edit.newKey(), farm, HandlingRules.midnight(now), "", now, inList = false)
        } else add(item, inList = false, now = now)
        record(openJob().first { it.id == id }, animal, rawLine, now, newTag)
        if (!alone) return null
        db.update("handling", values("finished_at" to now), "id = ?", arrayOf(id.toString()))
        return finished().first { it.id == id }
    }

    private fun putTag(db: SQLiteDatabase, animalId: Long, old: String, new: String, reason: String) {
        herd.setTag(db, animalId, new, new.startsWith("V-"))
        if (old.isNotEmpty()) db.update("stock_tag", values("status" to HandlingRules.statusOfOld(reason)), "tag = ?", arrayOf(old))
        db.update("stock_tag", values("status" to TagStatus.ON_ANIMAL), "tag = ?", arrayOf(new))
    }

    /** O animal só volta ao lote de antes se este foi o último. Se recebeu outro depois, é o outro que passa a voltar para lá. */
    private fun undoPlace(db: SQLiteDatabase, h: Handling, item: HandlingItem, before: Before, animal: Animal) {
        val next = itemsWhere(
            "animal_id = ? AND id > ? AND before <> '' AND handling_id IN (SELECT id FROM handling WHERE type = 'lugar')", item.animalId, item.id
        ).lastOrNull()
        val after = next?.before
        if (after == null) {
            if (animal.lot.equals(h.fields.name, ignoreCase = true)) herd.move(db, animal.id, before.farmId, before.lot)
        } else if (after.lot.equals(h.fields.name, ignoreCase = true)) {
            db.update("handling_item", values("before" to before.pack()), "id = ?", arrayOf(next.id.toString()))
        }
    }

    private fun undo(db: SQLiteDatabase, h: Handling, item: HandlingItem) {
        val animal = herd.animal(item.animalId)
        val before = item.before
        if (animal != null && before != null) when (h.type) {
            HandlingType.PLACE -> undoPlace(db, h, item, before, animal)
            HandlingType.SWAP -> {
                val numbered = item.value.startsWith("V-")
                val old = if (numbered) item.visual else item.chip
                if ((if (numbered) animal.visual else animal.chip) == item.value) {
                    if (old.isNotEmpty() && herd.animalByTag(old) != null) throw HandlingRefused("O brinco antigo já está em outro animal.")
                    herd.setTag(db, animal.id, old, numbered)
                    db.update("stock_tag", values("status" to TagStatus.ON_ANIMAL), "tag = ?", arrayOf(old))
                    db.update("stock_tag", values("status" to before.tagStatus), "tag = ?", arrayOf(item.value))
                }
            }
            else -> Unit
        }
        db.delete("handling_item", "id = ?", arrayOf(item.id.toString()))
    }

    // --- os animais

    /** Grava que o animal passou. Lança [HandlingRefused] se ele não pode entrar. */
    fun record(handling: Handling, animal: Animal, rawLine: String, now: Long, value: String = "", isNew: Boolean = false): HandlingResult {
        HandlingRules.checkAnimal(handling.type, animal)
        val checked = when {
            handling.type.hasValue -> HandlingRules.parseValue(handling.type, value)
            handling.type == HandlingType.SWAP -> value
            else -> ""
        }
        if (alreadyDone(handling, animal)) return HandlingResult.ALREADY_DONE
        val outOfD0 = handling.iatf != null && handling.day > 0 && animal.id !in doneIn(handling.iatf.key, 0)
        val before = when (handling.type) {
            HandlingType.PLACE -> Before(animal.farmId, animal.lot)
            HandlingType.SWAP -> Before(tagStatus = stock.tag(checked)?.status.orEmpty())
            else -> null
        }
        helper.transaction { db ->
            db.insertOrThrow(
                "handling_item", null, values(
                    "handling_id" to handling.id, "animal_id" to animal.id, "chip" to animal.chip, "visual" to animal.visual,
                    "brand" to animal.brand, "value" to checked, "done_at" to now, "raw_line" to rawLine, "before" to before?.pack().orEmpty()
                )
            )
            if (handling.type == HandlingType.PLACE) herd.move(db, animal.id, handling.farm.id, handling.fields.name)
            if (handling.type == HandlingType.SWAP) {
                putTag(db, animal.id, if (checked.startsWith("V-")) animal.visual else animal.chip, checked, handling.fields.reason)
            }
        }
        return when {
            isNew -> HandlingResult.NEW_ANIMAL
            outOfD0 -> HandlingResult.NOT_IN_D0
            else -> HandlingResult.DONE
        }
    }

    fun items(handlingId: Long): List<HandlingItem> = itemsWhere("handling_id = ?", handlingId)

    private fun itemsWhere(where: String, vararg args: Any): List<HandlingItem> = helper.query(
        "SELECT id, animal_id, chip, visual, brand, value, done_at, raw_line, before, handling_id FROM handling_item WHERE $where ORDER BY id DESC",
        *args
    ) {
        HandlingItem(
            it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5), it.getLong(6), it.getString(7),
            Before.unpack(it.getString(8)), it.getLong(9)
        )
    }

    /** Fecha o trabalho e guarda as listas usadas. O manejo sem nenhum animal é apagado. */
    fun finish(now: Long) = helper.transaction { db ->
        val job = openJob()
        lists.saveUsed(usedLists(job).map { list -> list.map { it.planned() } })
        for (h in job) {
            if (h.animals == 0) delete(h) else db.update("handling", values("finished_at" to now), "id = ?", arrayOf(h.id.toString()))
        }
    }

    /** Só vale enquanto ele não saiu num arquivo. */
    fun reopen(handling: Handling) {
        check(!handling.sent && !handling.received && open() == null)
        helper.writableDatabase.update("handling", values("finished_at" to null), "job = ?", arrayOf(handling.job))
    }

    fun markSent(handlings: List<Handling>) = handlings.forEach {
        helper.writableDatabase.update("handling", values("sent" to true), "id = ?", arrayOf(it.id.toString()))
    }

    /** O que o computador ainda não recebeu é desfeito: o animal volta ao lote e ao brinco de antes. */
    fun delete(handling: Handling) = helper.transaction { db ->
        if (!handling.received) for (item in items(handling.id)) undo(db, handling, item)
        db.delete("handling", "id = ?", arrayOf(handling.id.toString()))
        db.execSQL("DELETE FROM iatf WHERE from_computer = 0 AND key NOT IN (SELECT iatf_key FROM handling)")
        herd.dropOrphans(db)
    }

    // --- consulta

    /** O computador já mandou o histórico dele alguma vez. */
    private fun computerSendsHistory() = helper.query("SELECT sent FROM computer_history") { it.getInt(0) }.isNotEmpty()

    /**
     * O Histórico: os dias de curral que estão no computador e, por cima, os daqui que ele ainda não recebeu.
     * O mais recente primeiro. Com um programa do computador anterior a isto, tudo o que foi feito aqui.
     */
    fun pastJobs(): List<PastJob> {
        val fromComputer = computerSendsHistory()
        val here = finishedJobs().filter { job -> !fromComputer || job.any { !it.received } }.map(::pastOf)
        return (here + computerJobs()).sortedByDescending { it.date }
    }

    /** Um trabalho feito aqui, como o Histórico mostra. */
    fun pastOf(job: List<Handling>): PastJob {
        val parts = job.filter { it.type != HandlingType.SWAP }.ifEmpty { job }
        val animals = passedIn(job).map { (id, items) ->
            PastAnimal(id, items.values.last().label, parts.map { items[it]?.value })
        }.filter { a -> a.values.any { it != null } }
        val first = job.first()
        return PastJob(
            first.job.ifEmpty { first.key }, first.date, first.farm.name,
            parts.map { PastPart(it.type, it.title, it.fields.product) }, inOrder(animals), job
        )
    }

    private fun inOrder(animals: List<PastAnimal>) =
        animals.sortedWith(compareBy({ it.label.number.toLongOrNull() ?: Long.MAX_VALUE }, { it.label.number }))

    private fun computerJobs(): List<PastJob> {
        class Row(val key: String, val job: String, val part: PastPart, val date: Long, val farm: String)
        val rows = helper.query("SELECT key, job, type, title, product, date, farm FROM computer_handling ORDER BY rowid") {
            Row(it.getString(0), it.getString(1), PastPart(checkNotNull(HandlingType.of(it.getString(2))), it.getString(3), it.getString(4)), it.getLong(5), it.getString(6))
        }
        if (rows.isEmpty()) return emptyList()
        val items = helper.query("SELECT handling_key, animal_id, value FROM computer_handling_item ORDER BY rowid") {
            Triple(it.getString(0), it.getLong(1), it.getString(2))
        }.groupBy { it.first }
        val labels = herd.labels()
        return rows.groupBy { it.job }.values.map { job ->
            val all = job.filter { it.part.type != HandlingType.SWAP }.ifEmpty { job }
            val values = LinkedHashMap<Long, Array<String?>>()
            all.forEachIndexed { i, row ->
                for ((_, animal, value) in items[row.key].orEmpty()) values.getOrPut(animal) { arrayOfNulls(all.size) }[i] = value
            }
            val animals = values.map { (id, v) -> PastAnimal(id, labels[id] ?: Label("Animal nº", "$id"), v.toList()) }
            PastJob(job.first().job, job.first().date, job.first().farm, all.map { it.part }, inOrder(animals))
        }
    }

    /** Quem não passou neste dia de curral (ver [PastRules.missed]). */
    fun missed(job: PastJob, now: Long): Missed =
        PastRules.missed(job, herd.all(), herd.farms().firstOrNull { it.name.equals(job.farm, ignoreCase = true) }?.id, now)

    /** A ficha: o que o animal recebeu em cada dia, o mais recente primeiro. */
    fun animalDays(animalId: Long): List<AnimalDay> {
        class Line(val date: Long, val text: String, val kg: Double?)
        fun line(date: Long, type: HandlingType, part: PastPart, value: String): Line {
            val answer = HandlingRules.valueText(type, value)
            val text = when {
                type == HandlingType.WEIGHING || type == HandlingType.DIAGNOSIS -> answer.ifEmpty { part.title }
                type.hasValue || type == HandlingType.SWAP -> "${part.title} $answer".trim()
                else -> part.short
            }
            return Line(date, text, if (type == HandlingType.WEIGHING) PastJob.kg(value) else null)
        }
        val fromComputer = computerSendsHistory()
        val here = helper.query(
            "SELECT i.handling_id, i.value FROM handling_item i JOIN handling h ON h.id = i.handling_id " +
                "WHERE i.animal_id = ? AND h.finished_at IS NOT NULL AND h.received = 0", animalId
        ) { it.getLong(0) to it.getString(1) }.map { (id, value) ->
            val h = handlings("h.id = ?", id).single()
            line(h.date, h.type, PastPart(h.type, h.title, h.fields.product), value)
        }
        val there = if (fromComputer) helper.query(
            "SELECT h.date, h.type, h.title, h.product, i.value FROM computer_handling_item i JOIN computer_handling h " +
                "ON h.key = i.handling_key WHERE i.animal_id = ? ORDER BY h.rowid", animalId
        ) {
            val type = checkNotNull(HandlingType.of(it.getString(1)))
            line(it.getLong(0), type, PastPart(type, it.getString(2), it.getString(3)), it.getString(4))
        } else helper.query("SELECT date, text FROM animal_history WHERE animal_id = ? ORDER BY rowid", animalId) {
            // O texto pronto de um programa anterior: "Pesagem · 390 kg".
            val text = it.getString(1)
            Line(it.getLong(0), text, Regex("^Pesagem · ([\\d.,]+) kg").find(text)?.let { m -> PastJob.kg(m.groupValues[1]) })
        }
        return (here + there).groupBy { it.date }.toSortedMap(reverseOrder()).map { (date, lines) ->
            AnimalDay(date, lines.map { it.text }.distinct(), lines.firstNotNullOfOrNull { it.kg })
        }
    }

    /** O que já foi escrito num campo, para sugerir: primeiro o que foi escrito aqui. */
    fun suggestions(field: SuggestedField, type: HandlingType? = null): List<String> {
        // Um nome é de lote ou de brinco em outros tipos, e um motivo é da troca.
        val filter = when {
            type != null -> "AND type = '${type.key}'"
            field == SuggestedField.NAME -> "AND type = '${HandlingType.OTHER.key}'"
            else -> "AND type <> '${HandlingType.SWAP.key}'"
        }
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
