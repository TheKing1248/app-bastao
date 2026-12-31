package br.com.bastao

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Menu
import android.view.View
import android.view.WindowManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.RequiresApi
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.roundToInt

/**
 * Pontos da fazenda: um toque em Porteira, Cocho de água… marca o lugar com o GPS. O painel diz se o sinal está bom
 * e o que ficou marcado. O bastão não é usado aqui.
 */
class PointsActivity : ReaderActivity() {

    override val mode = Mode.POINTS
    override val idleTone = Tone.FIELD

    private val gps by lazy { Gps(this, ::update) }
    private val clock = Handler(Looper.getMainLooper())

    /** O que foi tocado e espera uma posição boa. */
    private class Pending(val type: String, val farm: Farm?, val tappedAt: Long)

    private var pending: Pending? = null

    /** O ponto que acabou de ser marcado e está no painel. */
    private var last: FieldPoint? = null
    private var lastAt = 0L
    private var failed = false
    private var interrupted = false // a tela saiu da frente no meio da espera
    private var failedAt = 0L
    private var asked = false
    private val typeButtons = ArrayList<Button>()
    private val map by lazy { findViewById<FarmMap>(R.id.map) }
    private val signal by lazy { findViewById<TextView>(R.id.gps_signal) }

    /** Numa tela baixa, os botões e o painel valem mais que o mapa: ele abre por um botão do rodapé. */
    private val short get() = resources.configuration.screenHeightDp < SHORT_SCREEN
    private var details: AlertDialog? = null

    /** O que está desenhado: o GPS avisa duas vezes por segundo, e redesenhar igual atrapalharia o toque. */
    private var drawn: Any? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        findViewById<View>(R.id.devices).visibility = View.INVISIBLE
        asked = savedInstanceState?.getBoolean(ASKED) ?: false
        buildButtons()
        map.tiles = app.maps
        map.onTap = { openMap(true) }
        map.onPoint = ::showPoint
        map.onArea = ::draw
        panel.setOnClickListener { showDetails() }
        openMap(savedInstanceState?.getBoolean(OPEN) ?: false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(ASKED, asked)
        outState.putBoolean(OPEN, map.open)
    }

    /** Uma grade de botões grandes, com a cor que o ponto tem no mapa do computador. */
    private fun buildButtons() {
        val grid = findViewById<LinearLayout>(R.id.point_types)
        grid.visibility = View.VISIBLE
        val height = if (short) 54 else 62
        for (types in (PointTypes.QUICK + "").chunked(COLUMNS)) {
            val row = LinearLayout(this).apply { isBaselineAligned = false }
            for (type in types) row.addView(Button(this, null, 0, R.style.PointButton).apply {
                // "Cocho" em cima e o que muda embaixo: cabe inteiro e dá para comparar.
                text = type.ifEmpty { getString(R.string.point_other) }.replaceFirst(" ", "\n")
                if (type.isNotEmpty()) setCompoundDrawables(dot(PointTypes.color(type), dp(DOT)), null, null, null)
                setOnClickListener { if (type.isEmpty()) chooseOther() else mark(type) }
                typeButtons.add(this)
            }, LinearLayout.LayoutParams(0, dp(height), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            grid.addView(row)
        }
        fitText((resources.displayMetrics.widthPixels - grid.paddingLeft - grid.paddingRight) / COLUMNS - dp(8))
    }

    /** Diminui a letra de todos os botões até o nome mais comprido caber em [width]: um nome cortado confunde. */
    private fun fitText(width: Int) {
        val room = typeButtons.first().let { width - it.compoundPaddingLeft - it.compoundPaddingRight }
        val longest = typeButtons.maxOf { b -> b.text.lines().maxOf { b.paint.measureText(it) } } + 1
        if (longest <= room) return
        val size = typeButtons.first().textSize * room / longest
        for (b in typeButtons) b.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
    }

    override fun onStart() {
        super.onStart()
        if (gps.state == Gps.State.NO_PERMISSION && !asked) askPermission()
        gps.start()
        tick()
    }

    override fun onStop() {
        clock.removeCallbacksAndMessages(null)
        gps.stop()
        if (pending != null) { // o ponto seria de outro lugar; na volta, a tela diz que não marcou
            pending = null
            failed = true
            interrupted = true
            failedAt = Gps.now()
        }
        details?.dismiss()
        super.onStop()
    }

    /** Sem sinal o GPS não avisa nada, e o prazo corre do mesmo jeito. */
    private fun tick() {
        update()
        clock.postDelayed(::tick, 1000)
    }

    // --- marcar

    private fun mark(type: String) {
        if (pending != null) return
        // O segundo toque de um toque duplo marcaria o mesmo lugar duas vezes.
        if (last?.type == type && Gps.now() - lastAt < DOUBLE_TAP) return
        if (gps.state != Gps.State.ON) return fixGps()
        val farms = app.herd.farms()
        val farm = farms.firstOrNull { it.name.equals(app.pointFarm.ifEmpty { app.lastFarm }, ignoreCase = true) } ?: farms.singleOrNull()
        if (farm == null && farms.isNotEmpty()) return chooseFarm { mark(type) }
        app.clearLastScan()
        last = null
        failed = false
        interrupted = false
        pending = Pending(type, farm, Gps.now())
        update()
    }

    private fun update() {
        pending?.let { p ->
            when (val decision = FixRules.decide(gps.fixes, p.tappedAt, Gps.now())) {
                is FixRules.Save -> save(p, decision.fix)
                FixRules.GiveUp -> {
                    pending = null
                    failed = true
                    interrupted = false
                    failedAt = Gps.now()
                    vibrate(longArrayOf(0, 200, 120, 200))
                }
                FixRules.Wait -> if (gps.state != Gps.State.ON) pending = null
            }
        }
        if (last != null && Gps.now() - lastAt > SHOW_LAST) last = null
        if (failed && Gps.now() - failedAt > SHOW_FAILURE) failed = false // o sinal pode ter voltado: o aviso não fica para sempre
        draw()
    }

    private fun save(p: Pending, fix: Fix) {
        pending = null
        last = app.points.mark(p.type, p.farm, fix, System.currentTimeMillis())
        lastAt = Gps.now()
        vibrate(if (fix.accuracy <= FixRules.GOOD) longArrayOf(0, 80) else longArrayOf(0, 80, 80, 80))
        refresh()
    }

    private fun chooseOther() {
        if (pending != null) return
        val types = (PointTypes.OTHERS + app.points.customTypes()) + getString(R.string.point_write)
        AlertDialog.Builder(this)
            .setTitle(R.string.point_what)
            .setItems(types.toTypedArray()) { _, i -> if (i == types.lastIndex) writeType() else mark(types[i]) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun writeType() {
        val field = newField().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setHint(R.string.point_write_hint)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.point_what)
            .setView(framed(field))
            .setPositiveButton(R.string.point_mark) { _, _ ->
                val type = PointTypes.clean(field.value(), app.points.customTypes())
                if (type.isNotEmpty()) mark(type)
            }
            .setNegativeButton(R.string.cancel, null)
            .show().window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        field.requestFocus()
    }

    private fun chooseFarm(then: () -> Unit = {}) {
        val farms = app.herd.farms()
        AlertDialog.Builder(this)
            .setTitle(R.string.point_which_farm)
            .setItems(farms.map { it.name }.toTypedArray()) { _, i ->
                app.pointFarm = farms[i].name
                draw()
                then()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- GPS

    private fun askPermission() {
        asked = true
        // O Android 12 e os seguintes só deixam pedir a posição exata junto com a aproximada.
        requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQUEST_GPS)
    }

    /** Leva a pessoa a resolver o que impede o GPS. */
    private fun fixGps() {
        when (gps.state) {
            Gps.State.MISSING -> toast(R.string.gps_missing)
            Gps.State.OFF -> openSettings(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            Gps.State.NO_PERMISSION -> { byHand = true; askPermission() }
            Gps.State.ON -> Unit
        }
    }

    /** O pedido veio de um toque: se o Android já não o mostra, abre os ajustes do aplicativo. */
    private var byHand = false

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        if (code != REQUEST_GPS) return super.onRequestPermissionsResult(code, permissions, results)
        if (results.isEmpty()) return
        val granted = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        when {
            granted -> gps.start()
            byHand && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) -> {
                toast(R.string.gps_allow_in_settings)
                openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
        }
        byHand = false
        update()
    }

    private fun openSettings(intent: Intent) = try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_SETTINGS))
    }

    // --- tela

    override fun refreshTask() {
        val points = app.points.all()
        val manyFarms = points.mapTo(HashSet()) { it.farm }.size > 1
        val waiting = points.count { !it.fromComputer }
        showCount(points.size.toString(), if (waiting > 0) getString(R.string.points_to_send, waiting) else getString(if (points.size == 1) R.string.point_one else R.string.point_many))
        cards.show(points.map { p ->
            Card(p.type, listOf(p.note, if (manyFarms) p.farm else "").filter { it.isNotEmpty() }.joinToString(" · "), time(p.takenAt), dot = PointTypes.color(p.type)) { showPoint(p.key) }
        })
        map.show(points)
        arrange()
        drawn = null
        draw()
    }

    // --- mapa

    /** Aberto, o mapa toma o lugar do painel e dos botões, com a lista embaixo. */
    private fun openMap(open: Boolean) {
        if (open && pending != null) return
        map.open = open
        arrange()
        if (Build.VERSION.SDK_INT >= 33) BackButton.set(this, if (open) ::closeMap else null)
        drawn = null
        draw()
    }

    /** Volta um passo: da escolha da área para o mapa, e do mapa para os botões. */
    private fun closeMap() = if (map.choosing) stopChoosing() else openMap(false)

    private fun arrange() {
        fun show(view: View, visible: Boolean) { view.visibility = if (visible) View.VISIBLE else View.GONE }
        show(panel, !map.open)
        show(findViewById(R.id.point_types), !map.open)
        show(map, map.open || !short)
        show(findViewById(R.id.list), map.open && !map.choosing && !cards.isEmpty)
        map.layoutParams = (map.layoutParams as LinearLayout.LayoutParams).apply { weight = if (map.open) 8f else 4f; topMargin = if (map.open) dp(8) else 0 }
    }

    /** Até o Android 12, o botão de voltar chega aqui. */
    @Deprecated("Deprecated in Java")
    @SuppressLint("GestureBackNavigation") // do Android 13 em diante, quem cuida é BackButton
    override fun onBackPressed() {
        if (map.open) return closeMap()
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    @RequiresApi(33)
    private object BackButton {
        private val callbacks = WeakHashMap<Activity, OnBackInvokedCallback>()

        fun set(activity: Activity, action: (() -> Unit)?) {
            callbacks.remove(activity)?.let(activity.onBackInvokedDispatcher::unregisterOnBackInvokedCallback)
            if (action == null) return
            val callback = OnBackInvokedCallback { action() }
            callbacks[activity] = callback
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        }
    }

    /** Mostra o quadro que diz qual área baixar. */
    private fun chooseArea() {
        if (pending != null) return
        if (!map.open) openMap(true)
        if (app.maps.download?.end == null && app.maps.download != null) return // o botão mostra o andamento, e para
        // O mapa acabou de crescer: o quadro espera a medida nova.
        map.post { if (map.choose()) { arrange(); toast(R.string.map_choose_help) } else toast(R.string.map_waiting); drawn = null; draw() }
    }

    private fun stopChoosing() {
        map.stopChoosing()
        arrange()
        drawn = null
        draw()
    }

    private fun downloadArea() {
        val area = map.area ?: return
        if (area.count > MapTiles.MAX_TILES) return toast(R.string.map_area_smaller)
        stopChoosing()
        app.maps.save(area.tiles()) { runOnUiThread(::downloadChanged) }
        downloadChanged()
    }

    private fun savedMaps() {
        val saved = app.maps.savedBytes()
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.map_offline_title)
            .setMessage(if (saved == 0L) getString(R.string.map_offline_none) else getString(R.string.map_offline_size, megabytes(saved)))
            .setPositiveButton(R.string.map_choose) { _, _ -> chooseArea() }
            .setNegativeButton(R.string.close, null)
        if (saved > 0) dialog.setNeutralButton(R.string.delete) { _, _ ->
            confirm(getString(R.string.map_delete_confirm), R.string.delete) {
                app.maps.deleteAll()
                map.reload()
                toast(R.string.map_deleted)
            }
        }
        dialog.show()
    }

    private fun megabytes(bytes: Long) = String.format(Locale("pt", "BR"), "%.1f MB", (bytes / 1_048_576.0).coerceAtLeast(0.1))

    /** O fim já foi dito: dois avisos podem chegar juntos. */
    private var toldEnd: MapTiles.Download? = null

    private fun downloadChanged() {
        val job = app.maps.download ?: return
        val end = job.end
        if (end != null && toldEnd !== job) {
            toldEnd = job
            map.reload()
            if (!isDestroyed) toast(when (end) {
                MapTiles.End.DONE -> R.string.map_saved
                MapTiles.End.CANCELLED -> R.string.map_stopped
                MapTiles.End.TOO_BIG -> R.string.map_too_big
                MapTiles.End.NO_INTERNET -> R.string.map_no_internet
            })
        }
        draw()
    }

    // --- detalhes do sinal

    /** Uma linha ou duas embaixo do painel, à parte dele: muda a cada segundo. */
    private fun drawSignal(shown: Shown) {
        val sky = gps.sky?.takeIf { shown.state == Gps.State.ON && app.notice == null && shown.last == null }
        signal.visibility = if (sky == null) View.GONE else View.VISIBLE
        if (sky == null) return
        val line = getString(signalName(sky)) + " · " + getString(R.string.gps_satellites_short, sky.used, sky.seen)
        if (signal.text.toString() != line) signal.text = line
        signal.setTextColor(tone.soft)
        val bars = when (sky.signal) { Sky.Signal.NONE -> 0; Sky.Signal.WEAK -> 1; Sky.Signal.FAIR -> 3; Sky.Signal.STRONG -> 4 }
        signal.setCompoundDrawables(SignalBars(bars, tone.text, dp(18)), null, null, null)
    }

    private fun signalName(sky: Sky) = when (sky.signal) {
        Sky.Signal.NONE -> R.string.signal_none
        Sky.Signal.WEAK -> R.string.signal_weak
        Sky.Signal.FAIR -> R.string.signal_fair
        Sky.Signal.STRONG -> R.string.signal_strong
    }

    private fun showDetails() {
        if (gps.state != Gps.State.ON) return
        details = AlertDialog.Builder(this).setTitle(R.string.gps_details).setMessage(detailsText()).setPositiveButton(R.string.close, null).show()
    }

    private fun detailsText(): String {
        val fix = gps.fixes.lastOrNull()
        val sky = gps.sky
        val lines = ArrayList<String>()
        if (fix == null) lines += getString(R.string.gps_searching) else {
            lines += getString(R.string.detail_accuracy, FixRules.describe(fix.accuracy.toDouble()))
            lines += getString(R.string.detail_latitude, String.format(Locale("pt", "BR"), "%.6f", fix.latitude))
            lines += getString(R.string.detail_longitude, String.format(Locale("pt", "BR"), "%.6f", fix.longitude))
            fix.altitude?.let { lines += getString(R.string.detail_altitude, it.roundToInt()) }
            lines += getString(R.string.detail_age, (Gps.now() - fix.at) / 1000)
        }
        if (sky != null) {
            lines += ""
            lines += getString(R.string.detail_signal, getString(signalName(sky)), sky.strength.roundToInt())
            lines += getString(R.string.gps_satellites, sky.used, sky.seen)
            for ((system, used, seen) in sky.systems) lines += getString(R.string.detail_system, system, used, seen)
        }
        return lines.joinToString("\n")
    }

    private data class Shown(
        val notice: Notice, val waiting: Boolean, val state: Gps.State, val last: FieldPoint?, val farm: String,
        val open: Boolean, val choosing: Boolean, val tooBig: Boolean, val download: String
    )

    private fun draw() {
        val state = gps.state
        val farms = app.herd.farms()
        val farm = if (farms.size > 1) app.pointFarm.ifEmpty { app.lastFarm }.ifEmpty { getString(R.string.farm) } else ""
        val job = app.maps.download?.takeIf { it.end == null }
        val shown = Shown(app.notice ?: notice(state), pending != null, state, last, farm, map.open, map.choosing, (map.area?.count ?: 0) > MapTiles.MAX_TILES,
            if (job == null) "" else getString(R.string.map_downloading, job.done * 100 / job.total.coerceAtLeast(1)))
        map.show(gps.current)
        drawSignal(shown)
        details?.takeIf { it.isShowing }?.setMessage(detailsText())
        if (shown == drawn) return
        drawn = shown
        showNotice(shown.notice)
        for (b in typeButtons) {
            b.background = roundedButton(tone.card, dp(18).toFloat())
            b.setTextColor(tone.text)
            b.alpha = if (shown.waiting) 0.4f else 1f
        }
        drawFoot(shown)
        drawSignal(shown) // a cor pode ter mudado
    }

    private fun notice(state: Gps.State): Notice {
        pending?.let { p ->
            val best = FixRules.best(gps.fixes, p.tappedAt)
            val detail = if (best == null) getString(R.string.gps_searching) else getString(R.string.gps_improving, FixRules.describe(best.accuracy.toDouble()))
            return Notice(Tone.FIELD, p.type, getString(R.string.stand_still), detail)
        }
        last?.let { p ->
            val good = p.accuracy <= FixRules.GOOD
            val detail = listOf(FixRules.describe(p.accuracy), p.note, if (p.note.isEmpty()) p.farm else "").filter { it.isNotEmpty() }.joinToString(" · ")
            return Notice(if (good) Tone.OK else Tone.REPEATED, getString(if (good) R.string.point_marked else R.string.point_marked_roughly), p.type, detail)
        }
        return when (state) {
            Gps.State.MISSING -> Notice(Tone.ERROR, getString(R.string.gps_missing), getString(R.string.gps_none))
            Gps.State.NO_PERMISSION -> Notice(Tone.REPEATED, getString(R.string.gps_needs_permission), getString(R.string.gps_blocked))
            Gps.State.OFF -> Notice(Tone.REPEATED, getString(R.string.gps_needs_on), getString(R.string.gps_off))
            Gps.State.ON -> {
                val fix = gps.current
                when {
                    failed && interrupted -> Notice(Tone.ERROR, getString(R.string.point_not_marked), getString(R.string.point_again), getString(R.string.point_left_screen))
                    failed -> Notice(Tone.ERROR, getString(R.string.point_not_marked), getString(R.string.gps_no_signal), getString(R.string.gps_open_sky))
                    fix == null -> Notice(Tone.FIELD, getString(R.string.gps_wait), getString(R.string.gps_searching_title), getString(R.string.gps_open_sky))
                    else -> Notice(
                        Tone.FIELD, getString(R.string.point_task), FixRules.describe(fix.accuracy.toDouble()),
                        getString(if (fix.accuracy <= FixRules.GOOD) R.string.gps_good else R.string.gps_poor)
                    )
                }
            }
        }
    }

    private fun drawFoot(shown: Shown) {
        val point = shown.last
        sideAction.visibility = View.GONE
        optionAction.visibility = View.GONE
        when {
            shown.open -> {
                button(sideAction, R.string.back) { closeMap() }
                if (shown.choosing) button(mainAction, if (shown.tooBig) R.string.map_area_smaller else R.string.map_download_this) { downloadArea() }
                else if (shown.download.isEmpty()) button(mainAction, R.string.map_download) { chooseArea() }
                else { button(mainAction, R.string.map_download) { app.maps.download?.cancel() }; mainAction.text = shown.download }
            }
            shown.waiting -> button(mainAction, R.string.cancel) { pending = null; draw() }
            point != null && app.notice == null -> {
                button(sideAction, R.string.undo) {
                    if (app.points.delete(point.key)) toast(R.string.point_undone)
                    last = null
                    refresh()
                }
                button(mainAction, if (point.note.isEmpty()) R.string.point_add_note else R.string.point_change_note) { editPoint(point) }
            }
            else -> {
                if (shown.farm.isNotEmpty()) button(sideAction, R.string.farm) { chooseFarm() }
                sideAction.text = shown.farm
                if (short) button(optionAction, R.string.map) { openMap(true) }
                when (shown.state) {
                    Gps.State.NO_PERMISSION -> button(mainAction, R.string.gps_allow, ::fixGps)
                    Gps.State.OFF -> button(mainAction, R.string.gps_turn_on, ::fixGps)
                    else -> button(mainAction, R.string.send, ::sendToComputer)
                }
            }
        }
    }

    private fun time(at: Long): String {
        val today = Calendar.getInstance().apply { for (f in intArrayOf(Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND, Calendar.MILLISECOND)) set(f, 0) }
        return SimpleDateFormat(if (at >= today.timeInMillis) "HH:mm" else "dd/MM", Locale("pt", "BR")).format(Date(at))
    }

    // --- um ponto

    private fun showPoint(key: String) {
        val p = app.points.point(key) ?: return refresh()
        val lines = listOf(
            p.note, p.farm, getString(R.string.point_when, SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(Date(p.takenAt)), FixRules.describe(p.accuracy)),
            if (p.isEditable) "" else "\n" + getString(R.string.point_change_there)
        )
        val dialog = AlertDialog.Builder(this)
            .setTitle(p.type)
            .setMessage(lines.filter { it.isNotEmpty() }.joinToString("\n"))
            .setNeutralButton(R.string.point_map) { _, _ -> openOutside(p) }
        if (p.isEditable) {
            dialog.setPositiveButton(R.string.point_edit) { _, _ -> editPoint(p) }
            dialog.setNegativeButton(R.string.delete) { _, _ ->
                confirm(getString(R.string.point_delete_confirm, p.type), R.string.delete) {
                    if (!app.points.delete(p.key)) toast(R.string.point_change_there)
                    if (last?.key == p.key) last = null
                    refresh()
                }
            }
        } else dialog.setPositiveButton(R.string.close, null)
        dialog.show()
    }

    private fun editPoint(p: FieldPoint) {
        val form = Form(this)
        val note = form.text(R.string.note, p.note, hint = R.string.point_note_hint)
        val type = form.text(R.string.point_what, p.type, PointTypes.QUICK + PointTypes.OTHERS + app.points.customTypes())
        form.show(p.type, R.string.save) {
            val clean = PointTypes.clean(type.value(), app.points.customTypes())
            if (clean.isEmpty()) throw HandlingRefused(getString(R.string.point_what))
            if (!app.points.change(p.key, clean, note.value())) toast(R.string.point_change_there)
            if (last?.key == p.key) last = app.points.point(p.key)
            refresh()
        }
        form.typeInto(listOf(note))
    }

    /** Abre o lugar no aplicativo de mapas do celular. */
    private fun openOutside(p: FieldPoint) {
        val place = "${p.latitude},${p.longitude}"
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$place?q=$place(${Uri.encode(p.type)})")))
        } catch (_: ActivityNotFoundException) {
            toast(R.string.point_no_map)
        }
    }

    /** O bastão conectado pode ler um brinco sem querer: aqui não vale nada. */
    override fun onScan(scan: Scan) {
        app.clearLastScan()
        toast(R.string.scan_on_points)
    }

    override fun fillMenu(menu: Menu) {
        menu.item(R.string.gps_details, ::showDetails)
        menu.item(R.string.map_offline, ::savedMaps)
        menu.item(R.string.sync, ::syncByBluetooth)
        menu.item(R.string.transfer, ::sendFile)
        menu.item(R.string.receive, ::chooseComputerFile)
        menu.item(R.string.save_file, ::saveFile)
    }

    private companion object {
        const val COLUMNS = 3
        const val DOT = 13 // dp
        const val SHORT_SCREEN = 600 // dp
        const val DOUBLE_TAP = 3_000L // milésimos
        const val SHOW_FAILURE = 20_000L
        const val SHOW_LAST = 45_000L // depois disso o painel volta a mostrar o sinal; o ponto continua na lista
        const val REQUEST_GPS = 7
        const val ASKED = "asked"
        const val OPEN = "open"
    }
}
