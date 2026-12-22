package br.com.bastao

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ponto e vírgula e BOM: abre direto no Excel em português. */
object CsvExport {
    private val locale = Locale("pt", "BR")

    fun build(batch: String, readings: List<Reading>): String {
        val date = SimpleDateFormat("dd/MM/yyyy", locale)
        val time = SimpleDateFormat("HH:mm:ss", locale)
        val out = StringBuilder("\uFEFFnumero;numero_formatado;data;hora;lote\r\n")
        for (r in readings) {
            val at = Date(r.readAt)
            out.append(r.tag.number).append(';')
                .append(r.tag.formatted).append(';')
                .append(date.format(at)).append(';')
                .append(time.format(at)).append(';')
                .append(quote(batch)).append("\r\n")
        }
        return out.toString()
    }

    private fun quote(text: String): String {
        // Evita que o Excel interprete o nome do lote como fórmula.
        val safe = if (text.firstOrNull() in listOf('=', '+', '-', '@')) "'$text" else text
        return "\"" + safe.replace("\"", "\"\"") + "\""
    }
}
