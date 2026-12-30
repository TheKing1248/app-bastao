package br.com.bastao

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.text.InputType
import android.text.method.DigitsKeyListener
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar

/** Uma janela com campos montada conforme o que se pede; cada campo novo vai embaixo do anterior. */
class Form(private val activity: Activity) {
    private val density = activity.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()

    private val fields = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(8), dp(24), dp(4))
    }

    /** O rótulo de cada campo, para esconder os dois juntos. */
    private val labels = HashMap<View, View>()

    private fun <T : View> add(label: Int, field: T): T = add(activity.getString(label), field)

    private fun <T : View> add(label: String, field: T): T {
        val title = TextView(activity, null, 0, R.style.FieldLabel).apply { text = label }
        fields.addView(title, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .let { LinearLayout.LayoutParams(it) }.apply { topMargin = dp(10); bottomMargin = dp(4) })
        fields.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)))
        labels[field] = title
        return field
    }

    fun setVisible(field: View, visible: Boolean) {
        for (view in listOfNotNull(field, labels[field])) view.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun text(label: Int, value: String = "", suggestions: List<String> = emptyList(), hint: Int = 0): AutoCompleteTextView =
        add(label, AutoCompleteTextView(activity, null, android.R.attr.editTextStyle)).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(value)
            threshold = 1
            if (hint != 0) setHint(hint)
            setAdapter(ArrayAdapter(activity, android.R.layout.simple_list_item_1, suggestions))
            // Tocar no campo vazio já mostra o que foi usado antes.
            val open = { if (text.isEmpty() && suggestions.isNotEmpty() && isAttachedToWindow) showDropDown() }
            setOnClickListener { open() }
            setOnFocusChangeListener { _, focused -> if (focused) post { open() } }
        }

    /** Uma resposta curta, com o teclado de números quando [number]. */
    fun answer(label: String, number: Boolean): EditText = add(label, EditText(activity)).apply {
        setSingleLine()
        inputType = if (number) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        // O teclado de números de alguns celulares só tem ponto, e o de outros só vírgula: valem os dois.
        if (number) keyListener = DigitsKeyListener.getInstance("0123456789.,")
        imeOptions = EditorInfo.IME_ACTION_NEXT
    }

    /** Abre o teclado no primeiro campo; o "pronto" do último salva. Chame depois de [show]. */
    fun typeInto(answers: List<EditText>) {
        val dialog = checkNotNull(shown)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        answers.first().requestFocus()
        answers.last().imeOptions = EditorInfo.IME_ACTION_DONE
        answers.last().setOnEditorActionListener { _, action, _ ->
            (action == EditorInfo.IME_ACTION_DONE).also { if (it) dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick() }
        }
    }

    private var shown: AlertDialog? = null

    fun list(label: Int, options: List<String>, selected: Int = 0): Spinner = add(label, Spinner(activity)).apply {
        adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_item, options).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        setSelection(selected)
    }

    /** Um campo sem rótulo, embaixo do último: a fazenda nova, por exemplo. */
    fun below(hint: Int): EditText = EditText(activity).apply {
        setSingleLine()
        setHint(hint)
        fields.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply { topMargin = dp(6) })
    }

    fun line(): TextView = TextView(activity).apply {
        textSize = 15f
        setTextColor(activity.getColor(R.color.ink_soft))
        setPadding(dp(4), dp(6), dp(4), 0)
        fields.addView(this)
    }

    /** Um dia, escolhido no calendário; não aceita o futuro. */
    inner class Day(label: Int, var value: Long) {
        init {
            add(label, EditText(activity)).apply {
                isFocusable = false
                inputType = InputType.TYPE_NULL
                setText(formatDay(value))
                setOnClickListener {
                    val c = Calendar.getInstance().apply { timeInMillis = value }
                    DatePickerDialog(activity, { _, y, m, d ->
                        value = Calendar.getInstance().apply { clear(); set(y, m, d) }.timeInMillis
                        setText(formatDay(value))
                    }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).apply {
                        datePicker.maxDate = System.currentTimeMillis()
                    }.show()
                }
            }
        }
    }

    /** [onSave] recusa com [HandlingRefused]: o motivo aparece e a janela continua aberta. */
    fun show(title: String, action: Int, other: Pair<Int, () -> Unit>? = null, onSave: () -> Unit): AlertDialog {
        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(ScrollView(activity).apply { addView(fields) })
            .setPositiveButton(action, null)
            .setNegativeButton(R.string.cancel, null)
            .apply { other?.let { (text, open) -> setNeutralButton(text) { _, _ -> open() } } }
            .show()
        shown = dialog
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            try {
                onSave()
                dialog.dismiss()
            } catch (e: HandlingRefused) {
                Toast.makeText(activity, e.message, Toast.LENGTH_LONG).show()
            }
        }
        return dialog
    }
}

/** A escolha de uma lista mudou; também é chamada quando ela aparece. */
fun onSelect(action: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
    override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) = action(position)
    override fun onNothingSelected(parent: AdapterView<*>?) = Unit
}
