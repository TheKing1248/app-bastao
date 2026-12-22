package br.com.bastao

import android.app.Application
import android.content.Context

enum class ScanResult { ADDED, DUPLICATE, UNRECOGNIZED }

/** Estado que precisa sobreviver a uma rotação de tela: conexão, lote atual e leituras. */
class BastaoApp : Application() {

    interface Listener {
        fun onConnectionChanged()
        fun onUnsupportedReader()
        fun onScan(result: ScanResult, tag: Tag?)
    }

    lateinit var store: ReadingStore
        private set
    var listener: Listener? = null
    var connectionState = ConnectionState.DISCONNECTED
        private set
    var readerName = ""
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

    fun receive(line: String) {
        rawLines.addFirst(line)
        while (rawLines.size > 100) rawLines.removeLast()

        val tag = TagParser.parse(line)
        val result = when {
            tag == null -> ScanResult.UNRECOGNIZED
            store.add(batchId, tag, System.currentTimeMillis()) -> ScanResult.ADDED
            else -> ScanResult.DUPLICATE
        }
        listener?.onScan(result, tag)
    }
}
