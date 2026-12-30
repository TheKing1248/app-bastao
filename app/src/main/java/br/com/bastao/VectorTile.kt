package br.com.bastao

/**
 * Um pedaço do mapa como o servidor o manda: Mapbox Vector Tile, versão 2, que é um protobuf com camadas de linhas e
 * áreas. Só o que o mapa desenha é lido. Um arquivo estragado lança [IllegalArgumentException].
 */
class VectorTile(val layers: Map<String, Layer>) {

    class Layer(val extent: Int, val features: List<Feature>)

    /** [parts] são os traços: x e y alternados, de 0 a [Layer.extent]. */
    class Feature(val kind: Kind, private val tags: Map<String, String>, val parts: List<IntArray>) {
        operator fun get(key: String): String = tags[key].orEmpty()
    }

    enum class Kind { POINT, LINE, AREA }

    companion object {
        /** Lê só as camadas em [wanted]. */
        fun parse(bytes: ByteArray, wanted: Set<String>): VectorTile {
            val layers = LinkedHashMap<String, Layer>()
            try {
                val tile = Reader(bytes, 0, bytes.size)
                while (tile.next()) if (tile.field == 3) layer(tile.message(), wanted, layers) else tile.skip()
            } catch (e: IndexOutOfBoundsException) {
                throw IllegalArgumentException("Mapa cortado", e)
            }
            return VectorTile(layers)
        }

        private fun layer(r: Reader, wanted: Set<String>, into: MutableMap<String, Layer>) {
            var name = ""
            var extent = 4096
            val features = ArrayList<Reader>()
            val keys = ArrayList<String>()
            val values = ArrayList<String>()
            while (r.next()) when (r.field) {
                1 -> name = r.string()
                2 -> features += r.message()
                3 -> keys += r.string()
                4 -> values += value(r.message())
                5 -> extent = r.varint().toInt()
                else -> r.skip()
            }
            if (name !in wanted) return
            require(extent in 1..65_536) { "Mapa com medida impossível" }
            into[name] = Layer(extent, features.mapNotNull { feature(it, keys, values) })
        }

        private fun value(r: Reader): String {
            var value = ""
            while (r.next()) value = when (r.field) {
                1 -> r.string()
                4, 5 -> r.varint().toString()
                6 -> zigzag(r.varint()).toString()
                7 -> (r.varint() != 0L).toString()
                else -> { r.skip(); value } // números quebrados: o mapa não os usa
            }
            return value
        }

        private fun feature(r: Reader, keys: List<String>, values: List<String>): Feature? {
            val tags = HashMap<String, String>()
            var kind: Kind? = null
            var parts = emptyList<IntArray>()
            while (r.next()) when (r.field) {
                2 -> {
                    val list = r.message()
                    while (list.more()) tags[keys[list.varint().toInt()]] = values[list.varint().toInt()]
                }
                3 -> kind = when (r.varint().toInt()) { 1 -> Kind.POINT; 2 -> Kind.LINE; 3 -> Kind.AREA; else -> null }
                4 -> parts = geometry(r.message())
                else -> r.skip()
            }
            return kind?.let { Feature(it, tags, parts) }
        }

        private fun geometry(r: Reader): List<IntArray> {
            val parts = ArrayList<IntArray>()
            var part = IntArray(16)
            var size = 0
            var x = 0
            var y = 0
            fun end() {
                if (size > 0) parts += part.copyOf(size)
                size = 0
            }
            while (r.more()) {
                val command = r.varint().toInt()
                val times = command ushr 3
                when (command and 7) {
                    1, 2 -> repeat(times) {
                        if (command and 7 == 1) end()
                        x += zigzag(r.varint()).toInt()
                        y += zigzag(r.varint()).toInt()
                        if (size + 2 > part.size) part = part.copyOf(part.size * 2)
                        part[size++] = x
                        part[size++] = y
                    }
                    7 -> Unit // fecha a área; quem desenha fecha sempre
                    else -> throw IllegalArgumentException("Traço desconhecido no mapa")
                }
            }
            end()
            return parts
        }

        private fun zigzag(n: Long) = (n ushr 1) xor -(n and 1)
    }

    /** Protobuf: o bastante para este formato. */
    private class Reader(private val bytes: ByteArray, private var at: Int, private val end: Int) {
        var field = 0
            private set
        private var wire = 0

        fun more() = at < end

        fun next(): Boolean {
            if (!more()) return false
            val tag = varint().toInt()
            field = tag ushr 3
            wire = tag and 7
            return true
        }

        fun varint(): Long {
            var value = 0L
            for (shift in 0..63 step 7) {
                if (at >= end) throw IndexOutOfBoundsException()
                val b = bytes[at++].toInt()
                value = value or ((b and 0x7f).toLong() shl shift)
                if (b >= 0) return value
            }
            throw IllegalArgumentException("Número comprido demais no mapa")
        }

        private fun take(size: Long): Int {
            if (size < 0 || size > end - at) throw IndexOutOfBoundsException()
            return at.also { at += size.toInt() }
        }

        fun message(): Reader {
            val size = varint()
            val start = take(size)
            return Reader(bytes, start, start + size.toInt())
        }

        fun string(): String {
            val size = varint()
            return String(bytes, take(size), size.toInt(), Charsets.UTF_8)
        }

        fun skip() {
            when (wire) {
                0 -> varint()
                1 -> take(8)
                2 -> take(varint())
                5 -> take(4)
                else -> throw IllegalArgumentException("Campo desconhecido no mapa")
            }
        }
    }
}
