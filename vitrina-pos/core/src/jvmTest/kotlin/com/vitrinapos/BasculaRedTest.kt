package com.vitrinapos

import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Rongta
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.data.RongtaNet
import com.vitrinapos.data.ScaleItem
import com.vitrinapos.data.ScaleNetException
import com.vitrinapos.data.ScaleOutput
import com.vitrinapos.data.ScaleSend
import com.vitrinapos.data.Txp
import kotlinx.coroutines.runBlocking
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * La báscula Merkato MK-LPS1 (Rongta RLS1000) directo por la red, contra las tramas reales que mandó MKPLU (capturas en
 * los .hex de resources/bascula: "PC>" o "<SC" y la trama en hexadecimal) y una báscula de mentira en este equipo.
 */
class BasculaRedTest {
    private fun hex(name: String): List<Pair<String, ByteArray>> = BasculaRedTest::class.java.getResource("/bascula/$name")!!.readText().lines()
        .filter { it.isNotBlank() }.map { l -> l.substringBefore(' ') to l.substringAfter(' ').trim().chunked(2).map { it.toInt(16).toByte() }.toByteArray() }

    /** Los 3 productos de la prueba, con el código LF que tenían en MKPLU (50, 51, 52). */
    private val three = listOf(
        ScaleItem(1, "Queso de freir", 25_000, 15, lf = 50), ScaleItem(2, "Salami Induveca", 17_500, 15, lf = 51), ScaleItem(3, "Jamón picado", 12_345, 15, lf = 52),
    )

    @Test
    fun armaLasMismasTramasQueMkplu() {
        val cap = hex("descargar-3-plu.hex").filter { it.first == "PC>" }.map { it.second }
        cap.forEach { assertTrue(Rongta.checksumOk(it), "la suma de la captura") }
        // Abrir: igual salvo la fecha y hora (bytes 7 a 12) y la suma; con la fecha de la captura, idéntica.
        val open = Rongta.open(intArrayOf(26, 12, 12, 16, 12, 48))
        assertContentEquals(cap.first(), open)
        val other = Rongta.open(intArrayOf(27, 1, 2, 3, 4, 5))
        assertEquals((0 until 259).filter { it !in 7..12 }.map { cap.first()[it] }, (0 until 259).filter { it !in 7..12 }.map { other[it] })
        assertContentEquals(byteArrayOf(0x27, 0x01, 0x02, 0x03, 0x04, 0x05), other.copyOfRange(7, 13))
        assertTrue(Rongta.checksumOk(other))
        // Todo lo demás, byte por byte: d2 01, las 2 páginas de productos, las teclas, d2 07 x2, d2 0c y cerrar.
        val frames = Rongta.downloadFrames(three, "22")
        assertEquals(cap.size - 2, frames.size)
        frames.forEachIndexed { i, f -> assertContentEquals(cap[i + 1], f, "trama ${i + 1} (${"%02x".format(cap[i + 1][1])})") }
        assertContentEquals(cap.last(), Rongta.close())
        // La prueba de red de la báscula es abrir y cerrar.
        val test = hex("prueba-red.hex").filter { it.first == "PC>" }.map { it.second }
        assertContentEquals(test[1], Rongta.close())
        assertEquals(test[0].toList().filterIndexed { i, _ -> i !in 7..12 && i < 259 }, open.toList().filterIndexed { i, _ -> i !in 7..12 && i < 259 })
        // En Vitrina el código LF es el mismo número de báscula.
        assertEquals(7, ScaleItem(7, "X", 100, 0).lf)
        assertContentEquals(byteArrayOf(0x00, 0x01, 0x23, 0x45), Rongta.bcd(12_345, 4))
        assertEquals(12_345L, Rongta.fromBcd(Rongta.bcd(12_345, 4), 0, 4))
        assertNull(Rongta.fromBcd(byteArrayOf(-1), 0, 1))
    }

    @Test
    fun leeLosProductosDeLaRespuestaDeLaBascula() {
        val cap = hex("importar.hex")
        val replies = cap.filter { it.first == "<SC" && it.second.size > 2 && it.second[1] == 0x1a.toByte() }.map { it.second }
        val rows = ArrayList<Txp.Row>()
        for ((i, r) in replies.withIndex()) rows += Rongta.parsePage(r, i) ?: break
        assertEquals(listOf("Queso de freir", "Salami Induveca", "Jamón picado"), rows.map { it.name })
        assertEquals(listOf(1, 2, 3), rows.map { it.code }); assertEquals(listOf(50, 51, 52), rows.map { it.plu })
        assertEquals(listOf(25_000L, 17_500L, 12_345L), rows.map { it.price })
        assertEquals(listOf(15, 15, 15), rows.map { it.shelfDays })
        assertTrue(rows.all { it.unit == "6" && it.dept == "22" })
        // La tercera página viene vacía (todo ff): ahí se acaba.
        assertNull(Rongta.parsePage(replies[2], 2))
        // Las peticiones de lectura son iguales a las de MKPLU.
        val asks = cap.filter { it.first == "PC>" && it.second.size == Rongta.FRAME_SIZE && it.second[1] == 0x1a.toByte() }.map { it.second }
        asks.forEachIndexed { i, a -> assertContentEquals(a, Rongta.readPage(i)) }
        // Lo que se manda se lee igual.
        val page = Rongta.downloadFrames(three, "22")[1]
        val back = page.copyOf(7 + 2 * Rongta.RECORD).also { it[1] = 0x1a }
        assertEquals(three.take(2).map { it.name }, Rongta.parsePage(back, 0)!!.map { it.name })
    }

    /** Una báscula de mentira en este equipo: contesta como la de verdad; [drop] tramas no las contesta (para probar reintentos). */
    private class FakeScale(var drop: Int = 0, val silent: Boolean = false, val stored: List<ByteArray> = emptyList()) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getLoopbackAddress())
        val got: MutableList<ByteArray> = Collections.synchronizedList(ArrayList())
        private val thread = Thread {
            val buf = ByteArray(2048)
            while (!socket.isClosed) {
                val p = DatagramPacket(buf, buf.size)
                try { socket.receive(p) } catch (_: Exception) { break }
                val f = buf.copyOf(p.length)
                got += f
                if (silent) continue
                if (drop > 0) { drop--; continue }
                val reply = when {
                    f[0] == 0x0e.toByte() && f[1] == 0x01.toByte() -> ByteArray(259).also { byteArrayOf(0x0e, 0x01, 0x00).copyInto(it); "RONGTA_PV2.0".encodeToByteArray().copyInto(it, 3) }
                    f[0] == 0xd2.toByte() && f[1] == 0x1a.toByte() -> {
                        val i = (f[3].toInt() and 0xFF) or ((f[4].toInt() and 0xFF) shl 8)
                        val r = ByteArray(263) { -1 }
                        f.copyInto(r, 0, 0, 7)
                        stored.drop(i * 2).take(2).forEachIndexed { k, rec -> rec.copyInto(r, 7 + k * Rongta.RECORD) }
                        r
                    }
                    else -> byteArrayOf(0x02)
                }
                socket.send(DatagramPacket(reply, reply.size, p.address, p.port))
            }
        }.apply { isDaemon = true; start() }
        val port get() = socket.localPort
        override fun close() { socket.close() }
    }

    private fun net(port: Int, timeout: Int = 200) = RongtaNet("127.0.0.1", port, timeoutMs = timeout, now = { intArrayOf(26, 12, 12, 16, 12, 48) })

    @Test
    fun mandaTodoParadoYEsperandoCadaRespuesta(): Unit = runBlocking {
        FakeScale().use { scale ->
            val progress = ArrayList<Pair<Int, Int>>()
            val out = net(scale.port).send(three, "22") { a, b -> progress += a to b }
            assertIs<ScaleOutput.Sent>(out); assertEquals(3, out.count)
            // Lo que recibió la báscula: abrir, lo de la descarga y cerrar, idéntico a la captura.
            val cap = hex("descargar-3-plu.hex").filter { it.first == "PC>" }.map { it.second }
            assertEquals(cap.size, scale.got.size)
            cap.zip(scale.got).forEach { (a, b) -> assertContentEquals(a, b) }
            assertEquals(listOf(0 to 3, 2 to 3, 3 to 3), progress)
        }
        // Prueba de conexión: abrir y cerrar.
        FakeScale().use { scale -> net(scale.port).test(); assertEquals(2, scale.got.size) }
    }

    @Test
    fun reintentaYDiceCuandoNoResponde(): Unit = runBlocking {
        // Pierde las 2 primeras respuestas: con los reintentos llega igual (la misma trama otra vez).
        FakeScale(drop = 2).use { scale ->
            net(scale.port).send(three.take(1), "22")
            assertContentEquals(scale.got[0], scale.got[1]); assertContentEquals(scale.got[1], scale.got[2])
        }
        // Nadie contesta: 1 + 3 reintentos y el aviso para la persona.
        FakeScale(silent = true).use { scale ->
            val e = assertFailsWith<ScaleNetException> { net(scale.port, timeout = 100).test() }
            assertEquals(RongtaNet.NO_ANSWER, e.message)
            assertEquals(4, scale.got.size)
        }
        assertTrue(RongtaNet.NO_ANSWER.contains("192.168.1.x"))
    }

    @Test
    fun traeLosProductosDirectoDeLaBascula(): Unit = runBlocking {
        val stored = listOf(ScaleItem(1, "Queso de freir", 25_000, 15), ScaleItem(2, "Salami", 17_500, 10), ScaleItem(19, "Queso blanco", 21_000, 12))
            .map { Rongta.record(it, "22") }
        FakeScale(stored = stored).use { scale ->
            val rows = net(scale.port).read()
            assertEquals(listOf(1, 2, 19), rows.map { it.code })
            assertEquals(listOf("Queso de freir", "Salami", "Queso blanco"), rows.map { it.name })
            assertEquals(21_000L, rows[2].price); assertEquals(12, rows[2].shelfDays)
            // Abrir, 2 páginas con productos, 1 vacía y cerrar.
            assertEquals(5, scale.got.size)
        }
    }

    @Test
    fun laIpDeLaBascula() {
        assertNull(ScaleSend.ipProblem("192.168.1.150"))
        assertTrue(ScaleSend.ipProblem("192.168.1") != null)
        assertTrue(ScaleSend.ipProblem("192.168.1.300") != null)
        assertTrue(ScaleSend.ipProblem("bascula") != null)
        assertNull(ScaleSend.ipProblem(""), "vacía: sin báscula en la red (se usa el archivo)")
    }

    @Test
    fun laTeclaEsElNumeroDelProducto() {
        // El 7 va en la tecla 7 aunque no existan del 1 al 6; el 90 cae en la segunda página; el 300 no lleva tecla.
        val items = listOf(ScaleItem(7, "Queso", 31000, 15), ScaleItem(90, "Salami", 17500, 10), ScaleItem(300, "Jamón", 12345, 7))
        val pages = Rongta.hotkeyPages(items)
        assertEquals("000007", pages[0].copyOfRange(18, 21).joinToString("") { "%02x".format(it) })
        assertTrue(pages[0].copyOfRange(0, 18).all { it == 0.toByte() }, "las teclas 1 a 6 quedan vacías")
        assertEquals("000090", pages[1].copyOfRange((89 - 85) * 3, (89 - 85) * 3 + 3).joinToString("") { "%02x".format(it) })
        assertTrue(pages[2].all { it == 0.toByte() })
    }

    /** Los nombres de los productos que le llegaron a la báscula (las tramas de productos, leídas como una página). */
    private fun FakeScale.sentNames(): List<String> = got.toList().filter { it.size > 7 && it[0] == 0xd2.toByte() && it[1] == Rongta.PLU.toByte() }.flatMap { f ->
        val index = (f[3].toInt() and 0xFF) or ((f[4].toInt() and 0xFF) shl 8)
        Rongta.parsePage(f.copyOf().also { it[1] = Rongta.READ_PLU.toByte() }, index).orEmpty().map { it.name }
    }

    private suspend fun repo(): Repository = Repository(ServerLikePlatform(java.nio.file.Files.createTempDirectory("bascula-enviar-ahora").toFile())).also { r ->
        r.saveSettings(r.currentSettings().copy(requireCash = false, scaleOn = true, scalePrefixes = "22", scaleCodeLen = 5, scaleDecimals = 2, scaleIp = "192.168.1.150"))
        r.saveUser(null, "Juan Pérez", "2468", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
    }

    private suspend fun Repository.weighed(name: String, price: Long, code: String, days: Int = 0, unit: String = "lb"): Long =
        saveProduct(ProductDraft(null, name, "", null, null, 0, price, 10.0, 0.0, unit, true, true, null, "", scale = ScaleInfo(code, days)))

    /**
     * "Enviar ahora" al guardar un producto: manda TODOS los productos por peso que se pueden enviar (un envío reemplaza
     * todo lo de la báscula), con número para el que no tenía, y lo anota como enviado.
     */
    @Test
    fun enviarAhoraMandaTodosLosQueSePuedenEnviar(): Unit = runBlocking {
        val r = repo()
        r.weighed("Queso de freir", 26_500, "00001", 15)
        r.weighed("Salami", 17_500, "00002", 10)
        val nuevo = r.weighed("Longaniza", 22_000, "", 10)
        r.weighed("No cabe", 9_000, "123456")
        r.saveProduct(ProductDraft(null, "Arroz", "746", null, null, 0, 2_500, 10.0, 0.0, "und", true, true, null, ""))
        val ps = r.db.productQueries.selectActive().executeAsList()
        val items = ScaleSend.allItems(ps, 5)
        assertEquals(listOf("Queso de freir", "Salami", "Longaniza"), items.map { it.first.product.name })
        assertEquals("00003", items.last().first.code, "el que no tenía número toma el siguiente libre")
        FakeScale().use { scale ->
            val out = ScaleSend.sendAndMark(r, net(scale.port), items, "22")
            assertIs<ScaleOutput.Sent>(out); assertEquals(3, out.count)
            assertEquals(listOf("Queso de freir", "Salami", "Longaniza"), scale.sentNames())
        }
        val sent = r.db.scaleSentQueries.all().executeAsList()
        assertEquals(3, sent.size)
        assertEquals("00003", sent.first { it.productId == nuevo }.code)
        assertEquals("00003", r.productById(nuevo)!!.scaleCode, "el número queda en el producto")
        r.close()
    }

    /** Al guardar: se pregunta solo si es nuevo o cambió lo que imprime la báscula, y solo con la IP puesta. */
    @Test
    fun alGuardarSePreguntaSoloSiCambioYHayIp(): Unit = runBlocking {
        val r = repo()
        val id = r.weighed("Queso de freir", 26_500, "00001", 15)
        val p = r.productById(id)!!
        val s = r.currentSettings()
        assertEquals(ScaleSend.AfterSave.ASK, ScaleSend.afterSave(null, p, s), "nuevo")
        assertEquals(ScaleSend.AfterSave.NONE, ScaleSend.afterSave(p, p, s), "nada cambió")
        assertEquals(ScaleSend.AfterSave.NONE, ScaleSend.afterSave(p, p.copy(stock = 3.0, cost = 100), s), "la existencia y el costo no van a la báscula")
        assertEquals(ScaleSend.AfterSave.ASK, ScaleSend.afterSave(p, p.copy(price = 27_000), s), "precio")
        assertEquals(ScaleSend.AfterSave.ASK, ScaleSend.afterSave(p, p.copy(name = "Queso blanco"), s), "nombre")
        assertEquals(ScaleSend.AfterSave.ASK, ScaleSend.afterSave(p, p.copy(shelfDays = 10), s), "días")
        assertEquals(ScaleSend.AfterSave.ASK, ScaleSend.afterSave(p, p.copy(scaleCode = "00009"), s), "número")
        assertEquals(ScaleSend.AfterSave.NONE, ScaleSend.afterSave(p, p.copy(scaleCode = "1"), s), "el mismo número con otros ceros")
        assertEquals(ScaleSend.AfterSave.ASK, ScaleSend.afterSave(p.copy(unit = "und"), p, s), "ahora se vende por peso")
        assertEquals(ScaleSend.AfterSave.NONE, ScaleSend.afterSave(p, p.copy(unit = "und", price = 1), s), "ya no se pesa")
        // Sin IP: con las etiquetas encendidas, el recordatorio; sin báscula de etiquetas, nada.
        assertEquals(ScaleSend.AfterSave.REMIND, ScaleSend.afterSave(p, p.copy(price = 27_000), s.copy(scaleIp = "")))
        assertEquals(ScaleSend.AfterSave.NONE, ScaleSend.afterSave(p, p.copy(price = 27_000), s.copy(scaleIp = "", scaleOn = false)))
        assertEquals(ScaleSend.AfterSave.ASK, ScaleSend.afterSave(p, p.copy(price = 27_000), s.copy(scaleOn = false)), "con IP aunque la caja no lea etiquetas")
        r.close()
    }

    /** La lista abre con todo marcado; al desmarcar, antes de enviar se dice cuáles se borran de la báscula. */
    @Test
    fun losDesmarcadosSeBorranYSeAvisa(): Unit = runBlocking {
        val r = repo()
        val names = listOf("Queso de freir", "Salami", "Jamon", "Tocineta", "Mortadela", "Longaniza", "Chuleta", "Pollo")
        val ids = names.mapIndexed { i, n -> r.weighed(n, 10_000L + i, (i + 1).toString().padStart(5, '0')) }
        val rows = ScaleSend.rows(r.db.productQueries.selectActive().executeAsList(), emptyMap())
        // Abre (y vuelve a quedar después de enviar) con todo lo que se puede enviar marcado.
        assertEquals(ids.toSet(), ScaleSend.picked(rows, emptySet()))
        assertNull(ScaleSend.dropWarning(rows, ScaleSend.picked(rows, emptySet())))
        val one = ScaleSend.dropWarning(rows, ScaleSend.picked(rows, setOf(ids[1])))
        assertEquals("Vas a enviar 7 de 8. El que no está marcado se borrará de la báscula: Salami.", one)
        val off = ids.drop(1).toSet()
        val w = ScaleSend.dropWarning(rows, ScaleSend.picked(rows, off))!!
        assertTrue(w.startsWith("Vas a enviar 1 de 8. Los 7 que no están marcados se borrarán de la báscula: "), w)
        assertTrue(w.endsWith("Salami, Jamon, Tocineta, Mortadela, Longaniza y 2 más."), w)
        assertFalse(w.contains("Queso de freir"))
        r.close()
    }

    @Test
    fun laTeclaDeCadaFila() {
        assertEquals("tecla 4", ScaleSend.hotkeyText(4))
        assertEquals("tecla 255", ScaleSend.hotkeyText(255))
        assertEquals("sin tecla", ScaleSend.hotkeyText(256))
        assertNull(ScaleSend.hotkeyText(null))
    }
}
