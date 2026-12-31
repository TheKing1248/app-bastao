package br.com.bastao

import android.app.AlertDialog
import android.view.Menu
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Só pesar: animais sem brinco nem número. Cada peso firme da balança, ou digitado, é mais um animal na lista. Não usa o
 * bastão e não mexe no rebanho.
 */
class WeighingActivity : ReaderActivity() {

    override val mode = Mode.ONLY_WEIGHING
    override val idleTone = Tone.COUNTING
    override val weighs get() = app.weighings.open() != null

    override fun refreshTask() {
        val open = app.weighings.open()
        if (open == null) showPrevious() else showOpen(open)
        showPanel(open?.name?.ifEmpty { null } ?: getString(R.string.task_only_weighing), if (open == null) R.string.mode_only_weighing else R.string.weigh_next)
        showRow(open?.let(::totals).orEmpty())
    }

    private fun showOpen(open: Weighing) {
        val items = app.weighings.items(open.id)
        val sum = WeighingSummary(items)
        showCount(sum.animals.toString(), getString(if (sum.animals == 1) R.string.animal_one else R.string.count_animals))
        cards.show(items.map { i -> Card("${i.kg} kg", getString(R.string.animal_n, i.number), TIME.format(Date(i.weighedAt))) { showItem(i) } })
        optionAction.visibility = View.GONE
        if (showConfirming()) return
        // Sem a balança, digitar é o trabalho; com ela, é a exceção.
        val scale = app.scale.platform.now != null
        button(if (scale) sideAction else mainAction, R.string.type_weight) { askWeight(null) }
        button(if (scale) mainAction else sideAction, R.string.finish) { confirmFinish(open) }
    }

    private fun totals(open: Weighing): List<Choosable> {
        val sum = WeighingSummary(app.weighings.items(open.id))
        val average = sum.average ?: return emptyList()
        return listOf(getString(R.string.mean_kg, SaleWeight.show(average)), getString(R.string.total_kg, SaleWeight.show(sum.kg)))
            .map { Choosable(it) { showSummary(open) } }
    }

    /** O peso de mais um animal ou, com [item], a correção do que já passou. */
    private fun askWeight(item: WeighingItem?) {
        val form = Form(this)
        val field = form.answer(getString(R.string.weight_kg), number = true)
        val title = getString(R.string.animal_n, item?.number ?: (app.weighings.open()?.let { app.weighings.items(it.id).size } ?: 0) + 1)
        form.show(title, R.string.save) {
            if (item == null) app.typeOnlyWeight(field.value()) else app.weighings.correct(item, SaleWeight.parse(field.value()))
            refresh()
        }
        form.typeInto(listOf(field))
    }

    private fun showItem(item: WeighingItem) {
        AlertDialog.Builder(this)
            .setTitle("${getString(R.string.animal_n, item.number)} · ${item.kg} kg")
            .setItems(arrayOf(getString(R.string.correct_weight), getString(R.string.delete_weight))) { _, i ->
                if (i == 0) askWeight(item) else confirm(getString(R.string.delete_weight_ask, item.kg), R.string.delete) {
                    app.weighings.remove(item)
                    app.clearLastScan()
                    refresh()
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun title(w: Weighing) = w.name.ifEmpty { getString(R.string.weighing_of, formatDay(w.startedAt).take(5)) }

    private fun summaryLines(w: Weighing): List<String> {
        val sum = WeighingSummary(app.weighings.items(w.id))
        val average = sum.average ?: return emptyList()
        return listOf(
            resources.getQuantityString(R.plurals.animals, sum.animals, sum.animals),
            getString(R.string.sale_kg, SaleWeight.show(sum.kg), SaleWeight.show(average)),
            getString(R.string.weight_range, SaleWeight.show(checkNotNull(sum.lightest)), SaleWeight.show(checkNotNull(sum.heaviest)))
        )
    }

    private fun showSummary(w: Weighing) {
        AlertDialog.Builder(this).setTitle(title(w)).setMessage(summaryLines(w).joinToString("\n")).setPositiveButton(R.string.close, null).show()
    }

    private fun confirmFinish(w: Weighing) {
        if (app.weighings.items(w.id).isEmpty()) return toast(R.string.weighing_empty)
        AlertDialog.Builder(this)
            .setTitle(R.string.weighing_finish_ask)
            .setMessage(summaryLines(w).joinToString("\n"))
            .setPositiveButton(R.string.finish) { _, _ ->
                app.weighings.finish(w, System.currentTimeMillis())
                app.clearLastScan()
                refresh()
                app.weighings.finished().firstOrNull { it.id == w.id }?.let(::showWeighing)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun askName(w: Weighing?) {
        val form = Form(this)
        val name = form.text(R.string.weighing_name, w?.name.orEmpty(), hint = R.string.weighing_name_hint)
        form.show(getString(if (w == null) R.string.new_weighing else R.string.weighing_name), if (w == null) R.string.start else R.string.save) {
            if (w == null) app.weighings.start(name.value(), System.currentTimeMillis()) else app.weighings.rename(w, name.value())
            if (w == null) app.clearLastScan()
            refresh()
        }
    }

    // --- as que já foram

    private fun showPrevious() {
        showCount("", "")
        val previous = app.weighings.finished()
        cards.show(previous.map { w ->
            val sum = WeighingSummary(app.weighings.items(w.id))
            val animals = resources.getQuantityString(R.plurals.animals, sum.animals, sum.animals)
            Card(
                title(w), "$animals · ${getString(R.string.mean_kg, SaleWeight.show(checkNotNull(sum.average)))}", formatDay(w.startedAt).take(5),
                badge = if (w.received) "" else getString(R.string.to_send)
            ) { showWeighing(w) }
        })
        optionAction.visibility = View.GONE
        if (previous.any { !it.received }) button(sideAction, R.string.sync_short, ::sendToComputer) else sideAction.visibility = View.GONE
        button(mainAction, R.string.new_weighing) { askName(null) }
    }

    private fun showWeighing(w: Weighing) {
        val lines = app.weighings.items(w.id).reversed().map { "${it.number}.  ${it.kg} kg" }
        val canReopen = !w.sent && !w.received && app.weighings.open() == null
        AlertDialog.Builder(this)
            .setTitle(title(w))
            .setItems((summaryLines(w) + "" + lines).toTypedArray(), null)
            .setPositiveButton(R.string.close, null)
            .setNegativeButton(R.string.share) { _, _ -> sendText((listOf(title(w), formatDay(w.startedAt)) + summaryLines(w) + "" + lines).joinToString("\n")) }
            .setNeutralButton(if (canReopen) R.string.weighing_reopen else R.string.delete) { _, _ ->
                if (canReopen) {
                    app.weighings.reopen(w)
                    app.clearLastScan()
                    refresh()
                } else confirmDelete(w)
            }
            .show()
    }

    private fun confirmDelete(w: Weighing) = confirm(getString(if (w.received) R.string.delete_weighing_received else R.string.delete_weighing_ask), R.string.delete) {
        app.weighings.delete(w)
        app.clearLastScan()
        refresh()
    }

    override fun fillMenu(menu: Menu) {
        val open = app.weighings.open()
        if (open != null) menu.item(R.string.weighing_name) { askName(open) }
        confirmMenu(menu)
        menu.item(R.string.scale_record, ::showScaleRecord)
        commonMenu(menu)
        if (open != null) menu.item(R.string.delete_weighing) { confirmDelete(open) }
    }

    private companion object {
        val TIME = SimpleDateFormat("HH:mm", Locale("pt", "BR"))
    }
}
