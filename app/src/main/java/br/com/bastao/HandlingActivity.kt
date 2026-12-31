package br.com.bastao

import android.app.AlertDialog
import android.text.InputType
import android.view.Menu
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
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

    /** A janela da pergunta e o animal de quem ela é. */
    private var questionDialog: AlertDialog? = null
    private var questionOf: Waiting? = null

    /** O Histórico, lido do banco uma vez ao abrir: ele é redesenhado a cada leitura e a cada mudança do bastão. */
    private var past: List<PastJob>? = null
    private var filter: HandlingType? = null

    /** Sem manejo aberto, a leitura não grava: mostra a ficha do animal. */
    override val scanShowsAnimal get() = app.handlings.open() == null

    override val weighs get() = app.handlings.openJob().any { it.type == HandlingType.WEIGHING && it.inList } || app.waiting?.type == HandlingType.WEIGHING

    override fun onStart() {
        past = null // um arquivo do computador pode ter chegado enquanto a tela estava fora
        super.onStart()
    }

    override fun showSheet(sheet: Sheet): Boolean = when (sheet) {
        Sheet.History -> { showHistory(); true }
        is Sheet.Job -> showJob(sheet)
        else -> super.showSheet(sheet)
    }

    override fun refreshTask() {
        past = null
        val job = app.handlings.openJob()
        if (job.isEmpty()) showPrevious() else showOpen(job)
        val task = job.singleOrNull()?.describe() ?: getString(R.string.task_handling)
        showPanel(task, if (job.isEmpty()) R.string.handling_what else R.string.waiting)
        val asked = app.waiting
        showRow(when {
            job.isEmpty() || app.swapping != null || app.confirming != null -> emptyList()
            asked?.type == HandlingType.DIAGNOSIS -> listOf(Choosable(getString(R.string.pregnant_with_days), action = ::askPregnantDays))
            asked != null -> emptyList()
            else -> jobRow(job)
        })
        if (asked !== questionOf || app.confirming != null) closeQuestion()
        // Com a balança mandando o peso, ele entra sozinho: a janela para digitar só abre se a pessoa pedir.
        val fromScale = asked?.type == HandlingType.WEIGHING && app.scale.works
        if (asked != null && !fromScale && app.confirming == null && asked.type != HandlingType.DIAGNOSIS && questionDialog == null) askValue()
    }

    override fun onStop() {
        closeQuestion()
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
        if (showSwap() || showConfirming()) return
        if (app.waiting != null) return showQuestion()
        button(sideAction, R.string.type_animal, ::typeAnimal)
        optionAction.visibility = if (missing > 0) View.VISIBLE else View.GONE
        optionAction.text = getString(R.string.missing_button, missing)
        optionAction.setOnClickListener { stage?.let(::showMissing) }
        button(mainAction, R.string.finish, ::finishJob)
    }

    /** As respostas; e a lista do animal, se não é a de agora. */
    private fun whatWasDone(items: Map<Handling, HandlingItem>, list: List<Long>): String {
        val texts = items.filter { it.key.type.hasValue }.map { (h, i) -> HandlingRules.doneText(h, i.value) }
        val done = items.keys.filter { it.type != HandlingType.SWAP }
        return (texts + if (done.map { it.id } == list) emptyList() else items.keys.filterNot { it.type.hasValue }.map { it.title }).joinToString(" · ")
    }

    private fun jobRow(job: List<Handling>): List<Choosable> {
        val current = app.handlings.current(job)
        val lists = app.handlings.jobLists(job)
        val names = shortNames(lists)
        return lists.mapIndexed { i, list ->
            Choosable(names[i], list == current) { app.handlings.useList(list.map { it.id }); refresh() }
        } + Choosable(getString(R.string.change_list)) { changeList(null) } + Choosable(getString(R.string.swap_tag)) {
            swapTag(if (app.lastScan == null) null else app.handlings.passedIn(app.handlings.openJob()).firstOrNull()?.first?.let(app.herd::animal))
        }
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
                    // Falta uma resposta, ou não sobrou nada nele: a resposta está na tela.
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
        fun add(item: Planned) {
            val id = app.handlings.add(item, inList = animal == null, now = System.currentTimeMillis())
            if (animal != null) app.change(app.handlings.openJob().first { it.id == id }, app.herd.animal(animal.id) ?: animal, true)
            refresh()
        }
        val stages = ongoing.map { o ->
            getString(R.string.iatf_ongoing, o.first.name, HandlingRules.nextDay(o.second)) to
                { planHandling(HandlingType.IATF, o, R.string.add, onPlan = ::add) }
        }
        pickType(R.string.add_handling, first = stages, withIatf = !hasIatf, iatfTitle = R.string.new_iatf) { type, ready ->
            if (ready != null) add(ready) else planHandling(type, null, R.string.add, onPlan = ::add)
        }
    }

    /** Os manejos mais usados e, em "Mais manejos…", os outros. O que já vem pronto, como Cio, só tem o nome. */
    private fun pickType(
        title: Int, first: List<Pair<String, () -> Unit>> = emptyList(), last: List<Pair<String, () -> Unit>> = emptyList(),
        withIatf: Boolean = true, iatfTitle: Int = R.string.iatf, onCancel: () -> Unit = {}, onPick: (HandlingType, Planned?) -> Unit
    ) {
        fun show(options: List<Pair<String, () -> Unit>>) {
            AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(options.map { it.first }.toTypedArray()) { _, i -> options[i].second() }
                .setNegativeButton(R.string.cancel) { _, _ -> onCancel() }
                .show()
        }
        fun option(type: HandlingType, name: String = type.title) = name to { onPick(type, null) }
        val more = HandlingType.MORE.map { option(it) } +
            HandlingRules.READY.map { name -> name to { onPick(HandlingType.OTHER, Planned(HandlingType.OTHER, HandlingFields(name))) } } +
            option(HandlingType.OTHER, getString(R.string.other_named))
        val main = HandlingType.MAIN.filter { withIatf || it != HandlingType.IATF }
            .map { if (it == HandlingType.IATF) option(it, getString(iatfTitle)) else option(it) }
        show(first + main + (getString(R.string.more_handlings) to { show(more) }) + last)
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
        if (app.waiting?.type != HandlingType.DIAGNOSIS) {
            optionAction.visibility = View.GONE
            button(mainAction, if (app.waiting?.type == HandlingType.WEIGHING) R.string.type_weight else R.string.answer, ::askValue)
        } else {
            button(optionAction, R.string.not_pregnant) { app.answer(HandlingRules.EMPTY) }
            button(mainAction, R.string.pregnant) { app.answer(HandlingRules.PREGNANT) }
        }
    }

    private fun skip() {
        app.dropUnused()
        app.clearLastScan()
        refresh()
    }

    /** Um campo para cada parte da resposta. */
    private fun askValue() {
        closeQuestion()
        val asked = app.waiting ?: return
        val form = Form(this)
        val answers = HandlingRules.VALUES.getValue(asked.type).map { part ->
            form.answer(part.label, number = part.limits != null)
        }
        val name = asked.animal?.label ?: Label.ofTag(asked.chip)
        // Fechada pelo botão Voltar, o animal continua na tela à espera.
        questionDialog = form.show(name.oneLine, R.string.save, R.string.skip to ::skip) { app.answer(answers.map { it.value() }) }
        form.typeInto(answers)
        questionOf = asked
    }

    private fun askPregnantDays() {
        val form = Form(this)
        val days = form.answer(getString(R.string.pregnant_days), number = true)
        questionDialog = form.show(getString(R.string.pregnant), R.string.save) { app.answer("${HandlingRules.PREGNANT} ${days.value()}") }
        form.typeInto(listOf(days))
        questionOf = app.waiting
    }

    private fun closeQuestion() {
        questionDialog?.dismiss()
        questionDialog = null
        questionOf = null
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

    /** Sem pergunta: a tela seguinte é o resumo do trabalho, e nela dá para continuar. */
    private fun finishJob() {
        val key = app.handlings.open()?.let { it.job.ifEmpty { it.key } } ?: return
        app.handlings.finish(System.currentTimeMillis())
        app.clearLastScan()
        openSheet(Sheet.Job(key, finished = true))
    }

    // --- começar

    /** As IATFs que esperam uma etapa e as listas guardadas. O que já foi feito está no Histórico. */
    private fun showPrevious() {
        showCount("", "")
        val iatfs = app.handlings.ongoingIatfs().map { (iatf, stages) ->
            val day = HandlingRules.nextDay(stages)
            val planned = iatf.planned(day)
            val now = HandlingRules.midnight(System.currentTimeMillis())
            val today = planned == now
            val late = ((now - planned) / (24 * 60 * 60 * 1000.0)).let(Math::round).toInt()
            val stage = stages.first { it.day == day }
            val left = if (stage.done.isEmpty()) 0 else (stage.expected - stage.done).size
            val at = listOf(
                when {
                    today -> getString(R.string.stage_today, "D$day")
                    late > 0 -> resources.getQuantityString(R.plurals.stage_late, late, "D$day", late)
                    else -> getString(R.string.stage_on, "D$day", formatDay(planned).take(5))
                },
                if (left > 0) resources.getQuantityString(R.plurals.still_missing, left, left) else ""
            ).filter { it.isNotEmpty() }.joinToString(" · ")
            Card(iatf.name, at, "", tone = if (today) Tone.OK else if (late > 0) Tone.REPEATED else null) { startOne(HandlingType.IATF, iatf to stages) }
        }
        val lists = app.handlings.lists.all()
        val named = lists.filter { it.name.isNotEmpty() }
        val saved = lists.map { list ->
            // A que não tem nome aparece pela mais parecida, para não haver dois cartões cortados no mesmo ponto.
            val title = list.name.ifEmpty { named.map { SavedList.shortName(list.items, it) }.minByOrNull { it.length } ?: list.titles }
            Card(title, if (title == list.titles) "" else list.titles, "") { useSaved(list) }
        }
        cards.show(iatfs + saved)
        if (app.handlings.toSend().isNotEmpty()) button(sideAction, R.string.sync_short, ::sendToComputer)
        else button(sideAction, R.string.find, ::findAnimal)
        button(optionAction, R.string.history) { openSheet(Sheet.History) }
        button(mainAction, R.string.new_handling, ::chooseType)
    }

    private fun chooseType() {
        pickType(R.string.handling_what, last = listOf(getString(R.string.new_list) to { composeList(null) })) { type, ready ->
            startOne(type, null, ready)
        }
    }

    private fun startOne(type: HandlingType, ongoing: Pair<Iatf, List<IatfStage>>?, ready: Planned? = null) {
        val form = Form(this)
        val item = if (ready != null) ({ ready }) else itemFields(form, type, ongoing)
        val where = whereFields(form, type.onlyFemales, isD0 = type == HandlingType.IATF && ongoing == null)
        val note = form.text(R.string.note_optional)
        form.show(ongoing?.first?.name ?: ready?.title ?: type.title, R.string.start) {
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
        val product = if (type.asksNothing || type == HandlingType.PLACE) null else form.text(
            when (type) { HandlingType.MEDICINE -> R.string.medicine; HandlingType.VACCINE -> R.string.vaccine
                HandlingType.MATING -> R.string.bull; HandlingType.GENETICS -> R.string.procedure; else -> R.string.product_optional },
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

    /** Pergunta o que falta de um manejo. Os que só têm a resposta de cada animal não pedem nada. */
    private fun planHandling(type: HandlingType, ongoing: Pair<Iatf, List<IatfStage>>?, action: Int, forList: Boolean = false, onPlan: (Planned) -> Unit) {
        if (type.asksNothing) {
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
        pickType(R.string.add_handling, onCancel = { composeList(old, items) }) { type, ready ->
            if (ready != null) composeList(old, items + ready)
            else planHandling(type, null, R.string.add, forList = true) { composeList(old, items + it) }
        }
    }

    private fun nameList(old: SavedList?, items: List<Planned>) {
        val form = Form(this)
        val name = form.text(R.string.list_name, old?.name.orEmpty(), hint = R.string.list_name_hint)
        form.show(items.joinToString(" + ") { it.title }, R.string.save, R.string.back to { composeList(old, items) }) {
            app.handlings.lists.save(name.value(), items, old)
            refresh()
        }
    }

    // --- já feitos

    private fun pastJobs() = past ?: app.handlings.pastJobs().also { past = it }

    /** Um cartão por dia de curral, o mais novo em cima. Os botões do alto deixam só um tipo: a última vacina, a última pesagem. */
    private fun showHistory() {
        val all = pastJobs()
        if (filter != null && all.none { filter in it.types }) filter = null
        val only = filter
        val jobs = all.filter { only == null || only in it.types }
        showSheetPanel(getString(R.string.history), big = null)
        val types = all.flatMap { it.types }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
        fun choose(type: HandlingType?) { filter = type; refresh(); findViewById<android.widget.ListView>(R.id.list).setSelection(0) }
        showRow(if (types.size < 2) emptyList() else listOf(Choosable(getString(R.string.all), only == null) { choose(null) }) +
            types.map { type -> Choosable(type.title, only == type) { choose(type) } })
        val now = System.currentTimeMillis()
        val farms = all.map { it.farm.lowercase() }.distinct().size > 1
        cards.show(jobs.map { job ->
            Card(
                PastRules.dayText(job.date, now), job.title(only), if (farms) job.farm else "", big = job.animals.size.toString(),
                badge = if (job.pending) getString(R.string.to_send) else "", detailLines = 2
            ) { openSheet(Sheet.Job(job.key)) }
        }.ifEmpty { listOf(Card(getString(R.string.history_empty), "", "", onClick = null)) })
        button(sideAction, R.string.back, ::closeSheet)
        optionAction.visibility = View.GONE
        button(mainAction, R.string.find_animal, ::findAnimal)
    }

    /** Um dia de curral: quantos passaram, a média, e cada animal com o que é só dele. Logo depois de finalizar, é o resumo do trabalho. */
    private fun showJob(sheet: Sheet.Job): Boolean {
        val job = pastJobs().firstOrNull { it.key == sheet.key } ?: return false
        val now = System.currentTimeMillis()
        val missed = app.handlings.missed(job, now)
        if (sheet.missed) return showMissed(job, missed)
        val summary = listOfNotNull(
            getString(if (job.animals.size == 1) R.string.animal_one else R.string.count_animals),
            job.averageKg?.let { getString(R.string.average_kg, it) },
            job.pregnant.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.pregnant_count, it, it) },
            job.empty.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.empty_count, it, it) },
        ).joinToString(" · ")
        val tone = if (sheet.finished) Tone.OK else idleTone
        val info = android.text.SpannableStringBuilder(summary).append("\n").append(job.partsLine)
        if (missed.animals.isNotEmpty()) {
            info.append("\n")
            val from = info.length
            info.append(missedText(missed))
            info.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), from, info.length, 0)
            info.setSpan(android.text.style.ForegroundColorSpan(if (tone == Tone.OK) tone.text else Tone.REPEATED.background), from, info.length, 0)
        }
        val day = PastRules.dayText(job.date, now)
        showSheetPanel(
            if (sheet.finished) getString(R.string.handling_finished) else day, job.animals.size.toString(), info,
            place = if (sheet.finished) "" else job.farm, tone = tone
        )
        cards.show(job.animals.map { a ->
            Card(a.label.number, job.lacks(a).ifEmpty { if (a.label.earTagColor.isEmpty()) a.label.prefix else "" }, "",
                big = job.answers(a), bigSp = 20f, numberColor = a.label.earTagColor) {
                app.herd.animal(a.id)?.let(::showAnimal) ?: toast(R.string.animal_not_found)
            }
        })
        fun goOn() {
            if (app.handlings.open() == null) app.handlings.reopen(job.local.first { it.type != HandlingType.SWAP })
            closeSheets()
        }
        val lacking = missed.animals.size
        if (lacking > 0) {
            button(optionAction, R.string.missed_button) { openSheet(sheet.copy(missed = true)) }
            optionAction.text = getString(R.string.missed_button, lacking)
        } else optionAction.visibility = View.GONE
        if (sheet.finished) {
            if (job.canContinue) button(sideAction, R.string.go_on, ::goOn) else button(sideAction, R.string.history) { closeSheets(); openSheet(Sheet.History) }
            mainStep(R.string.done, ::closeSheets)
        } else {
            button(sideAction, R.string.back, ::closeSheet)
            if (job.canContinue) button(mainAction, R.string.go_on, ::goOn) else mainAction.visibility = View.GONE
        }
        return true
    }

    private fun missedText(missed: Missed): String = when (missed.lots.size) {
        1 -> resources.getQuantityString(R.plurals.missed_of_lot, missed.animals.size, missed.animals.size, missed.lots.single())
        else -> resources.getQuantityString(R.plurals.missed_of_lots, missed.animals.size, missed.animals.size, missed.lots.size)
    }

    /** Só quem faltou: os do mesmo lote que não passaram. */
    private fun showMissed(job: PastJob, missed: Missed): Boolean {
        if (missed.animals.isEmpty()) return false
        showSheetPanel(missedText(missed), big = null)
        cards.show(missed.animals.map { a ->
            Card(a.label.number, app.herd.whoIs(a).ifEmpty { a.label.prefix }, "", numberColor = a.label.earTagColor) { showAnimal(a) }
        })
        button(sideAction, R.string.back, ::closeSheet)
        optionAction.visibility = View.GONE
        mainAction.visibility = View.GONE
        return true
    }

    private fun deleteJob(job: PastJob) = confirm(getString(R.string.delete_handling_confirm, job.title()), R.string.delete) {
        try { job.local.forEach(app.handlings::delete) } catch (e: HandlingRefused) { toast(e.message.orEmpty()) }
        past = null
        closeSheet()
    }

    override fun fillMenu(menu: Menu) {
        menu.item(R.string.find_animal, ::findAnimal)
        // O que ainda não foi ao computador pode ser apagado daqui; o que já foi, só lá.
        (sheets.lastOrNull() as? Sheet.Job)?.let { open -> pastJobs().firstOrNull { it.key == open.key } }?.takeIf { it.pending }
            ?.let { job -> menu.item(R.string.delete_handling) { deleteJob(job) } }
        confirmMenu(menu)
        if (weighs) menu.item(R.string.scale_record, ::showScaleRecord)
        commonMenu(menu)
    }

    private companion object {
        val TIME = SimpleDateFormat("HH:mm", Locale("pt", "BR"))
        val SOME_OTHERS = listOf("Brinco de mosca") + HandlingRules.READY
        val WITH_DOSE = setOf(HandlingType.IATF, HandlingType.MEDICINE, HandlingType.VACCINE)
    }
}
