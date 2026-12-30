package br.com.bastao

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.LruCache
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.core.content.res.ResourcesCompat
import java.util.Locale
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow

/**
 * O mapa da tela dos pontos: o fundo do OpenStreetMap, os pontos marcados e onde a pessoa está. Sem internet e sem mapa
 * guardado, continua servindo: os pontos aparecem em escala, com o norte para cima, como no programa do computador.
 *
 * Pequeno, acompanha a pessoa, e um toque o abre. Aberto ([open]), arrasta, aproxima com dois dedos e abre um ponto.
 */
class FarmMap(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    /** De onde vem o fundo; nulo = sem fundo. */
    var tiles: MapTiles? = null
    var onTap: () -> Unit = {}
    var onPoint: (String) -> Unit = {}

    var open = false
        set(value) {
            field = value
            if (!value) { frame = null; follow() }
            invalidate()
        }

    /** O quadro da área a baixar, em pixels; nulo fora da escolha. O mapa anda embaixo dele, e os cantos se arrastam. */
    private var frame: RectF? = null
    val choosing get() = frame != null
    var onArea: () -> Unit = {}

    /** O que está dentro do quadro. */
    val area: MapArea?
        get() = frame?.let { f -> center?.let { c ->
            fun x(px: Float) = c[0] + (px - width / 2.0) / world
            fun y(py: Float) = c[1] + (py - height / 2.0) / world
            MapArea(x(f.left), y(f.top), x(f.right), y(f.bottom))
        } }

    /** Começa a escolha, afastando o mapa o bastante para caber uma fazenda. Devolve false se ainda não há mapa. */
    fun choose(): Boolean {
        if (center == null || width == 0) return false
        following = false // a pessoa andando não pode mudar a área
        zoom = zoom.coerceAtMost(CHOOSE_ZOOM)
        frame = fullFrame(width, height)
        invalidate()
        onArea()
        return true
    }

    /** O maior quadro que cabe, também com o celular deitado. */
    private fun fullFrame(w: Int, h: Int) = RectF(dp(36f), dp(64f).coerceAtMost(h * 0.3f), w - dp(36f), h - dp(56f).coerceAtMost(h * 0.25f))

    fun stopChoosing() {
        frame = null
        invalidate()
    }

    private class Marker(val point: FieldPoint, val x: Double, val y: Double)

    private var markers = emptyList<Marker>()
    private var here: Fix? = null

    /** O meio do mapa, em [Mercator]; nulo enquanto não há o que mostrar. */
    private var center: DoubleArray? = null
    private var zoom = START_ZOOM
    var following = true
        private set

    private sealed interface State
    private class Ready(val drawn: DrawnTile) : State
    private data object Loading : State
    private class Missing(val until: Long) : State

    private val cache = object : LruCache<Tile, State>(64) {}

    /** Algum pedaço que está na tela não tem como ser mostrado. */
    var incomplete = false
        private set

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = ResourcesCompat.getFont(context, R.font.archivo_bold) ?: Typeface.DEFAULT_BOLD }
    private val outline = Path()

    /** Quantos pixels tem a largura do mundo. */
    private val world get() = TILE * density * 2.0.pow(zoom)

    fun show(points: List<FieldPoint>) {
        markers = points.map { Marker(it, Mercator.x(it.longitude), Mercator.y(it.latitude)) }
        if (center == null) markers.firstOrNull()?.let { center = doubleArrayOf(it.x, it.y) }
        invalidate()
    }

    fun show(fix: Fix?) {
        if (fix === here) return
        here = fix
        if (following && fix != null) center = doubleArrayOf(Mercator.x(fix.longitude), Mercator.y(fix.latitude))
        invalidate()
    }

    /** Volta para onde a pessoa está, ou para o ponto mais novo. */
    fun follow() {
        following = true
        here?.let { center = doubleArrayOf(Mercator.x(it.longitude), Mercator.y(it.latitude)) }
        invalidate()
    }

    /** O fundo mudou: baixou, apagou ou a internet voltou. */
    fun reload() {
        cache.evictAll()
        invalidate()
    }

    // --- desenho

    private fun screenX(x: Double) = ((x - center!![0]) * world + width / 2.0).toFloat()
    private fun screenY(y: Double) = ((y - center!![1]) * world + height / 2.0).toFloat()

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        if (frame != null) { frame = fullFrame(w, h); onArea() }
        outline.reset()
        outline.addRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), dp(18f), dp(18f), Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.clipPath(outline)
        canvas.drawColor(LAND)
        if (center == null) {
            write(canvas, context.getString(R.string.map_waiting), width / 2f, height / 2f, 15f, SOFT, Paint.Align.CENTER, false)
            canvas.restore()
            return
        }
        val busy = ArrayList<RectF>()
        val names = background(canvas)
        val note = RectF(0f, height - dp(18f), width.toFloat(), height.toFloat())
        busy += note
        position(canvas, busy)
        points(canvas, busy)
        for (n in names) {
            val x = screenX(n.first)
            val y = screenY(n.second)
            place(n.third.text.take(28), n.third.size, x, y, Paint.Align.CENTER, busy)?.let { write(canvas, n.third.text.take(28), x, it, n.third.size, n.third.color, Paint.Align.CENTER) }
        }
        frame?.let { frame(canvas, it) }
        ruler(canvas)
        credit(canvas)
        if (canReturn) target(canvas)
        here?.takeIf { open && !choosing }?.let { write(canvas, FixRules.describe(it.accuracy.toDouble()), dp(14f), dp(26f), 17f, INK, Paint.Align.LEFT) }
        if (incomplete && !choosing) write(canvas, context.getString(R.string.map_none_here), width / 2f, dp(if (open) 48f else 22f), 13f, SOFT, Paint.Align.CENTER)
        canvas.restore()
    }

    /** Desenha o fundo e devolve os nomes que cabem neste nível, do mais importante ao menos. */
    private fun background(canvas: Canvas): List<Triple<Double, Double, MapName>> {
        incomplete = false
        val source = tiles ?: return emptyList()
        val z = floor(zoom).toInt().coerceIn(MapTiles.MIN_ZOOM, MapTiles.MAX_ZOOM)
        val n = 1 shl z
        val (cx, cy) = center!!.let { it[0] to it[1] }
        val halfW = width / 2.0 / world
        val halfH = height / 2.0 / world
        val names = LinkedHashMap<String, Triple<Double, Double, MapName>>()
        for (ty in floor((cy - halfH) * n).toInt().coerceAtLeast(0)..floor((cy + halfH) * n).toInt().coerceAtMost(n - 1))
            for (tx in floor((cx - halfW) * n).toInt().coerceAtLeast(0)..floor((cx + halfW) * n).toInt().coerceAtMost(n - 1)) {
                val want = Tile(z, tx, ty)
                val (tile, drawn) = best(source, want) ?: continue
                val side = 1.0 / (1 shl tile.z)
                // Recorta no quadrado pedido, em pixels inteiros, para não aparecer a emenda.
                canvas.save()
                canvas.clipRect(floor(screenX(tx.toDouble() / n)).toInt(), floor(screenY(ty.toDouble() / n)).toInt(),
                    floor(screenX((tx + 1.0) / n)).toInt(), floor(screenY((ty + 1.0) / n)).toInt())
                val scale = (side * world / DrawnTile.EXTENT).toFloat()
                canvas.translate(screenX(tile.x * side), screenY(tile.y * side))
                canvas.scale(scale, scale)
                drawn.draw(canvas, paint, zoom, scale, density)
                canvas.restore()
                for (name in drawn.names) if (zoom >= name.fromZoom) names.getOrPut(name.text + tile) { Triple((tile.x + name.x) * side, (tile.y + name.y) * side, name) }
            }
        return names.values.sortedBy { it.third.rank }
    }

    /** O quadrado pedido ou, enquanto ele não chega, um de cima, ampliado. */
    private fun best(source: MapTiles, want: Tile): Pair<Tile, DrawnTile>? {
        var tile = want
        var waiting = false
        while (true) {
            when (val state = cache.get(tile)) {
                is Ready -> return tile to state.drawn
                Loading -> waiting = true
                is Missing -> if (System.currentTimeMillis() > state.until) { request(source, tile); waiting = true }
                null -> if (!waiting) { request(source, tile); waiting = true }
            }
            if (tile.z == MapTiles.MIN_ZOOM) break
            tile = tile.parent
        }
        if (!waiting) incomplete = true
        return null
    }

    private fun request(source: MapTiles, tile: Tile) {
        cache.put(tile, Loading)
        source.load(tile) { data ->
            val drawn = try { data?.let(DrawnTile::of) } catch (_: IllegalArgumentException) { null }
            post {
                cache.put(tile, if (drawn == null) Missing(System.currentTimeMillis() + MISSING_FOR) else Ready(drawn))
                invalidate()
            }
        }
    }

    private fun position(canvas: Canvas, busy: MutableList<RectF>) {
        val fix = here ?: return
        val x = screenX(Mercator.x(fix.longitude))
        val y = screenY(Mercator.y(fix.latitude))
        val radius = (fix.accuracy / Mercator.metres(fix.latitude) * world).toFloat()
        paint.style = Paint.Style.FILL
        paint.color = 0x332a7de1
        canvas.drawCircle(x, y, radius, paint)
        disc(canvas, x, y, dp(8f), BLUE, Color.WHITE)
        busy += RectF(x - dp(11f), y - dp(11f), x + dp(11f), y + dp(11f))
    }

    private fun points(canvas: Canvas, busy: MutableList<RectF>) {
        val r = dp(if (open) 8f else 6.5f)
        val near = markers.map { Triple(it, screenX(it.x), screenY(it.y)) }
            .filter { it.second > -r && it.third > -r && it.second < width + r && it.third < height + r }
        for ((m, x, y) in near.asReversed()) {
            disc(canvas, x, y, r, PointTypes.color(m.point.type), 0xff10313a.toInt())
            busy += RectF(x - r, y - r, x + r, y + r)
        }
        if (!open) return
        for ((m, x, y) in near) {
            val name = m.point.note.ifEmpty { m.point.type }.let { if (it.length > 24) it.take(23).trimEnd() + "…" else it }
            val gap = r + dp(4f)
            for ((align, at) in listOf(Paint.Align.LEFT to x + gap, Paint.Align.RIGHT to x - gap)) {
                val line = place(name, 13f, at, y, align, busy) ?: continue
                write(canvas, name, at, line, 13f, INK, align)
                break
            }
        }
    }

    private fun disc(canvas: Canvas, x: Float, y: Float, r: Float, color: Int, edge: Int) {
        paint.style = Paint.Style.FILL
        paint.color = edge
        canvas.drawCircle(x, y, r, paint)
        paint.color = color
        canvas.drawCircle(x, y, r - dp(2f), paint)
    }

    /** A linha de base do texto, se ele cabe ali sem cobrir nada; senão, nulo. */
    private fun place(name: String, size: Float, x: Float, y: Float, align: Paint.Align, busy: MutableList<RectF>): Float? {
        text.textSize = size * resources.displayMetrics.density
        val w = text.measureText(name)
        val left = when (align) { Paint.Align.LEFT -> x; Paint.Align.RIGHT -> x - w; else -> x - w / 2 }
        val box = RectF(left - dp(2f), y - dp(size * 0.65f), left + w + dp(2f), y + dp(size * 0.65f))
        if (box.left < dp(4f) || box.right > width - dp(4f) || box.top < dp(4f) || box.bottom > height || busy.any { RectF.intersects(it, box) }) return null
        busy += box
        return y + dp(size * 0.35f)
    }

    private fun write(canvas: Canvas, name: String, x: Float, y: Float, size: Float, color: Int, align: Paint.Align, halo: Boolean = true) {
        text.textSize = size * resources.displayMetrics.density
        text.textAlign = align
        if (halo) {
            text.style = Paint.Style.STROKE
            text.strokeWidth = dp(3f)
            text.strokeJoin = Paint.Join.ROUND
            text.color = 0xe6ffffff.toInt()
            canvas.drawText(name, x, y, text)
        }
        text.style = Paint.Style.FILL
        text.color = color
        canvas.drawText(name, x, y, text)
    }

    /** A escala, com uma medida redonda. */
    private fun ruler(canvas: Canvas) {
        val metres = Mercator.metres(Mercator.latitude(center!![1])) / world
        val most = dp(if (open) 110f else 80f) * metres
        val power = 10.0.pow(floor(ln(most) / ln(10.0)))
        val size = listOf(5.0, 2.0, 1.0).map { it * power }.first { it <= most }
        val w = (size / metres).toFloat()
        val x = dp(12f)
        val y = height - dp(24f)
        paint.style = Paint.Style.FILL
        paint.color = 0xe6ffffff.toInt()
        canvas.drawRect(x - dp(1f), y - dp(2f), x + w + dp(1f), y + dp(2f), paint)
        paint.color = INK
        canvas.drawRect(x, y - dp(1f), x + w, y + dp(1f), paint)
        write(canvas, if (size >= 1000) "${(size / 1000).toInt()} km" else "${size.toInt().coerceAtLeast(1)} m", x, y - dp(5f), 12f, INK, Paint.Align.LEFT)
    }

    /** Quem fez o mapa: a licença pede que fique sempre à vista. */
    private fun credit(canvas: Canvas) {
        if (tiles == null) return
        val credit = context.getString(R.string.map_credit)
        text.textSize = 9.5f * density
        val w = text.measureText(credit)
        paint.style = Paint.Style.FILL
        paint.color = 0xccffffff.toInt()
        canvas.drawRect(width - w - dp(20f), height - dp(16f), width.toFloat(), height.toFloat(), paint)
        write(canvas, credit, width - dp(12f), height - dp(4.5f), 9.5f, SOFT, Paint.Align.RIGHT, false)
    }

    // --- escolher a área

    private fun frame(canvas: Canvas, f: RectF) {
        val size = area ?: return
        val fits = size.count <= MapTiles.MAX_TILES
        paint.style = Paint.Style.FILL
        paint.color = 0x8010313a.toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), f.top, paint)
        canvas.drawRect(0f, f.bottom, width.toFloat(), height.toFloat(), paint)
        canvas.drawRect(0f, f.top, f.left, f.bottom, paint)
        canvas.drawRect(f.right, f.top, width.toFloat(), f.bottom, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(3f)
        paint.color = if (fits) BLUE else RED
        canvas.drawRect(f, paint)
        for ((x, y) in corners(f)) disc(canvas, x, y, dp(13f), Color.WHITE, if (fits) BLUE else RED)
        val format = if (minOf(size.width, size.height) < 9_950) "%.1f" else "%.0f"
        val km = { m: Double -> format.format(BRAZIL, m / 1000) }
        val name = context.getString(if (fits) R.string.map_area else R.string.map_area_big, km(size.width), km(size.height))
        write(canvas, name, width / 2f, dp(38f), 17f, if (fits) INK else RED, Paint.Align.CENTER)
    }

    private fun corners(f: RectF) = listOf(f.left to f.top, f.right to f.top, f.left to f.bottom, f.right to f.bottom)

    /** O canto que está sendo arrastado, na ordem de [corners]. */
    private var corner = -1

    /** Arrasta um canto. Devolve true se o toque é dele, e não do mapa. */
    private fun dragCorner(e: MotionEvent): Boolean {
        val f = frame ?: return false.also { corner = -1 }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val near = corners(f).withIndex().minBy { (_, c) -> hypot(c.first - e.x, c.second - e.y) }
                corner = if (hypot(near.value.first - e.x, near.value.second - e.y) < dp(30f)) near.index else -1
            }
            MotionEvent.ACTION_MOVE -> if (corner >= 0) {
                val least = dp(80f).coerceAtMost(height * 0.3f)
                val top = dp(52f).coerceAtMost(height * 0.3f)
                val bottom = height - dp(32f).coerceAtMost(height * 0.25f)
                if (corner % 2 == 0) f.left = e.x.coerceIn(dp(14f), f.right - least) else f.right = e.x.coerceIn(f.left + least, width - dp(14f))
                if (corner < 2) f.top = e.y.coerceIn(top, f.bottom - least) else f.bottom = e.y.coerceIn(f.top + least, bottom)
                invalidate()
                onArea()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (corner >= 0) return true.also { corner = -1 }
        }
        return corner >= 0
    }

    // --- voltar para onde a pessoa está

    private val canReturn get() = open && !choosing && !following && here != null
    private val targetX get() = width - dp(38f)
    private val targetY get() = height - dp(54f)

    private fun target(canvas: Canvas) {
        disc(canvas, targetX, targetY, dp(26f), Color.WHITE, 0x5510313a)
        paint.color = BLUE
        canvas.drawCircle(targetX, targetY, dp(6f), paint)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeWidth = dp(2.5f)
        canvas.drawCircle(targetX, targetY, dp(11f), paint)
        for ((dx, dy) in listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f))
            canvas.drawLine(targetX + dx * dp(11f), targetY + dy * dp(11f), targetX + dx * dp(16f), targetY + dy * dp(16f), paint)
    }

    // --- toque

    private val drags = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (!open) return false
            move(dx, dy)
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (!open) { performClick(); return true }
            if (canReturn && hypot(targetX - e.x, targetY - e.y) < dp(28f)) { follow(); return true }
            if (choosing) return true
            val near = markers.minByOrNull { hypot(screenX(it.x) - e.x, screenY(it.y) - e.y) } ?: return true
            if (hypot(screenX(near.x) - e.x, screenY(near.y) - e.y) < dp(24f)) onPoint(near.point.key)
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (open) zoomBy(2f, e.x, e.y)
            return true
        }
    })

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            if (open) zoomBy(d.scaleFactor, d.focusX, d.focusY)
            return true
        }
    })

    private fun move(dx: Float, dy: Float) {
        val c = center ?: return
        center = doubleArrayOf((c[0] + dx / world).coerceIn(0.0, 1.0), (c[1] + dy / world).coerceIn(0.0, 1.0))
        following = false
        invalidate()
        if (choosing) onArea()
    }

    /** Aproxima sem tirar do lugar o que está em ([x], [y]). */
    fun zoomBy(factor: Float, x: Float = width / 2f, y: Float = height / 2f) {
        val c = center ?: return
        val dx = x - width / 2.0
        val dy = y - height / 2.0
        val before = world
        zoom = (zoom + log2(factor.toDouble())).coerceIn(MapTiles.MIN_ZOOM.toDouble(), MOST_ZOOM)
        // Acompanhando a pessoa, o meio é ela.
        if (!following) center = doubleArrayOf(c[0] + dx / before - dx / world, c[1] + dy / before - dy / world)
        invalidate()
        if (choosing) onArea()
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (!open) onTap()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (dragCorner(event)) return true
        pinch.onTouchEvent(event)
        drags.onTouchEvent(event)
        return true
    }

    private companion object {
        const val TILE = 512
        const val START_ZOOM = 14.6
        const val MOST_ZOOM = 19.0
        const val CHOOSE_ZOOM = 11.2
        const val MISSING_FOR = 30_000L
        val LAND = 0xfff2efe9.toInt()
        val INK = 0xff10313a.toInt()
        val SOFT = 0xff4c5a5e.toInt()
        val BLUE = 0xff2a7de1.toInt()
        val RED = 0xffcf2f1d.toInt()
        val BRAZIL = Locale("pt", "BR")
    }
}
