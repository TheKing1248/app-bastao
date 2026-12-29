package br.com.bastao

import android.graphics.Color
import android.os.Bundle
import android.view.Menu
import android.view.View
import android.widget.TextView

/**
 * A tela inicial, com os três modos do aplicativo: Estoque de brincos, os que ainda não estão no gado; Manejo com
 * gado, os animais que já têm brinco; e Pontos da fazenda, marcados com o GPS. Um brinco lido aqui abre a tela que o mostra, sem gravar nada.
 */
class MainActivity : ReaderActivity() {

    override val mode = Mode.HOME
    override val idleTone = Tone.ENTRY

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        for (id in intArrayOf(R.id.tabs, R.id.list, R.id.foot)) findViewById<View>(id).visibility = View.GONE
        findViewById<View>(R.id.home).visibility = View.VISIBLE
        val radius = 28 * resources.displayMetrics.density
        findViewById<View>(R.id.home_stock).apply {
            background = roundedButton(Color.parseColor("#0b8f4d"), radius)
            setOnClickListener { open(app.stockStart()) }
        }
        findViewById<View>(R.id.home_cattle).apply {
            background = roundedButton(Color.parseColor("#8a4a22"), radius)
            setOnClickListener { open(app.openCattle() ?: app.cattleMode) }
        }
        findViewById<View>(R.id.home_field).apply {
            background = roundedButton(Color.parseColor("#0f7488"), radius)
            setOnClickListener { open(Mode.POINTS) }
        }
    }

    override fun refresh() {
        val points = app.points.all().size
        showCount("", "")
        showPanel("", R.string.waiting)
        // O painel só aparece para dizer como foi a troca com o computador.
        panel.visibility = if (app.notice == null) View.GONE else View.VISIBLE
        val tags = app.stock.tags().count { it.status == TagStatus.IN_STOCK }
        val animals = app.herd.all().size
        val session = app.stock.openSessions().firstOrNull()?.mode
        fill(R.id.home_stock_total, resources.getQuantityString(R.plurals.tags_in_stock, tags, tags), session)
        fill(R.id.home_cattle_total, resources.getQuantityString(R.plurals.animals, animals, animals), app.openCattle())
        fill(R.id.home_field_total, resources.getQuantityString(R.plurals.points, points, points), null)
    }

    private fun fill(id: Int, total: String, open: Mode?) {
        findViewById<TextView>(id).text = if (open == null) total else getString(R.string.in_progress, total, getString(open.title))
    }

    override fun onScan(scan: Scan) {
        super.onScan(scan)
        if (app.mode != Mode.HOME) open(app.mode)
    }

    override fun fillMenu(menu: Menu) {
        menu.item(R.string.find_animal, ::findAnimal)
        commonMenu(menu)
    }
}
