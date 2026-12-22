package br.com.bastao

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** O rebanho trazido do computador e as contagens feitas no celular. */
class HerdStore(private val helper: SQLiteOpenHelper) {

    // --- rebanho

    /** Troca o rebanho inteiro pelo do arquivo. As contagens finalizadas não mudam. */
    fun replaceHerd(herd: Herd) = transaction { db ->
        db.delete("farm", null, null)
        db.delete("animal", null, null)
        for (f in herd.farms) db.insertOrThrow("farm", null, values("id" to f.id, "name" to f.name))
        for (a in herd.animals) {
            db.insertOrThrow(
                "animal", null, values(
                    "id" to a.id, "chip" to a.chip, "visual" to a.visual, "brand" to a.brand, "name" to a.name,
                    "category" to a.category, "farm_id" to a.farmId, "lot" to a.lot, "paddock" to a.paddock,
                    "status" to a.status
                )
            )
        }
    }

    fun farms(): List<Farm> = query("SELECT id, name FROM farm ORDER BY name COLLATE NOCASE") {
        Farm(it.getLong(0), it.getString(1))
    }

    fun lots(farmId: Long): List<String> = query(
        "SELECT DISTINCT lot FROM animal WHERE farm_id = ? AND status = ? AND lot <> '' ORDER BY lot COLLATE NOCASE",
        farmId, Animal.IN_HERD
    ) { it.getString(0) }

    fun animalByChip(chip: String): Animal? = animals("chip = ?", chip).firstOrNull()

    /**
     * Animais com este chip, número do brinco (de qualquer cor) ou marca de fogo; os do rebanho primeiro.
     * Sem um número igual, aceita diferença nos zeros à esquerda.
     */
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
        "SELECT id, chip, visual, brand, name, category, farm_id, lot, paddock, status FROM animal WHERE $where ORDER BY id",
        *args
    ) {
        Animal(
            it.getLong(0), it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5),
            it.getLong(6), it.getString(7), it.getString(8), it.getString(9)
        )
    }

    /** Onde o animal consta: "Vaca · Boa Vista · lote L1". */
    fun describe(animal: Animal): String = listOf(
        animal.category,
        farmName(animal.farmId).orEmpty(),
        animal.lot.let { if (it.isEmpty()) "" else lotLabel(it) },
        animal.status.let { if (it == Animal.IN_HERD) "" else it },
    ).filter { it.isNotEmpty() }.joinToString(" · ")

    private fun farmName(id: Long): String? =
        query("SELECT name FROM farm WHERE id = ?", id) { it.getString(0) }.firstOrNull()

    // --- contagens

    fun openCounting(): Counting? = countings("finished_at IS NULL").firstOrNull()

    /** A mais recente primeiro. */
    fun finishedCountings(): List<Counting> = countings("finished_at IS NOT NULL")

    private fun countings(where: String): List<Counting> = query(
        "SELECT id, name, farm_id, farm_name, lot, responsible, started_at, finished_at " +
            "FROM counting WHERE $where ORDER BY id DESC"
    ) {
        Counting(
            it.getLong(0), it.getString(1), Farm(it.getLong(2), it.getString(3)), it.getString(4), it.getString(5),
            it.getLong(6), if (it.isNull(7)) null else it.getLong(7)
        )
    }

    fun start(name: String, farm: Farm, lot: String, responsible: String, now: Long) {
        check(openCounting() == null)
        helper.writableDatabase.insertOrThrow(
            "counting", null, values(
                "name" to name, "farm_id" to farm.id, "farm_name" to farm.name, "lot" to lot,
                "responsible" to responsible, "started_at" to now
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

    fun deleteItem(id: Long) {
        helper.writableDatabase.delete("count_item", "id = ?", arrayOf(id.toString()))
    }

    fun deleteCounting(id: Long) {
        helper.writableDatabase.delete("counting", "id = ?", arrayOf(id.toString()))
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
        transaction { db ->
            for (a in missing) insertItem(db, counting.id, a, a.chip, CountResult.MISSING, "", "", now)
            db.update("counting", values("finished_at" to now), "id = ?", arrayOf(counting.id.toString()))
        }
    }

    // --- SQL

    private fun transaction(work: (SQLiteDatabase) -> Unit) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            work(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun exists(sql: String, vararg args: Any) = query(sql, *args) { true }.isNotEmpty()

    private fun <T> query(sql: String, vararg args: Any, read: (Cursor) -> T): List<T> =
        helper.readableDatabase.rawQuery(sql, args.map { it.toString() }.toTypedArray()).use { c ->
            buildList { while (c.moveToNext()) add(read(c)) }
        }

    private fun values(vararg pairs: Pair<String, Any?>) = ContentValues().apply {
        for ((column, value) in pairs) when (value) {
            null -> putNull(column)
            is Long -> put(column, value)
            else -> put(column, value.toString())
        }
    }
}
