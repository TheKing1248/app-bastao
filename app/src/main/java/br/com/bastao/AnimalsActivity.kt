package br.com.bastao

import android.view.Menu

/** Animais: mostra quem é o animal lido, sem gravar nada, e troca o brinco dele. */
class AnimalsActivity : ReaderActivity() {

    override val mode = Mode.ANIMALS
    override val idleTone = Tone.COUNTING

    override fun refreshTask() {
        val animals = app.herd.all()
        showCount(animals.size.toString(), getString(if (animals.size == 1) R.string.animal_one else R.string.count_animals))
        cards.show(animals.map { a -> Card(a.label.number, app.herd.whoIs(a).ifEmpty { a.label.prefix }, "", a.label.earTagColor) { showAnimal(a) } })
        showPanel(getString(R.string.task_animals), R.string.waiting)
        if (showSwap()) return
        button(sideAction, R.string.find) {
            askAnimal(R.string.find_animal, R.string.find) { text ->
                val found = app.herd.find(text)
                if (found.isEmpty()) toast(R.string.animal_not_found) else pickAnimal(found) { app.look(it) }
            }
        }
        optionAction.visibility = android.view.View.GONE
        button(mainAction, R.string.swap_tag) { swapTag(app.lastScan?.animalId?.let(app.herd::animal)) }
    }

    override fun fillMenu(menu: Menu) = commonMenu(menu)
}
