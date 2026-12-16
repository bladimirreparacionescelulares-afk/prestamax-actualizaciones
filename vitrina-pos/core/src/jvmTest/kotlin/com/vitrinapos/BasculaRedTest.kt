package com.vitrinapos

import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Rongta
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.data.RongtaNet
import com.vitrinapos.data.ScaleItem
import com.vitrinapos.data.ScaleMode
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

    /**
     * actualizar.hex: dos sesiones de MKPLU con el mismo archivo de 3 productos (Salami ya a 180.00). La del puerto 61091 es
     * "Actualizar plu" (no borra lo demás) y la del 50729 "Descargar PLU" (reemplaza todo). Cada línea: "PC>" o "<SC", el
     * puerto y la trama.
     */
    private fun session(port: String): List<ByteArray> = BasculaRedTest::class.java.getResource("/bascula/actualizar.hex")!!.readText().lines()
        .filter { it.startsWith("PC> port$port ") }.map { l -> l.substringAfterLast(' ').chunked(2).map { it.toInt(16).toByte() }.toByteArray() }

    /** Los 3 productos de actualizar.hex. */
    private val threeNow = listOf(
        ScaleItem(1, "Queso de freir", 26_000, 15, lf = 50), ScaleItem(2, "Salami Induveca", 18_000, 15, lf = 51), ScaleItem(3, "Jamón picado", 12_345, 15, lf = 52),
    )

    private fun cmds(frames: List<ByteArray>) = frames.map { f -> "%02x %02x".format(f[0], f[1]) }

    /**
     * En actualizar.hex, MKPLU deja en el segundo precio de cada producto (bytes 116 a 119) el que tenía el archivo antes
     * de cambiarlo (Queso 250.00 con el precio en 260.00). Vitrina manda el precio de ahora en los dos, como en la primera
     * captura y como se probó en la báscula. Esto pone el precio de ahora ahí (y la suma) para comparar todo lo demás byte
     * por byte; también comprueba que es lo único distinto.
     */
    private fun withPriceTwice(f: ByteArray): ByteArray {
        if (f[0] != 0xd2.toByte() || f[1] != Rongta.PLU.toByte()) return f
        val out = f.copyOf()
        for (k in 0 until 2) {
            val at = 7 + k * Rongta.RECORD
            out.copyInto(out, at + 116, at + 81, at + 85)
        }
        Rongta.sealed(out)
        val diff = (0 until f.size - 2).filter { f[it] != out[it] }
        assertTrue(diff.all { i -> (i - 7) % Rongta.RECORD in 116..119 }, "solo cambia el segundo precio: $diff")
        return out
    }

    /** "Actualizar": abrir, las páginas de productos y cerrar, igual que "Actualizar plu" de MKPLU (sin d2 01 ni teclas). */
    @Test
    fun actualizarIgualQueActualizarPluDeMkplu() {
        val cap = session("61091").onEach { assertTrue(Rongta.checksumOk(it)) }.map(::withPriceTwice)
        assertEquals(listOf("0e 01", "d2 02", "d2 02", "0e 02"), cmds(cap))
        assertContentEquals(cap.first(), Rongta.open(intArrayOf(26, 12, 15, 19, 34, 22)))
        val frames = Rongta.updateFrames(threeNow, "22")
        assertEquals(cap.size - 2, frames.size)
        frames.forEachIndexed { i, f -> assertContentEquals(cap[i + 1], f, "trama ${i + 1}") }
        assertContentEquals(cap.last(), Rongta.close())
        assertTrue(frames.none { it[1] == Rongta.BEGIN.toByte() || it[1] == Rongta.HOTKEYS.toByte() })
        // Con teclas: las 3 páginas después de los productos (y nada más).
        val keys = Rongta.hotkeyPages(threeNow)
        val withKeys = Rongta.updateFrames(threeNow, "22", keys)
        assertEquals(listOf("d2 02", "d2 02", "d2 04", "d2 04", "d2 04"), cmds(withKeys))
        val full = session("50729")
        (0 until 3).forEach { i -> assertContentEquals(full[4 + i], withKeys[2 + i], "las teclas como en Descargar PLU") }
    }

    /** "Reemplazar todo": igual que "Descargar PLU" de MKPLU, con el d2 05 en su lugar. */
    @Test
    fun reemplazarIgualQueDescargarPluDeMkplu() {
        val cap = session("50729").onEach { assertTrue(Rongta.checksumOk(it)) }.map(::withPriceTwice)
        assertEquals(listOf("0e 01", "d2 01", "d2 02", "d2 02", "d2 04", "d2 04", "d2 04", "d2 07", "d2 07", "d2 05", "d2 0c", "0e 02"), cmds(cap))
        assertContentEquals(cap.first(), Rongta.open(intArrayOf(26, 12, 15, 19, 34, 33)))
        val frames = Rongta.replaceFrames(threeNow, "22")
        assertEquals(cap.size - 2, frames.size)
        frames.forEachIndexed { i, f -> assertContentEquals(cap[i + 1], f, "trama ${i + 1} (${"%02x".format(cap[i + 1][1])})") }
        assertContentEquals(cap.last(), Rongta.close())
    }

    /** Las teclas que tiene la báscula se leen (d2 1b) igual que MKPLU al traer, y se cambian solo las de los que se mandan. */
    @Test
    fun leeLasTeclasYCambiaSoloLasSuyas() {
        val cap = hex("importar.hex")
        val asks = cap.filter { it.first == "PC>" && it.second.size == Rongta.FRAME_SIZE && it.second[1] == Rongta.READ_HOTKEYS.toByte() }.map { it.second }
        assertEquals(3, asks.size)
        asks.forEachIndexed { i, a -> assertContentEquals(a, Rongta.readHotkeys(i)) }
        val replies = cap.filter { it.first == "<SC" && it.second.size > 2 && it.second[1] == Rongta.READ_HOTKEYS.toByte() }.map { it.second }
        val pages = replies.mapIndexed { i, r -> Rongta.parseHotkeys(r, i)!! }
        assertEquals("000050000051000052", pages[0].copyOfRange(0, 9).joinToString("") { "%02x".format(it) })
        assertNull(Rongta.parseHotkeys(replies[0], 1), "otra página")
        // El 5 nuevo va en su tecla; las que ya tenía la báscula (50, 51 y 52 en las teclas 1 a 3) se quedan.
        val merged = Rongta.hotkeyPages(listOf(ScaleItem(5, "", 0, 0)), pages)
        assertEquals("000050000051000052000000000005", merged[0].copyOfRange(0, 15).joinToString("") { "%02x".format(it) })
        assertTrue(merged[1].all { it == 0.toByte() } && merged[2].all { it == 0.toByte() })
    }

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
        // Todo lo demás, byte por byte: d2 01, las 2 páginas de productos, las teclas, d2 07 x2, d2 0c y cerrar. (Esta
        // primera captura no trae el d2 05 que sí sale en la de actualizar.hex: se manda como en esa, ver abajo.)
        val frames = Rongta.replaceFrames(three, "22").filter { it[1] != Rongta.FIVE.toByte() }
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
        val page = Rongta.replaceFrames(three, "22")[1]
        val back = page.copyOf(7 + 2 * Rongta.RECORD).also { it[1] = 0x1a }
        assertEquals(three.take(2).map { it.name }, Rongta.parsePage(back, 0)!!.map { it.name })
    }

    /** Una báscula de mentira en este equipo: contesta como la de verdad; [drop] tramas no las contesta (para probar reintentos). */
    private class FakeScale(
        var drop: Int = 0, val silent: Boolean = false, val stored: List<ByteArray> = emptyList(),
        /** Las 3 páginas de teclas que tiene (null: no contesta cuando se le piden). */
        val keys: List<ByteArray>? = List(3) { ByteArray(Rongta.BODY) },
    ) : AutoCloseable {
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
                if (keys == null && f[0] == 0xd2.toByte() && f[1] == Rongta.READ_HOTKEYS.toByte()) continue
                val reply = when {
                    f[0] == 0x0e.toByte() && f[1] == 0x01.toByte() -> ByteArray(259).also { byteArrayOf(0x0e, 0x01, 0x00).copyInto(it); "RONGTA_PV2.0".encodeToByteArray().copyInto(it, 3) }
                    f[0] == 0xd2.toByte() && f[1] == 0x1a.toByte() -> {
                        val i = (f[3].toInt() and 0xFF) or ((f[4].toInt() and 0xFF) shl 8)
                        val r = ByteArray(263) { -1 }
                        f.copyInto(r, 0, 0, 7)
                        stored.drop(i * 2).take(2).forEachIndexed { k, rec -> rec.copyInto(r, 7 + k * Rongta.RECORD) }
                        r
                    }
                    f[0] == 0xd2.toByte() && f[1] == Rongta.READ_HOTKEYS.toByte() -> {
                        val page = ((f[3].toInt() and 0xFF) or ((f[4].toInt() and 0xFF) shl 8)) - Rongta.HOTKEY_PAGE
                        ByteArray(263).also { r -> f.copyInto(r, 0, 0, 7); keys!![page].copyInto(r, 7) }
                    }
                    else -> byteArrayOf(0x02)
                }
                socket.send(DatagramPacket(reply, reply.size, p.address, p.port))
            }
        }.apply { isDaemon = true; start() }
        val port get() = socket.localPort
        override fun close() { socket.close() }
    }

    private fun net(port: Int, timeout: Int = 200, now: IntArray = intArrayOf(26, 12, 12, 16, 12, 48)) = RongtaNet("127.0.0.1", port, timeoutMs = timeout, now = { now })

    @Test
    fun mandaTodoParadoYEsperandoCadaRespuesta(): Unit = runBlocking {
        // Reemplazar todo: lo que recibe la báscula es idéntico a "Descargar PLU" (con la fecha de la captura).
        FakeScale().use { scale ->
            val progress = ArrayList<Pair<Int, Int>>()
            val out = net(scale.port, now = intArrayOf(26, 12, 15, 19, 34, 33)).send(threeNow, "22", ScaleMode.REPLACE) { a, b -> progress += a to b }
            assertIs<ScaleOutput.Sent>(out); assertEquals(3, out.count)
            val cap = session("50729").map(::withPriceTwice)
            assertEquals(cap.size, scale.got.size)
            cap.zip(scale.got).forEach { (a, b) -> assertContentEquals(a, b) }
            assertEquals(listOf(0 to 3, 2 to 3, 3 to 3), progress)
        }
        // Actualizar: idéntico a "Actualizar plu": sin d2 01, sin teclas, nada que borre.
        FakeScale().use { scale ->
            val out = net(scale.port, now = intArrayOf(26, 12, 15, 19, 34, 22)).send(threeNow, "22", ScaleMode.UPDATE)
            assertIs<ScaleOutput.Sent>(out)
            val cap = session("61091").map(::withPriceTwice)
            assertEquals(cap.size, scale.got.size)
            cap.zip(scale.got).forEach { (a, b) -> assertContentEquals(a, b) }
            assertTrue(scale.got.none { it[0] == 0xd2.toByte() && it[1] == Rongta.BEGIN.toByte() })
        }
        // Prueba de conexión: abrir y cerrar.
        FakeScale().use { scale -> net(scale.port).test(); assertEquals(2, scale.got.size) }
    }

    /** Actualizar con teclas: lee las 3 páginas de la báscula, manda los productos y las teclas con la nueva agregada. */
    @Test
    fun actualizarConTeclasLeeLasDeLaBascula(): Unit = runBlocking {
        // La báscula ya tiene la tecla 9 (un producto que Vitrina no conoce): se queda.
        val keys = List(3) { ByteArray(Rongta.BODY) }.also { Rongta.bcd(9, 3).copyInto(it[0], 8 * 3) }
        FakeScale(keys = keys).use { scale ->
            net(scale.port).send(listOf(ScaleItem(4, "Longaniza", 22_000, 10)), "22", ScaleMode.UPDATE, hotkeys = listOf(1, 2, 4).map { ScaleItem(it, "", 0, 0) })
            assertEquals(listOf("0e 01", "d2 1b", "d2 1b", "d2 1b", "d2 02", "d2 04", "d2 04", "d2 04", "0e 02"), cmds(scale.got))
            val page = scale.got[5].copyOfRange(7, 7 + 30).joinToString("") { "%02x".format(it) }
            assertEquals("000001000002000000000004000000000000000000000000000009000000", page)
        }
        // Si no contesta al pedirle las teclas, se arman solo con las de Vitrina (y el envío sigue).
        FakeScale(keys = null).use { scale ->
            net(scale.port, timeout = 80).send(listOf(ScaleItem(4, "Longaniza", 22_000, 10)), "22", ScaleMode.UPDATE, hotkeys = listOf(1, 4).map { ScaleItem(it, "", 0, 0) })
            val sent = scale.got.filter { it[0] == 0xd2.toByte() && it[1] == Rongta.HOTKEYS.toByte() }
            assertEquals(3, sent.size)
            assertEquals("000001000000000000000004", sent[0].copyOfRange(7, 7 + 12).joinToString("") { "%02x".format(it) })
            assertTrue(scale.got.none { it[0] == 0xd2.toByte() && it[1] == Rongta.BEGIN.toByte() })
        }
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

    /** Los comandos que le llegaron a la báscula de mentira. */
    private fun FakeScale.cmds(): List<String> = cmds(got.toList())

    /**
     * "Reemplazar todo en la báscula": manda TODOS los productos por peso que se pueden enviar, con número para el que no
     * tenía, y lo anota. Lo anotado de los que ya no van (aquí, uno que se borró) se quita: la báscula ya no lo tiene.
     */
    @Test
    fun reemplazarTodoMandaTodosYQuitaLoQueYaNoEsta(): Unit = runBlocking {
        val r = repo()
        r.weighed("Queso de freir", 26_500, "00001", 15)
        r.weighed("Salami", 17_500, "00002", 10)
        val nuevo = r.weighed("Longaniza", 22_000, "", 10)
        r.weighed("No cabe", 9_000, "123456")
        val tomate = r.weighed("Tomate", 5_000, "00007")
        r.saveProduct(ProductDraft(null, "Arroz", "746", null, null, 0, 2_500, 10.0, 0.0, "und", true, true, null, ""))
        // El tomate estaba en la báscula y ya no se vende: no va.
        r.markScaleSent(ScaleSend.sentItems(ScaleSend.allItems(r.db.productQueries.selectActive().executeAsList(), 5).filter { it.first.product.id == tomate }))
        r.deleteProduct(tomate)
        val ps = r.db.productQueries.selectActive().executeAsList()
        val items = ScaleSend.allItems(ps, 5)
        assertEquals(listOf("Queso de freir", "Salami", "Longaniza"), items.map { it.first.product.name })
        assertEquals("00003", items.last().first.code, "el que no tenía número toma el siguiente libre")
        // Antes de seguir: qué se manda y qué se borra (el tomate, que Vitrina sabe que estaba en la báscula).
        val rows = ScaleSend.rows(ps, r.db.scaleSentQueries.all().executeAsList().associateBy { it.productId })
        assertEquals("Se envían los 3 productos por peso de Vitrina y se borra de la báscula todo lo demás. Se borrará de la báscula: Tomate.",
            ScaleSend.replaceWarning(rows, r.db.scaleSentQueries.all().executeAsList()))
        FakeScale().use { scale ->
            val out = ScaleSend.sendAndMark(r, net(scale.port), items, "22", ScaleMode.REPLACE)
            assertIs<ScaleOutput.Sent>(out); assertEquals(3, out.count)
            assertEquals(listOf("Queso de freir", "Salami", "Longaniza"), scale.sentNames())
            assertEquals(listOf("0e 01", "d2 01", "d2 02", "d2 02", "d2 04", "d2 04", "d2 04", "d2 07", "d2 07", "d2 05", "d2 0c", "0e 02"), scale.cmds())
        }
        val sent = r.db.scaleSentQueries.all().executeAsList()
        assertEquals(3, sent.size, "el tomate ya no está anotado")
        assertTrue(sent.none { it.productId == tomate })
        assertEquals("00003", sent.first { it.productId == nuevo }.code)
        assertEquals("00003", r.productById(nuevo)!!.scaleCode, "el número queda en el producto")
        assertEquals("Se envían los 3 productos por peso de Vitrina y se borra de la báscula todo lo demás.",
            ScaleSend.replaceWarning(ScaleSend.rows(ps, sent.associateBy { it.productId }), sent))
        r.close()
    }

    /**
     * "Actualizar": manda solo los marcados, sin borrar nada. Las teclas van solo si va un número que la báscula todavía no
     * tiene, y entonces llevan todo lo que Vitrina sabe que tiene la báscula más el nuevo.
     */
    @Test
    fun actualizarLlevaTeclasSoloConUnoNuevo(): Unit = runBlocking {
        val r = repo()
        val queso = r.weighed("Queso de freir", 26_500, "00001", 15)
        r.weighed("Salami", 17_500, "00002", 10)
        r.weighed("Jamón", 12_000, "00003", 7)
        FakeScale().use { scale -> ScaleSend.sendAndMark(r, net(scale.port), ScaleSend.allItems(r.db.productQueries.selectActive().executeAsList(), 5), "22", ScaleMode.REPLACE) }
        // Sube el precio del queso: solo él, sin teclas.
        val q = r.productById(queso)!!
        r.saveProduct(ProductDraft(q.id, q.name, q.code, null, null, 0, 27_000, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo(q.scaleCode, 15)))
        var ps = r.db.productQueries.selectActive().executeAsList()
        var rows = ScaleSend.rows(ps, r.db.scaleSentQueries.all().executeAsList().associateBy { it.productId })
        assertEquals(setOf(queso), ScaleSend.changedPicked(rows), "se marca solo lo que cambió")
        FakeScale().use { scale ->
            ScaleSend.sendAndMark(r, net(scale.port), ScaleSend.items(rows, ScaleSend.changedPicked(rows), emptyMap()), "22", ScaleMode.UPDATE)
            assertEquals(listOf("0e 01", "d2 02", "0e 02"), scale.cmds())
            assertEquals(listOf("Queso de freir"), scale.sentNames())
        }
        assertEquals(27_000, r.db.scaleSentQueries.byProduct(queso).executeAsOne().price)
        assertEquals(3, r.db.scaleSentQueries.all().executeAsList().size, "lo demás sigue anotado")
        // Uno nuevo (sin número): va con las teclas de los 4.
        val nuevo = r.weighed("Longaniza", 22_000, "", 10)
        ps = r.db.productQueries.selectActive().executeAsList()
        val sent = r.db.scaleSentQueries.all().executeAsList()
        rows = ScaleSend.rows(ps, sent.associateBy { it.productId })
        val picked = ScaleSend.changedPicked(rows)
        assertEquals(setOf(nuevo), picked)
        val items = ScaleSend.items(rows, picked, ScaleSend.assignCodes(rows, picked, ps, 5))
        assertEquals(listOf(1, 2, 3, 4), ScaleSend.hotkeysFor(items, sent)!!.map { it.code })
        FakeScale().use { scale ->
            ScaleSend.sendAndMark(r, net(scale.port), items, "22", ScaleMode.UPDATE)
            assertEquals(listOf("0e 01", "d2 1b", "d2 1b", "d2 1b", "d2 02", "d2 04", "d2 04", "d2 04", "0e 02"), scale.cmds())
            val keys = scale.got.first { it[1] == Rongta.HOTKEYS.toByte() }.copyOfRange(7, 7 + 12).joinToString("") { "%02x".format(it) }
            assertEquals("000001000002000003000004", keys)
        }
        assertEquals(4, r.db.scaleSentQueries.all().executeAsList().size)
        // Ya todos en la báscula: ninguno marcado y, si se manda uno igual, no van teclas.
        ps = r.db.productQueries.selectActive().executeAsList()
        val sent2 = r.db.scaleSentQueries.all().executeAsList()
        rows = ScaleSend.rows(ps, sent2.associateBy { it.productId })
        assertTrue(ScaleSend.changedPicked(rows).isEmpty())
        assertNull(ScaleSend.hotkeysFor(ScaleSend.items(rows, setOf(queso), emptyMap()), sent2))
        r.close()
    }

    /** "Enviar ahora" al guardar un producto: manda solo ese, con "Actualizar" (no borra nada); si es nuevo, con las teclas. */
    @Test
    fun enviarAhoraMandaSoloEseProducto(): Unit = runBlocking {
        val r = repo()
        r.weighed("Queso de freir", 26_500, "00001", 15)
        r.weighed("Salami", 17_500, "00002", 10)
        FakeScale().use { scale -> ScaleSend.sendAndMark(r, net(scale.port), ScaleSend.allItems(r.db.productQueries.selectActive().executeAsList(), 5), "22", ScaleMode.REPLACE) }
        val nuevo = r.weighed("Chicharrón", 32_000, "", 2)
        val one = ScaleSend.oneItem(r.db.productQueries.selectActive().executeAsList(), nuevo, 5)
        assertEquals(listOf("Chicharrón"), one.map { it.first.product.name })
        assertEquals("00003", one.single().first.code)
        FakeScale().use { scale ->
            ScaleSend.sendAndMark(r, net(scale.port), one, "22", ScaleMode.UPDATE)
            assertEquals(listOf("Chicharrón"), scale.sentNames())
            assertTrue(scale.cmds().none { it == "d2 01" }, "no borra nada")
            assertEquals(3, scale.cmds().count { it == "d2 04" }, "es nuevo: lleva su tecla")
        }
        assertEquals(3, r.db.scaleSentQueries.all().executeAsList().size)
        assertEquals("00003", r.productById(nuevo)!!.scaleCode)
        // Uno que no se pesa: nada que mandar.
        val arroz = r.saveProduct(ProductDraft(null, "Arroz", "746", null, null, 0, 2_500, 10.0, 0.0, "und", true, true, null, ""))
        assertTrue(ScaleSend.oneItem(r.db.productQueries.selectActive().executeAsList(), arroz, 5).isEmpty())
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
        // Con la IP, lo marcado parte de lo que cambió: los 4 primeros ya están en la báscula ("Igual"), los otros 4 son nuevos.
        r.markScaleSent(ScaleSend.sentItems(ScaleSend.items(rows, ids.take(4).toSet(), emptyMap())))
        val now = ScaleSend.rows(r.db.productQueries.selectActive().executeAsList(), r.db.scaleSentQueries.all().executeAsList().associateBy { it.productId })
        val base = ScaleSend.changedPicked(now)
        assertEquals(ids.drop(4).toSet(), base)
        assertEquals(base, ScaleSend.picked(now, emptySet(), base))
        // Tocar uno "Igual" lo marca; tocar uno nuevo lo desmarca.
        assertEquals(base - ids[5] + ids[0], ScaleSend.picked(now, setOf(ids[0], ids[5]), base))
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
