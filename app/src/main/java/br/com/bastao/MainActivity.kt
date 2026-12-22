package br.com.bastao

import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Leitura: grava os chips em lotes. */
class MainActivity : ReaderActivity() {

    override val mode = Mode.READING
    private val adapter = ReadingAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> showDetails(adapter.items[position]) }
        panel.setOnClickListener {
            val tag = app.lastScan?.tag
            adapter.items.firstOrNull { it.tag == tag }?.let(::showDetails)
        }
        sideAction.setText(R.string.batches)
        sideAction.setOnClickListener { showBatches() }
        mainAction.setText(R.string.transfer)
        mainAction.setOnClickListener { sendToComputer() }
    }

    override fun refresh() {
        val batch = app.currentBatch()
        adapter.items = app.store.readings(batch.id)
        adapter.notifyDataSetChanged()
        count.text = resources.getQuantityString(R.plurals.batch_count, batch.count, batch.name, batch.count)
        showPanel(app.lastScan)
    }

    override fun fillMenu(menu: Menu) {
        menu.item(R.string.type_number, ::typeNumber)
        menu.item(R.string.find_animal, ::findAnimal)
        menu.item(R.string.receive, ::chooseHerdFile)
        menu.item(R.string.save_file, ::saveFile)
        menu.item(R.string.spreadsheet, ::sendSpreadsheet)
        menu.item(R.string.share_text, ::shareText)
        menu.item(R.string.set_clock, ::setClock)
        menu.item(R.string.raw_title, ::showRawLines)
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

    private fun shareText() {
        if (adapter.items.isEmpty()) return toast(R.string.nothing_to_export)
        val name = app.currentBatch().name
        sendText(adapter.items.asReversed().joinToString("\n", prefix = "$name\n") { it.tag.number })
    }

    private inner class ReadingAdapter : BaseAdapter() {
        var items: List<Reading> = emptyList()
        private val time = SimpleDateFormat("HH:mm", Locale("pt", "BR"))

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = items[position].id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: layoutInflater.inflate(R.layout.row_reading, parent, false)
            val item = items[position]
            val temperature = item.temperature?.let(::formatTemperature).orEmpty()
            val extra = with(item.info) { listOf(temperature, visualNumber, description, place, note) }
                .filter { it.isNotEmpty() }
            view.findViewById<TextView>(R.id.number).text = item.tag.formatted
            view.findViewById<TextView>(R.id.time).text = time.format(Date(item.readAt))
            view.findViewById<TextView>(R.id.extra).apply {
                text = extra.joinToString(" · ")
                visibility = if (extra.isEmpty()) View.GONE else View.VISIBLE
            }
            return view
        }
    }
}
