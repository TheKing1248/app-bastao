package br.com.bastao

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

/** Um quadrado do mapa. No nível z, o mundo tem 2^z quadrados de lado. */
data class Tile(val z: Int, val x: Int, val y: Int) {
    val parent get() = Tile(z - 1, x shr 1, y shr 1)
}

/** Contas do mapa: Web Mercator, com o mundo indo de 0 a 1, de oeste para leste e de norte para sul. */
object Mercator {
    const val MAX_LATITUDE = 85.0511
    private const val EARTH = 40_075_016.686 // metros, a volta no equador

    fun x(longitude: Double) = (longitude + 180) / 360
    fun y(latitude: Double): Double {
        val r = Math.toRadians(latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE))
        return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2
    }

    fun longitude(x: Double) = x * 360 - 180
    fun latitude(y: Double) = Math.toDegrees(atan(sinh(PI * (1 - 2 * y))))

    /** Quantos metros tem a largura do mundo nesta latitude. */
    fun metres(latitude: Double) = EARTH * cos(Math.toRadians(latitude))

}

/** Uma área do mapa, em [Mercator]. */
class MapArea(val west: Double, val north: Double, val east: Double, val south: Double) {
    private val latitude get() = Mercator.latitude((north + south) / 2)

    /** Em metros. */
    val width get() = (east - west) * Mercator.metres(latitude)
    val height get() = (south - north) * Mercator.metres(latitude)

    private fun <T> levels(each: (z: Int, xs: IntRange, ys: IntRange) -> T): List<T> = (MapTiles.MIN_ZOOM..MapTiles.MAX_ZOOM).map { z ->
        val n = 1 shl z
        fun index(v: Double) = floor(v * n).toInt().coerceIn(0, n - 1)
        each(z, index(west)..index(east), index(north)..index(south))
    }

    /** Quantos quadrados a cobrem, em todos os níveis que o mapa usa. */
    val count: Long get() = levels { _, xs, ys -> xs.count().toLong() * ys.count() }.sum()

    fun tiles(): List<Tile> = levels { z, xs, ys -> ys.flatMap { y -> xs.map { Tile(z, it, y) } } }.flatten()
}

/**
 * Os quadrados do mapa: os que foram baixados de propósito, em [saved], ficam até a pessoa apagar; os que só foram
 * vistos, em [seen], saem quando passam de [SEEN_LIMIT]. Vêm do OpenFreeMap, que usa os dados do OpenStreetMap e deixa
 * baixar para usar sem internet; o servidor do próprio OpenStreetMap proíbe isso.
 *
 * Regras de https://openfreemap.org/tos/: por vez, no máximo [MAX_TILES] quadrados, 50 MB e 4 pedidos juntos, com o
 * nome do aplicativo em cada um.
 */
class MapTiles(private val saved: File, private val seen: File, private val fetch: (Tile) -> ByteArray = ::fromServer) {

    private val workers = Executors.newFixedThreadPool(PARALLEL) { Thread(it, "mapa").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }

    /** Depois de uma falha, espera um pouco antes de tentar de novo: sem internet, cada tentativa gasta bateria. */
    @Volatile
    private var offlineUntil = 0L

    private fun File.of(t: Tile) = File(this, "${t.z}/${t.x}/${t.y}.pbf")

    /** Lê do aparelho ou, se não houver, da internet. [done] roda noutra linha de execução; nulo = não há como mostrar. */
    fun load(tile: Tile, done: (ByteArray?) -> Unit) = workers.execute {
        val stored = saved.of(tile).takeIf(File::isFile) ?: seen.of(tile).takeIf(File::isFile)
        val old = stored?.readOrNull()
        val fresh = old != null && (stored.startsWith(saved) || System.currentTimeMillis() - stored.lastModified() < SEEN_AGE)
        val now = if (fresh || System.currentTimeMillis() < offlineUntil) null else try {
            fetch(tile).also { seen.of(tile).store(it) }
        } catch (_: IOException) {
            offlineUntil = System.currentTimeMillis() + RETRY
            null
        }
        done(now ?: old)
    }

    /** Tenta a internet de novo já na próxima vez. */
    fun retry() { offlineUntil = 0 }

    /** Apaga os vistos há mais tempo, até caber no limite. */
    fun trim() = workers.execute {
        val files = seen.walk().filter(File::isFile).sortedByDescending { it.lastModified() }
        var total = 0L
        for (f in files) {
            total += f.length()
            if (total > SEEN_LIMIT) f.delete()
        }
    }

    // --- baixar para usar sem internet

    enum class End { DONE, CANCELLED, TOO_BIG, NO_INTERNET }

    /** Um mapa sendo baixado. */
    class Download(val total: Int) {
        internal val stop = AtomicBoolean()
        internal val count = AtomicInteger()
        @Volatile
        var end: End? = null
            internal set
        val done get() = count.get()
        fun cancel() = stop.set(true)
    }

    @Volatile
    var download: Download? = null
        private set

    /** Baixa [tiles]; [onChange] é avisado a cada quadrado, noutra linha de execução. Não começa outro no meio de um. */
    @Synchronized
    fun save(tiles: List<Tile>, onChange: () -> Unit): Download {
        require(tiles.size <= MAX_TILES)
        download?.takeIf { it.end == null }?.let { return it }
        val job = Download(tiles.size)
        download = job
        val left = ConcurrentLinkedQueue(tiles)
        val bytes = AtomicLong()
        val running = AtomicInteger(DOWNLOADERS)
        val why = java.util.concurrent.atomic.AtomicReference(End.DONE)
        val fetched = ConcurrentLinkedQueue<java.io.File>()
        // Um dos lugares fica livre para o mapa que está na tela.
        repeat(DOWNLOADERS) {
            workers.execute {
                while (!job.stop.get()) {
                    val tile = left.poll() ?: break
                    val file = saved.of(tile)
                    try {
                        if (!file.isFile || System.currentTimeMillis() - file.lastModified() > SAVED_AGE) {
                            val data = fetchPatiently(tile)
                            if (bytes.addAndGet(data.size.toLong()) > MAX_BYTES) {
                                why.set(End.TOO_BIG)
                                job.stop.set(true)
                                break
                            }
                            file.store(data)
                            fetched += file
                        }
                        job.count.incrementAndGet()
                        onChange()
                    } catch (_: IOException) {
                        why.set(End.NO_INTERNET)
                        job.stop.set(true)
                    }
                }
                if (running.decrementAndGet() == 0) {
                    // Tudo o que veio está vazio: o servidor não tem o mapa nesse endereço. Não dizer "Mapa guardado".
                    if (why.get() == End.DONE && !job.stop.get() && fetched.size >= EMPTY_MEANS_FAILURE && bytes.get() == 0L) {
                        fetched.forEach { it.delete() }
                        why.set(End.NO_INTERNET)
                    }
                    job.end = if (job.stop.get() && why.get() == End.DONE) End.CANCELLED else why.get()
                    offlineUntil = 0
                    onChange()
                }
            }
        }
        return job
    }

    private fun fetchPatiently(tile: Tile): ByteArray {
        repeat(2) {
            try { return fetch(tile) } catch (_: IOException) { Thread.sleep(WAIT) }
        }
        return fetch(tile)
    }

    fun savedBytes(): Long = saved.walk().filter(File::isFile).sumOf(File::length)

    fun deleteAll() {
        download?.cancel()
        workers.execute { saved.deleteRecursively(); seen.deleteRecursively() }
    }

    private fun File.readOrNull() = try { readBytes() } catch (_: IOException) { null }

    /** Grava noutro nome e troca: um arquivo pela metade nunca é lido. */
    private fun File.store(data: ByteArray) {
        val folder = parentFile ?: return
        if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) throw IOException("Sem lugar para o mapa")
        val part = File.createTempFile("mapa", ".parte", folder)
        try {
            part.writeBytes(data)
            if (!part.renameTo(this)) throw IOException("O mapa não foi gravado")
        } finally {
            part.delete()
        }
    }

    companion object {
        const val MIN_ZOOM = 6
        const val MAX_ZOOM = 14
        const val MAX_TILES = 3_000
        const val MAX_BYTES = 50L * 1024 * 1024
        private const val PARALLEL = 4
        private const val DOWNLOADERS = 3
        private const val SEEN_LIMIT = 30L * 1024 * 1024
        private const val DAY = 24 * 3_600_000L
        private const val SEEN_AGE = 30 * DAY
        private const val SAVED_AGE = 30 * DAY
        private const val RETRY = 30_000L
        private const val WAIT = 1_500L
        private const val TILE_LIMIT = 5 * 1024 * 1024
        private const val EMPTY_MEANS_FAILURE = 4 // quadrados vazios seguidos que já não são "um pedaço de mar"

        private fun fromServer(tile: Tile): ByteArray {
            val url = URL("https://tiles.openfreemap.org/planet/latest/${tile.z}/${tile.x}/${tile.y}.pbf")
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 20_000
                connection.setRequestProperty("User-Agent", "Bastao (Android; br.com.bastao)")
                return when (val code = connection.responseCode) {
                    200 -> unpack(connection.inputStream.use { it.readUpTo(TILE_LIMIT) })
                    204, 404 -> ByteArray(0) // não há nada desenhado ali
                    else -> throw IOException("O servidor do mapa respondeu $code")
                }
            } finally {
                connection.disconnect()
            }
        }

        private fun java.io.InputStream.readUpTo(limit: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = read(buffer)
                if (n < 0) return out.toByteArray()
                out.write(buffer, 0, n)
                if (out.size() > limit) throw IOException("Pedaço de mapa grande demais")
            }
        }

        /** O Android desfaz o gzip sozinho; se o servidor não avisou que era gzip, desfaz aqui. */
        internal fun unpack(data: ByteArray): ByteArray =
            if (data.size > 2 && data[0] == 0x1f.toByte() && data[1] == 0x8b.toByte()) GZIPInputStream(ByteArrayInputStream(data)).use { it.readUpTo(TILE_LIMIT) } else data
    }
}
