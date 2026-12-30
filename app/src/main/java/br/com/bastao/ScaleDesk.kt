package br.com.bastao

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.IOException

/**
 * A balança: a conexão, quem está em cima dela e o registro do que ela mandou. Só fica ligada enquanto uma tela que pesa
 * está aberta, porque ela atende um aparelho por vez e o computador pode estar esperando.
 */
class ScaleDesk(private val context: Context, private val onChange: () -> Unit) {
    val platform = Platform()
    var state = ConnectionState.DISCONNECTED
        private set
    private val log = ScaleLog()
    private val parser = ScaleParser()
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { context.getSharedPreferences("balanca", Context.MODE_PRIVATE) }
    private val file by lazy { File(context.noBackupFilesDir, "balanca.txt") }
    private var messages = 0

    private val connection by lazy { ScaleConnection(context, log, ::stateChanged, ::receive) }

    /** A última balança escolhida; vazio se a pessoa a desligou. */
    private var address: String
        get() = prefs.getString("address", "").orEmpty()
        set(value) = prefs.edit().putString("address", value).apply()

    /** Já chegou um peso nesta conexão: dá para esperar por ele. */
    val works get() = state == ConnectionState.CONNECTED && platform.now != null

    /** Ela manda alguma coisa, mas não no formato que o app conhece. */
    val isUnknown get() = state == ConnectionState.CONNECTED && platform.now == null && messages >= UNKNOWN_AFTER

    fun isScale(deviceAddress: String) = address == deviceAddress

    @SuppressLint("MissingPermission") // a tela pede as permissões antes de procurar
    fun connect(found: FoundReader) {
        address = found.device.address
        log.start(found.name)
        connection.connect(found.device)
    }

    fun disconnect() {
        address = ""
        close()
    }

    private val leave = Runnable(::close)

    private fun close() {
        if (state != ConnectionState.DISCONNECTED) connection.disconnect()
        save()
    }

    /** Uma tela que pesa abriu: volta a ligar a balança de antes. */
    @SuppressLint("MissingPermission")
    fun arrive() {
        main.removeCallbacks(leave)
        if (address.isEmpty() || state != ConnectionState.DISCONNECTED || !allowed()) return
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return
        if (!adapter.isEnabled) return
        log.start("a de antes")
        connection.connect(adapter.getRemoteDevice(address))
    }

    private fun allowed() = Build.VERSION.SDK_INT < 31 ||
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** A tela fechou. Espera um pouco: pode ser só o celular girando ou a troca de aba. */
    fun depart() {
        if (state == ConnectionState.DISCONNECTED) return
        main.removeCallbacks(leave)
        main.postDelayed(leave, LEAVE_MS)
    }

    private fun stateChanged(new: ConnectionState) {
        state = new
        if (new != ConnectionState.CONNECTED) {
            // O que ela mostrava pode ter mudado enquanto esteve fora.
            platform.reset()
            parser.reset()
            messages = 0
        }
        onChange()
    }

    /** O que chegou da balança. */
    fun receive(bytes: ByteArray) {
        messages++
        for (weight in parser.feed(bytes)) {
            platform.receive(weight)
            onChange()
        }
        if (messages == UNKNOWN_AFTER) onChange()
    }

    /** Um peso digitado com a balança ligada: não deixa o que está nela ir para o próximo animal, e ajuda a achar o formato. */
    fun typed(kg: String) {
        platform.occupy()
        if (state == ConnectionState.CONNECTED) log.typed(kg)
    }

    /** O registro desta conexão ou, sem nenhuma, o da última. */
    fun record(): String = if (!log.isEmpty) log.toString() else try { file.readText() } catch (_: IOException) { "" }

    private fun save() {
        if (log.isEmpty) return
        try { file.writeText(log.toString()) } catch (_: IOException) { /* o registro continua na memória */ }
    }

    private companion object {
        const val LEAVE_MS = 10_000L
        const val UNKNOWN_AFTER = 3
    }
}
