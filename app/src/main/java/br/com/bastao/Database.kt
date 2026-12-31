package br.com.bastao

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** O banco do aplicativo. Quem usa as tabelas é [StockStore] (brincos e sessões), [HerdStore] (rebanho e contagens) , [HandlingStore] (manejos), [PointStore] (pontos), [SaleStore] (vendas) e [WeighingStore] (pesagens sem número). */
class Database(context: Context) : SQLiteOpenHelper(context, "leituras.db", null, 10) {

    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)

    // Um banco novo passa pelas mesmas versões que um antigo, para os dois ficarem iguais.
    override fun onCreate(db: SQLiteDatabase) = onUpgrade(db, 0, 10)

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 1) version1(db)
        if (oldVersion < 2) version2(db)
        if (oldVersion < 3) version3(db)
        if (oldVersion < 4) version4(db)
        if (oldVersion < 5) version5(db)
        if (oldVersion < 6) version6(db)
        if (oldVersion < 7) version7(db)
        if (oldVersion < 8) version8(db)
        if (oldVersion < 9) version9(db)
        if (oldVersion < 10) version10(db)
    }

    private fun version1(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE batch (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL)")
        db.execSQL(
            "CREATE TABLE reading (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "batch_id INTEGER NOT NULL REFERENCES batch(id) ON DELETE CASCADE, " +
                "number TEXT NOT NULL, read_at INTEGER NOT NULL, UNIQUE(batch_id, number))"
        )
    }

    private fun version2(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE reading ADD COLUMN chip_type TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE reading ADD COLUMN raw_line TEXT NOT NULL DEFAULT ''")
        db.execSQL(
            "CREATE TABLE tag_info (number TEXT PRIMARY KEY, visual_number TEXT NOT NULL, " +
                "description TEXT NOT NULL, place TEXT NOT NULL, note TEXT NOT NULL, updated_at INTEGER NOT NULL)"
        )
    }

    /** Rebanho e contagens. */
    private fun version3(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE farm (id INTEGER PRIMARY KEY, name TEXT NOT NULL)")
        db.execSQL(
            "CREATE TABLE animal (id INTEGER PRIMARY KEY, chip TEXT NOT NULL, visual TEXT NOT NULL, " +
                "brand TEXT NOT NULL, name TEXT NOT NULL, category TEXT NOT NULL, farm_id INTEGER NOT NULL, " +
                "lot TEXT NOT NULL, paddock TEXT NOT NULL, status TEXT NOT NULL)"
        )
        db.execSQL("CREATE INDEX animal_chip ON animal(chip)")
        db.execSQL(
            "CREATE TABLE counting (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, " +
                "farm_id INTEGER NOT NULL, farm_name TEXT NOT NULL, lot TEXT NOT NULL, responsible TEXT NOT NULL, " +
                "started_at INTEGER NOT NULL, finished_at INTEGER)"
        )
        // Sem ligação com a tabela animal: o resultado não pode mudar quando chega um rebanho novo.
        db.execSQL(
            "CREATE TABLE count_item (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "counting_id INTEGER NOT NULL REFERENCES counting(id) ON DELETE CASCADE, animal_id INTEGER, " +
                "chip TEXT NOT NULL, visual TEXT NOT NULL, brand TEXT NOT NULL, label TEXT NOT NULL, " +
                "read_at INTEGER NOT NULL, result TEXT NOT NULL, detail TEXT NOT NULL, raw_line TEXT NOT NULL)"
        )
        db.execSQL("CREATE INDEX count_item_counting ON count_item(counting_id, animal_id)")
    }

    /** Estoque e sessões, como no computador. Cada lote de leituras antigo vira uma Entrada finalizada. */
    private fun version4(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE stock_tag (tag TEXT PRIMARY KEY, visual_number TEXT NOT NULL, description TEXT NOT NULL, " +
                "lot TEXT NOT NULL, place TEXT NOT NULL, note TEXT NOT NULL, status TEXT NOT NULL, " +
                "updated_at INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE session (id INTEGER PRIMARY KEY AUTOINCREMENT, mode TEXT NOT NULL, name TEXT NOT NULL, " +
                "started_at INTEGER NOT NULL, finished_at INTEGER, sent INTEGER NOT NULL DEFAULT 0, " +
                "received INTEGER NOT NULL DEFAULT 0)"
        )
        // new_status: a situação em que a leitura deixa o brinco; vazia quando ela não muda nada.
        db.execSQL(
            "CREATE TABLE session_reading (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "session_id INTEGER NOT NULL REFERENCES session(id) ON DELETE CASCADE, tag TEXT NOT NULL, " +
                "read_at INTEGER NOT NULL, result TEXT NOT NULL, new_status TEXT NOT NULL, lot TEXT NOT NULL, " +
                "place TEXT NOT NULL, reason TEXT NOT NULL, chip_type TEXT NOT NULL, raw_line TEXT NOT NULL, " +
                "UNIQUE(session_id, tag))"
        )
        db.execSQL("CREATE INDEX session_reading_tag ON session_reading(tag)")
        db.execSQL(
            "INSERT INTO session (id, mode, name, started_at, finished_at) " +
                "SELECT b.id, 'entrada', b.name, MIN(r.read_at), MAX(r.read_at) " +
                "FROM batch b JOIN reading r ON r.batch_id = b.id GROUP BY b.id"
        )
        db.execSQL(
            "INSERT INTO session_reading (session_id, tag, read_at, result, new_status, lot, place, reason, chip_type, raw_line) " +
                "SELECT r.batch_id, r.number, r.read_at, 'adicionado', 'ativo', b.name, '', '', r.chip_type, r.raw_line " +
                "FROM reading r JOIN batch b ON b.id = r.batch_id ORDER BY r.read_at, r.id"
        )
        db.execSQL("DROP TABLE reading")
        db.execSQL("DROP TABLE batch")
        db.execSQL("ALTER TABLE counting ADD COLUMN registers INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE counting ADD COLUMN received INTEGER NOT NULL DEFAULT 0")
    }

    /** Perfil do animal e manejos. */
    private fun version5(db: SQLiteDatabase) {
        for (column in listOf("sex", "breed", "birth")) db.execSQL("ALTER TABLE animal ADD COLUMN $column TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE animal ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0")
        separateUntouchedInfo(db)
        // O que foi escrito no perfil e o computador ainda não tem; vazio é o que não mudou. [before]: ver Edit.
        db.execSQL(
            "CREATE TABLE profile_edit (animal_id INTEGER PRIMARY KEY, category TEXT NOT NULL, sex TEXT NOT NULL, " +
                "birth TEXT NOT NULL, breed TEXT NOT NULL, brand TEXT NOT NULL, changed_at INTEGER NOT NULL, " +
                "edit_key TEXT NOT NULL, before TEXT NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE iatf (key TEXT PRIMARY KEY, name TEXT NOT NULL, days TEXT NOT NULL, d0 INTEGER NOT NULL, " +
                "from_computer INTEGER NOT NULL)"
        )
        db.execSQL("CREATE TABLE iatf_done (iatf_key TEXT NOT NULL, day INTEGER NOT NULL, animal_id INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX iatf_done_stage ON iatf_done(iatf_key, day)")
        // O nome e as etapas da IATF ficam também aqui: ela sai da tabela quando termina no computador.
        db.execSQL(
            "CREATE TABLE handling (id INTEGER PRIMARY KEY AUTOINCREMENT, key TEXT NOT NULL UNIQUE, type TEXT NOT NULL, " +
                "name TEXT NOT NULL, product TEXT NOT NULL, dose TEXT NOT NULL, reason TEXT NOT NULL, semen TEXT NOT NULL, " +
                "inseminator TEXT NOT NULL, note TEXT NOT NULL, iatf_key TEXT NOT NULL, iatf_name TEXT NOT NULL, " +
                "iatf_days TEXT NOT NULL, iatf_d0 INTEGER NOT NULL, day INTEGER NOT NULL, farm_id INTEGER NOT NULL, " +
                "farm_name TEXT NOT NULL, category TEXT NOT NULL, date INTEGER NOT NULL, started_at INTEGER NOT NULL, " +
                "finished_at INTEGER, sent INTEGER NOT NULL DEFAULT 0, received INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE handling_item (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "handling_id INTEGER NOT NULL REFERENCES handling(id) ON DELETE CASCADE, animal_id INTEGER NOT NULL, " +
                "chip TEXT NOT NULL, visual TEXT NOT NULL, brand TEXT NOT NULL, value TEXT NOT NULL, " +
                "done_at INTEGER NOT NULL, raw_line TEXT NOT NULL, UNIQUE(handling_id, animal_id))"
        )
        db.execSQL("CREATE INDEX handling_item_animal ON handling_item(animal_id)")
        db.execSQL("CREATE TABLE animal_history (animal_id INTEGER NOT NULL, date INTEGER NOT NULL, text TEXT NOT NULL)")
        db.execSQL("CREATE INDEX animal_history_animal ON animal_history(animal_id)")
        db.execSQL("CREATE TABLE suggestion (kind TEXT NOT NULL, text TEXT NOT NULL)")
    }

    /** Vários manejos de uma vez, listas guardadas, lote e troca de brinco. */
    private fun version6(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE handling ADD COLUMN job TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE handling ADD COLUMN in_list INTEGER NOT NULL DEFAULT 1")
        db.execSQL("UPDATE handling SET job = key")
        db.execSQL("CREATE INDEX handling_job ON handling(job)")
        db.execSQL("ALTER TABLE handling_item ADD COLUMN before TEXT NOT NULL DEFAULT ''")
        // As listas com que algum animal já passou em cada trabalho: números de handling.
        db.execSQL("CREATE TABLE job_list (job TEXT NOT NULL, handlings TEXT NOT NULL, UNIQUE(job, handlings))")
        db.execSQL(
            "CREATE TABLE saved_list (key TEXT PRIMARY KEY, name TEXT NOT NULL, items TEXT NOT NULL, " +
                "from_computer INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0)"
        )
    }

    /** Pontos da fazenda. */
    private fun version7(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE point (key TEXT PRIMARY KEY, type TEXT NOT NULL, note TEXT NOT NULL, farm TEXT NOT NULL, " +
                "farm_new INTEGER NOT NULL, latitude REAL NOT NULL, longitude REAL NOT NULL, accuracy REAL NOT NULL, " +
                "taken_at INTEGER NOT NULL, sent INTEGER NOT NULL, from_computer INTEGER NOT NULL)"
        )
    }

    /** Vendas de gado. */
    private fun version8(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE sale (id INTEGER PRIMARY KEY AUTOINCREMENT, key TEXT NOT NULL UNIQUE, farm_id INTEGER NOT NULL, " +
                "farm_name TEXT NOT NULL, buyer TEXT NOT NULL, price TEXT NOT NULL, date INTEGER NOT NULL, document TEXT NOT NULL, " +
                "note TEXT NOT NULL, started_at INTEGER NOT NULL, finished_at INTEGER, sent INTEGER NOT NULL DEFAULT 0, " +
                "received INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE sale_item (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "sale_id INTEGER NOT NULL REFERENCES sale(id) ON DELETE CASCADE, animal_id INTEGER NOT NULL, chip TEXT NOT NULL, " +
                "visual TEXT NOT NULL, brand TEXT NOT NULL, kg TEXT NOT NULL, from_scale INTEGER NOT NULL, passed_at INTEGER NOT NULL, " +
                "raw_line TEXT NOT NULL, UNIQUE(sale_id, animal_id))"
        )
        db.execSQL("CREATE INDEX sale_item_animal ON sale_item(animal_id)")
    }

    /** O histórico de manejos que vem do computador: apagado e refeito a cada arquivo dele. */
    private fun version9(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE computer_handling (key TEXT NOT NULL, job TEXT NOT NULL, type TEXT NOT NULL, title TEXT NOT NULL, " +
                "product TEXT NOT NULL, date INTEGER NOT NULL, farm TEXT NOT NULL)"
        )
        db.execSQL("CREATE TABLE computer_handling_item (handling_key TEXT NOT NULL, animal_id INTEGER NOT NULL, value TEXT NOT NULL)")
        db.execSQL("CREATE INDEX computer_handling_item_animal ON computer_handling_item(animal_id)")
        // 1 depois que um arquivo do computador trouxe o histórico: daí em diante, o que ele já recebeu é mostrado como está lá.
        db.execSQL("CREATE TABLE computer_history (sent INTEGER NOT NULL)")
    }

    /** Pesagens de animais sem número. */
    private fun version10(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE weighing (id INTEGER PRIMARY KEY AUTOINCREMENT, key TEXT NOT NULL UNIQUE, name TEXT NOT NULL, " +
                "started_at INTEGER NOT NULL, finished_at INTEGER, sent INTEGER NOT NULL DEFAULT 0, received INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE weighing_item (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "weighing_id INTEGER NOT NULL REFERENCES weighing(id) ON DELETE CASCADE, kg TEXT NOT NULL, from_scale INTEGER NOT NULL, " +
                "weighed_at INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX weighing_item_weighing ON weighing_item(weighing_id)")
    }

    /** Até a versão 4, uma edição guardava os quatro campos do brinco, mesmo os que ninguém mudou. */
    private fun separateUntouchedInfo(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE tag_info ADD COLUMN edit_key TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE tag_info ADD COLUMN before TEXT NOT NULL DEFAULT ''")
        val columns = listOf("visual_number", "description", "place", "note")
        val edits = db.rawQuery(
            "SELECT i.number, i.updated_at, ${columns.joinToString { "i.$it" }}, ${columns.joinToString { "COALESCE(s.$it, '')" }} " +
                "FROM tag_info i LEFT JOIN stock_tag s ON s.tag = i.number", null
        ).use { c ->
            buildList { while (c.moveToNext()) add(Triple(c.getString(0), c.getLong(1), List(8) { c.getString(2 + it) })) }
        }
        for ((number, changedAt, all) in edits) {
            val edit = Edit.none(columns).next(shown = all.drop(4), typed = all.take(4), now = changedAt)
            if (edit == null) {
                db.delete("tag_info", "number = ?", arrayOf(number))
                continue
            }
            val row = values("edit_key" to edit.key, "before" to Edit.pack(edit.before))
            columns.zip(edit.changed).forEach { (column, value) -> row.put(column, value) }
            db.update("tag_info", row, "number = ?", arrayOf(number))
        }
    }
}

fun SQLiteOpenHelper.transaction(work: (SQLiteDatabase) -> Unit) {
    val db = writableDatabase
    db.beginTransaction()
    try {
        work(db)
        db.setTransactionSuccessful()
    } finally {
        db.endTransaction()
    }
}

fun <T> SQLiteOpenHelper.query(sql: String, vararg args: Any, read: (Cursor) -> T): List<T> =
    readableDatabase.rawQuery(sql, args.map { it.toString() }.toTypedArray()).use { c ->
        buildList { while (c.moveToNext()) add(read(c)) }
    }

fun values(vararg pairs: Pair<String, Any?>) = ContentValues().apply {
    for ((column, value) in pairs) when (value) {
        null -> putNull(column)
        is Long -> put(column, value)
        is Boolean -> put(column, if (value) 1L else 0L)
        else -> put(column, value.toString())
    }
}
