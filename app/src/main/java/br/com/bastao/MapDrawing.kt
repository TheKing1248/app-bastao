package br.com.bastao

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.pow

/** Um nome no mapa: [x] e [y] são a posição dentro do quadrado, de 0 a 1. */
class MapName(val text: String, val x: Float, val y: Float, val fromZoom: Double, val size: Float, val color: Int, val rank: Int)

/** Um quadrado pronto para desenhar: um traço só para cada aparência. */
class DrawnTile(private val paths: Map<Look, Path>, val names: List<MapName>) {

    /** A aparência de cada coisa, na ordem em que é desenhada. As cores lembram as do OpenStreetMap. */
    enum class Look(val fill: String = "", val line: String = "", val width: Float = 0f, val fromZoom: Int = 0, val dash: Boolean = false, val casing: String = "") {
        FARM(fill = "#eef0d5"), GRASS(fill = "#cdebb0"), WOOD(fill = "#add19e"), SAND(fill = "#f5e9c6"), WETLAND(fill = "#c9e3d4"),
        TOWN(fill = "#e0dfdf"), PARK(fill = "#c8e6b8"), WATER(fill = "#aad3df"),
        STREAM(line = "#8fc3d6", width = 1.5f, fromZoom = 12), RIVER(line = "#8fc3d6", width = 3f),
        BUILDING(fill = "#d2c6bb"), BORDER(line = "#a58fb8", width = 1.2f, dash = true),
        PATH(line = "#b07b4f", width = 1.2f, fromZoom = 13, dash = true), TRACK(line = "#a0713f", width = 1.8f, fromZoom = 12),
        SERVICE(line = "#ffffff", width = 3f, fromZoom = 13, casing = "#c3bcb0"), STREET(line = "#ffffff", width = 4f, fromZoom = 11, casing = "#bdb5a8"),
        RAIL(line = "#7d7d7d", width = 1.6f, fromZoom = 10), ROAD(line = "#f8e08a", width = 4.5f, casing = "#b79a3c"),
        HIGHWAY(line = "#f2a45c", width = 5.5f, casing = "#b3662a");
    }

    /** Desenha em [canvas], onde o quadrado vai de 0 a [EXTENT]; [scale] é quantos pixels da tela tem cada unidade. */
    fun draw(canvas: Canvas, paint: Paint, zoom: Double, scale: Float, density: Float) {
        val grow = 1.35.pow(zoom - 14).coerceIn(0.35, 3.5).toFloat()
        for (look in Look.entries) {
            val path = paths[look] ?: continue
            if (zoom < look.fromZoom - 0.5) continue
            paint.pathEffect = null
            if (look.fill.isNotEmpty()) {
                paint.style = Paint.Style.FILL
                paint.color = Color.parseColor(look.fill)
                canvas.drawPath(path, paint)
                continue
            }
            paint.style = Paint.Style.STROKE
            paint.strokeCap = if (look.dash) Paint.Cap.BUTT else Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            val width = (look.width * grow).coerceAtLeast(1f) * density / scale
            if (look.casing.isNotEmpty() && zoom >= 11) {
                paint.color = Color.parseColor(look.casing)
                paint.strokeWidth = width + 1.6f * density / scale
                canvas.drawPath(path, paint)
            }
            paint.color = Color.parseColor(look.line)
            paint.strokeWidth = width
            if (look.dash) paint.pathEffect = DashPathEffect(floatArrayOf(4 * density / scale, 3 * density / scale), 0f)
            canvas.drawPath(path, paint)
        }
        paint.pathEffect = null
    }

    companion object {
        const val EXTENT = 4096f
        private val LAYERS = setOf("landcover", "landuse", "park", "water", "waterway", "building", "boundary", "transportation", "place", "water_name", "transportation_name", "waterway_name")

        fun of(data: ByteArray): DrawnTile {
            val tile = VectorTile.parse(data, LAYERS)
            val paths = HashMap<Look, Path>()
            val names = ArrayList<MapName>()
            for ((name, layer) in tile.layers) for (f in layer.features) {
                val unit = EXTENT / layer.extent
                name(name, f, layer.extent)?.let(names::add)
                val look = look(name, f) ?: continue
                val area = look.fill.isNotEmpty()
                if (area != (f.kind == VectorTile.Kind.AREA) || f.kind == VectorTile.Kind.POINT) continue
                val path = paths.getOrPut(look, ::Path)
                for (p in f.parts) {
                    if (p.size < 4) continue
                    path.moveTo(p[0] * unit, p[1] * unit)
                    for (i in 2 until p.size step 2) path.lineTo(p[i] * unit, p[i + 1] * unit)
                    if (area) path.close()
                }
            }
            return DrawnTile(paths, names)
        }

        private fun look(layer: String, f: VectorTile.Feature): Look? = when (layer) {
            "landcover" -> when (f["class"]) { "farmland" -> Look.FARM; "grass" -> Look.GRASS; "wood" -> Look.WOOD; "sand" -> Look.SAND; "wetland" -> Look.WETLAND; else -> null }
            "landuse" -> when (f["class"]) { "residential", "suburb", "quarter", "neighbourhood", "commercial", "industrial", "retail" -> Look.TOWN; else -> null }
            "park" -> Look.PARK
            "water" -> if (f["brunnel"] == "tunnel") null else Look.WATER
            "waterway" -> if (f["brunnel"] == "tunnel") null else if (f["class"] == "river" || f["class"] == "canal") Look.RIVER else Look.STREAM
            "building" -> Look.BUILDING
            "boundary" -> if ((f["admin_level"].toIntOrNull() ?: 99) <= 8 && f["maritime"] != "1") Look.BORDER else null
            "transportation" -> when (f["class"]) {
                "motorway", "trunk" -> Look.HIGHWAY
                "primary", "secondary" -> Look.ROAD
                "tertiary", "minor" -> Look.STREET
                "service" -> Look.SERVICE
                "track" -> Look.TRACK
                "path" -> Look.PATH
                "rail" -> Look.RAIL
                else -> null
            }
            else -> null
        }

        private fun name(layer: String, f: VectorTile.Feature, extent: Int): MapName? {
            val road = layer == "transportation_name"
            val text = f["name:pt"].ifEmpty { f["name"] }.ifEmpty { if (road) f["ref"] else "" }
            val line = f.parts.maxByOrNull(IntArray::size) ?: return null
            if (text.isEmpty()) return null
            val middle = line.size / 4 * 2
            val x = line[middle].toFloat() / extent
            val y = line[middle + 1].toFloat() / extent
            // O que está na borda aparece também no quadrado vizinho: fica só num deles.
            if (x < 0 || x >= 1 || y < 0 || y >= 1) return null
            return when (layer) {
                "place" -> when (f["class"]) {
                    "city" -> MapName(text, x, y, 5.0, 16f, 0xff222222.toInt(), 0)
                    "town" -> MapName(text, x, y, 7.5, 15f, 0xff222222.toInt(), 1)
                    "village" -> MapName(text, x, y, 10.0, 14f, 0xff333333.toInt(), 2)
                    "country", "state", "continent", "province" -> null
                    else -> MapName(text, x, y, 12.5, 13f, 0xff444444.toInt(), 3)
                }
                "water_name", "waterway", "waterway_name" -> MapName(text, x, y, 12.5, 12f, 0xff2f6f8a.toInt(), 4)
                "transportation_name" -> MapName(text, x, y, if (f["class"] in setOf("motorway", "trunk", "primary", "secondary")) 11.0 else 14.0, 12f, 0xff5b4a33.toInt(), 5)
                else -> null
            }
        }
    }
}
