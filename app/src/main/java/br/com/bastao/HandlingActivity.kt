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

/**
 * Manejo: escolhe a lista do que vai ser feito e passa o bastão; cada animal recebe tudo. As mesmas regras do
 * programa do computador.
 */
class HandlingActivity : ReaderActivity() {

    override val mode = Mode.HANDLING
    override val idleTone = Tone.COUNTING

    /** A janela do peso e o animal de quem ela é. */
    private var weightDialog: AlertDialog? = null
    private var weightOf: Waiting? = null

    override fun refresh() {
        val job = app.handlings.openJob()
        if (job.isEmpty()) showPrevious() else showOpen(job)
        val task = job.singleOrNull()?.describe() ?: getString(R.string.task_handling)
        showPanel(task, if (job.isEmpty()) R.string.handling_what else R.string.waiting)
        showRow(if (job.isEmpty() || app.waiting != null || app.swapping != null) emptyList() else jobRow(job))
        if (app.waiting !== weightOf) closeWeight()
        if (app.waiting?.type == HandlingType.WEIGHING && weightDialog == null) askWeight()
    }

    override fun onStop() {
        closeWeight()
        super.onStop()
    }

    // --- em andamento

    private fun showOpen(job: List<Handling>) {
        val stage = job.firstOrNull { it.iatf != null && it.day > 0 }
        val missing = stage?.let { app.handlings.missing(it).size } ?: 0
        val passed = app.handlings.passedIn(job)
        showCount(
            (stage?.animals ?: passed.size).toString(),
            if (stage != null) getString(R.string.count_of, stage.animals + missing) else getString(if (passed.size == 1) R.string.animal_one else R.string.count_animals)
        )
        val animals = app.herd.handledIn(job.first().job)
        val list = app.handlings.current(job).map { it.id }
        cards.show(passed.map { (id, items) ->
            val label = animals[id]?.label ?: items.values.last().label
            Card(label.number, whatWasDone(items, list).ifEmpty { animals[id]?.category.orEmpty() }.ifEmpty { label.prefix },
                TIME.format(Date(items.values.maxOf { it.doneAt })), label.earTagColor) { showPassed(id, label) }
        })
        if (app.swapping != null) {
            button(sideAction, R.string.cancel, ::skip)
            optionAction.visibility = View.GONE
            return button(mainAction, R.string.type_number) { askTag(R.string.swap_tag, app::type) }
        }
        if (app.waiting != null) return showQuestion()
        button(sideAction, R.string.type_animal, ::typeAnimal)
        optionAction.visibility = if (missing > 0) View.VISIBLE else View.GONE
        optionAction.text = getString(R.string.missing_button, missing)
        optionAction.setOnClickListener { stage?.let(::showMissing) }
        button(mainAction, R.string.finish) { confirmFinish(missing) }
    }

    /** Os pesos e os resultados; e a lista do animal, se não é a de agora. */
    private fun whatWasDone(items: Map<Handling, HandlingItem>, list: List<Long>): String {
        val texts = items.filter { it.key.type.hasValue }.map { (h, i) -> HandlingRules.valueText(h.type, i.value) }
        val done = items.keys.filter { it.type != HandlingType.SWAP }
        return (texts + if (done.map { it.id } == list) emptyList() else items.keys.filterNot { it.type.hasValue }.map { it.title }).joinToString(" · ")
    }

    private fun jobRow(job: List<Handling>): List<Choosable> {
        val current = app.handlings.current(job)
        val lists = app.handlings.jobLists(job)
        val names = shortNames(lists)
        return lists.mapIndexed { i, list ->
            Choosable(names[i], list == current) { app.handlings.useList(list.map { it.id }); refresh() }
        } + Choosable(getString(R.string.change_list)) { changeList(null) } + Choosable(getString(R.string.swap_tag), action = ::swapTag)
    }

    /** A lista que tem nome aparece por ele, e as outras pela diferença para ela, como no computador. */
    private fun shortNames(lists: List<List<Handling>>): List<String> {
        val saved = app.handlings.lists.all().filter { it.name.isNotEmpty() }
        val planned = lists.map { it.map(Handling::planned) }
        val named = planned.map { items -> saved.firstOrNull { it.identity() == SavedList.identityOf(items) } }
        val base = named.firstNotNullOfOrNull { it }
        return planned.mapIndexed { i, items -> named[i]?.name ?: SavedList.shortName(items, base) }
    }

    /** Liga e desliga os manejos dos próximos animais ou, com [animalId], o que um animal só recebeu. */
    private fun changeList(animalId: Long?) {
        val job = app.handlings.openJob().filter { it.type != HandlingType.SWAP }
        if (job.isEmpty()) return
        val animal = animalId?.let { app.herd.animal(it) ?: return }
        val done = animal?.let { a -> app.handlings.itemsOf(job, a.id).keys.map { it.id } }
        lateinit var dialog: AlertDialog
        dialog = AlertDialog.Builder(this)
            .setTitle(if (animal == null) getString(R.string.next_animals) else getString(R.string.only_this, animal.label.oneLine))
            .setMultiChoiceItems(job.map { it.title }.toTypedArray(), job.map { done?.contains(it.id) ?: it.inList }.toBooleanArray()) { _, i, on ->
                if (animal == null) app.handlings.setInList(job[i].id, on)
                else try {
                    app.change(job[i], app.herd.animal(animal.id) ?: animal, on)
                    // Falta o peso ou o resultado, ou não sobrou nada nele: a resposta está na tela.
                    if (app.waiting != null || app.lastScan?.result == ScanResult.TAKEN_OUT) dialog.dismiss()
                } catch (e: HandlingRefused) {
                    toast(e.message.orEmpty())
                    dialog.listView.setItemChecked(i, !on)
                }
                refresh()
            }
            .setPositiveButton(R.string.done, null)
            .setNeutralButton(R.string.add_handling) { _, _ -> addHandling(animal) }
            .apply { if (animal == null && app.handlings.lists.all().isNotEmpty()) setNegativeButton(R.string.lists) { _, _ -> chooseSaved() } }
            .show()
    }

    private fun addHandling(animal: Animal?) {
        val hasIatf = app.handlings.openJob().any { it.iatf != null }
        val ongoing = if (hasIatf) emptyList() else app.handlings.ongoingIatfs()
        val types = HandlingType.LISTABLE.filter { it != HandlingType.IATF || !hasIatf }
        val names = ongoing.map { (iatf, stages) -> getString(R.string.iatf_ongoing, iatf.name, HandlingRules.nextDay(stages)) } +
            types.map { if (it == HandlingType.IATF) getString(R.string.new_iatf) else it.title }
        fun add(item: Planned) {
            val id = app.handlings.add(item, inList = animal == null, now = System.currentTimeMillis())
            if (animal != null) app.change(app.handlings.openJob().first { it.id == id }, app.herd.animal(animal.id) ?: animal, true)
            refresh()
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.add_handling)
            .setItems(names.toTypedArray()) { _, i ->
                val iatf = ongoing.getOrNull(i)
                planHandling(if (iatf != null) HandlingType.IATF else types[i - ongoing.size], iatf, R.string.add, onPlan = ::add)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun chooseSaved() {
        val saved = app.handlings.lists.all()
        AlertDialog.Builder(this)
            .setTitle(R.string.lists)
            .setItems(saved.map { it.title }.toTypedArray()) { _, i -> useSaved(saved[i]) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** O rodapé enquanto o animal lido espera a resposta. */
    private fun showQuestion() {
        button(sideAction, R.string.skip, ::skip)
        if (app.waiting?.type == HandlingType.WEIGHING) {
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
        app.dropUnused()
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
            else -> createAnimal(text)
        }
    }

    /** Um animal sem chip e sem perfil: basta dizer de onde é o número. */
    private fun createAnimal(number: String) {
        val colors = NumberedTag.COLORS.filter { NumberedTag.key(it, number) != null }
        val options = listOf(getString(R.string.fire_brand)) + colors.map { getString(R.string.ear_tag_of, it.lowercase()) }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.create_as, number))
            .setItems(options.toTypedArray()) { _, i ->
                if (i == 0) app.handleNew(brand = number) else app.handleNew(visual = NumberedTag.key(colors[i - 1], number).orEmpty())
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- troca de brinco

    private fun swapTag() {
        val job = app.handlings.openJob()
        val last = if (app.lastScan == null) null else app.handlings.passedIn(job).firstOrNull()?.first?.let(app.herd::animal)
        if (last == null) return typeForSwap()
        AlertDialog.Builder(this)
            .setTitle(R.string.swap_of_whom)
            .setItems(arrayOf(getString(R.string.on_screen, last.label.oneLine), getString(R.string.type_other))) { _, i ->
                if (i == 0) askWhy(last) else typeForSwap()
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

    private fun showPassed(animalId: Long, label: Label) {
        val actions = listOf(R.string.change_only_this, R.string.open_profile, R.string.remove_from_handling)
        AlertDialog.Builder(this)
            .setTitle(label.oneLine)
            .setItems(actions.map(::getString).toTypedArray()) { _, i ->
                when (i) {
                    0 -> changeList(animalId)
                    1 -> app.herd.animal(animalId)?.let(::showAnimal)
                    else -> confirmRemove(animalId, label)
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun confirmRemove(animalId: Long, label: Label) = confirm(getString(R.string.unhandle, label.oneLine), R.string.remove) {
        try {
            app.handlings.remove(animalId)
        } catch (e: HandlingRefused) {
            toast(e.message.orEmpty())
        }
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

    private fun confirmFinish(missing: Int) {
        val question = if (missing == 0) getString(R.string.finish_job) else resources.getQuantityString(R.plurals.finish_missing, missing, missing)
        confirm(question, R.string.finish) {
            app.handlings.finish(System.currentTimeMillis())
            app.clearLastScan()
            refresh()
        }
    }

    // --- começar

    /** Primeiro as IATFs que esperam uma etapa e as listas guardadas; depois, o que já foi feito. */
    private fun showPrevious() {
        showCount("", "")
        val iatfs = app.handlings.ongoingIatfs().map { (iatf, stages) ->
            val day = HandlingRules.nextDay(stages)
            val planned = iatf.planned(day)
            val today = planned == HandlingRules.midnight(System.currentTimeMillis())
            val at = if (today) getString(R.string.stage_today, "D$day") else getString(R.string.stage_on, "D$day", formatDay(planned).take(5))
            Card(iatf.name, at, "", tone = if (today) Tone.OK else null) { startOne(HandlingType.IATF, iatf to stages) }
        }
        val lists = app.handlings.lists.all()
        val named = lists.filter { it.name.isNotEmpty() }
        val saved = lists.map { list ->
            // A que não tem nome aparece pela mais parecida, para não haver dois cartões cortados no mesmo ponto.
            val title = list.name.ifEmpty { named.map { SavedList.shortName(list.items, it) }.minByOrNull { it.length } ?: list.titles }
            Card(title, if (title == list.titles) "" else list.titles, "") { useSaved(list) }
        }
        val previous = app.handlings.finished()
        cards.show(iatfs + saved + previous.map { h ->
            val place = getString(if (h.received) R.string.on_computer else R.string.on_phone)
            Card(h.title, resources.getQuantityString(R.plurals.animals, h.animals, h.animals) + " · $place", formatDay(h.date).take(5)) { showHandling(h) }
        })
        if (previous.any { !it.sent && !it.received }) button(sideAction, R.string.send, ::sendToComputer)
        else button(sideAction, R.string.find, ::findAnimal)
        optionAction.visibility = View.GONE
        button(mainAction, R.string.new_handling, ::chooseType)
    }

    private fun chooseType() {
        val types = HandlingType.LISTABLE
        AlertDialog.Builder(this)
            .setTitle(R.string.handling_what)
            .setItems((types.map { it.title } + getString(R.string.new_list)).toTypedArray()) { _, i ->
                types.getOrNull(i)?.let { startOne(it, null) } ?: composeList(null)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun startOne(type: HandlingType, ongoing: Pair<Iatf, List<IatfStage>>?) {
        val form = Form(this)
        val item = itemFields(form, type, ongoing)
        val where = whereFields(form, type == HandlingType.IATF, isD0 = type == HandlingType.IATF && ongoing == null)
        val note = form.text(R.string.note_optional)
        form.show(ongoing?.first?.name ?: type.title, R.string.start) {
            val plan = item()
            start(listOf(plan.copy(fields = plan.fields.copy(note = note.value()))), where())
        }
    }

    private class Where(val farm: String, val date: Long, val category: String)

    private fun start(plan: List<Planned>, where: Where) {
        // A fazenda nova só é criada depois de o resto ser aceito.
        app.handlings.start(plan, { app.herd.farmNamed(where.farm) }, where.date, where.category, System.currentTimeMillis())
        app.lastFarm = where.farm
        app.clearLastScan()
        refresh()
    }

    /** Dia, fazenda e categoria: só ao começar o trabalho. */
    private fun whereFields(form: Form, females: Boolean, isD0: Boolean): () -> Where {
        val date = form.Day(if (isD0) R.string.d0_date else R.string.date, HandlingRules.midnight(System.currentTimeMillis()))
        val farms = app.herd.farms()
        val last = farms.indexOfFirst { it.name == app.lastFarm }.coerceAtLeast(0)
        val farmList = if (farms.isEmpty()) null else form.list(R.string.farm, farms.map { it.name } + getString(R.string.new_farm), last)
        val newFarm = form.below(R.string.farm_name)
        newFarm.visibility = if (farms.isEmpty()) View.VISIBLE else View.GONE
        farmList?.onItemSelectedListener = onSelect { newFarm.visibility = if (it == farms.size) View.VISIBLE else View.GONE }
        val category = form.text(R.string.category_of_new, if (females) "Vaca" else "", Profile.CATEGORIES)
        return {
            val farm = farmList?.selectedItemPosition?.let(farms::getOrNull)?.name ?: newFarm.value().replace(Regex("\\s+"), " ")
            if (farm.isEmpty()) throw HandlingRefused(getString(R.string.farm_needed))
            Where(farm, date.value, category.value())
        }
    }

    /** O que cada manejo pede. [forList]: numa lista guardada, a IATF diz também a etapa. Devolve como ler o que foi escrito. */
    private fun itemFields(form: Form, type: HandlingType, ongoing: Pair<Iatf, List<IatfStage>>?, forList: Boolean = false): () -> Planned {
        val iatf = ongoing?.first
        fun used(field: SuggestedField, of: HandlingType? = null) = app.handlings.suggestions(field, of)
        val stage = ongoing?.let { (i, stages) ->
            form.list(R.string.stage, i.days.map { "D$it" }, i.days.indexOf(HandlingRules.nextDay(stages))) to form.line()
        }
        val name = when (type) {
            HandlingType.OTHER -> form.text(R.string.which_handling, suggestions = (used(SuggestedField.NAME) + SOME_OTHERS).distinctBy { it.lowercase() })
            HandlingType.PLACE -> form.text(R.string.which_lot, suggestions = app.herd.allLots())
            else -> null
        }
        val days = if (type == HandlingType.IATF && iatf == null) form.text(R.string.stage_days, HandlingRules.DEFAULT_DAYS) else null
        val listStage = if (days != null && forList) form.text(R.string.stage, "D0") else null
        val cured = if (type == HandlingType.CURE) form.text(R.string.cured, suggestions = used(SuggestedField.REASON, type)) else null
        val semen = iatf?.let { form.text(R.string.semen, suggestions = used(SuggestedField.SEMEN)) }
        val inseminator = iatf?.let { form.text(R.string.inseminator, suggestions = used(SuggestedField.INSEMINATOR)) }
        val product = if (type.hasValue || type == HandlingType.PLACE) null else form.text(
            when (type) { HandlingType.MEDICINE -> R.string.medicine; HandlingType.VACCINE -> R.string.vaccine; else -> R.string.product_optional },
            suggestions = used(SuggestedField.PRODUCT, type)
        )
        val dose = if (type in WITH_DOSE) form.text(R.string.dose_optional, suggestions = used(SuggestedField.DOSE)) else null
        val reason = if (type == HandlingType.MEDICINE) form.text(R.string.reason_optional, suggestions = used(SuggestedField.REASON, type)) else null
        if (stage != null) stage.first.onItemSelectedListener = onSelect { i ->
            val s = ongoing.second[i]
            stage.second.text = if (s.done.isEmpty()) getString(R.string.stage_planned, formatDay(ongoing.first.planned(s.day)))
            else getString(R.string.stage_done, s.done.size, s.expected.size)
            for (field in listOfNotNull(semen, inseminator)) form.setVisible(field, i == ongoing.second.lastIndex)
        }
        return {
            val fields = HandlingFields(
                name?.value().orEmpty(), product?.value().orEmpty(), dose?.value().orEmpty(), (cured ?: reason)?.value().orEmpty(),
                semen?.value().orEmpty(), inseminator?.value().orEmpty()
            )
            HandlingRules.missingField(type, fields)?.let { throw HandlingRefused(it) }
            val allDays = iatf?.days ?: HandlingRules.parseDays(days?.value() ?: HandlingRules.DEFAULT_DAYS)
            val day = stage?.let { allDays[it.first.selectedItemPosition] } ?: listStage?.let { it.value().filter(Char::isDigit).toIntOrNull() ?: -1 } ?: 0
            if (day !in allDays) throw HandlingRefused(getString(R.string.no_such_stage))
            Planned(type, fields, iatf, day, allDays)
        }
    }

    /** Pergunta o que falta de um manejo. A pesagem e o diagnóstico não pedem nada. */
    private fun planHandling(type: HandlingType, ongoing: Pair<Iatf, List<IatfStage>>?, action: Int, forList: Boolean = false, onPlan: (Planned) -> Unit) {
        if (type.hasValue) {
            return try { onPlan(Planned(type)) } catch (e: HandlingRefused) { toast(e.message.orEmpty()) }
        }
        val form = Form(this)
        val item = itemFields(form, type, ongoing, forList)
        form.show(ongoing?.first?.name ?: type.title, action) { onPlan(item()) }
    }

    // --- listas guardadas

    /** Começa um trabalho com a lista ou, no meio de um, passa a usá-la. Pede só o que muda a cada vez. */
    private fun useSaved(list: SavedList) {
        val job = app.handlings.openJob()
        val inJob = job.firstOrNull { it.iatf != null }
        val item = list.iatf
        val ongoing = if (item == null || item.day == 0 || inJob != null) emptyList()
        else app.handlings.ongoingIatfs().filter { item.day in it.first.days }.sortedBy { HandlingRules.nextDay(it.second) != item.day }
        val last = item != null && item.day > 0 && item.day == item.days.last()
        val form = Form(this)
        val iatf = if (ongoing.isEmpty()) null else form.list(R.string.iatf, ongoing.map { it.first.name })
        val semen = if (last) form.text(R.string.semen, suggestions = app.handlings.suggestions(SuggestedField.SEMEN)) else null
        val inseminator = if (last) form.text(R.string.inseminator, suggestions = app.handlings.suggestions(SuggestedField.INSEMINATOR)) else null
        fun plan() = list.items.map { i ->
            if (i.type != HandlingType.IATF) return@map i
            // Com uma IATF já no trabalho, é a etapa dela que vale.
            inJob?.planned() ?: i.copy(
                iatf = iatf?.let { ongoing[it.selectedItemPosition].first },
                fields = i.fields.copy(semen = semen?.value().orEmpty(), inseminator = inseminator?.value().orEmpty())
            )
        }
        if (job.isEmpty()) {
            val where = whereFields(form, females = item != null, isD0 = item?.day == 0)
            form.show(list.title, R.string.start, R.string.edit_or_delete to { editSaved(list) }) { start(plan(), where()) }
            return
        }
        fun use() {
            app.handlings.addAll(plan(), System.currentTimeMillis())
            refresh()
        }
        if (iatf == null && semen == null) return try { use() } catch (e: HandlingRefused) { toast(e.message.orEmpty()) }
        form.show(list.title, R.string.use, onSave = ::use)
    }

    private fun editSaved(list: SavedList) {
        AlertDialog.Builder(this)
            .setTitle(list.title)
            .setItems(arrayOf(getString(R.string.change), getString(R.string.delete))) { _, i ->
                if (i == 0) composeList(list) else confirm(getString(R.string.delete_list, list.title), R.string.delete) {
                    app.handlings.lists.delete(list)
                    refresh()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Monta uma lista antes do trabalho. Tocar num manejo tira ele. */
    private fun composeList(old: SavedList?, items: List<Planned> = old?.items.orEmpty()) {
        AlertDialog.Builder(this)
            .setTitle(if (old == null) R.string.new_list_title else R.string.edit_list)
            .setItems((items.map { it.title } + getString(R.string.add_to_list)).toTypedArray()) { _, i ->
                val item = items.getOrNull(i)
                if (item == null) chooseForList(old, items)
                else AlertDialog.Builder(this).setMessage(getString(R.string.take_from_list, item.title))
                    .setPositiveButton(R.string.remove) { _, _ -> composeList(old, items - item) }
                    .setNegativeButton(R.string.cancel) { _, _ -> composeList(old, items) }
                    .show()
            }
            .setNegativeButton(R.string.cancel, null)
            .apply { if (items.isNotEmpty()) setPositiveButton(R.string.save) { _, _ -> nameList(old, items) } }
            .show()
    }

    private fun chooseForList(old: SavedList?, items: List<Planned>) {
        val types = HandlingType.LISTABLE
        AlertDialog.Builder(this)
            .setTitle(R.string.add_handling)
            .setItems(types.map { it.title }.toTypedArray()) { _, i ->
                planHandling(types[i], null, R.string.add, forList = true) { composeList(old, items + it) }
            }
            .setNegativeButton(R.string.cancel) { _, _ -> composeList(old, items) }
            .show()
    }

    private fun nameList(old: SavedList?, items: List<Planned>) {
        val form = Form(this)
        val name = form.text(R.string.list_name, old?.name.orEmpty(), hint = R.string.list_name_hint)
        form.show(items.joinToString(" + ") { it.title }, R.string.save, R.string.back to { composeList(old, items) }) {
            app.handlings.lists.save(name.value(), items, old)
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
                    try { app.handlings.delete(handling) } catch (e: HandlingRefused) { toast(e.message.orEmpty()) }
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
        val SOME_OTHERS = listOf("Brinco de mosca", "Castração", "Desmama")
        val WITH_DOSE = setOf(HandlingType.IATF, HandlingType.MEDICINE, HandlingType.VACCINE)
    }
}
