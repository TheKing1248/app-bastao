package br.com.bastao

import java.math.BigDecimal
import java.math.RoundingMode

/** Uma pesagem de animais sem número: só a lista de pesos, na ordem. [key] é a mesma no computador. */
data class Weighing(
    val id: Long, val key: String, val name: String, val startedAt: Long, val finishedAt: Long?,
    val sent: Boolean = false, val received: Boolean = false
)

/** Um animal pesado. [number] é a ordem em que ele passou: 1, 2, 3… */
data class WeighingItem(val id: Long, val number: Int, val kg: String, val fromScale: Boolean, val weighedAt: Long)

/** As contas são as de inventario/pesagem.py. */
class WeighingSummary(items: List<WeighingItem>) {
    private val weights = items.mapNotNull { SaleWeight.read(it.kg) }
    val animals = weights.size
    val kg: BigDecimal = weights.fold(BigDecimal.ZERO, BigDecimal::add)
    val average: BigDecimal? = if (weights.isEmpty()) null else kg.divide(BigDecimal(animals), 4, RoundingMode.HALF_UP)
    val lightest = weights.minOrNull()
    val heaviest = weights.maxOrNull()
}

/** As pesagens sem número feitas no celular. Nenhum animal do rebanho é criado nem alterado por elas. */
class WeighingStore(private val helper: Database) {

    fun open(): Weighing? = weighings("finished_at IS NULL").firstOrNull()

    /** A mais recente primeiro. */
    fun finished(): List<Weighing> = weighings("finished_at IS NOT NULL")

    fun toSend(): List<Weighing> = weighings("finished_at IS NOT NULL AND received = 0").reversed()

    private fun weighings(where: String): List<Weighing> = helper.query(
        "SELECT id, key, name, started_at, finished_at, sent, received FROM weighing WHERE $where ORDER BY id DESC"
    ) {
        Weighing(it.getLong(0), it.getString(1), it.getString(2), it.getLong(3), if (it.isNull(4)) null else it.getLong(4), it.getInt(5) != 0, it.getInt(6) != 0)
    }

    fun start(name: String, now: Long) {
        check(open() == null)
        helper.writableDatabase.insertOrThrow("weighing", null, values("key" to Edit.newKey(), "name" to name, "started_at" to now))
    }

    fun rename(weighing: Weighing, name: String) = change(weighing, "name" to name)

    /** O último pesado primeiro. */
    fun items(weighingId: Long): List<WeighingItem> = helper.query(
        "SELECT id, kg, from_scale, weighed_at FROM weighing_item WHERE weighing_id = ? ORDER BY id", weighingId
    ) { it.getLong(0) to WeighingItem(it.getLong(0), 0, it.getString(1), it.getInt(2) != 0, it.getLong(3)) }
        .mapIndexed { i, (_, item) -> item.copy(number = i + 1) }.reversed()

    fun add(weighing: Weighing, kg: String, fromScale: Boolean, now: Long): WeighingItem {
        helper.writableDatabase.insertOrThrow(
            "weighing_item", null, values("weighing_id" to weighing.id, "kg" to kg, "from_scale" to fromScale, "weighed_at" to now)
        )
        return items(weighing.id).first()
    }

    fun correct(item: WeighingItem, kg: String) {
        helper.writableDatabase.update("weighing_item", values("kg" to kg, "from_scale" to false), "id = ?", arrayOf(item.id.toString()))
    }

    fun remove(item: WeighingItem) {
        helper.writableDatabase.delete("weighing_item", "id = ?", arrayOf(item.id.toString()))
    }

    fun finish(weighing: Weighing, now: Long) {
        if (items(weighing.id).isEmpty()) throw HandlingRefused("Nenhum animal pesado ainda.")
        change(weighing, "finished_at" to now)
    }

    /** Só a que ainda não saiu do celular. */
    fun reopen(weighing: Weighing) {
        check(!weighing.sent && !weighing.received && open() == null)
        change(weighing, "finished_at" to null)
    }

    fun delete(weighing: Weighing) {
        helper.writableDatabase.delete("weighing", "id = ?", arrayOf(weighing.id.toString()))
    }

    fun markSent(weighings: List<Weighing>) = weighings.forEach { change(it, "sent" to true) }

    fun replace(file: ComputerFile) = helper.transaction { finished().forEach { change(it, "received" to (it.key in file.receivedWeighings)) } }

    private fun change(weighing: Weighing, vararg columns: Pair<String, Any?>) {
        helper.writableDatabase.update("weighing", values(*columns), "id = ?", arrayOf(weighing.id.toString()))
    }
}
