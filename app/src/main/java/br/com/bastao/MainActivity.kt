package br.com.bastao

import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.view.Menu
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A tela inicial, com os três modos do aplicativo: Estoque de brincos, os que ainda não estão no gado; Manejo com
 * gado, os animais que já têm brinco; e Pontos da fazenda, marcados com o GPS. Um brinco lido aqui abre a tela que o mostra, sem gravar nada.
 */
class MainActivity : ReaderActivity() {

    override val mode = Mode.HOME
    override val idleTone = Tone.ENTRY

    private val update by lazy { UpdateScreen(this, app, findViewById(R.id.update)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        for (id in intArrayOf(R.id.tabs, R.id.list, R.id.foot)) findViewById<View>(id).visibility = View.GONE
        findViewById<View>(R.id.home).visibility = View.VISIBLE
        findViewById<View>(R.id.home_stock).setOnClickListener { open(app.stockStart()) }
        findViewById<View>(R.id.home_cattle).apply {
            background = roundedButton(Color.parseColor("#8a4a22"), radius)
            setOnClickListener { open(app.openCattle() ?: app.cattleMode) }
        }
        findViewById<View>(R.id.home_field).apply {
            background = roundedButton(Color.parseColor("#0f7488"), radius)
            setOnClickListener { open(Mode.POINTS) }
        }
        if (isWide) sideBySide()
        addPendingBand()
    }

    private lateinit var band: LinearLayout
    private lateinit var bandText: TextView

    /** A faixa amarela que só existe quando há algo feito aqui que o computador ainda não recebeu. */
    private fun addPendingBand() {
        val dp = resources.displayMetrics.density
        val home = findViewById<View>(R.id.home)
        val parent = home.parent as LinearLayout
        bandText = TextView(this).apply {
            setTextColor(Color.parseColor("#2b1a10"))
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val go = TextView(this).apply {
            setText(R.string.sync_short)
            setTextColor(Color.WHITE)
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = android.view.Gravity.CENTER
            background = roundedButton(Color.parseColor("#2b1a10"), 22 * dp)
            setPadding((18 * dp).toInt(), 0, (18 * dp).toInt(), 0)
            minHeight = (48 * dp).toInt()
            setOnClickListener { syncByBluetooth() }
        }
        band = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            background = roundedButton(Color.parseColor("#f2b90f"), 24 * dp)
            setPadding((18 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
            addView(bandText); addView(go)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins((16 * dp).toInt(), (4 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
            }
            visibility = View.GONE
        }
        parent.addView(band, parent.indexOfChild(home))
    }

    private val isWide get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /** Com o celular deitado não há altura para três botões empilhados: o título sumia. */
    private fun sideBySide() {
        val dp = resources.displayMetrics.density
        val home = findViewById<LinearLayout>(R.id.home)
        home.orientation = LinearLayout.HORIZONTAL
        home.setPadding(home.paddingLeft, home.paddingTop, home.paddingRight, (12 * dp).toInt())
        for (i in 0 until home.childCount) home.getChildAt(i).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                .apply { if (i > 0) marginStart = (12 * dp).toInt() }
            setPadding((18 * dp).toInt(), (12 * dp).toInt(), (18 * dp).toInt(), (12 * dp).toInt())
        }
    }

    override fun onStart() {
        super.onStart()
        update.start()
    }

    override fun onStop() {
        update.close()
        super.onStop()
    }

    override fun refreshTask() {
        val points = app.points.all().size
        showCount("", "")
        showPanel("", R.string.waiting)
        // O painel só aparece para dizer como foi a troca com o computador.
        panel.visibility = if (app.notice == null) View.GONE else View.VISIBLE
        makeRoom(app.notice != null)
        for (id in intArrayOf(R.id.count, R.id.count_label)) findViewById<View>(id).visibility = View.GONE // nesta tela, sempre vazios
        val tags = app.stock.tags().count { it.status == TagStatus.IN_STOCK }
        val animals = app.herd.all().size
        val session = app.stock.openSessions().firstOrNull()?.mode
        fill(R.id.home_stock_total, resources.getQuantityString(R.plurals.tags_in_stock, tags, tags), session)
        fill(R.id.home_cattle_total, resources.getQuantityString(R.plurals.animals, animals, animals), app.openCattle())
        fill(R.id.home_field_total, resources.getQuantityString(R.plurals.points, points, points), null)
        val waiting = pendingParts()
        band.visibility = if (waiting.isEmpty() || app.notice != null) View.GONE else View.VISIBLE
        bandText.text = getString(R.string.to_send) + "\n" + waiting.joinToString(" · ")
    }

    /** Quando falta altura, saem a explicação e os totais, e nunca o título. */
    private fun makeRoom(notice: Boolean) {
        fun show(visible: Boolean, vararg ids: Int) {
            for (id in ids) findViewById<View>(id).visibility = if (visible) View.VISIBLE else View.GONE
        }
        val tall = !isWide || resources.configuration.screenHeightDp >= 480
        show(false, R.id.home_stock_text, R.id.home_cattle_text, R.id.home_field_text) // sem frases de explicação
        show(!notice, R.id.home_stock_total, R.id.home_cattle_total, R.id.home_field_total)
        findViewById<View>(R.id.home).apply {
            layoutParams = (layoutParams as LinearLayout.LayoutParams).apply { weight = if (notice && isWide) 5f else 9f }
        }
        // O verde de sempre sumiria no fundo verde do aviso.
        findViewById<View>(R.id.home_stock).background = roundedButton(Color.parseColor(if (notice) "#06592f" else "#0b8f4d"), radius)
    }

    private val radius get() = 28 * resources.displayMetrics.density

    private fun fill(id: Int, total: String, open: Mode?) {
        findViewById<TextView>(id).text = if (open == null) total else getString(R.string.in_progress, total, getString(open.title))
    }

    override fun onScan(scan: Scan) {
        super.onScan(scan)
        if (app.mode != Mode.HOME && !syncing) open(app.mode) // no meio da troca com o computador, fica aqui
    }

    override fun fillMenu(menu: Menu) {
        menu.item(R.string.find_animal, ::findAnimal)
        commonMenu(menu)
        menu.item(R.string.update_look, update::lookNow)
    }
}
