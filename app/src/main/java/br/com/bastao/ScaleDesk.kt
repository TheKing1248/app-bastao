package br.com.bastao

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
    /** Cada canal tem o seu: o pedaço de um não pode completar o do outro. */
    private val parsers = HashMap<String, ScaleParser>()
    private val learner = ScaleLearner()
    private val settling = Settling(SystemClock::elapsedRealtime)
    private var rules: WeightRules? = null

    /** O formato que parece ser o da balança, à espera do sim da pessoa. */
    var proposal: WeightRules? = null
        private set
    val proof get() = learner.proof
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { context.getSharedPreferences("balanca", Context.MODE_PRIVATE) }
    private val file by lazy { File(context.noBackupFilesDir, "balanca.txt") }
    private var messages = 0

    private val connection by lazy { ScaleConnection(
            context, log, ::stateChanged, ::receive,
            onBattery = { battery = it; onChange() },
            onSignal = { signal = Signal.of(it, signal); onChange() }
        ) }

    /** Porcentagem da bateria; nulo se a balança não informa. */
    var battery: Int? = null
        private set
    /** Só medido com o cartão da balança aberto. */
    var signal: Signal? = null
        private set

    fun askSignal() = connection.askSignal()

    /** A última balança escolhida; vazio se a pessoa a desligou. */
    private var address: String
        get() = prefs.getString("address", "").orEmpty()
        set(value) = prefs.edit().putString("address", value).apply()

    /** A pessoa já viu um peso no celular igual ao do visor desta balança. Antes disso, todo peso é perguntado. */
    val trusted get() = address.isNotEmpty() && prefs.getString("conferida", "") == address
    val learned get() = rules != null

    fun trust() = prefs.edit().putString("conferida", address).apply()

    /** Já chegou um peso nesta conexão: dá para esperar por ele. */
    val works get() = state == ConnectionState.CONNECTED && platform.now != null

    /** Ela manda alguma coisa, mas não no formato que o app conhece. */
    val isUnknown get() = state == ConnectionState.CONNECTED && platform.now == null && messages >= UNKNOWN_AFTER

    fun isScale(deviceAddress: String) = address == deviceAddress

    @SuppressLint("MissingPermission") // a tela pede as permissões antes de procurar
    fun connect(found: FoundReader) {
        held = true
        address = found.device.address
        loadRules()
        log.start(found.name)
        connection.connect(found.device)
    }

    /** A pessoa ligou a balança pelo botão dela: fica ligada em todas as telas, até sair do app ou desligar. */
    var held = false
        private set
    /** Já houve uma balança escolhida: dá para ligar sem procurar. */
    val remembered get() = address.isNotEmpty()

    /** Liga a de antes. Devolve false se não dá: não houve, ou falta o Bluetooth ou a permissão dele. */
    fun reconnect(): Boolean {
        arrive()
        held = state != ConnectionState.DISCONNECTED
        return held
    }

    fun disconnect() {
        held = false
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
        loadRules()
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
            battery = null
            signal = null
            // O que ela mostrava pode ter mudado enquanto esteve fora.
            platform.reset()
            parsers.clear()
            settling.reset()
            learner.reset()
            proposal = null
            messages = 0
            main.removeCallbacks(tick)
        } else if (rules != null) main.postDelayed(tick, TICK_MS)
        onChange()
    }

    /** O que chegou da balança. */
    fun receive(source: String, bytes: ByteArray) {
        messages++
        val known = rules
        if (known == null) {
            learner.received(source, bytes)
            for (weight in parsers.getOrPut(source, ::ScaleParser).feed(bytes)) show(weight)
        } else if (known.reads(source)) {
            val kg = known.read(source, bytes)
            // Uma mensagem que as regras não explicam apaga o peso da tela: o de antes já não vale.
            if (kg != null) show(settling.receive(kg)) else { settling.reset(); platform.lose(); onChange() }
        }
        if (messages == UNKNOWN_AFTER) onChange()
    }

    private fun show(weight: Weight) {
        platform.receive(weight)
        onChange()
    }

    private val tick: Runnable = object : Runnable {
        override fun run() {
            settling.again()?.let(::show)
            main.postDelayed(this, TICK_MS)
        }
    }

    private fun loadRules() {
        rules = prefs.getString("regra $address", null)?.let(WeightRules::parse)
    }

    /** A pessoa conferiu que os pesos batem: daqui em diante o peso entra sozinho. */
    fun accept() {
        val found = proposal ?: return
        proposal = null
        prefs.edit().putString("regra $address", found.stored).apply()
        log.event("formato aceito: ${found.stored}")
        trust()
        rules = found
        settling.reset()
        main.postDelayed(tick, TICK_MS)
        onChange()
    }

    fun refuse() {
        proposal = null
        learner.reset()
        onChange()
    }

    /** O peso veio errado: volta a ser digitado, e o app aprende de novo. */
    fun forget() {
        prefs.edit().remove("regra $address").remove("conferida").apply()
        rules = null
        main.removeCallbacks(tick)
        settling.reset()
        platform.reset()
        learner.reset()
        log.event("formato esquecido")
        onChange()
    }

    /** Um peso digitado com a balança ligada: não deixa o que está nela ir para o próximo animal, e ajuda a achar o formato. */
    fun typed(kg: String) {
        platform.occupy()
        if (state != ConnectionState.CONNECTED) return
        log.typed(kg)
        if (rules != null || platform.now != null) return
        proposal = kg.replace(',', '.').toDoubleOrNull()?.let(learner::typed) ?: return
        log.event("formato proposto: ${proposal?.stored}")
        onChange()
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
        const val TICK_MS = 800L
    }
}
