package com.vitrinapos.data

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

/**
 * Reportes → Promociones (74, la maqueta aprobada): "Lo que rebajaron las promociones". Cuánto le rebajó al cliente cada
 * promoción en el periodo (lo anotado en promoUse.amount al cobrar), cuántas ventas la usaron, lo vendido en esas ventas y
 * su ganancia. Las cuentas están aquí (sin base de datos ni pantallas); las filas las trae [promoReport].
 *
 * Reglas:
 * - Cuentan las ventas del periodo (por la fecha de la venta) que usaron alguna promoción. Las anuladas no cuentan.
 * - Las devoluciones de esas ventas (de cuando sea) restan: lo rebajado baja en la misma proporción en que se devolvió lo
 *   que llevaba promoción (si devuelven 1 de 3 maltas del 3x2, lo rebajado baja un tercio). Lo vendido y la ganancia
 *   restan lo devuelto, como en Reportes. Una venta con todo lo de promoción devuelto ya no cuenta.
 * - Sucursal: la de la venta. Área (negocios con áreas): la parte de cada venta que es de esa área.
 */
object PromoReport {

    /** Los periodos de arriba: Hoy · 7 días · Este mes · Mes pasado · Elegir fechas. */
    enum class Period(val label: String) { TODAY("Hoy"), WEEK("7 días"), MONTH("Este mes"), LAST_MONTH("Mes pasado"), CUSTOM("Elegir fechas") }

    /**
     * Desde y hasta (sin incluir) del periodo, en la hora del negocio ([tz]). En [Period.CUSTOM], de [from] a [to] (los dos
     * días completos; si vienen al revés se acomodan).
     */
    fun range(p: Period, now: Long, tz: TimeZone = TimeZone.currentSystemDefault(), from: LocalDate? = null, to: LocalDate? = null): Pair<Long, Long> {
        val today = kotlinx.datetime.Instant.fromEpochMilliseconds(now).toLocalDateTime(tz).date
        fun ms(d: LocalDate) = d.atStartOfDayIn(tz).toEpochMilliseconds()
        val month = LocalDate(today.year, today.monthNumber, 1)
        return when (p) {
            Period.TODAY -> ms(today) to ms(today.plus(1, DateTimeUnit.DAY))
            Period.WEEK -> ms(today.minus(6, DateTimeUnit.DAY)) to ms(today.plus(1, DateTimeUnit.DAY))
            Period.MONTH -> ms(month) to ms(today.plus(1, DateTimeUnit.DAY))
            Period.LAST_MONTH -> ms(month.minus(1, DateTimeUnit.MONTH)) to ms(month)
            Period.CUSTOM -> {
                val a = from ?: today; val b = to ?: a
                val (lo, hi) = if (a <= b) a to b else b to a
                ms(lo) to ms(hi.plus(1, DateTimeUnit.DAY))
            }
        }
    }

    private val months = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")

    /** Cómo se llama el periodo en el título del celular y en el Excel: "Este mes", "Mes pasado" o "12 dic – 20 dic". */
    fun periodTitle(p: Period, from: LocalDate? = null, to: LocalDate? = null): String = when (p) {
        Period.CUSTOM -> {
            val a = from ?: return p.label; val b = to ?: a
            val (lo, hi) = if (a <= b) a to b else b to a
            fun d(x: LocalDate) = "${x.dayOfMonth} ${months[x.monthNumber - 1]}"
            if (lo == hi) d(lo) else "${d(lo)} – ${d(hi)}"
        }
        else -> p.label
    }

    /** El letrero corto del tipo: "Combo", "3x2", "% menos", "2da a %", "Cupón" o "Por horario". */
    fun chip(kind: String, buy: Int = 0, pay: Int = 0): String = when (kind) {
        Promotions.XY -> if (buy > 0 && pay >= 0) "${buy}x$pay" else "Lleva y paga"
        Promotions.COMBO -> "Combo"
        Promotions.CATEGORY -> "% menos"
        Promotions.SECOND -> "2da a %"
        Promotions.COUPON -> "Cupón"
        Promotions.HOURS -> "Por horario"
        else -> kind
    }

    /** Una venta del periodo que usó alguna promoción, con sus devoluciones (montos en centavos). */
    data class SaleInfo(
        val id: Long,
        val number: Long = id,
        val createdAt: Long = 0,
        val branchId: Long = 1,
        val total: Long,
        val tax: Long = 0,
        val cost: Long = 0,
        /** Lo pagado con tarjetas de regalo de monto (ya se contó cuando se vendió la tarjeta). */
        val giftPaid: Long = 0,
        val returned: Long = 0,
        val returnedTax: Long = 0,
        val returnedCost: Long = 0,
        /** Lo cobrado en las líneas con promoción y lo devuelto de esas líneas (para restar lo rebajado). */
        val promoAmount: Long = 0,
        val promoReturned: Long = 0,
        val clientName: String = "",
    )

    /** Cada vez que una venta usó una promoción y cuánto rebajó (promoUse). */
    data class Use(val promoId: Long, val saleId: Long, val amount: Long)

    /** Lo de la promoción que sale en el reporte. */
    data class PromoInfo(val id: Long, val name: String, val kind: String, val chip: String)

    /** Una fila de la tabla: la promoción, las veces (ventas), lo rebajado y lo vendido en esas ventas. */
    data class Row(val promoId: Long, val name: String, val kind: String, val chip: String, val times: Int, val saved: Long, val sold: Long, val saleIds: List<Long>)

    /** Una venta en la lista de una promoción (o en el Excel). */
    data class SaleLine(val saleId: Long, val number: Long, val createdAt: Long, val clientName: String, val saved: Long, val sold: Long, val promos: List<Long>)

    data class Result(val saved: Long, val sales: Int, val sold: Long, val profit: Long, val rows: List<Row>, val saleLines: List<SaleLine>) {
        val maxSaved: Long get() = rows.maxOfOrNull { it.saved } ?: 0
        fun row(promoId: Long): Row? = rows.firstOrNull { it.promoId == promoId }
        companion object { val EMPTY = Result(0, 0, 0, 0, emptyList(), emptyList()) }
    }

    /** Lo que queda de la venta después de las devoluciones (0 a 1): lo de promoción que no se devolvió. */
    fun kept(s: SaleInfo): Double {
        val k = when {
            s.promoAmount > 0 -> 1.0 - s.promoReturned.toDouble() / s.promoAmount
            s.total > 0 -> 1.0 - s.returned.toDouble() / s.total
            else -> 1.0
        }
        return k.coerceIn(0.0, 1.0)
    }

    /**
     * El reporte: [uses] de las ventas [sales] (las del periodo, sin anuladas). [branch]: solo esa sucursal (null = todas).
     * [share]: con un área elegida, la parte de cada venta que es de esa área (las que no están no cuentan).
     */
    fun build(uses: List<Use>, sales: List<SaleInfo>, promos: Map<Long, PromoInfo>, branch: Long? = null, share: Map<Long, Double>? = null): Result {
        val byId = sales.associateBy { it.id }
        data class Net(val s: SaleInfo, val f: Double, val sold: Long, val profit: Long)
        val net = HashMap<Long, Net>()
        for (s in sales) {
            if (branch != null && s.branchId != branch) continue
            val part = if (share == null) 1.0 else share[s.id] ?: continue
            if (part <= 0) continue
            val k = kept(s)
            if (k <= 0) continue
            val sold = Math.round((s.total - s.giftPaid - s.returned) * part).coerceAtLeast(0)
            val profit = Math.round(((s.total - s.tax - s.cost) - (s.returned - s.returnedTax - s.returnedCost)) * part)
            net[s.id] = Net(s, k * part, sold, profit)
        }
        val saved = HashMap<Long, Long>()       // por promoción
        val saleIds = HashMap<Long, LinkedHashSet<Long>>()
        val savedBySale = HashMap<Long, Long>()
        val promosBySale = HashMap<Long, LinkedHashSet<Long>>()
        for (u in uses) {
            val n = net[u.saleId] ?: continue
            if (byId[u.saleId] == null) continue
            val a = Math.round(u.amount * n.f)
            saved[u.promoId] = (saved[u.promoId] ?: 0) + a
            saleIds.getOrPut(u.promoId) { LinkedHashSet() } += u.saleId
            savedBySale[u.saleId] = (savedBySale[u.saleId] ?: 0) + a
            promosBySale.getOrPut(u.saleId) { LinkedHashSet() } += u.promoId
        }
        val used = net.filterKeys { it in promosBySale }
        val rows = saleIds.map { (pid, ids) ->
            val info = promos[pid] ?: PromoInfo(pid, "Promoción #$pid", "", "")
            Row(pid, info.name, info.kind, info.chip, ids.size, saved[pid] ?: 0, ids.sumOf { used[it]?.sold ?: 0 }, ids.sortedByDescending { used[it]?.s?.createdAt ?: 0 })
        }.sortedWith(compareByDescending<Row> { it.saved }.thenBy { it.name })
        val lines = used.values.sortedByDescending { it.s.createdAt }.map {
            SaleLine(it.s.id, it.s.number, it.s.createdAt, it.s.clientName, savedBySale[it.s.id] ?: 0, it.sold, promosBySale[it.s.id].orEmpty().toList())
        }
        return Result(savedBySale.values.sum(), used.size, used.values.sumOf { it.sold }, used.values.sumOf { it.profit }, rows, lines)
    }

    // ---------------- La lista de Promociones ----------------

    /** La línea de cada tarjeta en Catálogo → Promociones: "Usada 48 veces · rebajó RD$1,042 este mes" (null si no se usó). */
    fun monthLine(times: Int, saved: Long, sym: String): Pair<String, String>? {
        if (times <= 0) return null
        return "Usada ${if (times == 1) "1 vez" else "$times veces"} · " to "rebajó ${Money.whole(Math.round(saved / 100.0) * 100, sym)}"
    }

    // ---------------- Excel ----------------

    val NUMERIC = setOf(2, 3, 4)

    private fun n(c: Long) = String.format(java.util.Locale.US, "%.2f", c / 100.0)

    /** Las hojas del Excel: el resumen con la tabla y las ventas (cada una con sus promociones). */
    fun sheets(r: Result, period: String, business: String, date: (Long) -> String): List<Pair<String, List<List<String>>>> {
        val names = r.rows.associate { it.promoId to it.name }
        val resumen = listOf(
            listOf("Lo que rebajaron las promociones · $period", "", "", "", ""),
            listOf(business, "", "", "", ""),
            listOf("Rebajado en total", "", n(r.saved)),
            listOf("Ventas con promoción", "", r.sales.toString()),
            listOf("Vendido con promoción", "", n(r.sold)),
            listOf("Ganancia de esas ventas", "", n(r.profit)),
            emptyList(),
            listOf("Promoción", "Tipo", "Veces", "Rebajado", "Vendido con ella"),
        ) + r.rows.map { listOf(it.name, it.chip, it.times.toString(), n(it.saved), n(it.sold)) }
        val ventas = listOf(listOf("Venta", "Fecha", "Cliente", "Rebajado", "Vendido", "Promociones")) +
            r.saleLines.map { listOf(saleLabel(it.number), date(it.createdAt), it.clientName, n(it.saved), n(it.sold), it.promos.joinToString(" + ") { p -> names[p] ?: "#$p" }) }
        return listOf("Promociones" to resumen, "Ventas" to ventas)
    }

    /** "Venta #12" (o "Venta pendiente P3" si todavía no tiene número). */
    fun saleLabel(number: Long) = if (number < 0) "Venta pendiente P${-number}" else "Venta #$number"

    fun fileName(period: String, today: String) = "Promociones · ${period.replace("/", "-")} $today.xlsx"
}
