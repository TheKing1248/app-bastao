package br.com.bastao

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream

class MapTest {
    @get:Rule val folder = TemporaryFolder()

    // --- o formato

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun field(n: Int, data: ByteArray) = bytes(n shl 3 or 2, data.size) + data

    /** Uma camada "water" com uma área de 3 cantos e um nome. */
    private val sample: ByteArray = run {
        val geometry = bytes(9, 0, 0, 18, 20, 0, 0, 20, 15) // move 0,0; anda +10,0 e 0,+10; fecha
        val feature = field(2, bytes(0, 0)) + bytes(3 shl 3, 3) + field(4, geometry)
        field(3, field(1, "water".toByteArray()) + field(2, feature) + field(3, "name".toByteArray()) + field(4, field(1, "Açude".toByteArray())) + bytes(5 shl 3, 0x80, 0x20))
    }

    @Test fun `le a area e o nome`() {
        val layer = VectorTile.parse(sample, setOf("water")).layers.getValue("water")
        assertEquals(4096, layer.extent)
        val f = layer.features.single()
        assertEquals(VectorTile.Kind.AREA, f.kind)
        assertEquals("Açude", f["name"])
        assertEquals("", f["class"])
        assertArrayEquals(intArrayOf(0, 0, 10, 0, 10, 10), f.parts.single())
    }

    @Test fun `camada que o mapa nao usa fica de fora`() = assertTrue(VectorTile.parse(sample, setOf("poi")).layers.isEmpty())

    @Test fun `quadrado vazio nao tem nada`() = assertTrue(VectorTile.parse(ByteArray(0), setOf("water")).layers.isEmpty())

    @Test fun `arquivo cortado ou trocado nunca passa de um erro esperado`() {
        for (size in 1 until sample.size) assertThrows(IllegalArgumentException::class.java) { VectorTile.parse(sample.copyOf(size), setOf("water")) }
        for (i in sample.indices) for (v in intArrayOf(0, 0x7f, 0xff)) try {
            VectorTile.parse(sample.clone().also { it[i] = v.toByte() }, setOf("water"))
        } catch (_: IllegalArgumentException) {
        }
    }

    // --- as contas

    /** Uma área com [km] de lado e o meio no lugar dado. */
    private fun area(latitude: Double, longitude: Double, km: Double): MapArea {
        val half = km * 500 / Mercator.metres(latitude)
        val x = Mercator.x(longitude)
        val y = Mercator.y(latitude)
        return MapArea(x - half, y - half, x + half, y + half)
    }

    @Test fun `quadrado certo e volta das contas`() {
        assertEquals(Tile(14, 6013, 8920), area(-15.8005, -47.8612, 0.001).tiles().last())
        assertEquals(-15.8005, Mercator.latitude(Mercator.y(-15.8005)), 1e-9)
        assertEquals(-47.8612, Mercator.longitude(Mercator.x(-47.8612)), 1e-9)
    }

    @Test fun `area escolhida, medida e quadrados`() {
        val a = area(-15.8, -47.9, 10.0)
        assertEquals(10_000.0, a.width, 1.0)
        assertEquals(10_000.0, a.height, 1.0)
        val tiles = a.tiles()
        assertEquals(a.count, tiles.size.toLong())
        assertEquals(tiles.size, tiles.toSet().size)
        assertEquals((6..14).toSet(), tiles.map { it.z }.toSet())
        assertTrue(area(-7.2, -48.0, 100.0).count <= MapTiles.MAX_TILES)
        assertTrue(area(-7.2, -48.0, 200.0).count > MapTiles.MAX_TILES)
        assertTrue(area(0.0, 0.0, 40_000.0).count > MapTiles.MAX_TILES)
    }

    // --- guardar

    private fun MapTiles.read(t: Tile): ByteArray? {
        val wait = CountDownLatch(1)
        var data: ByteArray? = null
        load(t) { data = it; wait.countDown() }
        assertTrue(wait.await(5, TimeUnit.SECONDS))
        return data
    }

    private fun MapTiles.finish(tiles: List<Tile>): MapTiles.Download {
        val job = save(tiles) {}
        for (i in 0 until 1000) if (job.end == null) Thread.sleep(10)
        return job
    }

    private val some = (0 until 40).map { Tile(14, it, 7) }

    @Test fun `o que foi baixado abre sem internet`() {
        val saved = folder.newFolder()
        val job = MapTiles(saved, folder.newFolder()) { byteArrayOf(it.x.toByte()) }.finish(some)
        assertEquals(MapTiles.End.DONE, job.end)
        assertEquals(40, job.done)
        val offline = MapTiles(saved, folder.newFolder()) { throw IOException() }
        assertArrayEquals(byteArrayOf(39), offline.read(Tile(14, 39, 7)))
        assertNull(offline.read(Tile(14, 40, 7)))
        assertEquals(40L, offline.savedBytes())
    }

    @Test fun `o que foi visto abre de novo sem internet`() {
        val seen = folder.newFolder()
        MapTiles(folder.newFolder(), seen) { byteArrayOf(5) }.read(some[0])
        assertArrayEquals(byteArrayOf(5), MapTiles(folder.newFolder(), seen) { throw IOException() }.read(some[0]))
    }

    @Test fun `baixar de novo continua de onde parou`() {
        val saved = folder.newFolder()
        val asked = AtomicInteger()
        val broken = MapTiles(saved, folder.newFolder()) { if (it.x >= 20) throw IOException() else byteArrayOf(1) }.finish(some)
        assertEquals(MapTiles.End.NO_INTERNET, broken.end)
        val kept = saved.walk().count(File::isFile)
        assertTrue(kept in 1..20)
        val job = MapTiles(saved, folder.newFolder()) { asked.incrementAndGet(); byteArrayOf(1) }.finish(some)
        assertEquals(MapTiles.End.DONE, job.end)
        assertEquals(40 - kept, asked.get())
    }

    @Test fun `para em 50 MB e nunca faz mais de 4 pedidos juntos`() {
        val now = AtomicInteger()
        val most = AtomicInteger()
        val job = MapTiles(folder.newFolder(), folder.newFolder()) {
            most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
            Thread.sleep(2)
            now.decrementAndGet()
            ByteArray(2 * 1024 * 1024)
        }.finish(some)
        assertEquals(MapTiles.End.TOO_BIG, job.end)
        assertTrue(job.done <= 25)
        assertTrue(most.get() <= 4)
    }

    @Test fun `cancelar para e guarda o que ja veio`() {
        val tiles = MapTiles(folder.newFolder(), folder.newFolder()) { Thread.sleep(20); byteArrayOf(1) }
        val job = tiles.save(some) {}
        Thread.sleep(60)
        job.cancel()
        for (i in 0 until 500) if (job.end == null) Thread.sleep(10)
        assertEquals(MapTiles.End.CANCELLED, job.end)
        assertTrue(job.done < 40)
    }

    @Test fun `gzip sem aviso do servidor`() {
        val packed = ByteArrayOutputStream().also { GZIPOutputStream(it).use { z -> z.write(sample) } }.toByteArray()
        assertArrayEquals(sample, MapTiles.unpack(packed))
        assertArrayEquals(sample, MapTiles.unpack(sample))
    }

    // --- satélites

    @Test fun `sinal pelos quatro mais fortes em uso`() {
        val sky = Sky(List(5) { Satellite("GPS", 38f, true) } + List(3) { Satellite("Galileo", 45f, false) } + Satellite("GLONASS", 10f, true))
        assertEquals(6, sky.used)
        assertEquals(9, sky.seen)
        assertEquals(Sky.Signal.STRONG, sky.signal)
        assertEquals(listOf(Triple("GPS", 5, 5), Triple("GLONASS", 1, 1), Triple("Galileo", 0, 3)), sky.systems)
        assertEquals(Sky.Signal.NONE, Sky(emptyList()).signal)
        assertEquals(Sky.Signal.WEAK, Sky(listOf(Satellite("GPS", 20f, false))).signal)
        assertEquals(Sky.Signal.FAIR, Sky(listOf(Satellite("GPS", 30f, true))).signal)
    }
}
