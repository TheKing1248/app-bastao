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
import android.os.SystemClock
import java.util.UUID

/**
 * Conexão Bluetooth LE com a balança, separada da do bastão: os dois ficam ligados ao mesmo tempo. Só escuta: assina o que
 * a balança avisa e lê o que ela deixa ler, e nunca escreve um comando nela. Tudo o que vem vai para o [log].
 * Se cair, tenta de novo até [disconnect]. Tudo roda na thread principal.
 */
@SuppressLint("MissingPermission") // a tela pede as permissões antes de conectar
class ScaleConnection(
    private val context: Context,
    private val log: ScaleLog,
    private val onState: (ConnectionState) -> Unit,
    private val onBytes: (source: String, bytes: ByteArray) -> Unit,
    /** A bateria em %, só das balanças que a informam do jeito padrão do Bluetooth. */
    private val onBattery: (Int) -> Unit,
    private val onSignal: (Int) -> Unit,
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
        onState(ConnectionState.DISCONNECTED)
    }

    /** Mede o sinal e, se ela informa, lê a bateria de novo. Nada é escrito na balança. */
    fun askSignal() = link?.askSignal() ?: Unit

    private inner class Link(private val device: BluetoothDevice) : BluetoothGattCallback() {
        private var cancelled = false
        private var gatt: BluetoothGatt? = null
        /** O que falta fazer ao conectar: o Android só aceita uma operação por vez. Devolve false se não começou nada. */
        private val steps = ArrayDeque<(BluetoothGatt) -> Boolean>()

        private var ready = false
        private var battery: BluetoothGattCharacteristic? = null
        private var batteryAt = 0L
        /** O último nível lido: ele chega antes de a conexão ficar pronta. */
        private var level: Int? = null

        private val open = Runnable { open() }
        private val timeout = Runnable { retry() }

        fun open() {
            onState(ConnectionState.CONNECTING)
            steps.clear()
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
            gatt?.disconnect()
            gatt?.close()
            gatt = null
            ready = false
            battery = null
            level = null
        }

        private fun retry(after: Long = RETRY_MS) {
            closeGatt()
            onState(ConnectionState.CONNECTING)
            main.removeCallbacks(open)
            main.postDelayed(open, after)
        }

        /** Os eventos chegam em threads do sistema; ignora os de conexões já encerradas. */
        private fun on(source: BluetoothGatt, action: () -> Unit) {
            main.post { if (!cancelled && source === gatt) action() }
        }

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) = on(g) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                if (!g.discoverServices()) retry()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                log.event("conexão caiu ($status)")
                retry()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = on(g) {
            if (status != BluetoothGatt.GATT_SUCCESS) return@on retry()
            val all = g.services.flatMap { s ->
                log.service("serviço ${short(s.uuid)}")
                s.characteristics.onEach { c -> log.service("  ${short(c.uuid)} ${properties(c)}") }
            }
            battery = all.firstOrNull { short(it.uuid) == BATTERY && it.has(BluetoothGattCharacteristic.PROPERTY_READ) }
            // Primeiro o que avisa: é de lá que vem o peso.
            all.filter { it.has(NOTIFY) || it.has(INDICATE) }.forEach { c -> steps += { subscribe(it, c) } }
            all.filter { it.has(BluetoothGattCharacteristic.PROPERTY_READ) }.forEach { c -> steps += { it.readCharacteristic(c) } }
            next(g)
        }

        private fun next(g: BluetoothGatt) {
            while (true) {
                val step = steps.removeFirstOrNull() ?: break
                if (step(g)) return
            }
            if (ready) return // era só a bateria, lida de novo
            main.removeCallbacks(timeout)
            ready = true
            batteryAt = SystemClock.elapsedRealtime()
            onState(ConnectionState.CONNECTED)
            level?.let(onBattery)
        }

        /** Uma balança ligada não está em 0%: a S3 manda 0 quando não informa. */
        private fun batteryRead(value: ByteArray) {
            level = value.firstOrNull()?.toInt()?.takeIf { it in 1..100 } ?: return
            if (ready) level?.let(onBattery)
        }

        @Suppress("DEPRECATION") // no Android 13 ou mais novo a resposta vem na chamada nova
        fun askSignal() {
            val g = gatt ?: return
            if (!ready) return
            g.readRemoteRssi()
            val now = SystemClock.elapsedRealtime()
            if (now - batteryAt < BATTERY_INTERVAL_MS) return
            batteryAt = now
            battery?.let(g::readCharacteristic)
        }

        override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) = on(g) {
            if (ready && status == BluetoothGatt.GATT_SUCCESS) onSignal(rssi)
        }

        @Suppress("DEPRECATION")
        private fun subscribe(g: BluetoothGatt, c: BluetoothGattCharacteristic): Boolean {
            if (!g.setCharacteristicNotification(c, true)) return false
            val config = c.getDescriptor(BleConnection.CLIENT_CONFIG) ?: return false
            val value = if (c.has(NOTIFY)) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) return g.writeDescriptor(config, value) == BluetoothStatusCodes.SUCCESS
            config.value = value
            return g.writeDescriptor(config)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = on(g) {
            log.event("${short(d.characteristic.uuid)} " + if (status == BluetoothGatt.GATT_SUCCESS) "escutando" else "não deixou escutar ($status)")
            // A balança pediu pareamento: o Android mostra a pergunta, e a conexão recomeça depois da resposta.
            if (status in PAIRING) retry(PAIRING_MS) else next(g)
        }

        // Android 13 ou mais novo
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) = read(g, c, value, status)

        // Android 12 ou mais antigo
        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
            read(g, c, c.value?.copyOf() ?: ByteArray(0), status)

        /** O que foi lido só vai para o registro: pode ser um peso antigo. */
        private fun read(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) = on(g) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                log.received("lido ${short(c.uuid)}", value)
                if (short(c.uuid) == BATTERY) batteryRead(value)
            }
            next(g)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = received(g, c, value)

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            c.value?.let { received(g, c, it.copyOf()) }
        }

        private fun received(g: BluetoothGatt, c: BluetoothGattCharacteristic, bytes: ByteArray) = on(g) {
            log.received(short(c.uuid), bytes)
            // A bateria não é peso: não pode entrar na conta de quem procura o formato.
            if (short(c.uuid) == BATTERY) batteryRead(bytes) else onBytes(short(c.uuid), bytes)
        }
    }

    private companion object {
        const val NOTIFY = BluetoothGattCharacteristic.PROPERTY_NOTIFY
        const val INDICATE = BluetoothGattCharacteristic.PROPERTY_INDICATE
        /** O nível de bateria, no número padrão do Bluetooth. */
        const val BATTERY = "2a19"
        const val BATTERY_INTERVAL_MS = 60_000L
        const val RETRY_MS = 2000L
        const val PAIRING_MS = 15_000L
        const val SETUP_TIMEOUT_MS = 35_000L
        /** Autenticação ou criptografia insuficiente, e falha de autenticação. */
        val PAIRING = setOf(5, 15, 137)
        const val BASE = "-0000-1000-8000-00805f9b34fb"

        fun BluetoothGattCharacteristic.has(property: Int) = properties and property != 0

        /** "2a19" para os números padrão do Bluetooth, e o número inteiro para os da fábrica. */
        fun short(uuid: UUID) = uuid.toString().let { if (it.startsWith("0000") && it.endsWith(BASE)) it.substring(4, 8) else it }

        fun properties(c: BluetoothGattCharacteristic) = listOf(
            BluetoothGattCharacteristic.PROPERTY_READ to "lê", BluetoothGattCharacteristic.PROPERTY_WRITE to "escreve",
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE to "escreve sem resposta", NOTIFY to "avisa", INDICATE to "indica"
        ).filter { c.has(it.first) }.joinToString(", ") { it.second }
    }
}
