package com.vitrinapos.data

import kotlin.math.abs
import kotlin.math.pow

/**
 * Báscula conectada a la caja: la caja le pide el peso (o lo escucha) y lo lee. Llega por cable serie (COM),
 * USB (USB-serie o USB directo "HID"), Bluetooth (como puerto serie) o por la red (IP y puerto).
 * Entiende los "idiomas" más comunes de las básculas de mostrador:
 *  - Toledo / NCR 8217: se manda "W" y responde <STX>peso<CR> (o "?" + estado si se mueve). Lo copian CAS, Torrey,
 *    los escáneres con báscula y muchas más; también responde así el protocolo NCI ("0002.35LB" + "S00").
 *  - CAS ECR: ENQ → ACK, DC1 → trama con S (estable) / U (moviéndose), el peso y la unidad.
 *  - Envío continuo: la báscula manda el peso todo el tiempo ("ST,GS,+0002.350lb", "US,..." o solo "2.350 lb").
 *  - Mettler Toledo MT-SICS: "SI" → "S S      1.250 kg" (S = quieto, D = moviéndose).
 *  - Torrey, Dibal y Digi: se les pide el peso con su letra y se lee la trama de forma tolerante (el número y la unidad).
 *  - USB directo (HID, "báscula de punto de venta"): reportes de 6 bytes con estado, unidad, exponente y peso.
 * Aquí está todo lo que no depende del equipo (para probarlo con un simulador); el puerto lo pone cada sistema.
 */
object LiveScale {
    const val TOLEDO = "TOLEDO"
    const val CAS = "CAS"
    const val CONT = "CONT"
    const val TORREY = "TORREY"
    const val DIBAL = "DIBAL"
    const val DIGI = "DIGI"
    const val METTLER = "METTLER"
    /** USB directo (HID): no se elige, sale solo cuando la báscula se conecta así. */
    const val HID = "HID"
    val protocols = listOf(TOLEDO, CAS, CONT, TORREY, DIBAL, DIGI, METTLER)

    /** Marcas para elegir en Ajustes, en el orden en que salen (lo más común en RD primero). */
    val brands = listOf(TORREY, TOLEDO, CAS, DIBAL, DIGI, METTLER, CONT)

    /**
     * Marcas cuyo formato se armó con manuales y tramas de ejemplo, pero falta probarlo con una báscula real.
     * Se leen de forma tolerante (se busca el número y la unidad en lo que mande).
     */
    val toConfirm = setOf(TORREY, DIBAL, DIGI)

    // ---------- Cómo está conectada ----------

    const val LINK_USB = "USB"
    const val LINK_SERIAL = "SERIAL"
    const val LINK_BT = "BT"
    const val LINK_NET = "NET"
    const val LINK_KEYB = "KEYB"
    val links = listOf(LINK_USB, LINK_SERIAL, LINK_BT, LINK_NET, LINK_KEYB)

    /** La forma guardada (vacía en los equipos de antes = cable serie, que era lo único que había). */
    fun linkOf(s: String) = s.takeIf { it in links } ?: LINK_SERIAL

    fun linkName(l: String) = when (l) {
        LINK_USB -> "USB"; LINK_BT -> "Bluetooth"; LINK_NET -> "En la red"; LINK_KEYB -> "Escribe como teclado"; else -> "Cable serie (COM)"
    }

    /** Puerto de una báscula USB directa (HID): "hid:" + dónde está conectada. */
    const val HID_PREFIX = "hid:"
    fun isHidPort(id: String) = id.startsWith(HID_PREFIX)

    /** Puerto de una báscula Bluetooth: "bt:" + su dirección. */
    const val BT_PREFIX = "bt:"

    /** "192.168.1.50:4001" → ("192.168.1.50", 4001). Null si no es una dirección válida. */
    fun netAddress(s: String): Pair<String, Int>? {
        val t = s.trim()
        val host = t.substringBeforeLast(':', t).trim()
        val port = if (':' in t) t.substringAfterLast(':').trim().toIntOrNull() ?: return null else NET_PORT
        if (host.isEmpty() || port !in 1..65535 || host.any { it.isWhitespace() || it == '/' }) return null
        return host to port
    }

    /** Puerto por omisión de los convertidores serie-red (Moxa, USR y muchos más). */
    const val NET_PORT = 4001
    val bauds = listOf(2400, 4800, 9600, 19200)
    /** Bits de datos, paridad y bits de parada: 7E1 (Toledo) u 8N1 (casi todas las demás). */
    val formats = listOf("7E1", "8N1")

    fun protocolName(p: String) = when (p) {
        CAS -> "CAS ECR"; CONT -> "Envío continuo"; TORREY -> "Torrey"; DIBAL -> "Dibal"; DIGI -> "Digi"
        METTLER -> "Mettler Toledo (MT-SICS)"; HID -> "USB directo (HID)"; else -> "Toledo / NCR 8217"
    }
    fun shortName(p: String) = when (p) {
        CAS -> "CAS ECR"; CONT -> "Continuo"; TORREY -> "Torrey"; DIBAL -> "Dibal"; DIGI -> "Digi"; METTLER -> "Mettler"; HID -> "USB HID"
        else -> "Toledo 8217"
    }

    /** Nombre de la marca como sale en la lista de Ajustes. */
    fun brandName(p: String) = when (p) {
        TORREY -> "Torrey (PCR / L-EQ)"; TOLEDO -> "Toledo / NCR 8217"; CAS -> "CAS (ECR / PD-II)"; DIBAL -> "Dibal"; DIGI -> "Digi"
        METTLER -> "Mettler Toledo (MT-SICS)"; CONT -> "Otra (manda el peso sola)"; HID -> "USB directo (HID)"; else -> p
    }

    /** Nombre corto de la marca ("Torrey", "Toledo"…) para "Conectada · Torrey por USB". */
    fun brandShort(p: String) = when (p) {
        TORREY -> "Torrey"; TOLEDO -> "Toledo"; CAS -> "CAS"; DIBAL -> "Dibal"; DIGI -> "Digi"; METTLER -> "Mettler"; HID -> "USB HID"; else -> "Báscula"
    }

    /** 7E1 → (7, 'E', 1). */
    fun format(f: String): Triple<Int, Char, Int> {
        val d = f.getOrNull(0)?.digitToIntOrNull()?.takeIf { it in 7..8 } ?: 8
        val p = f.getOrNull(1)?.uppercaseChar()?.takeIf { it in "NEO" } ?: 'N'
        val s = f.getOrNull(2)?.digitToIntOrNull()?.takeIf { it in 1..2 } ?: 1
        return Triple(d, p, s)
    }

    enum class State { STABLE, MOTION, ZERO, OVER, UNDER }

    /** Una lectura: [weight] en [unit] (lb, kg, g u oz), y si está quieta. */
    data class Reading(val weight: Double, val unit: String, val state: State)

    /** El puerto abierto (lo implementa cada sistema). [read] devuelve lo que llegó en ese tiempo (vacío si nada). */
    interface Link : AutoCloseable {
        fun write(bytes: ByteArray)
        fun read(maxMs: Int): ByteArray
    }

    private const val STX = 0x02.toByte()
    private const val ENQ = 0x05.toByte()
    private const val ACK = 0x06.toByte()
    private const val DC1 = 0x11.toByte()

    private fun text(b: ByteArray) = String(b, Charsets.ISO_8859_1)

    private val NUMBER = Regex("""([-+]?)\s*(\d+(?:\.\d+)?)""")
    private val UNIT = Regex("""(?i)(kg|lb|oz|g)\b""")

    private fun unitOf(s: String, default: String): String = UNIT.find(s)?.groupValues?.get(1)?.lowercase() ?: default

    /**
     * Peso sin punto (Toledo manda "02350"): los decimales los pone la báscula según la unidad
     * (libras con 2, kilos con 3), salvo que se diga otra cosa en los ajustes ([decimals] > 0).
     */
    private fun implied(digits: String, unit: String, decimals: Int): Double {
        val dec = if (decimals in 1..3) decimals else if (unit == "kg") 3 else 2
        return digits.toLong() / 10.0.pow(dec)
    }

    private fun stateOf(w: Double, moving: Boolean) = when {
        moving -> State.MOTION
        w < 0 -> State.UNDER
        abs(w) < 1e-9 -> State.ZERO
        else -> State.STABLE
    }

    /**
     * Respuesta de Toledo/NCR o NCI. Null si no se entiende. "?" + estado = moviéndose, en cero o fuera de rango
     * (bit 0 moviéndose, bit 1 sobre la capacidad, bit 2 bajo cero, bit 4 en cero).
     */
    fun parseToledo(raw: ByteArray, unit: String, decimals: Int = 0): Reading? {
        var s = text(raw)
        val i = s.indexOf('\u0002')
        if (i >= 0) s = s.substring(i + 1)
        s = s.trim('\r', '\n', '\u0003', ' ')
        if (s.isEmpty()) return null
        if (s.startsWith("?")) {
            val st = s.getOrNull(1)?.code ?: return Reading(0.0, unit, State.MOTION)
            val state = when {
                st and 0x02 != 0 -> State.OVER
                st and 0x04 != 0 -> State.UNDER
                st and 0x01 != 0 -> State.MOTION
                st and 0x10 != 0 -> State.ZERO
                else -> State.MOTION
            }
            return Reading(0.0, unit, state)
        }
        val firstLine = s.lineSequence().map { it.trim() }.firstOrNull { NUMBER.containsMatchIn(it) } ?: return null
        val m = NUMBER.find(firstLine) ?: return null
        val u = unitOf(firstLine, unit)
        var w = if (m.groupValues[2].contains('.')) m.groupValues[2].toDouble() else implied(m.groupValues[2], u, decimals)
        if (m.groupValues[1] == "-") w = -w
        // NCI: línea de estado "S00" (cualquier bit encendido en el primer byte = moviéndose / fuera de rango).
        val status = s.lineSequence().map { it.trim() }.firstOrNull { it.length >= 3 && it[0] == 'S' && it[1].isLetterOrDigit() }
        val moving = status != null && status[1] != '0' && status[1] != '@'
        if (UNIT.find(firstLine) == null && m.groupValues[2].length !in 4..7 && !m.groupValues[2].contains('.')) return null
        return Reading(w, u, stateOf(w, moving))
    }

    /** Trama de CAS ECR: S/U, signo, 6 caracteres de peso y la unidad. */
    fun parseCas(raw: ByteArray, unit: String): Reading? {
        val s = text(raw)
        val m = Regex("""([SU])([ +\-])([ 0-9.]{6})\s*(?i)(kg|lb|oz|g)?""").find(s) ?: return null
        val v = m.groupValues[3].trim().toDoubleOrNull() ?: return null
        val w = if (m.groupValues[2] == "-") -v else v
        val u = m.groupValues[4].lowercase().ifBlank { unit }
        return Reading(w, u, stateOf(w, m.groupValues[1] == "U"))
    }

    /**
     * Envío continuo: la última línea completa. "ST" estable, "US" moviéndose, "OL" sobrecarga. Sin estado,
     * [stable] = null y la caja decide (si se repite el mismo peso, está quieta).
     */
    fun parseContinuous(raw: ByteArray, unit: String): Pair<Reading, Boolean?>? {
        val lines = text(raw).split('\r', '\n').map { it.trim('\u0002', '\u0003', ' ') }.filter { it.isNotBlank() }
        for (line in lines.asReversed()) {
            val up = line.uppercase()
            if (up.startsWith("OL") || up.contains(",OL")) return Reading(0.0, unit, State.OVER) to true
            val m = NUMBER.findAll(line).lastOrNull { it.groupValues[2].contains('.') || it.groupValues[2].length >= 3 } ?: continue
            var w = m.groupValues[2].toDouble().let { if (!m.groupValues[2].contains('.')) it / 1000.0 else it }
            if (m.groupValues[1] == "-") w = -w
            val u = unitOf(line, unit)
            val stable: Boolean? = when {
                up.startsWith("ST") -> true
                up.startsWith("US") -> false
                else -> null
            }
            return Reading(w, if (u == "g") "g" else u, stateOf(w, stable == false)) to stable
        }
        return null
    }


    // ---------- Mettler Toledo MT-SICS ----------

    /**
     * Respuesta MT-SICS a "SI" o "S" (Mettler Toledo y muchas de laboratorio):
     *  "S S      1.250 kg" → quieto; "S D      1.248 kg" → moviéndose; "S +" → pasó la capacidad; "S -" → bajo cero;
     *  "S I" → ocupada (se toma como moviéndose).
     */
    fun parseSics(raw: ByteArray, unit: String): Reading? {
        val lines = text(raw).split('\r', '\n').map { it.trim('\u0002', '\u0003', ' ') }.filter { it.isNotBlank() }
        for (line in lines.asReversed()) {
            val m = Regex("""^S\s+([SDI+\-])\s*([-+]?\s*\d+(?:\.\d+)?)?\s*([A-Za-z]+)?""").find(line) ?: continue
            return when (m.groupValues[1]) {
                "+" -> Reading(0.0, unit, State.OVER)
                "-" -> Reading(0.0, unit, State.UNDER)
                "I" -> Reading(0.0, unit, State.MOTION)
                else -> {
                    val v = m.groupValues[2].replace(" ", "").toDoubleOrNull() ?: continue
                    val u = m.groupValues[3].lowercase().takeIf { it in setOf("kg", "lb", "g", "oz") } ?: unit
                    Reading(v, u, stateOf(v, m.groupValues[1] == "D"))
                }
            }
        }
        return null
    }

    // ---------- Torrey, Dibal, Digi y otras: lectura tolerante ----------

    private val LOOSE = Regex("""([-+]?)\s*(\d+(?:[.,]\d+)?)\s*(?i)(kg|lb|lbs|oz|g)?(?![a-z])""")

    /**
     * Lee una trama de forma tolerante: el último renglón que traiga un peso. Busca el número (con punto o coma, o
     * sin punto: entonces los decimales los ponen [decimals] o la unidad), la unidad que venga pegada al número y si
     * dice que está quieto ("ST", "S") o moviéndose ("US", "M", "?"). Sin estado, la caja decide (si se repite el peso).
     *
     * Tramas de ejemplo (por confirmar con báscula real):
     *  - Torrey PCR / L-EQ (al pedir "P" o en envío continuo): "  1.250 lb\r\n", "ST,GS,  1.250lb\r\n", "US,GS,  1.248lb".
     *  - Dibal (protocolo de TPV, ENQ): <STX>"  1.250kg"<ETX> o el peso sin punto "01250" (3 decimales, en kilos).
     *  - Digi (DS / SM, modo ECR): <STX>"01250"<CR> como Toledo, o "ST,+001.250 kg".
     */
    fun parseLoose(raw: ByteArray, unit: String, decimals: Int = 0, impliedDecimals: Int = 0): Pair<Reading, Boolean?>? {
        val lines = text(raw).split('\r', '\n', '\u0003').map { l -> l.filter { it.code >= 0x20 }.trim() }.filter { it.isNotBlank() }
        for (line in lines.asReversed()) {
            val up = line.uppercase()
            if (up.startsWith("OL") || up.contains(",OL") || up.contains("OVER") || up.contains("----")) return Reading(0.0, unit, State.OVER) to true
            if (up.startsWith("?")) return Reading(0.0, unit, State.MOTION) to false
            val m = LOOSE.findAll(line).lastOrNull { mm ->
                val n = mm.groupValues[2]
                n.contains('.') || n.contains(',') || mm.groupValues[3].isNotEmpty() || n.length in 4..7
            } ?: continue
            val num = m.groupValues[2].replace(',', '.')
            val u = when (m.groupValues[3].lowercase()) { "" -> unit; "lbs" -> "lb"; else -> m.groupValues[3].lowercase() }
            var w = if (num.contains('.')) num.toDouble() else {
                val dec = when { decimals in 1..3 -> decimals; impliedDecimals in 1..3 -> impliedDecimals; u == "kg" -> 3; u == "g" -> 0; else -> 2 }
                num.toLong() / 10.0.pow(dec)
            }
            if (m.groupValues[1] == "-") w = -w
            val head = up.take(m.range.first.coerceAtLeast(0))
            val stable: Boolean? = when {
                head.startsWith("ST") || Regex("""^S[ ,]""").containsMatchIn(head) -> true
                head.startsWith("US") || head.startsWith("U ") || head.startsWith("U,") || head.startsWith("M") || head.contains("MOT") -> false
                else -> null
            }
            return Reading(w, u, stateOf(w, stable == false)) to stable
        }
        return null
    }

    /**
     * Lo que se le manda a cada marca para pedir el peso, en orden: si no contesta, se prueba lo siguiente
     * (vacío = solo escuchar, por si está en envío continuo). Por confirmar con báscula real.
     */
    fun requestsOf(p: String): List<ByteArray> = when (p) {
        TORREY -> listOf(byteArrayOf('P'.code.toByte()), byteArrayOf('W'.code.toByte()), ByteArray(0))
        DIBAL -> listOf(byteArrayOf(ENQ), byteArrayOf('W'.code.toByte()), ByteArray(0))
        DIGI -> listOf(byteArrayOf('W'.code.toByte()), byteArrayOf(ENQ), ByteArray(0))
        else -> listOf(ByteArray(0))
    }

    // ---------- USB directo (HID "báscula de punto de venta") ----------

    /** Unidades del reporte HID (tabla de uso de básculas, página 0x8D): código → (unidad, factor). */
    private val HID_UNITS = mapOf(1 to ("g" to 0.001), 2 to ("g" to 1.0), 3 to ("kg" to 1.0), 11 to ("oz" to 1.0), 12 to ("lb" to 1.0))

    /**
     * Reporte de peso de una báscula USB directa (HID, página de uso 0x8D "Scale"):
     *   [3] [estado] [unidad] [exponente] [peso bajo] [peso alto]   (el 3 del principio a veces no viene).
     * Estado: 2 en cero, 3 moviéndose, 4 quieto, 5 bajo cero, 6 pasó la capacidad (1, 7 y 8 = falla o pide calibrar).
     * Unidad: 2 gramos, 3 kilos, 11 onzas, 12 libras. Exponente con signo: el peso es (alto·256 + bajo) × 10^exponente.
     * Ejemplos: 03 04 0C FD E2 04 → 1.250 lb quieto · 03 04 0B FF 0A 00 → 1.0 oz · 03 02 0C FD 00 00 → en cero.
     */
    fun parseHid(report: ByteArray): Reading? {
        val r = when {
            report.size >= 6 && report[0].toInt() == 3 -> report.copyOfRange(1, report.size)
            report.size == 5 -> report
            report.size >= 6 -> report.copyOfRange(report.size - 5, report.size)
            else -> return null
        }
        val status = r[0].toInt() and 0xFF
        val (unit, factor) = HID_UNITS[r[1].toInt() and 0xFF] ?: return null
        val exp = r[2].toInt() // con signo
        val raw = (r[3].toInt() and 0xFF) or ((r[4].toInt() and 0xFF) shl 8)
        val v = Scale.round3(raw * factor * 10.0.pow(exp))
        return when (status) {
            2 -> Reading(0.0, unit, State.ZERO)
            3 -> Reading(v, unit, State.MOTION)
            4 -> Reading(v, unit, if (v == 0.0) State.ZERO else State.STABLE)
            5 -> Reading(-v, unit, State.UNDER)
            6 -> Reading(0.0, unit, State.OVER)
            else -> null
        }
    }

    // ---------- Báscula que escribe como teclado ----------

    private val TYPED = Regex("""^\s*([-+]?)\s*(\d{1,4}[.,]\d{1,3}|\d{1,6})\s*(?i)(kg|lb|lbs|oz|g)?\s*$""")

    /**
     * Lo que "escribe" una báscula de teclado (rápido y con Enter): "1.250", "001.250 lb", "0,875kg".
     * Sin punto solo si trae la unidad ("01250 lb": los decimales de la unidad, como en Toledo). Null si no parece un peso.
     */
    fun parseTyped(s: String, unit: String, decimals: Int = 0): Reading? {
        val m = TYPED.find(s) ?: return null
        val num = m.groupValues[2].replace(',', '.')
        // Sin punto ni unidad no se toma (podría ser un código corto del lector de barras).
        if (!num.contains('.') && m.groupValues[3].isEmpty()) return null
        val u = when (m.groupValues[3].lowercase()) { "" -> unit; "lbs" -> "lb"; else -> m.groupValues[3].lowercase() }
        var w = if (num.contains('.')) num.toDouble() else implied(num, u, decimals)
        if (m.groupValues[1] == "-") w = -w
        return Reading(w, u, stateOf(w, false))
    }

    // ---------- Por la red ----------

    /** Báscula en la red (o un convertidor serie-red): se habla igual que por cable, por un socket TCP. */
    class NetLink(host: String, port: Int, connectMs: Int = 3_000) : Link {
        private val socket = java.net.Socket().apply {
            tcpNoDelay = true
            try { connect(java.net.InetSocketAddress(host, port), connectMs) } catch (e: Exception) {
                runCatching { close() }
                throw IllegalStateException("No se pudo conectar con la báscula en $host:$port. Revisa la dirección y que esté encendida.")
            }
        }
        private val input = socket.getInputStream()
        private val output = socket.getOutputStream()
        override fun write(bytes: ByteArray) { if (bytes.isNotEmpty()) { output.write(bytes); output.flush() } }
        override fun read(maxMs: Int): ByteArray {
            socket.soTimeout = maxMs.coerceAtLeast(1)
            val buf = ByteArray(512)
            val n = try { input.read(buf) } catch (e: java.net.SocketTimeoutException) { return ByteArray(0) }
            if (n < 0) throw java.io.IOException("La báscula cerró la conexión.")
            return buf.copyOf(n)
        }
        override fun close() { runCatching { socket.close() } }
    }

    /** Lee hasta que [done] o se acaba el tiempo. */
    private fun collect(link: Link, totalMs: Int, done: (ByteArray) -> Boolean): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val end = System.currentTimeMillis() + totalMs
        while (System.currentTimeMillis() < end) {
            val chunk = link.read(minOf(120, (end - System.currentTimeMillis()).toInt().coerceAtLeast(1)))
            if (chunk.isNotEmpty()) {
                out.write(chunk)
                if (done(out.toByteArray())) break
            }
            if (out.size() > 4096) break
        }
        return out.toByteArray()
    }

    /**
     * Una pregunta a la báscula (o un vistazo a lo que manda sola). Null = no respondió o no se entendió.
     * [attempt] = cuántas veces seguidas no ha respondido: las marcas "por confirmar" van probando otra forma de pedir.
     */
    fun poll(link: Link, protocol: String, unit: String, decimals: Int = 0, attempt: Int = 0): Pair<Reading, Boolean?>? = when (protocol) {
        CAS -> {
            link.write(byteArrayOf(ENQ))
            val ack = collect(link, 400) { it.contains(ACK) }
            if (!ack.contains(ACK)) null
            else {
                link.write(byteArrayOf(DC1))
                val frame = collect(link, 600) { parseCas(it, unit) != null && it.size >= 14 }
                parseCas(frame, unit)?.let { it to (it.state != State.MOTION) }
            }
        }
        CONT -> {
            link.read(30) // lo viejo que quedó en el puerto
            val data = collect(link, 700) { b -> text(b).count { it == '\n' || it == '\r' } >= 2 }
            parseContinuous(data, unit)
        }
        METTLER -> {
            link.write("SI\r\n".toByteArray(Charsets.ISO_8859_1))
            val r = collect(link, 500) { b -> b.contains(10) }
            parseSics(r, unit)?.let { it to (it.state != State.MOTION) }
        }
        HID -> {
            // La báscula USB manda reportes sola (varias veces por segundo, o al cambiar el peso).
            var last: Reading? = null
            val end = System.currentTimeMillis() + 400
            while (System.currentTimeMillis() < end) {
                val rep = link.read(200)
                if (rep.isNotEmpty()) parseHid(rep)?.let { last = it }
                if (last != null) break
            }
            last?.let { it to (it.state != State.MOTION) }
        }
        TORREY, DIBAL, DIGI -> {
            val reqs = requestsOf(protocol)
            val req = reqs[attempt.coerceAtLeast(0) % reqs.size]
            link.read(20)
            if (req.isNotEmpty()) link.write(req)
            val data = collect(link, if (req.isEmpty()) 700 else 500) { b -> b.any { it == 13.toByte() || it == 10.toByte() || it == 3.toByte() } && parseLoose(b, unit) != null }
            parseLoose(data, unit, decimals, if (protocol == DIBAL) 3 else 0)
        }
        else -> {
            link.write(byteArrayOf('W'.code.toByte()))
            val r = collect(link, 500) { b -> b.contains(13) && (b.contains(STX) || b.size >= 6) }
            parseToledo(r, unit, decimals)?.let { it to (it.state != State.MOTION) }
        }
    }

    /**
     * Decide si el peso está quieto cuando la báscula no lo dice: el mismo peso (±2 milésimas) tres veces seguidas.
     * Lo que la báscula sí dice (estable / moviéndose) se respeta.
     */
    class Steady {
        private val last = ArrayDeque<Double>()
        fun feed(r: Reading, said: Boolean?): Reading {
            last.addLast(r.weight); while (last.size > 3) last.removeFirst()
            if (said != null || r.state != State.STABLE) return r
            val still = last.size == 3 && last.max() - last.min() <= 0.002
            return if (still) r else r.copy(state = State.MOTION)
        }
        fun reset() = last.clear()
    }

    /** Una forma de hablar con la báscula que respondió: tipo, velocidad y formato. */
    data class Found(val protocol: String, val baud: Int, val format: String)

    /**
     * Orden en que se prueba al "Detectar sola": lo más común primero. Las marcas nuevas (Torrey, Mettler, Dibal, Digi)
     * solo con su forma de fábrica (9600, 8N1) para que la búsqueda no tarde demasiado.
     */
    fun detectPlan(): List<Found> = buildList {
        add(Found(TOLEDO, 9600, "7E1")); add(Found(CAS, 9600, "8N1")); add(Found(CONT, 9600, "8N1"))
        add(Found(TORREY, 9600, "8N1")); add(Found(METTLER, 9600, "8N1")); add(Found(DIBAL, 9600, "8N1")); add(Found(DIGI, 9600, "8N1"))
        for (b in listOf(9600, 4800, 2400, 19200)) for (f in formats) for (p in listOf(TOLEDO, CAS, CONT)) {
            val x = Found(p, b, f)
            if (x !in this) add(x)
        }
    }

    /** Por la red no hay velocidad ni formato: solo se prueba cada idioma. */
    fun detectPlanNet(): List<Found> = listOf(TOLEDO, CAS, CONT, TORREY, METTLER, DIBAL, DIGI).map { Found(it, 9600, "8N1") }

    /**
     * Prueba cada forma hasta que la báscula responde. [open] abre el puerto con esa velocidad y formato
     * (o lanza un error si no se puede); [progress] dice qué se está probando.
     */
    fun detect(
        open: (baud: Int, format: String) -> Link, unit: String, plan: List<Found> = detectPlan(),
        progress: (Found, Int, Int) -> Unit = { _, _, _ -> },
    ): Found? {
        plan.forEachIndexed { i, f ->
            progress(f, i + 1, plan.size)
            val ok = runCatching { open(f.baud, f.format).use { link -> (0..1).any { poll(link, f.protocol, unit, attempt = it) != null } } }.getOrDefault(false)
            if (ok) return f
        }
        return null
    }

    /** El peso en la unidad del producto (lb, kg u oz), con tres decimales. */
    fun inUnit(r: Reading, productUnit: String): Double {
        val w = if (r.unit == "g") r.weight / 1000.0 else r.weight
        val from = if (r.unit == "g") "kg" else r.unit
        return Scale.round3(Scale.convert(w, from, productUnit))
    }
}
