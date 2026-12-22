package br.com.bastao

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Contagem do rebanho: confere no curral quem está e quem falta. */
class CountActivity : ReaderActivity() {

    override val mode = Mode.COUNTING
    private val adapter = RowAdapter()
    private lateinit var missing: Button

    private class Row(val title: String, val detail: String, val time: String, val onClick: () -> Unit)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        missing = findViewById(R.id.missing)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> adapter.items[position].onClick() }
        if (savedInstanceState == null) receiveFrom(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveFrom(intent)
    }

    private fun receiveFrom(intent: Intent) {
        @Suppress("DEPRECATION")
        val uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            else -> null
        }
        uri?.let(::receiveHerd)
    }

    override fun refresh() {
        val counting = app.herd.openCounting()
        if (counting == null) showPrevious() else showOpen(counting)
        adapter.notifyDataSetChanged()
        showPanel(app.lastScan)
    }

    private fun showOpen(counting: Counting) {
        val summary = app.herd.summary(counting)
        count.text = progress(summary)
        missing.visibility = View.VISIBLE
        missing.text = getString(R.string.missing_button, summary.missing)
        missing.setOnClickListener { showMissing(counting) }
        adapter.items = app.herd.items(counting.id).map { item ->
            Row(item.label, detail(item), TIME.format(Date(item.readAt))) { confirmUncount(item) }
        }
        sideAction.visibility = View.VISIBLE
        sideAction.setText(R.string.type_animal)
        sideAction.setOnClickListener { typeAnimal() }
        mainAction.setText(R.string.finish)
        mainAction.setOnClickListener { confirmFinish(counting) }
    }

    private fun showPrevious() {
        val previous = app.herd.finishedCountings()
        val hasHerd = app.herd.farms().isNotEmpty()
        missing.visibility = View.GONE
        count.setText(
            when {
                previous.isNotEmpty() -> R.string.previous_counts
                hasHerd -> R.string.no_counts
                else -> R.string.no_herd
            }
        )
        adapter.items = previous.map { c ->
            Row(c.name, progress(app.herd.summary(c)) + " · " + c.place, DAY.format(Date(c.startedAt))) { showResult(c) }
        }
        sideAction.visibility = if (hasHerd) View.VISIBLE else View.GONE
        sideAction.setText(R.string.find)
        sideAction.setOnClickListener { findAnimal() }
        mainAction.setText(if (hasHerd) R.string.new_count else R.string.receive)
        mainAction.setOnClickListener { if (hasHerd) newCount() else chooseHerdFile() }
    }

    override fun fillMenu(menu: Menu) {
        val counting = app.herd.openCounting()
        if (counting != null) menu.item(R.string.find_animal, ::findAnimal)
        menu.item(R.string.transfer, ::sendToComputer)
        menu.item(R.string.receive, ::chooseHerdFile)
        menu.item(R.string.save_file, ::saveFile)
        menu.item(R.string.set_clock, ::setClock)
        menu.item(R.string.raw_title, ::showRawLines)
        if (counting != null) menu.item(R.string.delete_count) { confirmDelete(counting) }
    }

    private fun progress(s: CountSummary) =
        if (s.others == 0) getString(R.string.count_progress, s.counted, s.expected)
        else getString(R.string.count_others, s.counted, s.expected, s.others)

    private fun detail(item: CountItem) = when (item.result) {
        CountResult.COUNTED -> ""
        CountResult.NO_ANIMAL -> getString(R.string.scan_no_animal)
        CountResult.MISSING -> getString(R.string.result_missing)
        else -> item.detail
    }

    // --- durante a contagem

    private fun newCount() {
        val farms = app.herd.farms()
        val view = layoutInflater.inflate(R.layout.dialog_count, null)
        val farm = view.findViewById<Spinner>(R.id.farm)
        val lot = view.findViewById<Spinner>(R.id.lot)
        val name = view.findViewById<EditText>(R.id.count_name)
        val responsible = view.findViewById<EditText>(R.id.responsible)
        name.setText(getString(R.string.default_count_name, Calendar.getInstance().get(Calendar.YEAR).toString()))
        farm.adapter = options(farms.map { it.name })
        var lots = emptyList<String>()
        farm.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                lots = app.herd.lots(farms[position].id)
                lot.adapter = options(listOf(getString(R.string.whole_farm)) + lots)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.new_count)
            .setView(view)
            .setPositiveButton(R.string.start) { _, _ ->
                val chosenLot = lots.getOrElse(lot.selectedItemPosition - 1) { "" }
                val title = name.value().ifEmpty { getString(R.string.new_count) }
                app.herd.start(
                    title, farms[farm.selectedItemPosition], chosenLot, responsible.value(), System.currentTimeMillis()
                )
                app.clearLastScan()
                refresh()
                if (app.herd.openCounting()?.let(app.herd::missing).isNullOrEmpty()) toast(R.string.nobody_expected)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun options(labels: List<String>) =
        ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

    /** Para o animal que perdeu o chip: vale o brinco numerado ou a marca de fogo. */
    private fun typeAnimal() = askAnimal(R.string.count_animal, R.string.count_animal) { text ->
        val found = app.herd.find(text)
        val inHerd = found.filter { it.status == Animal.IN_HERD }.ifEmpty { found }
        when {
            inHerd.isNotEmpty() -> pickAnimal(inHerd) { app.count(it) }
            !app.type(text) -> toast(R.string.animal_not_found)
        }
    }

    private fun showMissing(counting: Counting) {
        val animals = app.herd.missing(counting)
        if (animals.isEmpty()) return toast(R.string.nobody_missing)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.missing_title, animals.size, app.herd.summary(counting).expected))
            .setItems(animals.map(::missingLabel).toTypedArray()) { _, i -> confirmCount(animals[i]) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun missingLabel(animal: Animal) = listOf(
        animal.label, animal.category, if (animal.lot.isEmpty()) "" else lotLabel(animal.lot)
    ).filter { it.isNotEmpty() }.joinToString(" · ")

    private fun confirmCount(animal: Animal) = confirm(
        getString(R.string.count_by_hand, animal.label), R.string.count_animal
    ) { app.count(animal) }

    private fun confirmUncount(item: CountItem) = confirm(getString(R.string.uncount, item.label), R.string.remove) {
        app.herd.deleteItem(item.id)
        app.clearLastScan()
        refresh()
    }

    private fun confirmFinish(counting: Counting) {
        val missing = app.herd.missing(counting).size
        val question =
            if (missing == 0) getString(R.string.finish_complete)
            else resources.getQuantityString(R.plurals.finish_missing, missing, missing)
        confirm(question, R.string.finish) {
            app.herd.finish(counting, System.currentTimeMillis())
            app.clearLastScan()
            refresh()
            app.herd.finishedCountings().firstOrNull { it.id == counting.id }?.let(::showResult)
        }
    }

    private fun confirmDelete(counting: Counting) =
        confirm(getString(R.string.delete_count_confirm, counting.name), R.string.delete) {
            app.herd.deleteCounting(counting.id)
            app.clearLastScan()
            refresh()
        }

    private fun confirm(question: String, action: Int, onYes: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(question)
            .setPositiveButton(action) { _, _ -> onYes() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- contagem finalizada

    /** Só quem precisa de atenção: os que faltaram e os de fora. */
    private fun showResult(counting: Counting) {
        val lines = app.herd.items(counting.id)
            .filter { it.result != CountResult.COUNTED }
            .sortedBy { it.result != CountResult.MISSING }
            .map { "${it.label} · ${detail(it)}" }
            .ifEmpty { listOf(getString(R.string.nobody_missing)) }
        AlertDialog.Builder(this)
            .setTitle(counting.name + ": " + progress(app.herd.summary(counting)))
            .setItems(lines.toTypedArray(), null)
            .setPositiveButton(R.string.send) { _, _ -> sendToComputer() }
            .setNeutralButton(R.string.delete) { _, _ -> confirmDelete(counting) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private inner class RowAdapter : BaseAdapter() {
        var items: List<Row> = emptyList()

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: layoutInflater.inflate(R.layout.row_reading, parent, false)
            val row = items[position]
            view.findViewById<TextView>(R.id.number).text = row.title
            view.findViewById<TextView>(R.id.time).text = row.time
            view.findViewById<TextView>(R.id.extra).apply {
                text = row.detail
                visibility = if (row.detail.isEmpty()) View.GONE else View.VISIBLE
            }
            return view
        }
    }

    private companion object {
        val TIME = SimpleDateFormat("HH:mm", Locale("pt", "BR"))
        val DAY = SimpleDateFormat("dd/MM/yy", Locale("pt", "BR"))
    }
}
