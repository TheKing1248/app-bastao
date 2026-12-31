package br.com.bastao

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import java.io.File
import java.io.IOException
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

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
    NO_COUNTING(Tone.ERROR, R.string.scan_no_counting),

    // Manejo; a frase é o nome do manejo, ou o peso e o resultado
    HANDLED(Tone.OK, R.string.mode_handling, true),
    NOT_IN_D0(Tone.REPEATED, R.string.mode_handling),
    ALREADY_HANDLED(Tone.REPEATED, R.string.mode_handling),
    /** Gravado, com algo a saber: um manejo que não pôde ser feito, o brinco trocado. */
    NOTICED(Tone.REPEATED, R.string.mode_handling, true),
    NOT_HANDLED(Tone.ERROR, R.string.scan_not_handled),
    NO_HANDLING(Tone.ERROR, R.string.scan_no_handling),
    /** Nada foi gravado ainda: falta o peso, o resultado. A frase é a pergunta. */
    ASK_VALUE(Tone.COUNTING, R.string.mode_handling, true),
    /** O animal está na tela à espera da leitura do brinco novo. */
    ASK_TAG(Tone.COUNTING, R.string.ask_tag, true),
    TAG_SWAPPED(Tone.OK, R.string.tag_swapped, true),
    TAG_NOT_SWAPPED(Tone.ERROR, R.string.tag_not_swapped),
    SWAP_UNDONE(Tone.COUNTING, R.string.swap_undone, true),
    TAKEN_OUT(Tone.COUNTING, R.string.taken_out, true),

    // Venda
    /** O animal já entrou; falta a balança firmar ou alguém digitar. */
    SALE_NEEDS_WEIGHT(Tone.NEW, R.string.sale_needs_weight, true),
    SALE_WEIGHED(Tone.OK, R.string.sale_weighed, true),
    SALE_REPEATED(Tone.REPEATED, R.string.sale_repeated),
    NO_SALE(Tone.ERROR, R.string.no_sale),
    SALE_OUT(Tone.COUNTING, R.string.sale_out, true),

    // Só pesar
    ONLY_WEIGHED(Tone.OK, R.string.only_weighed, true),
    TAG_NOT_NEEDED(Tone.REPEATED, R.string.tag_not_needed),

    /** Com a confirmação ligada: nada foi gravado ainda. */
    ASK_CONFIRM(Tone.NEW, R.string.ask_confirm, true),

    // Animais: só consulta
    ANIMAL_SHOWN(Tone.OK, R.string.scan_animal, true);

    companion object {
        fun of(result: StockResult) = valueOf(result.name)
    }
}

/**
 * [label] é o que aparece grande no painel; nulo quando a leitura não serviu. [key] é a chave do brinco.
 * [phrase], se houver, aparece no lugar da frase do resultado. [animalId] é o animal que está na tela.
 */
data class Scan(
    val result: ScanResult, val label: Label? = null, val detail: String = "", val key: String? = null, val phrase: String = "",
    val animalId: Long? = null
)

/**
 * O animal que está na tela à espera do peso ou do resultado de [asks], um de cada vez. [animal] é nulo se o chip
 * não é de nenhum e nada foi gravado ainda. [notices] é o que ainda há a dizer dele.
 */
class Waiting(
    val animal: Animal?, val chip: String, val rawLine: String, val asks: List<Handling>, val notices: List<String> = emptyList(),
    val results: Set<HandlingResult> = emptySet(),
    /** O peso que a pessoa já confirmou junto com o animal. */
    val weight: String? = null
) {
    val type get() = asks.first().type
}

/** O que a pessoa precisa confirmar antes de ser gravado. [weight], se houver, veio da balança. */
class Confirming(val label: Label, val lines: String, val weight: String?, val onYes: () -> Unit)

/** O animal que espera a leitura do brinco novo. */
class Swapping(val animal: Animal, val reason: String)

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

        /** A balança conectou, caiu ou mandou outro peso. */
        fun onScale() = Unit
    }

    private lateinit var database: Database
    lateinit var stock: StockStore
        private set
    lateinit var herd: HerdStore
        private set
    lateinit var handlings: HandlingStore
        private set
    lateinit var points: PointStore
        private set
    lateinit var sales: SaleStore
        private set
    lateinit var weighings: WeighingStore
        private set

    val scale by lazy { ScaleDesk(this, ::scaleChanged) }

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

    /** Só medido com o cartão do bastão aberto, e só em Bluetooth LE. */
    var signal: Signal? = null
        private set
    /** Quando chegou a última leitura, desde que o app abriu. */
    var lastReadAt: Long? = null
        private set

    val measuresSignal get() = reader?.ble == true
    fun askSignal() { if (measuresSignal) ble.askSignal() }

    private val main = Handler(Looper.getMainLooper())
    private val searchLimit = SearchLimit()
    private var visibleScreens = 0

    /** O bastão escolhido pela pessoa; nulo se ela desconectou. */
    private var reader: FoundReader? = null

    /** A procura parou por passar tempo demais fora da tela; recomeça quando a pessoa volta. */
    private var searchPaused = false
    private var clockFailureShown = false
    private var clockAsked = false

    var lastScan: Scan? = null
        private set

    var notice: Notice? = null
        private set

    var waiting: Waiting? = null
        private set

    var swapping: Swapping? = null
        private set

    var confirming: Confirming? = null
        private set

    /** O animal da venda que vai receber o próximo peso firme. */
    var saleWaiting: Long? = null
        private set

    /** A troca de brinco que está na tela, feita fora de um manejo: ainda pode ser desfeita. */
    var swapped: Handling? = null
        private set

    /** Últimas linhas exatamente como o bastão mandou, para diagnosticar formatos novos. */
    val rawLines = ArrayDeque<String>()

    /** O fundo do mapa. Fica fora do backup do Android: os mapas passariam do limite dele, e o banco ficaria de fora. */
    val maps by lazy { MapTiles(File(noBackupFilesDir, "mapa"), File(cacheDir, "mapa")).also(MapTiles::trim) }

    val updates by lazy { Updates(File(cacheDir, "atualizacao")) }

    /** A versão publicada no GitHub, se é mais nova que a instalada. Fica guardada: o aviso aparece também sem internet. */
    var newRelease: Release? = null
        private set
    var updateCheckedAt: Long
        get() = prefs.getLong("update_checked", 0)
        private set(value) = prefs.edit().putLong("update_checked", value).apply()

    private fun readRelease() {
        val seen = prefs.getString("release", null) ?: return
        newRelease = try { Release.parse(seen).takeIf(::isNewer) } catch (_: IOException) { null }
        if (newRelease == null) {
            prefs.edit().remove("release").apply()
            background({ updates.clear() }) {}
        }
    }

    private fun isNewer(release: Release): Boolean {
        @Suppress("DEPRECATION")
        return release.code > packageManager.getPackageInfo(packageName, 0).versionCode
    }

    /** Guarda a resposta do GitHub. */
    fun published(release: Release) {
        updateCheckedAt = System.currentTimeMillis()
        newRelease = release.takeIf(::isNewer)
        prefs.edit().putString("release", newRelease?.toJson()).apply()
    }

    private val worker by lazy { Executors.newSingleThreadExecutor { Thread(it, "atualizacao").apply { isDaemon = true } } }

    /** Faz [work] fora da linha de execução da tela e entrega o resultado nela. Só falhas de leitura viram resultado. */
    fun <T> background(work: () -> T, done: (Result<T>) -> Unit) = worker.execute {
        val result = try { Result.success(work()) } catch (e: IOException) { Result.failure(e) }
        Handler(Looper.getMainLooper()).post { done(result) }
    }

    private val prefs by lazy { getSharedPreferences("bastao", Context.MODE_PRIVATE) }

    private val serial = ReaderConnection(::stateChanged, ::receive)
    private val ble by lazy {
        BleConnection(
            this, ::stateChanged, ::receive,
            onUnsupported = { listener?.onUnsupportedReader() },
            onBattery = { battery = it; listener?.onConnectionChanged() },
            onSignal = { signal = Signal.of(it, signal); listener?.onConnectionChanged() },
            onClock = ::clockDone
        )
    }

    /** A última tarefa aberta entre Entrada, Saída, Conferência e Brincos. */
    var stockMode: Mode
        get() = Mode.entries.firstOrNull { it.name == prefs.getString("mode", "") } ?: Mode.ENTRY
        set(value) = prefs.edit().putString("mode", value.name).apply()

    /** Por onde o Estoque de brincos abre: a sessão em andamento ou, sem nenhuma, a última tarefa. */
    fun stockStart(): Mode = stock.openSessions().map { it.mode }.let { open -> stockMode.takeIf { it in open } ?: open.firstOrNull() ?: stockMode }

    /** O trabalho com o gado que ficou aberto, ou nulo. */
    fun openCattle(): Mode? = when {
        sales.open() != null -> Mode.SELLING
        weighings.open() != null -> Mode.ONLY_WEIGHING
        handlings.open() != null -> Mode.HANDLING
        herd.openCounting() != null -> Mode.COUNTING
        else -> null
    }

    /** A última tarefa aberta no Manejo com gado. */
    var cattleMode: Mode
        get() = Mode.entries.firstOrNull { it.name == prefs.getString("cattle_mode", "") } ?: Mode.COUNTING
        set(value) = prefs.edit().putString("cattle_mode", value.name).apply()

    /** Pergunta antes de gravar cada animal, no Manejo e na Venda. */
    var confirmEntries: Boolean
        get() = prefs.getBoolean("confirm_entries", false)
        set(value) = prefs.edit().putBoolean("confirm_entries", value).apply()

    /** Como foi o preço da última venda, para já vir escolhido. */
    var lastPrice: String
        get() = prefs.getString("last_price", "").orEmpty()
        set(value) = prefs.edit().putString("last_price", value).apply()

    /** Valem para os próximos brincos que entrarem. */
    var entryLot: String
        get() = prefs.getString("entry_lot", "").orEmpty()
        set(value) = prefs.edit().putString("entry_lot", value).apply()
    var entryPlace: String
        get() = prefs.getString("entry_place", "").orEmpty()
        set(value) = prefs.edit().putString("entry_place", value).apply()

    /** A fazenda do último manejo, para já vir escolhida. */
    var lastFarm: String
        get() = prefs.getString("last_farm", "").orEmpty()
        set(value) = prefs.edit().putString("last_farm", value).apply()

    /** A fazenda dos próximos pontos; vazia enquanto ninguém escolheu. */
    var pointFarm: String
        get() = prefs.getString("point_farm", "").orEmpty()
        set(value) = prefs.edit().putString("point_farm", value).apply()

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
        keepTimeZone()
        registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = keepTimeZone()
        }, IntentFilter(Intent.ACTION_TIMEZONE_CHANGED))
        database = Database(this)
        stock = StockStore(database)
        herd = HerdStore(database)
        handlings = HandlingStore(database, herd, stock, ListStore(database))
        points = PointStore(database)
        sales = SaleStore(database, herd)
        weighings = WeighingStore(database)
        registerActivityLifecycleCallbacks(screens)
        readRelease()
    }

    /**
     * As horas são trocadas com o computador em texto, e o que já chegou lá é reconhecido pela hora. Se o celular muda
     * de fuso (perto do Mato Grosso, em viagem), o mesmo trabalho viraria outro e entraria duas vezes. Por isso o
     * aplicativo usa sempre o fuso em que foi aberto pela primeira vez.
     */
    private fun keepTimeZone() {
        val saved = prefs.getString("fuso", null) ?: TimeZone.getDefault().id.also { prefs.edit().putString("fuso", it).apply() }
        TimeZone.setDefault(TimeZone.getTimeZone(saved))
    }

    /** O estoque e o rebanho que vieram do computador. */
    fun receive(file: ComputerFile) = database.transaction {
        stock.replaceStock(file)
        herd.replaceHerd(file)
        handlings.replace(file)
        points.replace(it, file)
        sales.replace(file)
        weighings.replace(file)
    }

    fun connect(reader: FoundReader) {
        disconnect()
        this.reader = reader
        readerName = reader.name
        clockFailureShown = false
        open(reader)
    }

    private fun open(reader: FoundReader) =
        if (reader.ble) ble.connect(reader.device, reader.name) else serial.connect(reader.device)

    fun disconnect() {
        reader = null
        searchPaused = false
        closeConnections()
    }

    private fun closeConnections() {
        disconnecting = connectionState == ConnectionState.CONNECTED
        ble.disconnect()
        serial.disconnect() // também avisa a tela
    }

    /** Todas as telas contam, também as que não falam com o bastão, como a do perfil. */
    private val screens = object : ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            visibleScreens++
            checkSearch()
            if (searchPaused) {
                searchPaused = false
                reader?.let(::open)
            }
        }

        override fun onActivityStopped(activity: Activity) {
            visibleScreens--
            checkSearch()
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /** Cada tentativa passa por aqui, então o prazo não precisa de um alarme próprio. */
    private fun checkSearch() {
        if (!searchLimit.reached(visibleScreens > 0, connectionState, SystemClock.elapsedRealtime())) return
        searchPaused = true
        closeConnections()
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
        // Caiu sem ninguém pedir: vibra como erro, porque a tela continua pedindo o bastão.
        if (connectionState == ConnectionState.CONNECTED && state != ConnectionState.CONNECTED && !disconnecting) {
            readerDropped = true
            feedback(false)
        }
        if (state == ConnectionState.CONNECTED) readerDropped = false
        if (state == ConnectionState.DISCONNECTED) disconnecting = false
        connectionState = state
        if (state != ConnectionState.CONNECTED) {
            battery = null
            signal = null
            if (clockAsked) clockDone(null)
        }
        listener?.onConnectionChanged()
        main.post(::checkSearch) // depois que a conexão terminar o que está fazendo
    }

    /** Uma linha que chegou do bastão. */
    fun receive(line: String) {
        rawLines.addFirst(line)
        while (rawLines.size > 100) rawLines.removeLast()
        if (line == "ERROR") return // o bastão manda isto depois de algumas leituras; não é um chip
        lastReadAt = System.currentTimeMillis()

        val tag = TagParser.parse(line)
        when {
            // Uma leitura que não valeu não muda o que se espera: a troca de brinco e a pergunta do peso continuam.
            VerificationCode.check(line) == Verification.INVALID -> publish(Scan(ScanResult.CORRUPTED), waiting, swapping, confirming = confirming)
            tag == null -> publish(Scan(ScanResult.UNRECOGNIZED), waiting, swapping, confirming = confirming)
            else -> record(tag.number, TagParser.chipType(line), line)
        }
    }

    /** Um brinco digitado: 15 dígitos ou V-COR-NÚMERO. */
    fun type(key: String) = record(key, "", "")

    private fun record(key: String, chipType: String, rawLine: String) {
        swapping?.let { return swap(it, key, rawLine) }
        // Na tela inicial, a leitura só mostra o que é o brinco, na tela que cuida dele.
        if (mode == Mode.HOME) mode = if (herd.animalByTag(key) != null) Mode.ANIMALS else Mode.TAGS
        when (mode) {
            Mode.COUNTING -> count(key, rawLine)
            Mode.TAGS, Mode.HOME -> look(key, rawLine)
            Mode.HANDLING -> handle(key, rawLine)
            Mode.SELLING -> sell(key, rawLine)
            Mode.ONLY_WEIGHING -> publish(Scan(ScanResult.TAG_NOT_NEEDED, Label.ofTag(key), getString(R.string.tag_not_needed_detail)), confirming = confirming)
            Mode.ANIMALS -> lookAnimal(key, rawLine)
            Mode.POINTS -> publish(Scan(ScanResult.UNRECOGNIZED)) // a tela dos pontos só avisa que não gravou
            Mode.ENTRY, Mode.EXIT, Mode.CHECK -> recordInSession(key, chipType, rawLine)
        }
    }

    private fun lookAnimal(key: String, rawLine: String) {
        val animal = herd.animalByTag(key) ?: return publish(Scan(ScanResult.NO_ANIMAL, Label.ofTag(key), withTemperature(rawLine)))
        look(animal, rawLine)
    }

    /** Mostra um animal na tela, sem gravar nada. */
    fun look(animal: Animal, rawLine: String = "") {
        val inHerd = animal.status == Animal.IN_HERD
        val detail = if (inHerd) herd.whoIs(animal) else "consta como ${animal.status}"
        publish(Scan(if (inHerd) ScanResult.ANIMAL_SHOWN else ScanResult.NOT_IN_HERD, animal.label, withTemperature(rawLine, detail), animalId = animal.id))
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
        publish(Scan(ScanResult.REGISTERED, animal.label, withTemperature(rawLine), animalId = animal.id))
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
        val left = if (counting.registers) 0 else herd.summary(counting).missing
        val detail = listOf(
            item?.detail.orEmpty().ifEmpty { herd.whoIs(animal) },
            if (left == 0) "" else resources.getQuantityString(R.plurals.still_missing, left, left)
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        publish(Scan(result, animal.label, withTemperature(rawLine, detail), animalId = animal.id))
    }

    // --- manejo

    private fun handle(key: String, rawLine: String) {
        val animal = herd.animalByTag(key)
        if (animal != null) return handle(animal, rawLine)
        if (key.startsWith("V-")) return handleNew(visual = key)
        pass(null, key, rawLine)
    }

    /** Um animal do rebanho, lido pelo bastão ou escolhido na mão. */
    fun handle(animal: Animal, rawLine: String = "") = pass(animal, animal.chip, rawLine)

    /** Um animal sem chip que ainda não tem perfil: cria e passa. */
    fun handleNew(visual: String = "", brand: String = "") {
        val job = handlings.openJob()
        val first = job.firstOrNull() ?: return publish(Scan(ScanResult.NO_HANDLING))
        val female = handlings.current(job).any { it.type.onlyFemales }
        pass(herd.register(first, visual = visual, brand = brand, female = female), "", "", listOf(getString(R.string.profile_made)))
    }

    private fun pass(
        animal: Animal?, chip: String, rawLine: String, notices: List<String> = emptyList(), confirmed: Boolean = false, weight: String? = null
    ) {
        val label = animal?.label ?: Label.ofTag(chip)
        if (handlings.open() == null) {
            // Sem manejo aberto a leitura não grava nada: mostra quem é o animal, para a tela abrir a ficha dele.
            if (animal != null) return look(animal, rawLine)
            return publish(Scan(ScanResult.NO_HANDLING, label))
        }
        // O bastão releu o animal que está na tela: a pergunta continua a mesma, com o que já foi digitado.
        waiting?.let { if (if (animal != null) it.animal?.id == animal.id else it.animal == null && it.chip == chip) return ask(it) }
        val skipped = waiting != null
        if (!confirmed && mustConfirm(animal)) return confirmPass(animal, chip, rawLine, if (skipped) notices + getString(R.string.skipped_one) else notices)
        val passed = try {
            handlings.pass(animal, chip, rawLine, System.currentTimeMillis())
        } catch (e: HandlingRefused) {
            dropUnused()
            return publish(Scan(ScanResult.NOT_HANDLED, label, e.message.orEmpty()))
        }
        val skippedDays = passed.animal?.takeIf { !passed.repeated }?.let { a ->
            handlings.current(handlings.openJob()).filter { it.iatf != null && it.day > 0 }
                .flatMap { h -> HandlingRules.skippedDays(handlings.stages(checkNotNull(h.iatf)), h.day, a.id) }.map { getString(R.string.without_day, it) }
        }.orEmpty()
        val all = (if (skipped) listOf(getString(R.string.skipped_one)) else emptyList()) + notices + skippedDays +
            passed.refused.map { (h, why) -> getString(R.string.without, h.title, why.replaceFirstChar(Char::lowercase)) }
        if (passed.asks.isNotEmpty()) return ask(Waiting(passed.animal, chip, rawLine, passed.asks, all, passed.results, weight))
        val results = if (passed.repeated) setOf(HandlingResult.ALREADY_DONE) else passed.results
        showDone(checkNotNull(passed.animal), results, all, rawLine)
    }

    /** Só o que entraria sem ninguém tocar em nada: o peso da balança e as respostas digitadas têm a pergunta delas. */
    private fun mustConfirm(animal: Animal?): Boolean {
        if (!confirmEntries) return false
        val job = handlings.openJob()
        val direct = handlings.current(job).filterNot { it.type.hasValue }.map { it.id }
        val done = animal?.let { a -> handlings.itemsOf(job, a.id).keys.map { it.id } }.orEmpty()
        return !done.containsAll(direct)
    }

    private fun confirmPass(animal: Animal?, chip: String, rawLine: String, notices: List<String>) {
        val list = handlings.current(handlings.openJob())
        val weight = if (list.any { it.type == HandlingType.WEIGHING }) takeWeight(HandlingRules::checkedWeight) else null
        val lines = list.map { if (it.type == HandlingType.WEIGHING && weight != null) "$weight kg" else it.title }
        askConfirm(animal, chip, lines, weight) { pass(animal, chip, rawLine, notices, confirmed = true, weight = weight) }
    }

    private fun askConfirm(animal: Animal?, key: String, lines: List<String>, weight: String?, waiting: Waiting? = null, onYes: () -> Unit) {
        val label = animal?.label ?: Label.ofTag(key)
        val scan = Scan(ScanResult.ASK_CONFIRM, label, lines.joinToString(" · "), animalId = animal?.id)
        publish(scan, waiting, confirming = Confirming(label, lines.joinToString("\n"), weight, onYes))
    }

    fun confirmYes() {
        val asked = confirming ?: return
        confirming = null
        if (asked.weight != null) scale.trust()
        asked.onYes()
    }

    /** Nada é gravado. O animal que já estava à espera do peso continua, e o peso recusado não volta sozinho. */
    fun confirmNo() {
        if (confirming == null) return
        val asked = waiting
        val sold = saleWaiting?.let(sales::item)
        dropUnused()
        when {
            asked != null -> publishAsk(asked)
            sold != null -> publishSaleWaiting(sold)
            mode == Mode.ONLY_WEIGHING -> clearLastScan() // o mesmo animal ainda está em cima: não pergunta de novo
            else -> {
                scale.platform.release()
                clearLastScan()
            }
        }
    }

    // --- balança

    /** O primeiro peso de uma balança nova é sempre perguntado: ela pode estar em libras, ou mandar outra coisa. */
    private val mustCheckWeight get() = confirmEntries || !scale.trusted

    private fun weightLines(weight: String) = listOf("$weight kg") + if (scale.trusted) emptyList() else listOf(getString(R.string.scale_check))

    /** O peso firme, se ele serve; a partir daqui ele não vale para outro animal. */
    private fun takeWeight(check: (String) -> String): String? {
        val kg = scale.platform.firm ?: return null
        val weight = try { check(SaleWeight.write(kg)) } catch (_: HandlingRefused) { return null }
        scale.platform.occupy()
        return weight
    }

    /** A pesagem do manejo recebe o peso da balança. Devolve false se ela ainda não tem um. */
    private fun weigh(asked: Waiting): Boolean {
        if (asked.type != HandlingType.WEIGHING) return false
        asked.weight?.let { save(asked, it); return true }
        val weight = takeWeight(HandlingRules::checkedWeight) ?: return false
        if (mustCheckWeight) askConfirm(asked.animal, asked.chip, weightLines(weight), weight, asked) { save(asked, weight) }
        else save(asked, weight)
        return true
    }

    private fun scaleChanged() {
        if (scale.platform.firm != null && confirming == null && swapping == null) when (mode) {
            Mode.HANDLING -> waiting?.let(::weigh)
            Mode.SELLING -> saleWaiting?.let(sales::item)?.let(::weighSale)
            Mode.ONLY_WEIGHING -> weighOnly()
            else -> Unit
        }
        listener?.onScale()
    }

    /** Pede outro peso para o animal do manejo que está na tela, mesmo que a balança não tenha esvaziado. */
    fun weighAgain() {
        scale.platform.release()
        listener?.onScale()
    }

    // --- só pesar

    /** Cada peso firme é mais um animal: aqui ninguém lê brinco. */
    private fun weighOnly() {
        val open = weighings.open() ?: return
        val weight = takeWeight(SaleWeight::parse) ?: return
        if (!mustCheckWeight) return addOnlyWeight(open, weight, true)
        val label = Label(getString(R.string.animal), (weighings.items(open.id).size + 1).toString())
        val lines = weightLines(weight)
        publish(Scan(ScanResult.ASK_CONFIRM, label, lines.joinToString(" · ")), confirming = Confirming(label, lines.joinToString("\n"), weight) { addOnlyWeight(open, weight, true) })
    }

    /** O peso digitado. Lança [HandlingRefused] se não serve. */
    fun typeOnlyWeight(text: String) {
        val open = weighings.open() ?: return
        val kg = SaleWeight.parse(text)
        scale.typed(kg)
        addOnlyWeight(open, kg, false)
    }

    private fun addOnlyWeight(open: Weighing, kg: String, fromScale: Boolean) {
        val item = weighings.add(open, kg, fromScale, System.currentTimeMillis())
        val average = checkNotNull(WeighingSummary(weighings.items(open.id)).average)
        val detail = "${getString(R.string.animal_n, item.number)} · ${getString(R.string.mean_kg, SaleWeight.show(average))}"
        publish(Scan(ScanResult.ONLY_WEIGHED, Label("kg", kg), detail))
    }

    // --- venda

    private fun sell(key: String, rawLine: String) = sell(herd.animalByTag(key), key, rawLine)

    /** Um animal do rebanho escolhido na mão. */
    fun sell(animal: Animal) = sell(animal, animal.chip, "")

    /** Um animal que ainda não tem perfil, só com a marca de fogo. */
    fun sellNew(brand: String) = sell(null, "", "", brand)

    private fun sell(animal: Animal?, key: String, rawLine: String, brand: String = "", confirmed: Boolean = false, weight: String? = null) {
        val label = animal?.label ?: if (brand.isEmpty()) Label.ofTag(key) else Label.of("", brand, "")
        val sale = sales.open() ?: return publish(Scan(ScanResult.NO_SALE, label, getString(R.string.no_sale_detail)))
        if (animal != null && animal.status != Animal.IN_HERD) {
            return publish(Scan(ScanResult.NOT_IN_HERD, animal.label, getString(R.string.sale_not_in, animal.status)))
        }
        val known = animal?.let { a -> sales.items(sale.id).firstOrNull { it.animalId == a.id } }
        if (known != null && known.kg.isNotEmpty()) {
            return publish(Scan(ScanResult.SALE_REPEATED, label, getString(R.string.sale_repeated_detail, known.kg), animalId = known.animalId))
        }
        if (confirmEntries && !confirmed && known == null) {
            val firm = takeWeight(SaleWeight::parse)
            val value = sale.price?.valueOf(firm?.let(SaleWeight::read))?.let(SalePrice::money)
            val lines = listOfNotNull(animal?.let(herd::whoIs)?.ifEmpty { null }, firm?.let { "$it kg" } ?: getString(R.string.sale_no_weight_yet), value)
            // Quem esperava o peso sai da vez: recusar este não pode mandar o próximo peso para o outro.
            saleWaiting = null
            return askConfirm(animal, key, lines, firm) { sell(animal, key, rawLine, brand, confirmed = true, weight = firm) }
        }
        val before = saleWaiting?.takeIf { it != known?.id }?.let(sales::item)
        lateinit var item: SaleItem
        database.transaction {
            val visual = key.startsWith("V-")
            val who = animal ?: herd.register(sale, if (visual) "" else key, if (visual) key else "", brand)
            item = sales.add(sale, who, rawLine, System.currentTimeMillis()).first
        }
        saleWaiting = item.id
        val notes = listOf(
            if (animal == null) getString(R.string.new_profile) else "",
            if (before != null && before.kg.isEmpty()) getString(R.string.sale_skipped) else ""
        ).filter { it.isNotEmpty() }
        if (weight != null) finishSaleWeight(item, weight, true, notes) else if (!weighSale(item, notes)) publishSaleWaiting(item, notes)
    }

    private fun publishSaleWaiting(item: SaleItem, notes: List<String> = emptyList()) {
        val wait = getString(if (scale.works) R.string.wait_scale else R.string.type_weight_now)
        publish(Scan(ScanResult.SALE_NEEDS_WEIGHT, item.label, (listOf(wait) + notes).joinToString(" · "), animalId = item.animalId))
    }

    /** O animal da venda que está à espera recebe o peso da balança. Devolve false se ela ainda não tem um. */
    private fun weighSale(item: SaleItem, notes: List<String> = emptyList()): Boolean {
        val weight = takeWeight(SaleWeight::parse) ?: return false
        if (mustCheckWeight) askConfirm(herd.animal(item.animalId), item.chip, weightLines(weight), weight) { finishSaleWeight(item, weight, true, notes) }
        else finishSaleWeight(item, weight, true, notes)
        return true
    }

    private fun finishSaleWeight(item: SaleItem, kg: String, fromScale: Boolean, notes: List<String> = emptyList()) {
        sales.weigh(item.id, kg, fromScale)
        if (saleWaiting == item.id) saleWaiting = null
        val value = sales.open()?.price?.valueOf(SaleWeight.read(kg))?.let(SalePrice::money)
        val who = herd.animal(item.animalId)?.let(herd::whoIs).orEmpty()
        val detail = (listOf(item.label.oneLine, value.orEmpty(), who) + notes).filter { it.isNotEmpty() }.joinToString(" · ")
        publish(Scan(ScanResult.SALE_WEIGHED, Label("kg", kg), detail, animalId = item.animalId))
    }

    /** O peso digitado. Lança [HandlingRefused] se não serve. */
    fun typeSaleWeight(item: SaleItem, text: String) {
        val kg = SaleWeight.parse(text)
        if (saleWaiting == item.id) scale.typed(kg)
        finishSaleWeight(item, kg, false)
    }

    /** O próximo peso firme vai para este animal, mesmo que a balança não tenha esvaziado. */
    fun weighAgain(item: SaleItem) {
        saleWaiting = item.id
        scale.platform.release()
        publishSaleWaiting(item)
    }

    fun takeOutOfSale(item: SaleItem) {
        sales.remove(item.id)
        if (saleWaiting == item.id) saleWaiting = null
        publish(Scan(ScanResult.SALE_OUT, item.label, getString(R.string.sale_out_detail)))
    }

    // --- perguntas do manejo

    private fun ask(new: Waiting) {
        if (!weigh(new)) publishAsk(new)
    }

    private fun publishAsk(new: Waiting) {
        val detail = new.notices.joinToString(" · ").ifEmpty { new.animal?.let(::profileLine).orEmpty() }
        val label = new.animal?.label ?: Label.ofTag(new.chip)
        publish(Scan(ScanResult.ASK_VALUE, label, withTemperature(new.rawLine, detail), phrase = getString(question(new.type)), animalId = new.animal?.id), new)
    }

    private fun question(type: HandlingType) = when (type) {
        HandlingType.DIAGNOSIS -> R.string.ask_diagnosis
        HandlingType.BIRTH -> R.string.ask_birth
        HandlingType.BODY_SCORE -> R.string.ask_score
        HandlingType.TONE -> R.string.ask_tone
        HandlingType.OVARIES -> R.string.ask_ovaries
        HandlingType.MUCUS -> R.string.ask_mucus
        HandlingType.GENETICS -> R.string.ask_result
        HandlingType.MILKING -> R.string.ask_milking
        else -> R.string.ask_weight
    }

    /** A resposta do animal que está na tela, num texto só. Lança [HandlingRefused] se não serve. */
    fun answer(text: String) {
        waiting?.let { save(it, HandlingRules.parseValue(it.type, text)) }
    }

    /** O mesmo, com uma resposta para cada parte. */
    fun answer(parts: List<String>) {
        waiting?.let {
            val value = HandlingRules.parseValue(it.type, parts)
            if (it.type == HandlingType.WEIGHING) scale.typed(value)
            save(it, value)
        }
    }

    private fun save(asked: Waiting, value: String) {
        val handling = asked.asks.first()
        lateinit var animal: Animal
        lateinit var result: HandlingResult
        try {
            // O perfil e o manejo entram juntos, ou nenhum dos dois.
            database.transaction {
                animal = asked.animal ?: herd.register(handling, asked.chip, female = asked.asks.any { it.type.onlyFemales })
                result = handlings.record(handling, animal, asked.rawLine, System.currentTimeMillis(), value, isNew = asked.animal == null)
            }
        } catch (e: HandlingRefused) {
            return publish(Scan(ScanResult.NOT_HANDLED, asked.animal?.label ?: Label.ofTag(asked.chip), e.message.orEmpty()))
        }
        val results = asked.results + result
        val rest = asked.asks.drop(1)
        if (rest.isNotEmpty()) ask(Waiting(animal, asked.chip, asked.rawLine, rest, asked.notices, results, asked.weight))
        else showDone(animal, results, asked.notices, asked.rawLine)
    }

    /** O painel diz tudo o que ficou gravado neste animal. */
    private fun showDone(animal: Animal, results: Set<HandlingResult>, notices: List<String>, rawLine: String) {
        val job = handlings.openJob()
        val done = handlings.itemsOf(job, animal.id).filterKeys { it.type != HandlingType.SWAP }
        val phrase = job.mapNotNull { h -> done.entries.firstOrNull { it.key.id == h.id } }
            .joinToString(" + ") { (h, item) -> HandlingRules.doneText(h, item.value) }
        val (result, extra) = when {
            HandlingResult.ALREADY_DONE in results -> ScanResult.ALREADY_HANDLED to getString(R.string.already_handled)
            HandlingResult.NOT_IN_D0 in results -> ScanResult.NOT_IN_D0 to getString(R.string.not_in_d0)
            else -> (if (notices.isEmpty()) ScanResult.HANDLED else ScanResult.NOTICED) to
                (if (HandlingResult.NEW_ANIMAL in results) getString(R.string.new_profile) else "")
        }
        val detail = (notices + extra).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { profileLine(animal) }
        publish(Scan(result, animal.label, withTemperature(rawLine, detail), animal.chip.ifEmpty { null }, phrase, animal.id))
    }

    /** Um perfil criado para um manejo que acabou não sendo feito. */
    fun dropUnused() = database.transaction { herd.dropOrphans(it) }

    /** Põe ou tira um manejo só deste animal. Lança [HandlingRefused]. */
    fun change(handling: Handling, animal: Animal, done: Boolean) {
        if (done && handling.type.hasValue) {
            HandlingRules.checkAnimal(handling.type, animal)
            return ask(Waiting(animal, animal.chip, "", listOf(handling)))
        }
        handlings.change(handling, animal, done, System.currentTimeMillis())
        val now = herd.animal(animal.id)
        if (now == null || handlings.itemsOf(handlings.openJob(), animal.id).isEmpty()) {
            return publish(Scan(ScanResult.TAKEN_OUT, animal.label, if (now == null) getString(R.string.profile_gone) else ""))
        }
        showDone(now, setOf(HandlingResult.DONE), emptyList(), "")
    }

    /** A próxima leitura é o brinco novo deste animal. */
    fun startSwap(animal: Animal, reason: String) {
        val scan = Scan(ScanResult.ASK_TAG, animal.label, if (animal.chip.isEmpty()) "" else getString(R.string.old_tag_was, reason.lowercase()))
        publish(scan, swapping = Swapping(animal, reason))
    }

    /** Troca e já passa o animal: quem perdeu o brinco não tinha como ser lido. */
    private fun swap(asked: Swapping, key: String, rawLine: String) {
        val alone = try {
            handlings.swap(asked.animal, key, asked.reason, rawLine, System.currentTimeMillis())
        } catch (e: HandlingRefused) {
            // O animal continua esperando o brinco certo.
            return publish(Scan(ScanResult.TAG_NOT_SWAPPED, Label.ofTag(key), e.message.orEmpty()), swapping = asked)
        }
        val animal = checkNotNull(herd.animal(asked.animal.id))
        // Fora da tela de manejo, trocar o brinco não passa o animal pelo trabalho que ficou aberto.
        if (mode == Mode.HANDLING) {
            val job = handlings.openJob()
            val passed = handlings.itemsOf(job, animal.id).keys.any { it.type != HandlingType.SWAP }
            if (!passed && handlings.current(job).isNotEmpty()) {
                return pass(animal, animal.chip, "", listOf(getString(R.string.tag_swapped_for, HandlingRules.tagText(key))))
            }
        }
        val scan = Scan(ScanResult.TAG_SWAPPED, animal.label, getString(R.string.new_tag, HandlingRules.tagText(key)), animalId = animal.id)
        publish(scan, swapped = alone)
    }

    /** O animal volta ao brinco antigo. Lança [HandlingRefused] se ele já está em outro. */
    fun undoSwap() {
        val swap = swapped ?: return
        val id = handlings.items(swap.id).single().animalId
        handlings.delete(swap)
        val animal = checkNotNull(herd.animal(id))
        publish(Scan(ScanResult.SWAP_UNDONE, animal.label, getString(R.string.old_tag_back), animalId = id))
    }

    private fun profileLine(animal: Animal) =
        listOf(animal.category, Age.describe(animal.birth)).filter { it.isNotEmpty() }.joinToString(" · ")

    private fun withTemperature(rawLine: String, detail: String = "") =
        listOf(TagParser.temperature(rawLine)?.let(::formatTemperature).orEmpty(), detail)
            .filter { it.isNotEmpty() }.joinToString("\n")

    private fun publish(
        scan: Scan, waiting: Waiting? = null, swapping: Swapping? = null, swapped: Handling? = null, confirming: Confirming? = null
    ) {
        this.confirming = confirming
        notice = null
        this.waiting = waiting
        this.swapping = swapping
        this.swapped = swapped
        lastScan = scan
        feedback(scan.result.good)
        if (listener == null && !scan.result.good) missedErrors++
        listener?.onScan(scan)
    }

    /** O bastão desconectou sozinho e ainda não voltou. */
    var readerDropped = false
        private set
    private var disconnecting = false

    /** Leituras com erro que ninguém viu, porque a tela estava apagada. A tela mostra e zera ao voltar. */
    var missedErrors = 0

    /** Vibra e apita daqui, e não da tela: com o celular no bolso a leitura também avisa. */
    @Suppress("DEPRECATION")
    fun feedback(good: Boolean) {
        val pattern = if (good) longArrayOf(0, 80) else longArrayOf(0, 200, 120, 200)
        (getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.let {
            if (Build.VERSION.SDK_INT >= 26) it.vibrate(VibrationEffect.createWaveform(pattern, -1)) else it.vibrate(pattern, -1)
        }
        if (soundOn) try {
            beeper.startTone(if (good) ToneGenerator.TONE_PROP_BEEP else ToneGenerator.TONE_PROP_NACK, if (good) 120 else 500)
        } catch (e: RuntimeException) { /* sem som, a vibração basta */ }
    }

    private val beeper by lazy { ToneGenerator(AudioManager.STREAM_MUSIC, 100) }

    /** O som a cada leitura: no curral nem sempre dá para sentir a vibração. */
    /** Quando o celular recebeu do computador pela última vez, por Bluetooth ou por arquivo. Zero: nunca. */
    var exchangedAt: Long
        get() = prefs.getLong("trocou_em", 0)
        set(value) = prefs.edit().putLong("trocou_em", value).apply()

    var soundOn: Boolean
        get() = prefs.getBoolean("som", true)
        set(value) = prefs.edit().putBoolean("som", value).apply()

    fun show(notice: Notice) {
        confirming = null
        saleWaiting = null
        lastScan = null
        waiting = null
        swapping = null
        swapped = null
        this.notice = notice
    }

    /** O painel deixa de mostrar a última leitura (troca de tarefa, leitura apagada). */
    fun clearLastScan() {
        lastScan = null
        confirming = null
        saleWaiting = null
        notice = null
        waiting = null
        swapping = null
        swapped = null
    }
}

fun formatTemperature(celsius: Double) = String.format(Locale("pt", "BR"), "%.1f °C", celsius)

/** Situação, lote e o que mais houver no cadastro do brinco. */
fun StockTag.details(): List<String> = listOf(
    TagStatus.describe(status), if (lot.isEmpty()) "" else lotLabel(lot), info.place,
    if (info.visualNumber.isEmpty() || key.startsWith("V-")) "" else "nº ${info.visualNumber}", info.description, info.note
).filter { it.isNotEmpty() }
