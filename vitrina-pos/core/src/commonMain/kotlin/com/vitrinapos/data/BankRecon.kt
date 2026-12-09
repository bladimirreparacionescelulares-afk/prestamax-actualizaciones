package com.vitrinapos.data

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable

/**
 * Caja y bancos (Fase 2): cuadrar un banco con su estado de cuenta.
 *
 * El archivo del banco (Excel o CSV) se lee en el equipo: no se sube completo a ningún lado. Se buscan solas las
 * columnas (fecha, descripción, débito y crédito o monto, referencia y balance) y, si no se reconocen, se eligen a mano.
 * Cada fila del banco se empareja con un movimiento de Vitrina por el monto, la fecha (hasta 3 días de diferencia) y,
 * si coincide, la referencia. Al terminar el cuadre solo se guardan esas filas.
 */

/** Qué es cada columna del estado de cuenta. Popular, Banreservas y BHD los exportan con nombres distintos. */
enum class StatementField(val label: String, val keys: List<String>) {
    DATE("Fecha", listOf("fecha", "fecha posteo", "fecha de posteo", "fecha transaccion", "fecha de transaccion", "fecha valor", "fecha efectiva", "fecha operacion", "date", "dia")),
    TEXT("Descripción", listOf("descripcion", "descripcion corta", "concepto", "detalle", "transaccion", "description", "narrativa", "comentario", "beneficiario", "movimiento")),
    DEBIT("Débito (sale)", listOf("debito", "debitos", "retiro", "retiros", "cargo", "cargos", "debe", "debit", "salida", "salidas", "monto debito")),
    CREDIT("Crédito (entra)", listOf("credito", "creditos", "deposito", "depositos", "abono", "abonos", "haber", "credit", "entrada", "entradas", "monto credito")),
    AMOUNT("Monto (+ entra, − sale)", listOf("monto", "importe", "valor", "amount", "monto transaccion", "monto rd$", "monto (rd$)")),
    REF("Referencia", listOf("referencia", "ref", "no. referencia", "numero de referencia", "no. de referencia", "documento", "no. documento", "num. documento", "serial", "comprobante", "numero", "no.")),
    BALANCE("Balance", listOf("balance", "saldo", "balance disponible", "saldo disponible", "balance contable", "saldo final")),
    TYPE("Tipo (débito o crédito)", listOf("tipo", "tipo transaccion", "tipo de transaccion", "d/c", "db/cr", "naturaleza")),
    IGNORE("No usar", emptyList());
}

/** Una fila del estado de cuenta ya leída: [amount] + entra, − sale (en centavos); [date] el inicio del día. */
data class StatementLine(val row: Int, val date: Long, val text: String, val amount: Long, val ref: String, val balance: Long?)

/** El estado de cuenta leído: dónde empieza (fila del encabezado), qué es cada columna y sus filas. */
data class Statement(
    val header: Int, val map: List<StatementField?>, val lines: List<StatementLine>, val dayFirst: Boolean,
    /** El balance que da el banco al final (si trae la columna). */
    val closing: Long?,
) {
    val from get() = lines.minOfOrNull { it.date }
    val to get() = lines.maxOfOrNull { it.date }
    /** Se reconoció lo necesario: la fecha y el monto (o débito y crédito). */
    val usable get() = StatementField.DATE in map && (StatementField.AMOUNT in map || StatementField.DEBIT in map || StatementField.CREDIT in map)
}

/** Una fila del cuadre que se guarda: lo que dijo el banco, cómo quedó y con qué movimiento de Vitrina coincidió. */
@Serializable
data class ReconRow(val date: Long, val text: String, val amount: Long, val ref: String = "", val status: String, val moveId: Long? = null)

/** Cómo quedó cada fila al emparejar: el banco y Vitrina, o solo uno de los dos. */
data class ReconMatch(val line: StatementLine?, val move: com.vitrinapos.db.BankMove?, val status: String) {
    val date get() = line?.date ?: move?.createdAt ?: 0L
    val amount get() = line?.amount ?: move?.amount ?: 0L
}

object BankReconcile {
    const val MATCH = "COINCIDE"
    const val ONLY_BANK = "SOLO_BANCO"
    const val ONLY_APP = "NO_ESTA"
    /** Días de diferencia que se aceptan entre la fecha del banco y la de Vitrina. */
    const val DAYS = 3

    fun statusLabel(s: String) = when (s) { MATCH -> "Coincide"; ONLY_BANK -> "Solo en el banco"; ONLY_APP -> "No está en el banco"; else -> s }

    private fun norm(s: String) = java.text.Normalizer.normalize(s.trim().lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "").replace(Regex("\\s+"), " ").trim(' ', ':', '.', '*', '_')

    /** La columna que corresponde a cada encabezado (null = no se reconoció). Cada campo, una sola vez. */
    fun guess(header: List<String>): List<StatementField?> {
        val used = HashSet<StatementField>()
        val fields = StatementField.entries.filter { it != StatementField.IGNORE }
        val out = header.map { h ->
            val n = norm(h)
            fields.firstOrNull { f -> f !in used && f.keys.any { it == n } }?.also { used += it }
        }.toMutableList()
        // Lo que no fue exacto: por lo que contiene (en este orden, "Fecha valor" es fecha y "Monto débito" es débito).
        val order = listOf(StatementField.DATE, StatementField.BALANCE, StatementField.DEBIT, StatementField.CREDIT, StatementField.AMOUNT,
            StatementField.REF, StatementField.TYPE, StatementField.TEXT)
        header.forEachIndexed { i, h ->
            if (out[i] != null) return@forEachIndexed
            val n = norm(h)
            if (n.isEmpty()) return@forEachIndexed
            out[i] = order.firstOrNull { f -> f !in used && f.keys.any { k -> k.length >= 3 && n.contains(k) } }?.also { used += it }
        }
        return out
    }

    /** La fila del encabezado: entre las primeras 25, la que más columnas reconoce (con la fecha y algún monto). */
    fun findHeader(rows: List<List<String>>): Int {
        var best = -1; var score = 0
        rows.take(25).forEachIndexed { i, r ->
            val g = guess(r)
            val ok = StatementField.DATE in g && (StatementField.AMOUNT in g || StatementField.DEBIT in g || StatementField.CREDIT in g)
            val s = g.count { it != null } + if (ok) 10 else 0
            if (s > score) { score = s; best = i }
        }
        return if (score >= 10) best else -1
    }

    /** "1,950.00", "1.950,00", "(150.00)", "150.00-", "RD$ -25,000" → centavos. */
    fun money(raw: String): Long? {
        var t = raw.trim().replace("RD$", "", true).replace("US$", "", true).replace("DOP", "", true).replace("$", "")
            .replace(" ", "").replace(" ", "")
        if (t.isEmpty() || t == "-" || t == "—") return null
        var neg = false
        if (t.startsWith("(") && t.endsWith(")")) { neg = true; t = t.substring(1, t.length - 1) }
        if (t.endsWith("-")) { neg = !neg; t = t.dropLast(1) }
        if (t.startsWith("-")) { neg = !neg; t = t.drop(1) }
        if (t.startsWith("+")) t = t.drop(1)
        if (t.isEmpty() || t.any { !it.isDigit() && it != '.' && it != ',' }) return null
        val dots = t.count { it == '.' }; val commas = t.count { it == ',' }
        val dec: Char? = when {
            dots > 0 && commas > 0 -> if (t.lastIndexOf('.') > t.lastIndexOf(',')) '.' else ','
            commas == 1 && t.length - t.lastIndexOf(',') - 1 in 1..2 -> ','
            commas > 0 -> null
            dots == 1 -> '.'
            else -> null
        }
        val clean = buildString {
            t.forEachIndexed { i, c ->
                when {
                    c.isDigit() -> append(c)
                    dec != null && c == dec && i == t.lastIndexOf(dec) -> append('.')
                }
            }
        }
        val v = clean.toBigDecimalOrNull() ?: return null
        val cents = v.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
        return if (neg) -cents else cents
    }

    private val months = mapOf(
        "ene" to 1, "jan" to 1, "feb" to 2, "mar" to 3, "abr" to 4, "apr" to 4, "may" to 5, "jun" to 6, "jul" to 7, "ago" to 8, "aug" to 8,
        "sep" to 9, "set" to 9, "oct" to 10, "nov" to 11, "dic" to 12, "dec" to 12,
    )

    /** Las tres partes numéricas de "08/12/2026" (o null). */
    private fun parts(raw: String): List<Int>? {
        val t = raw.trim().substringBefore(' ').substringBefore('T')
        val p = t.split('/', '-', '.')
        if (p.size != 3 || p.any { it.isEmpty() || !it.all(Char::isDigit) }) return null
        return p.map { it.toInt() }
    }

    /** ¿El día va primero (08/12/2026 = 8 de diciembre)? Lo dice una fecha con el primer número mayor que 12; si no, sí (así lo usan los bancos de aquí). */
    fun dayFirst(values: List<String>): Boolean {
        val ps = values.mapNotNull { parts(it) }.filter { it[0] < 1000 }
        if (ps.any { it[0] > 12 }) return true
        if (ps.any { it[1] > 12 }) return false
        return true
    }

    /** Una fecha del banco: 08/12/2026, 8-12-26, 2026-12-08, 08-dic-2026, 8 dic 2026 o el número de fecha de Excel. */
    fun date(raw: String, dayFirst: Boolean = true): LocalDate? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        // Número de fecha de Excel (días desde 1899-12-30).
        t.toDoubleOrNull()?.let { d ->
            if (d in 20_000.0..80_000.0) return LocalDate(1899, 12, 30).plus(DatePeriod(days = d.toInt()))
            return null
        }
        parts(t)?.let { p ->
            return runCatching {
                when {
                    p[0] >= 1000 -> LocalDate(p[0], p[1], p[2])
                    else -> {
                        val y = if (p[2] < 100) 2000 + p[2] else p[2]
                        if (dayFirst) LocalDate(y, p[1], p[0]) else LocalDate(y, p[0], p[1])
                    }
                }
            }.getOrNull()
        }
        // Con el mes en letras: "08-dic-2026", "8 dic. 2026", "Dec 8, 2026".
        val words = norm(t).replace(',', ' ').split(' ', '-', '/', '.').filter { it.isNotEmpty() }
        if (words.size >= 3) {
            val mi = words.indexOfFirst { w -> w.length >= 3 && months.containsKey(w.take(3)) && w.any { !it.isDigit() } }
            if (mi >= 0) {
                val m = months.getValue(words[mi].take(3))
                val nums = words.filterIndexed { i, _ -> i != mi }.mapNotNull { it.toIntOrNull() }
                if (nums.size >= 2) {
                    val (d, y0) = if (nums[0] > 31) nums[1] to nums[0] else nums[0] to nums[1]
                    val y = if (y0 < 100) 2000 + y0 else y0
                    return runCatching { LocalDate(y, m, d) }.getOrNull()
                }
            }
        }
        return null
    }

    private fun isDebitType(s: String): Boolean? {
        val n = norm(s)
        if (n.isEmpty()) return null
        if (n.startsWith("db") || n.startsWith("deb") || n.startsWith("d") && n.length == 1 || n.contains("cargo") || n.contains("retiro")) return true
        if (n.startsWith("cr") || n.startsWith("cred") || n.startsWith("c") && n.length == 1 || n.contains("deposito") || n.contains("abono")) return false
        return null
    }

    /** Lee el estado de cuenta. Con [map] y [header] usa esas columnas (las que eligió la persona); si no, las busca solas. */
    fun read(rows: List<List<String>>, header: Int? = null, map: List<StatementField?>? = null): Statement {
        val h = header ?: findHeader(rows)
        val m = map ?: (if (h >= 0) guess(rows[h]) else List(rows.maxOfOrNull { it.size } ?: 0) { null })
        fun col(f: StatementField) = m.indexOf(f).takeIf { it >= 0 }
        val cDate = col(StatementField.DATE); val cText = col(StatementField.TEXT); val cDebit = col(StatementField.DEBIT); val cCredit = col(StatementField.CREDIT)
        val cAmount = col(StatementField.AMOUNT); val cRef = col(StatementField.REF); val cBal = col(StatementField.BALANCE); val cType = col(StatementField.TYPE)
        val body = rows.drop(h + 1)
        val df = dayFirst(body.mapNotNull { r -> cDate?.let { r.getOrNull(it) } })
        val lines = mutableListOf<StatementLine>()
        if (cDate != null && (cAmount != null || cDebit != null || cCredit != null)) body.forEachIndexed { i, r ->
            val d = date(r.getOrNull(cDate).orEmpty(), df) ?: return@forEachIndexed
            val amount: Long = if (cAmount != null) {
                val a = money(r.getOrNull(cAmount).orEmpty()) ?: return@forEachIndexed
                when (cType?.let { isDebitType(r.getOrNull(it).orEmpty()) }) { true -> -kotlin.math.abs(a); false -> kotlin.math.abs(a); null -> a }
            } else {
                val debit = cDebit?.let { money(r.getOrNull(it).orEmpty()) }?.let { kotlin.math.abs(it) } ?: 0L
                val credit = cCredit?.let { money(r.getOrNull(it).orEmpty()) }?.let { kotlin.math.abs(it) } ?: 0L
                credit - debit
            }
            if (amount == 0L) return@forEachIndexed
            val text = listOfNotNull(cText?.let { r.getOrNull(it) }).joinToString(" ").trim()
            val ref = cRef?.let { r.getOrNull(it) }.orEmpty().trim()
            lines += StatementLine(h + 2 + i, Time.startOfDay(d), text.take(120), amount, ref.take(40), cBal?.let { money(r.getOrNull(it).orEmpty()) })
        }
        // El balance final: el de la fila más nueva (unos bancos ponen lo más nuevo arriba y otros abajo).
        val newestFirst = lines.size > 1 && lines.first().date > lines.last().date
        val closing = (if (newestFirst) lines.firstOrNull() else lines.lastOrNull())?.balance
        return Statement(h, m, lines.sortedWith(compareBy({ it.date }, { if (newestFirst) -it.row else it.row })), df, closing)
    }

    private fun digits(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()

    /** ¿La referencia del movimiento sale en la fila del banco? (Solo referencias de 3 o más letras o números.) */
    fun sameRef(line: StatementLine, ref: String): Boolean {
        val r = digits(ref)
        if (r.length < 3) return false
        return digits(line.ref).let { it.isNotEmpty() && (it == r || it.endsWith(r) || r.endsWith(it) && it.length >= 4) } || digits(line.text).contains(r)
    }

    /**
     * Empareja las filas del banco con los movimientos de Vitrina: mismo monto, hasta 3 días de diferencia y, si la hay, la
     * misma referencia (primero las que tienen referencia, después la fecha más cercana). [refOf] da la referencia de cada movimiento.
     * Los movimientos de Vitrina que no salieron en el banco solo cuentan si son de las fechas del estado de cuenta.
     */
    fun match(lines: List<StatementLine>, moves: List<com.vitrinapos.db.BankMove>, refOf: (com.vitrinapos.db.BankMove) -> String = { it.doc }): List<ReconMatch> {
        val free = moves.toMutableList()
        val pairs = HashMap<StatementLine, com.vitrinapos.db.BankMove>()
        val day = 86_400_000L
        fun near(l: StatementLine, m: com.vitrinapos.db.BankMove) = m.amount == l.amount && kotlin.math.abs(Time.startOfDay(m.createdAt) - l.date) <= DAYS * day + 3_600_000L
        // 1) Con la misma referencia.
        for (l in lines) {
            val m = free.filter { near(l, it) && sameRef(l, refOf(it)) }.minByOrNull { kotlin.math.abs(Time.startOfDay(it.createdAt) - l.date) } ?: continue
            pairs[l] = m; free -= m
        }
        // 2) Por la fecha más cercana.
        for (l in lines) {
            if (l in pairs) continue
            val m = free.filter { near(l, it) }.minWithOrNull(compareBy({ kotlin.math.abs(Time.startOfDay(it.createdAt) - l.date) }, { it.createdAt })) ?: continue
            pairs[l] = m; free -= m
        }
        val from = lines.minOfOrNull { it.date } ?: 0L
        val to = (lines.maxOfOrNull { it.date } ?: 0L) + day
        val out = lines.map { l -> pairs[l]?.let { ReconMatch(l, it, MATCH) } ?: ReconMatch(l, null, ONLY_BANK) } +
            free.filter { it.createdAt in from until to }.map { ReconMatch(null, it, ONLY_APP) }
        return out.sortedWith(compareByDescending<ReconMatch> { it.date }.thenBy { it.line?.row ?: Int.MAX_VALUE })
    }

    /** Las filas que se guardan al terminar el cuadre (sin el archivo). */
    fun rows(list: List<ReconMatch>): List<ReconRow> = list.map { r ->
        ReconRow(r.date, r.line?.text ?: r.move?.note.orEmpty(), r.amount, r.line?.ref.orEmpty(), r.status, r.move?.id)
    }
}
