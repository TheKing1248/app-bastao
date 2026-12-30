package br.com.bastao

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** Uma versão publicada do aplicativo. [exchange] é o [Envelope.VERSION] dela. */
data class Release(
    val code: Int, val name: String, val file: String, val sha256: String, val size: Long, val exchange: Int, val news: List<String>
) {
    fun toJson(): String = JSONObject()
        .put("codigo", code).put("versao", name).put("arquivo", file).put("sha256", sha256)
        .put("tamanho", size).put("formato", exchange).put("novidades", JSONArray(news)).toString()

    companion object {
        /** Lê o apk/versao.json do repositório, que quem escreve é ferramentas/publicar.py. Lança [IOException] se não serve. */
        fun parse(text: String): Release = try {
            val json = JSONObject(text)
            val news = json.optJSONArray("novidades")
            Release(
                json.getInt("codigo"), json.getString("versao"), json.getString("arquivo"), json.getString("sha256"),
                json.getLong("tamanho"), json.getInt("formato"), List(news?.length() ?: 0) { news!!.getString(it) }
            ).also {
                // O nome vira endereço e arquivo no celular: nada de barras nem de outro servidor.
                if (!Regex("bastao-[0-9.]+\\.apk").matches(it.file)) throw IOException("arquivo: ${it.file}")
                if (!Regex("[0-9a-f]{64}").matches(it.sha256)) throw IOException("sha256: ${it.sha256}")
                if (it.size !in 1..Updates.MAX_APK) throw IOException("tamanho: ${it.size}")
            }
        } catch (e: JSONException) {
            throw IOException("versao.json", e)
        }
    }
}

/** O arquivo baixado não é o que foi publicado. */
class CorruptedUpdate : IOException("O SHA-256 não confere")

/**
 * Procura e baixa versões novas na pasta apk/ da main do repositório, para [folder]. O SHA-256 mostra que o arquivo
 * chegou inteiro; quem garante de onde ele veio é a assinatura, conferida pelo Android ao instalar.
 *
 * Tudo aqui espera a internet: chame fora da linha de execução da tela.
 */
class Updates(private val folder: File, private val open: (String) -> InputStream = ::fromGitHub) {

    /** A versão publicada, mais nova ou não que a instalada. */
    fun published(): Release = Release.parse(String(open(INFO).use { it.upTo(MAX_INFO) }))

    /** O APK de [release], já conferido. Se já tinha sido baixado, não baixa de novo. */
    fun download(release: Release, stop: AtomicBoolean = AtomicBoolean(), onProgress: (Int) -> Unit = {}): File {
        val file = File(folder, release.file)
        if (file.isFile && file.length() == release.size && file.inputStream().use(::checksum) == release.sha256) return file
        clear()
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Sem lugar para a versão nova")
        val part = File(folder, release.file + ".parte")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            open(release.file).use { input ->
                FileOutputStream(part).use { out ->
                    input.chunks { buffer, n ->
                        if (stop.get()) throw IOException("cancelado")
                        total += n
                        if (total > release.size) throw CorruptedUpdate()
                        out.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        onProgress((total * 100 / release.size).toInt())
                    }
                }
            }
            if (total != release.size || digest.digest().hex() != release.sha256) throw CorruptedUpdate()
            if (!part.renameTo(file)) throw IOException("A versão nova não foi gravada")
            return file
        } finally {
            part.delete()
        }
    }

    /** Apaga o que foi baixado: depois de instalado, só ocupa lugar. */
    fun clear() {
        folder.deleteRecursively()
    }

    companion object {
        const val MAX_APK = 100L * 1024 * 1024
        private const val MAX_INFO = 64 * 1024
        private const val INFO = "versao.json"
        private const val ADDRESS = "https://raw.githubusercontent.com/TheKing1248/app-bastao/main/apk/"

        private fun fromGitHub(name: String): InputStream {
            val connection = URL(ADDRESS + name).openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", "Bastao (Android; br.com.bastao)")
            try {
                val code = connection.responseCode
                if (code != 200) throw IOException("O GitHub respondeu $code")
                return connection.inputStream
            } catch (e: IOException) {
                connection.disconnect()
                throw e
            }
        }

        private inline fun InputStream.chunks(each: (ByteArray, Int) -> Unit) {
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val n = read(buffer)
                if (n < 0) return
                each(buffer, n)
            }
        }

        private fun InputStream.upTo(limit: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            chunks { buffer, n ->
                out.write(buffer, 0, n)
                if (out.size() > limit) throw IOException("grande demais")
            }
            return out.toByteArray()
        }

        private fun checksum(input: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            input.chunks { buffer, n -> digest.update(buffer, 0, n) }
            return digest.digest().hex()
        }

        private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    }
}
