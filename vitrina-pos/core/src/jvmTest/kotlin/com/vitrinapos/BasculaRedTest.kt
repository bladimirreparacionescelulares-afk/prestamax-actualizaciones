package com.vitrinapos

import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Rongta
import com.vitrinapos.data.Scale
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

    /**
     * Una báscula de mentira en este equipo que guarda como parece guardar la de verdad: por LUGAR. La página i de productos
     * (d2 02) escribe los lugares 2i y 2i+1 (un lugar en ceros queda vacío), la lectura d2 1a devuelve esos 2 lugares (todo
     * ff si está vacío), d2 01 borra la tabla, d2 04 escribe una página de teclas y d2 1b la lee.
     * [drop]: las primeras tramas no las contesta (reintentos). [stored]: lo que tiene al empezar, lugar por lugar (null =
     * hueco). [keys]: sus 3 páginas de teclas (null: no contesta al pedirlas). [noReads]: no contesta ninguna lectura.
     * [dropPages]: páginas de productos que contesta pero no guarda; [dropKeys]: igual con las teclas.
     */
    private class FakeScale(
        var drop: Int = 0, val silent: Boolean = false, stored: List<ByteArray?> = emptyList(),
        keys: List<ByteArray>? = List(3) { ByteArray(Rongta.BODY) },
        val noReads: Boolean = false, val dropPages: Set<Int> = emptySet(), val dropKeys: Boolean = false,
    ) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getLoopbackAddress())
        val got: MutableList<ByteArray> = Collections.synchronizedList(ArrayList())
        /** Lo que tiene guardado: lugar → sus 124 bytes. */
        val slots = java.util.concurrent.ConcurrentHashMap<Int, ByteArray>().also { m -> stored.forEachIndexed { i, r -> if (r != null) m[i] = r.copyOf() } }
        val keyPages: MutableList<ByteArray>? = keys?.map { it.copyOf(Rongta.BODY) }?.let { Collections.synchronizedList(it.toMutableList()) }
        private val thread = Thread {
            val buf = ByteArray(2048)
            while (!socket.isClosed) {
                val p = DatagramPacket(buf, buf.size)
                try { socket.receive(p) } catch (_: Exception) { break }
                val f = buf.copyOf(p.length)
                got += f
                if (silent) continue
                if (drop > 0) { drop--; continue }
                val data = f[0] == 0xd2.toByte()
                val index = (f[3].toInt() and 0xFF) or ((f[4].toInt() and 0xFF) shl 8)
                if (data && (f[1] == Rongta.READ_PLU.toByte() || f[1] == Rongta.READ_HOTKEYS.toByte()) && noReads) continue
                if (data && keyPages == null && f[1] == Rongta.READ_HOTKEYS.toByte()) continue
                val reply = when {
                    f[0] == 0x0e.toByte() && f[1] == 0x01.toByte() -> ByteArray(259).also { byteArrayOf(0x0e, 0x01, 0x00).copyInto(it); "RONGTA_PV2.0".encodeToByteArray().copyInto(it, 3) }
                    data && f[1] == Rongta.BEGIN.toByte() -> { slots.clear(); byteArrayOf(0x02) }
                    data && f[1] == Rongta.PLU.toByte() -> {
                        if (index !in dropPages) for (k in 0 until 2) {
                            val rec = f.copyOfRange(7 + k * Rongta.RECORD, 7 + (k + 1) * Rongta.RECORD)
                            if (rec.all { it == 0.toByte() }) slots.remove(2 * index + k) else slots[2 * index + k] = rec
                        }
                        byteArrayOf(0x02)
                    }
                    data && f[1] == Rongta.HOTKEYS.toByte() -> {
                        if (!dropKeys) keyPages?.set(index - Rongta.HOTKEY_PAGE, f.copyOfRange(7, 7 + Rongta.BODY))
                        byteArrayOf(0x02)
                    }
                    data && f[1] == Rongta.READ_PLU.toByte() -> {
                        val r = ByteArray(263) { -1 }
                        f.copyInto(r, 0, 0, 7)
                        for (k in 0 until 2) slots[2 * index + k]?.copyInto(r, 7 + k * Rongta.RECORD)
                        r
                    }
                    data && f[1] == Rongta.READ_HOTKEYS.toByte() -> ByteArray(263).also { r -> f.copyInto(r, 0, 0, 7); keyPages!![index - Rongta.HOTKEY_PAGE].copyInto(r, 7) }
                    else -> byteArrayOf(0x02)
                }
                socket.send(DatagramPacket(reply, reply.size, p.address, p.port))
            }
        }.apply { isDaemon = true; start() }
        val port get() = socket.localPort
        /** Lo que tiene guardado, leído como lo lee Vitrina (lugar → producto). */
        fun table(): Map<Int, Txp.Row> = slots.toSortedMap().mapValues { (_, r) -> Rongta.parseRecord(r, 0)!! }
        /** La tecla [key] llama a este código LF (null: vacía). */
        fun key(key: Int): Long? = keyPages!![(key - 1) / 85].let { Rongta.fromBcd(it, ((key - 1) % 85) * 3, 3) }?.takeIf { it > 0 }
        override fun close() { socket.close() }
    }

    private fun net(port: Int, timeout: Int = 200, now: IntArray = intArrayOf(26, 12, 12, 16, 12, 48)) = RongtaNet("127.0.0.1", port, timeoutMs = timeout, now = { now })

    /** Los comandos de una lista de tramas hasta el primer cierre (la sesión que manda) y los de después (la que comprueba). */
    private fun sessions(frames: List<ByteArray>): Pair<List<String>, List<String>> {
        val c = cmds(frames)
        val end = c.indexOf("0e 02") + 1
        return c.take(end) to c.drop(end)
    }

    @Test
    fun mandaTodoParadoYEsperandoCadaRespuesta(): Unit = runBlocking {
        // Reemplazar todo: lo que recibe la báscula es idéntico a "Descargar PLU" (con la fecha de la captura); después,
        // en otra sesión, se lee la tabla y las teclas para comprobar.
        FakeScale().use { scale ->
            val progress = ArrayList<Pair<Int, Int>>()
            val out = net(scale.port, now = intArrayOf(26, 12, 15, 19, 34, 33)).send(threeNow, "22", ScaleMode.REPLACE) { a, b -> progress += a to b }
            assertIs<ScaleOutput.Sent>(out); assertEquals(3, out.count); assertTrue(out.failed.isEmpty()); assertFalse(out.unverified)
            val cap = session("50729").map(::withPriceTwice)
            cap.zip(scale.got.take(cap.size)).forEach { (a, b) -> assertContentEquals(a, b) }
            assertEquals(listOf("0e 01", "d2 1a", "d2 1a", "d2 1a", "d2 1a", "d2 1b", "d2 1b", "d2 1b", "0e 02"), cmds(scale.got.drop(cap.size)))
            assertEquals(listOf(0 to 3, 2 to 3, 3 to 3), progress)
            assertEquals(listOf("Queso de freir", "Salami Induveca", "Jamón picado"), scale.table().values.map { it.name })
        }
        // Actualizar en una báscula vacía: lee la tabla (2 páginas vacías), manda las mismas páginas de productos que
        // "Actualizar plu" (los 3 van a los lugares 0 a 2), lee las teclas y manda las que faltan (iguales a las de
        // "Descargar PLU"); nada que borre. Después comprueba en otra sesión.
        FakeScale().use { scale ->
            val out = net(scale.port, now = intArrayOf(26, 12, 15, 19, 34, 22)).send(threeNow, "22", ScaleMode.UPDATE)
            assertIs<ScaleOutput.Sent>(out); assertTrue(out.failed.isEmpty()); assertFalse(out.unverified)
            val (send, check) = sessions(scale.got)
            assertEquals(listOf("0e 01", "d2 1a", "d2 1a", "d2 02", "d2 02", "d2 1b", "d2 1b", "d2 1b", "d2 04", "d2 04", "d2 04", "0e 02"), send)
            assertEquals(listOf("0e 01", "d2 1a", "d2 1a", "d2 1b", "d2 1b", "d2 1b", "0e 02"), check)
            val cap = session("61091").map(::withPriceTwice)
            assertContentEquals(cap[0], scale.got[0])
            assertContentEquals(cap[1], scale.got[3]); assertContentEquals(cap[2], scale.got[4])
            val full = session("50729")
            (0 until 3).forEach { i -> assertContentEquals(full[4 + i], scale.got[8 + i], "las teclas como en Descargar PLU") }
            assertTrue(scale.got.none { it[0] == 0xd2.toByte() && it[1] == Rongta.BEGIN.toByte() })
        }
        // Prueba de conexión: abrir y cerrar.
        FakeScale().use { scale -> net(scale.port).test(); assertEquals(2, scale.got.size) }
    }

    /** La báscula del dueño: Queso de freir, Salami y Jamón de MKPLU (códigos LF 50, 51 y 52) en las teclas 1 a 3. */
    private fun ownerScale(vararg extra: Pair<String, Any>): FakeScale {
        val keys = List(3) { ByteArray(Rongta.BODY) }.also { k -> listOf(50, 51, 52).forEachIndexed { i, lf -> Rongta.bcd(lf.toLong(), 3).copyInto(k[0], i * 3) } }
        val opts = extra.toMap()
        @Suppress("UNCHECKED_CAST")
        return FakeScale(stored = threeNow.map { Rongta.record(it, "22") }, keys = keys,
            dropPages = (opts["dropPages"] as? Set<Int>) ?: emptySet(), dropKeys = opts["dropKeys"] == true)
    }

    private val quesoFreir4 = ScaleItem(4, "Queso de Freir", 15_000, 15)

    /**
     * Lo que le pasó al dueño: con 3 productos en la báscula, mandó solo el 4 con "Actualizar". Antes iba en la página 0 y
     * pisaba los lugares 0 y 1 (Queso y Salami) y no llevaba tecla (Vitrina creía que ya la tenía). Ahora va al primer lugar
     * vacío (el 3: página 1, con Jamón tal como estaba), los demás no se tocan y la tecla 4 llama a su código.
     */
    @Test
    fun actualizarUnoNuevoVaAlPrimerLugarVacio(): Unit = runBlocking {
        ownerScale().use { scale ->
            val before = scale.slots.mapValues { it.value.copyOf() }
            val out = net(scale.port).send(listOf(quesoFreir4), "22", ScaleMode.UPDATE)
            assertIs<ScaleOutput.Sent>(out); assertTrue(out.failed.isEmpty()); assertFalse(out.unverified)
            val pages = scale.got.filter { it[0] == 0xd2.toByte() && it[1] == Rongta.PLU.toByte() }
            assertEquals(1, pages.size)
            assertEquals(1, pages[0][3].toInt(), "la página 1 (lugares 2 y 3), no la 0")
            assertContentEquals(before[2], pages[0].copyOfRange(7, 7 + Rongta.RECORD), "el compañero (Jamón) tal como se leyó")
            assertEquals(mapOf(0 to "Queso de freir", 1 to "Salami Induveca", 2 to "Jamón picado", 3 to "Queso de Freir"), scale.table().mapValues { it.value.name })
            (0..2).forEach { assertContentEquals(before[it], scale.slots[it], "lugar $it sin tocar") }
            assertEquals(listOf(50L, 51L, 52L, 4L), (1..4).map { scale.key(it) }, "las teclas de antes se quedan y la 4 llama al 4")
            assertEquals("Listo: la báscula ya tiene los cambios. Lo demás se quedó igual", ScaleSend.sentNote(out, ScaleMode.UPDATE).text)
            // Otra vez lo mismo: ya está en su lugar y con su tecla, no se manda nada (solo se lee y se comprueba).
            scale.got.clear()
            net(scale.port).send(listOf(quesoFreir4), "22", ScaleMode.UPDATE)
            assertTrue(scale.cmds().none { it == "d2 02" || it == "d2 04" }, scale.cmds().toString())
        }
    }

    /** Uno que ya está en la báscula se cambia en su mismo lugar, con su compañero de página igual, y nada más se toca. */
    @Test
    fun actualizarUnoQueYaEstaLoCambiaEnSuLugar(): Unit = runBlocking {
        ownerScale().use { scale ->
            val before = scale.slots.mapValues { it.value.copyOf() }
            // El Salami (código 2, LF 51) sube a 190.00.
            val salami = threeNow[1].copy(price = 19_000)
            net(scale.port).send(listOf(salami), "22", ScaleMode.UPDATE)
            val pages = scale.got.filter { it[0] == 0xd2.toByte() && it[1] == Rongta.PLU.toByte() }
            assertEquals(listOf(0), pages.map { it[3].toInt() })
            assertContentEquals(before[0], pages[0].copyOfRange(7, 7 + Rongta.RECORD), "el Queso tal como estaba")
            assertEquals(19_000L, scale.table()[1]!!.price)
            assertContentEquals(before[0], scale.slots[0]); assertContentEquals(before[2], scale.slots[2])
            assertEquals(3, scale.slots.size)
            assertTrue(scale.cmds().none { it == "d2 04" }, "su tecla ya llamaba al 51")
        }
        // Con el mismo número pero otro código LF (lo de MKPLU contra lo de Vitrina): se reemplaza ese, no se duplica.
        ownerScale().use { scale ->
            net(scale.port).send(listOf(ScaleItem(1, "Queso de freir", 27_000, 15)), "22", ScaleMode.UPDATE)
            assertEquals(3, scale.slots.size)
            assertEquals(1, scale.table()[0]!!.plu); assertEquals(27_000L, scale.table()[0]!!.price)
            assertEquals(1L, scale.key(1), "la tecla 1 ahora llama al código LF 1")
            assertEquals(51L, scale.key(2))
        }
    }

    /** Si la báscula no guarda la página o la tecla, no se dice "Listo": se dice cuál no quedó y qué hacer. */
    @Test
    fun siLaBasculaNoGuardaNoDiceListo(): Unit = runBlocking {
        ownerScale("dropPages" to setOf(1)).use { scale ->
            val out = net(scale.port).send(listOf(quesoFreir4), "22", ScaleMode.UPDATE)
            assertIs<ScaleOutput.Sent>(out)
            assertEquals(listOf(4), out.failed.map { it.code })
            val note = ScaleSend.sentNote(out, ScaleMode.UPDATE)
            assertEquals(ScaleSend.Tone.FAIL, note.tone)
            assertEquals("La báscula no guardó: Queso de Freir (4). Usa \"Reemplazar todo en la báscula\".", note.text)
            // Al no estar donde se puso, se buscó en toda la tabla.
            val (_, check) = sessions(scale.got)
            assertTrue(check.count { it == "d2 1a" } > 1)
        }
        ownerScale("dropKeys" to true).use { scale ->
            val out = net(scale.port).send(listOf(quesoFreir4, threeNow[2].copy(price = 13_000)), "22", ScaleMode.UPDATE) as ScaleOutput.Sent
            assertEquals(listOf(4), out.failed.map { it.code }, "el producto quedó pero su tecla no")
            assertEquals("La báscula no guardó: Queso de Freir (4). El otro sí quedó. Usa \"Reemplazar todo en la báscula\".", ScaleSend.sentNote(out, ScaleMode.UPDATE).text)
        }
        // Reemplazar todo que no quedó: otra salida.
        val replaced = ScaleOutput.Sent(3, failed = listOf(threeNow[0]))
        assertEquals("La báscula no guardó: Queso de freir (1). Los otros 2 sí quedaron. Prueba otra vez o usa el archivo para MKPLU.", ScaleSend.sentNote(replaced, ScaleMode.REPLACE).text)
    }

    /** Si la báscula no contesta al leer, se manda como antes (desde la página 0, con las teclas de Vitrina) y se avisa. */
    @Test
    fun sinLecturaSeMandaComoAntesYSeAvisa(): Unit = runBlocking {
        FakeScale(noReads = true).use { scale ->
            val out = net(scale.port, timeout = 80).send(listOf(quesoFreir4), "22", ScaleMode.UPDATE, hotkeys = listOf(1, 4).map { ScaleItem(it, "", 0, 0) })
            assertIs<ScaleOutput.Sent>(out); assertTrue(out.unverified); assertTrue(out.failed.isEmpty())
            assertEquals(listOf("0e 01", "d2 1a", "d2 1a", "d2 1a", "d2 1a", "d2 02", "d2 04", "d2 04", "d2 04", "0e 02"), scale.cmds(), "sin la sesión de comprobar")
            assertEquals("000001000000000000000004", scale.got.first { it[1] == Rongta.HOTKEYS.toByte() }.copyOfRange(7, 19).joinToString("") { "%02x".format(it) })
            val note = ScaleSend.sentNote(out, ScaleMode.UPDATE)
            assertEquals(ScaleSend.Tone.WARN, note.tone)
            assertEquals("Se envió, pero no se pudo comprobar: la báscula no dejó leer lo que tiene. Revisa en la báscula; si algo no quedó, usa \"Reemplazar todo en la báscula\".", note.text)
        }
        // Lee la tabla pero no las teclas: las teclas se arman con la tabla (la tecla es el número) y se avisa.
        FakeScale(keys = null).use { scale ->
            val out = net(scale.port, timeout = 80).send(listOf(ScaleItem(4, "Longaniza", 22_000, 10)), "22", ScaleMode.UPDATE) as ScaleOutput.Sent
            assertTrue(out.unverified)
            val sent = scale.got.filter { it[0] == 0xd2.toByte() && it[1] == Rongta.HOTKEYS.toByte() }
            assertEquals(3, sent.size)
            assertEquals("000000000000000000000004", sent[0].copyOfRange(7, 7 + 12).joinToString("") { "%02x".format(it) })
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
            // Abrir, 2 páginas con productos, 2 vacías (como MKPLU) y cerrar.
            assertEquals(6, scale.got.size)
        }
        // Una página vacía en medio es un hueco: se sigue leyendo hasta 2 vacías seguidas.
        val holes = listOf(Rongta.record(ScaleItem(1, "Queso", 25_000, 15), "22"), null, null, null, Rongta.record(ScaleItem(5, "Pollo", 9_000, 3), "22"))
        FakeScale(stored = holes).use { scale -> assertEquals(listOf(1, 5), net(scale.port).read().map { it.code }) }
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
        r.saveSettings(r.currentSettings().copy(requireCash = false).copy(scaleOn = true, scalePrefixes = "22", scaleCodeLen = 5, scaleDecimals = 2, scaleIp = "192.168.1.150"))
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
            assertEquals(listOf("0e 01", "d2 01", "d2 02", "d2 02", "d2 04", "d2 04", "d2 04", "d2 07", "d2 07", "d2 05", "d2 0c", "0e 02"), sessions(scale.got).first)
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
     * "Actualizar": manda solo los marcados, sin borrar nada, en su lugar de la báscula. Las teclas van solo si a alguno le
     * falta la suya en la báscula (se leen de ella, no de lo anotado).
     */
    @Test
    fun actualizarLlevaTeclasSoloConUnoNuevo(): Unit = runBlocking {
        val r = repo()
        val queso = r.weighed("Queso de freir", 26_500, "00001", 15)
        r.weighed("Salami", 17_500, "00002", 10)
        r.weighed("Jamón", 12_000, "00003", 7)
        FakeScale().use { scale ->
            ScaleSend.sendAndMark(r, net(scale.port), ScaleSend.allItems(r.db.productQueries.selectActive().executeAsList(), 5), "22", ScaleMode.REPLACE)
            // Sube el precio del queso: solo su página (con el Salami igual), sin teclas.
            val q = r.productById(queso)!!
            r.saveProduct(ProductDraft(q.id, q.name, q.code, null, null, 0, 27_000, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo(q.scaleCode, 15)))
            var ps = r.db.productQueries.selectActive().executeAsList()
            var rows = ScaleSend.rows(ps, r.db.scaleSentQueries.all().executeAsList().associateBy { it.productId })
            assertEquals(setOf(queso), ScaleSend.changedPicked(rows), "se marca solo lo que cambió")
            scale.got.clear()
            val out = ScaleSend.sendAndMark(r, net(scale.port), ScaleSend.items(rows, ScaleSend.changedPicked(rows), emptyMap()), "22", ScaleMode.UPDATE)
            assertEquals(ScaleSend.Tone.OK, ScaleSend.sentNote(out, ScaleMode.UPDATE).tone)
            val (send, _) = sessions(scale.got)
            assertEquals(listOf("0e 01", "d2 1a", "d2 1a", "d2 1a", "d2 1a", "d2 02", "d2 1b", "d2 1b", "d2 1b", "0e 02"), send)
            assertEquals(listOf("Queso de freir", "Salami"), scale.sentNames(), "la página del queso, con su compañero igual")
            assertEquals(27_000, r.db.scaleSentQueries.byProduct(queso).executeAsOne().price)
            assertEquals(3, r.db.scaleSentQueries.all().executeAsList().size, "lo demás sigue anotado")
            // Uno nuevo (sin número): va al lugar 3 (página 1, con el Jamón igual) y con su tecla.
            val nuevo = r.weighed("Longaniza", 22_000, "", 10)
            ps = r.db.productQueries.selectActive().executeAsList()
            val sent = r.db.scaleSentQueries.all().executeAsList()
            rows = ScaleSend.rows(ps, sent.associateBy { it.productId })
            val picked = ScaleSend.changedPicked(rows)
            assertEquals(setOf(nuevo), picked)
            val items = ScaleSend.items(rows, picked, ScaleSend.assignCodes(rows, picked, ps, 5))
            scale.got.clear()
            ScaleSend.sendAndMark(r, net(scale.port), items, "22", ScaleMode.UPDATE)
            assertEquals(listOf("Jamón", "Longaniza"), scale.sentNames())
            assertEquals(3, scale.cmds().count { it == "d2 04" })
            assertEquals(listOf(1L, 2L, 3L, 4L), (1..4).map { scale.key(it) })
            assertEquals(listOf("Queso de freir", "Salami", "Jamón", "Longaniza"), scale.table().values.map { it.name })
        }
        assertEquals(4, r.db.scaleSentQueries.all().executeAsList().size)
        r.close()
    }

    /**
     * Lo anotado puede estar viejo: el 4 sale "Igual" (Vitrina lo anotó como enviado), pero la báscula no tiene su tecla.
     * Al mandarlo, la tecla se arregla igual, porque se lee de la báscula.
     */
    @Test
    fun laTeclaSeArreglaAunqueVitrinaCreaQueYaSeMando(): Unit = runBlocking {
        val r = repo()
        val id = r.weighed("Queso de Freir", 15_000, "00004", 15)
        val rows0 = ScaleSend.rows(r.db.productQueries.selectActive().executeAsList(), emptyMap())
        r.markScaleSent(ScaleSend.sentItems(ScaleSend.items(rows0, setOf(id), emptyMap())))
        val sent = r.db.scaleSentQueries.all().executeAsList()
        val rows = ScaleSend.rows(r.db.productQueries.selectActive().executeAsList(), sent.associateBy { it.productId })
        assertEquals(ScaleSend.Status.SAME, rows.single().status)
        val items = ScaleSend.items(rows, setOf(id), emptyMap())
        assertNull(ScaleSend.hotkeysFor(items, sent), "lo anotado dice que no hace falta tecla")
        ownerScale().use { scale ->
            val out = ScaleSend.sendAndMark(r, net(scale.port), items, "22", ScaleMode.UPDATE)
            assertEquals(ScaleSend.Tone.OK, ScaleSend.sentNote(out, ScaleMode.UPDATE).tone)
            assertEquals(4L, scale.key(4))
            assertEquals(3, scale.cmds().count { it == "d2 04" })
            assertEquals(4, scale.slots.size, "los 3 de antes siguen")
        }
        // Si la báscula no lo guarda, no se anota.
        r.saveProduct(ProductDraft(id, "Queso de Freir", "", null, null, 0, 16_000, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00004", 15)))
        val rows2 = ScaleSend.rows(r.db.productQueries.selectActive().executeAsList(), r.db.scaleSentQueries.all().executeAsList().associateBy { it.productId })
        ownerScale("dropPages" to setOf(1)).use { scale ->
            val out = ScaleSend.sendAndMark(r, net(scale.port), ScaleSend.items(rows2, setOf(id), emptyMap()), "22", ScaleMode.UPDATE)
            assertEquals(ScaleSend.Tone.FAIL, ScaleSend.sentNote(out, ScaleMode.UPDATE).tone)
        }
        assertEquals(15_000, r.db.scaleSentQueries.byProduct(id).executeAsOne().price, "sigue lo de antes: sale para enviar otra vez")
        r.close()
    }

    /**
     * "Traer de la báscula": un nuevo con el mismo nombre que uno de Vitrina de otro número (sin fijarse en mayúsculas ni
     * acentos) pregunta "¿Es el mismo producto?". "Sí, unir": el de Vitrina toma el número de la báscula y no se duplica.
     * "No, son distintos": se crea aparte.
     */
    @Test
    fun traerPreguntaSiEsElMismoProducto(): Unit = runBlocking {
        val r = repo()
        val queso = r.weighed("Queso de Freir", 15_000, "00004", 15)
        val jamon = r.weighed("Jamon Picado", 12_000, "", 7)
        val rows = listOf(
            Txp.Row(50, 1, "Queso de freir", 26_000, 15, "6", "22"), Txp.Row(51, 2, "Salami Induveca", 18_000, 15, "6", "22"),
            Txp.Row(52, 3, "Jamón picado", 12_345, 15, "6", "22"), Txp.Row(53, 4, "Queso de Freir", 15_000, 15, "6", "22"),
        )
        fun ps() = r.db.productQueries.selectActive().executeAsList()
        // El 4 de la báscula ya es el 4 de Vitrina: el "Queso de freir" 1 no se ofrece para unir con él.
        var plan = ScaleSend.importPlan(rows, ps())
        assertNull(plan[0].twin)
        assertEquals(jamon, plan[2].twin?.id, "Jamón picado = Jamon Picado")
        assertEquals(listOf(3), ScaleSend.unanswered(plan, emptySet()).map { it.row.code })
        assertTrue(ScaleSend.unanswered(plan, setOf(3)).isEmpty())
        // Sin el 4 en la báscula, el Queso de freir 1 sí pregunta por el Queso de Freir 4.
        plan = ScaleSend.importPlan(rows.take(3), ps())
        assertEquals(queso, plan[0].twin?.id)
        assertEquals(ScaleSend.ImportKind.NEW, plan[0].kind)
        // "Sí, unir" en los dos.
        plan = ScaleSend.importPlan(rows.take(3), ps(), mapOf(1 to queso, 3 to jamon))
        assertTrue(plan[0].joined); assertEquals(queso, plan[0].product?.id); assertTrue(plan[0].priceDiff); assertFalse(plan[0].nameDiff)
        assertTrue(ScaleSend.unanswered(plan, emptySet()).isEmpty())
        val items = ScaleSend.importItems(plan, ScaleSend.defaultUseScale(plan), 5)
        assertEquals(listOf(true, false, true), items.map { it.setCode })
        assertEquals(com.vitrinapos.net.NET_LEVEL_SCALE_JOIN, ScaleSend.levelFor(com.vitrinapos.data.Op.ImportScaleItems(items)))
        val res = r.importScaleItems(items)
        assertEquals(1, res.created, "solo el Salami es nuevo")
        assertEquals("00001", r.productById(queso)!!.scaleCode)
        assertEquals(26_000, r.productById(queso)!!.price, "toma el precio de la báscula")
        assertEquals("00003", r.productById(jamon)!!.scaleCode)
        assertEquals(3, ps().count { Scale.isWeight(it.unit) }, "sin duplicados")
        assertEquals("00001", r.db.scaleSentQueries.byProduct(queso).executeAsOne().code)
        r.close()
        // "No, son distintos": se crea aparte (como antes).
        val r2 = repo()
        r2.weighed("Queso de Freir", 15_000, "00004", 15)
        val plan2 = ScaleSend.importPlan(rows.take(1), r2.db.productQueries.selectActive().executeAsList())
        assertEquals(1, r2.importScaleItems(ScaleSend.importItems(plan2, emptySet(), 5)).created)
        assertEquals(2, r2.db.productQueries.selectActive().executeAsList().size)
        r2.close()
    }

    /** "Enviar ahora" al guardar un producto: manda solo ese, con "Actualizar" (no borra nada); si es nuevo, con las teclas. */
    @Test
    fun enviarAhoraMandaSoloEseProducto(): Unit = runBlocking {
        val r = repo()
        r.weighed("Queso de freir", 26_500, "00001", 15)
        r.weighed("Salami", 17_500, "00002", 10)
        FakeScale().use { scale ->
            ScaleSend.sendAndMark(r, net(scale.port), ScaleSend.allItems(r.db.productQueries.selectActive().executeAsList(), 5), "22", ScaleMode.REPLACE)
            val nuevo = r.weighed("Chicharrón", 32_000, "", 2)
            val one = ScaleSend.oneItem(r.db.productQueries.selectActive().executeAsList(), nuevo, 5)
            assertEquals(listOf("Chicharrón"), one.map { it.first.product.name })
            assertEquals("00003", one.single().first.code)
            scale.got.clear()
            val out = ScaleSend.sendAndMark(r, net(scale.port), one, "22", ScaleMode.UPDATE)
            assertEquals("Listo: ya está en la báscula. Lo demás se quedó igual", ScaleSend.sentNote(out, ScaleMode.UPDATE, single = true).text)
            assertEquals(listOf("Chicharrón"), scale.sentNames(), "va al lugar 2 (página 1), que no tiene compañero")
            assertTrue(scale.cmds().none { it == "d2 01" }, "no borra nada")
            assertEquals(3, scale.cmds().count { it == "d2 04" }, "es nuevo: lleva su tecla")
            assertEquals(3, scale.slots.size)
        }
        val nuevo = r.db.productQueries.selectActive().executeAsList().first { it.name == "Chicharrón" }.id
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

    // ---------- Copias de la báscula (antes de "Reemplazar todo") ----------

    /**
     * Una báscula cargada a mano o con MKPLU: con un hueco en la tabla, bytes que Vitrina no escribe (el "nombre 2" y los
     * de reserva) y teclas que no siguen "la tecla es el número" (la 1 llama al 52 y la 9 al 50).
     */
    private fun handLoadedScale(): Pair<List<ByteArray?>, List<ByteArray>> {
        val a = Rongta.record(threeNow[0], "22").also { r -> "Blanco".encodeToByteArray().copyInto(r, 36); r[100] = 0x33; r[121] = 0x7f }
        val b = Rongta.record(threeNow[1], "21").also { r -> r[80] = 0x15 }
        val c = Rongta.record(ScaleItem(7, "Chuleta ahumada de cerdo", 29_900, 0, lf = 7), "22")
        val keys = List(3) { ByteArray(Rongta.BODY) }.also { k ->
            Rongta.bcd(52, 3).copyInto(k[0], 0); Rongta.bcd(50, 3).copyInto(k[0], 8 * 3); Rongta.bcd(7, 3).copyInto(k[1], 3); k[2][255] = 0x11
        }
        return listOf(a, null, b, c) to keys
    }

    @Test
    fun laCopiaDevuelveLaBasculaByteAByte(): Unit = runBlocking {
        val (table, keys) = handLoadedScale()
        FakeScale(stored = table, keys = keys).use { scale ->
            // 1. La copia: los lugares tal cual (con el hueco) y las 3 páginas de teclas, en una sola sesión de lectura.
            val backup = net(scale.port).backup(takenAt = 1_000)
            assertEquals(listOf("0e 01", "d2 1a", "d2 1a", "d2 1a", "d2 1a", "d2 1b", "d2 1b", "d2 1b", "0e 02"), scale.cmds())
            assertEquals(3, backup.count)
            assertNull(backup.slots[1])
            table.forEachIndexed { i, r -> if (r == null) assertNull(backup.slotBytes()[i]) else assertContentEquals(r, backup.slotBytes()[i]) }
            keys.indices.forEach { i -> assertContentEquals(keys[i], backup.keyBytes()!![i]) }
            // 2. Se reemplaza todo con otra cosa.
            net(scale.port).send(listOf(ScaleItem(1, "Otra cosa", 10_000, 0)), "22", ScaleMode.REPLACE)
            assertEquals(listOf("Otra cosa"), scale.table().values.map { it.name })
            // 3. Devolver: d2 01, las páginas con los lugares tal cual (el hueco en ceros), sus teclas y lo demás de "Descargar PLU".
            scale.got.clear()
            val progress = ArrayList<Pair<Int, Int>>()
            val out = net(scale.port).restore(backup) { d, t -> progress += d to t }
            assertIs<ScaleOutput.Sent>(out)
            assertEquals(3, out.count); assertTrue(out.failed.isEmpty()); assertFalse(out.unverified); assertFalse(out.keysFailed)
            val (send, check) = sessions(scale.got)
            assertEquals(listOf("0e 01", "d2 01", "d2 02", "d2 02", "d2 04", "d2 04", "d2 04", "d2 07", "d2 07", "d2 05", "d2 0c", "0e 02"), send)
            assertEquals(listOf("0e 01", "d2 1a", "d2 1a", "d2 1a", "d2 1a", "d2 1b", "d2 1b", "d2 1b", "0e 02"), check)
            assertEquals(3, progress.last().first)
            // La báscula quedó byte por byte como estaba: mismos lugares, mismo hueco y mismas teclas.
            assertEquals(setOf(0, 2, 3), scale.slots.keys)
            table.forEachIndexed { i, r -> if (r != null) assertContentEquals(r, scale.slots[i], "lugar $i") }
            keys.indices.forEach { i -> assertContentEquals(keys[i], scale.keyPages!![i], "teclas $i") }
            // Las tramas de "Reemplazar todo" que no son productos ni teclas, iguales a las de MKPLU.
            val replace = Rongta.replaceFrames(threeNow, "22")
            assertContentEquals(replace.takeLast(4).map { it.toList() }.flatten().toByteArray(), Rongta.restoreFrames(table, keys).takeLast(4).map { it.toList() }.flatten().toByteArray())
        }
    }

    @Test
    fun devolverAvisaSiLaBasculaNoGuardaOCambiaLasTeclas(): Unit = runBlocking {
        val (table, keys) = handLoadedScale()
        val backup = FakeScale(stored = table, keys = keys).use { net(it.port).backup() }
        // No guarda la página 1 (Salami y la chuleta): esos dos no quedaron.
        FakeScale(dropPages = setOf(1)).use { scale ->
            val out = net(scale.port).restore(backup) as ScaleOutput.Sent
            assertEquals(listOf(2, 7), out.failed.map { it.code })
            assertEquals(ScaleSend.Tone.FAIL, ScaleSend.sentNote(out, ScaleMode.REPLACE).tone)
        }
        // Guarda los productos pero no las teclas.
        FakeScale(dropKeys = true).use { scale ->
            val out = net(scale.port).restore(backup) as ScaleOutput.Sent
            assertTrue(out.failed.isEmpty()); assertTrue(out.keysFailed)
            assertEquals(ScaleSend.Tone.WARN, ScaleSend.sentNote(out, ScaleMode.REPLACE).tone)
        }
        // Una copia sin teclas (la báscula no dejó leerlas): se arman con la tabla (la tecla es el número).
        FakeScale(stored = table, keys = null).use { scale ->
            val noKeys = net(scale.port, timeout = 80).backup()
            assertNull(noKeys.keys)
            assertEquals(3, noKeys.count)
        }
        // No contesta: no hay copia (la pantalla pregunta "¿Reemplazar igual?").
        FakeScale(silent = true).use { scale -> assertFailsWith<ScaleNetException> { net(scale.port, timeout = 60).backup() } }
    }

    @Test
    fun seGuardanLasUltimasCincoCopias() {
        val dir = java.nio.file.Files.createTempDirectory("bascula-copias").toFile()
        val store = com.vitrinapos.data.ScaleBackups(dir)
        assertTrue(store.list().isEmpty())
        val (table, keys) = handLoadedScale()
        fun copy(at: Long, name: String) = com.vitrinapos.data.ScaleBackup.of(at, "192.168.1.150", listOf(Rongta.record(ScaleItem(1, name, 100, 0), "22")), keys)
        (1..7).forEach { store.save(copy(it * 1000L, "Producto $it")) }
        assertEquals(listOf(7000L, 6000L, 5000L, 4000L, 3000L), store.list().map { it.takenAt })
        // Una igual a la más nueva no se repite: solo queda con la hora nueva.
        store.save(copy(8000, "Producto 7"))
        assertEquals(listOf(8000L, 6000L, 5000L, 4000L, 3000L), store.list().map { it.takenAt })
        // Se lee igual que se guardó (byte por byte, con el hueco al medio y sin los vacíos del final).
        val full = com.vitrinapos.data.ScaleBackup.of(9000, "192.168.1.150", table + listOf(null, null), keys)
        store.save(full)
        val back = store.list().first()
        assertEquals(4, back.slots.size)
        assertTrue(back.sameAs(full))
        assertEquals(listOf(1, 2, 7), back.rows().map { it.code })
        assertEquals(5, dir.listFiles()!!.count { it.name.endsWith(".json") })
    }

    /**
     * Al devolver una copia, lo anotado como enviado queda como la báscula: los de Vitrina con ese número, con el nombre y el
     * precio de la copia (salen "Precio cambió" si Vitrina tiene otro). Los productos de Vitrina no cambian.
     */
    @Test
    fun devolverAnotaLoQueQuedaEnLaBascula(): Unit = runBlocking {
        val r = repo()
        val queso = r.weighed("Queso de freir", 27_000, "00001", 15)
        val salami = r.weighed("Salami Induveca", 18_000, "00002", 15)
        val tomate = r.weighed("Tomate", 5_000, "00009")
        ScaleSend.sendAndMark(r, MkpluLike, ScaleSend.allItems(r.db.productQueries.selectActive().executeAsList(), 5), "22", ScaleMode.REPLACE)
        val backup = com.vitrinapos.data.ScaleBackup.of(1, "x", handLoadedScale().first, handLoadedScale().second)
        val items = ScaleSend.restoredSent(backup.rows(), r.db.productQueries.selectActive().executeAsList())
        assertEquals(listOf(queso, salami), items.map { it.productId })
        r.markScaleSent(items, replace = true)
        val sent = r.db.scaleSentQueries.all().executeAsList().associateBy { it.productId }
        assertEquals(setOf(queso, salami), sent.keys)
        assertEquals(26_000, sent.getValue(queso).price)
        val rows = ScaleSend.rows(r.db.productQueries.selectActive().executeAsList(), sent)
        assertEquals(ScaleSend.Status.PRICE, rows.first { it.product.id == queso }.status)
        assertEquals(ScaleSend.Status.NEW, rows.first { it.product.id == tomate }.status)
        assertEquals(27_000, r.productById(queso)!!.price)
        // Una copia sin productos de Vitrina: lo anotado se quita (vacío solo al reemplazar todo).
        r.markScaleSent(emptyList(), replace = true)
        assertTrue(r.db.scaleSentQueries.all().executeAsList().isEmpty())
        assertTrue(runCatching { r.markScaleSent(emptyList()) }.isFailure, "vacío sin reemplazar todo no se anota")
        r.close()
    }

    /** Un envío que "llega" sin red (para anotar en las pruebas). */
    private object MkpluLike : com.vitrinapos.data.ScaleLink {
        override val title = "prueba"
        override suspend fun send(items: List<ScaleItem>, prefix: String, mode: ScaleMode, hotkeys: List<ScaleItem>?, progress: (Int, Int) -> Unit) = ScaleOutput.Sent(items.size)
    }
}
