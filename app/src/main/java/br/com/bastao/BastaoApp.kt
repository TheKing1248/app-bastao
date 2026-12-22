package br.com.bastao

import android.app.Application
import android.content.Context
import java.util.Calendar
import java.util.Locale

enum class Mode { READING, COUNTING }

enum class ScanResult {
    ADDED, DUPLICATE,
    /** O código de verificação não confere; nada é gravado. */
    CORRUPTED,
    UNRECOGNIZED,

    // só na contagem
    COUNTED, OTHER_LOT, OTHER_FARM, NO_ANIMAL, ALREADY_COUNTED,
    /** O animal consta como vendido, morto ou desaparecido; nada é gravado. */
    NOT_IN_HERD,
    NO_COUNTING,
}

/** [label] é o que aparece grande no painel; nulo quando a leitura não serviu. */
data class Scan(val result: ScanResult, val label: Label? = null, val detail: String = "", val tag: Tag? = null)

/** Um resultado que toma a tela como uma leitura, mas não veio do bastão: a troca com o computador. */
data class Notice(val tone: Tone, val phrase: String, val title: String, val detail: String = "")

/** Estado que precisa sobreviver a uma rotação de tela: conexão, lote atual e leituras. */
class BastaoApp : Application() {

    interface Listener {
        fun onConnectionChanged()
        fun onUnsupportedReader()
        fun onScan(scan: Scan)

        /** O acerto da hora terminou; [time] é nulo se o bastão não aceitou. */
        fun onClockSet(time: Calendar?)
    }

    lateinit var store: ReadingStore
        private set
    lateinit var herd: HerdStore
        private set

    /** Para onde vai a próxima leitura: a tela aberta por último decide. */
    var mode = Mode.READING
        set(value) {
            if (field != value) clearLastScan()
            field = value
        }
    var listener: Listener? = null
    var connectionState = ConnectionState.DISCONNECTED
        private set
    var readerName = ""
        private set

    /** Porcentagem da bateria do bastão; nulo enquanto ele não informa. */
    var battery: Int? = null
        private set
    private var clockFailureShown = false
    private var clockAsked = false

    var lastScan: Scan? = null
        private set

    var notice: Notice? = null
        private set

    /** Últimas linhas exatamente como o bastão mandou, para diagnosticar formatos novos. */
    val rawLines = ArrayDeque<String>()

    private val prefs by lazy { getSharedPreferences("bastao", Context.MODE_PRIVATE) }

    private val serial = ReaderConnection(::stateChanged, ::receive)
    private val ble by lazy {
        BleConnection(
            this, ::stateChanged, ::receive,
            onUnsupported = { listener?.onUnsupportedReader() },
            onBattery = { battery = it; listener?.onConnectionChanged() },
            onClock = ::clockDone
        )
    }

    var batchId: Long
        get() = prefs.getLong("batch", -1)
        set(value) = prefs.edit().putLong("batch", value).apply()

    override fun onCreate() {
        super.onCreate()
        store = ReadingStore(this)
        herd = HerdStore(store)
        ensureBatch()
    }

    fun currentBatch(): Batch = store.batches().first { it.id == batchId }

    fun ensureBatch() {
        val batches = store.batches()
        if (batches.none { it.id == batchId }) {
            batchId = batches.firstOrNull()?.id ?: store.createBatch(getString(R.string.first_batch))
        }
    }

    fun connect(reader: FoundReader) {
        disconnect()
        readerName = reader.name
        clockFailureShown = false
        if (reader.ble) ble.connect(reader.device, reader.name) else serial.connect(reader.device)
    }

    fun disconnect() {
        ble.disconnect()
        serial.disconnect() // também avisa a tela
    }

    /** Acerta a hora do bastão a pedido. Devolve false se ele não está conectado ou não tem esse comando. */
    fun setClock(): Boolean {
        clockAsked = connectionState == ConnectionState.CONNECTED && ble.setClock()
        return clockAsked
    }

    /** O acerto automático só aparece se falhar, e uma vez só: a conexão cai e volta muitas vezes no curral. */
    private fun clockDone(time: Calendar?) {
        if (clockAsked || time == null && !clockFailureShown) listener?.onClockSet(time)
        if (time == null) clockFailureShown = true
        clockAsked = false
    }

    private fun stateChanged(state: ConnectionState) {
        connectionState = state
        if (state != ConnectionState.CONNECTED) {
            battery = null
            if (clockAsked) clockDone(null)
        }
        listener?.onConnectionChanged()
    }

    /** Uma linha que chegou do bastão. */
    fun receive(line: String) {
        rawLines.addFirst(line)
        while (rawLines.size > 100) rawLines.removeLast()
        if (line == "ERROR") return // o bastão manda isto depois de algumas leituras; não é um chip

        val tag = TagParser.parse(line)
        when {
            VerificationCode.check(line) == Verification.INVALID -> publish(Scan(ScanResult.CORRUPTED))
            tag == null -> publish(Scan(ScanResult.UNRECOGNIZED))
            else -> record(tag, TagParser.chipType(line), line)
        }
    }

    /** Um número de chip digitado. Devolve false se não for um. */
    fun type(text: String): Boolean {
        val tag = TagParser.parse(text) ?: return false
        record(tag, "", "")
        return true
    }

    private fun record(tag: Tag, chipType: String, rawLine: String) {
        val animal = herd.animalByChip(tag.number)
        if (mode == Mode.COUNTING) return count(tag, animal, rawLine)
        val added = store.add(batchId, tag, System.currentTimeMillis(), chipType, rawLine)
        val detail = if (animal == null) "" else animal.label.oneLine + " · " + herd.describe(animal)
        val result = if (added) ScanResult.ADDED else ScanResult.DUPLICATE
        publish(Scan(result, tag.label, withTemperature(rawLine, detail), tag))
    }

    private fun count(tag: Tag, animal: Animal?, rawLine: String) {
        if (animal != null) return count(animal, rawLine)
        val counting = herd.openCounting() ?: return publish(Scan(ScanResult.NO_COUNTING, tag.label))
        val item = herd.countUnknownChip(counting, tag.number, rawLine, System.currentTimeMillis())
        val result = if (item == null) ScanResult.ALREADY_COUNTED else ScanResult.NO_ANIMAL
        publish(Scan(result, tag.label, withTemperature(rawLine)))
    }

    /** Conta um animal, lido pelo bastão ou escolhido na mão. */
    fun count(animal: Animal, rawLine: String = "") {
        val counting = herd.openCounting()
            ?: return publish(Scan(ScanResult.NO_COUNTING, animal.label, herd.describe(animal)))
        if (animal.status != Animal.IN_HERD) {
            return publish(Scan(ScanResult.NOT_IN_HERD, animal.label, "consta como ${animal.status}"))
        }
        val item = herd.countAnimal(counting, animal, rawLine, System.currentTimeMillis())
        val result = when (item?.result) {
            null -> ScanResult.ALREADY_COUNTED
            CountResult.COUNTED -> ScanResult.COUNTED
            CountResult.OTHER_LOT -> ScanResult.OTHER_LOT
            else -> ScanResult.OTHER_FARM
        }
        publish(Scan(result, animal.label, withTemperature(rawLine, item?.detail.orEmpty())))
    }

    private fun withTemperature(rawLine: String, detail: String = "") =
        listOf(TagParser.temperature(rawLine)?.let(::formatTemperature).orEmpty(), detail)
            .filter { it.isNotEmpty() }.joinToString("\n")

    private fun publish(scan: Scan) {
        notice = null
        lastScan = scan
        listener?.onScan(scan)
    }

    fun show(notice: Notice) {
        lastScan = null
        this.notice = notice
    }

    /** O painel deixa de mostrar a última leitura (troca de lote, leitura apagada). */
    fun clearLastScan() {
        lastScan = null
        notice = null
    }
}

fun formatTemperature(celsius: Double) = String.format(Locale("pt", "BR"), "%.1f °C", celsius)
