package br.com.bastao

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.Calendar
import java.util.Locale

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
    /** Nada foi gravado ainda: falta o peso ou o resultado. */
    ASK_WEIGHT(Tone.COUNTING, R.string.ask_weight, true),
    ASK_DIAGNOSIS(Tone.COUNTING, R.string.ask_diagnosis, true),
    /** O animal está na tela à espera da leitura do brinco novo. */
    ASK_TAG(Tone.COUNTING, R.string.ask_tag, true),
    TAG_SWAPPED(Tone.OK, R.string.tag_swapped, true),
    TAG_NOT_SWAPPED(Tone.ERROR, R.string.tag_not_swapped),
    TAKEN_OUT(Tone.COUNTING, R.string.taken_out, true);

    companion object {
        fun of(result: StockResult) = valueOf(result.name)
    }
}

/**
 * [label] é o que aparece grande no painel; nulo quando a leitura não serviu. [key] é a chave do brinco.
 * [phrase], se houver, aparece no lugar da frase do resultado.
 */
data class Scan(
    val result: ScanResult, val label: Label? = null, val detail: String = "", val key: String? = null, val phrase: String = ""
)

/**
 * O animal que está na tela à espera do peso ou do resultado de [asks], um de cada vez. [animal] é nulo se o chip
 * não é de nenhum e nada foi gravado ainda. [notices] é o que ainda há a dizer dele.
 */
class Waiting(
    val animal: Animal?, val chip: String, val rawLine: String, val asks: List<Handling>, val notices: List<String> = emptyList(),
    val results: Set<HandlingResult> = emptySet()
) {
    val type get() = asks.first().type
}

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
    }

    private lateinit var database: Database
    lateinit var stock: StockStore
        private set
    lateinit var herd: HerdStore
        private set
    lateinit var handlings: HandlingStore
        private set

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

    /** Últimas linhas exatamente como o bastão mandou, para diagnosticar formatos novos. */
    val rawLines = ArrayDeque<String>()

    private val prefs by lazy { getSharedPreferences("bastao", Context.MODE_PRIVATE) }

    private val serial = ReaderConnection(::stateChanged, ::receive)
    private val ble by lazy {
        BleConnection(
            this, ::stateChanged, ::receive,
            onUnsupported = { listener?.onUnsupportedReader() },
            onBattery = { battery = it; listener?.onConnectionChanged() },
            onClock = ::clockDone
        )
    }

    /** A última tarefa aberta entre Entrada, Saída, Conferência e Brincos. */
    var stockMode: Mode
        get() = Mode.entries.firstOrNull { it.name == prefs.getString("mode", "") } ?: Mode.ENTRY
        set(value) = prefs.edit().putString("mode", value.name).apply()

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
        database = Database(this)
        stock = StockStore(database)
        herd = HerdStore(database)
        handlings = HandlingStore(database, herd, stock, ListStore(database))
        registerActivityLifecycleCallbacks(screens)
    }

    /** O estoque e o rebanho que vieram do computador. */
    fun receive(file: ComputerFile) = database.transaction {
        stock.replaceStock(file)
        herd.replaceHerd(file)
        handlings.replace(file)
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
        connectionState = state
        if (state != ConnectionState.CONNECTED) {
            battery = null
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

        val tag = TagParser.parse(line)
        when {
            VerificationCode.check(line) == Verification.INVALID -> publish(Scan(ScanResult.CORRUPTED))
            tag == null -> publish(Scan(ScanResult.UNRECOGNIZED))
            else -> record(tag.number, TagParser.chipType(line), line)
        }
    }

    /** Um brinco digitado: 15 dígitos ou V-COR-NÚMERO. */
    fun type(key: String) = record(key, "", "")

    private fun record(key: String, chipType: String, rawLine: String) = when (mode) {
        Mode.COUNTING -> count(key, rawLine)
        Mode.TAGS -> look(key, rawLine)
        Mode.HANDLING -> handle(key, rawLine)
        else -> recordInSession(key, chipType, rawLine)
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
        publish(Scan(ScanResult.REGISTERED, animal.label, withTemperature(rawLine)))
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
        publish(Scan(result, animal.label, withTemperature(rawLine, item?.detail.orEmpty())))
    }

    // --- manejo

    private fun handle(key: String, rawLine: String) {
        swapping?.let { return swap(it, key, rawLine) }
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

    private fun pass(animal: Animal?, chip: String, rawLine: String, notices: List<String> = emptyList()) {
        val label = animal?.label ?: Label.ofTag(chip)
        if (handlings.open() == null) return publish(Scan(ScanResult.NO_HANDLING, label, animal?.let(herd::describe).orEmpty()))
        val skipped = waiting?.let { it.chip != chip || animal != null && it.animal?.id != animal.id } ?: false
        val passed = try {
            handlings.pass(animal, chip, rawLine, System.currentTimeMillis())
        } catch (e: HandlingRefused) {
            dropUnused()
            return publish(Scan(ScanResult.NOT_HANDLED, label, e.message.orEmpty()))
        }
        val all = (if (skipped) listOf(getString(R.string.skipped_one)) else emptyList()) + notices +
            passed.refused.map { (h, why) -> getString(R.string.without, h.title, why.replaceFirstChar(Char::lowercase)) }
        if (passed.asks.isNotEmpty()) return ask(Waiting(passed.animal, chip, rawLine, passed.asks, all, passed.results))
        val results = if (passed.repeated) setOf(HandlingResult.ALREADY_DONE) else passed.results
        showDone(checkNotNull(passed.animal), results, all, rawLine)
    }

    private fun ask(new: Waiting) {
        val result = if (new.type == HandlingType.WEIGHING) ScanResult.ASK_WEIGHT else ScanResult.ASK_DIAGNOSIS
        val detail = new.notices.joinToString(" · ").ifEmpty { new.animal?.let(::profileLine).orEmpty() }
        publish(Scan(result, new.animal?.label ?: Label.ofTag(new.chip), withTemperature(new.rawLine, detail)), new)
    }

    /** O peso ou o resultado do animal que está na tela. Lança [HandlingRefused] se não serve. */
    fun answer(text: String) {
        val asked = waiting ?: return
        val handling = asked.asks.first()
        val value = HandlingRules.parseValue(handling.type, text)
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
        if (rest.isNotEmpty()) ask(Waiting(animal, asked.chip, asked.rawLine, rest, asked.notices, results))
        else showDone(animal, results, asked.notices, asked.rawLine)
    }

    /** O painel diz tudo o que ficou gravado neste animal. */
    private fun showDone(animal: Animal, results: Set<HandlingResult>, notices: List<String>, rawLine: String) {
        val job = handlings.openJob()
        val done = handlings.itemsOf(job, animal.id).filterKeys { it.type != HandlingType.SWAP }
        val phrase = job.mapNotNull { h -> done.entries.firstOrNull { it.key.id == h.id } }
            .joinToString(" + ") { (h, item) -> if (h.type.hasValue) HandlingRules.valueText(h.type, item.value) else h.title }
        val (result, extra) = when {
            HandlingResult.ALREADY_DONE in results -> ScanResult.ALREADY_HANDLED to getString(R.string.already_handled)
            HandlingResult.NOT_IN_D0 in results -> ScanResult.NOT_IN_D0 to getString(R.string.not_in_d0)
            else -> (if (notices.isEmpty()) ScanResult.HANDLED else ScanResult.NOTICED) to
                (if (HandlingResult.NEW_ANIMAL in results) getString(R.string.new_profile) else "")
        }
        val detail = (notices + extra).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { profileLine(animal) }
        publish(Scan(result, animal.label, withTemperature(rawLine, detail), animal.chip.ifEmpty { null }, phrase))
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
        try {
            handlings.swap(asked.animal, key, asked.reason, rawLine, System.currentTimeMillis())
        } catch (e: HandlingRefused) {
            // O animal continua esperando o brinco certo.
            return publish(Scan(ScanResult.TAG_NOT_SWAPPED, Label.ofTag(key), e.message.orEmpty()), swapping = asked)
        }
        val animal = checkNotNull(herd.animal(asked.animal.id))
        val job = handlings.openJob()
        val passed = handlings.itemsOf(job, animal.id).keys.any { it.type != HandlingType.SWAP }
        val news = getString(R.string.tag_swapped_for, HandlingRules.tagText(key))
        if (passed || handlings.current(job).isEmpty()) publish(Scan(ScanResult.TAG_SWAPPED, animal.label, news))
        else pass(animal, animal.chip, "", listOf(news))
    }

    private fun profileLine(animal: Animal) =
        listOf(animal.category, Age.describe(animal.birth)).filter { it.isNotEmpty() }.joinToString(" · ")

    private fun withTemperature(rawLine: String, detail: String = "") =
        listOf(TagParser.temperature(rawLine)?.let(::formatTemperature).orEmpty(), detail)
            .filter { it.isNotEmpty() }.joinToString("\n")

    private fun publish(scan: Scan, waiting: Waiting? = null, swapping: Swapping? = null) {
        notice = null
        this.waiting = waiting
        this.swapping = swapping
        lastScan = scan
        listener?.onScan(scan)
    }

    fun show(notice: Notice) {
        lastScan = null
        waiting = null
        swapping = null
        this.notice = notice
    }

    /** O painel deixa de mostrar a última leitura (troca de tarefa, leitura apagada). */
    fun clearLastScan() {
        lastScan = null
        notice = null
        waiting = null
        swapping = null
    }
}

fun formatTemperature(celsius: Double) = String.format(Locale("pt", "BR"), "%.1f °C", celsius)

/** Situação, lote e o que mais houver no cadastro do brinco. */
fun StockTag.details(): List<String> = listOf(
    TagStatus.describe(status), if (lot.isEmpty()) "" else lotLabel(lot), info.place,
    if (info.visualNumber.isEmpty() || key.startsWith("V-")) "" else "nº ${info.visualNumber}", info.description, info.note
).filter { it.isNotEmpty() }
