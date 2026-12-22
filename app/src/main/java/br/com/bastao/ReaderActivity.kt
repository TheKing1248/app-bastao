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
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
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

    private lateinit var status: TextView
    private lateinit var connectButton: Button
    protected lateinit var panel: View
        private set
    private lateinit var lastTag: TextView
    private lateinit var lastInfo: TextView
    protected lateinit var count: TextView
        private set
    protected lateinit var list: ListView
        private set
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

        // Android 15+ desenha a tela por baixo das barras do sistema.
        findViewById<View>(R.id.root).setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(
                insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom
            )
            insets
        }

        status = findViewById(R.id.status)
        connectButton = findViewById(R.id.connect)
        panel = findViewById(R.id.panel)
        lastTag = findViewById(R.id.last_tag)
        lastInfo = findViewById(R.id.last_info)
        count = findViewById(R.id.count)
        list = findViewById(R.id.list)
        sideAction = findViewById(R.id.side_action)
        mainAction = findViewById(R.id.main_action)

        connectButton.setOnClickListener {
            if (app.connectionState == ConnectionState.DISCONNECTED) chooseReader() else app.disconnect()
        }
        bindTab(R.id.mode_reading, Mode.READING, MainActivity::class.java)
        bindTab(R.id.mode_counting, Mode.COUNTING, CountActivity::class.java)
        findViewById<View>(R.id.more).setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply { fillMenu(menu); show() }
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

    /** O painel inteiro muda de cor, para dar para ver de longe. */
    protected fun showPanel(scan: Scan?) {
        val (background, message) = when (scan?.result) {
            null -> R.color.panel to R.string.waiting
            ScanResult.ADDED -> R.color.panel_ok to R.string.scan_added
            ScanResult.DUPLICATE -> R.color.panel_duplicate to R.string.scan_duplicate
            ScanResult.CORRUPTED -> R.color.panel_error to R.string.scan_corrupted
            ScanResult.UNRECOGNIZED -> R.color.panel_error to R.string.scan_unrecognized
            ScanResult.COUNTED -> R.color.panel_ok to R.string.scan_counted
            ScanResult.OTHER_PLACE -> R.color.panel_duplicate to R.string.scan_other_place
            ScanResult.NO_ANIMAL -> R.color.panel_duplicate to R.string.scan_no_animal
            ScanResult.ALREADY_COUNTED -> R.color.panel_duplicate to R.string.scan_already_counted
            ScanResult.NOT_IN_HERD -> R.color.panel_error to R.string.scan_not_in_herd
            ScanResult.NO_COUNTING -> R.color.panel_duplicate to R.string.scan_no_counting
        }
        val foreground = getColor(if (scan == null) R.color.panel_text else R.color.panel_scan_text)
        panel.setBackgroundColor(getColor(background))
        lastTag.setTextColor(foreground)
        lastInfo.setTextColor(foreground)
        lastTag.text = when {
            scan == null -> "–"
            scan.title.isEmpty() -> getString(R.string.read_again)
            else -> scan.title
        }
        lastInfo.text = listOf(getString(message), scan?.detail.orEmpty()).filter { it.isNotEmpty() }.joinToString("\n")
    }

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

    /** Pede um brinco, marca de fogo ou chip. */
    protected fun askAnimal(title: Int, action: Int, onText: (String) -> Unit) {
        val number = EditText(this).apply {
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setHint(R.string.animal_hint)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(number)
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
        val labels = found.map { "${it.label} · ${app.herd.describe(it)}" }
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
            .setTitle(animal.label)
            .setMessage(lines.filter { it.isNotEmpty() }.joinToString("\n"))
            .setPositiveButton(R.string.close, null)
            .show()
    }

    // --- conexão

    override fun onConnectionChanged() {
        status.text = when (app.connectionState) {
            ConnectionState.DISCONNECTED -> getString(R.string.status_disconnected)
            ConnectionState.CONNECTING -> getString(R.string.status_connecting, app.readerName)
            ConnectionState.CONNECTED -> app.battery?.let { getString(R.string.status_battery, it) }
                ?: getString(R.string.status_connected, app.readerName)
        }
        connectButton.setText(
            if (app.connectionState == ConnectionState.DISCONNECTED) R.string.connect else R.string.disconnect
        )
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

    protected fun receiveHerd(uri: Uri) {
        if (app.herd.openCounting() != null) return toast(R.string.receive_open_count)
        val text = try {
            contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
        val herd = text?.let(HerdFile::parse) ?: return toast(R.string.receive_wrong_file)
        app.herd.replaceHerd(herd)
        app.clearLastScan()
        refresh()
        val total = herd.animals.count { it.status == Animal.IN_HERD }
        Toast.makeText(this, resources.getQuantityString(R.plurals.received, total, total), Toast.LENGTH_LONG).show()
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
