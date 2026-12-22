package br.com.bastao

import android.app.AlertDialog
import android.text.InputType
import android.view.Menu
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Manejo: escolhe uma vez o que vai ser feito e passa o bastão. As mesmas regras do programa do computador. */
class HandlingActivity : ReaderActivity() {

    override val mode = Mode.HANDLING
    override val idleTone = Tone.COUNTING

    /** A janela do peso e o animal de quem ela é. */
    private var weightDialog: AlertDialog? = null
    private var weightOf: Waiting? = null

    override fun refresh() {
        val handling = app.handlings.open()
        if (handling == null) showPrevious() else showOpen(handling)
        showPanel(handling?.describe() ?: getString(R.string.task_handling), if (handling == null) R.string.handling_what else R.string.waiting)
        if (app.waiting !== weightOf) closeWeight()
        if (app.waiting != null && handling?.type == HandlingType.WEIGHING && weightDialog == null) askWeight()
    }

    override fun onStop() {
        closeWeight()
        super.onStop()
    }

    // --- em andamento

    private fun showOpen(handling: Handling) {
        val missing = app.handlings.missing(handling).size
        val ofD0 = handling.iatf != null && handling.day > 0
        showCount(
            handling.animals.toString(),
            if (ofD0) getString(R.string.count_of, handling.animals + missing) else getString(if (handling.animals == 1) R.string.animal_one else R.string.count_animals)
        )
        cards.show(app.handlings.items(handling.id).map { item ->
            val animal = app.herd.animal(item.animalId)
            val detail = HandlingRules.valueText(handling.type, item.value).ifEmpty { animal?.category.orEmpty() }.ifEmpty { item.label.prefix }
            Card(item.label.number, detail, TIME.format(Date(item.doneAt)), item.label.earTagColor) { showItem(item, animal) }
        })
        if (app.waiting != null) return showQuestion(handling)
        button(sideAction, R.string.type_animal, ::typeAnimal)
        optionAction.visibility = if (missing > 0) View.VISIBLE else View.GONE
        optionAction.text = getString(R.string.missing_button, missing)
        optionAction.setOnClickListener { showMissing(handling) }
        button(mainAction, R.string.finish) { confirmFinish(handling, missing) }
    }

    /** O rodapé enquanto o animal lido espera a resposta. */
    private fun showQuestion(handling: Handling) {
        button(sideAction, R.string.skip, ::skip)
        if (handling.type == HandlingType.WEIGHING) {
            optionAction.visibility = View.GONE
            button(mainAction, R.string.type_weight, ::askWeight)
        } else {
            button(optionAction, R.string.not_pregnant) { app.answer(HandlingRules.EMPTY) }
            button(mainAction, R.string.pregnant) { app.answer(HandlingRules.PREGNANT) }
        }
    }

    private fun button(button: android.widget.Button, text: Int, action: () -> Unit) {
        button.visibility = View.VISIBLE
        button.setText(text)
        button.setOnClickListener { action() }
    }

    private fun skip() {
        app.clearLastScan()
        refresh()
    }

    private fun askWeight() {
        closeWeight()
        val asked = app.waiting ?: return
        val field = newField().apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            // O teclado de números de alguns celulares só tem ponto, e o de outros só vírgula: valem os dois.
            keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789.,")
            imeOptions = EditorInfo.IME_ACTION_DONE
            setHint(R.string.weight)
        }
        fun save() = try {
            app.answer(field.value())
        } catch (e: HandlingRefused) {
            toast(e.message.orEmpty())
        }
        val name = asked.animal?.label ?: Label.ofTag(asked.chip)
        val dialog = AlertDialog.Builder(this)
            .setTitle(name.oneLine)
            .setView(framed(field))
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.skip) { _, _ -> skip() }
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
        field.requestFocus()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save() }
        field.setOnEditorActionListener { _, action, _ -> (action == EditorInfo.IME_ACTION_DONE).also { if (it) save() } }
        // Fechada pelo botão Voltar, o animal continua na tela à espera.
        weightDialog = dialog
        weightOf = asked
    }

    private fun closeWeight() {
        weightDialog?.dismiss()
        weightDialog = null
        weightOf = null
    }

    private fun typeAnimal() = askAnimal(R.string.include_animal, R.string.add) { text ->
        val found = app.herd.find(text)
        val chip = TagParser.parse(text)
        when {
            found.isNotEmpty() -> pickAnimal(found.filter { it.status == Animal.IN_HERD }.ifEmpty { found }) { app.handle(it) }
            chip != null -> app.type(chip.number)
            else -> toast(R.string.animal_not_found)
        }
    }

    private fun showItem(item: HandlingItem, animal: Animal?) {
        val actions = listOf(getString(R.string.open_profile), getString(R.string.remove_from_handling))
        AlertDialog.Builder(this)
            .setTitle(item.label.oneLine)
            .setItems(actions.toTypedArray()) { _, i -> if (i == 1) confirmRemove(item) else animal?.let(::showAnimal) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun confirmRemove(item: HandlingItem) = confirm(getString(R.string.unhandle, item.label.oneLine), R.string.remove) {
        app.handlings.deleteItem(item.id)
        app.clearLastScan()
        refresh()
    }

    private fun showMissing(handling: Handling) {
        val animals = app.handlings.missing(handling)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.missing_title, animals.size, animals.size + handling.animals))
            .setItems(animals.map { a -> listOf(a.label.oneLine, app.herd.describe(a)).joinToString(" · ") }.toTypedArray()) { _, i -> showAnimal(animals[i]) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun confirmFinish(handling: Handling, missing: Int) {
        val question = if (missing == 0) getString(R.string.finish_handling, handling.title)
        else resources.getQuantityString(R.plurals.finish_missing, missing, missing)
        confirm(question, R.string.finish) {
            app.handlings.finish(handling, System.currentTimeMillis())
            app.clearLastScan()
            refresh()
        }
    }

    // --- começar

    /** Primeiro as IATFs que esperam uma etapa; depois, o que já foi feito. */
    private fun showPrevious() {
        showCount("", "")
        val iatfs = app.handlings.ongoingIatfs().map { (iatf, stages) ->
            val day = HandlingRules.nextDay(stages)
            val planned = iatf.planned(day)
            val today = planned == HandlingRules.midnight(System.currentTimeMillis())
            val at = if (today) getString(R.string.stage_today, "D$day") else getString(R.string.stage_on, "D$day", formatDay(planned).take(5))
            Card(iatf.name, at, "", tone = if (today) Tone.OK else null) { newHandling(HandlingType.IATF, iatf to stages) }
        }
        val previous = app.handlings.finished()
        cards.show(iatfs + previous.map { h ->
            val place = getString(if (h.received) R.string.on_computer else R.string.on_phone)
            Card(h.title, resources.getQuantityString(R.plurals.animals, h.animals, h.animals) + " · $place", formatDay(h.date).take(5)) { showHandling(h) }
        })
        if (previous.any { !it.sent && !it.received }) button(sideAction, R.string.send, ::sendToComputer)
        else button(sideAction, R.string.find, ::findAnimal)
        optionAction.visibility = View.GONE
        button(mainAction, R.string.new_handling, ::chooseType)
    }

    private fun chooseType() {
        val types = HandlingType.entries
        AlertDialog.Builder(this)
            .setTitle(R.string.handling_what)
            .setItems(types.map { it.title }.toTypedArray()) { _, i -> newHandling(types[i], null) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun newHandling(type: HandlingType, ongoing: Pair<Iatf, List<IatfStage>>?) {
        val form = Form(this)
        val iatf = ongoing?.first
        val today = HandlingRules.midnight(System.currentTimeMillis())
        fun used(field: SuggestedField, of: HandlingType? = null) = app.handlings.suggestions(field, of)

        val stage = ongoing?.let { (i, stages) ->
            form.list(R.string.stage, i.days.map { "D$it" }, i.days.indexOf(HandlingRules.nextDay(stages))) to form.line()
        }
        val name = if (type == HandlingType.OTHER) form.text(R.string.which_handling, suggestions = used(SuggestedField.NAME)) else null
        val days = if (type == HandlingType.IATF && iatf == null) form.text(R.string.stage_days, HandlingRules.DEFAULT_DAYS) else null
        val cured = if (type == HandlingType.CURE) form.text(R.string.cured, suggestions = used(SuggestedField.REASON)) else null
        val semen = iatf?.let { form.text(R.string.semen, suggestions = used(SuggestedField.SEMEN)) }
        val inseminator = iatf?.let { form.text(R.string.inseminator, suggestions = used(SuggestedField.INSEMINATOR)) }
        val product = if (type.hasValue) null else form.text(
            when (type) { HandlingType.MEDICINE -> R.string.medicine; HandlingType.VACCINE -> R.string.vaccine; else -> R.string.product_optional },
            suggestions = used(SuggestedField.PRODUCT, type)
        )
        val dose = if (type in WITH_DOSE) form.text(R.string.dose_optional, suggestions = used(SuggestedField.DOSE)) else null
        val reason = if (type == HandlingType.MEDICINE) form.text(R.string.reason_optional, suggestions = used(SuggestedField.REASON)) else null
        val date = form.Day(if (days != null) R.string.d0_date else R.string.date, today)

        val farms = app.herd.farms()
        val last = farms.indexOfFirst { it.name == app.lastFarm }.coerceAtLeast(0)
        val farmList = if (farms.isEmpty()) null else form.list(R.string.farm, farms.map { it.name } + getString(R.string.new_farm), last)
        val newFarm = form.below(R.string.farm_name)
        newFarm.visibility = if (farms.isEmpty()) View.VISIBLE else View.GONE
        farmList?.onItemSelectedListener = onSelect { newFarm.visibility = if (it == farms.size) View.VISIBLE else View.GONE }

        val category = form.text(R.string.category_of_new, if (type == HandlingType.IATF) "Vaca" else "", Profile.CATEGORIES)
        val note = form.text(R.string.note_optional)

        if (stage != null) stage.first.onItemSelectedListener = onSelect { i ->
            val s = ongoing.second[i]
            stage.second.text = if (s.done.isEmpty()) getString(R.string.stage_planned, formatDay(ongoing.first.planned(s.day)))
            else getString(R.string.stage_done, s.done.size, s.expected.size)
            for (field in listOfNotNull(semen, inseminator)) form.setVisible(field, i == ongoing.second.lastIndex)
        }

        form.show(iatf?.name ?: type.title, R.string.start) {
            val farmName = farmList?.selectedItemPosition?.let(farms::getOrNull)?.name ?: newFarm.value().replace(Regex("\\s+"), " ")
            if (farmName.isEmpty()) throw HandlingRefused(getString(R.string.farm_needed))
            val fields = HandlingFields(
                name?.value().orEmpty(), product?.value().orEmpty(), dose?.value().orEmpty(), (cured ?: reason)?.value().orEmpty(),
                semen?.value().orEmpty(), inseminator?.value().orEmpty(), note.value()
            )
            // A fazenda nova só é criada depois de o resto ser aceito.
            app.handlings.start(
                type, { app.herd.farmNamed(farmName) }, date.value, fields, category.value(), System.currentTimeMillis(),
                iatf, stage?.let { iatf!!.days[it.first.selectedItemPosition] } ?: 0, days?.value() ?: HandlingRules.DEFAULT_DAYS
            )
            app.lastFarm = farmName
            app.clearLastScan()
            refresh()
        }
    }

    private fun onSelect(action: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) = action(position)
        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
    }

    // --- já feitos

    private fun showHandling(handling: Handling) {
        val actions = buildList<Pair<Int, () -> Unit>> {
            add(R.string.see_animals to { showAnimals(handling) })
            if (!handling.sent && !handling.received) add(R.string.continue_handling to { app.handlings.reopen(handling); refresh() })
            add(R.string.delete_handling to {
                confirm(getString(R.string.delete_handling_confirm, handling.title), R.string.delete) {
                    app.handlings.delete(handling.id)
                    refresh()
                }
            })
        }
        AlertDialog.Builder(this)
            .setTitle("${handling.title} · ${formatDay(handling.date)}")
            .setItems(actions.map { getString(it.first) }.toTypedArray()) { _, i -> actions[i].second() }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showAnimals(handling: Handling) {
        val items = app.handlings.items(handling.id)
        val lines = items.map { listOf(it.label.oneLine, HandlingRules.valueText(handling.type, it.value)).filter(String::isNotEmpty).joinToString(" · ") }
        AlertDialog.Builder(this)
            .setTitle(handling.describe())
            .setItems(lines.toTypedArray()) { _, i -> app.herd.animal(items[i].animalId)?.let(::showAnimal) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    override fun fillMenu(menu: Menu) {
        menu.item(R.string.find_animal, ::findAnimal)
        menu.item(R.string.sync, ::syncByBluetooth)
        menu.item(R.string.transfer, ::sendFile)
        menu.item(R.string.receive, ::chooseComputerFile)
        menu.item(R.string.save_file, ::saveFile)
        menu.item(R.string.set_clock, ::setClock)
        menu.item(R.string.erase_reader, ::eraseReader)
        menu.item(R.string.raw_title, ::showRawLines)
    }

    private companion object {
        val TIME = SimpleDateFormat("HH:mm", Locale("pt", "BR"))
        val WITH_DOSE = setOf(HandlingType.IATF, HandlingType.MEDICINE, HandlingType.VACCINE)
    }
}
