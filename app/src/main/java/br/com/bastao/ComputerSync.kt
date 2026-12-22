package br.com.bastao

import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Como a conversa com o computador terminou. */
sealed interface SyncResult {
    /** O computador recebeu e o celular também. */
    data object Done : SyncResult

    /** Um dos lados recusou. [reason] é uma frase para mostrar. */
    data class Refused(val reason: String) : SyncResult

    /** Os dados não chegaram inteiros ao celular. */
    data class Corrupted(val reason: String) : SyncResult

    /** Caiu, demorou ou veio algo que não dá para entender. */
    data object Interrupted : SyncResult
}

/**
 * A conversa com o programa do computador por Bluetooth, sem saber de Bluetooth: [ComputerLink] leva os bytes.
 * O computador conduz: pede licença, traz o arquivo do celular e só depois manda o dele. São os mesmos arquivos
 * da troca à mão, com o mesmo SHA-256, em gzip. O outro lado é inventario/celular_bluetooth.py.
 */
class ComputerSync(private val code: String, private val link: Link, private val host: Host) {

    interface Link {
        fun send(message: String)

        /** Há dados para buscar em [nextPacket]. */
        fun sendData()

        /** Chama [timedOut] se nada acontecer até lá. */
        fun waitFor(seconds: Long)
    }

    interface Host {
        fun askPermission()

        /** O arquivo para o computador, já com as sessões marcadas como enviadas. */
        fun fileForComputer(): String

        /** Confere e grava o arquivo que veio. Devolve a frase da recusa, ou nulo se deu certo. */
        fun receive(file: String): String?
        fun onProgress(percent: Int)
        fun onFinished(result: SyncResult)
    }

    private enum class Step { HELLO, PERMISSION, ASK_FILE, SENDING, RECEIPT, ANNOUNCE, RECEIVING, FINISHED }

    private var step = Step.HELLO
    private var outgoing = ByteArray(0)
    private var sent = 0
    private var checksum = ""
    private var expected = 0
    private val incoming = ByteArrayOutputStream()

    fun onMessage(text: String) {
        val message = try {
            JSONObject(text)
        } catch (_: JSONException) {
            return finish(SyncResult.Interrupted)
        }
        val op = message.optString("op")
        when {
            step == Step.FINISHED -> Unit
            op == "recusado" -> finish(SyncResult.Refused(message.optString("motivo")))
            op == "ola" && step == Step.HELLO -> hello(message)
            op == "trazer" && step == Step.ASK_FILE -> sendFile()
            op == "recebido" && step == Step.RECEIPT ->
                if (message.optString("sha256") == checksum) goTo(Step.ANNOUNCE, REPLY) else finish(SyncResult.Interrupted)
            op == "inicio" && step == Step.ANNOUNCE -> announce(message.optInt("bytes"))
            else -> finish(SyncResult.Interrupted)
        }
    }

    private fun hello(message: JSONObject) {
        val version = message.optInt("versao")
        when {
            message.optInt("protocolo") != PROTOCOL || version > Envelope.VERSION ->
                refuse("O programa do computador é mais novo que o aplicativo. Atualize o aplicativo.")
            version < Envelope.VERSION ->
                refuse("O programa do computador é mais antigo que o aplicativo. Atualize o programa.")
            message.optString("codigo") != code -> refuse("O código não é o deste celular.")
            else -> {
                goTo(Step.PERMISSION, PERMISSION)
                host.askPermission()
            }
        }
    }

    /** A pessoa tocou em Permitir. */
    fun allow() {
        if (step != Step.PERMISSION) return
        goTo(Step.ASK_FILE, REPLY)
        link.send(JSONObject().put("op", "permitido").toString())
    }

    private fun sendFile() {
        val file = host.fileForComputer()
        checksum = checksumOf(file)
        outgoing = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(file.toByteArray()) } }.toByteArray()
        if (outgoing.size > MAX_BYTES) return refuse("Há dados demais para o Bluetooth. Mande por arquivo.")
        goTo(Step.SENDING, DATA)
        link.send(JSONObject().put("op", "inicio").put("bytes", outgoing.size).toString())
        link.sendData()
    }

    /** O próximo pedaço, com até [size] bytes: a posição dele no arquivo e o conteúdo. Nulo quando acabou. */
    fun nextPacket(size: Int): ByteArray? {
        if (step != Step.SENDING) return null
        val length = minOf(size - POSITION_BYTES, outgoing.size - sent)
        val packet = ByteBuffer.allocate(POSITION_BYTES + length).putInt(sent).put(outgoing, sent, length).array()
        sent += length
        host.onProgress(50 * sent / outgoing.size)
        if (sent == outgoing.size) goTo(Step.RECEIPT, REPLY) else link.waitFor(DATA)
        return packet
    }

    private fun announce(bytes: Int) {
        if (bytes !in 1..MAX_BYTES) return finish(SyncResult.Interrupted)
        expected = bytes
        goTo(Step.RECEIVING, DATA)
    }

    fun onPacket(packet: ByteArray) {
        if (step == Step.FINISHED) return
        val length = packet.size - POSITION_BYTES
        // Pedaço fora de ordem, repetido ou sobrando: nada foi gravado, e o próximo sincronismo repete tudo.
        if (step != Step.RECEIVING || length <= 0 || incoming.size() + length > expected ||
            ByteBuffer.wrap(packet).int != incoming.size()
        ) return finish(SyncResult.Interrupted)
        incoming.write(packet, POSITION_BYTES, length)
        host.onProgress(50 + 50 * incoming.size() / expected)
        if (incoming.size() == expected) receiveFile() else link.waitFor(DATA)
    }

    private fun receiveFile() {
        val file = try {
            unzip(incoming.toByteArray()).decodeToString()
        } catch (_: IOException) {
            return refuse("Os dados chegaram corrompidos. Nada mudou no celular. Sincronize de novo.", SyncResult::Corrupted)
        }
        host.receive(file)?.let { return refuse(it) }
        link.send(JSONObject().put("op", "recebido").put("sha256", checksumOf(file)).toString())
        finish(SyncResult.Done)
    }

    private fun unzip(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPInputStream(bytes.inputStream()).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) return out.toByteArray()
                if (out.size() + read > MAX_BYTES) throw IOException("grande demais")
                out.write(buffer, 0, read)
            }
        }
    }

    fun timedOut() = finish(SyncResult.Interrupted)

    /** A conexão caiu. */
    fun disconnected() = finish(SyncResult.Interrupted)

    /** A pessoa fechou a janela. */
    fun cancel() = refuse("Cancelado no celular.")

    private fun refuse(reason: String, result: (String) -> SyncResult = SyncResult::Refused) {
        if (step == Step.FINISHED) return
        link.send(JSONObject().put("op", "recusado").put("motivo", reason).toString())
        finish(result(reason))
    }

    private fun goTo(next: Step, seconds: Long) {
        step = next
        link.waitFor(seconds)
    }

    private fun finish(result: SyncResult) {
        if (step == Step.FINISHED) return
        step = Step.FINISHED
        host.onFinished(result)
    }

    private fun checksumOf(file: String) = JSONObject(file).getString("sha256")

    companion object {
        const val PROTOCOL = 1
        const val MAX_BYTES = 20 * 1024 * 1024
        const val POSITION_BYTES = 4

        // Segundos de espera.
        private const val PERMISSION = 120L
        private const val REPLY = 60L
        private const val DATA = 20L
    }
}
