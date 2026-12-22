package br.com.bastao

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.View
import android.widget.AdapterView
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Contagem do rebanho: confere no curral quem está e quem falta. */
class CountActivity : ReaderActivity() {

    override val mode = Mode.COUNTING
    override val idleTone = Tone.COUNTING

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        if (uri == null) return
        if (app.herd.openCounting() != null) return toast(R.string.receive_open_count)
        // Qualquer aplicativo pode abrir esta tela com um arquivo: só a pessoa decide se ele entra.
        confirm(getString(R.string.receive_confirm), R.string.receive_action) { receiveFile(uri) }
    }

    override fun refresh() {
        val counting = app.herd.openCounting()
        if (counting == null) showPrevious() else showOpen(counting)
        val idle = when {
            counting != null -> R.string.waiting
            else -> R.string.count_what
        }
        showPanel(counting?.place ?: getString(R.string.task_counting), idle)
    }

    private fun showOpen(counting: Counting) {
        val summary = app.herd.summary(counting)
        showCount(summary.counted.toString(), if (counting.registers && summary.missing == 0 && summary.others == 0) getString(R.string.count_animals) else of(summary))
        // Num primeiro balanço ninguém é esperado: não há quem faltar.
        optionAction.visibility = if (counting.registers && summary.missing == 0) View.GONE else View.VISIBLE
        optionAction.text = getString(R.string.missing_button, summary.missing)
        optionAction.setOnClickListener { showMissing(counting) }
        val items = app.herd.items(counting.id).map { item ->
            Card(
                item.label.number, detail(item).ifEmpty { item.label.prefix }, TIME.format(Date(item.readAt)),
                item.label.earTagColor, tone(item)
            ) { confirmUncount(item) }
        }
        cards.show(items)
        sideAction.visibility = View.VISIBLE
        sideAction.setText(R.string.type_animal)
        sideAction.setOnClickListener { typeAnimal() }
        mainAction.setText(R.string.finish)
        mainAction.setOnClickListener { confirmFinish(counting) }
    }

    private fun showPrevious() {
        val previous = app.herd.finishedCountings()
        val hasHerd = app.herd.farms().isNotEmpty()
        optionAction.visibility = View.GONE
        showCount("", "")
        val items = previous.map { c ->
            Card(c.name, progress(app.herd.summary(c)) + " · " + c.place, DAY.format(Date(c.startedAt))) { showResult(c) }
        }
        cards.show(items)
        sideAction.visibility = if (hasHerd) View.VISIBLE else View.GONE
        sideAction.setText(R.string.find)
        sideAction.setOnClickListener { findAnimal() }
        mainAction.setText(R.string.new_count)
        mainAction.setOnClickListener { newCount() }
    }

    override fun fillMenu(menu: Menu) {
        val counting = app.herd.openCounting()
        if (counting != null) menu.item(R.string.find_animal, ::findAnimal)
        menu.item(R.string.sync, ::syncByBluetooth)
        menu.item(R.string.transfer, ::sendFile)
        menu.item(R.string.receive, ::chooseComputerFile)
        menu.item(R.string.save_file, ::saveFile)
        menu.item(R.string.set_clock, ::setClock)
        menu.item(R.string.erase_reader, ::eraseReader)
        menu.item(R.string.raw_title, ::showRawLines)
        if (counting != null) menu.item(R.string.delete_count) { confirmDelete(counting) }
    }

    private fun tone(item: CountItem) = when (item.result) {
        CountResult.COUNTED -> null
        CountResult.NO_ANIMAL -> Tone.ERROR
        else -> Tone.REPEATED
    }

    /** Embaixo do número grande: "de 40, mais 2 de fora". */
    private fun of(s: CountSummary) =
        if (s.others == 0) getString(R.string.count_of, s.expected)
        else getString(R.string.count_of_others, s.expected, s.others)

    private fun progress(s: CountSummary) =
        if (s.others == 0) getString(R.string.count_progress, s.counted, s.expected)
        else getString(R.string.count_others, s.counted, s.expected, s.others)

    private fun detail(item: CountItem) = when (item.result) {
        CountResult.COUNTED -> if (item.isNew) getString(R.string.new_animal_short) else ""
        CountResult.NO_ANIMAL -> getString(R.string.scan_no_animal)
        CountResult.MISSING -> getString(R.string.result_missing)
        else -> item.detail
    }

    // --- durante a contagem

    private fun newCount() {
        val farms = app.herd.farms()
        val view = layoutInflater.inflate(R.layout.dialog_count, null)
        val name = view.findViewById<EditText>(R.id.count_name)
        val responsible = view.findViewById<EditText>(R.id.responsible)
        val registers = view.findViewById<CheckBox>(R.id.registers)
        name.setText(getString(R.string.default_count_name, Calendar.getInstance().get(Calendar.YEAR).toString()))
        val lot = Choice(view.findViewById(R.id.lot), view.findViewById(R.id.new_lot), R.string.new_lot)
        val farm = Choice(view.findViewById(R.id.farm), view.findViewById(R.id.new_farm), R.string.new_farm)
        farm.show(emptyList(), farms.map { it.name }) { position ->
            val chosen = farms.getOrNull(position)
            lot.show(listOf(getString(R.string.whole_farm)), chosen?.let { app.herd.lots(it.id) }.orEmpty())
            // Sem animais para conferir, a contagem é para cadastrar.
            registers.isChecked = chosen == null || !app.herd.hasAnimals(chosen.id)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.new_count)
            .setView(view)
            .setPositiveButton(R.string.start, null)
            .setNegativeButton(R.string.cancel, null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val farmName = farm.value()
            if (farmName.isEmpty()) return@setOnClickListener toast(R.string.farm_needed)
            app.herd.start(
                name.value().ifEmpty { getString(R.string.new_count) }, app.herd.farmNamed(farmName),
                if (lot.position == 0) "" else lot.value(), responsible.value(), registers.isChecked,
                System.currentTimeMillis()
            )
            dialog.dismiss()
            app.clearLastScan()
            refresh()
            val counting = app.herd.openCounting()
            if (counting != null && !counting.registers && app.herd.missing(counting).isEmpty()) toast(R.string.nobody_expected)
        }
    }

    /** Uma lista que termina em "Outra…"; escolhida essa, ou se a lista está vazia, aparece um campo para escrever. */
    private inner class Choice(private val list: Spinner, private val field: EditText, private val other: Int) {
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

    /** Para o animal que perdeu o chip: vale o brinco numerado ou a marca de fogo. */
    private fun typeAnimal() = askAnimal(R.string.count_animal, R.string.count_animal) { text ->
        val found = app.herd.find(text)
        val inHerd = found.filter { it.status == Animal.IN_HERD }.ifEmpty { found }
        val chip = TagParser.parse(text)
        val counting = app.herd.openCounting()
        when {
            inHerd.isNotEmpty() -> pickAnimal(inHerd) { app.count(it) }
            chip != null -> app.type(chip.number)
            counting?.registers == true -> registerTyped(counting, text)
            else -> toast(R.string.animal_not_found)
        }
    }

    /** Um número que ninguém tem: pergunta se é marca de fogo ou de que cor é o brinco, e cadastra. */
    private fun registerTyped(counting: Counting, text: String) {
        val brand = getString(R.string.fire_brand)
        val kinds = NumberedTag.COLORS.map { getString(R.string.tag_of_color, it) } + brand
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.new_animal, text))
            .setItems(kinds.toTypedArray()) { _, i ->
                val visual = NumberedTag.COLORS.getOrNull(i)?.let { NumberedTag.key(it, text) }
                when {
                    i == NumberedTag.COLORS.size -> app.countNew(counting, "", "", text)
                    visual == null -> toast(R.string.invalid_number)
                    else -> app.countNew(counting, "", visual, "")
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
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
        animal.label.oneLine, animal.category, if (animal.lot.isEmpty()) "" else lotLabel(animal.lot)
    ).filter { it.isNotEmpty() }.joinToString(" · ")

    private fun confirmCount(animal: Animal) = confirm(
        getString(R.string.count_by_hand, animal.label.oneLine), R.string.count_animal
    ) { app.count(animal) }

    private fun confirmUncount(item: CountItem) = confirm(getString(R.string.uncount, item.label.oneLine), R.string.remove) {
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

    // --- contagem finalizada

    /** Só quem precisa de atenção: os que faltaram e os de fora. */
    private fun showResult(counting: Counting) {
        val lines = app.herd.items(counting.id)
            .filter { it.result != CountResult.COUNTED }
            .sortedBy { it.result != CountResult.MISSING }
            .map { "${it.label.oneLine} · ${detail(it)}" }
            .ifEmpty { listOf(getString(R.string.nobody_missing)) }
        AlertDialog.Builder(this)
            .setTitle(counting.name + ": " + progress(app.herd.summary(counting)))
            .setItems(lines.toTypedArray(), null)
            .setPositiveButton(R.string.send) { _, _ -> sendToComputer() }
            .setNeutralButton(R.string.delete) { _, _ -> confirmDelete(counting) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private companion object {
        val TIME = SimpleDateFormat("HH:mm", Locale("pt", "BR"))
        val DAY = SimpleDateFormat("dd/MM/yy", Locale("pt", "BR"))
    }
}
