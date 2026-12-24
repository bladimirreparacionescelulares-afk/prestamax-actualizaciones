package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.print.NetworkPrinter
import com.vitrinapos.print.PrinterException
import com.vitrinapos.print.Ticket
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private fun ByteArray.endsWith(tail: ByteArray) = size >= tail.size && copyOfRange(size - tail.size, size).contentEquals(tail)

/**
 * Impresora de red (cable o Wi-Fi): una impresora de mentira escuchando en el puerto de una IP de este equipo recibe
 * los bytes ESC/POS exactos del ticket (con la gaveta), los errores dicen qué revisar y "Buscar en la red" la encuentra.
 */
class ImpresoraRedTest {
    /**
     * Impresora de tickets de mentira: guarda lo que le llega y contesta como una ESC/POS (estado listo a DLE EOT 1;
     * fabricante y modelo a GS I 66 / 67) si [answers].
     */
    private class FakePrinter(private val answers: Boolean = true, private val readSlowly: Boolean = false) : AutoCloseable {
        val server = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        val port get() = server.localPort
        val jobs = mutableListOf<ByteArray>()
        private val t = thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { serve(s) }
            }
        }

        private fun serve(s: Socket) = s.use {
            if (readSlowly) { it.receiveBufferSize = 1024; Thread.sleep(5_000); return@use }
            val input = it.getInputStream(); val out = it.getOutputStream()
            val got = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = runCatching { input.read(buf) }.getOrDefault(-1)
                if (n < 0) break
                got.write(buf, 0, n)
                if (answers) {
                    val all = got.toByteArray()
                    // Contesta a las preguntas que llegaron al final (la búsqueda pregunta y espera).
                    if (all.endsWith(byteArrayOf(0x10, 0x04, 0x01))) out.write(0x12)
                    if (all.endsWith(byteArrayOf(0x1D, 0x49, 66))) out.write("_EPSON\u0000".toByteArray())
                    if (all.endsWith(byteArrayOf(0x1D, 0x49, 67))) out.write("_TM-T20II\u0000".toByteArray())
                    out.flush()
                }
            }
            synchronized(jobs) { jobs += got.toByteArray() }
        }

        override fun close() { server.close(); t.join(2000) }
    }

    @Test
    fun laImpresoraRecibeElTicketExacto() {
        FakePrinter(answers = false).use { p ->
            val s = AppSettings().copy(businessName = "Colmado La Esquina", paperWidthMm = 80, openDrawer = true)
            val bytes = Ticket.connectionTest(s, "Red · 127.0.0.1:${p.port}").escPos(ascii = false, openDrawer = true)
            NetworkPrinter.send("127.0.0.1", p.port, bytes)
            val deadline = System.currentTimeMillis() + 5000
            while (synchronized(p.jobs) { p.jobs.isEmpty() } && System.currentTimeMillis() < deadline) Thread.sleep(20)
            val got = synchronized(p.jobs) { p.jobs.single() }
            assertContentEquals(bytes, got)
            val text = String(got, charset("IBM850"))
            assertTrue(text.startsWith("\u001B@"), "empieza inicializando la impresora")
            assertTrue("PRUEBA DE IMPRESORA" in text && "Colmado La Esquina" in text && "Si lees esto, la impresora quedó lista." in text, text)
            assertTrue(got.endsWith(byteArrayOf(0x1B, 0x70, 0x00, 0x19, 0xFA.toByte())), "abre la gaveta por el mismo camino")
            assertTrue(got.size > 100)
        }
    }

    @Test
    fun unTicketGrandeConLogoLlegaCompleto() {
        FakePrinter(answers = false).use { p ->
            val big = ByteArray(300_000) { (it % 251).toByte() }
            NetworkPrinter.send("127.0.0.1", p.port, big)
            val deadline = System.currentTimeMillis() + 5000
            while (synchronized(p.jobs) { p.jobs.isEmpty() } && System.currentTimeMillis() < deadline) Thread.sleep(20)
            assertContentEquals(big, synchronized(p.jobs) { p.jobs.single() })
        }
    }

    @Test
    fun losErroresDicenQueRevisar() {
        // Nadie escucha en ese puerto: contesta "rechazado" (la IP está, el puerto no).
        val closed = ServerSocket(0).use { it.localPort }
        val refused = assertFailsWith<PrinterException> { NetworkPrinter.send("127.0.0.1", closed, byteArrayOf(1, 2, 3)) }
        assertTrue("no recibe tickets por el puerto $closed" in refused.message!!, refused.message)

        // No contesta nada (apagada o en otra red): el motivo dice qué revisar y en qué red está este equipo.
        val timeout = java.net.SocketTimeoutException("connect timed out")
        val msg = NetworkPrinter.connectError("192.168.1.50", 9100, timeout, localIps = listOf("192.168.1.23"))
        assertEquals("La impresora 192.168.1.50 no responde: revisa que esté encendida, con el cable de red puesto y en la misma red que este equipo (192.168.1.x).", msg)
        // La impresora viene de fábrica en otra red (Xprinter 192.168.123.100).
        val other = NetworkPrinter.connectError("192.168.123.100", 9100, timeout, localIps = listOf("192.168.1.23"))
        assertTrue("Este equipo está en 192.168.1.x y la impresora en 192.168.123.x" in other, other)
        // Sin red.
        val noNet = NetworkPrinter.connectError("192.168.1.50", 9100, java.net.NoRouteToHostException(), localIps = emptyList())
        assertTrue("no está conectado a ninguna red" in noNet, noNet)
        assertTrue("No se encontró la impresora" in NetworkPrinter.connectError("caja-sin-nombre", 9100, java.net.UnknownHostException(), emptyList()))

        // Una IP que no existe: falla rápido (con el tiempo límite) y con un motivo para la persona (según la red, "no
        // responde" o, si un cortafuegos la rechaza, "no recibe tickets por el puerto").
        val start = System.currentTimeMillis()
        val e = assertFailsWith<PrinterException> { NetworkPrinter.send("10.255.255.1", 9100, byteArrayOf(1), connectTimeoutMs = 500) }
        assertTrue(System.currentTimeMillis() - start < 5000)
        assertTrue(e.message!!.startsWith("La impresora 10.255.255.1 "), e.message)
    }

    @Test
    fun siDejaDeRecibirNoSeQuedaColgada() {
        FakePrinter(readSlowly = true).use { p ->
            val start = System.currentTimeMillis()
            val e = assertFailsWith<PrinterException> { NetworkPrinter.send("127.0.0.1", p.port, ByteArray(20_000_000), writeTimeoutMs = 800) }
            assertTrue(System.currentTimeMillis() - start < 4500, "se corta a tiempo")
            assertTrue("dejó de recibir" in e.message!! || "Se cortó la conexión" in e.message!!, e.message)
        }
    }

    @Test
    fun buscarEnLaRedLaEncuentraConSuNombre() {
        FakePrinter().use { p ->
            val found = NetworkPrinter.scan(listOf("127.0.0.1", "127.0.0.2", "127.0.0.3"), p.port, timeoutMs = 300)
            assertEquals(1, found.size, found.toString())
            val f = found.single()
            assertEquals("127.0.0.1", f.host)
            assertTrue(f.escPos)
            assertEquals("EPSON TM-T20II", f.model)
            assertEquals("EPSON TM-T20II (127.0.0.1)", f.name)
        }
        // Algo que escucha el puerto pero no es impresora de tickets: sale sin nombre y no se le pregunta el modelo.
        FakePrinter(answers = false).use { p ->
            val f = NetworkPrinter.scan(listOf("127.0.0.1"), p.port, timeoutMs = 300).single()
            assertEquals("Impresora en 127.0.0.1", f.name)
            Thread.sleep(300)
            assertTrue(synchronized(p.jobs) { p.jobs.none { j -> j.any { it == 0x1D.toByte() } } }, "no le mandó GS I")
        }
        // La búsqueda en las redes de este equipo termina en pocos segundos aunque no haya nada.
        val start = System.currentTimeMillis()
        val scan = NetworkPrinter.scanLocal(port = 1)
        assertTrue(System.currentTimeMillis() - start < 15_000, "tardó ${System.currentTimeMillis() - start} ms")
        assertTrue(scan.networks.all { it.endsWith(".x") })
    }
}
