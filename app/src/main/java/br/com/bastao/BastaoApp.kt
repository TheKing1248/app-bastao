package br.com.bastao

import android.app.Application
import android.content.Context
import java.util.Calendar
import java.util.Locale

/** A cor, a frase e o tipo de vibração de cada resposta. As frases são as de inventario/interface/textos.py. */
enum class ScanResult(val tone: Tone, val phrase: Int, val good: Boolean = false) {
    // Entrada, Saída e Conferência
    ADDED(Tone.OK, R.string.scan_added, true),
    READDED(Tone.OK, R.string.scan_readded, true),
    ALREADY_IN(Tone.REPEATED, R.string.scan_already_in),
    REMOVED(Tone.REMOVED, R.string.scan_removed, true),
    ALREADY_OUT(Tone.REPEATED, R.string.scan_already_out),
    FOUND(Tone.OK, R.string.scan_found, true),
    INACTIVE(Tone.ERROR, R.string.scan_inactive),
    NOT_REGISTERED(Tone.NEW, R.string.scan_not_registered),
    ON_ANIMAL(Tone.ERROR, R.string.scan_on_animal),
    NOTED(Tone.OK, R.string.scan_noted, true),
    ALREADY_READ(Tone.REPEATED, R.string.scan_already_read),

    // Brincos: só consulta
    SHOWN(Tone.OK, R.string.status_in_stock, true),
    SHOWN_ON_ANIMAL(Tone.OK, R.string.status_on_animal, true),
    SHOWN_OUT(Tone.REPEATED, R.string.status_out),

    /** O código de verificação não confere; nada é gravado. */
    CORRUPTED(Tone.ERROR, R.string.scan_corrupted),
    UNRECOGNIZED(Tone.ERROR, R.string.scan_unrecognized),

    // Contagem
    COUNTED(Tone.OK, R.string.scan_counted, true),
    REGISTERED(Tone.OK, R.string.scan_registered, true),
    OTHER_LOT(Tone.REPEATED, R.string.scan_other_lot),
    OTHER_FARM(Tone.REPEATED, R.string.scan_other_farm),
    NO_ANIMAL(Tone.ERROR, R.string.scan_no_animal),
    ALREADY_COUNTED(Tone.REPEATED, R.string.scan_already_counted),
    /** O animal consta como vendido, morto ou desaparecido; nada é gravado. */
    NOT_IN_HERD(Tone.ERROR, R.string.scan_not_in_herd),
    NO_COUNTING(Tone.ERROR, R.string.scan_no_counting);

    companion object {
        fun of(result: StockResult) = valueOf(result.name)
    }
}

/** [label] é o que aparece grande no painel; nulo quando a leitura não serviu. [key] é a chave do brinco. */
data class Scan(val result: ScanResult, val label: Label? = null, val detail: String = "", val key: String? = null)

/** Um resultado que toma a tela como uma leitura, mas não veio do bastão: a troca com o computador. */
data class Notice(val tone: Tone, val phrase: String, val title: String, val detail: String = "")

/** Estado que precisa sobreviver a uma rotação de tela: conexão, tarefa atual e última leitura. */
class BastaoApp : Application() {

    interface Listener {
        fun onConnectionChanged()
        fun onUnsupportedReader()
        fun onScan(scan: Scan)

        /** O acerto da hora terminou; [time] é nulo se o bastão não aceitou. */
        fun onClockSet(time: Calendar?)
    }

    private lateinit var database: Database
    lateinit var stock: StockStore
        private set
    lateinit var herd: HerdStore
        private set

    /** Para onde vai a próxima leitura: a tela aberta por último decide. */
    var mode = Mode.ENTRY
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

    /** A última tarefa aberta entre Entrada, Saída, Conferência e Brincos. */
    var stockMode: Mode
        get() = Mode.entries.firstOrNull { it.name == prefs.getString("mode", "") } ?: Mode.ENTRY
        set(value) = prefs.edit().putString("mode", value.name).apply()

    /** Valem para os próximos brincos que entrarem. */
    var entryLot: String
        get() = prefs.getString("entry_lot", "").orEmpty()
        set(value) = prefs.edit().putString("entry_lot", value).apply()
    var entryPlace: String
        get() = prefs.getString("entry_place", "").orEmpty()
        set(value) = prefs.edit().putString("entry_place", value).apply()

    /** Motivo da próxima saída. */
    var exitReason: String
        get() = prefs.getString("exit_reason", null) ?: TagStatus.REASONS.first()
        set(value) = prefs.edit().putString("exit_reason", value).apply()

    /** Cor do último brinco numerado digitado. */
    var tagColor: String
        get() = prefs.getString("tag_color", null) ?: NumberedTag.COLORS.first()
        set(value) = prefs.edit().putString("tag_color", value).apply()

    override fun onCreate() {
        super.onCreate()
        database = Database(this)
        stock = StockStore(database)
        herd = HerdStore(database)
    }

    /** O estoque e o rebanho que vieram do computador. */
    fun receive(file: ComputerFile) = database.transaction {
        stock.replaceStock(file)
        herd.replaceHerd(file)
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

    val readerHasCommands get() = ble.hasCommands
    fun countStored(onCount: (Long?) -> Unit) = ble.countStored(onCount)
    fun eraseStored(expected: Long, onResult: (EraseResult) -> Unit) = ble.eraseStored(expected, onResult)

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
            else -> record(tag.number, TagParser.chipType(line), line)
        }
    }

    /** Um brinco digitado: 15 dígitos ou V-COR-NÚMERO. */
    fun type(key: String) = record(key, "", "")

    private fun record(key: String, chipType: String, rawLine: String) = when (mode) {
        Mode.COUNTING -> count(key, rawLine)
        Mode.TAGS -> look(key, rawLine)
        else -> recordInSession(key, chipType, rawLine)
    }

    private fun recordInSession(key: String, chipType: String, rawLine: String) {
        val animal = herd.animalByTag(key)
        val entry = mode == Mode.ENTRY
        val reading = stock.record(
            mode, key, animal != null, System.currentTimeMillis(),
            lot = if (entry) entryLot else "", place = if (entry) entryPlace else "",
            reason = if (mode == Mode.EXIT) exitReason else "", chipType = chipType, rawLine = rawLine
        )
        val result = reading?.let { ScanResult.of(it.result) } ?: ScanResult.ALREADY_READ
        publish(Scan(result, Label.ofTag(key), withTemperature(rawLine, describe(key, animal)), key))
    }

    private fun look(key: String, rawLine: String) {
        val tag = stock.tag(key)
        val animal = herd.animalByTag(key)
        val result = when {
            animal != null || tag?.status == TagStatus.ON_ANIMAL -> ScanResult.SHOWN_ON_ANIMAL
            tag == null -> ScanResult.NOT_REGISTERED
            tag.status == TagStatus.IN_STOCK -> ScanResult.SHOWN
            else -> ScanResult.SHOWN_OUT
        }
        publish(Scan(result, Label.ofTag(key), withTemperature(rawLine, describe(key, animal)), key))
    }

    /** O que se sabe do brinco: o animal que está com ele ou o cadastro do estoque. */
    private fun describe(key: String, animal: Animal?): String {
        if (animal != null) return animal.label.oneLine + " · " + herd.describe(animal)
        val details = stock.tag(key)?.details().orEmpty()
        // Entrada, Saída e Conferência já dizem a situação na frase.
        return (if (mode == Mode.TAGS) details else details.drop(1)).joinToString(" · ").replaceFirstChar(Char::uppercase)
    }

    private fun count(key: String, rawLine: String) {
        herd.animalByTag(key)?.let { return count(it, rawLine) }
        val counting = herd.openCounting() ?: return publish(Scan(ScanResult.NO_COUNTING, Label.ofTag(key)))
        val numbered = key.startsWith("V-")
        if (counting.registers) {
            return countNew(counting, if (numbered) "" else key, if (numbered) key else "", "", rawLine)
        }
        val item = herd.countUnknownChip(counting, key, rawLine, System.currentTimeMillis())
        val result = if (item == null) ScanResult.ALREADY_COUNTED else ScanResult.NO_ANIMAL
        publish(Scan(result, Label.ofTag(key), withTemperature(rawLine)))
    }

    /** Cadastra um animal na fazenda da contagem e já o conta. */
    fun countNew(counting: Counting, chip: String, visual: String, brand: String, rawLine: String = "") {
        lateinit var animal: Animal
        database.transaction {
            animal = herd.register(counting, chip, visual, brand)
            herd.countAnimal(counting, animal, rawLine, System.currentTimeMillis())
        }
        publish(Scan(ScanResult.REGISTERED, animal.label, withTemperature(rawLine)))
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

    /** O painel deixa de mostrar a última leitura (troca de tarefa, leitura apagada). */
    fun clearLastScan() {
        lastScan = null
        notice = null
    }
}

fun formatTemperature(celsius: Double) = String.format(Locale("pt", "BR"), "%.1f °C", celsius)

/** Situação, lote e o que mais houver no cadastro do brinco. */
fun StockTag.details(): List<String> = listOf(
    TagStatus.describe(status), if (lot.isEmpty()) "" else lotLabel(lot), info.place,
    if (info.visualNumber.isEmpty() || key.startsWith("V-")) "" else "nº ${info.visualNumber}", info.description, info.note
).filter { it.isNotEmpty() }
