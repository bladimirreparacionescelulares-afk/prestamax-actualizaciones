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
// - ACTUALIZAR ("Actualizar plu" en MKPLU): abrir, las páginas de productos (d2 02) y cerrar. La báscula cambia o agrega
//   esos productos y deja los demás como estaban.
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
        add(frame(SEVEN, 0x03f6, ByteArray(BODY).also { it[0] = 0xff.toByte() }))
        add(frame(SEVEN, 0x03f7, ByteArray(BODY).also { it[0] = 0xff.toByte() }))
        add(frame(FIVE, 0, ByteArray(BODY).also { it[0] = 0xff.toByte() }))
        add(frame(FINISH, 9, ByteArray(BODY).also { b -> for (i in 156 until BODY step 2) b[i + 1] = 0x64 }))
    }

    /**
     * "Actualizar" (lo que va entre abrir y cerrar), igual que "Actualizar plu" de MKPLU: solo las páginas de productos,
     * sin d2 01, así la báscula cambia o agrega estos y no borra los demás. [hotkeys]: las 3 páginas de teclas, solo cuando
     * va un número que la báscula todavía no tiene (ver [ScaleSend.hotkeysFor]); van después de los productos y sin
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
     * Manda los productos. [mode]: [ScaleMode.UPDATE] cambia o agrega solo estos (y deja los demás); [ScaleMode.REPLACE]
     * deja la báscula solo con estos. [hotkeys]: con UPDATE, los números que deben tener su tecla (null = no tocar las
     * teclas). Primero se leen las teclas que ya tiene la báscula y se cambian solo esas; si no se pueden leer, las 3
     * páginas se arman solo con [hotkeys]. [progress]: cuántos van de cuántos.
     */
    override suspend fun send(items: List<ScaleItem>, prefix: String, mode: ScaleMode, hotkeys: List<ScaleItem>?, progress: (Int, Int) -> Unit): ScaleOutput {
        if (items.isEmpty()) throw ScaleNetException("Marca por lo menos un producto")
        session { s ->
            progress(0, items.size)
            val frames = when (mode) {
                ScaleMode.REPLACE -> Rongta.replaceFrames(items, prefix)
                ScaleMode.UPDATE -> Rongta.updateFrames(items, prefix, hotkeys?.let { Rongta.hotkeyPages(it, readHotkeys(s)) })
            }
            var done = 0
            for (f in frames) {
                s.ack(f)
                if (f[1] == Rongta.PLU.toByte()) { done = minOf(items.size, done + 2); progress(done, items.size) }
            }
        }
        return ScaleOutput.Sent(items.size)
    }

    /** Las 3 páginas de teclas que tiene la báscula (null si no contesta como se espera: entonces se arman de cero). */
    private fun readHotkeys(s: Session): List<ByteArray>? = try {
        List(3) { i ->
            val reply = s.request(Rongta.readHotkeys(i)) { r -> r.size > 4 && r[0] == 0xd2.toByte() && r[1] == Rongta.READ_HOTKEYS.toByte() }
            Rongta.parseHotkeys(reply, i) ?: return null
        }
    } catch (_: ScaleNetException) { null }

    /** "Traer de la báscula" directo: lee sus productos página por página hasta una vacía. */
    suspend fun read(progress: (Int) -> Unit = {}): List<Txp.Row> = session { s ->
        val out = ArrayList<Txp.Row>()
        var i = 0
        while (i < 5000) {
            val reply = s.request(Rongta.readPage(i)) { r -> r.size > 4 && r[1] == Rongta.READ_PLU.toByte() && (r[3].toInt() and 0xFF) == (i and 0xFF) && (r[4].toInt() and 0xFF) == (i ushr 8) }
            val rows = Rongta.parsePage(reply, i) ?: break
            out += rows
            progress(out.size)
            i++
        }
        out
    }
}
