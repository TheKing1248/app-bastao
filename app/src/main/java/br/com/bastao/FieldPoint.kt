package br.com.bastao

import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Um lugar da fazenda marcado com o GPS: um cocho, uma porteira. A [key] é a mesma nos dois programas. */
data class FieldPoint(
    val key: String,
    /** Um dos [PointTypes] ou o que foi escrito. */
    val type: String,
    val note: String,
    /** O nome da fazenda; vazio se não há nenhuma. */
    val farm: String,
    /** A fazenda foi criada no campo, e o computador ainda não a conhecia. */
    val farmIsNew: Boolean,
    /** Graus, WGS 84. */
    val latitude: Double,
    val longitude: Double,
    /** Em metros, dita pelo GPS. */
    val accuracy: Double,
    val takenAt: Long,
    /** Já saiu num arquivo: daí em diante, só muda no computador. */
    val sent: Boolean = false,
    val fromComputer: Boolean = false,
) {
    val isEditable get() = !sent && !fromComputer
}

/** Os tipos de ponto e as cores, iguais aos de inventario/pontos.py. Mudou lá? Mude aqui. */
object PointTypes {
    /** Os que têm botão, na ordem dele. */
    val QUICK = listOf("Cocho de água", "Cocho de ração", "Cocho de sal", "Porteira", "Curral", "Represa", "Poço", "Cerca")

    /** Os do botão "Outro…". */
    val OTHERS = listOf("Bomba d'água", "Caixa d'água", "Casa", "Cerca quebrada", "Galpão", "Mata-burro", "Nascente", "Ponte")

    const val MAX_TYPE = 40
    const val MAX_NOTE = 300

    private val COLORS = mapOf(
        "Cocho de água" to "#4aa8ff", "Cocho de ração" to "#f4c20d", "Cocho de sal" to "#ffffff", "Porteira" to "#ff6b57",
        "Curral" to "#c98a4b", "Represa" to "#35d0c0", "Poço" to "#b78cf0", "Cerca" to "#f08db8"
    )

    fun color(type: String): Int = Color.parseColor(COLORS[type] ?: "#9fb0b5")

    /** Sem espaços sobrando e, se já existe um igual, com as maiúsculas dele. */
    fun clean(text: String, used: List<String> = emptyList()): String {
        val type = text.trim().replace(Regex("\\s+"), " ").take(MAX_TYPE).trim()
        return (QUICK + OTHERS + used).firstOrNull { it.equals(type, ignoreCase = true) } ?: type.replaceFirstChar(Char::uppercase)
    }
}

/** Uma posição do GPS. [at] é o relógio do aparelho desde que ligou, em milésimos: não muda com o acerto da hora. */
class Fix(val latitude: Double, val longitude: Double, val accuracy: Float, val at: Long, val altitude: Double? = null)

/** Um satélite que o aparelho ouve: de que sistema é, a força do sinal em dB-Hz e se entrou na conta da posição. */
class Satellite(val system: String, val strength: Float, val used: Boolean)

/** O que se ouve dos satélites agora. */
class Sky(satellites: List<Satellite>) {
    enum class Signal { NONE, WEAK, FAIR, STRONG }

    val seen = satellites.size
    val used = satellites.count { it.used }

    /** Média dos quatro mais fortes, que é o mínimo para saber a posição; os usados valem antes dos outros. */
    val strength: Float = satellites.filter { it.used }.ifEmpty { satellites }.map { it.strength }.sortedDescending().take(4).let { if (it.isEmpty()) 0f else it.average().toFloat() }

    val signal = when {
        strength <= 0f -> Signal.NONE
        strength < 25f -> Signal.WEAK
        strength < 35f -> Signal.FAIR
        else -> Signal.STRONG
    }

    /** Cada sistema com quantos estão em uso e quantos se ouvem, do que ajuda mais ao que ajuda menos. */
    val systems: List<Triple<String, Int, Int>> = satellites.groupBy { it.system }.map { (s, l) -> Triple(s, l.count { it.used }, l.size) }
        .sortedWith(compareByDescending<Triple<String, Int, Int>> { it.second }.thenByDescending { it.third })
}

/** Quando uma posição serve para marcar o ponto. */
object FixRules {
    /** Em metros. Com isto ou menos, marca na hora. */
    const val GOOD = 10f

    /** Pior que isto não serve nem depois de esperar. */
    const val USABLE = 50f

    /** Quanto esperar por uma posição boa antes de aceitar a melhor que houver, em milésimos. */
    const val PATIENCE = 15_000L
    const val GIVE_UP = 120_000L

    /** Uma posição de antes do toque pode ser de outro lugar: quem marca vinha andando. */
    const val MAX_AGE = 3_000L

    sealed interface Decision
    class Save(val fix: Fix) : Decision
    data object Wait : Decision
    data object GiveUp : Decision

    fun decide(fixes: List<Fix>, tappedAt: Long, now: Long): Decision {
        val best = best(fixes, tappedAt)
        val waited = now - tappedAt
        return when {
            best != null && (best.accuracy <= GOOD || waited >= PATIENCE && best.accuracy <= USABLE) -> Save(best)
            waited >= GIVE_UP -> GiveUp
            else -> Wait
        }
    }

    fun best(fixes: List<Fix>, tappedAt: Long): Fix? = fixes.filter { it.at >= tappedAt - MAX_AGE }.minByOrNull { it.accuracy }

    /** 4,2 metros vira "±4 m". */
    fun describe(accuracy: Double): String = "±${accuracy.roundToInt().coerceAtLeast(1)} m"

    /** Sete casas de um grau são um centímetro. */
    fun round(value: Double, places: Int): Double = 10.0.pow(places).let { (value * it).roundToLong() / it }
}

/** Os pontos marcados aqui e os que vieram do computador. */
class PointStore(private val helper: Database) {

    fun all(): List<FieldPoint> = points("1 = 1 ORDER BY taken_at DESC, rowid DESC")
    fun point(key: String): FieldPoint? = points("key = ?", key).firstOrNull()

    /** Os que o computador ainda não confirmou. */
    fun toSend(): List<FieldPoint> = points("from_computer = 0 ORDER BY taken_at, rowid")

    /** Os tipos escritos à mão, para não escrever de novo. */
    fun customTypes(): List<String> =
        helper.query("SELECT DISTINCT type FROM point ORDER BY type COLLATE NOCASE") { it.getString(0) } - (PointTypes.QUICK + PointTypes.OTHERS).toSet()

    private fun points(where: String, vararg args: Any) = helper.query(
        "SELECT key, type, note, farm, farm_new, latitude, longitude, accuracy, taken_at, sent, from_computer FROM point WHERE $where", *args
    ) {
        FieldPoint(
            it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getInt(4) == 1, it.getDouble(5), it.getDouble(6),
            it.getDouble(7), it.getLong(8), it.getInt(9) == 1, it.getInt(10) == 1
        )
    }

    fun mark(type: String, farm: Farm?, fix: Fix, now: Long): FieldPoint {
        val point = FieldPoint(
            Edit.newKey(), type, "", farm?.name.orEmpty(), farm?.isLocal ?: false, FixRules.round(fix.latitude, 7),
            FixRules.round(fix.longitude, 7), FixRules.round(fix.accuracy.toDouble(), 1), now
        )
        put(helper.writableDatabase, point)
        return point
    }

    /** Muda um ponto que ainda não saiu do celular. Devolve false se ele já saiu. */
    fun change(key: String, type: String, note: String): Boolean = helper.writableDatabase.update(
        "point", values("type" to type, "note" to note.trim().replace(Regex("\\s+"), " ").take(PointTypes.MAX_NOTE)), HERE, arrayOf(key)
    ) > 0

    /** Só apaga um ponto que ainda não saiu do celular. */
    fun delete(key: String): Boolean = helper.writableDatabase.delete("point", HERE, arrayOf(key)) > 0

    fun markSent(points: List<FieldPoint>) = helper.transaction { db ->
        for (p in points) db.update("point", values("sent" to true), "key = ?", arrayOf(p.key))
    }

    /** Vale o que veio do computador; o que ele ainda não tem fica aqui, para ir na próxima troca. */
    fun replace(db: SQLiteDatabase, file: ComputerFile) {
        for (key in file.deletedPoints) db.delete("point", "key = ?", arrayOf(key))
        db.execSQL("UPDATE point SET from_computer = 0")
        for (p in file.points) put(db, p)
    }

    private fun put(db: SQLiteDatabase, p: FieldPoint) {
        val row = values(
            "key" to p.key, "type" to p.type, "note" to p.note, "farm" to p.farm, "farm_new" to p.farmIsNew,
            "taken_at" to p.takenAt, "sent" to p.sent, "from_computer" to p.fromComputer
        )
        for ((column, value) in listOf("latitude" to p.latitude, "longitude" to p.longitude, "accuracy" to p.accuracy)) row.put(column, value)
        db.insertWithOnConflict("point", null, row, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private companion object {
        const val HERE = "key = ? AND sent = 0 AND from_computer = 0"
    }
}
