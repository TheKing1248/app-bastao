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
import java.util.Calendar
import java.util.UUID

/**
 * Conexão Bluetooth LE com o bastão, sem pareamento. O bastão RFID_UART (módulo
 * MUYU MY-BT102) manda o texto da leitura por notificações na característica FFE1.
 * Em outros aparelhos, escuta todas as características que notificam.
 * Ao conectar no RFID_UART, acerta a hora dele e pergunta a bateria.
 * Se a conexão cair, tenta de novo até [disconnect]. Tudo roda na thread principal.
 */
@SuppressLint("MissingPermission") // a tela pede as permissões antes de conectar
class BleConnection(
    private val context: Context,
    private val onState: (ConnectionState) -> Unit,
    private val onLine: (String) -> Unit,
    private val onUnsupported: () -> Unit,
    private val onBattery: (Int) -> Unit,
    /** A força do sinal em dBm, pedida em [askSignal]. */
    private val onSignal: (Int) -> Unit,
    /** A hora que o bastão aceitou, ou nulo se ele não aceitou. */
    private val onClock: (Calendar?) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var link: Link? = null

    /** [name] é o da busca: o sistema nem sempre guarda o nome de um aparelho não pareado. */
    fun connect(device: BluetoothDevice, name: String) {
        link?.cancel()
        link = Link(device, name).also { it.open() }
    }

    fun disconnect() {
        link?.cancel()
        link = null
    }

    /** Acerta a hora agora; o resultado chega em onClock. Devolve false se este bastão não tem o comando. */
    fun setClock(): Boolean = link?.setClock() ?: false

    /** Mede o sinal. Quem mede é o celular: nada é enviado ao bastão. */
    fun askSignal() = link?.askSignal() ?: Unit

    /** Este bastão conhece os comandos e está conectado. */
    val hasCommands: Boolean get() = link?.hasCommands ?: false

    /** Quantas leituras o bastão tem guardadas; nulo se ele não respondeu. */
    fun countStored(onCount: (Long?) -> Unit) = link?.countStored(onCount) ?: onCount(null)

    /**
     * Apaga as leituras guardadas no bastão, o que não dá para desfazer. Só depois de a pessoa confirmar
     * que quer apagar [expected] leituras: se já não são essas, nada é apagado. Não repete o comando.
     */
    fun eraseStored(expected: Long, onResult: (EraseResult) -> Unit) =
        link?.eraseStored(expected, onResult) ?: onResult(EraseResult.NotSent)

    private class Request(val command: ReaderCommand, val onAnswer: (ByteArray?) -> Unit)

    private inner class Link(private val device: BluetoothDevice, private val name: String) : BluetoothGattCallback() {
        private var cancelled = false
        private var gatt: BluetoothGatt? = null
        private val framer = LineFramer()
        private val splitter = ResponseSplitter()
        private val commands = ArrayDeque<Request>()
        private var waiting: Request? = null
        private var written = false
        private var sentAt = Calendar.getInstance()
        private var response: ByteArray? = null
        private val pending = ArrayDeque<BluetoothGattCharacteristic>()

        private val flush = Runnable { splitter.reset(); framer.flushIfComplete()?.let(onLine) }
        private val open = Runnable { open() }
        private val timeout = Runnable { retry() }
        private val noAnswer = Runnable { finishCommand(null) }
        private val batteryTimer = Runnable { askBattery() }
        private var ready = false
        val hasCommands get() = ready && name == RFID_UART

        fun open() {
            onState(ConnectionState.CONNECTING)
            framer.reset()
            splitter.reset()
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
            main.removeCallbacks(noAnswer)
            main.removeCallbacks(batteryTimer)
            gatt?.disconnect()
            gatt?.close()
            gatt = null
            ready = false
            // Um pedido não passa para a próxima conexão.
            val unanswered = listOfNotNull(waiting) + commands
            waiting = null
            commands.clear()
            unanswered.forEach { it.onAnswer(null) }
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
                    ready = true
                    onState(ConnectionState.CONNECTED)
                    // Outros bastões não conhecem estes comandos.
                    if (name == RFID_UART) {
                        setClock()
                        askBattery()
                    }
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

        // --- comandos: um por vez, porque a resposta não diz a qual deles pertence

        fun setClock(): Boolean {
            if (!hasCommands) return false
            send(ReaderCommand.SET_CLOCK) { data -> onClock(sentAt.takeIf { data != null }) }
            return true
        }

        fun askSignal() {
            if (ready) gatt?.readRemoteRssi()
        }

        override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) = on(g) {
            if (ready && status == BluetoothGatt.GATT_SUCCESS) onSignal(rssi)
        }

        private fun askBattery() {
            send(ReaderCommand.BATTERY) { data ->
                data?.let { onBattery(it[1].toInt().coerceIn(0, 100)) }
                if (ready) main.postDelayed(batteryTimer, BATTERY_INTERVAL_MS)
            }
        }

        fun countStored(onCount: (Long?) -> Unit) {
            if (!hasCommands) return onCount(null)
            send(ReaderCommand.COUNT_STORED) { data -> onCount(data?.let(ReaderCommand::storedCount)) }
        }

        fun eraseStored(expected: Long, onResult: (EraseResult) -> Unit) = countStored { before ->
            when (before) {
                null -> onResult(EraseResult.NotSent)
                expected -> send(ReaderCommand.ERASE_STORED) { answer ->
                    if (answer == null) onResult(EraseResult.Unconfirmed)
                    else countStored { after ->
                        onResult(
                            when (after) {
                                null -> EraseResult.Unconfirmed
                                0L -> EraseResult.Erased
                                else -> EraseResult.Remaining(after)
                            }
                        )
                    }
                }
                else -> onResult(EraseResult.Changed(before))
            }
        }

        private fun send(command: ReaderCommand, onAnswer: (ByteArray?) -> Unit) {
            commands.addLast(Request(command, onAnswer))
            sendNext()
        }

        private fun sendNext() {
            if (waiting != null) return
            val request = commands.removeFirstOrNull() ?: return
            waiting = request
            written = false
            response = null
            main.postDelayed(noAnswer, request.command.timeoutMs)
            sentAt = Calendar.getInstance()
            if (!write(request.command.request(sentAt))) finishCommand(null)
        }

        @Suppress("DEPRECATION")
        private fun write(bytes: ByteArray): Boolean {
            val g = gatt ?: return false
            val c = g.getService(SERVICE)?.getCharacteristic(DATA) ?: return false
            val type = when {
                c.has(BluetoothGattCharacteristic.PROPERTY_WRITE) -> BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                c.has(BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) ->
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                else -> return false
            }
            if (Build.VERSION.SDK_INT >= 33) {
                return g.writeCharacteristic(c, bytes, type) == BluetoothStatusCodes.SUCCESS
            }
            c.writeType = type
            c.value = bytes
            return g.writeCharacteristic(c)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = on(g) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                written = true
                finishIfAnswered()
            } else {
                finishCommand(null)
            }
        }

        private fun answered(data: ByteArray) {
            if (waiting?.command?.accepts(data) != true) return
            response = data
            finishIfAnswered()
        }

        /** A resposta pode chegar antes do aviso de que a escrita terminou; o próximo comando espera os dois. */
        private fun finishIfAnswered() {
            if (written) response?.let(::finishCommand)
        }

        private fun finishCommand(data: ByteArray?) {
            val request = waiting ?: return
            main.removeCallbacks(noAnswer)
            waiting = null
            request.onAnswer(data)
            sendNext()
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
            val split = splitter.feed(bytes)
            split.responses.forEach(::answered)
            framer.feed(split.text, split.text.size).forEach(onLine)
            main.postDelayed(flush, FLUSH_MS)
        }
    }

    companion object {
        val SERVICE: UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        val DATA: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        val CLIENT_CONFIG: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val RFID_UART = "RFID_UART"
        private const val BATTERY_INTERVAL_MS = 5 * 60_000L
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
