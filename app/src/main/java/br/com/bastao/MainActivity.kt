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
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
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
import java.util.Date
import java.util.Locale

class MainActivity : Activity(), BastaoApp.Listener {

    private val app get() = application as BastaoApp
    private val adapter = ReadingAdapter()

    private lateinit var status: TextView
    private lateinit var connectButton: Button
    private lateinit var panel: View
    private lateinit var lastTag: TextView
    private lateinit var lastInfo: TextView
    private lateinit var count: TextView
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

        findViewById<ListView>(R.id.list).apply {
            adapter = this@MainActivity.adapter
            setOnItemClickListener { _, _, position, _ -> showDetails(this@MainActivity.adapter.items[position]) }
        }
        panel.setOnClickListener {
            val tag = app.lastScan?.tag
            adapter.items.firstOrNull { it.tag == tag }?.let(::showDetails)
        }

        connectButton.setOnClickListener {
            if (app.connectionState == ConnectionState.DISCONNECTED) chooseReader() else app.disconnect()
        }
        findViewById<View>(R.id.batches).setOnClickListener { showBatches() }
        findViewById<View>(R.id.transfer).setOnClickListener { chooseTransfer() }
        findViewById<View>(R.id.more).setOnClickListener(::showMenu)
    }

    override fun onStart() {
        super.onStart()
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
        vibrate(if (scan.result == ScanResult.ADDED) longArrayOf(0, 80) else longArrayOf(0, 200, 120, 200))
    }

    private fun refresh() {
        val batch = app.currentBatch()
        adapter.items = app.store.readings(batch.id)
        adapter.notifyDataSetChanged()
        count.text = resources.getQuantityString(R.plurals.batch_count, batch.count, batch.name, batch.count)
        showPanel(app.lastScan)
    }

    /** O painel inteiro muda de cor, para dar para ver de longe. */
    private fun showPanel(scan: Scan?) {
        val (background, message) = when (scan?.result) {
            null -> R.color.panel to R.string.waiting
            ScanResult.ADDED -> R.color.panel_ok to R.string.scan_added
            ScanResult.DUPLICATE -> R.color.panel_duplicate to R.string.scan_duplicate
            ScanResult.CORRUPTED -> R.color.panel_error to R.string.scan_corrupted
            ScanResult.UNRECOGNIZED -> R.color.panel_error to R.string.scan_unrecognized
        }
        val foreground = getColor(if (scan == null) R.color.panel_text else R.color.panel_scan_text)
        panel.setBackgroundColor(getColor(background))
        lastTag.setTextColor(foreground)
        lastInfo.setTextColor(foreground)
        lastTag.text = when {
            scan == null -> "–"
            scan.tag == null -> getString(R.string.read_again)
            else -> scan.tag.formatted
        }
        lastInfo.setText(message)
    }

    private fun showDetails(reading: Reading) {
        val view = layoutInflater.inflate(R.layout.dialog_details, null)
        val visual = view.findViewById<EditText>(R.id.visual_number).apply { setText(reading.info.visualNumber) }
        val description = view.findViewById<EditText>(R.id.description).apply { setText(reading.info.description) }
        val place = view.findViewById<EditText>(R.id.place).apply { setText(reading.info.place) }
        val note = view.findViewById<EditText>(R.id.note).apply { setText(reading.info.note) }
        view.findViewById<TextView>(R.id.origin).text = when {
            reading.rawLine.isEmpty() -> getString(R.string.origin_typed)
            VerificationCode.check(reading.rawLine) == Verification.VALID ->
                getString(R.string.origin_verified, VerificationCode.received(reading.rawLine))
            else -> getString(R.string.origin_no_code)
        }
        AlertDialog.Builder(this)
            .setTitle(reading.tag.formatted)
            .setView(view)
            .setPositiveButton(R.string.save) { _, _ ->
                app.store.saveInfo(
                    reading.tag,
                    TagInfo(visual.value(), description.value(), place.value(), note.value(), System.currentTimeMillis())
                )
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.delete) { _, _ -> confirmDelete(reading) }
            .show()
    }

    private fun EditText.value() = text.toString().trim()

    private fun typeNumber() {
        val number = EditText(this).apply {
            setSingleLine()
            inputType = InputType.TYPE_CLASS_PHONE // teclado numérico que aceita espaço
            setHint(R.string.input_hint)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.type_number)
            .setView(number)
            .setPositiveButton(R.string.add) { _, _ -> if (!app.type(number.value())) toast(R.string.invalid_number) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmDelete(reading: Reading) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.delete_reading, reading.tag.formatted))
            .setPositiveButton(R.string.delete) { _, _ ->
                app.store.deleteReading(reading.id)
                app.clearLastScan()
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    @Suppress("DEPRECATION")
    private fun vibrate(pattern: LongArray) {
        val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            vibrator.vibrate(pattern, -1)
        }
    }

    // --- conexão

    override fun onConnectionChanged() {
        status.text = when (app.connectionState) {
            ConnectionState.DISCONNECTED -> getString(R.string.status_disconnected)
            ConnectionState.CONNECTING -> getString(R.string.status_connecting, app.readerName)
            ConnectionState.CONNECTED -> getString(R.string.status_connected, app.readerName)
        }
        connectButton.setText(
            if (app.connectionState == ConnectionState.DISCONNECTED) R.string.connect else R.string.disconnect
        )
    }

    override fun onUnsupportedReader() = toast(R.string.unsupported_reader)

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

    // --- lotes

    private fun showBatches() {
        val batches = app.store.batches()
        val labels = batches.map {
            resources.getQuantityString(R.plurals.batch_count, it.count, it.name, it.count)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.batches)
            .setSingleChoiceItems(labels.toTypedArray(), batches.indexOfFirst { it.id == app.batchId }) { d, i ->
                app.batchId = batches[i].id
                app.clearLastScan()
                refresh()
                d.dismiss()
            }
            .setPositiveButton(R.string.new_batch) { _, _ -> newBatch() }
            .setNeutralButton(R.string.delete_batch) { _, _ -> confirmDeleteBatch() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun newBatch() {
        val name = EditText(this).apply {
            setSingleLine()
            setText(SimpleDateFormat("'Lote' dd/MM HH:mm", Locale("pt", "BR")).format(Date()))
            selectAll()
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.new_batch)
            .setView(name)
            .setPositiveButton(R.string.create) { _, _ ->
                val text = name.text.toString().trim()
                if (text.isNotEmpty()) {
                    app.batchId = app.store.createBatch(text)
                    app.clearLastScan()
                    refresh()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmDeleteBatch() {
        val batch = app.currentBatch()
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.delete_batch_confirm, batch.name, batch.count))
            .setPositiveButton(R.string.delete) { _, _ ->
                app.store.deleteBatch(batch.id)
                app.ensureBatch()
                app.clearLastScan()
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- saída dos dados

    private fun showMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(R.string.type_number).setOnMenuItemClickListener { typeNumber(); true }
            menu.add(R.string.save_file).setOnMenuItemClickListener { saveFile(); true }
            menu.add(R.string.share_text).setOnMenuItemClickListener { shareText(); true }
            menu.add(R.string.raw_title).setOnMenuItemClickListener { showRawLines(); true }
            show()
        }
    }

    private fun chooseTransfer() {
        val batches = app.store.batches()
        val total = batches.sumOf { it.count }
        if (total == 0) return toast(R.string.nothing_to_export)
        val current = app.currentBatch()
        if (batches.count { it.count > 0 } == 1 || current.count == 0) return shareFile(null)
        val options = arrayOf(
            getString(R.string.transfer_all, total),
            resources.getQuantityString(R.plurals.batch_count, current.count, current.name, current.count)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.transfer)
            .setItems(options) { _, i -> shareFile(if (i == 0) null else current.id) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun transferName() =
        SimpleDateFormat("'bastao-'yyyy-MM-dd-HHmm'.csv'", Locale.US).format(Date())

    /** Abre a lista do Android: Bluetooth, WhatsApp, e-mail, Drive... */
    private fun shareFile(batchId: Long?) {
        val file = File(cacheDir, "transferencia/" + transferName())
        try {
            file.parentFile?.run { deleteRecursively(); mkdirs() }
            file.writeText(TransferFile.build(app.store.exportRows(batchId)))
        } catch (_: IOException) {
            return toast(R.string.save_failed)
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.arquivos", file)
        val send = Intent(Intent.ACTION_SEND).setType("text/csv")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        startActivity(Intent.createChooser(send, getString(R.string.transfer)))
    }

    private fun saveFile() {
        if (app.store.exportRows(null).isEmpty()) return toast(R.string.nothing_to_export)
        val create = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/csv")
            .putExtra(Intent.EXTRA_TITLE, transferName())
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(create, REQUEST_SAVE)
        } catch (_: ActivityNotFoundException) {
            toast(R.string.save_failed)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_ENABLE && resultCode == RESULT_OK) return chooseReader()
        val uri = data?.data
        if (requestCode != REQUEST_SAVE || resultCode != RESULT_OK || uri == null) return
        try {
            val out = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("sem acesso")
            out.use { it.write(TransferFile.build(app.store.exportRows(null)).toByteArray()) }
            toast(R.string.saved)
        } catch (_: IOException) {
            toast(R.string.save_failed)
        }
    }

    private fun shareText() {
        if (adapter.items.isEmpty()) return toast(R.string.nothing_to_export)
        val name = app.currentBatch().name
        sendText(adapter.items.asReversed().joinToString("\n", prefix = "$name\n") { it.tag.number })
    }

    private fun sendText(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, null))
    }

    private fun showRawLines() {
        val text = app.rawLines.joinToString("\n").ifEmpty { getString(R.string.no_raw) }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.raw_title)
            .setMessage(text)
            .setNegativeButton(R.string.close, null)
        if (app.rawLines.isNotEmpty()) dialog.setPositiveButton(R.string.share) { _, _ -> sendText(text) }
        dialog.show()
    }

    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private inner class ReadingAdapter : BaseAdapter() {
        var items: List<Reading> = emptyList()
        private val time = SimpleDateFormat("HH:mm", Locale("pt", "BR"))

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = items[position].id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: layoutInflater.inflate(R.layout.row_reading, parent, false)
            val item = items[position]
            val extra = with(item.info) { listOf(visualNumber, description, place, note) }.filter { it.isNotEmpty() }
            view.findViewById<TextView>(R.id.number).text = item.tag.formatted
            view.findViewById<TextView>(R.id.time).text = time.format(Date(item.readAt))
            view.findViewById<TextView>(R.id.extra).apply {
                text = extra.joinToString(" · ")
                visibility = if (extra.isEmpty()) View.GONE else View.VISIBLE
            }
            return view
        }
    }

    private companion object {
        const val REQUEST_BLUETOOTH = 1
        const val REQUEST_SAVE = 2
        const val REQUEST_ENABLE = 3
    }
}
