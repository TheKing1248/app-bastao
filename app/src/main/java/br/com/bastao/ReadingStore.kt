package br.com.bastao

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class Batch(val id: Long, val name: String, val count: Int)

/** Informações extras do brinco. Valem para o chip em qualquer lote. */
data class TagInfo(
    val visualNumber: String = "",
    val description: String = "",
    val place: String = "",
    val note: String = "",
    val updatedAt: Long = 0,
)

data class Reading(
    val id: Long,
    val tag: Tag,
    val readAt: Long,
    val chipType: String = "",
    /** A linha como o bastão mandou; vazia quando o número foi digitado. */
    val rawLine: String = "",
    val info: TagInfo = TagInfo(),
) {
    val temperature: Double? get() = TagParser.temperature(rawLine)
}

data class ExportRow(val batch: String, val reading: Reading)

/** Leituras gravadas no aparelho, separadas por lote. Cada chip entra uma vez por lote. */
class ReadingStore(context: Context) : SQLiteOpenHelper(context, "leituras.db", null, 3) {

    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE batch (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL)")
        db.execSQL(
            "CREATE TABLE reading (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "batch_id INTEGER NOT NULL REFERENCES batch(id) ON DELETE CASCADE, " +
                "number TEXT NOT NULL, read_at INTEGER NOT NULL, UNIQUE(batch_id, number))"
        )
        addVersion2(db)
        addVersion3(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) addVersion2(db)
        if (oldVersion < 3) addVersion3(db)
    }

    /** Rebanho e contagens; quem usa estas tabelas é [HerdStore]. */
    private fun addVersion3(db: SQLiteDatabase) {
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

    private fun addVersion2(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE reading ADD COLUMN chip_type TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE reading ADD COLUMN raw_line TEXT NOT NULL DEFAULT ''")
        db.execSQL(
            "CREATE TABLE tag_info (number TEXT PRIMARY KEY, visual_number TEXT NOT NULL, " +
                "description TEXT NOT NULL, place TEXT NOT NULL, note TEXT NOT NULL, updated_at INTEGER NOT NULL)"
        )
    }

    fun createBatch(name: String): Long =
        writableDatabase.insertOrThrow("batch", null, ContentValues().apply { put("name", name) })

    fun deleteBatch(id: Long) {
        writableDatabase.delete("batch", "id = ?", arrayOf(id.toString()))
    }

    fun batches(): List<Batch> = readableDatabase.rawQuery(
        "SELECT b.id, b.name, COUNT(r.id) FROM batch b LEFT JOIN reading r ON r.batch_id = b.id " +
            "GROUP BY b.id ORDER BY b.id DESC", null
    ).use { c -> c.map { Batch(it.getLong(0), it.getString(1), it.getInt(2)) } }

    /** Devolve false quando o chip já estava no lote. */
    fun add(batchId: Long, tag: Tag, readAt: Long, chipType: String = "", rawLine: String = ""): Boolean {
        val values = ContentValues().apply {
            put("batch_id", batchId)
            put("number", tag.number)
            put("read_at", readAt)
            put("chip_type", chipType)
            put("raw_line", rawLine)
        }
        return writableDatabase.insertWithOnConflict(
            "reading", null, values, SQLiteDatabase.CONFLICT_IGNORE
        ) != -1L
    }

    fun deleteReading(id: Long) {
        writableDatabase.delete("reading", "id = ?", arrayOf(id.toString()))
    }

    fun saveInfo(tag: Tag, info: TagInfo) {
        val values = ContentValues().apply {
            put("number", tag.number)
            put("visual_number", info.visualNumber)
            put("description", info.description)
            put("place", info.place)
            put("note", info.note)
            put("updated_at", info.updatedAt)
        }
        writableDatabase.insertWithOnConflict("tag_info", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** A leitura mais recente primeiro. */
    fun readings(batchId: Long): List<Reading> =
        query("WHERE r.batch_id = ? ORDER BY r.id DESC", arrayOf(batchId.toString())).map { it.reading }

    /** Leituras na ordem em que foram feitas; de todos os lotes quando [batchId] é nulo. */
    fun exportRows(batchId: Long?): List<ExportRow> =
        if (batchId == null) query("ORDER BY r.read_at, r.id", null)
        else query("WHERE r.batch_id = ? ORDER BY r.read_at, r.id", arrayOf(batchId.toString()))

    private fun query(tail: String, args: Array<String>?): List<ExportRow> = readableDatabase.rawQuery(
        "SELECT b.name, r.id, r.number, r.read_at, r.chip_type, r.raw_line, " +
            "i.visual_number, i.description, i.place, i.note, i.updated_at " +
            "FROM reading r JOIN batch b ON b.id = r.batch_id LEFT JOIN tag_info i ON i.number = r.number $tail",
        args
    ).use { cursor ->
        cursor.map { c ->
            val info = if (c.isNull(10)) TagInfo()
            else TagInfo(c.getString(6), c.getString(7), c.getString(8), c.getString(9), c.getLong(10))
            ExportRow(
                c.getString(0),
                Reading(c.getLong(1), Tag(c.getString(2)), c.getLong(3), c.getString(4), c.getString(5), info)
            )
        }
    }

    private fun <T> Cursor.map(read: (Cursor) -> T): List<T> = buildList { while (moveToNext()) add(read(this@map)) }
}
