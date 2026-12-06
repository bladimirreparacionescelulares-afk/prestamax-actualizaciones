package com.vitrinapos.data

import kotlin.math.abs
import kotlin.math.pow

/**
 * Báscula conectada a la caja (fase 2): la caja le pide el peso por el puerto serie (o USB) y lo lee.
 * Entiende los tres "idiomas" más comunes de las básculas de mostrador:
 *  - Toledo / NCR 8217: se manda "W" y responde <STX>peso<CR> (o "?" + estado si se mueve). Lo copian CAS, Torrey,
 *    los escáneres con báscula y muchas más; también responde así el protocolo NCI ("0002.35LB" + "S00").
 *  - CAS ECR: ENQ → ACK, DC1 → trama con S (estable) / U (moviéndose), el peso y la unidad.
 *  - Envío continuo: la báscula manda el peso todo el tiempo ("ST,GS,+0002.350lb", "US,..." o solo "2.350 lb").
 * Aquí está todo lo que no depende del equipo (para probarlo con un simulador); el puerto lo pone cada sistema.
 */
object LiveScale {
    const val TOLEDO = "TOLEDO"
    const val CAS = "CAS"
    const val CONT = "CONT"
    val protocols = listOf(TOLEDO, CAS, CONT)
    val bauds = listOf(2400, 4800, 9600, 19200)
    /** Bits de datos, paridad y bits de parada: 7E1 (Toledo) u 8N1 (casi todas las demás). */
    val formats = listOf("7E1", "8N1")

    fun protocolName(p: String) = when (p) { CAS -> "CAS ECR"; CONT -> "Envío continuo"; else -> "Toledo / NCR 8217" }
    fun shortName(p: String) = when (p) { CAS -> "CAS ECR"; CONT -> "Continuo"; else -> "Toledo 8217" }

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

    /** Una pregunta a la báscula (o un vistazo a lo que manda sola). Null = no respondió o no se entendió. */
    fun poll(link: Link, protocol: String, unit: String, decimals: Int = 0): Pair<Reading, Boolean?>? = when (protocol) {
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

    /** Orden en que se prueba al "Detectar sola": lo más común primero. */
    fun detectPlan(): List<Found> = buildList {
        add(Found(TOLEDO, 9600, "7E1")); add(Found(CAS, 9600, "8N1")); add(Found(CONT, 9600, "8N1"))
        for (b in listOf(9600, 4800, 2400, 19200)) for (f in formats) for (p in protocols) {
            val x = Found(p, b, f)
            if (x !in this) add(x)
        }
    }

    /**
     * Prueba cada forma hasta que la báscula responde. [open] abre el puerto con esa velocidad y formato
     * (o lanza un error si no se puede); [progress] dice qué se está probando.
     */
    fun detect(open: (baud: Int, format: String) -> Link, unit: String, progress: (Found, Int, Int) -> Unit = { _, _, _ -> }): Found? {
        val plan = detectPlan()
        plan.forEachIndexed { i, f ->
            progress(f, i + 1, plan.size)
            val ok = runCatching { open(f.baud, f.format).use { link -> (1..2).any { poll(link, f.protocol, unit) != null } } }.getOrDefault(false)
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
