package br.com.bastao

import android.app.Application
import android.content.Context

/** CORRUPTED: o código de verificação não confere; a leitura não é gravada. */
enum class ScanResult { ADDED, DUPLICATE, CORRUPTED, UNRECOGNIZED }

data class Scan(val result: ScanResult, val tag: Tag?)

/** Estado que precisa sobreviver a uma rotação de tela: conexão, lote atual e leituras. */
class BastaoApp : Application() {

    interface Listener {
        fun onConnectionChanged()
        fun onUnsupportedReader()
        fun onScan(scan: Scan)
    }

    lateinit var store: ReadingStore
        private set
    var listener: Listener? = null
    var connectionState = ConnectionState.DISCONNECTED
        private set
    var readerName = ""
        private set

    var lastScan: Scan? = null
        private set

    /** Últimas linhas exatamente como o bastão mandou, para diagnosticar formatos novos. */
    val rawLines = ArrayDeque<String>()

    private val prefs by lazy { getSharedPreferences("bastao", Context.MODE_PRIVATE) }

    private val serial = ReaderConnection(::stateChanged, ::receive)
    private val ble by lazy {
        BleConnection(this, ::stateChanged, ::receive) { listener?.onUnsupportedReader() }
    }

    var batchId: Long
        get() = prefs.getLong("batch", -1)
        set(value) = prefs.edit().putLong("batch", value).apply()

    override fun onCreate() {
        super.onCreate()
        store = ReadingStore(this)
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
        if (reader.ble) ble.connect(reader.device) else serial.connect(reader.device)
    }

    fun disconnect() {
        ble.disconnect()
        serial.disconnect() // também avisa a tela
    }

    private fun stateChanged(state: ConnectionState) {
        connectionState = state
        listener?.onConnectionChanged()
    }

    /** Uma linha que chegou do bastão. */
    fun receive(line: String) {
        rawLines.addFirst(line)
        while (rawLines.size > 100) rawLines.removeLast()
        if (line == "ERROR") return // o bastão manda isto depois de algumas leituras; não é um chip

        val tag = TagParser.parse(line)
        when {
            VerificationCode.check(line) == Verification.INVALID -> publish(Scan(ScanResult.CORRUPTED, null))
            tag == null -> publish(Scan(ScanResult.UNRECOGNIZED, null))
            else -> record(tag, TagParser.chipType(line), line)
        }
    }

    /** Um número digitado. Devolve false se ele não for um número de chip. */
    fun type(text: String): Boolean {
        val tag = TagParser.parse(text) ?: return false
        record(tag, "", "")
        return true
    }

    private fun record(tag: Tag, chipType: String, rawLine: String) {
        val added = store.add(batchId, tag, System.currentTimeMillis(), chipType, rawLine)
        publish(Scan(if (added) ScanResult.ADDED else ScanResult.DUPLICATE, tag))
    }

    private fun publish(scan: Scan) {
        lastScan = scan
        listener?.onScan(scan)
    }

    /** O painel deixa de mostrar a última leitura (troca de lote, leitura apagada). */
    fun clearLastScan() {
        lastScan = null
    }
}
