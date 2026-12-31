package br.com.bastao

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.view.KeyEvent
import android.view.Menu
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

/** O que as tarefas têm em comum: bastão, painel, teclado e troca de arquivos. */
abstract class ReaderActivity : Activity(), BastaoApp.Listener {

    protected val app get() = application as BastaoApp
    protected abstract val mode: Mode

    protected abstract val idleTone: Tone
    protected val cards by lazy { CardAdapter(layoutInflater, ::notDoubleTap) }

    /** As telas de consulta abertas por cima da tarefa; a última é a que aparece. */
    protected val sheets = ArrayList<Sheet>()
    /** Onde a lista estava em cada uma, para Voltar cair no mesmo lugar. */
    private val sheetScroll = ArrayList<Int>()
    private val list by lazy { findViewById<ListView>(R.id.list) }

    private lateinit var root: View
    private lateinit var foot: View
    private lateinit var connectButton: Button
    private lateinit var scaleButton: Button
    protected lateinit var panel: View
        private set
    private lateinit var phrase: TextView
    private lateinit var prefix: TextView
    private lateinit var lastTag: TextView
    protected var tone = Tone.ENTRY
        private set
    private var shown: Scan? = null
    private lateinit var lastInfo: TextView
    private lateinit var count: TextView
    private lateinit var countLabel: TextView
    protected lateinit var sideAction: Button
        private set
    /** O segundo botão do rodapé; escondido quando a tarefa não precisa dele. */
    protected lateinit var optionAction: Button
        private set
    protected lateinit var mainAction: Button
        private set
    private var searchDialog: AlertDialog? = null

    /** Esta tela usa a balança agora. */
    protected open val weighs get() = false
    /** Nas telas de consulta ninguém pesa. */
    private val weighing get() = weighs && sheets.isEmpty()

    /** Uma leitura mostra a ficha do animal, sem gravar nada. */
    protected open val scanShowsAnimal get() = false
    private var confirmDialog: AlertDialog? = null
    private var confirmOf: Confirming? = null

    /** A troca por Bluetooth em andamento; existe enquanto a janela do código está aberta. */
    private var syncLink: ComputerLink? = null
    protected val syncing get() = syncLink != null

    /** O que um bastão em modo teclado (HID) já digitou; Enter termina a leitura. */
    private val typed = StringBuilder()
    private var typedAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        root = findViewById(R.id.root)
        foot = findViewById(R.id.foot)
        connectButton = findViewById(R.id.connect)
        scaleButton = findViewById(R.id.scale_button)
        scaleButton.setOnClickListener { showScaleMenu() }
        panel = findViewById(R.id.panel)
        phrase = findViewById(R.id.phrase)
        prefix = findViewById(R.id.prefix)
        lastTag = findViewById(R.id.last_tag)
        lastInfo = findViewById(R.id.last_info)
        count = findViewById(R.id.count)
        countLabel = findViewById(R.id.count_label)
        sideAction = findViewById(R.id.side_action)
        optionAction = findViewById(R.id.option_action)
        mainAction = findViewById(R.id.main_action)
        // Em celular pequeno ou com letra grande, a letra encolhe em vez de cortar "Finalizar".
        if (Build.VERSION.SDK_INT >= 26) for (b in listOf(sideAction, optionAction, mainAction)) {
            b.setAutoSizeTextTypeUniformWithConfiguration(13, 17, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        list.adapter = cards
        savedInstanceState?.getStringArrayList(SHEETS)?.mapNotNull(Sheet::unpack)?.let { sheets.addAll(it); sheetScroll.addAll(it.map { 0 }) }

        // A cor vai até as bordas do celular; o conteúdo fica fora das barras do sistema.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val footPadding = foot.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, 0)
            foot.setPadding(foot.paddingLeft, foot.paddingTop, foot.paddingRight, footPadding + bars.bottom)
            insets
        }

        connectButton.setOnClickListener { showReaderMenu() }
        findViewById<View>(R.id.tabs).addOnLayoutChangeListener { tabs, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) tabs.post { fitTabs(tabs.width - tabs.paddingLeft - tabs.paddingRight) }
        }
        for ((id, target) in TABS) findViewById<View>(id).apply {
            visibility = if (target == Mode.HOME || target.area == mode.area) View.VISIBLE else View.GONE
            // A aba da própria tarefa fecha as telas de consulta.
            setOnClickListener { if (target != mode) open(target) else if (sheets.isNotEmpty()) closeSheets() }
        }
        panel.setOnClickListener { if (sheets.isEmpty()) app.lastScan?.animalId?.let(app.herd::animal)?.let(::showAnimal) }
        findViewById<View>(R.id.more).setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply {
                fillMenu(menu)
                menu.add(getString(R.string.version, packageManager.getPackageInfo(packageName, 0).versionName)).isEnabled = false
                show()
            }
        }
    }

    /** Diminui a letra das abas até todas caberem em [width]. Com letra muito grande no Android, a fileira rola. */
    private fun fitTabs(width: Int) {
        val tabs = TABS.map { findViewById<Button>(it.first) }.filter { it.visibility == View.VISIBLE }
        val padding = tabs.sumOf { it.paddingLeft + it.paddingRight }
        val text = tabs.sumOf { ceil(it.paint.measureText(it.text.toString())).toInt() + 1 }
        if (padding + text <= width) return
        val smallest = MIN_TAB_TEXT_DP * resources.displayMetrics.density
        val size = (tabs[0].textSize * (width - padding) / text).coerceAtLeast(smallest)
        if (size < tabs[0].textSize) tabs.forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_PX, size) }
    }

    private var deviceDialog: DeviceDialog? = null

    private fun showDevice(title: Int, rows: () -> List<DeviceRow>, actions: List<Pair<Int, () -> Unit>>, ask: () -> Unit) {
        deviceDialog?.dismiss()
        deviceDialog = DeviceDialog(this, title, rows, actions, ask).also { it.show() }
    }

    /** O cartão do bastão: situação, bateria, sinal e o que dá para fazer. */
    private fun showReaderMenu() {
        val on = app.connectionState == ConnectionState.CONNECTED
        val off = app.connectionState == ConnectionState.DISCONNECTED
        showDevice(R.string.device_reader, ::readerRows, listOfNotNull(
            (R.string.device_connect to { chooseReader() }).takeIf { off },
            (R.string.device_clock to ::setClock).takeIf { on },
            (R.string.device_other_reader to { chooseReader() }).takeIf { !off },
            (R.string.raw_title to ::showRawLines).takeIf { app.rawLines.isNotEmpty() },
            (R.string.erase_reader to ::eraseReader).takeIf { app.readerHasCommands },
            ((if (on) R.string.disconnect else R.string.device_stop) to app::disconnect).takeIf { !off }
        ), app::askSignal)
    }

    private fun readerRows(): List<DeviceRow> {
        val on = app.connectionState == ConnectionState.CONNECTED
        val state = when {
            on -> R.string.device_on
            app.readerDropped -> R.string.device_dropped
            app.connectionState == ConnectionState.CONNECTING -> R.string.device_searching
            else -> R.string.device_off
        }
        val last = app.lastReadAt?.let { SimpleDateFormat("HH:mm", Locale("pt", "BR")).format(Date(it)) }
        return listOfNotNull(
            DeviceRow(R.string.device_state, getString(state), app.readerDropped),
            batteryRow(app.battery).takeIf { on },
            signalRow(app.signal).takeIf { on && app.measuresSignal },
            DeviceRow(R.string.device_last, last ?: getString(R.string.device_none_yet))
        )
    }

    private fun batteryRow(level: Int?) =
        DeviceRow(R.string.device_battery, level?.let { getString(R.string.device_percent, it) } ?: getString(R.string.device_not_told), level != null && level <= LOW_BATTERY)

    private fun signalRow(signal: Signal?) =
        DeviceRow(R.string.device_signal, getString(signal?.label ?: R.string.device_measuring), signal == Signal.WEAK)

    /** A tela inicial fica sempre embaixo, e só uma tarefa por cima dela: o botão Voltar leva aos três botões. */
    protected fun open(target: Mode) {
        if (target.area == Area.CATTLE) app.cattleMode = target else if (target.area == Area.STOCK) app.stockMode = target
        val screen = when (target) {
            Mode.HOME -> MainActivity::class.java
            Mode.COUNTING -> CountActivity::class.java
            Mode.HANDLING -> HandlingActivity::class.java
            Mode.SELLING -> SaleActivity::class.java
            Mode.ONLY_WEIGHING -> WeighingActivity::class.java
            Mode.ANIMALS -> AnimalsActivity::class.java
            Mode.POINTS -> PointsActivity::class.java
            else -> StockActivity::class.java
        }
        if (screen == javaClass) return modeChanged()
        val flags = if (target == Mode.HOME) Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP else 0
        startActivity(Intent(this, screen).addFlags(flags or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        if (mode != Mode.HOME) finish()
    }

    protected fun modeChanged() {
        app.mode = mode
        refresh()
        onConnectionChanged()
        // Na tela estreita, a tarefa aberta pode estar fora da vista.
        val tab = findViewById<View>(TABS.first { it.second == mode }.first)
        tab.post { tab.requestRectangleOnScreen(Rect(0, 0, tab.width, tab.height)) }
    }

    override fun onStart() {
        super.onStart()
        app.listener = this
        modeChanged()
        if (app.missedErrors > 0) { // com a tela apagada ninguém viu o vermelho
            toast(resources.getQuantityString(R.plurals.missed_errors, app.missedErrors, app.missedErrors))
            app.missedErrors = 0
        }
    }

    override fun onStop() {
        deviceDialog?.dismiss()
        searchDialog?.dismiss() // encerra a busca, que gasta bateria
        searchDialog = null
        syncLink?.cancel()
        closeConfirming()
        if (app.listener === this) { // senão, outra tela do app já tomou o lugar desta
            app.scale.depart()
            app.listener = null
        }
        super.onStop()
    }

    /** Mostra de novo tudo o que está no banco: a tela de consulta que estiver aberta ou, sem nenhuma, a tarefa. */
    protected fun refresh() {
        while (sheets.isNotEmpty()) {
            mainLooks(primary = false)
            if (showSheet(sheets.last())) return watchBack()
            dropSheet() // o que ela mostrava não existe mais
        }
        watchBack()
        shapePanel(sheet = false, big = true)
        mainLooks(primary = true)
        refreshTask()
    }

    @androidx.annotation.VisibleForTesting
    fun refreshForTest() = refresh()

    @androidx.annotation.VisibleForTesting
    fun sheetsForTest(): List<String> = sheets.map { it.pack() }

    /** A tarefa desta tela. */
    protected abstract fun refreshTask()

    // --- telas de consulta

    protected fun openSheet(sheet: Sheet) {
        if (sheets.lastOrNull() == sheet) return refresh()
        sheets.add(sheet)
        sheetScroll.add(list.firstVisiblePosition)
        refresh()
        list.setSelection(0)
    }

    private fun dropSheet(): Int {
        sheets.removeAt(sheets.lastIndex)
        return sheetScroll.removeAt(sheetScroll.lastIndex)
    }

    protected fun closeSheet() {
        if (sheets.isEmpty()) return
        val position = dropSheet()
        refresh()
        list.setSelection(position)
    }

    protected fun closeSheets() {
        sheets.clear()
        sheetScroll.clear()
        refresh()
    }

    /** Desenha [sheet]. Devolve false se o que ela mostrava não existe mais. */
    protected open fun showSheet(sheet: Sheet): Boolean {
        val animal = (sheet as? Sheet.OfAnimal)?.let { app.herd.animal(it.id) } ?: return false
        showAnimalSheet(animal)
        return true
    }

    /**
     * O alto de uma tela de consulta. Com [big], o número gigante e as linhas de [info]; sem ele, só o título, e a
     * lista fica com a tela.
     */
    protected fun showSheetPanel(title: String, big: String?, info: CharSequence = "", prefix: Label? = null, place: String = "", tone: Tone = idleTone) {
        shapePanel(sheet = true, big = big != null)
        paint(tone)
        phrase.text = title
        phrase.textSize = 22f
        phrase.setCompoundDrawablesRelativeWithIntrinsicBounds(if (tone == Tone.OK) R.drawable.ic_ok else 0, 0, 0, 0)
        phrase.compoundDrawableTintList = ColorStateList.valueOf(tone.text)
        showCount("", "")
        prefix_(prefix?.prefix ?: place, prefix?.earTagColor.orEmpty())
        lastTag.text = big.orEmpty()
        lastInfo.text = info
        showRow(emptyList())
        shown = null
    }

    private fun prefix_(text: String, earTagColor: String) {
        prefix.text = text
        prefix.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        prefix.setCompoundDrawables(earTagDot(earTagColor, dp(18)), null, null, null)
    }

    /** Numa tela de consulta o painel encolhe: o que se quer ver é a lista. */
    private fun shapePanel(sheet: Boolean, big: Boolean) {
        panel.layoutParams = (panel.layoutParams as LinearLayout.LayoutParams).apply {
            height = if (sheet && !big) LinearLayout.LayoutParams.WRAP_CONTENT else 0
            weight = if (!sheet) 5f else if (big) 3f else 0f
        }
        lastTag.visibility = if (sheet && !big) View.GONE else View.VISIBLE
        lastInfo.visibility = if (sheet && !big) View.GONE else View.VISIBLE
        lastInfo.maxLines = if (sheet) 4 else 2
    }

    /** O botão branco é o próximo passo; numa tela de consulta não há próximo passo, e ele fica igual aos outros. */
    private fun mainLooks(primary: Boolean) {
        mainAction.setBackgroundResource(if (primary) R.drawable.button_main else R.drawable.button_side)
        mainAction.setTextColor(if (primary) getColor(R.color.ink) else Color.WHITE)
    }

    /** O botão branco, numa tela de consulta que tem próximo passo. */
    protected fun mainStep(text: Int, action: () -> Unit) {
        mainLooks(primary = true)
        button(mainAction, text, action)
    }

    /** A ficha: quem é o animal, o último peso e o que ele recebeu em cada dia. */
    private fun showAnimalSheet(animal: Animal) {
        val days = app.handlings.animalDays(animal.id)
        val inHerd = animal.status == Animal.IN_HERD
        val who = listOf(
            animal.category.ifEmpty { Profile.sexName(animal.sex) }, animal.breed, Age.describe(animal.birth),
            app.herd.farmOf(animal), if (animal.lot.isEmpty()) "" else getString(R.string.lot_named, animal.lot),
            if (animal.brand.isEmpty() || animal.visual.isEmpty()) "" else getString(R.string.brand_named, animal.brand),
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        val weight = days.firstOrNull { it.kg != null }?.let { day ->
            listOf(PastRules.kgText(day.kg!!), PastRules.gain(days)).filter { it.isNotEmpty() }.joinToString(" · ")
        }.orEmpty()
        val info = android.text.SpannableStringBuilder(who)
        if (weight.isNotEmpty()) {
            if (info.isNotEmpty()) info.append("\n")
            val from = info.length
            info.append(weight)
            info.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), from, info.length, 0)
            info.setSpan(android.text.style.ForegroundColorSpan(idleTone.text), from, info.length, 0)
        }
        val label = animal.label
        showSheetPanel(
            if (inHerd) animal.name else getString(R.string.animal_status, animal.status), label.number, info,
            if (label.earTagColor.isEmpty()) Label(label.prefix, "") else label
        )
        val now = System.currentTimeMillis()
        cards.show(days.map { day ->
            Card(day.texts.joinToString(" · "), "", PastRules.dayText(day.date, now), lines = 3, onClick = null)
        }.ifEmpty { listOf(Card(getString(R.string.history_empty), "", "", onClick = null)) })
        button(sideAction, R.string.back, ::closeSheet)
        optionAction.visibility = View.GONE
        button(mainAction, R.string.edit) { editProfile(animal) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(SHEETS, ArrayList(sheets.map { it.pack() }))
    }

    /** Com uma tela de consulta aberta, o Voltar do Android desce uma, no lugar de sair da tarefa. */
    private fun watchBack() {
        if (Build.VERSION.SDK_INT >= 33) SheetBack.set(this, if (sheets.isEmpty()) null else ::closeSheet)
    }

    /** Até o Android 12, o botão de voltar chega aqui. */
    @Deprecated("Deprecated in Java")
    @SuppressLint("GestureBackNavigation") // do Android 13 em diante, quem cuida é SheetBack
    override fun onBackPressed() {
        if (sheets.isNotEmpty()) return closeSheet()
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    @androidx.annotation.RequiresApi(33)
    private object SheetBack {
        private val callbacks = java.util.WeakHashMap<Activity, android.window.OnBackInvokedCallback>()

        fun set(activity: Activity, action: (() -> Unit)?) {
            if ((action != null) == (activity in callbacks)) return
            callbacks.remove(activity)?.let(activity.onBackInvokedDispatcher::unregisterOnBackInvokedCallback)
            if (action == null) return
            val callback = android.window.OnBackInvokedCallback { action() }
            callbacks[activity] = callback
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        }
    }

    protected abstract fun fillMenu(menu: Menu)

    /** O que as telas do gado e a inicial têm no "•••". */
    protected fun commonMenu(menu: Menu) {
        menu.item(R.string.exchange, ::sendToComputer)
        menu.add(R.string.sound).setCheckable(true).setChecked(app.soundOn).setOnMenuItemClickListener { app.soundOn = !app.soundOn; true }
    }

    protected fun Menu.item(title: Int, action: () -> Unit) {
        add(title).setOnMenuItemClickListener { action(); true }
    }

    // --- leituras

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            // O bastão manda o número de uma vez: uma tecla solta de antes não faz parte dele.
            if (event.eventTime - typedAt > TYPING_PAUSE) typed.setLength(0)
            typedAt = event.eventTime
        }
        val char = event.unicodeChar.toChar()
        val ends = event.keyCode == KeyEvent.KEYCODE_ENTER && typed.isNotEmpty()
        if (!ends && (char <= ' ' && typed.isEmpty() || char < ' ')) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (ends) {
                val line = typed.toString()
                // Limpa só depois do ACTION_UP, para o Enter não acionar um botão.
                app.receive(line)
            } else if (typed.length < LineFramer.MAX_LINE) {
                typed.append(char)
            }
        } else if (ends && event.action == KeyEvent.ACTION_UP) {
            typed.setLength(0)
        }
        return true
    }

    override fun onScan(scan: Scan) {
        val animal = scan.animalId
        if (scanShowsAnimal && animal != null && (scan.result == ScanResult.ANIMAL_SHOWN || scan.result == ScanResult.NOT_IN_HERD)) {
            // Outro animal lido com a ficha aberta: a ficha passa a ser a dele.
            if (sheets.lastOrNull() is Sheet.OfAnimal) dropSheet()
            return openSheet(Sheet.OfAnimal(animal))
        }
        // Fora disso a leitura é da tarefa, e a resposta dela tem de aparecer.
        if (sheets.isNotEmpty()) return closeSheets()
        refresh()
    }

    /** O número grande no canto: quantos já foram. */
    protected fun showCount(number: String, label: String) {
        count.text = number
        countLabel.text = label
    }

    protected class Choosable(val text: String, val on: Boolean = false, val action: () -> Unit)

    /** Uma fileira de botões embaixo do painel, que rola para o lado. Chame depois de [showPanel], que dá a cor. */
    protected fun showRow(choices: List<Choosable>) {
        val scroll = findViewById<HorizontalScrollView>(R.id.row_scroll)
        val row = findViewById<LinearLayout>(R.id.row)
        scroll.visibility = if (choices.isEmpty()) View.GONE else View.VISIBLE
        row.removeAllViews()
        for (c in choices) row.addView(Button(this, null, 0, R.style.Pill).apply {
            text = c.text
            maxWidth = dp(230)
            ellipsize = android.text.TextUtils.TruncateAt.END
            isSelected = c.on
            background = roundedButton(if (c.on) tone.text else tone.card, dp(22).toFloat())
            setTextColor(if (c.on) tone.background else tone.text)
            setOnClickListener { c.action() }
            if (c.on) post { requestRectangleOnScreen(Rect(0, 0, width, height)) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)).apply { marginEnd = dp(8) })
    }

    /**
     * A tela inteira muda de cor, para dar para ver de longe. Antes da primeira leitura, [task] diz numa linha
     * o que a tarefa faz e [idle] é o que fazer agora.
     */
    protected fun showPanel(task: String, idle: Int) {
        val scan = app.lastScan
        app.notice?.let { return showNotice(it) }
        val scanTone = scan?.result?.tone ?: idleTone
        paint(scanTone)
        phrase.text = scan?.let { s -> s.phrase.ifEmpty { getString(s.result.phrase) } } ?: task
        showIcon(scanTone)
        val label = scan?.label
        prefix.text = label?.prefix.orEmpty()
        prefix.visibility = if (label?.prefix.isNullOrEmpty()) View.GONE else View.VISIBLE
        prefix.setCompoundDrawables(earTagDot(label?.earTagColor.orEmpty(), dp(18)), null, null, null)
        lastTag.text = label?.number ?: getString(if (scan == null) idle else R.string.read_again)
        phrase.textSize = if (phrase.text.length > LONG_PHRASE) 17f else 22f
        lastInfo.text = scan?.detail.orEmpty()
        if (scan != null && scan !== shown) {
            lastTag.pivotX = 0f
            lastTag.scaleX = 0.94f
            lastTag.scaleY = 0.94f
            lastTag.animate().scaleX(1f).scaleY(1f).setDuration(220).start()
        }
        shown = scan
    }

    /** Um recado toma a tela, no lugar da leitura. */
    protected fun showNotice(notice: Notice) {
        paint(notice.tone)
        phrase.text = notice.phrase
        phrase.textSize = 22f
        showIcon(notice.tone)
        prefix.visibility = View.GONE
        lastTag.text = notice.title
        lastInfo.text = notice.detail
    }

    private fun showIcon(tone: Tone) {
        val icon = when (tone) {
            idleTone -> 0
            Tone.OK, Tone.REMOVED -> R.drawable.ic_ok
            else -> R.drawable.ic_attention
        }
        phrase.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
        phrase.compoundDrawableTintList = ColorStateList.valueOf(tone.text)
    }

    private fun paint(tone: Tone) {
        this.tone = tone
        root.setBackgroundColor(tone.background)
        foot.setBackgroundColor(tone.foot)
        for (view in listOf(phrase, lastTag, count)) view.setTextColor(tone.text)
        for (view in listOf(lastInfo, countLabel)) view.setTextColor(tone.soft)
        prefix.setTextColor(tone.faint)
        cards.paint(tone)
        for ((id, target) in TABS) {
            findViewById<Button>(id).apply {
                isSelected = target == mode
                paintPill(this, isSelected, tone.text, tone.background)
            }
        }
        findViewById<Button>(R.id.more).let {
            paintPill(it, false, tone.text, tone.background)
            it.foregroundTintList = it.textColors
        }
        paintDevices()
        wakeScale()
        WindowCompat.getInsetsController(window, root).isAppearanceLightStatusBars = tone.isLight
    }

    private fun paintPill(pill: Button, filled: Boolean, background: Int, text: Int) {
        pill.background = roundedButton(if (filled) background else Color.TRANSPARENT, dp(22).toFloat())
        pill.setTextColor(if (filled) text else tone.soft)
    }

    protected fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    protected fun EditText.value() = text.toString().trim()

    @Suppress("DEPRECATION")
    protected fun vibrate(pattern: LongArray) {
        val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            vibrator.vibrate(pattern, -1)
        }
    }

    // --- animais

    /** Um campo sozinho numa janela, com a margem do cartão. */
    protected fun framed(field: EditText): View = FrameLayout(this).apply {
        setPadding(dp(24), dp(12), dp(24), 0)
        addView(field)
    }

    protected fun newField() = EditText(this).apply { setSingleLine() }

    protected fun options(labels: List<String>) =
        ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

    /** Uma lista que termina em "Outra…"; escolhida essa, ou se a lista está vazia, aparece um campo para escrever. */
    protected inner class Choice(private val list: Spinner, private val field: EditText, private val other: Int) {
        private var labels = emptyList<String>()
        val position get() = list.selectedItemPosition

        fun show(first: List<String>, values: List<String>, onChange: (Int) -> Unit = {}) {
            labels = first + values
            list.adapter = options(labels + getString(other))
            list.visibility = if (labels.isEmpty()) View.GONE else View.VISIBLE
            fun changed(position: Int) {
                field.visibility = if (position == labels.size) View.VISIBLE else View.GONE
                onChange(position)
            }
            list.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) = changed(position)
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
            changed(0)
        }

        fun value(): String =
            labels.getOrNull(position) ?: field.value().replace(Regex("\\s+"), " ")
    }

    /** Pede um brinco: 15 dígitos são um chip; qualquer outro número é um brinco numerado, na cor escolhida. */
    protected fun askTag(action: Int, onKey: (String) -> Unit) {
        val view = layoutInflater.inflate(R.layout.dialog_type, null)
        val number = view.findViewById<EditText>(R.id.tag_number)
        val color = view.findViewById<Spinner>(R.id.tag_color)
        color.adapter = options(NumberedTag.COLORS)
        color.setSelection(NumberedTag.COLORS.indexOf(app.tagColor).coerceAtLeast(0))
        AlertDialog.Builder(this)
            .setTitle(R.string.type_number)
            .setView(view)
            .setPositiveButton(action) { _, _ ->
                val chip = TagParser.parse(number.value())?.number
                val key = chip ?: NumberedTag.key(NumberedTag.COLORS[color.selectedItemPosition], number.value())
                if (chip == null) app.tagColor = NumberedTag.COLORS[color.selectedItemPosition]
                if (key == null) toast(R.string.invalid_number) else onKey(key)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Pede um brinco, marca de fogo ou chip. */
    protected fun askAnimal(title: Int, action: Int, onText: (String) -> Unit) {
        val number = newField().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setHint(R.string.animal_hint)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(framed(number))
            .setPositiveButton(action) { _, _ -> if (number.value().isNotEmpty()) onText(number.value()) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- troca de brinco

    /** [onScreen] é o animal que está na tela, se houver: o mais provável. */
    protected fun swapTag(onScreen: Animal?) {
        if (onScreen == null) return typeForSwap()
        AlertDialog.Builder(this)
            .setTitle(R.string.swap_of_whom)
            .setItems(arrayOf(getString(R.string.on_screen, onScreen.label.oneLine), getString(R.string.type_other))) { _, i ->
                if (i == 0) askWhy(onScreen) else typeForSwap()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun typeForSwap() = askAnimal(R.string.swap_of_whom, R.string.find) { text ->
        val found = app.herd.find(text)
        if (found.isEmpty()) toast(R.string.animal_not_found) else pickAnimal(found, ::askWhy)
    }

    private fun askWhy(animal: Animal) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.swap_why, animal.label.oneLine))
            .setItems(arrayOf(getString(R.string.lost), getString(R.string.damaged))) { _, i ->
                app.startSwap(animal, if (i == 0) HandlingRules.LOST else HandlingRules.DAMAGED)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** O rodapé enquanto se espera o brinco novo, ou logo depois da troca. Devolve false se não é o caso. */
    protected fun showSwap(): Boolean {
        if (app.swapping != null) {
            button(sideAction, R.string.cancel) { app.clearLastScan(); refresh() }
            optionAction.visibility = View.GONE
            button(mainAction, R.string.type_number) { askTag(R.string.swap_tag, app::type) }
            return true
        }
        if (app.swapped == null) return false
        button(sideAction, R.string.undo) {
            try { app.undoSwap() } catch (e: HandlingRefused) { toast(e.message.orEmpty()) }
        }
        optionAction.visibility = View.GONE
        button(mainAction, R.string.done) { app.clearLastScan(); refresh() }
        return true
    }

    protected fun button(button: Button, text: Int, action: () -> Unit) {
        button.visibility = View.VISIBLE
        button.setText(text)
        button.setOnClickListener { if (notDoubleTap()) action() }
    }

    private var tappedAt = -1_000L

    /** O segundo toque de um toque duplo abriria duas janelas iguais, e a de baixo ficaria valendo depois da primeira. */
    protected fun notDoubleTap(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        return (now - tappedAt !in 1..400).also { if (it) tappedAt = now }
    }

    protected fun findAnimal() = askAnimal(R.string.find_animal, R.string.find) { text ->
        val found = app.herd.find(text)
        if (found.isEmpty()) toast(R.string.animal_not_found) else pickAnimal(found, ::showAnimal)
    }

    /** O mesmo número pode existir em brincos de cores diferentes. */
    protected fun pickAnimal(found: List<Animal>, onPick: (Animal) -> Unit) {
        if (found.size == 1) return onPick(found.single())
        val labels = found.map { "${it.label.oneLine} · ${app.herd.describe(it)}" }
        AlertDialog.Builder(this)
            .setItems(labels.toTypedArray()) { _, i -> onPick(found[i]) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    protected fun showAnimal(animal: Animal) = openSheet(Sheet.OfAnimal(animal.id))

    private fun editProfile(animal: Animal) {
        val form = Form(this)
        val sexes = listOf("", Profile.FEMALE, Profile.MALE)
        val category = form.text(R.string.category, animal.category, Profile.CATEGORIES)
        val sex = form.list(R.string.sex, sexes.map { Profile.sexName(it).ifEmpty { getString(R.string.unknown) } }, sexes.indexOf(animal.sex).coerceAtLeast(0))
        val birth = form.text(R.string.birth, animal.birth, hint = R.string.birth_hint)
        val breed = form.text(R.string.breed, animal.breed)
        val brand = if (animal.brand.isEmpty()) form.text(R.string.fire_brand) else null
        form.show(getString(R.string.edit_profile_of, animal.label.oneLine), R.string.save) {
            app.herd.saveProfile(
                animal, Profile(category.value(), sexes[sex.selectedItemPosition], birth.value(), breed.value(), brand?.value().orEmpty()),
                System.currentTimeMillis()
            )
            refresh()
        }
    }

    // --- conexão

    override fun onConnectionChanged() {
        deviceDialog?.refresh()
        val battery = app.battery
        nameDevice(connectButton, R.string.device_reader, when {
            app.readerDropped -> getString(R.string.device_dropped_short)
            app.connectionState == ConnectionState.DISCONNECTED -> getString(R.string.device_off_short)
            app.connectionState == ConnectionState.CONNECTING -> getString(R.string.device_searching_short)
            battery == null -> getString(R.string.device_on)
            battery <= LOW_BATTERY -> getString(R.string.status_low_battery, battery)
            else -> getString(R.string.device_on_percent, battery)
        })
        paintDevices()
    }

    /** O nome do aparelho e, embaixo, como ele está. O tamanho não segue a letra do Android: são sempre dois botões numa linha. */
    private fun nameDevice(button: Button, name: Int, state: String) {
        val title = getString(name)
        button.text = SpannableString("$title\n$state").apply {
            setSpan(AbsoluteSizeSpan(15, true), 0, title.length, 0)
            setSpan(AbsoluteSizeSpan(13, true), title.length, length, 0)
        }
        button.contentDescription = getString(R.string.device_button, title, state)
    }

    /** Os dois iguais: letra viva quando ligados, com a letra apagada quando desligados. */
    private fun paintDevices() {
        // Amarelo quando o bastão caiu sozinho ou está quase sem bateria: é o que mais para o trabalho no curral.
        val alert = app.readerDropped || (app.battery ?: 100) <= LOW_BATTERY
        if (alert && tone.isLight) paintPill(connectButton, true, Tone.REPEATED.text, Tone.REPEATED.background) // no fundo amarelo, invertida
        else if (alert) paintPill(connectButton, true, Tone.REPEATED.background, Tone.REPEATED.text)
        else paintPill(connectButton, true, tone.card, if (app.connectionState == ConnectionState.CONNECTED) tone.text else tone.soft)
        paintPill(scaleButton, true, tone.card, if (app.scale.state == ConnectionState.CONNECTED) tone.text else tone.soft)
        for (b in listOf(connectButton, scaleButton)) b.compoundDrawableTintList = b.textColors
    }

    // --- balança

    /** Mostra a balança e a liga, se esta tela pesa agora. */
    private fun wakeScale() {
        if (weighing || app.scale.held) app.scale.arrive() else app.scale.depart()
        onScale()
    }

    override fun onScale() {
        deviceDialog?.refresh()
        proposeFormat()
        val box = findViewById<View>(R.id.scale)
        box.visibility = if (weighing) View.VISIBLE else View.GONE
        makeRoomForScale(box)
        val scale = app.scale
        val now = scale.platform.now
        val state = scaleState()
        nameDevice(scaleButton, R.string.scale, when {
            scale.state == ConnectionState.DISCONNECTED -> getString(R.string.scale_off_short)
            scale.state == ConnectionState.CONNECTING -> getString(R.string.device_searching_short)
            // Na tela que pesa, o peso já está na faixa grande.
            now == null || weighing -> getString(R.string.scale_on_short)
            else -> getString(R.string.in_kg, SaleWeight.show(now.kg))
        })
        paintDevices()
        if (!weighing) return
        val firm = scale.platform.firm != null
        findViewById<TextView>(R.id.scale_state).setText(state)
        findViewById<TextView>(R.id.scale_kg).text = now?.let { getString(R.string.in_kg, SaleWeight.show(it.kg)) }.orEmpty()
        val good = firm && tone != Tone.OK
        box.background = roundedButton(if (good) Tone.OK.background else tone.card, dp(18).toFloat())
        val color = if (good) Tone.OK.text else tone.text
        for (id in intArrayOf(R.id.scale_state, R.id.scale_kg)) findViewById<TextView>(id).setTextColor(color)
        box.setOnClickListener { showScaleMenu() }
    }

    /** O que dizer da balança agora. */
    private fun scaleState(): Int {
        val scale = app.scale
        return when {
            scale.state == ConnectionState.DISCONNECTED -> R.string.scale_off_strip
            scale.state == ConnectionState.CONNECTING -> R.string.scale_searching
            scale.isUnknown -> R.string.scale_unknown
            scale.platform.now == null -> R.string.scale_silent
            scale.platform.isEmpty -> R.string.scale_empty
            app.confirming?.weight != null -> R.string.scale_confirm
            scale.platform.used -> R.string.scale_used
            scale.platform.firm != null -> R.string.scale_firm
            else -> R.string.scale_moving
        }
    }

    /** Em tela baixa, a faixa da balança encolhe e a lista cede lugar ao painel, que é o que se lê de longe. */
    private fun makeRoomForScale(box: View) {
        val low = weighing && resources.configuration.screenHeightDp < LOW_SCREEN_DP
        box.layoutParams = box.layoutParams.apply { height = dp(if (low) 44 else 60) }
        findViewById<TextView>(R.id.scale_kg).textSize = if (low) 24f else 30f
        findViewById<TextView>(R.id.scale_state).textSize = if (low) 15f else 17f
        val list = findViewById<View>(R.id.list)
        list.layoutParams = (list.layoutParams as LinearLayout.LayoutParams).apply { weight = if (low) 1.5f else 4f }
    }

    /** O cartão da balança, no botão dela e na faixa das telas que pesam. */
    private fun showScaleMenu() {
        val scale = app.scale
        val off = scale.state == ConnectionState.DISCONNECTED
        showDevice(R.string.scale, ::scaleRows, listOfNotNull(
            (R.string.device_connect to { if (!scale.reconnect()) chooseReader(scale = true) }).takeIf { off },
            (R.string.weigh_again to { app.weighAgain() }).takeIf { weighing && scale.platform.used },
            (R.string.scale_forget to scale::forget).takeIf { scale.learned },
            (R.string.scale_other to { chooseReader(scale = true) }).takeIf { scale.remembered },
            (R.string.scale_record to ::showScaleRecord).takeIf { scale.record().isNotEmpty() },
            ((if (scale.state == ConnectionState.CONNECTING) R.string.device_stop else R.string.disconnect) to scale::disconnect).takeIf { !off }
        ), scale::askSignal)
    }

    private fun scaleRows(): List<DeviceRow> {
        val scale = app.scale
        val on = scale.state == ConnectionState.CONNECTED
        val state = when {
            scale.state == ConnectionState.DISCONNECTED -> R.string.scale_off_short
            !on -> R.string.device_searching
            scale.isUnknown -> R.string.scale_learning_short
            else -> scaleState()
        }
        return listOfNotNull(
            DeviceRow(R.string.device_state, getString(state)),
            scale.platform.now?.let { DeviceRow(R.string.device_weight, getString(R.string.in_kg, SaleWeight.show(it.kg))) },
            batteryRow(scale.battery).takeIf { on },
            signalRow(scale.signal).takeIf { on }
        )
    }

    private var formatDialog: AlertDialog? = null

    /** Os pesos digitados explicaram o que a balança manda: a pessoa decide se eles passam a entrar sozinhos. */
    private fun proposeFormat() {
        if (app.scale.proposal == null) {
            formatDialog?.dismiss()
            formatDialog = null
            return
        }
        if (formatDialog != null || !weighing || isFinishing) return
        val proof = app.scale.proof.joinToString("\n") { getString(R.string.in_kg, SaleWeight.show(java.math.BigDecimal.valueOf(it))) }
        formatDialog = AlertDialog.Builder(this)
            .setTitle(R.string.scale_learned)
            .setMessage(getString(R.string.scale_learned_ask, proof))
            .setCancelable(false)
            .setPositiveButton(R.string.scale_learned_yes) { _, _ -> app.scale.accept() }
            .setNegativeButton(R.string.scale_learned_no) { _, _ -> app.scale.refuse() }
            .show()
    }

    /** O que a balança mandou, para descobrir o formato dela. */
    protected fun showScaleRecord() {
        val text = app.scale.record()
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.scale_record)
            .setMessage(text.ifEmpty { getString(R.string.scale_record_empty) })
            .setNegativeButton(R.string.close, null)
        if (text.isNotEmpty()) dialog.setPositiveButton(R.string.share) { _, _ -> sendText(text) }
        dialog.show()
    }

    // --- confirmação antes de gravar

    protected fun confirmMenu(menu: Menu) {
        menu.add(R.string.confirm_entries).setCheckable(true).setChecked(app.confirmEntries).setOnMenuItemClickListener {
            app.confirmEntries = !app.confirmEntries
            toast(if (app.confirmEntries) R.string.confirm_on else R.string.confirm_off)
            true
        }
    }

    /** Com a confirmação ligada, põe a pergunta na tela e nos botões do rodapé. Devolve false se não há o que confirmar. */
    protected fun showConfirming(): Boolean {
        val asked = app.confirming
        if (asked !== confirmOf) closeConfirming()
        if (asked == null) return false
        button(sideAction, R.string.confirm_no, app::confirmNo.andRefresh())
        optionAction.visibility = View.GONE
        button(mainAction, R.string.confirm_yes, app::confirmYes)
        if (confirmDialog == null) {
            confirmOf = asked
            // Fechada pelo botão Voltar, a pergunta continua nos botões do rodapé.
            confirmDialog = AlertDialog.Builder(this)
                .setTitle(asked.label.oneLine)
                .setMessage(asked.lines)
                .setPositiveButton(R.string.confirm_yes) { _, _ -> if (app.confirming === asked) app.confirmYes() }
                .setNegativeButton(R.string.confirm_no) { _, _ -> if (app.confirming === asked) app::confirmNo.andRefresh()() }
                .show()
        }
        return true
    }

    private fun (() -> Unit).andRefresh(): () -> Unit = { this(); refresh() }

    private fun closeConfirming() {
        confirmDialog?.dismiss()
        confirmDialog = null
        confirmOf = null
    }

    override fun onUnsupportedReader() = toast(R.string.unsupported_reader)

    override fun onClockSet(time: Calendar?) {
        if (time == null) return toast(R.string.clock_failed)
        AlertDialog.Builder(this)
            .setTitle(R.string.clock_done)
            .setMessage(SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale("pt", "BR")).format(time.time))
            .setPositiveButton(R.string.close, null)
            .show()
    }

    protected fun setClock() {
        if (!app.setClock()) toast(R.string.clock_unavailable)
    }

    // --- leituras guardadas no bastão

    /** Conta o que há na memória do bastão e pergunta antes de apagar. As mesmas etapas do programa do computador. */
    protected fun eraseReader() {
        if (!app.readerHasCommands) return toast(R.string.erase_unavailable)
        app.countStored { count ->
            when {
                app.listener !== this -> Unit // a pessoa já saiu desta tela
                count == null -> toast(R.string.erase_no_answer)
                count == 0L -> toast(R.string.erase_empty)
                else -> confirmErase(count)
            }
        }
    }

    private fun confirmErase(count: Long) {
        val quantity = count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        AlertDialog.Builder(this)
            .setTitle(resources.getQuantityString(R.plurals.erase_title, quantity, quantity))
            .setMessage(R.string.erase_warning)
            .setPositiveButton(resources.getQuantityString(R.plurals.erase_confirm, quantity, quantity)) { _, _ ->
                app.eraseStored(count, ::eraseDone)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
            .getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Tone.ERROR.background)
    }

    private fun eraseDone(result: EraseResult) {
        when (result) {
            EraseResult.Erased -> toast(R.string.erase_done)
            EraseResult.NotSent -> toast(R.string.erase_no_answer)
            EraseResult.Unconfirmed -> toast(R.string.erase_unconfirmed)
            is EraseResult.Remaining -> toast(getString(R.string.erase_remaining, result.count))
            is EraseResult.Changed -> when {
                result.count == 0L -> toast(R.string.erase_empty)
                app.listener === this -> confirmErase(result.count)
            }
        }
    }

    private val bluetoothPermissions = if (Build.VERSION.SDK_INT >= 31) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        // Até o Android 11, o sistema só mostra aparelhos Bluetooth LE com a permissão de localização.
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    @SuppressLint("MissingPermission")
    /** Procura o bastão ou, com [scale], a balança. */
    private fun chooseReader(scale: Boolean = false) {
        if (bluetoothPermissions.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
            requestPermissions(bluetoothPermissions, if (scale) REQUEST_SCALE else REQUEST_BLUETOOTH)
            return
        }
        val bluetooth = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (bluetooth == null) {
            toast(R.string.no_bluetooth)
            return
        }
        if (!bluetooth.isEnabled) {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), if (scale) REQUEST_ENABLE_SCALE else REQUEST_ENABLE)
            return
        }

        var readers = emptyList<FoundReader>()
        val names = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1)
        val search = ReaderSearch(bluetooth, if (scale) ReaderSearch::looksLikeScale else ReaderSearch::looksLikeReader, if (scale) getString(R.string.nameless) else null) { all ->
            // O que já está ligado como balança não aparece como bastão.
            val found = if (scale) all else all.filterNot { app.scale.isScale(it.device.address) }
            readers = found
            names.clear()
            names.addAll(found.map { if (it.likelyReader) getString(if (scale) R.string.likely_scale else R.string.likely_reader, it.name) else it.name })
        }
        searchDialog?.dismiss()
        searchDialog = AlertDialog.Builder(this)
            .setTitle(if (scale) R.string.searching_scale else R.string.searching)
            .setAdapter(names) { _, i -> if (scale) app.scale.connect(readers[i]) else app.connect(readers[i]) }
            .setNeutralButton(R.string.bluetooth_settings) { _, _ -> openBluetoothSettings() }
            .setNegativeButton(R.string.cancel, null)
            .setOnDismissListener { search.stop() }
            .show()
        search.start()
    }

    // --- troca direta com o computador

    private val syncPermissions = if (Build.VERSION.SDK_INT >= 31) {
        arrayOf(Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        emptyArray()
    }

    /** Mostra o código e espera o computador. Primeiro o celular manda, depois recebe. */
    protected fun syncByBluetooth() {
        if (syncPermissions.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
            requestPermissions(syncPermissions, REQUEST_SYNC)
            return
        }
        val bluetooth = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (bluetooth == null) return toast(R.string.no_bluetooth)
        if (!bluetooth.isEnabled) {
            @Suppress("DEPRECATION", "MissingPermission")
            startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQUEST_ENABLE_SYNC)
            return
        }
        if (app.herd.openCounting() != null) return toast(R.string.sync_open_count)
        if (app.handlings.open() != null) return toast(R.string.sync_open_handling)
        if (app.sales.open() != null) return toast(R.string.sync_open_sale)
        withSessionsFinished(::openSync)
    }

    private fun openSync() {
        val code = "%04d".format(Locale.ROOT, SecureRandom().nextInt(10_000))
        val view = layoutInflater.inflate(R.layout.dialog_sync, null)
        val status = view.findViewById<TextView>(R.id.sync_status)
        view.findViewById<TextView>(R.id.sync_code).text = code
        // Girar a tela fecharia a janela no meio da troca.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.sync)
            .setView(view)
            .setCancelable(false)
            .setPositiveButton(R.string.allow, null)
            .setNegativeButton(R.string.cancel, null)
            .show()
        val allow = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        allow.visibility = View.GONE

        fun close(notice: Notice?) {
            syncLink?.close()
            syncLink = null
            dialog.dismiss()
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            notice?.let(app::show)
            refresh()
        }

        var received: Notice? = null
        var canceled = false
        val host = object : ComputerSync.Host {
            override fun askPermission() {
                status.setText(R.string.sync_ask)
                allow.visibility = View.VISIBLE
            }

            override fun fileForComputer() = this@ReaderActivity.fileForComputer(evenIfEmpty = true)!!

            override fun receive(file: String): String? {
                val notice = takeFile(file)
                received = notice
                return if (notice.tone == Tone.ERROR) notice.detail else null
            }

            override fun onProgress(percent: Int) {
                status.text = getString(R.string.sync_progress, percent)
            }

            override fun onFinished(result: SyncResult) = close(
                when {
                    canceled -> null
                    result == SyncResult.Done -> received?.copy(phrase = getString(R.string.sync_done))
                    received != null -> received
                    result is SyncResult.Corrupted -> refusal(R.string.sync_failed, R.string.corrupted, result.reason)
                    result is SyncResult.Refused -> refusal(R.string.sync_failed, R.string.file_refused, result.reason)
                    else -> refusal(R.string.sync_failed, R.string.sync_dropped, getString(R.string.sync_try_again))
                }
            )
        }
        val link = ComputerLink(applicationContext, code, host) {
            close(null)
            toast(R.string.sync_unavailable)
        }
        syncLink = link
        allow.setOnClickListener {
            allow.visibility = View.GONE
            status.text = getString(R.string.sync_progress, 0)
            link.allow()
        }
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            canceled = true
            link.cancel()
        }
        link.open()
    }

    private fun openBluetoothSettings() {
        try {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        if (results.isEmpty()) return
        val granted = results.all { it == PackageManager.PERMISSION_GRANTED }
        when (code) {
            REQUEST_BLUETOOTH -> if (granted) chooseReader() else toast(R.string.permission_needed)
            REQUEST_SCALE -> if (granted) chooseReader(scale = true) else toast(R.string.scale_permission)
            REQUEST_SYNC -> if (granted) syncByBluetooth() else toast(R.string.sync_permission_needed)
        }
    }

    // --- arquivos

    /** Direto por Bluetooth, que também traz o que há de novo no computador, ou por um arquivo. */
    /**
     * Um lugar só para tudo o que sai do celular ou entra nele: o que falta enviar, quando foi a última troca,
     * sincronizar, mandar e receber arquivo e guardar a cópia de segurança.
     */
    protected fun sendToComputer() {
        val dp = resources.displayMetrics.density
        val pad = (20 * dp).toInt()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        box.addView(TextView(this).apply { text = pendingText(); textSize = 16f; setPadding(0, 0, 0, pad / 2) })
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.exchange_title)
            .setView(box)
            .setNegativeButton(R.string.close, null)
            .create()
        val ways = listOf(
            R.string.sync to ::syncByBluetooth, R.string.transfer to ::sendFile,
            R.string.receive to ::chooseComputerFile, R.string.save_file to ::saveFile,
        )
        for ((title, action) in ways) box.addView(Button(this).apply {
            setText(title)
            isAllCaps = false
            textSize = 16f
            minHeight = (56 * dp).toInt()
            setOnClickListener { dialog.dismiss(); action() }
        })
        dialog.show()
    }

    /** O que o computador ainda não recebeu, sem marcar nada como enviado: "2 manejos", "1 contagem". */
    protected fun pendingParts(): List<String> {
        val jobs = app.handlings.toSend().map { it.job.ifEmpty { it.key } }.distinct().size
        return listOf(
            R.plurals.pending_handlings to jobs,
            R.plurals.pending_sales to app.sales.toSend().size,
            R.plurals.pending_weighings to app.weighings.toSend().size,
            R.plurals.pending_countings to app.herd.countingsToSend().size,
            R.plurals.pending_sessions to app.stock.sessionsToSend().size,
            R.plurals.pending_points to app.points.toSend().size,
            R.plurals.pending_edits to app.herd.edits().size + app.stock.edits().size,
        ).filter { it.second > 0 }.map { (text, n) -> resources.getQuantityString(text, n, n) }
    }

    /** O que falta enviar e a hora da última troca. */
    private fun pendingText(): String {
        val waiting = pendingParts()
        val last = app.exchangedAt
        return listOf(
            if (waiting.isEmpty()) getString(R.string.pending_nothing) else getString(R.string.pending_some, waiting.joinToString(", ")),
            if (last == 0L) getString(R.string.exchange_never)
            else getString(R.string.exchange_last, SimpleDateFormat("dd/MM 'às' HH:mm", Locale("pt", "BR")).format(Date(last))),
        ).joinToString("\n")
    }

    protected fun chooseComputerFile() {
        // Qualquer tipo: cada aplicativo dá um tipo diferente a um arquivo .json.
        val open = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(open, REQUEST_RECEIVE)
        } catch (_: ActivityNotFoundException) {
            toast(R.string.receive_wrong_file)
        }
    }

    /** A resposta toma a tela, como na página Celular do programa do computador. */
    protected fun receiveFile(uri: Uri) {
        if (app.herd.openCounting() != null) return toast(R.string.receive_open_count)
        if (app.handlings.open() != null) return toast(R.string.receive_open_handling)
        if (app.sales.open() != null) return toast(R.string.receive_open_sale)
        val text = try {
            contentResolver.openInputStream(uri)?.use { it.readFile() }?.decodeToString()
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
        app.show(if (text == null) refusal(R.string.receive_unreadable) else takeFile(text))
        refresh()
    }

    /** Confere e grava o que veio do computador, por arquivo ou por Bluetooth. Devolve o que mostrar. */
    private fun takeFile(text: String): Notice {
        val file = try {
            ComputerFile.parse(text)
        } catch (e: RejectedFile) {
            return when (e.problem) {
                FileProblem.NOT_OURS -> refusal(R.string.receive_wrong_file)
                FileProblem.OLD_PROGRAM -> refusal(R.string.receive_old_program)
                FileProblem.NEWER_PROGRAM -> refusal(R.string.receive_newer_program)
                FileProblem.CORRUPTED -> refusal(R.string.receive_corrupted, R.string.corrupted)
            }
        }
        app.receive(file)
        app.exchangedAt = System.currentTimeMillis()
        if (file.divergences > 0) return Notice(
            Tone.REPEATED, getString(R.string.file_checked),
            resources.getQuantityString(R.plurals.divergences, file.divergences, file.divergences), getString(R.string.choose_on_computer)
        )
        val total = file.herd.animals.count { it.status == Animal.IN_HERD }
        val animals = resources.getQuantityString(R.plurals.animals, total, total)
        val inStock = file.tags.count { it.status == TagStatus.IN_STOCK }
        val tags = resources.getQuantityString(R.plurals.tags_in_stock, inStock, inStock)
        val (title, rest) = if (total > 0) animals to tags else tags to animals
        return Notice(Tone.OK, getString(R.string.file_checked), title, getString(R.string.and_more, rest))
    }

    private fun refusal(reason: Int, title: Int = R.string.file_refused) =
        refusal(R.string.file_did_not_enter, title, getString(reason))

    private fun refusal(phrase: Int, title: Int, reason: String) =
        Notice(Tone.ERROR, getString(phrase), getString(title), reason)

    /** O que o computador ainda não confirmou que recebeu. Nulo se não há nada. */
    /** Nada feito aqui espera o computador: nem listas prontas nem correções. */
    private fun nothingToSend() = pendingParts().isEmpty() && app.handlings.lists.toSend().let { it.first.isEmpty() && it.second.isEmpty() }

    private fun fileForComputer(evenIfEmpty: Boolean = false): String? {
        val sessions = app.stock.sessionsToSend()
        val edits = app.stock.edits()
        val countings = app.herd.countingsToSend()
        val handlings = app.handlings.toSend()
        val profiles = app.herd.edits().mapNotNull { (id, edit) -> app.herd.animal(id)?.let { it to edit } }
        val lists = app.handlings.lists.toSend()
        val points = app.points.toSend()
        val sales = app.sales.toSend()
        val weighings = app.weighings.toSend()
        if (!evenIfEmpty && listOf(sessions, edits, countings, handlings, profiles, lists.first, lists.second, points, sales, weighings).all { it.isEmpty() }) return null
        // Antes de sair: se a confirmação se perder, uma sessão que já chegou lá não pode ser continuada aqui.
        app.stock.markSent(sessions)
        app.handlings.markSent(handlings)
        app.points.markSent(points)
        app.sales.markSent(sales)
        app.weighings.markSent(weighings)
        return TransferFile.forComputer(
            sessions.map { it to app.stock.readings(it.id) }, edits, countings.map { it to app.herd.items(it.id) },
            System.currentTimeMillis(), handlings.map { it to app.handlings.items(it.id) }, profiles, lists, points,
            sales.map { it to app.sales.items(it.id) }, weighings.map { it to app.weighings.items(it.id) }
        )
    }

    /** Só sessão finalizada vai para o computador: pergunta antes de fechar a que está em andamento. */
    private fun withSessionsFinished(then: () -> Unit) {
        val open = app.stock.openSessions()
        if (open.isEmpty()) return then()
        val names = open.reversed().joinToString(" e ") { getString(it.mode.title) }
        confirm(getString(R.string.finish_and_send, names), R.string.finish_and_send_yes) {
            open.forEach { app.stock.finish(it, System.currentTimeMillis()) }
            app.clearLastScan()
            refresh()
            then()
        }
    }

    protected fun confirm(question: String, action: Int, onYes: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(question)
            .setPositiveButton(action) { _, _ -> onYes() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun fileName(extension: String) =
        SimpleDateFormat("'bastao-'yyyy-MM-dd-HHmm", Locale.US).format(Date()) + extension

    protected fun sendFile() = withSessionsFinished {
        val text = fileForComputer() ?: return@withSessionsFinished toast(R.string.nothing_to_export)
        // text/plain, e não application/json: o Bluetooth do Android só aceita alguns tipos de arquivo.
        shareFile(fileName(".json"), "text/plain", text)
        refresh()
    }

    protected fun sendSpreadsheet() {
        val sessions = Mode.entries.filter { it.hasSessions }.flatMap(app.stock::finishedSessions) + app.stock.openSessions()
        if (sessions.isEmpty()) return toast(R.string.nothing_to_export)
        val rows = sessions.sortedBy { it.startedAt }.map { it to app.stock.readings(it.id) }
        val infos = app.stock.infos()
        shareFile(fileName(".csv"), "text/plain", TransferFile.spreadsheet(rows) { infos[it] ?: TagInfo() })
    }

    /** Abre a lista do Android: Bluetooth, WhatsApp, e-mail, Drive... */
    private fun shareFile(name: String, type: String, text: String) {
        val file = File(cacheDir, "transferencia/$name")
        try {
            file.parentFile?.run { deleteRecursively(); mkdirs() }
            file.writeText(text)
        } catch (_: IOException) {
            return toast(R.string.save_failed)
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.arquivos", file)
        val send = Intent(Intent.ACTION_SEND).setType(type)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        startActivity(Intent.createChooser(send, getString(R.string.transfer)))
    }

    protected fun saveFile() = withSessionsFinished {
        if (nothingToSend()) return@withSessionsFinished toast(R.string.nothing_to_export)
        val create = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, fileName(".json"))
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(create, REQUEST_SAVE)
        } catch (_: ActivityNotFoundException) {
            toast(R.string.save_failed)
        }
    }

    private fun writeTo(uri: Uri) {
        try {
            val out = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("sem acesso")
            val text = fileForComputer()
            out.use { it.write(text.orEmpty().toByteArray()) }
            toast(if (text == null) R.string.nothing_to_export else R.string.saved)
        } catch (_: IOException) {
            toast(R.string.save_failed)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            REQUEST_ENABLE -> chooseReader()
            REQUEST_ENABLE_SCALE -> chooseReader(scale = true)
            REQUEST_ENABLE_SYNC -> syncByBluetooth()
            REQUEST_SAVE -> data?.data?.let(::writeTo)
            REQUEST_RECEIVE -> data?.data?.let(::receiveFile)
        }
    }

    protected fun sendText(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, null))
    }

    protected fun showRawLines() {
        val text = app.rawLines.joinToString("\n").ifEmpty { getString(R.string.no_raw) }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.raw_title)
            .setMessage(text)
            .setNegativeButton(R.string.close, null)
        if (app.rawLines.isNotEmpty()) dialog.setPositiveButton(R.string.share) { _, _ -> sendText(text) }
        dialog.show()
    }

    /** O nome da tarefa, como na aba. */
    protected val Mode.title: Int
        get() = when (this) {
            Mode.ENTRY -> R.string.mode_entry
            Mode.EXIT -> R.string.mode_exit
            Mode.CHECK -> R.string.mode_check
            Mode.TAGS -> R.string.mode_tags
            Mode.COUNTING -> R.string.mode_counting
            Mode.HANDLING -> R.string.mode_handling
            Mode.SELLING -> R.string.mode_selling
            Mode.ONLY_WEIGHING -> R.string.mode_only_weighing
            Mode.ANIMALS -> R.string.mode_animals
            Mode.POINTS -> R.string.mode_points
            Mode.HOME -> R.string.mode_home
        }

    protected fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    protected fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private companion object {
        const val LOW_BATTERY = 20
        const val LOW_SCREEN_DP = 640
        val TABS = listOf(
            R.id.mode_home to Mode.HOME, R.id.mode_entry to Mode.ENTRY, R.id.mode_exit to Mode.EXIT, R.id.mode_check to Mode.CHECK,
            R.id.mode_tags to Mode.TAGS, R.id.mode_counting to Mode.COUNTING, R.id.mode_handling to Mode.HANDLING,
            R.id.mode_selling to Mode.SELLING, R.id.mode_only_weighing to Mode.ONLY_WEIGHING, R.id.mode_animals to Mode.ANIMALS, R.id.mode_points to Mode.POINTS
        )
        const val MIN_TAB_TEXT_DP = 11
        const val LONG_PHRASE = 34 // letras: menor que isso cabe em duas linhas grandes
        const val TYPING_PAUSE = 2000L // milésimos
        const val REQUEST_BLUETOOTH = 1
        const val REQUEST_SAVE = 2
        const val SHEETS = "sheets"
        const val REQUEST_ENABLE = 3
        const val REQUEST_RECEIVE = 4
        const val REQUEST_SYNC = 5
        const val REQUEST_ENABLE_SYNC = 6
        const val REQUEST_SCALE = 7
        const val REQUEST_ENABLE_SCALE = 8
    }
}
