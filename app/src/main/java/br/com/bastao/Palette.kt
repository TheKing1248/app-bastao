package br.com.bastao

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable

/**
 * As cores do "Painel gigante", as mesmas de inventario/interface/web/estilo.css: a cor da tela
 * inteira é a resposta. Mudou lá? Mude aqui.
 */
enum class Tone(text: String, soft: String, faint: String, background: String, card: String, foot: String) {
    READING("#ffffff", "#b9d6c6", "#8fbfa5", "#07331e", "#0d472b", "#052616"),
    COUNTING("#ffffff", "#e2cdb8", "#c9a27d", "#3a2113", "#50301e", "#2b170c"),
    OK("#ffffff", "#d3f5e2", "#a8e6c6", "#0b8f4d", "#0a7f44", "#07331e"),
    REPEATED("#332400", "#5e4500", "#7d5e00", "#ffc93c", "#f3b81f", "#332400"),
    ERROR("#ffffff", "#ffe0da", "#ffbfb3", "#cf2f1d", "#b82616", "#470e07");

    val text = Color.parseColor(text)
    val soft = Color.parseColor(soft)
    val faint = Color.parseColor(faint)
    val background = Color.parseColor(background)
    val card = Color.parseColor(card)
    val foot = Color.parseColor(foot)
    val isLight get() = this == REPEATED
}

private val EAR_TAG_COLORS = mapOf(
    "Amarelo" to "#f4c20d", "Azul" to "#2f6fde", "Vermelho" to "#d6362b", "Verde" to "#2f9e54",
    "Laranja" to "#ef7d1a", "Branco" to "#ffffff", "Preto" to "#1d1d1f", "Rosa" to "#f08db8", "Roxo" to "#8446c2"
)

/** A bolinha com a cor do brinco, ou nulo se não é um brinco numerado. */
fun earTagDot(color: String, sizePx: Int): Drawable? {
    if (color.isEmpty()) return null
    return GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.parseColor(EAR_TAG_COLORS[color] ?: "#999999"))
        setStroke(sizePx / 10 + 1, 0x33000000)
        setBounds(0, 0, sizePx, sizePx)
    }
}

/** Fundo arredondado que responde ao toque. */
fun roundedButton(color: Int, radius: Float): Drawable {
    val shape = GradientDrawable().apply { setColor(color); cornerRadius = radius }
    val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = radius }
    return RippleDrawable(ColorStateList.valueOf(0x40808080), shape, mask)
}
