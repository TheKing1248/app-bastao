package br.com.bastao

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView

class Card(
    val number: String,
    val detail: String,
    val time: String,
    val earTagColor: String = "",
    /** Nulo: a cor da própria tela. */
    val tone: Tone? = null,
    /** Uma bolinha desta cor ao lado de [number]. */
    val dot: Int? = null,
    val onClick: () -> Unit,
)

/** As leituras, como as da fita do programa do computador, uma embaixo da outra. */
class CardAdapter(private val inflater: LayoutInflater) : BaseAdapter() {
    private var items: List<Card> = emptyList()
    private var screen = Tone.ENTRY

    fun show(items: List<Card>) {
        this.items = items
        notifyDataSetChanged()
    }

    fun paint(screen: Tone) {
        this.screen = screen
        notifyDataSetChanged()
    }

    override fun getCount() = items.size
    override fun getItem(position: Int) = items[position]
    override fun getItemId(position: Int) = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: inflater.inflate(R.layout.row_card, parent, false)
        val card = items[position]
        // Um cartão amarelo numa tela amarela sumiria.
        val tone = card.tone?.takeIf { it != screen } ?: screen
        val density = parent.resources.displayMetrics.density
        view.background = roundedButton(if (tone == screen) screen.card else tone.background, 16 * density)
        view.findViewById<TextView>(R.id.number).apply {
            text = card.number
            setTextColor(tone.text)
            setCompoundDrawables(card.dot?.let { dot(it, (14 * density).toInt()) }, null, null, null)
        }
        view.findViewById<TextView>(R.id.time).apply {
            text = card.time
            setTextColor(tone.soft)
        }
        view.findViewById<TextView>(R.id.extra).apply {
            text = card.detail
            setTextColor(tone.soft)
            setCompoundDrawables(earTagDot(card.earTagColor, (10 * density).toInt()), null, null, null)
            visibility = if (card.detail.isEmpty()) View.GONE else View.VISIBLE
        }
        view.setOnClickListener { card.onClick() }
        return view
    }
}
