package br.com.bastao

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult as BleResult
import android.bluetooth.le.ScanSettings
import android.os.ParcelUuid

data class FoundReader(
    val device: BluetoothDevice,
    val name: String,
    val ble: Boolean,
    val likelyReader: Boolean,
    val unnamed: Boolean = false,
)

/** Junta os aparelhos já pareados (Bluetooth clássico) com os Bluetooth LE por perto. */
@SuppressLint("MissingPermission") // a tela pede as permissões antes de procurar
class ReaderSearch(
    private val adapter: BluetoothAdapter,
    /** O que aparece primeiro na lista: bastões ou balanças. */
    private val looksRight: (String?) -> Boolean = ::looksLikeReader,
    /** Como chamar um aparelho sem nome que esteja bem perto; nulo para não mostrar. A balança pode não dizer o nome. */
    private val nameless: String? = null,
    private val onChange: (List<FoundReader>) -> Unit,
) {
    private val found = LinkedHashMap<String, FoundReader>()

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: BleResult) {
            val services = result.scanRecord?.serviceUuids.orEmpty()
            val hasService = ParcelUuid(BleConnection.SERVICE) in services
            val name = result.scanRecord?.deviceName ?: result.device.name
            if (name == null && !hasService) {
                // O nome pode vir só depois: o que já tem um fica como está.
                if (nameless != null && result.rssi >= NEAR_DBM && result.device.address !in found)
                    add(FoundReader(result.device, "$nameless ${result.device.address.takeLast(5)}", true, false, unnamed = true))
                return
            }
            add(FoundReader(result.device, name ?: result.device.address, true, hasService || looksRight(name)))
        }
    }

    fun start() {
        for (d in adapter.bondedDevices) {
            val name = d.name ?: d.address
            found[d.address] =
                FoundReader(d, name, d.type == BluetoothDevice.DEVICE_TYPE_LE, looksRight(name))
        }
        publish()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        adapter.bluetoothLeScanner?.startScan(null, settings, callback)
    }

    fun stop() {
        // Com o Bluetooth desligado no meio da busca, o Android lança IllegalStateException.
        try {
            adapter.bluetoothLeScanner?.stopScan(callback)
        } catch (_: IllegalStateException) {
        }
    }

    private fun add(reader: FoundReader) {
        val known = found[reader.device.address]
        if (known == reader || known?.ble == false) return
        found[reader.device.address] = reader
        publish()
    }

    private fun publish() = onChange(found.values.sortedBy { if (it.likelyReader) 0 else if (it.unnamed) 2 else 1 })

    companion object {
        private const val NEAR_DBM = -70
        private val NAMES = listOf(
            "rfid", "uart", "eid", "fdx", "hdx", "reader", "stick", "allflex", "rs420", "awr",
            "tru-test", "xrs", "srs", "gallagher", "agrident", "datamars"
        )

        private val SCALES = listOf("s3", "scale", "weigh", "balan", "tru-test", "trutest", "datamars", "xr5000", "id5000")
        /** Só em nome de balança: a Tru-Test faz bastões também. */
        private val ONLY_SCALES = listOf("scale", "weigh", "balan")

        private fun String.hasAny(words: List<String>) = words.any { contains(it, ignoreCase = true) }

        fun looksLikeReader(name: String?): Boolean = name != null && name.hasAny(NAMES) && !name.hasAny(ONLY_SCALES)

        fun looksLikeScale(name: String?): Boolean = name != null && name.hasAny(SCALES)
    }
}
