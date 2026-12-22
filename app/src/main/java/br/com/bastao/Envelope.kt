package br.com.bastao

import org.json.JSONException
import org.json.JSONObject
import java.security.MessageDigest

/** Por que um arquivo recebido foi recusado. */
enum class FileProblem { NOT_OURS, OLD_PROGRAM, NEWER_PROGRAM, CORRUPTED }

class RejectedFile(val problem: FileProblem) : Exception(problem.name)

/**
 * O que envolve todo arquivo trocado com o computador: o conteúdo, como texto, e o SHA-256 dele.
 * Se uma letra mudar no caminho, a conta não bate e o arquivo é recusado.
 *
 * O outro lado é inventario/armazenamento/celular.py. Mudou o formato? Aumente [VERSION] nos dois
 * e atualize os dois programas juntos.
 */
object Envelope {
    const val VERSION = 4

    fun wrap(format: String, content: JSONObject): String {
        val text = content.toString()
        return JSONObject()
            .put("formato", format)
            .put("versao", VERSION)
            .put("sha256", checksum(format, VERSION, text))
            .put("conteudo", text)
            .toString(1)
    }

    /** O conteúdo, só depois de conferido. */
    fun open(format: String, file: String): JSONObject {
        val envelope = try {
            JSONObject(file.removePrefix("\uFEFF"))
        } catch (_: JSONException) {
            throw RejectedFile(if (file.trimStart('\uFEFF').startsWith("{")) FileProblem.CORRUPTED else FileProblem.NOT_OURS)
        }
        if (envelope.optString("formato") != format) throw RejectedFile(FileProblem.NOT_OURS)
        val version = envelope.optInt("versao")
        if (version in 1 until VERSION) throw RejectedFile(FileProblem.OLD_PROGRAM)
        if (version != VERSION) throw RejectedFile(FileProblem.NEWER_PROGRAM)
        val text = envelope.optString("conteudo")
        if (checksum(format, version, text) != envelope.optString("sha256")) throw RejectedFile(FileProblem.CORRUPTED)
        return JSONObject(text)
    }

    fun checksum(format: String, version: Int, content: String): String =
        MessageDigest.getInstance("SHA-256").digest("$format\n$version\n$content".toByteArray())
            .joinToString("") { "%02x".format(it) }
}
