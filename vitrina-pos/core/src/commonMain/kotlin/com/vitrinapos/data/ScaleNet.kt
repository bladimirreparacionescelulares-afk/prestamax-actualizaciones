package com.vitrinapos.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

// ================= Báscula Merkato MK-LPS1 / Rongta RLS1000 directo por la red (sin MKPLU) =================
//
// Lo mismo que hace MKPLU, sacado de capturas de la báscula de verdad: UDP al puerto 5001, una trama y se espera su
// respuesta. Hay dos maneras de mandar (las dos capturadas de MKPLU):
// - ACTUALIZAR: la página de productos (d2 02) es un LUGAR de la tabla de la báscula (la página i son los lugares 2i y
//   2i+1, igual que al leer con d2 1a), así que mandar un producto solo en la página 0 pisaría los dos primeros. Por eso
//   primero se lee la tabla, se pone cada producto en su lugar (el que ya tiene o el primero vacío) y se mandan solo las
//   páginas que cambian, cada una con sus DOS productos (el compañero tal como estaba). Las teclas también se leen de la
//   báscula. Después se vuelve a leer para comprobar que se guardó (ver [RongtaNet.send]).
// - REEMPLAZAR ("Descargar PLU"): abrir, d2 01 (borra la tabla), los productos, las teclas, d2 07 x2, d2 05, d2 0c y cerrar.
//   La báscula queda solo con lo que se mandó.

/** Las tramas de la báscula (sin red): abrir y cerrar la sesión, los productos, las teclas rápidas y la lectura. */
object Rongta {
    const val PORT = 5001
    const val SESSION_SIZE = 261
    const val FRAME_SIZE = 265
    const val BODY = 256
    const val RECORD = 124
    const val ACK: Byte = 0x02
    private const val VERSION = "RONGTA_PV2.0"

    // Comandos de las tramas de datos (después de 0xd2).
    const val BEGIN = 0x01
    const val PLU = 0x02
    const val HOTKEYS = 0x04
    const val FIVE = 0x05
    const val SEVEN = 0x07
    const val FINISH = 0x0c
    const val READ_PLU = 0x1a
    const val READ_HOTKEYS = 0x1b
    /** La primera de las 3 páginas de teclas rápidas (03 f8, 03 f9, 03 fa). */
    const val HOTKEY_PAGE = 0x03f8

    /** Suma de 16 bits de los bytes, guardada al revés (la parte baja primero) en los 2 últimos. */
    fun sealed(b: ByteArray): ByteArray {
        val sum = (0 until b.size - 2).sumOf { b[it].toInt() and 0xFF } and 0xFFFF
        b[b.size - 2] = (sum and 0xFF).toByte(); b[b.size - 1] = (sum ushr 8).toByte()
        return b
    }

    fun checksumOk(b: ByteArray): Boolean =
        b.size > 2 && ((0 until b.size - 2).sumOf { b[it].toInt() and 0xFF } and 0xFFFF) == ((b[b.size - 2].toInt() and 0xFF) or ((b[b.size - 1].toInt() and 0xFF) shl 8))

    /** Un número en BCD de [bytes] bytes, el más significativo primero (12345 → 00 01 23 45). */
    fun bcd(n: Long, bytes: Int): ByteArray {
        require(n >= 0)
        val s = n.toString().padStart(bytes * 2, '0')
        require(s.length == bytes * 2) { "$n no cabe en $bytes bytes" }
        return ByteArray(bytes) { i -> (((s[2 * i] - '0') shl 4) or (s[2 * i + 1] - '0')).toByte() }
    }

    /** BCD a número (null si trae algo que no es BCD, como 0xff). */
    fun fromBcd(b: ByteArray, from: Int, bytes: Int): Long? {
        var n = 0L
        for (i in from until from + bytes) {
            val v = b[i].toInt() and 0xFF
            val hi = v ushr 4; val lo = v and 0x0F
            if (hi > 9 || lo > 9) return null
            n = n * 100 + hi * 10 + lo
        }
        return n
    }

    /** Abrir la sesión, con la fecha y hora del equipo [dt] = año (2 números), mes, día, hora, minuto, segundo. */
    fun open(dt: IntArray): ByteArray {
        val b = ByteArray(SESSION_SIZE)
        byteArrayOf(0x0e, 0x01, 0x00, 0x34, 0x12, 0x00, 0x00).copyInto(b, 0)
        dt.forEachIndexed { i, v -> b[7 + i] = bcd((v % 100).toLong(), 1)[0] }
        VERSION.encodeToByteArray().copyInto(b, 15)
        return sealed(b)
    }

    fun close(): ByteArray = sealed(ByteArray(SESSION_SIZE).also { byteArrayOf(0x0e, 0x02, 0x00, 0x34, 0x12).copyInto(it, 0) })

    /** Una trama de datos: d2, el comando, el número de página (2 bytes, la parte baja primero) y 256 bytes. */
    fun frame(cmd: Int, index: Int, body: ByteArray = ByteArray(BODY)): ByteArray {
        val b = ByteArray(FRAME_SIZE)
        b[0] = 0xd2.toByte(); b[1] = cmd.toByte(); b[3] = (index and 0xFF).toByte(); b[4] = (index ushr 8).toByte()
        body.copyInto(b, 7, 0, minOf(body.size, BODY))
        return sealed(b)
    }

    /** Un producto (124 bytes): nombre, código LF, código de la etiqueta, precio por libra, libra, prefijo y días. */
    fun record(item: ScaleItem, prefix: String): ByteArray {
        val r = ByteArray(RECORD)
        val name = Cp1252.encode(Txp.cleanName(item.name).take(36).padEnd(36, ' '))
        name.copyInto(r, 0)
        bcd(item.lf.toLong(), 3).copyInto(r, 72)
        bcd(item.code.toLong(), 5).copyInto(r, 75)
        r[80] = 20
        val price = bcd(item.price.coerceIn(0, 99_999_999), 4)
        price.copyInto(r, 81)
        r[85] = 6
        r[86] = bcd((prefix.takeIf { it.length == 2 && it.all(Char::isDigit) } ?: "22").toLong(), 1)[0]
        val d = item.shelfDays.coerceIn(0, 999)
        r[87] = (d ushr 24).toByte(); r[88] = (d ushr 16).toByte(); r[89] = (d ushr 8).toByte(); r[90] = d.toByte()
        price.copyInto(r, 116)
        return r
    }

    /** Cuántas teclas rápidas caben: 85 por página, 3 páginas. */
    const val HOTKEY_SLOTS = 255

    /**
     * Las teclas rápidas: **la tecla es el número del producto** (el 7 va en la tecla 7), igual que en el archivo para MKPLU.
     * Así agregar o quitar un producto no le corre la tecla a los demás; un número sin producto deja su tecla vacía y uno
     * mayor que [HOTKEY_SLOTS] no lleva tecla (se llama por su número). 85 por página (3 bytes BCD del código LF cada una).
     * [base]: las 3 páginas que ya tiene la báscula (leídas con [readHotkeys]); se cambian solo las teclas de [items].
     */
    fun hotkeyPages(items: List<ScaleItem>, base: List<ByteArray>? = null): List<ByteArray> {
        val pages = List(3) { i -> base?.getOrNull(i)?.copyOf(BODY) ?: ByteArray(BODY) }
        for (it in items) {
            val slot = it.code - 1
            if (slot !in 0 until HOTKEY_SLOTS) continue
            bcd(it.lf.toLong(), 3).copyInto(pages[slot / 85], (slot % 85) * 3)
        }
        return pages
    }

    /** Las páginas de productos (d2 02): 2 productos de 124 bytes por página, numeradas desde 0. */
    fun pluFrames(items: List<ScaleItem>, prefix: String): List<ByteArray> = items.chunked(2).mapIndexed { i, pair ->
        val body = ByteArray(BODY)
        pair.forEachIndexed { k, it -> record(it, prefix).copyInto(body, k * RECORD) }
        frame(PLU, i, body)
    }

    fun hotkeyFrames(pages: List<ByteArray>): List<ByteArray> = pages.mapIndexed { i, body -> frame(HOTKEYS, HOTKEY_PAGE + i, body) }

    /**
     * "Reemplazar todo" (lo que va entre abrir y cerrar), igual que "Descargar PLU" de MKPLU: d2 01 borra la tabla de
     * productos, luego los productos, las teclas, d2 07 x2, d2 05 y d2 0c. La báscula queda solo con [items].
     */
    fun replaceFrames(items: List<ScaleItem>, prefix: String): List<ByteArray> = buildList {
        add(frame(BEGIN, 1))
        addAll(pluFrames(items, prefix))
        addAll(hotkeyFrames(hotkeyPages(items)))
        addAll(replaceEnd())
    }

    /**
     * "Devolver la báscula a como estaba": como [replaceFrames], pero con los lugares de una copia tal cual, byte por byte
     * ([slots]: la página i lleva los lugares 2i y 2i+1; uno vacío va en ceros, como en MKPLU) y sus 3 páginas de teclas.
     */
    fun restoreFrames(slots: List<ByteArray?>, keys: List<ByteArray>): List<ByteArray> = buildList {
        add(frame(BEGIN, 1))
        slots.chunked(2).forEachIndexed { i, pair ->
            val body = ByteArray(BODY)
            pair.forEachIndexed { k, r -> r?.takeUnless(::emptySlot)?.copyInto(body, k * RECORD, 0, RECORD) }
            add(frame(PLU, i, body))
        }
        addAll(hotkeyFrames(List(3) { i -> keys.getOrNull(i)?.copyOf(BODY) ?: ByteArray(BODY) }))
        addAll(replaceEnd())
    }

    /** Lo que cierra "Descargar PLU" después de las teclas: d2 07 x2, d2 05 y d2 0c (copiado de MKPLU tal cual). */
    private fun replaceEnd(): List<ByteArray> = buildList {
        add(frame(SEVEN, 0x03f6, ByteArray(BODY).also { it[0] = 0xff.toByte() }))
        add(frame(SEVEN, 0x03f7, ByteArray(BODY).also { it[0] = 0xff.toByte() }))
        add(frame(FIVE, 0, ByteArray(BODY).also { it[0] = 0xff.toByte() }))
        add(frame(FINISH, 9, ByteArray(BODY).also { b -> for (i in 156 until BODY step 2) b[i + 1] = 0x64 }))
    }

    /**
     * "Actualizar plu" de MKPLU tal cual: las páginas de productos desde la 0, sin d2 01. Ojo: la página es el lugar en la
     * tabla, así que esto pisa los primeros lugares; solo se usa cuando la báscula no deja leer su tabla (lo normal es
     * [planUpdate]). [hotkeys]: las 3 páginas de teclas (ver [ScaleSend.hotkeysFor]); van después de los productos y sin
     * d2 07, d2 05 ni d2 0c (esas tocan otras tablas de la báscula y "Actualizar plu" no las manda).
     */
    fun updateFrames(items: List<ScaleItem>, prefix: String, hotkeys: List<ByteArray>? = null): List<ByteArray> =
        pluFrames(items, prefix) + (hotkeys?.let(::hotkeyFrames) ?: emptyList())

    /** Leer una de las 3 páginas de teclas de la báscula (d2 1b 03 f8..03 fa), como hace MKPLU al traer. */
    fun readHotkeys(page: Int): ByteArray = frame(READ_HOTKEYS, HOTKEY_PAGE + page)

    /** La respuesta a [readHotkeys]: los 256 bytes de la página (null si no es la respuesta a esa página). */
    fun parseHotkeys(reply: ByteArray, page: Int): ByteArray? {
        val index = HOTKEY_PAGE + page
        if (reply.size < 7 + BODY || reply[0] != 0xd2.toByte() || reply[1] != READ_HOTKEYS.toByte() ||
            (reply[3].toInt() and 0xFF) != (index and 0xFF) || (reply[4].toInt() and 0xFF) != (index ushr 8)) return null
        return reply.copyOfRange(7, 7 + BODY)
    }

    /** Pedir una página de productos (2 por página). */
    fun readPage(index: Int): ByteArray = frame(READ_PLU, index, ByteArray(BODY).also { it[0] = 0x80.toByte() })

    /** Un producto de 124 bytes leído de la báscula (null si el lugar está vacío: todo 0xff). */
    fun parseRecord(b: ByteArray, at: Int): Txp.Row? {
        if ((at until at + RECORD).all { b[it] == 0xff.toByte() }) return null
        val name = Cp1252.decode(b.copyOfRange(at, at + 36)).trimEnd(' ', '\u0000')
        val lf = fromBcd(b, at + 72, 3)?.toInt() ?: return null
        val code = fromBcd(b, at + 75, 5)?.toInt()?.takeIf { it > 0 } ?: lf.takeIf { it > 0 } ?: return null
        val price = fromBcd(b, at + 81, 4) ?: 0L
        val days = ((b[at + 87].toInt() and 0xFF) shl 24) or ((b[at + 88].toInt() and 0xFF) shl 16) or ((b[at + 89].toInt() and 0xFF) shl 8) or (b[at + 90].toInt() and 0xFF)
        val dept = fromBcd(b, at + 86, 1)?.toString()?.padStart(2, '0') ?: ""
        return Txp.Row(lf, code, Txp.cleanName(name), price, days.coerceIn(0, 999), (b[at + 85].toInt() and 0xFF).toString(), dept)
    }

    /**
     * La respuesta a una página de lectura (d2 1a): sus productos, o null si la página viene toda vacía (se acabó).
     * Lanza un error si no es la respuesta a esa página.
     */
    fun parsePage(reply: ByteArray, index: Int): List<Txp.Row>? {
        if (reply.size < 7 + 2 * RECORD || reply[0] != 0xd2.toByte() || reply[1] != READ_PLU.toByte() ||
            (reply[3].toInt() and 0xFF) != (index and 0xFF) || (reply[4].toInt() and 0xFF) != (index ushr 8)) throw ScaleNetException("La báscula contestó otra cosa al leer sus productos")
        val rows = listOfNotNull(parseRecord(reply, 7), parseRecord(reply, 7 + RECORD))
        return rows.ifEmpty { if ((7 until 7 + 2 * RECORD).all { reply[it] == 0xff.toByte() }) null else emptyList() }
    }

    /** Un lugar vacío de la tabla: la báscula lo devuelve todo 0xff (y uno en ceros, como lo manda MKPLU, también lo es). */
    fun emptySlot(r: ByteArray?): Boolean = r == null || r.all { it == 0xff.toByte() } || r.all { it == 0.toByte() }

    /**
     * Los 2 lugares de una respuesta de lectura (d2 1a) tal cual (124 bytes cada uno; null si está vacío). Lanza un error
     * si no es la respuesta a esa página.
     */
    fun pageSlots(reply: ByteArray, index: Int): List<ByteArray?> {
        if (reply.size < 7 + 2 * RECORD || reply[0] != 0xd2.toByte() || reply[1] != READ_PLU.toByte() ||
            (reply[3].toInt() and 0xFF) != (index and 0xFF) || (reply[4].toInt() and 0xFF) != (index ushr 8)) throw ScaleNetException("La báscula contestó otra cosa al leer sus productos")
        return List(2) { k -> reply.copyOfRange(7 + k * RECORD, 7 + (k + 1) * RECORD).takeUnless(::emptySlot) }
    }

    /** Código LF e item de un lugar (null si está vacío o no se entiende). */
    private fun ids(r: ByteArray?): Pair<Long?, Long?>? = r?.takeUnless(::emptySlot)?.let { fromBcd(it, 72, 3) to fromBcd(it, 75, 5) }

    /**
     * Lo que manda "Actualizar": [slots] = la tabla de la báscula ya cambiada, [placed] = número del producto → su lugar y
     * [pages] = las páginas que cambian (en orden).
     */
    class UpdatePlan(val slots: List<ByteArray?>, val placed: Map<Int, Int>, val pages: List<Int>) {
        /** Las tramas d2 02 de las páginas que cambian, cada una con sus 2 lugares (uno vacío va en ceros, como en MKPLU). */
        fun frames(): List<ByteArray> = pages.map { p ->
            val body = ByteArray(BODY)
            for (k in 0 until 2) slots.getOrNull(2 * p + k)?.copyInto(body, k * RECORD)
            frame(PLU, p, body)
        }
    }

    /**
     * Pone cada producto en la tabla leída de la báscula ([table]: los lugares en orden, null = vacío): en el lugar que ya
     * tiene ese producto (mismo código LF y mismo código, o si no el mismo LF, o si no el mismo código) o, si no lo tiene,
     * en el primer lugar vacío (o al final). Lo demás de la tabla no se toca.
     */
    fun planUpdate(table: List<ByteArray?>, items: List<ScaleItem>, prefix: String): UpdatePlan {
        val slots = table.toMutableList()
        val taken = HashSet<Int>()
        val placed = LinkedHashMap<Int, Int>()
        val pages = sortedSetOf<Int>()
        for (it in items.distinctBy { it.code }) {
            val lf = it.lf.toLong(); val code = it.code.toLong()
            fun find(ok: (Long?, Long?) -> Boolean) = slots.indices.firstOrNull { i -> i !in taken && ids(slots[i])?.let { (l, c) -> ok(l, c) } == true }
            val at = find { l, c -> l == lf && c == code } ?: find { l, _ -> l == lf } ?: find { _, c -> c == code }
                ?: slots.indices.firstOrNull { i -> i !in taken && emptySlot(slots[i]) } ?: slots.size.also { slots.add(null) }
            taken += at; placed[it.code] = at
            val rec = record(it, prefix)
            if (slots[at]?.contentEquals(rec) != true) { slots[at] = rec; pages += at / 2 }
        }
        return UpdatePlan(slots, placed, pages.toList())
    }

    /**
     * Las teclas que hacen falta: en [pages] (las 3 leídas de la báscula) la tecla de cada producto (su número) debe llamar a
     * su código LF. Devuelve las 3 páginas con eso arreglado, o null si ya estaban bien (no se manda nada).
     */
    fun hotkeyFix(pages: List<ByteArray>, items: List<ScaleItem>): List<ByteArray>? {
        val fixed = hotkeyPages(items, pages)
        return fixed.takeIf { f -> f.indices.any { !f[it].contentEquals(pages[it].copyOf(BODY)) } }
    }

    /** La tecla del producto ya llama a su código LF (o no lleva tecla: su número pasa de [HOTKEY_SLOTS]). */
    fun hotkeyOk(pages: List<ByteArray>, item: ScaleItem): Boolean {
        val slot = item.code - 1
        if (slot !in 0 until HOTKEY_SLOTS) return true
        val p = pages.getOrNull(slot / 85) ?: return false
        return fromBcd(p, (slot % 85) * 3, 3) == item.lf.toLong()
    }

    /** El producto está en la tabla leída tal como se mandó (código LF, código, nombre y precio). */
    fun stored(slots: List<ByteArray?>, item: ScaleItem): Boolean = slots.any { r ->
        r != null && !emptySlot(r) && parseRecord(r, 0)?.let { row ->
            row.plu == item.lf && row.code == item.code && row.price == item.price.coerceIn(0, 99_999_999) && row.name == Txp.cleanName(item.name)
        } == true
    }

    fun isOpenReply(b: ByteArray) = b.size >= 15 && b[0] == 0x0e.toByte() && b[1] == 0x01.toByte() && Cp1252.decode(b.copyOfRange(3, 15)) == VERSION
}

/** La báscula no contestó o contestó mal (el mensaje se muestra tal cual). */
class ScaleNetException(message: String) : Exception(message)

/**
 * La báscula por la red: UDP al puerto 5001, una trama y su respuesta, 1 segundo de espera y 3 reintentos. [now] da la
 * fecha y hora que va al abrir la sesión (la báscula pone su reloj con eso).
 */
class RongtaNet(
    val host: String, val port: Int = Rongta.PORT, val timeoutMs: Int = 1000, val retries: Int = 3,
    private val now: () -> IntArray = ::localNow,
) : ScaleLink {
    override val title = "Directo por la red"

    companion object {
        /** Hasta cuántas páginas se leen de la tabla de productos (2 productos por página). */
        const val MAX_PAGES = 5000
        const val NO_ANSWER = "No responde: revisa que la báscula esté encendida, en la misma red (192.168.1.x) y con esa IP"

        fun localNow(): IntArray {
            val t = Time.local(Time.now())
            return intArrayOf(t.year % 100, t.monthNumber, t.dayOfMonth, t.hour, t.minute, t.second)
        }
    }

    private class Session(val socket: DatagramSocket, val addr: InetAddress, val port: Int, val retries: Int) {
        private val buf = ByteArray(2048)

        /** Manda la trama y espera la respuesta; si no llega, la manda otra vez (hasta [retries] veces más). */
        /** [accept]: si es la respuesta que se espera (una respuesta atrasada de la trama anterior se deja pasar). */
        fun request(frame: ByteArray, accept: (ByteArray) -> Boolean = { true }): ByteArray {
            repeat(retries + 1) {
                socket.send(DatagramPacket(frame, frame.size, addr, port))
                try {
                    while (true) {
                        val p = DatagramPacket(buf, buf.size)
                        socket.receive(p)
                        if (p.address != addr && !addr.isLoopbackAddress) continue
                        val r = buf.copyOf(p.length)
                        if (accept(r)) return r
                    }
                } catch (_: SocketTimeoutException) { }
            }
            throw ScaleNetException(RongtaNet.NO_ANSWER)
        }

        fun ack(frame: ByteArray) {
            val r = request(frame)
            if (r.isEmpty() || r[0] != Rongta.ACK) throw ScaleNetException("La báscula no aceptó lo que se le mandó. Prueba otra vez o usa el archivo para MKPLU.")
        }
    }

    private suspend fun <T> session(block: (Session) -> T): T = withContext(Dispatchers.IO) {
        val addr = try { InetAddress.getByName(host) } catch (e: Exception) { throw ScaleNetException("La IP de la báscula no es válida") }
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMs
            val s = Session(socket, addr, port, retries)
            if (!Rongta.isOpenReply(s.request(Rongta.open(now())) { it.size > 1 })) throw ScaleNetException("Esa IP contestó, pero no es una báscula Merkato/Rongta")
            val r = block(s)
            s.ack(Rongta.close())
            r
        }
    }

    /** "Probar conexión": abrir y cerrar la sesión. */
    suspend fun test() { session { } }

    /**
     * Manda los productos y comprueba que la báscula los guardó.
     *
     * [ScaleMode.UPDATE] ("Actualizar en la báscula"), en una sesión:
     * 1. Lee la tabla de productos (d2 1a, página por página hasta 2 vacías seguidas, como MKPLU).
     * 2. Pone cada producto en su lugar ([Rongta.planUpdate]) y manda solo las páginas que cambian, cada una con sus 2
     *    productos (el compañero tal como se leyó).
     * 3. Lee las 3 páginas de teclas (d2 1b) y, si a la tecla de algún producto (su número) le falta su código LF, las manda
     *    (d2 04) con eso arreglado; las demás teclas se quedan como estaban.
     * Luego, en otra sesión, vuelve a leer esas páginas y las teclas y comprueba que cada producto quedó con su nombre, su
     * precio y su tecla ([ScaleOutput.Sent.failed]: los que no). Si la báscula no contesta al leer su tabla, se manda como
     * antes (las páginas desde la 0 y las teclas de [hotkeys], lo que Vitrina sabe que tiene la báscula) y se avisa que no
     * se pudo comprobar ([ScaleOutput.Sent.unverified]).
     *
     * [ScaleMode.REPLACE] ("Reemplazar todo"): igual que "Descargar PLU" de MKPLU; después se lee la tabla para comprobar.
     * [progress]: cuántos van de cuántos.
     */
    override suspend fun send(items: List<ScaleItem>, prefix: String, mode: ScaleMode, hotkeys: List<ScaleItem>?, progress: (Int, Int) -> Unit): ScaleOutput {
        if (items.isEmpty()) throw ScaleNetException("Marca por lo menos un producto")
        val sent = items.distinctBy { it.code }
        var last: Pair<Int, Int>? = null
        val progress: (Int, Int) -> Unit = { d, t -> if (last != d to t) { last = d to t; progress(d, t) } }
        // Las páginas que hay que volver a leer para comprobar (null: no se pudo leer la báscula; se mandó como antes).
        val check: List<Int>? = session { s ->
            progress(0, items.size)
            when (mode) {
                ScaleMode.REPLACE -> {
                    var done = 0
                    for (f in Rongta.replaceFrames(items, prefix)) {
                        s.ack(f)
                        if (f[1] == Rongta.PLU.toByte()) { done = minOf(items.size, done + 2); progress(done, items.size) }
                    }
                    emptyList()
                }
                ScaleMode.UPDATE -> {
                    val table = try { readTable(s) } catch (_: ScaleNetException) { null }
                    if (table == null) {
                        // No contesta al leer: como antes, sin poder comprobar.
                        val keys = hotkeys?.let { Rongta.hotkeyPages(it) }
                        var done = 0
                        for (f in Rongta.updateFrames(items, prefix, keys)) {
                            s.ack(f)
                            if (f[1] == Rongta.PLU.toByte()) { done = minOf(items.size, done + 2); progress(done, items.size) }
                        }
                        null
                    } else {
                        val plan = Rongta.planUpdate(table, sent, prefix)
                        val frames = plan.frames()
                        frames.forEachIndexed { n, f ->
                            s.ack(f)
                            val upTo = plan.pages[n]
                            progress(plan.placed.values.count { it / 2 <= upTo }.coerceAtMost(items.size), items.size)
                        }
                        // Sin poder leer las teclas, se arman con la tabla (la tecla de cada uno es su número) y se mandan.
                        val keys = readHotkeys(s)
                        val write = if (keys == null) Rongta.hotkeyPages(keysFromTable(plan.slots)) else Rongta.hotkeyFix(keys, sent)
                        write?.let { fixed -> Rongta.hotkeyFrames(fixed).forEach(s::ack) }
                        plan.placed.values.map { it / 2 }.distinct().sorted()
                    }
                }
            }
        }
        progress(items.size, items.size)
        if (check == null) return ScaleOutput.Sent(items.size, unverified = true)
        // Comprobar en otra sesión (así se lee lo que la báscula de verdad guardó).
        val failed = try {
            session { s ->
                val slots: List<ByteArray?> = if (mode == ScaleMode.REPLACE) readTable(s) else check.flatMap { p -> readSlots(s, p) }
                val keys = readHotkeys(s)
                var missing = sent.filter { !Rongta.stored(slots, it) }
                // Si no está donde se puso, se busca en toda la tabla (por si la báscula los acomoda a su manera).
                if (missing.isNotEmpty() && mode == ScaleMode.UPDATE) { val all = readTable(s); missing = missing.filter { !Rongta.stored(all, it) } }
                // Sin poder leer las teclas no se sabe si quedaron: se dice que no se pudo comprobar.
                (missing + sent.filter { it !in missing && keys != null && !Rongta.hotkeyOk(keys, it) }) to (keys == null)
            }
        } catch (_: ScaleNetException) { return ScaleOutput.Sent(items.size, unverified = true) }
        return ScaleOutput.Sent(items.size, failed = failed.first, unverified = failed.second && failed.first.isEmpty())
    }

    /**
     * "Copia de la báscula" (antes de reemplazar todo): lee su tabla de productos, lugar por lugar y tal cual, y sus 3
     * páginas de teclas, en una sesión. Si no deja leer las teclas, la copia va sin ellas (al devolverla se arman con la
     * tabla). Lanza [ScaleNetException] si no contesta o no deja leer la tabla.
     */
    suspend fun backup(takenAt: Long = Time.now()): ScaleBackup = session { s ->
        val table = readTable(s)
        ScaleBackup.of(takenAt, host, table, readHotkeys(s))
    }

    /**
     * "Devolver la báscula a como estaba": reemplaza todo con la copia [b] (sus lugares byte por byte y sus teclas) y
     * después, en otra sesión, lee la tabla y las teclas para comprobar, como "Reemplazar todo". [progress]: lugares
     * mandados de cuántos.
     */
    suspend fun restore(b: ScaleBackup, progress: (Int, Int) -> Unit = { _, _ -> }): ScaleOutput {
        val slots = b.slotBytes()
        val keys = b.keyBytes() ?: Rongta.hotkeyPages(keysFromTable(slots))
        val items = b.rows().map { ScaleItem(it.code, it.name, it.price, it.shelfDays, lf = it.plu) }
        val total = items.size
        session { s ->
            progress(0, total)
            var done = 0
            for (f in Rongta.restoreFrames(slots, keys)) {
                s.ack(f)
                if (f[1] == Rongta.PLU.toByte()) {
                    val index = (f[3].toInt() and 0xFF) or ((f[4].toInt() and 0xFF) shl 8)
                    done = slots.take(2 * index + 2).count { it != null }.coerceAtMost(total)
                    progress(done, total)
                }
            }
        }
        progress(total, total)
        val (failed, read) = try {
            session { s -> val table = readTable(s); items.filter { !Rongta.stored(table, it) } to readHotkeys(s) }
        } catch (_: ScaleNetException) { return ScaleOutput.Sent(total, unverified = true) }
        val keysOk = read?.let { r -> (0 until 3).all { i -> r[i].copyOf(255).contentEquals(keys[i].copyOf(255)) } }
        return ScaleOutput.Sent(total, failed = failed, unverified = keysOk == null && failed.isEmpty(), keysFailed = keysOk == false && failed.isEmpty())
    }

    /** Las teclas según la tabla (la tecla es el número del producto): cuando la báscula no deja leer sus teclas. */
    private fun keysFromTable(slots: List<ByteArray?>): List<ScaleItem> = slots.mapNotNull { r ->
        r?.takeUnless(Rongta::emptySlot)?.let { Rongta.parseRecord(it, 0) }?.let { ScaleItem(it.code, "", 0, 0, lf = it.plu) }
    }

    /** Los 2 lugares de la página [index] de la tabla de productos. */
    private fun readSlots(s: Session, index: Int): List<ByteArray?> {
        val reply = s.request(Rongta.readPage(index)) { r -> r.size > 4 && r[0] == 0xd2.toByte() && r[1] == Rongta.READ_PLU.toByte() && (r[3].toInt() and 0xFF) == (index and 0xFF) && (r[4].toInt() and 0xFF) == (index ushr 8) }
        return Rongta.pageSlots(reply, index)
    }

    /**
     * La tabla de productos de la báscula, lugar por lugar (null = vacío), página por página hasta 2 páginas vacías seguidas
     * (como MKPLU; una sola vacía puede ser un hueco) o [MAX_PAGES]. Sin las páginas vacías del final.
     */
    private fun readTable(s: Session, progress: (Int) -> Unit = {}): List<ByteArray?> {
        val out = ArrayList<ByteArray?>()
        var empty = 0
        var i = 0
        while (i < MAX_PAGES && empty < 2) {
            val page = readSlots(s, i)
            out += page
            empty = if (page.all { it == null }) empty + 1 else 0
            progress(out.count { it != null })
            i++
        }
        while (out.isNotEmpty() && out.last() == null) out.removeAt(out.size - 1)
        return out
    }

    /** Las 3 páginas de teclas que tiene la báscula (null si no contesta como se espera). */
    private fun readHotkeys(s: Session): List<ByteArray>? = try {
        List(3) { i ->
            val reply = s.request(Rongta.readHotkeys(i)) { r -> r.size > 4 && r[0] == 0xd2.toByte() && r[1] == Rongta.READ_HOTKEYS.toByte() }
            Rongta.parseHotkeys(reply, i) ?: return null
        }
    } catch (_: ScaleNetException) { null }

    /** "Traer de la báscula" directo: lee sus productos página por página (hasta 2 páginas vacías seguidas). */
    suspend fun read(progress: (Int) -> Unit = {}): List<Txp.Row> = session { s ->
        readTable(s, progress).mapNotNull { r -> r?.let { Rongta.parseRecord(it, 0) } }
    }
}

/**
 * "Buscar en la red": encuentra las básculas Merkato/Rongta de la red del local sin saber su IP. A cada equipo de la red
 * de este equipo (192.168.1.1 a .254) se le manda la trama de abrir sesión al puerto 5001 (UDP, una por una, sin
 * multicast ni broadcast) y solo cuenta como báscula la que contesta como báscula ([Rongta.isOpenReply]). A las que
 * contestan se les cierra la sesión enseguida. Dos vueltas con 1 segundo de espera: tarda unos 4 segundos.
 */
object ScaleScan {
    /** Una red de este equipo: los 3 primeros números ("192.168.1") y su propia IP en ella. */
    data class Subnet(val prefix: String, val own: String) {
        val label get() = "$prefix.x"
    }

    /** Lo que encontró: en qué redes buscó ([nets] vacío = este equipo no está en una red del local) y las IP de las básculas. */
    data class Result(val nets: List<String>, val found: List<String>)

    /** Cuántas redes /24 se buscan como mucho (así no tarda de más si el equipo tiene varias). */
    const val MAX_NETS = 3

    /** Las interfaces que no son la red del local: datos del celular, VPN, máquinas virtuales. */
    private val skipNames = listOf("rmnet", "ccmni", "pdp", "wwan", "clat", "v4-", "tun", "ppp", "dummy", "docker", "veth", "br-", "virbr", "vmnet", "vboxnet", "utun", "zt", "tailscale", "wg")

    /** Una dirección del local: 10.x, 172.16 a 172.31 o 192.168.x. */
    fun isPrivate(b: ByteArray): Boolean {
        val a = b[0].toInt() and 0xFF; val c = b[1].toInt() and 0xFF
        return a == 10 || (a == 172 && c in 16..31) || (a == 192 && c == 168)
    }

    /**
     * Las redes de este equipo: cada dirección IPv4 del local de una interfaz encendida (sin la de él mismo, las 169.254 ni
     * las de datos o VPN). Se busca en su /24 (aunque la red sea más grande, solo la parte de este equipo).
     */
    fun localSubnets(): List<Subnet> = try {
        java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { runCatching { it.isUp && !it.isLoopback && !it.isVirtual }.getOrDefault(false) }
            .filter { ni -> skipNames.none { ni.name.lowercase().startsWith(it) } }
            .flatMap { ni -> ni.interfaceAddresses.mapNotNull { it.address as? java.net.Inet4Address } }
            .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && isPrivate(it.address) }
            .map { a -> val b = a.address.map { it.toInt() and 0xFF }; Subnet("${b[0]}.${b[1]}.${b[2]}", a.hostAddress) }
            .distinctBy { it.prefix }.take(MAX_NETS)
    } catch (_: Exception) { emptyList() }

    /** Los equipos de esas redes: del .1 al .254 de cada una, sin este equipo. */
    fun hostsOf(nets: List<Subnet>): List<String> = nets.flatMap { n -> (1..254).map { "${n.prefix}.$it" }.filter { it != n.own } }

    /** Buscar en las redes de este equipo ([localSubnets]). [progress]: cuántos van de cuántos. */
    suspend fun find(progress: (Int, Int) -> Unit = { _, _ -> }): Result {
        val nets = localSubnets()
        if (nets.isEmpty()) return Result(emptyList(), emptyList())
        return Result(nets.map { it.label }, scan(hostsOf(nets), progress = progress))
    }

    /**
     * Pregunta a cada uno de [hosts] si es una báscula: la trama de abrir sesión al [port], de a 8 cada 40 ms (para no
     * ahogar el Wi-Fi), y espera [timeoutMs] las respuestas; [passes] vueltas (la segunda solo a los que no contestaron).
     * Un solo socket recibe las respuestas de cualquiera; cuenta la que viene de uno de [hosts] y contesta como báscula. A
     * las básculas encontradas se les cierra la sesión. Devuelve sus IP en el orden de [hosts].
     */
    suspend fun scan(
        hosts: List<String>, port: Int = Rongta.PORT, timeoutMs: Int = 1000, passes: Int = 2, now: () -> IntArray = RongtaNet::localNow,
        progress: (Int, Int) -> Unit = { _, _ -> },
    ): List<String> = withContext(Dispatchers.IO) {
        val addrs = hosts.mapNotNull { h -> runCatching { InetAddress.getByName(h) }.getOrNull() }
        val wanted = addrs.toSet()
        val found = java.util.concurrent.ConcurrentHashMap.newKeySet<InetAddress>()
        val total = addrs.size
        if (total == 0) return@withContext emptyList()
        DatagramSocket().use { socket ->
            socket.soTimeout = 150
            val listening = java.util.concurrent.atomic.AtomicBoolean(true)
            val listener = Thread {
                val buf = ByteArray(2048)
                while (listening.get() && !socket.isClosed) {
                    val p = DatagramPacket(buf, buf.size)
                    try { socket.receive(p) } catch (_: SocketTimeoutException) { continue } catch (_: Exception) { break }
                    if (p.address in wanted && Rongta.isOpenReply(buf.copyOf(p.length))) found += p.address
                }
            }.apply { isDaemon = true; start() }
            val open = Rongta.open(now())
            var sent = 0
            repeat(passes) { pass ->
                addrs.chunked(8).forEach { chunk ->
                    for (a in chunk) {
                        if (a !in found) runCatching { socket.send(DatagramPacket(open, open.size, a, port)) }
                        sent++
                    }
                    progress((sent / passes).coerceAtMost(total), total)
                    kotlinx.coroutines.delay(40)
                }
                // Esperar las respuestas (se corta antes si ya contestaron todos).
                val until = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < until && found.size < total) kotlinx.coroutines.delay(50)
                if (pass == passes - 1) progress(total, total)
            }
            // Cerrar la sesión de las que contestaron (no se queda abierta en la báscula).
            val close = Rongta.close()
            for (a in found) runCatching { socket.send(DatagramPacket(close, close.size, a, port)) }
            kotlinx.coroutines.delay(150)
            listening.set(false)
            listener.join(500)
        }
        addrs.filter { it in found }.map { it.hostAddress }
    }
}
