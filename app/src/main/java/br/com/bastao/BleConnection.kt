package br.com.bastao

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.UUID

/**
 * Conexão Bluetooth LE com o bastão, sem pareamento. O bastão RFID_UART (módulo
 * MUYU MY-BT102) manda o texto da leitura por notificações na característica FFE1.
 * Em outros aparelhos, escuta todas as características que notificam.
 * Se a conexão cair, tenta de novo até [disconnect]. Tudo roda na thread principal.
 */
@SuppressLint("MissingPermission") // a tela pede as permissões antes de conectar
class BleConnection(
    private val context: Context,
    private val onState: (ConnectionState) -> Unit,
    private val onLine: (String) -> Unit,
    private val onUnsupported: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var link: Link? = null

    fun connect(device: BluetoothDevice) {
        link?.cancel()
        link = Link(device).also { it.open() }
    }

    fun disconnect() {
        link?.cancel()
        link = null
    }

    private inner class Link(private val device: BluetoothDevice) : BluetoothGattCallback() {
        private var cancelled = false
        private var gatt: BluetoothGatt? = null
        private val framer = LineFramer()
        private val pending = ArrayDeque<BluetoothGattCharacteristic>()

        private val flush = Runnable { framer.flushIfComplete()?.let(onLine) }
        private val open = Runnable { open() }
        private val timeout = Runnable { retry() }

        fun open() {
            onState(ConnectionState.CONNECTING)
            framer.reset()
            pending.clear()
            main.postDelayed(timeout, SETUP_TIMEOUT_MS)
            gatt = device.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE)
        }

        fun cancel() {
            cancelled = true
            closeGatt()
            main.removeCallbacks(open)
        }

        private fun closeGatt() {
            main.removeCallbacks(timeout)
            main.removeCallbacks(flush)
            gatt?.disconnect()
            gatt?.close()
            gatt = null
        }

        private fun retry() {
            closeGatt()
            onState(ConnectionState.CONNECTING)
            main.removeCallbacks(open)
            main.postDelayed(open, RETRY_MS)
        }

        /** Os eventos chegam em threads do sistema; ignora os de conexões já encerradas. */
        private fun on(source: BluetoothGatt, action: () -> Unit) {
            main.post { if (!cancelled && source === gatt) action() }
        }

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) = on(g) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                if (!g.discoverServices()) retry()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                retry()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = on(g) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                retry()
                return@on
            }
            val sources = dataCharacteristics(g)
            if (sources.isEmpty()) {
                disconnect()
                onState(ConnectionState.DISCONNECTED)
                onUnsupported()
            } else {
                pending.addAll(sources)
                subscribeNext(g)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = on(g) {
            if (status == BluetoothGatt.GATT_SUCCESS) subscribeNext(g) else retry()
        }

        /** O Android só aceita uma operação por vez: assina a próxima quando a anterior termina. */
        private fun subscribeNext(g: BluetoothGatt) {
            while (true) {
                val c = pending.removeFirstOrNull()
                if (c == null) {
                    main.removeCallbacks(timeout)
                    onState(ConnectionState.CONNECTED)
                    return
                }
                if (!g.setCharacteristicNotification(c, true)) return retry()
                val config = c.getDescriptor(CLIENT_CONFIG) ?: continue
                if (!enable(g, config, c.has(BluetoothGattCharacteristic.PROPERTY_NOTIFY))) retry()
                return
            }
        }

        @Suppress("DEPRECATION")
        private fun enable(g: BluetoothGatt, config: BluetoothGattDescriptor, notify: Boolean): Boolean {
            val value = if (notify) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) {
                return g.writeDescriptor(config, value) == BluetoothStatusCodes.SUCCESS
            }
            config.value = value
            return g.writeDescriptor(config)
        }

        // Android 13 ou mais novo
        override fun onCharacteristicChanged(
            g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray
        ) = received(g, value)

        // Android 12 ou mais antigo
        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            c.value?.let { received(g, it.copyOf()) }
        }

        private fun received(g: BluetoothGatt, bytes: ByteArray) = on(g) {
            main.removeCallbacks(flush)
            framer.feed(bytes, bytes.size).forEach(onLine)
            main.postDelayed(flush, FLUSH_MS)
        }
    }

    companion object {
        val SERVICE: UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        val DATA: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        val CLIENT_CONFIG: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val RETRY_MS = 2000L
        private const val FLUSH_MS = 400L
        private const val SETUP_TIMEOUT_MS = 35_000L

        private fun BluetoothGattCharacteristic.has(property: Int) = properties and property != 0

        private fun dataCharacteristics(g: BluetoothGatt): List<BluetoothGattCharacteristic> {
            val all = g.services.flatMap { it.characteristics }
            all.firstOrNull { it.uuid == DATA }?.let { return listOf(it) }
            return all.filter {
                it.has(BluetoothGattCharacteristic.PROPERTY_NOTIFY) ||
                    it.has(BluetoothGattCharacteristic.PROPERTY_INDICATE)
            }
        }
    }
}
