package br.com.bastao

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.Button
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** A atualização na tela inicial: o botão [bar], que só aparece quando há versão nova, a pergunta, o andamento e a passagem para o instalador do Android. */
class UpdateScreen(private val activity: Activity, private val app: BastaoApp, private val bar: Button) {

    private var dialog: AlertDialog? = null
    private var stop = AtomicBoolean()

    /** Uma vez por dia, em silêncio: sem internet, não diz nada. */
    fun start() {
        show()
        if (System.currentTimeMillis() - app.updateCheckedAt !in 0 until DAY) look {}
    }

    /** A pessoa saiu da tela: a janela não pode ficar para trás, nem o instalador abrir sozinho. */
    fun close() {
        stop.set(true)
        dialog?.dismiss()
        dialog = null
    }

    /** O aviso, se há versão mais nova que a instalada. */
    private fun show() {
        val release = app.newRelease
        bar.visibility = if (release == null) View.GONE else View.VISIBLE
        bar.contentDescription = release?.let { activity.getString(R.string.update_available, it.name) }
        bar.setOnClickListener { lookNow() } // a publicada pode já ser outra
    }

    /** O pedido de atualizar, no aviso ou no menu. */
    fun lookNow() {
        toast(R.string.update_looking)
        look { failed ->
            val release = app.newRelease
            when {
                failed -> toast(R.string.update_offline)
                release == null -> toast(R.string.update_none)
                else -> ask(release)
            }
        }
    }

    private fun look(done: (failed: Boolean) -> Unit) {
        val stop = AtomicBoolean().also { stop = it }
        app.background({ app.updates.published() }) { result ->
            result.onSuccess(app::published)
            if (stop.get()) return@background
            show()
            done(result.isFailure)
        }
    }

    private fun ask(release: Release) {
        val text = buildString {
            for (line in release.news) append("• ").append(line).append("\n\n")
            if (release.exchange != Envelope.VERSION) append(activity.getString(R.string.update_both)).append("\n\n")
            append(activity.getString(R.string.update_how, release.size / 1024.0 / 1024.0))
        }
        dialog?.dismiss()
        dialog = AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.version, release.name))
            .setMessage(text)
            .setPositiveButton(R.string.update) { _, _ -> download(release) }
            .setNegativeButton(R.string.later, null)
            .show()
    }

    private fun download(release: Release) {
        // Android 6: o instalador dele não aceita o arquivo guardado pelo aplicativo.
        if (Build.VERSION.SDK_INT < 24) return start(Intent(Intent.ACTION_VIEW, Uri.parse(PAGE)))
        val stop = AtomicBoolean().also { stop = it }
        val window = AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.version, release.name))
            .setMessage(activity.getString(R.string.update_progress, 0))
            .setCancelable(false)
            .setNegativeButton(R.string.cancel) { _, _ -> stop.set(true) }
            .show()
        dialog = window
        var last = 0
        app.background({
            app.updates.download(release, stop) { percent ->
                if (percent != last) {
                    last = percent
                    activity.runOnUiThread { window.setMessage(activity.getString(R.string.update_progress, percent)) }
                }
            }
        }) { result ->
            if (stop.get()) return@background
            window.dismiss()
            result.onSuccess { install(it, release) }.onFailure {
                fail(if (it is CorruptedUpdate) R.string.update_corrupted else R.string.update_interrupted)
            }
        }
    }

    /** Daqui em diante é com o Android, que confere a assinatura e pede a confirmação da pessoa. */
    private fun install(file: File, release: Release) {
        @Suppress("DEPRECATION")
        val info = activity.packageManager.getPackageArchiveInfo(file.path, 0)
        @Suppress("DEPRECATION")
        if (info?.packageName != activity.packageName || info.versionCode != release.code) return fail(R.string.update_corrupted)
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.arquivos", file)
        start(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    }

    private fun start(intent: Intent) = try {
        activity.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        fail(R.string.update_no_installer)
    }

    private fun fail(message: Int) {
        dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.update_failed)
            .setMessage(message)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun toast(message: Int) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()

    private companion object {
        const val DAY = 24 * 3_600_000L
        const val PAGE = "https://github.com/TheKing1248/app-bastao"
    }
}
