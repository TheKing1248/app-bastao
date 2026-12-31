package br.com.bastao

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Uma linha do cartão: o nome, o valor e se ele pede atenção. */
class DeviceRow(val label: Int, val value: String, val alert: Boolean = false)

/**
 * O cartão do bastão e o da balança: em cima, como o aparelho está agora; embaixo, o que dá para fazer com ele.
 * Enquanto está aberto, chama [ask] para medir o sinal e refaz as linhas.
 */
class DeviceDialog(
    private val activity: Activity,
    title: Int,
    private val rows: () -> List<DeviceRow>,
    actions: List<Pair<Int, () -> Unit>>,
    private val ask: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val table = column()
    private val dialog: AlertDialog
    private val measure = object : Runnable {
        override fun run() {
            ask()
            main.postDelayed(this, MEASURE_MS)
        }
    }

    init {
        val content = column().apply {
            setPadding(0, dp(8), 0, dp(10))
            addView(table)
            addView(View(activity).apply { setBackgroundColor(activity.getColor(R.color.field)) },
                LinearLayout.LayoutParams(-1, dp(2)).apply { setMargins(dp(24), dp(10), dp(24), dp(4)) })
        }
        dialog = AlertDialog.Builder(activity).setTitle(title).setView(ScrollView(activity).apply { addView(content) }).create()
        for ((label, action) in actions) content.addView(text(17f, if (label == R.string.device_connect) android.R.color.white else R.color.ink, R.font.archivo_bold).apply {
            setText(label)
            minHeight = dp(52)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
            if (label == R.string.device_connect) {
                gravity = Gravity.CENTER
                background = roundedButton(activity.getColor(R.color.accent), dp(18).toFloat())
            } else setBackgroundResource(TypedValue().also { activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }.resourceId)
            setOnClickListener {
                dialog.dismiss()
                action()
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { if (label == R.string.device_connect) setMargins(dp(24), dp(10), dp(24), dp(6)) })
        dialog.setOnDismissListener { main.removeCallbacks(measure) }
        refresh()
    }

    fun show() {
        dialog.show()
        measure.run()
    }

    fun dismiss() = dialog.dismiss()

    fun refresh() {
        val now = rows()
        while (table.childCount > now.size) table.removeViewAt(table.childCount - 1)
        while (table.childCount < now.size) table.addView(newRow())
        now.forEachIndexed { i, row ->
            val line = table.getChildAt(i) as LinearLayout
            (line.getChildAt(0) as TextView).setText(row.label)
            (line.getChildAt(1) as TextView).apply {
                if (text.toString() != row.value) text = row.value
                setTextColor(activity.getColor(if (row.alert) R.color.alert else R.color.ink))
            }
        }
    }

    private fun newRow() = LinearLayout(activity).apply {
        setPadding(dp(24), dp(7), dp(24), dp(7))
        addView(text(16f, R.color.ink_soft, R.font.archivo), LinearLayout.LayoutParams(-2, -2))
        addView(text(17f, R.color.ink, R.font.archivo_bold).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(16) })
    }

    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

    private fun text(size: Float, color: Int, font: Int) = TextView(activity).apply {
        textSize = size
        setTextColor(activity.getColor(color))
        typeface = androidx.core.content.res.ResourcesCompat.getFont(activity, font)
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()

    private companion object { const val MEASURE_MS = 2000L }
}
