package br.com.bastao

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity(), BastaoApp.Listener {

    private val app get() = application as BastaoApp
    private val adapter = ReadingAdapter()

    private lateinit var status: TextView
    private lateinit var connectButton: Button
    private lateinit var lastTag: TextView
    private lateinit var lastInfo: TextView
    private lateinit var count: TextView
    private lateinit var input: EditText
    private var searchDialog: AlertDialog? = null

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
        lastTag = findViewById(R.id.last_tag)
        lastInfo = findViewById(R.id.last_info)
        count = findViewById(R.id.count)
        input = findViewById(R.id.input)

        findViewById<ListView>(R.id.list).apply {
            adapter = this@MainActivity.adapter
            emptyView = this@MainActivity.findViewById(R.id.empty)
            setOnItemLongClickListener { _, _, position, _ ->
                confirmDelete(this@MainActivity.adapter.items[position])
                true
            }
        }

        connectButton.setOnClickListener {
            if (app.connectionState == ConnectionState.DISCONNECTED) chooseReader() else app.disconnect()
        }
        findViewById<View>(R.id.add).setOnClickListener { submitInput() }
        findViewById<View>(R.id.batches).setOnClickListener { showBatches() }
        findViewById<View>(R.id.share).setOnClickListener { share() }
        findViewById<View>(R.id.save).setOnClickListener { save() }
        findViewById<View>(R.id.more).setOnClickListener { showRawLines() }

        // Bastões em modo teclado (HID) digitam o número e mandam Enter neste campo.
        input.setOnEditorActionListener { _, _, event ->
            if (event == null || event.action == KeyEvent.ACTION_DOWN) submitInput()
            true
        }
        input.requestFocus()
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

    private fun submitInput() {
        val text = input.text.toString().trim()
        input.setText("")
        if (text.isNotEmpty()) app.receive(text)
        input.requestFocus()
    }

    override fun onScan(result: ScanResult, tag: Tag?) {
        refresh()
        lastTag.text = tag?.formatted ?: getString(R.string.unknown_tag)
        lastInfo.setText(
            when (result) {
                ScanResult.ADDED -> R.string.scan_added
                ScanResult.DUPLICATE -> R.string.scan_duplicate
                ScanResult.UNRECOGNIZED -> R.string.scan_unrecognized
            }
        )
        lastInfo.setTextColor(
            getColor(if (result == ScanResult.ADDED) R.color.ok else R.color.warning)
        )
        vibrate(if (result == ScanResult.ADDED) longArrayOf(0, 80) else longArrayOf(0, 200, 120, 200))
    }

    private fun refresh() {
        val batch = app.currentBatch()
        adapter.items = app.store.readings(batch.id)
        adapter.notifyDataSetChanged()
        count.text = resources.getQuantityString(R.plurals.batch_count, batch.count, batch.name, batch.count)
    }

    private fun confirmDelete(reading: Reading) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.delete_reading, reading.tag.formatted))
            .setPositiveButton(R.string.delete) { _, _ ->
                app.store.deleteReading(reading.id)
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
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- saída dos dados

    private fun share() {
        if (adapter.items.isEmpty()) return toast(R.string.nothing_to_export)
        val batch = app.currentBatch()
        val text = adapter.items.asReversed().joinToString("\n", prefix = "${batch.name}\n") { it.tag.number }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, batch.name)
            .putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, getString(R.string.share)))
    }

    private fun save() {
        if (adapter.items.isEmpty()) return toast(R.string.nothing_to_export)
        val name = app.currentBatch().name.replace(Regex("""[^\p{L}\p{N}]+"""), "-").trim('-')
        val create = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/csv")
            .putExtra(Intent.EXTRA_TITLE, "$name.csv")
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
        val batch = app.currentBatch()
        val csv = CsvExport.build(batch.name, app.store.readings(batch.id).asReversed())
        try {
            val out = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("sem acesso")
            out.use { it.write(csv.toByteArray()) }
            toast(R.string.saved)
        } catch (_: IOException) {
            toast(R.string.save_failed)
        }
    }

    private fun showRawLines() {
        val text = app.rawLines.joinToString("\n").ifEmpty { getString(R.string.no_raw) }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.raw_title)
            .setMessage(text)
            .setNegativeButton(R.string.close, null)
        if (app.rawLines.isNotEmpty()) {
            dialog.setPositiveButton(R.string.share) { _, _ ->
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                startActivity(Intent.createChooser(send, getString(R.string.share)))
            }
        }
        dialog.show()
    }

    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private inner class ReadingAdapter : BaseAdapter() {
        var items: List<Reading> = emptyList()
        private val time = SimpleDateFormat("dd/MM HH:mm:ss", Locale("pt", "BR"))

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = items[position].id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: layoutInflater.inflate(R.layout.row_reading, parent, false)
            val item = items[position]
            view.findViewById<TextView>(R.id.position).text = (items.size - position).toString()
            view.findViewById<TextView>(R.id.number).text = item.tag.formatted
            view.findViewById<TextView>(R.id.time).text = time.format(Date(item.readAt))
            return view
        }
    }

    private companion object {
        const val REQUEST_BLUETOOTH = 1
        const val REQUEST_SAVE = 2
        const val REQUEST_ENABLE = 3
    }
}
