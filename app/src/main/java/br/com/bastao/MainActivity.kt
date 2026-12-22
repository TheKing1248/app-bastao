package br.com.bastao

import android.app.AlertDialog
import android.os.Bundle
import android.view.Menu
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Entrada, Saída, Conferência e Brincos: o trabalho com o estoque, como no programa do computador. */
class MainActivity : ReaderActivity() {

    override val mode get() = app.stockMode
    override val idleTone
        get() = when (mode) {
            Mode.EXIT -> Tone.EXIT
            Mode.CHECK -> Tone.CHECK
            else -> Tone.ENTRY
        }

    // Brincos
    private var search = ""
    private var filter = TagFilter.ALL

    private enum class TagFilter(val label: Int, val accepts: (String) -> Boolean) {
        ALL(R.string.filter_all, { true }),
        IN_STOCK(R.string.status_in_stock, { it == TagStatus.IN_STOCK }),
        ON_ANIMAL(R.string.filter_on_animal, { it == TagStatus.ON_ANIMAL }),
        OUT(R.string.filter_out, { it != TagStatus.IN_STOCK && it != TagStatus.ON_ANIMAL }),
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        panel.setOnClickListener { app.lastScan?.key?.let { showDetails(it) } }
    }

    override fun refresh() {
        if (mode == Mode.TAGS) return showTags()
        val session = app.stock.openSession(mode)
        if (session == null) showPrevious() else showOpen(session)
        showPanel(task(), R.string.waiting)
    }

    private fun task() = when (mode) {
        Mode.ENTRY -> getString(R.string.task_entry)
        Mode.EXIT -> getString(R.string.task_exit)
        else -> getString(R.string.task_check)
    }

    private fun showOpen(session: Session) {
        val label = when (mode) {
            Mode.ENTRY -> getString(R.string.count_added)
            Mode.EXIT -> getString(R.string.count_removed)
            else -> if (app.stock.isKnown) {
                getString(R.string.count_of, app.stock.tags().count { it.status == TagStatus.IN_STOCK })
            } else {
                getString(R.string.count_checked)
            }
        }
        showCount(session.done.toString(), label)
        val infos = app.stock.infos()
        cards.show(app.stock.readings(session.id).map { card(it, infos[it.key] ?: TagInfo()) })
        showSide(R.string.type_animal, ::typeTag)
        showOption()
        mainAction.setText(R.string.finish)
        mainAction.setOnClickListener { finish(session) }
    }

    /** Sem sessão em andamento: as anteriores deste modo. A primeira leitura abre uma nova. */
    private fun showPrevious() {
        showCount("", "")
        val previous = app.stock.finishedSessions(mode)
        cards.show(previous.map { s ->
            val place = getString(if (s.received) R.string.on_computer else R.string.on_phone)
            Card(progress(s), "${title(s)} · $place", DAY.format(Date(s.startedAt))) { showSession(s) }
        })
        showOption()
        if (previous.any { !it.sent && !it.received }) {
            showSide(R.string.type_animal, ::typeTag)
            mainAction.setText(R.string.send)
            mainAction.setOnClickListener { sendToComputer() }
        } else {
            sideAction.visibility = View.GONE
            mainAction.setText(R.string.type_number)
            mainAction.setOnClickListener { typeTag() }
        }
    }

    private fun showSide(text: Int, action: () -> Unit) {
        sideAction.visibility = View.VISIBLE
        sideAction.setText(text)
        sideAction.setOnClickListener { action() }
    }

    /** Lote e local da Entrada, motivo da Saída. */
    private fun showOption() {
        optionAction.visibility = if (mode == Mode.CHECK) View.GONE else View.VISIBLE
        // Só aperta o texto quando há três botões lado a lado.
        val narrow = app.stock.openSession(mode) != null
        optionAction.maxWidth = (resources.displayMetrics.density * if (narrow) 120 else 220).toInt()
        if (mode == Mode.EXIT) {
            optionAction.text = TagStatus.describe(app.exitReason)
            optionAction.setOnClickListener { chooseReason() }
        } else {
            val lot = app.entryLot.let { if (it.isEmpty()) "" else lotLabel(it).replaceFirstChar(Char::uppercase) }
            optionAction.text = listOf(lot, app.entryPlace).filter { it.isNotEmpty() }.joinToString(" · ")
                .ifEmpty { getString(R.string.lot_and_place) }
            optionAction.setOnClickListener { chooseLotAndPlace() }
        }
    }

    private fun card(reading: Reading, info: TagInfo): Card {
        val result = ScanResult.of(reading.result)
        val temperature = reading.temperature?.let(::formatTemperature).orEmpty()
        val number = if (reading.key.startsWith("V-")) "" else info.visualNumber
        val detail = if (result.good) listOf(reading.label.prefix, temperature, number, info.description)
        else listOf(getString(result.phrase), temperature)
        return Card(
            reading.label.number, detail.filter { it.isNotEmpty() }.joinToString(" · "), TIME.format(Date(reading.readAt)),
            reading.label.earTagColor, if (result.good) null else result.tone
        ) { showDetails(reading.key, reading) }
    }

    private fun title(s: Session) = s.name.ifEmpty { getString(s.mode.title) }

    private fun progress(s: Session): String {
        val plural = when (s.mode) {
            Mode.ENTRY -> R.plurals.added
            Mode.EXIT -> R.plurals.removed
            else -> R.plurals.checked
        }
        return resources.getQuantityString(plural, s.done, s.done)
    }

    override fun fillMenu(menu: Menu) {
        menu.item(R.string.find_animal, ::findAnimal)
        menu.item(R.string.sync, ::syncByBluetooth)
        menu.item(R.string.transfer, ::sendFile)
        menu.item(R.string.receive, ::chooseComputerFile)
        menu.item(R.string.save_file, ::saveFile)
        menu.item(R.string.spreadsheet, ::sendSpreadsheet)
        menu.item(R.string.set_clock, ::setClock)
        menu.item(R.string.erase_reader, ::eraseReader)
        menu.item(R.string.raw_title, ::showRawLines)
        val session = if (mode.hasSessions) app.stock.openSession(mode) else null
        if (session != null) menu.item(R.string.delete_session) { confirmDelete(session) }
    }

    // --- opções da tarefa

    private fun typeTag() = askTag(R.string.add) { app.type(it) }

    private fun chooseReason() {
        val reasons = TagStatus.REASONS
        AlertDialog.Builder(this)
            .setTitle(R.string.exit_reason)
            .setSingleChoiceItems(reasons.map(TagStatus::describe).toTypedArray(), reasons.indexOf(app.exitReason)) { d, i ->
                app.exitReason = reasons[i]
                refresh()
                d.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun chooseLotAndPlace() {
        val view = layoutInflater.inflate(R.layout.dialog_lot, null)
        val lot = view.findViewById<AutoCompleteTextView>(R.id.entry_lot).apply { suggest(app.entryLot, app.stock.lots()) }
        val place = view.findViewById<AutoCompleteTextView>(R.id.entry_place).apply { suggest(app.entryPlace, app.stock.places()) }
        AlertDialog.Builder(this)
            .setTitle(R.string.lot_and_place)
            .setView(view)
            .setPositiveButton(R.string.save) { _, _ ->
                app.entryLot = lot.value()
                app.entryPlace = place.value()
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun AutoCompleteTextView.suggest(value: String, options: List<String>) {
        setText(value)
        threshold = 1
        setAdapter(ArrayAdapter(context, android.R.layout.simple_list_item_1, options))
    }

    // --- sessões

    private fun finish(session: Session) {
        app.stock.finish(session, System.currentTimeMillis())
        app.clearLastScan()
        refresh()
        if (session.mode == Mode.CHECK) showResult(session)
    }

    private fun showSession(session: Session) {
        val actions = buildList<Pair<Int, () -> Unit>> {
            add(R.string.see_result to { showResult(session) })
            if (!session.sent && !session.received && app.stock.openSession(session.mode) == null) {
                add(R.string.continue_reading to { app.stock.reopen(session); refresh() })
            }
            add(R.string.share_text to { shareText(session) })
            add(R.string.delete_session to { confirmDelete(session) })
        }
        AlertDialog.Builder(this)
            .setTitle(title(session) + " · " + DAY.format(Date(session.startedAt)))
            .setItems(actions.map { getString(it.first) }.toTypedArray()) { _, i -> actions[i].second() }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    /** Na Conferência, primeiro o que falta; nas outras, tudo o que foi lido. */
    private fun showResult(session: Session) {
        val readings = app.stock.readings(session.id)
        val lines: List<String>
        val title: String
        if (session.mode == Mode.CHECK && app.stock.isKnown) {
            val missing = app.stock.missing(session.id)
            title = if (missing.isEmpty()) getString(R.string.nobody_missing)
            else getString(R.string.missing_title, missing.size, missing.size + session.done)
            lines = missing.map { listOf(it.label.oneLine, it.lot, it.info.place).filter(String::isNotEmpty).joinToString(" · ") } +
                readings.filter { !it.result.hasEffect }.map { "${it.label.oneLine} · ${getString(ScanResult.of(it.result).phrase)}" }
        } else {
            title = progress(session)
            lines = readings.map { "${it.label.oneLine} · ${getString(ScanResult.of(it.result).phrase)}" }
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(lines.toTypedArray(), null)
            .setPositiveButton(R.string.send) { _, _ -> sendToComputer() }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun confirmDelete(session: Session) =
        confirm(resources.getQuantityString(R.plurals.delete_session_confirm, session.total, session.total), R.string.delete) {
            app.stock.deleteSession(session.id)
            app.clearLastScan()
            refresh()
        }

    private fun shareText(session: Session) =
        sendText(app.stock.readings(session.id).asReversed().joinToString("\n", prefix = "${title(session)}\n") { it.key })

    // --- brincos

    private fun showTags() {
        val text = search.replace(" ", "")
        val tags = app.stock.tags().filter { t ->
            filter.accepts(t.status) && (text.isEmpty() || (listOf(t.key, t.lot) + with(t.info) { listOf(visualNumber, description, place) })
                .any { it.replace(" ", "").contains(text, ignoreCase = true) })
        }
        showCount(tags.size.toString(), getString(if (tags.size == 1) R.string.tag_one else R.string.tag_many))
        cards.show(tags.map { t ->
            Card(t.label.number, (listOf(t.label.prefix) + t.details()).joinToString(" · "), "", t.label.earTagColor) {
                showDetails(t.key)
            }
        })
        showSide(filter.label, ::chooseFilter)
        optionAction.visibility = View.GONE
        mainAction.setText(if (search.isEmpty()) R.string.search else R.string.clear_search)
        mainAction.setOnClickListener { if (search.isEmpty()) askSearch() else search("") }
        showPanel(if (search.isEmpty()) getString(R.string.task_tags) else "“$search”", R.string.waiting)
    }

    private fun chooseFilter() {
        PopupMenu(this, sideAction).apply {
            for (f in TagFilter.entries) menu.item(f.label) {
                filter = f
                refresh()
            }
            show()
        }
    }

    private fun askSearch() {
        val field = newField().apply { setHint(R.string.search_hint) }
        AlertDialog.Builder(this)
            .setTitle(R.string.search_tag)
            .setView(framed(field))
            .setPositiveButton(R.string.search) { _, _ -> search(field.value()) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun search(text: String) {
        search = text
        app.clearLastScan()
        refresh()
    }

    /** A ficha do brinco. [reading] é a leitura da sessão em andamento, que ainda pode ser apagada. */
    private fun showDetails(key: String, reading: Reading? = openReading(key)) {
        val info = app.stock.info(key)
        val numbered = key.startsWith("V-")
        val view = layoutInflater.inflate(R.layout.dialog_details, null)
        val visual = view.findViewById<EditText>(R.id.visual_number).apply { setText(info.visualNumber) }
        val description = view.findViewById<EditText>(R.id.description).apply { setText(info.description) }
        val place = view.findViewById<EditText>(R.id.place).apply { setText(info.place) }
        val note = view.findViewById<EditText>(R.id.note).apply { setText(info.note) }
        // O número de um brinco numerado é o próprio brinco.
        if (numbered) for (id in intArrayOf(R.id.visual_number, R.id.visual_number_label)) view.findViewById<View>(id).visibility = View.GONE
        view.findViewById<TextView>(R.id.origin).text = when {
            reading == null -> app.stock.tag(key)?.let { t -> (listOf(TagStatus.describe(t.status), t.lot)).filter { it.isNotEmpty() }.joinToString(" · ") }
                ?: getString(R.string.scan_not_registered)
            reading.rawLine.isEmpty() -> getString(R.string.origin_typed)
            VerificationCode.check(reading.rawLine) == Verification.VALID ->
                getString(R.string.origin_verified, VerificationCode.received(reading.rawLine))
            else -> getString(R.string.origin_no_code)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (numbered) Label.ofTag(key).oneLine else Tag(key).formatted)
            .setView(view)
            .setPositiveButton(R.string.save) { _, _ ->
                val edited = TagInfo(visual.value(), description.value(), place.value(), note.value(), info.updatedAt)
                if (edited != info) app.stock.saveInfo(key, edited.copy(updatedAt = System.currentTimeMillis()))
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
        if (reading != null) dialog.setNeutralButton(R.string.delete) { _, _ -> confirmDelete(reading) }
        dialog.show()
    }

    private fun openReading(key: String): Reading? =
        if (!mode.hasSessions) null
        else app.stock.openSession(mode)?.let { s -> app.stock.readings(s.id).firstOrNull { it.key == key } }

    private fun confirmDelete(reading: Reading) =
        confirm(getString(R.string.delete_reading, reading.label.oneLine), R.string.delete) {
            app.stock.deleteReading(reading.id)
            app.clearLastScan()
            refresh()
        }

    private companion object {
        val TIME = SimpleDateFormat("HH:mm", Locale("pt", "BR"))
        val DAY = SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR"))
    }
}
