package br.com.bastao

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class Batch(val id: Long, val name: String, val count: Int)
data class Reading(val id: Long, val tag: Tag, val readAt: Long)

/** Leituras gravadas no aparelho, separadas por lote. Cada chip entra uma vez por lote. */
class ReadingStore(context: Context) : SQLiteOpenHelper(context, "leituras.db", null, 1) {

    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE batch (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL)")
        db.execSQL(
            "CREATE TABLE reading (id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "batch_id INTEGER NOT NULL REFERENCES batch(id) ON DELETE CASCADE, " +
                "number TEXT NOT NULL, read_at INTEGER NOT NULL, UNIQUE(batch_id, number))"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun createBatch(name: String): Long =
        writableDatabase.insertOrThrow("batch", null, ContentValues().apply { put("name", name) })

    fun deleteBatch(id: Long) {
        writableDatabase.delete("batch", "id = ?", arrayOf(id.toString()))
    }

    fun batches(): List<Batch> = readableDatabase.rawQuery(
        "SELECT b.id, b.name, COUNT(r.id) FROM batch b LEFT JOIN reading r ON r.batch_id = b.id " +
            "GROUP BY b.id ORDER BY b.id DESC", null
    ).use { c ->
        buildList { while (c.moveToNext()) add(Batch(c.getLong(0), c.getString(1), c.getInt(2))) }
    }

    /** Devolve false quando o chip já estava no lote. */
    fun add(batchId: Long, tag: Tag, readAt: Long): Boolean {
        val values = ContentValues().apply {
            put("batch_id", batchId)
            put("number", tag.number)
            put("read_at", readAt)
        }
        return writableDatabase.insertWithOnConflict(
            "reading", null, values, SQLiteDatabase.CONFLICT_IGNORE
        ) != -1L
    }

    fun deleteReading(id: Long) {
        writableDatabase.delete("reading", "id = ?", arrayOf(id.toString()))
    }

    fun readings(batchId: Long): List<Reading> = readableDatabase.rawQuery(
        "SELECT id, number, read_at FROM reading WHERE batch_id = ? ORDER BY id DESC",
        arrayOf(batchId.toString())
    ).use { c ->
        buildList { while (c.moveToNext()) add(Reading(c.getLong(0), Tag(c.getString(1)), c.getLong(2))) }
    }
}
