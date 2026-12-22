package br.com.bastao

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** O teste faz o papel do programa do computador. */
class ComputerSyncTest {

    private val messages = ArrayDeque<JSONObject>()
    private var asked = false
    private var result: SyncResult? = null
    private var received: String? = null
    private var refusal: String? = null
    private val outgoing = Envelope.wrap("teste", JSONObject().put("texto", "São João ".repeat(200) + (1..500).joinToString()))
    private val herd = Envelope.wrap("teste", JSONObject().put("animais", (1..300).joinToString()))

    private val sync = ComputerSync("4821", object : ComputerSync.Link {
        override fun send(message: String) {
            assertTrue(message.toByteArray().size <= 180)
            messages.addLast(JSONObject(message))
        }

        override fun sendData() = Unit
        override fun waitFor(seconds: Long) = Unit
    }, object : ComputerSync.Host {
        override fun askPermission() { asked = true }
        override fun fileForComputer() = outgoing
        override fun receive(file: String): String? = refusal.also { if (it == null) received = file }
        override fun onProgress(percent: Int) = assertTrue(percent in 0..100)
        override fun onFinished(result: SyncResult) { this@ComputerSyncTest.result = result }
    })

    private fun zip(text: String) =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()

    private fun packet(position: Int, content: ByteArray) =
        ByteBuffer.allocate(4 + content.size).putInt(position).put(content).array()

    private fun hello(code: String = "4821", version: Int = Envelope.VERSION) =
        sync.onMessage("""{"op":"ola","protocolo":1,"versao":$version,"codigo":"$code"}""")

    private fun bring(): String {
        hello()
        assertTrue(asked)
        assertTrue(messages.isEmpty())
        sync.allow()
        assertEquals("permitido", messages.removeFirst().getString("op"))
        sync.onMessage("""{"op":"trazer"}""")
        val start = messages.removeFirst()
        assertEquals("inicio", start.getString("op"))
        val bytes = ByteArrayOutputStream()
        while (true) {
            val packet = sync.nextPacket(182) ?: break
            assertTrue(packet.size <= 182)
            assertEquals(bytes.size(), ByteBuffer.wrap(packet).int)
            bytes.write(packet, 4, packet.size - 4)
        }
        assertEquals(start.getInt("bytes"), bytes.size())
        return GZIPInputStream(bytes.toByteArray().inputStream()).readBytes().decodeToString()
    }

    private fun confirm() = sync.onMessage("""{"op":"recebido","sha256":"${JSONObject(outgoing).getString("sha256")}"}""")

    private fun take(bytes: ByteArray) {
        sync.onMessage("""{"op":"inicio","bytes":${bytes.size}}""")
        for (position in bytes.indices step 100) {
            sync.onPacket(packet(position, bytes.copyOfRange(position, minOf(position + 100, bytes.size))))
        }
    }

    @Test
    fun trazELeva() {
        assertEquals(outgoing, bring())
        confirm()
        assertNull(result)
        take(zip(herd))
        assertEquals(herd, received)
        val answer = messages.removeFirst()
        assertEquals("recebido", answer.getString("op"))
        assertEquals(JSONObject(herd).getString("sha256"), answer.getString("sha256"))
        assertEquals(SyncResult.Done, result)
    }

    @Test
    fun codigoErradoEVersaoDiferenteSaoRecusados() {
        hello(code = "0000")
        assertEquals("recusado", messages.removeFirst().getString("op"))
        assertTrue(!asked && result is SyncResult.Refused)
    }

    @Test
    fun versaoDiferenteDizQuemAtualizar() {
        hello(version = Envelope.VERSION + 1)
        assertTrue(messages.removeFirst().getString("motivo").endsWith("Atualize o aplicativo."))
    }

    @Test
    fun nadaSaiAntesDaPermissao() {
        hello()
        sync.onMessage("""{"op":"trazer"}""")
        assertTrue(messages.isEmpty())
        assertEquals(SyncResult.Interrupted, result)
    }

    @Test
    fun confirmacaoDeOutroArquivoNaoVale() {
        bring()
        sync.onMessage("""{"op":"recebido","sha256":"00"}""")
        assertEquals(SyncResult.Interrupted, result)
    }

    @Test
    fun recusaDoComputadorAparece() {
        bring()
        sync.onMessage("""{"op":"recusado","motivo":"Não deu."}""")
        assertEquals(SyncResult.Refused("Não deu."), result)
    }

    @Test
    fun pedacoForaDeOrdemOuSobrandoCancela() {
        for (bad in listOf(packet(5, ByteArray(3)), packet(0, ByteArray(11)), packet(0, ByteArray(0)), ByteArray(2))) {
            val other = ComputerSyncTest()
            other.bring()
            other.confirm()
            other.sync.onMessage("""{"op":"inicio","bytes":10}""")
            other.sync.onPacket(bad)
            assertEquals(SyncResult.Interrupted, other.result)
            assertNull(other.received)
        }
    }

    @Test
    fun dadosEstragadosNaoEntram() {
        bring()
        confirm()
        take(zip(herd).also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
        assertNull(received)
        assertEquals("recusado", messages.removeFirst().getString("op"))
        assertTrue(result is SyncResult.Corrupted)
    }

    @Test
    fun recusaDoCelularVaiParaOComputador() {
        refusal = "Atualize."
        bring()
        confirm()
        take(zip(herd))
        assertEquals("Atualize.", messages.removeFirst().getString("motivo"))
    }

    @Test
    fun quedaNoMeioNaoGravaNada() {
        bring()
        confirm()
        sync.onMessage("""{"op":"inicio","bytes":1000}""")
        sync.onPacket(packet(0, ByteArray(100)))
        sync.disconnected()
        assertEquals(SyncResult.Interrupted, result)
        assertNull(received)
        assertArrayEquals(null, sync.nextPacket(100))
    }
}
