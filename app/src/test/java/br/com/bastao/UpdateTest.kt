package br.com.bastao

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

class UpdateTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val apk = ByteArray(200_000) { (it * 7).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val release = Release(21, "0.17", "bastao-0.17.apk", sha, apk.size.toLong(), 7, listOf("Uma novidade"))
    private val folder get() = File(temp.root, "atualizacao")

    private fun server(content: ByteArray) = Updates(folder) { name ->
        assertEquals("bastao-0.17.apk", name)
        content.inputStream()
    }

    @Test
    fun `le a versao publicada`() {
        assertEquals(release, Updates(folder) { assertEquals("versao.json", it); release.toJson().byteInputStream() }.published())
    }

    @Test
    fun `recusa versao publicada que nao serve`() {
        val bad = listOf(
            "", "404: Not Found", "{}",
            release.copy(file = "../bastao-0.17.apk").toJson(), release.copy(file = "https://x/bastao-1.apk").toJson(),
            release.copy(sha256 = "abc").toJson(), release.copy(size = 0).toJson(), release.copy(size = Updates.MAX_APK + 1).toJson()
        )
        for (text in bad) assertThrows(text, IOException::class.java) { Release.parse(text) }
    }

    @Test
    fun `baixa, confere e nao baixa duas vezes`() {
        var last = 0
        val file = server(apk).download(release) { last = it }
        assertTrue(file.readBytes().contentEquals(apk))
        assertEquals(100, last)
        assertEquals(file, Updates(folder) { throw IOException("não devia baixar") }.download(release))
    }

    @Test
    fun `um arquivo diferente nunca fica no celular`() {
        val changed = apk.copyOf().also { it[1000] = (it[1000] + 1).toByte() }
        for (content in listOf(changed, apk.copyOf(apk.size - 1), apk + 0, ByteArray(0))) {
            assertThrows(CorruptedUpdate::class.java) { server(content).download(release) }
            assertEquals(emptyList<String>(), folder.list().orEmpty().toList())
        }
    }

    @Test
    fun `um arquivo guardado que mudou e baixado de novo`() {
        folder.mkdirs()
        File(folder, release.file).writeBytes(ByteArray(apk.size))
        assertTrue(server(apk).download(release).readBytes().contentEquals(apk))
    }

    @Test
    fun `cancelar nao deixa nada`() {
        assertThrows(IOException::class.java) { server(apk).download(release, AtomicBoolean(true)) }
        assertFalse(File(folder, release.file).exists())
    }
}

/** O que está na pasta apk/ do repositório é o que o aplicativo instalado vai ler. */
class PublishedTest {
    private val apk = File("../apk")

    @Test
    fun `o versao json publicado confere com o APK`() {
        val release = Release.parse(File(apk, "versao.json").readText())
        val file = File(apk, release.file)
        assertEquals(listOf(release.file), apk.list()!!.filter { it.endsWith(".apk") })
        assertEquals(release.size, file.length())
        assertEquals(release.sha256, MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) })
        assertTrue(release.news.isNotEmpty())
    }
}
