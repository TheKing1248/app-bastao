package br.com.bastao

import android.app.AlertDialog
import android.view.Menu
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Venda de gado: o animal sobe na balança, o bastão lê o brinco e o peso entra sozinho. As mesmas regras da página Vender
 * do programa do computador, que dá a baixa quando recebe a venda.
 */
class SaleActivity : ReaderActivity() {

    override val mode = Mode.SELLING
    override val idleTone = Tone.COUNTING
    override val weighs get() = app.sales.open() != null

    override fun refresh() {
        val sale = app.sales.open()
        if (sale == null) showPrevious() else showOpen(sale)
        val task = sale?.let { listOf(it.buyer, it.farm.name).firstOrNull(String::isNotEmpty) } ?: getString(R.string.task_selling)
        showPanel(task, if (sale == null) R.string.mode_selling else R.string.waiting)
        showRow(if (sale == null) emptyList() else dealRow(sale))
    }

    // --- em andamento

    private fun showOpen(sale: Sale) {
        val items = app.sales.items(sale.id)
        val sum = SaleSummary(items, sale.price)
        val label = getString(if (sum.animals == 1) R.string.animal_one else R.string.count_animals)
        showCount(sum.animals.toString(), if (sum.kg.signum() == 0) label else "$label\n${SaleWeight.show(sum.kg)} kg")
        cards.show(items.map { item ->
            val value = sale.price?.valueOf(item.weight)?.let(SalePrice::money)
            val weight = if (item.kg.isEmpty()) getString(R.string.no_weight) else "${item.kg} kg"
            Card(
                item.label.number, listOfNotNull(weight, value).joinToString(" · "), TIME.format(Date(item.passedAt)), item.label.earTagColor,
                if (item.kg.isEmpty() && item.id != app.saleWaiting) Tone.REPEATED else null
            ) { showItem(item) }
        })
        optionAction.visibility = View.GONE
        if (showConfirming()) return
        val waiting = app.saleWaiting?.let(app.sales::item)
        button(sideAction, R.string.type_animal, ::typeAnimal)
        if (waiting != null) button(mainAction, R.string.type_weight) { askWeight(waiting) }
        else button(mainAction, R.string.finish) { confirmFinish(sale) }
    }

    /** O total e o preço, cada um com o que há por trás. */
    private fun dealRow(sale: Sale): List<Choosable> {
        val sum = SaleSummary(app.sales.items(sale.id), sale.price)
        val total = sum.value?.takeIf { it > 0 }?.let { getString(R.string.sale_total, SalePrice.money(it)) }
        return listOfNotNull(
            total?.let { Choosable(it) { showSummary(sale) } },
            Choosable(sale.price?.short ?: getString(R.string.agree_price)) { askDeal(sale) }
        )
    }

    private fun summaryLines(sale: Sale): List<String> {
        val sum = SaleSummary(app.sales.items(sale.id), sale.price)
        return listOfNotNull(
            resources.getQuantityString(R.plurals.animals, sum.animals, sum.animals),
            if (sum.unweighed > 0) getString(R.string.sale_unweighed, sum.unweighed) else null,
            sum.average?.let { getString(R.string.sale_kg, SaleWeight.show(sum.kg), SaleWeight.show(it)) },
            sum.arrobas?.takeIf { it.signum() > 0 }?.let { getString(R.string.sale_arrobas, SaleWeight.show(it)) },
            sale.price?.short,
            sum.value?.let { getString(R.string.sale_total, SalePrice.money(it)) }
        )
    }

    private fun showSummary(sale: Sale) {
        AlertDialog.Builder(this).setTitle(title(sale)).setMessage(summaryLines(sale).joinToString("\n")).setPositiveButton(R.string.close, null).show()
    }

    private fun title(sale: Sale) = sale.buyer.ifEmpty { getString(R.string.sale_from, sale.farm.name) }

    private fun typeAnimal() = askAnimal(R.string.include_animal, R.string.add) { text ->
        val found = app.herd.find(text)
        val chip = TagParser.parse(text)
        when {
            found.isNotEmpty() -> pickAnimal(found.filter { it.status == Animal.IN_HERD }.ifEmpty { found }) { app.sell(it) }
            chip != null -> app.type(chip.number)
            else -> createAnimal(text)
        }
    }

    /** Um número que ninguém tem: é marca de fogo ou brinco de que cor? */
    private fun createAnimal(text: String) {
        val kinds = NumberedTag.COLORS.map { getString(R.string.tag_of_color, it) } + getString(R.string.fire_brand)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.new_animal, text))
            .setItems(kinds.toTypedArray()) { _, i ->
                val key = NumberedTag.COLORS.getOrNull(i)?.let { NumberedTag.key(it, text) }
                when {
                    i == NumberedTag.COLORS.size -> app.sellNew(text)
                    key == null -> toast(R.string.invalid_number)
                    else -> app.type(key)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun askWeight(item: SaleItem) {
        val form = Form(this)
        val field = form.answer(getString(R.string.weight_kg), number = true)
        form.show(item.label.oneLine, R.string.save) { app.typeSaleWeight(item, field.value()) }
        form.typeInto(listOf(field))
    }

    private fun showItem(item: SaleItem) {
        val actions = listOf(
            R.string.type_weight to { askWeight(item) }, R.string.weigh_again to { app.weighAgain(item) },
            R.string.open_profile to { app.herd.animal(item.animalId)?.let(::showAnimal); Unit },
            R.string.remove_from_sale to { confirm(getString(R.string.remove_from_sale_ask, item.label.oneLine), R.string.remove) { app.takeOutOfSale(item) } }
        ).filter { it.first != R.string.weigh_again || app.scale.works }
        AlertDialog.Builder(this)
            .setTitle(item.label.oneLine)
            .setItems(actions.map { getString(it.first) }.toTypedArray()) { _, i -> actions[i].second() }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun confirmFinish(sale: Sale) {
        val sum = SaleSummary(app.sales.items(sale.id), sale.price)
        if (sum.animals == 0) return toast(R.string.sale_empty)
        val missing = listOfNotNull(
            if (sum.unweighed > 0) getString(R.string.sale_unweighed, sum.unweighed) else null,
            if (sale.price == null) getString(R.string.sale_no_price) else null
        )
        val question = (missing + summaryLines(sale).filterNot { it in missing } + getString(R.string.sale_finish_note)).joinToString("\n")
        AlertDialog.Builder(this)
            .setTitle(R.string.sale_finish_ask)
            .setMessage(question)
            .setPositiveButton(R.string.finish) { _, _ ->
                app.sales.finish(sale, System.currentTimeMillis())
                app.clearLastScan()
                refresh()
                app.sales.finished().firstOrNull { it.id == sale.id }?.let(::showSale)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- começar

    private fun askDeal(sale: Sale?) {
        val form = Form(this)
        val farms = app.herd.farms()
        val farmName = sale?.farm?.name ?: app.lastFarm
        val farmList = if (farms.isEmpty()) null
        else form.list(R.string.farm, farms.map { it.name } + getString(R.string.new_farm), farms.indexOfFirst { it.name == farmName }.coerceAtLeast(0))
        val newFarm = form.below(R.string.farm_name)
        newFarm.visibility = if (farms.isEmpty()) View.VISIBLE else View.GONE
        farmList?.onItemSelectedListener = onSelect { newFarm.visibility = if (it == farms.size) View.VISIBLE else View.GONE }

        val before = if (sale != null) sale.price else SalePrice.open(app.lastPrice)
        val buyer = form.text(R.string.buyer, sale?.buyer.orEmpty(), app.sales.buyers())
        val kind = form.list(R.string.price_kind, PriceKind.entries.map { it.title }, before?.kind?.ordinal ?: 0)
        val price = form.answer(getString(R.string.price), number = true)
        // Só o jeito de cobrar vem da venda passada: o preço muda toda vez.
        sale?.price?.let { price.setText(SalePrice.money(it.cents).removePrefix("R$ ")) }
        val percent = form.answer(getString(R.string.carcass_yield), number = true)
        percent.setText(before?.yieldPercent?.let { SalePrice.plain(it).replace('.', ',') } ?: SalePrice.DEFAULT_YIELD)
        kind.onItemSelectedListener = onSelect { form.setVisible(percent, PriceKind.entries[it] == PriceKind.ARROBA) }
        val date = form.Day(R.string.date, sale?.date ?: HandlingRules.midnight(System.currentTimeMillis()))
        val document = form.text(R.string.document, sale?.document.orEmpty(), hint = R.string.document_hint)
        val note = form.text(R.string.note, sale?.note.orEmpty())

        form.show(getString(if (sale == null) R.string.new_sale else R.string.sale_deal), if (sale == null) R.string.start else R.string.save) {
            val farm = farmList?.selectedItemPosition?.let(farms::getOrNull)?.name ?: newFarm.value().replace(Regex("\\s+"), " ")
            if (farm.isEmpty()) throw HandlingRefused(getString(R.string.farm_needed))
            val agreed = SalePrice.parse(PriceKind.entries[kind.selectedItemPosition], price.value(), percent.value())
            val deal = SaleDeal(farm, buyer.value(), agreed, date.value, document.value(), note.value())
            val now = System.currentTimeMillis()
            if (sale == null) app.sales.start(deal, now) else app.sales.change(sale, deal, now)
            app.lastFarm = farm
            if (agreed != null) app.lastPrice = agreed.stored
            if (sale == null) app.clearLastScan()
            refresh()
            wakeScale()
        }
    }

    // --- as que já foram

    private fun showPrevious() {
        showCount("", "")
        val previous = app.sales.finished()
        cards.show(previous.map { sale ->
            val sum = SaleSummary(app.sales.items(sale.id), sale.price)
            val place = getString(if (sale.received) R.string.on_computer else R.string.on_phone)
            val animals = resources.getQuantityString(R.plurals.animals, sum.animals, sum.animals)
            Card(title(sale), "$animals · ${SaleWeight.show(sum.kg)} kg · $place", formatDay(sale.date).take(5)) { showSale(sale) }
        })
        optionAction.visibility = View.GONE
        if (previous.any { !it.sent && !it.received }) button(sideAction, R.string.send, ::sendToComputer)
        else button(sideAction, R.string.find, ::findAnimal)
        button(mainAction, R.string.new_sale) { askDeal(null) }
    }

    private fun showSale(sale: Sale) {
        val lines = app.sales.items(sale.id).reversed().map { i ->
            val value = sale.price?.valueOf(i.weight)?.let(SalePrice::money)
            listOfNotNull(i.label.oneLine, if (i.kg.isEmpty()) getString(R.string.no_weight) else "${i.kg} kg", value).joinToString(" · ")
        }
        val canReopen = !sale.sent && !sale.received && app.sales.open() == null
        AlertDialog.Builder(this)
            .setTitle(title(sale))
            .setItems((summaryLines(sale) + "" + lines).toTypedArray(), null)
            .setPositiveButton(if (sale.received) R.string.close else R.string.send) { _, _ -> if (!sale.received) sendToComputer() }
            .setNegativeButton(R.string.share) { _, _ -> sendText((listOf(title(sale), formatDay(sale.date)) + summaryLines(sale) + "" + lines).joinToString("\n")) }
            .setNeutralButton(if (canReopen) R.string.sale_reopen else R.string.delete) { _, _ ->
                if (canReopen) {
                    app.sales.reopen(sale)
                    app.clearLastScan()
                    refresh()
                    wakeScale()
                } else confirmDelete(sale)
            }
            .show()
    }

    /** Uma venda aberta some inteira; uma já enviada só deixa de aparecer aqui. */
    private fun confirmDelete(sale: Sale) = confirm(
        getString(if (sale.received) R.string.delete_sale_received else if (sale.sent) R.string.delete_sale_sent else R.string.delete_sale_ask), R.string.delete
    ) {
        app.sales.delete(sale)
        app.clearLastScan()
        refresh()
    }

    override fun fillMenu(menu: Menu) {
        val sale = app.sales.open()
        if (sale != null) {
            menu.item(R.string.sale_deal) { askDeal(sale) }
            menu.item(R.string.sale_finish_menu) { confirmFinish(sale) }
        }
        menu.item(R.string.find_animal, ::findAnimal)
        confirmMenu(menu)
        menu.item(R.string.scale_record, ::showScaleRecord)
        commonMenu(menu)
        if (sale != null) menu.item(R.string.delete_sale) { confirmDelete(sale) }
    }

    private companion object {
        val TIME = SimpleDateFormat("HH:mm", Locale("pt", "BR"))
    }
}
