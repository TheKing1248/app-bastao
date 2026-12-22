package br.com.bastao

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.util.UUID

enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED }

/**
 * Conexão Bluetooth serial (SPP) com o bastão. O bastão deve estar em modo
 * Slave/Escravo e perfil SPP. Se a conexão cair, tenta de novo até [disconnect].
 * Os callbacks chegam na thread principal.
 */
@SuppressLint("MissingPermission") // a tela pede BLUETOOTH_CONNECT antes de conectar
class ReaderConnection(
    private val onState: (ConnectionState) -> Unit,
    private val onLine: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var worker: Worker? = null

    fun connect(device: BluetoothDevice) {
        worker?.cancel()
        worker = Worker(device).also { it.start() }
    }

    fun disconnect() {
        worker?.cancel()
        worker = null
        onState(ConnectionState.DISCONNECTED)
    }

    private inner class Worker(private val device: BluetoothDevice) : Thread("bastao-bluetooth") {
        @Volatile private var cancelled = false
        @Volatile private var socket: BluetoothSocket? = null
        private val framer = LineFramer()
        private val flush = Runnable { framer.flushIfComplete()?.let(::deliver) }

        fun cancel() {
            cancelled = true
            main.removeCallbacks(flush)
            interrupt()
            closeSocket()
        }

        override fun run() {
            while (!cancelled) {
                post { onState(ConnectionState.CONNECTING) }
                try {
                    val s = open()
                    post { onState(ConnectionState.CONNECTED) }
                    readFrom(s)
                } catch (_: IOException) {
                    // bastão desligado ou fora de alcance: tenta de novo abaixo
                } catch (_: SecurityException) {
                    // permissão retirada nas configurações do aparelho
                    post { disconnect() }
                    return
                } finally {
                    closeSocket()
                }
                if (cancelled) return
                try {
                    sleep(RETRY_MS)
                } catch (_: InterruptedException) {
                    return
                }
            }
        }

        private fun open(): BluetoothSocket = try {
            connectWith(device.createRfcommSocketToServiceRecord(SPP))
        } catch (e: IOException) {
            // Alguns bastões recusam a conexão com autenticação.
            if (cancelled) throw e
            connectWith(device.createInsecureRfcommSocketToServiceRecord(SPP))
        }

        private fun connectWith(s: BluetoothSocket): BluetoothSocket {
            socket = s
            if (cancelled) {
                s.close()
                throw IOException("cancelado")
            }
            try {
                s.connect()
            } catch (e: IOException) {
                closeSocket()
                throw e
            }
            return s
        }

        private fun readFrom(s: BluetoothSocket) {
            val input = s.inputStream
            val chunk = ByteArray(1024)
            framer.reset()
            while (!cancelled) {
                val n = input.read(chunk)
                if (n < 0) return
                main.removeCallbacks(flush)
                framer.feed(chunk, n).forEach { line -> post { onLine(line) } }
                main.postDelayed(flush, FLUSH_MS)
            }
        }

        private fun deliver(line: String) {
            if (!cancelled) onLine(line)
        }

        private fun post(action: () -> Unit) {
            main.post { if (!cancelled) action() }
        }

        private fun closeSocket() {
            try {
                socket?.close()
            } catch (_: IOException) {
            }
            socket = null
        }
    }

    private companion object {
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        const val RETRY_MS = 3000L
        const val FLUSH_MS = 400L
    }
}
