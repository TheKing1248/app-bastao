package br.com.bastao

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import java.util.UUID

/**
 * O celular se oferece por Bluetooth LE para o programa do computador, que procura e conecta. Convive com o
 * bastão, que é outra conexão. Só existe com a janela do código aberta; [close] encerra tudo.
 */
@SuppressLint("MissingPermission") // a tela só cria esta classe depois de pedir a permissão
class ComputerLink(
    private val context: Context, code: String, host: ComputerSync.Host,
    /** Este aparelho não consegue se oferecer: resta o arquivo. */
    private val onUnavailable: () -> Unit,
) : ComputerSync.Link {

    private val main = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val advertiser get() = manager.adapter?.bluetoothLeAdvertiser
    private var server: BluetoothGattServer? = null

    /** Quem mandou o primeiro "ola". O sistema também avisa aqui as conexões do bastão, que não interessam. */
    private var computer: BluetoothDevice? = null

    /** Por endereço: a negociação vem antes do "ola", quando ainda não se sabe quem é o computador. */
    private val mtus = HashMap<String, Int>()

    private class Packet(val characteristic: BluetoothGattCharacteristic, val value: ByteArray)

    private val queue = ArrayDeque<Packet>()
    private var sending = false
    private var dataPending = false
    private var closing = false

    private val sync = ComputerSync(code, this, host)

    private val control = characteristic(CONTROL)
    private val data = characteristic(DATA)

    private val advertisement = AdvertiseData.Builder().addServiceUuid(ParcelUuid(SERVICE)).build()
    private val scanResponse = AdvertiseData.Builder().addServiceData(ParcelUuid(SERVICE), code.toByteArray()).build()

    private val advertising = object : AdvertiseCallback() {
        override fun onStartFailure(errorCode: Int) {
            main.post { if (server != null) onUnavailable() }
        }
    }

    private val timeout = Runnable { sync.timedOut() }

    fun open() {
        server = if (advertiser == null) null else manager.openGattServer(context, callback)
        val service = BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(control)
        service.addCharacteristic(data)
        if (server?.addService(service) != true) onUnavailable()
    }

    fun allow() = sync.allow()

    fun cancel() = sync.cancel()

    /** Desliga. Se o computador está conectado, dá tempo para ele ler a última mensagem e desligar primeiro. */
    fun close() {
        if (closing) return
        closing = true
        main.removeCallbacks(timeout)
        advertiser?.stopAdvertising(advertising)
        if (computer == null) shutDown() else main.postDelayed(::shutDown, LAST_MESSAGE_MILLIS)
    }

    private fun shutDown() {
        val open = server ?: return
        server = null
        main.removeCallbacksAndMessages(null)
        computer?.let(open::cancelConnection)
        open.close()
    }

    // --- o que o computador manda

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) = onMain {
            if (status != BluetoothGatt.GATT_SUCCESS) return@onMain onUnavailable()
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(true)
                .build()
            advertiser?.startAdvertising(settings, advertisement, scanResponse, advertising) ?: onUnavailable()
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) = onMain {
            if (device != computer || newState != BluetoothProfile.STATE_DISCONNECTED) return@onMain
            sync.disconnected()
            shutDown()
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) = onMain {
            mtus[device.address] = mtu
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray
        ) = onMain {
            val accepted = !preparedWrite && offset == 0
            if (responseNeeded) {
                val status = if (accepted) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED
                server?.sendResponse(device, requestId, status, 0, null)
            }
            if (accepted && !closing) received(device, characteristic.uuid, value)
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray
        ) = onMain {
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor
        ) = onMain {
            server?.sendResponse(
                device, requestId, BluetoothGatt.GATT_SUCCESS, 0, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            )
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) = onMain {
            if (device != computer) return@onMain
            sending = false
            if (status == BluetoothGatt.GATT_SUCCESS) sendNext() else sync.disconnected()
        }
    }

    /** O sistema chama o servidor em outra linha de execução. */
    private fun onMain(work: () -> Unit) {
        main.post { if (server != null) work() }
    }

    private fun received(device: BluetoothDevice, characteristic: UUID, value: ByteArray) {
        if (computer == null && characteristic == CONTROL) {
            computer = device
            advertiser?.stopAdvertising(advertising)
        }
        when {
            device != computer -> notify(device, Packet(control, BUSY.toByteArray()))
            characteristic == CONTROL -> sync.onMessage(value.decodeToString())
            characteristic == DATA -> sync.onPacket(value)
        }
    }

    // --- o que o celular manda: uma notificação por vez

    override fun send(message: String) {
        queue.addLast(Packet(control, message.toByteArray()))
        sendNext()
    }

    override fun sendData() {
        dataPending = true
        sendNext()
    }

    private fun sendNext() {
        val device = computer
        if (sending || device == null) return
        val packet = queue.removeFirstOrNull() ?: nextData() ?: return
        sending = notify(device, packet)
        if (!sending) sync.disconnected()
    }

    private fun nextData(): Packet? {
        if (!dataPending) return null
        val mtu = computer?.let { mtus[it.address] } ?: DEFAULT_MTU
        val bytes = sync.nextPacket(minOf(mtu - ATT_HEADER, MAX_VALUE))
        dataPending = bytes != null
        return bytes?.let { Packet(data, it) }
    }

    private fun notify(device: BluetoothDevice, packet: Packet): Boolean {
        val server = server ?: return false
        if (Build.VERSION.SDK_INT >= 33) {
            return server.notifyCharacteristicChanged(device, packet.characteristic, false, packet.value) ==
                BluetoothStatusCodes.SUCCESS
        }
        @Suppress("DEPRECATION")
        packet.characteristic.value = packet.value
        @Suppress("DEPRECATION")
        return server.notifyCharacteristicChanged(device, packet.characteristic, false)
    }

    override fun waitFor(seconds: Long) {
        main.removeCallbacks(timeout)
        if (!closing) main.postDelayed(timeout, seconds * 1000)
    }

    companion object {
        val SERVICE: UUID = UUID.fromString("7b1e0001-5c3a-4f0e-9d52-6a1f0c8e2b10")
        val CONTROL: UUID = UUID.fromString("7b1e0002-5c3a-4f0e-9d52-6a1f0c8e2b10")
        val DATA: UUID = UUID.fromString("7b1e0003-5c3a-4f0e-9d52-6a1f0c8e2b10")
        private const val BUSY = """{"op":"recusado","motivo":"O celular já está ligado a outro computador."}"""
        private const val DEFAULT_MTU = 23
        private const val ATT_HEADER = 3
        private const val MAX_VALUE = 512
        private const val LAST_MESSAGE_MILLIS = 2_000L

        private fun characteristic(uuid: UUID) = BluetoothGattCharacteristic(
            uuid,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        ).apply {
            addDescriptor(
                BluetoothGattDescriptor(
                    BleConnection.CLIENT_CONFIG,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
                )
            )
        }
    }
}
