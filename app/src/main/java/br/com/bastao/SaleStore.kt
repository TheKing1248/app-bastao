package br.com.bastao

import android.database.sqlite.SQLiteDatabase

/**
 * As vendas de gado feitas no celular. As regras são as de inventario/venda.py: o animal entra na venda ao ser lido, mesmo
 * sem peso, e só sai do rebanho quando ela é finalizada. A baixa de verdade é a do computador, quando a venda chega lá.
 */
class SaleStore(private val helper: Database, private val herd: HerdStore) {

    fun open(): Sale? = sales("finished_at IS NULL").firstOrNull()

    /** A mais recente primeiro. */
    fun finished(): List<Sale> = sales("finished_at IS NOT NULL")

    fun toSend(): List<Sale> = sales("finished_at IS NOT NULL AND received = 0").reversed()

    fun buyers(): List<String> = helper.query("SELECT DISTINCT buyer FROM sale WHERE buyer <> '' ORDER BY buyer COLLATE NOCASE") { it.getString(0) }

    private fun sales(where: String, vararg args: Any): List<Sale> = helper.query(
        "SELECT id, key, farm_id, farm_name, buyer, price, date, document, note, started_at, finished_at, sent, received " +
            "FROM sale WHERE $where ORDER BY id DESC", *args
    ) {
        Sale(
            it.getLong(0), it.getString(1), Farm(it.getLong(2), it.getString(3)), it.getString(4), SalePrice.open(it.getString(5)),
            it.getLong(6), it.getString(7), it.getString(8), it.getLong(9), if (it.isNull(10)) null else it.getLong(10),
            it.getInt(11) != 0, it.getInt(12) != 0
        )
    }

    fun start(deal: SaleDeal, now: Long) {
        check(open() == null)
        helper.transaction { db -> db.insertOrThrow("sale", null, columns(deal, now).apply { putAll(values("key" to Edit.newKey(), "started_at" to now)) }) }
    }

    /** Muda o que foi combinado; o preço vale para todos os animais da venda. */
    fun change(sale: Sale, deal: SaleDeal, now: Long) = helper.transaction { db ->
        db.update("sale", columns(deal, now), "id = ?", arrayOf(sale.id.toString()))
        herd.dropOrphans(db)
    }

    private fun columns(deal: SaleDeal, now: Long) = run {
        if (deal.farm.isBlank()) throw HandlingRefused("Escolha a fazenda de onde o gado sai.")
        if (deal.date > now) throw HandlingRefused("A data não pode ser no futuro.")
        val farm = herd.farmNamed(deal.farm)
        values(
            "farm_id" to farm.id, "farm_name" to farm.name, "buyer" to deal.buyer, "price" to deal.price?.stored.orEmpty(),
            "date" to deal.date, "document" to deal.document, "note" to deal.note
        )
    }

    // --- os animais

    /** O último que entrou primeiro. */
    fun items(saleId: Long): List<SaleItem> = items("sale_id = ?", saleId)

    fun item(id: Long): SaleItem? = items("id = ?", id).firstOrNull()

    private fun items(where: String, vararg args: Any): List<SaleItem> = helper.query(
        "SELECT id, animal_id, chip, visual, brand, kg, from_scale, passed_at, raw_line FROM sale_item WHERE $where ORDER BY id DESC", *args
    ) {
        SaleItem(
            it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5), it.getInt(6) != 0,
            it.getLong(7), it.getString(8)
        )
    }

    /** O animal entra na venda, ainda sem peso. Devolve o item e se ele acabou de entrar. */
    fun add(sale: Sale, animal: Animal, rawLine: String, now: Long): Pair<SaleItem, Boolean> {
        check(sale.finishedAt == null)
        items("sale_id = ? AND animal_id = ?", sale.id, animal.id).firstOrNull()?.let { return it to false }
        val id = helper.writableDatabase.insertOrThrow(
            "sale_item", null, values(
                "sale_id" to sale.id, "animal_id" to animal.id, "chip" to animal.chip, "visual" to animal.visual, "brand" to animal.brand,
                "kg" to "", "from_scale" to false, "passed_at" to now, "raw_line" to rawLine
            )
        )
        return checkNotNull(item(id)) to true
    }

    fun weigh(itemId: Long, kg: String, fromScale: Boolean) {
        helper.writableDatabase.update("sale_item", values("kg" to kg, "from_scale" to fromScale), "id = ?", arrayOf(itemId.toString()))
    }

    fun remove(itemId: Long) = helper.transaction { db ->
        db.delete("sale_item", "id = ?", arrayOf(itemId.toString()))
        herd.dropOrphans(db)
    }

    // --- o fim

    /** Os animais deixam de contar no rebanho daqui; o computador dá a baixa quando receber. */
    fun finish(sale: Sale, now: Long) {
        if (items(sale.id).isEmpty()) throw HandlingRefused("Nenhum animal nesta venda ainda.")
        helper.transaction { db ->
            db.update("sale", values("finished_at" to now), "id = ?", arrayOf(sale.id.toString()))
            markSold(db)
        }
    }

    /** Só a que ainda não saiu do celular: o computador já pode ter dado a baixa. */
    fun reopen(sale: Sale) {
        check(!sale.sent && !sale.received && open() == null)
        helper.transaction { db ->
            bringBack(db, sale)
            db.update("sale", values("finished_at" to null), "id = ?", arrayOf(sale.id.toString()))
        }
    }

    /** Tira a venda do celular. Se o computador não a tem, os animais voltam ao rebanho. */
    fun delete(sale: Sale) = helper.transaction { db ->
        if (sale.finishedAt != null && !sale.received) bringBack(db, sale)
        db.delete("sale", "id = ?", arrayOf(sale.id.toString()))
        herd.dropOrphans(db)
    }

    fun markSent(sales: List<Sale>) = sales.forEach {
        helper.writableDatabase.update("sale", values("sent" to true), "id = ?", arrayOf(it.id.toString()))
    }

    /** O rebanho que chegou ainda não sabe das vendas que o computador não recebeu. */
    fun replace(file: ComputerFile) = helper.transaction { db ->
        for (sale in sales("finished_at IS NOT NULL")) {
            db.update("sale", values("received" to (sale.key in file.receivedSales)), "id = ?", arrayOf(sale.id.toString()))
        }
        markSold(db)
    }

    private fun markSold(db: SQLiteDatabase) = db.execSQL(
        "UPDATE animal SET status = '$SOLD' WHERE status = '${Animal.IN_HERD}' AND id IN (SELECT i.animal_id FROM sale_item i " +
            "JOIN sale s ON s.id = i.sale_id WHERE s.finished_at IS NOT NULL AND s.received = 0)"
    )

    private fun bringBack(db: SQLiteDatabase, sale: Sale) = db.execSQL(
        "UPDATE animal SET status = '${Animal.IN_HERD}' WHERE status = '$SOLD' AND id IN (SELECT animal_id FROM sale_item WHERE sale_id = ${sale.id})"
    )

    private companion object {
        const val SOLD = "vendido"
    }
}
