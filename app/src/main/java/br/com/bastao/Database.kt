package br.com.bastao

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** O banco do aplicativo. Quem usa as tabelas é [StockStore] (brincos e sessões) e [HerdStore] (rebanho). */
class Database(context: Context) : SQLiteOpenHelper(context, "leituras.db", null, 4) {

    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)

    // Um banco novo passa pelas mesmas versões que um antigo, para os dois ficarem iguais.
    override fun onCreate(db: SQLiteDatabase) = onUpgrade(db, 0, 4)

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 1) version1(db)
        if (oldVersion < 2) version2(db)
        if (oldVersion < 3) version3(db)
        if (oldVersion < 4) version4(db)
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
