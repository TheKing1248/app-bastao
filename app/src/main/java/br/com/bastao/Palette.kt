package br.com.bastao

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable

/**
 * As cores do "Painel gigante", as mesmas de inventario/interface/web/estilo.css: a cor da tela
 * inteira é a resposta. Mudou lá? Mude aqui.
 */
enum class Tone(text: String, soft: String, faint: String, background: String, card: String, foot: String) {
    ENTRY("#ffffff", "#b9d6c6", "#8fbfa5", "#07331e", "#0d472b", "#052616"),
    EXIT("#ffffff", "#d9c6ea", "#b393d1", "#2b1040", "#3c1a57", "#200b31"),
    CHECK("#ffffff", "#c0d3ea", "#8badd6", "#0a2540", "#123559", "#071b30"),
    /** Contagem e Manejo. */
    COUNTING("#ffffff", "#e2cdb8", "#c9a27d", "#3a2113", "#50301e", "#2b170c"),
    /** Pontos da fazenda. */
    FIELD("#ffffff", "#bfdde3", "#86b8c2", "#08303a", "#0f4450", "#062229"),
    OK("#ffffff", "#d3f5e2", "#a8e6c6", "#0b8f4d", "#0a7f44", "#07331e"),
    /** Saiu do estoque. */
    REMOVED("#ffffff", "#eddffb", "#d8b9f5", "#7a35b8", "#6b2ca4", "#2b1040"),
    /** Brinco desconhecido. */
    NEW("#ffffff", "#d9e8ff", "#aecdff", "#1763d6", "#1156bd", "#0a2540"),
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
    return dot(Color.parseColor(EAR_TAG_COLORS[color] ?: "#999999"), sizePx)
}

fun dot(color: Int, sizePx: Int): Drawable = GradientDrawable().apply {
    shape = GradientDrawable.OVAL
    setColor(color)
    setStroke(sizePx / 10 + 1, 0x33000000)
    setBounds(0, 0, sizePx, sizePx)
}

/** As quatro barras do sinal, com [level] delas cheias. */
class SignalBars(private val level: Int, private val color: Int, private val size: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    init { setBounds(0, 0, size, size) }
    override fun draw(canvas: Canvas) {
        val w = size / 5f
        for (i in 0 until 4) {
            paint.color = color
            paint.alpha = if (i < level) 255 else 70
            val left = bounds.left + i * size / 4f
            canvas.drawRoundRect(left, bounds.top + size * (0.72f - i * 0.24f), left + w, bounds.top + size.toFloat(), w / 3, w / 3, paint)
        }
    }
    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Fundo arredondado que responde ao toque. */
fun roundedButton(color: Int, radius: Float): Drawable {
    val shape = GradientDrawable().apply { setColor(color); cornerRadius = radius }
    val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = radius }
    return RippleDrawable(ColorStateList.valueOf(0x40808080), shape, mask)
}
