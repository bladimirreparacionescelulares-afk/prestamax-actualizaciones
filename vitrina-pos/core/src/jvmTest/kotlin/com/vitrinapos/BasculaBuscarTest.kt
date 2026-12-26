package com.vitrinapos

import com.vitrinapos.data.Rongta
import com.vitrinapos.data.ScaleScan
import kotlinx.coroutines.runBlocking
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * "Buscar en la red": básculas de mentira en direcciones de este equipo (127.0.0.x, todas en el mismo puerto) y otros
 * equipos que contestan otra cosa o nada. Solo cuentan las que contestan como báscula, y se les cierra la sesión.
 */
class BasculaBuscarTest {
    /**
     * Un equipo de mentira en [host]:[port]. [scale]: contesta como la báscula (si no, contesta "02", como cualquier otro
     * aparato). [ignore]: las primeras tramas no las contesta (se perdieron en el Wi-Fi).
     */
    private class Device(host: String, port: Int, val scale: Boolean = true, var ignore: Int = 0) : AutoCloseable {
        val socket = DatagramSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(InetAddress.getByName(host), port)) }
        val got: MutableList<ByteArray> = Collections.synchronizedList(ArrayList())
        init {
            Thread {
                val buf = ByteArray(2048)
                while (!socket.isClosed) {
                    val p = DatagramPacket(buf, buf.size)
                    try { socket.receive(p) } catch (_: Exception) { break }
                    val f = buf.copyOf(p.length)
                    got += f
                    if (ignore > 0) { ignore--; continue }
                    val reply = if (scale && f[0] == 0x0e.toByte() && f[1] == 0x01.toByte())
                        ByteArray(263).also { byteArrayOf(0x0e, 0x01, 0x00).copyInto(it); "RONGTA_PV2.0".encodeToByteArray().copyInto(it, 3) }
                    else byteArrayOf(0x02)
                    socket.send(DatagramPacket(reply, reply.size, p.address, p.port))
                }
            }.apply { isDaemon = true; start() }
        }
        val port get() = socket.localPort
        fun cmds() = got.toList().map { "%02x %02x".format(it[0], it.getOrElse(1) { 0 }) }
        override fun close() = socket.close()
    }

    @Test
    fun encuentraSoloLasBasculas(): Unit = runBlocking {
        val first = Device("127.0.0.2", 0)
        val port = first.port
        Device("127.0.0.3", port, ignore = 1).use { second ->
            Device("127.0.0.4", port, scale = false).use { other ->
                first.use {
                    val hosts = (1..254).map { "127.0.0.$it" }
                    val progress = ArrayList<Pair<Int, Int>>()
                    val t0 = System.currentTimeMillis()
                    val found = ScaleScan.scan(hosts, port = port) { d, t -> progress += d to t }
                    val ms = System.currentTimeMillis() - t0
                    assertEquals(listOf("127.0.0.2", "127.0.0.3"), found, "la segunda contestó en la segunda vuelta; la otra no es báscula")
                    assertTrue(ms < 6_500, "tardó $ms ms")
                    assertEquals(254 to 254, progress.last())
                    assertTrue(progress.zipWithNext().all { (a, b) -> b.first >= a.first }, "va subiendo")
                    assertTrue(progress.any { it.first in 100..200 }, "se ve avanzar")
                    // Abrir y cerrar: la sesión no se queda abierta.
                    Thread.sleep(200)
                    assertEquals(listOf("0e 01", "0e 02"), first.cmds())
                    assertEquals(listOf("0e 01", "0e 01", "0e 02"), second.cmds())
                    assertEquals(listOf("0e 01", "0e 01"), other.cmds(), "al que no es báscula no se le cierra nada")
                }
            }
        }
    }

    @Test
    fun nadieContesta(): Unit = runBlocking {
        val found = ScaleScan.scan((10..20).map { "127.0.0.$it" }, port = 9, timeoutMs = 200)
        assertTrue(found.isEmpty())
        assertTrue(ScaleScan.scan(emptyList()).isEmpty())
    }

    @Test
    fun lasRedesDeEsteEquipo() {
        assertTrue(ScaleScan.isPrivate(byteArrayOf(192.toByte(), 168.toByte(), 1, 18)))
        assertTrue(ScaleScan.isPrivate(byteArrayOf(10, 0, 0, 5)))
        assertTrue(ScaleScan.isPrivate(byteArrayOf(172.toByte(), 20, 1, 1)))
        assertFalse(ScaleScan.isPrivate(byteArrayOf(172.toByte(), 32, 1, 1)))
        assertFalse(ScaleScan.isPrivate(byteArrayOf(8, 8, 8, 8)))
        val hosts = ScaleScan.hostsOf(listOf(ScaleScan.Subnet("192.168.1", "192.168.1.18")))
        assertEquals(253, hosts.size, "del .1 al .254 sin este equipo")
        assertEquals("192.168.1.1", hosts.first()); assertEquals("192.168.1.254", hosts.last())
        assertFalse("192.168.1.18" in hosts)
        assertEquals("192.168.1.x", ScaleScan.Subnet("192.168.1", "192.168.1.18").label)
        // Las de este equipo: nunca la de él mismo (127.x), las 169.254 ni las que no son del local.
        ScaleScan.localSubnets().forEach { n ->
            val b = n.own.split('.').map { it.toInt().toByte() }.toByteArray()
            assertTrue(ScaleScan.isPrivate(b), n.own)
            assertTrue(n.own.startsWith(n.prefix + "."))
        }
        assertTrue(ScaleScan.localSubnets().size <= ScaleScan.MAX_NETS)
    }
}
