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
    /** O número grande à direita: quantos animais, o peso. */
    val big: String = "",
    val bigSp: Float = 34f,
    /** Um aviso amarelo embaixo, só para o que foge do normal: "Falta enviar". */
    val badge: String = "",
    /** Em quantas linhas [number] e [detail] podem quebrar. */
    val lines: Int = 1,
    val detailLines: Int = 1,
    /** A cor do brinco numerado, numa bolinha ao lado de [number]. */
    val numberColor: String = "",
    val onClick: (() -> Unit)?,
)

/** As leituras, como as da fita do programa do computador, uma embaixo da outra. */
class CardAdapter(private val inflater: LayoutInflater, private val notDoubleTap: () -> Boolean = { true }) : BaseAdapter() {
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
            maxLines = card.lines
            setTextColor(tone.text)
            setCompoundDrawables(card.dot?.let { dot(it, (14 * density).toInt()) } ?: earTagDot(card.numberColor, (14 * density).toInt()), null, null, null)
        }
        view.findViewById<TextView>(R.id.big).apply {
            text = card.big
            textSize = card.bigSp
            setTextColor(tone.text)
            visibility = if (card.big.isEmpty()) View.GONE else View.VISIBLE
        }
        view.findViewById<TextView>(R.id.badge).apply {
            text = card.badge
            background = roundedButton(Tone.REPEATED.background, 12 * density)
            setTextColor(Tone.REPEATED.text)
            visibility = if (card.badge.isEmpty()) View.GONE else View.VISIBLE
        }
        view.findViewById<TextView>(R.id.time).apply {
            text = card.time
            setTextColor(tone.soft)
        }
        view.findViewById<TextView>(R.id.extra).apply {
            text = card.detail
            maxLines = card.detailLines
            setTextColor(tone.soft)
            setCompoundDrawables(earTagDot(card.earTagColor, (10 * density).toInt()), null, null, null)
            visibility = if (card.detail.isEmpty()) View.GONE else View.VISIBLE
        }
        // O segundo toque de um toque duplo abriria a mesma tela duas vezes.
        val onClick = card.onClick
        if (onClick == null) view.setOnClickListener(null) else view.setOnClickListener { if (notDoubleTap()) onClick() }
        view.isClickable = onClick != null
        return view
    }
}
