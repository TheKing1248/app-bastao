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
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.text.InputType
import android.view.KeyEvent
import android.view.Menu
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** O que as telas de Leitura e de Contagem têm em comum: bastão, painel, teclado e troca de arquivos. */
abstract class ReaderActivity : Activity(), BastaoApp.Listener {

    protected val app get() = application as BastaoApp
    protected abstract val mode: Mode

    protected abstract val idleTone: Tone
    protected val cards by lazy { CardAdapter(layoutInflater) }

    private lateinit var root: View
    private lateinit var foot: View
    private lateinit var connectButton: Button
    protected lateinit var panel: View
        private set
    private lateinit var phrase: TextView
    private lateinit var prefix: TextView
    private lateinit var lastTag: TextView
    private var tone = Tone.READING
    private var shown: Scan? = null
    private lateinit var lastInfo: TextView
    private lateinit var count: TextView
    private lateinit var countLabel: TextView
    protected lateinit var sideAction: Button
        private set
    protected lateinit var mainAction: Button
        private set
    private var searchDialog: AlertDialog? = null

    /** O que um bastão em modo teclado (HID) já digitou; Enter termina a leitura. */
    private val typed = StringBuilder()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        root = findViewById(R.id.root)
        foot = findViewById(R.id.foot)
        connectButton = findViewById(R.id.connect)
        panel = findViewById(R.id.panel)
        phrase = findViewById(R.id.phrase)
        prefix = findViewById(R.id.prefix)
        lastTag = findViewById(R.id.last_tag)
        lastInfo = findViewById(R.id.last_info)
        count = findViewById(R.id.count)
        countLabel = findViewById(R.id.count_label)
        sideAction = findViewById(R.id.side_action)
        mainAction = findViewById(R.id.main_action)
        findViewById<ListView>(R.id.list).adapter = cards

        // A cor vai até as bordas do celular; o conteúdo fica fora das barras do sistema.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val footPadding = foot.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, 0)
            foot.setPadding(foot.paddingLeft, foot.paddingTop, foot.paddingRight, footPadding + bars.bottom)
            insets
        }

        connectButton.setOnClickListener {
            when (app.connectionState) {
                ConnectionState.DISCONNECTED -> chooseReader()
                ConnectionState.CONNECTING -> app.disconnect()
                ConnectionState.CONNECTED -> showReaderMenu()
            }
        }
        bindTab(R.id.mode_reading, Mode.READING, MainActivity::class.java)
        bindTab(R.id.mode_counting, Mode.COUNTING, CountActivity::class.java)
        findViewById<View>(R.id.more).setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply { fillMenu(menu); show() }
        }
    }

    private fun showReaderMenu() {
        PopupMenu(this, connectButton).apply {
            menu.item(R.string.set_clock, ::setClock)
            menu.item(R.string.disconnect, app::disconnect)
            show()
        }
    }

    private fun bindTab(id: Int, target: Mode, screen: Class<out Activity>) {
        findViewById<View>(id).apply {
            isSelected = target == mode
            setOnClickListener {
                if (target == mode) return@setOnClickListener
                startActivity(
                    Intent(this@ReaderActivity, screen)
                        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.mode = mode
        app.listener = this
        refresh()
        onConnectionChanged()
    }

    override fun onStop() {
        searchDialog?.dismiss() // encerra a busca, que gasta bateria
        searchDialog = null
        if (app.listener === this) app.listener = null
        super.onStop()
    }

    /** Mostra de novo tudo o que está no banco. */
    protected abstract fun refresh()

    protected abstract fun fillMenu(menu: Menu)

    protected fun Menu.item(title: Int, action: () -> Unit) {
        add(title).setOnMenuItemClickListener { action(); true }
    }

    // --- leituras

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val char = event.unicodeChar.toChar()
        val ends = event.keyCode == KeyEvent.KEYCODE_ENTER && typed.isNotEmpty()
        if (!ends && (char <= ' ' && typed.isEmpty() || char < ' ')) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (ends) {
                val line = typed.toString()
                // Limpa só depois do ACTION_UP, para o Enter não acionar um botão.
                app.receive(line)
            } else {
                typed.append(char)
            }
        } else if (ends && event.action == KeyEvent.ACTION_UP) {
            typed.setLength(0)
        }
        return true
    }

    override fun onScan(scan: Scan) {
        refresh()
        val good = scan.result == ScanResult.ADDED || scan.result == ScanResult.COUNTED
        vibrate(if (good) longArrayOf(0, 80) else longArrayOf(0, 200, 120, 200))
    }

    /** O número grande no canto: quantos já foram. */
    protected fun showCount(number: String, label: String) {
        count.text = number
        countLabel.text = label
    }

    /** A tela inteira muda de cor, para dar para ver de longe. Cores e frases são as do programa do computador. */
    protected fun showPanel(idle: Int) {
        val scan = app.lastScan
        app.notice?.let { return showNotice(it) }
        val (scanTone, message) = when (scan?.result) {
            null -> idleTone to null
            ScanResult.ADDED -> Tone.OK to R.string.scan_added
            ScanResult.DUPLICATE -> Tone.REPEATED to R.string.scan_duplicate
            ScanResult.CORRUPTED -> Tone.ERROR to R.string.scan_corrupted
            ScanResult.UNRECOGNIZED -> Tone.ERROR to R.string.scan_unrecognized
            ScanResult.COUNTED -> Tone.OK to R.string.scan_counted
            ScanResult.OTHER_LOT -> Tone.REPEATED to R.string.scan_other_lot
            ScanResult.OTHER_FARM -> Tone.REPEATED to R.string.scan_other_farm
            ScanResult.NO_ANIMAL -> Tone.ERROR to R.string.scan_no_animal
            ScanResult.ALREADY_COUNTED -> Tone.REPEATED to R.string.scan_already_counted
            ScanResult.NOT_IN_HERD -> Tone.ERROR to R.string.scan_not_in_herd
            ScanResult.NO_COUNTING -> Tone.ERROR to R.string.scan_no_counting
        }
        paint(scanTone)
        phrase.text = message?.let(::getString).orEmpty()
        showIcon(scanTone)
        val label = scan?.label
        prefix.text = label?.prefix.orEmpty()
        prefix.visibility = if (label?.prefix.isNullOrEmpty()) View.GONE else View.VISIBLE
        prefix.setCompoundDrawables(earTagDot(label?.earTagColor.orEmpty(), dp(18)), null, null, null)
        lastTag.text = label?.number ?: getString(if (scan == null) idle else R.string.read_again)
        lastInfo.text = scan?.detail.orEmpty()
        if (scan != null && scan !== shown) {
            lastTag.pivotX = 0f
            lastTag.scaleX = 0.94f
            lastTag.scaleY = 0.94f
            lastTag.animate().scaleX(1f).scaleY(1f).setDuration(220).start()
        }
        shown = scan
    }

    private fun showNotice(notice: Notice) {
        paint(notice.tone)
        phrase.text = notice.phrase
        showIcon(notice.tone)
        prefix.visibility = View.GONE
        lastTag.text = notice.title
        lastInfo.text = notice.detail
    }

    private fun showIcon(tone: Tone) {
        val icon = when (tone) {
            idleTone -> 0
            Tone.OK -> R.drawable.ic_ok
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
        for (id in intArrayOf(R.id.mode_reading, R.id.mode_counting)) {
            findViewById<Button>(id).apply { paintPill(this, isSelected, tone.text, tone.background) }
        }
        findViewById<Button>(R.id.more).let { paintPill(it, false, tone.text, tone.background) }
        paintConnect()
        WindowCompat.getInsetsController(window, root).isAppearanceLightStatusBars = tone.isLight
    }

    private fun paintPill(pill: Button, filled: Boolean, background: Int, text: Int) {
        pill.background = roundedButton(if (filled) background else Color.TRANSPARENT, dp(22).toFloat())
        pill.setTextColor(if (filled) text else tone.soft)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    protected fun EditText.value() = text.toString().trim()

    @Suppress("DEPRECATION")
    private fun vibrate(pattern: LongArray) {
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

    private fun showAnimal(animal: Animal) {
        val lines = listOf(
            animal.name,
            app.herd.describe(animal),
            if (animal.chip.isEmpty()) "" else getString(R.string.animal_chip, Tag(animal.chip).formatted),
        )
        AlertDialog.Builder(this)
            .setTitle(animal.label.oneLine)
            .setMessage(lines.filter { it.isNotEmpty() }.joinToString("\n"))
            .setPositiveButton(R.string.close, null)
            .show()
    }

    // --- conexão

    override fun onConnectionChanged() {
        connectButton.text = when (app.connectionState) {
            ConnectionState.DISCONNECTED -> getString(R.string.connect)
            ConnectionState.CONNECTING -> getString(R.string.status_connecting)
            ConnectionState.CONNECTED -> app.battery?.let { getString(R.string.status_battery, it) }
                ?: getString(R.string.status_connected)
        }
        connectButton.contentDescription = when (app.connectionState) {
            ConnectionState.CONNECTED -> app.battery?.let { getString(R.string.battery_description, app.readerName, it) }
            else -> null
        }
        connectButton.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_bluetooth, 0, 0, 0)
        paintConnect()
    }

    /** Sem bastão, o botão chama a atenção; conectado, ele só informa. */
    private fun paintConnect() {
        val calls = app.connectionState != ConnectionState.CONNECTED
        paintPill(connectButton, calls, tone.card, tone.text)
        connectButton.compoundDrawableTintList = connectButton.textColors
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

    private val bluetoothPermissions = if (Build.VERSION.SDK_INT >= 31) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        // Até o Android 11, o sistema só mostra aparelhos Bluetooth LE com a permissão de localização.
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    @SuppressLint("MissingPermission")
    private fun chooseReader() {
        if (bluetoothPermissions.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
            requestPermissions(bluetoothPermissions, REQUEST_BLUETOOTH)
            return
        }
        val bluetooth = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (bluetooth == null) {
            toast(R.string.no_bluetooth)
            return
        }
        if (!bluetooth.isEnabled) {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQUEST_ENABLE)
            return
        }

        var readers = emptyList<FoundReader>()
        val names = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1)
        val search = ReaderSearch(bluetooth) { found ->
            readers = found
            names.clear()
            names.addAll(found.map { if (it.likelyReader) getString(R.string.likely_reader, it.name) else it.name })
        }
        searchDialog?.dismiss()
        searchDialog = AlertDialog.Builder(this)
            .setTitle(R.string.searching)
            .setAdapter(names) { _, i -> app.connect(readers[i]) }
            .setNeutralButton(R.string.bluetooth_settings) { _, _ -> openBluetoothSettings() }
            .setNegativeButton(R.string.cancel, null)
            .setOnDismissListener { search.stop() }
            .show()
        search.start()
    }

    private fun openBluetoothSettings() {
        try {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        if (code != REQUEST_BLUETOOTH || results.isEmpty()) return
        if (results.all { it == PackageManager.PERMISSION_GRANTED }) chooseReader()
        else toast(R.string.permission_needed)
    }

    // --- arquivos

    protected fun chooseHerdFile() {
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
    protected fun receiveHerd(uri: Uri) {
        if (app.herd.openCounting() != null) return toast(R.string.receive_open_count)
        val herd = try {
            val stream = contentResolver.openInputStream(uri) ?: throw IOException("sem acesso")
            HerdFile.parse(stream.use { it.readBytes() }.decodeToString())
        } catch (_: IOException) {
            return refuse(R.string.receive_unreadable)
        } catch (_: SecurityException) {
            return refuse(R.string.receive_unreadable)
        } catch (e: RejectedFile) {
            return when (e.problem) {
                FileProblem.NOT_OURS -> refuse(R.string.receive_wrong_file)
                FileProblem.OLD_PROGRAM -> refuse(R.string.receive_old_program)
                FileProblem.NEWER_PROGRAM -> refuse(R.string.receive_newer_program)
                FileProblem.CORRUPTED -> refuse(R.string.receive_corrupted, R.string.corrupted)
            }
        }
        app.herd.replaceHerd(herd)
        val total = herd.animals.count { it.status == Animal.IN_HERD }
        val animals = resources.getQuantityString(R.plurals.animals, total, total)
        app.show(Notice(Tone.OK, getString(R.string.file_checked), animals))
        refresh()
    }

    private fun refuse(reason: Int, title: Int = R.string.file_refused) {
        app.show(Notice(Tone.ERROR, getString(R.string.file_did_not_enter), getString(title), getString(reason)))
        refresh()
    }

    /** Tudo o que há no celular; o computador ignora o que já recebeu antes. Nulo se não há nada. */
    private fun fileForComputer(): String? {
        val rows = app.store.exportRows(null)
        val countings = app.herd.finishedCountings().reversed().map { it to app.herd.items(it.id) }
        if (rows.isEmpty() && countings.isEmpty()) return null
        return TransferFile.forComputer(rows, countings, System.currentTimeMillis())
    }

    private fun fileName(extension: String) =
        SimpleDateFormat("'bastao-'yyyy-MM-dd-HHmm", Locale.US).format(Date()) + extension

    protected fun sendToComputer() {
        val text = fileForComputer() ?: return toast(R.string.nothing_to_export)
        // text/plain, e não application/json: o Bluetooth do Android só aceita alguns tipos de arquivo.
        shareFile(fileName(".json"), "text/plain", text)
    }

    protected fun sendSpreadsheet() {
        val rows = app.store.exportRows(null)
        if (rows.isEmpty()) return toast(R.string.nothing_to_export)
        shareFile(fileName(".csv"), "text/plain", TransferFile.spreadsheet(rows))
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

    protected fun saveFile() {
        if (fileForComputer() == null) return toast(R.string.nothing_to_export)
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
            out.use { it.write(fileForComputer().orEmpty().toByteArray()) }
            toast(R.string.saved)
        } catch (_: IOException) {
            toast(R.string.save_failed)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            REQUEST_ENABLE -> chooseReader()
            REQUEST_SAVE -> data?.data?.let(::writeTo)
            REQUEST_RECEIVE -> data?.data?.let(::receiveHerd)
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

    protected fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private companion object {
        const val REQUEST_BLUETOOTH = 1
        const val REQUEST_SAVE = 2
        const val REQUEST_ENABLE = 3
        const val REQUEST_RECEIVE = 4
    }
}
