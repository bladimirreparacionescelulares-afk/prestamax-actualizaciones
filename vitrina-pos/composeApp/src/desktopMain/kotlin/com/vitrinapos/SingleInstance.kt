package com.vitrinapos

import java.awt.Frame
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.StandardOpenOption
import javax.swing.JOptionPane
import javax.swing.SwingUtilities

/**
 * Una sola copia de la app por computadora (y por carpeta de datos). Si se abre otra vez (doble clic de más), la
 * segunda no arranca: le pide a la que ya está abierta que se ponga delante y se cierra. Así no hay dos ventanas
 * con datos distintos en memoria ni dos servidores de la red local o dos lecturas del puerto de la báscula.
 * Solo lo usa main(): las pruebas, que abren varias apps en el mismo proceso, no pasan por aquí.
 */
internal object SingleInstance {
    private const val SHOW = "VITRINA-MOSTRAR"

    // Se guardan aquí para que el bloqueo y el aviso duren mientras la app está abierta.
    private var channel: FileChannel? = null
    private var lock: FileLock? = null
    private var server: ServerSocket? = null

    /**
     * Toma el bloqueo de la carpeta de datos. Devuelve true si esta es la única copia abierta; si ya había otra,
     * le pide que se muestre (o avisa) y devuelve false. [onShow] se llama cuando otra copia pide mostrarse.
     */
    fun acquire(dir: File, onShow: () -> Unit): Boolean {
        val lockFile = File(dir, ".instancia.lock")
        val portFile = File(dir, ".instancia.puerto")
        val ch = try {
            FileChannel.open(lockFile.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        } catch (e: IOException) {
            return true // si ni siquiera se puede crear el archivo, no se impide abrir la app
        }
        val got = try { ch.tryLock() } catch (e: OverlappingFileLockException) { null } catch (e: IOException) { null }
        if (got == null) {
            runCatching { ch.close() }
            if (!askToShow(portFile)) {
                runCatching { JOptionPane.showMessageDialog(null, "Vitrina POS ya está abierta en esta computadora.", "Vitrina POS", JOptionPane.INFORMATION_MESSAGE) }
            }
            return false
        }
        channel = ch; lock = got
        // Un puerto local (solo de esta computadora) para que una segunda copia pida que esta se ponga delante.
        runCatching {
            val s = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
            server = s
            portFile.writeText(s.localPort.toString())
            Thread({
                while (!s.isClosed) runCatching {
                    s.accept().use { c ->
                        c.soTimeout = 2_000
                        if (c.getInputStream().bufferedReader().readLine() == SHOW) onShow()
                    }
                }
            }, "una-sola-copia").apply { isDaemon = true }.start()
        }
        return true
    }

    /** Le pide a la copia abierta que se ponga delante. false si no contestó. */
    private fun askToShow(portFile: File): Boolean = runCatching {
        val port = portFile.readText().trim().toInt()
        Socket().use { s ->
            s.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1_500)
            s.getOutputStream().apply { write("$SHOW\n".toByteArray()); flush() }
        }
        true
    }.getOrDefault(false)

    /** Trae la ventana al frente (y la restaura si estaba minimizada). */
    fun bringToFront(w: java.awt.Window?) = SwingUtilities.invokeLater {
        val win = w ?: return@invokeLater
        (win as? Frame)?.let { f -> if (f.extendedState and Frame.ICONIFIED != 0) f.extendedState = f.extendedState and Frame.ICONIFIED.inv() }
        win.isVisible = true
        win.toFront()
        win.requestFocus()
        // Windows no deja que una ventana se ponga delante sola: un instante "siempre encima" la trae.
        if (!win.isAlwaysOnTop) { win.isAlwaysOnTop = true; win.isAlwaysOnTop = false }
    }
}
