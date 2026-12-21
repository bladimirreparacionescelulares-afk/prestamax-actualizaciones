package com.vitrinapos.data

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * Reportes de súper (Reportes → Resumen · Por hora · Por cajero · Por categoría · No se mueven): las cuentas, sin base de
 * datos, para poder probarlas. Los montos en centavos. Lo lee [superReport] y lo pinta ui/screens/SuperReportScreens.kt.
 */
object SuperReports {
    const val DAY = 86_400_000L

    /** Una caja atiende más o menos un cliente por minuto: con más de 60 clientes en la hora pico hace falta otra caja. */
    const val CLIENTS_PER_REGISTER = 60

    /** Las horas de alrededor de la pico que venden al menos esta parte de ella son "las de más trabajo". */
    const val BUSY_SHARE = 0.7

    /** Una categoría que deja menos de este por ciento de lo vendido "deja poco". */
    const val LOW_PCT = 10

    /** Los días de "No se mueven" (30, 60 o 90) y el que sale de primero (y en el Resumen). */
    val STALE_DAYS = listOf(30, 60, 90)
    const val STALE_DEFAULT = 60

    // ---------------- Por hora ----------------

    /** Una venta para el reporte por hora: cuándo fue y cuánto se vendió. */
    data class SalePoint(val at: Long, val amount: Long)

    /** Lo de una hora del día ([hour] de 0 a 23): el promedio por día (lo vendido y los clientes) y lo de todo el periodo. */
    data class HourRow(val hour: Int, val amount: Long, val clients: Int, val avgAmount: Long, val avgClients: Double)

    /**
     * Las horas del periodo: [rows] de la primera hora con ventas a la última (las de en medio sin ventas en cero),
     * [days] los días que se vendió (el promedio es por esos días: un domingo cerrado no baja el promedio), la hora pico,
     * la más floja (de las que tuvieron ventas) y las de más trabajo alrededor de la pico ([busyFrom] a [busyTo], la hora
     * en que terminan) con cuántas cajas abrir.
     */
    data class Hours(
        val rows: List<HourRow>, val days: Int, val peak: HourRow?, val slow: HourRow?, val busyFrom: Int, val busyTo: Int, val registers: Int,
    )

    /** Agrupa las ventas por la hora en que se hicieron, en la zona horaria del negocio ([tz]; la del equipo, como [Time]). */
    fun byHour(points: List<SalePoint>, tz: TimeZone = TimeZone.currentSystemDefault()): Hours {
        if (points.isEmpty()) return Hours(emptyList(), 0, null, null, 0, 0, 0)
        val amount = LongArray(24)
        val clients = IntArray(24)
        val days = HashSet<kotlinx.datetime.LocalDate>()
        for (p in points) {
            val t = Instant.fromEpochMilliseconds(p.at).toLocalDateTime(tz)
            amount[t.hour] += p.amount
            clients[t.hour]++
            days += t.date
        }
        val n = days.size.coerceAtLeast(1)
        val used = (0 until 24).filter { clients[it] > 0 }
        val rows = (used.first()..used.last()).map { h ->
            HourRow(h, amount[h], clients[h], (amount[h].toDouble() / n).roundToLong(), clients[h].toDouble() / n)
        }
        val peak = rows.maxWith(compareBy<HourRow> { it.avgAmount }.thenBy { it.clients })
        val slow = rows.filter { it.clients > 0 }.minWith(compareBy<HourRow> { it.avgAmount }.thenBy { it.clients })
        // Las horas seguidas alrededor de la pico que venden casi como ella.
        val i = rows.indexOf(peak)
        var a = i
        var b = i
        val bar = peak.avgAmount * BUSY_SHARE
        while (a > 0 && rows[a - 1].avgAmount >= bar) a--
        while (b < rows.size - 1 && rows[b + 1].avgAmount >= bar) b++
        val registers = ceil(peak.avgClients / CLIENTS_PER_REGISTER).toInt().coerceAtLeast(1)
        return Hours(rows, days.size, peak, slow, rows[a].hour, rows[b].hour + 1, registers)
    }

    /** La hora en la gráfica: 7, 8 … 12, 1, 2 (de 12 horas, sin a. m. ni p. m.). */
    fun hourLabel(h: Int): String = (h % 12).let { if (it == 0) 12 else it }.toString()

    private fun period(h: Int) = if (h % 24 < 12) "a. m." else "p. m."

    /** "6 a 7 p. m.", "11 a. m. a 12 p. m.", "11 p. m. a 12 a. m.": de la hora [from] a la [to] (la hora en que termina). */
    fun hourRange(from: Int, to: Int): String =
        if (period(from) == period(to)) "${hourLabel(from)} a ${hourLabel(to)} ${period(to)}"
        else "${hourLabel(from)} ${period(from)} a ${hourLabel(to)} ${period(to)}"

    /**
     * El consejo en palabras: "Hora pico: 6 a 7 p. m. (RD$18,400 promedio, 96 clientes). Pon 2 cajas abiertas de 5 a 8 p. m.
     * La hora más floja es 7 a 8 a. m." [money] da formato a un monto. Devuelve el título en negrita y el resto aparte.
     */
    fun tip(h: Hours, money: (Long) -> String): Pair<String, String>? {
        val p = h.peak ?: return null
        val clients = Math.round(p.avgClients)
        val head = "Hora pico: ${hourRange(p.hour, p.hour + 1)}"
        val busy = hourRange(h.busyFrom, h.busyTo)
        // Las horas ya terminan en punto ("p. m."): no se le pone otro.
        val cajas = if (h.registers >= 2) "Pon ${h.registers} cajas abiertas de $busy" else "Con una caja alcanza; la de más trabajo es de $busy"
        val slow = h.slow?.takeIf { it.hour != p.hour }?.let { " La hora más floja es ${hourRange(it.hour, it.hour + 1)}" } ?: ""
        return head to " (${money(p.avgAmount)} promedio, $clients ${if (clients == 1L) "cliente" else "clientes"}). $cajas$slow"
    }

    // ---------------- Por cajero ----------------

    /** Una venta de un cajero (quien cobró): lo vendido y si se anuló. */
    data class CashierSale(val user: String, val amount: Long, val voided: Boolean = false)

    /** Una caja cerrada: quién la cerró, lo que debía haber y lo que contó. */
    data class Closing(val user: String, val expected: Long, val counted: Long)

    /**
     * Lo de un cajero en el periodo: lo vendido y cuántas ventas (sin las anuladas), el ticket promedio, las anuladas, las
     * devoluciones (cuántas y cuánto) y lo que faltó o sobró al cerrar sus cajas ([diff] negativo = faltó; [diffTimes] las
     * veces que no cuadró de [closings] cierres).
     */
    data class CashierRow(
        val name: String, val sold: Long, val sales: Int, val avgTicket: Long, val voids: Int, val returns: Int, val returned: Long,
        val diff: Long, val diffTimes: Int, val closings: Int,
    )

    const val NO_USER = "Sin usuario"

    private fun who(name: String) = name.trim().ifBlank { NO_USER }

    /** Junta las ventas, las devoluciones ([returns]: quién y cuánto) y los cierres de caja por cajero, el que más vendió arriba. */
    fun byCashier(sales: List<CashierSale>, returns: List<Pair<String, Long>>, closings: List<Closing>): List<CashierRow> {
        val names = LinkedHashSet<String>()
        sales.forEach { names += who(it.user) }; returns.forEach { names += who(it.first) }; closings.forEach { names += who(it.user) }
        return names.map { n ->
            val mine = sales.filter { who(it.user) == n }
            val ok = mine.filter { !it.voided }
            val ret = returns.filter { who(it.first) == n }
            val cl = closings.filter { who(it.user) == n }
            val sold = ok.sumOf { it.amount }
            CashierRow(n, sold, ok.size, if (ok.isEmpty()) 0 else sold / ok.size, mine.count { it.voided }, ret.size, ret.sumOf { it.second },
                cl.sumOf { it.counted - it.expected }, cl.count { it.counted != it.expected }, cl.size)
        }.sortedWith(compareByDescending<CashierRow> { it.sold }.thenBy { it.name.lowercase() })
    }

    /** Lo que se ve en "Faltó / sobró en caja": "Cuadró ✓", "−RD$350 (2 veces)", "+RD$20" o "Sin cierres". */
    fun diffText(r: CashierRow, money: (Long) -> String): String = when {
        r.closings == 0 -> "Sin cierres"
        r.diffTimes == 0 -> "Cuadró ✓"
        r.diff == 0L -> "Faltó y sobró (${r.diffTimes} veces)"
        else -> (if (r.diff < 0) "−" else "+") + money(abs(r.diff)) + if (r.diffTimes >= 2) " (${r.diffTimes} veces)" else ""
    }

    // ---------------- Por categoría ----------------

    /** Una venta válida: lo vendido (sin lo pagado con tarjetas de regalo de monto) y lo vendido sin el ITBIS. */
    data class SaleMoney(val id: Long, val sold: Long, val net: Long)

    /** Una línea vendida: su venta, su categoría (null = sin categoría), lo que suma (cantidad × precio) y su costo. */
    data class Line(val saleId: Long, val categoryId: Long?, val gross: Double, val cost: Double, val counted: Boolean = true)

    /**
     * Lo de una categoría: lo vendido, la ganancia y qué parte de lo vendido es ganancia. [best] = de las que más dejan;
     * [low] = deja poco (menos de [LOW_PCT] %).
     */
    data class CategoryRow(val categoryId: Long?, val sold: Long, val profit: Long, val best: Boolean = false, val low: Boolean = false) {
        val pct: Int get() = if (sold <= 0) 0 else Math.round(profit * 100.0 / sold).toInt()
    }

    /**
     * Reparte cada venta entre las categorías de sus líneas según lo que suma cada línea (así el descuento de la venta, el
     * ITBIS y lo pagado con tarjeta de regalo se reparten igual que en los demás reportes). Las líneas con [Line.counted]
     * falso (de otra área) cuentan para repartir pero no salen. Marca las dos que más dejan (una si hay menos de tres) y las
     * que dejan poco. La que más vendió arriba.
     */
    fun byCategory(sales: List<SaleMoney>, lines: List<Line>): List<CategoryRow> {
        val bySale = lines.groupBy { it.saleId }
        val sold = HashMap<Long?, Double>()
        val profit = HashMap<Long?, Double>()
        for (s in sales) {
            val l = bySale[s.id].orEmpty()
            if (l.isEmpty()) continue
            val total = l.sumOf { it.gross }
            for (line in l) {
                val share = if (total > 0) line.gross / total else 1.0 / l.size
                if (!line.counted) continue
                sold.merge(line.categoryId, s.sold * share, Double::plus)
                profit.merge(line.categoryId, s.net * share - line.cost, Double::plus)
            }
        }
        val rows = sold.keys.map { CategoryRow(it, Math.round(sold[it] ?: 0.0), Math.round(profit[it] ?: 0.0)) }.filter { it.sold > 0 }
        val tops = rows.sortedByDescending { it.pct }.take(if (rows.size >= 3) 2 else 1).filter { it.profit > 0 }.map { it.categoryId }.toSet()
        return rows.map { r -> r.copy(best = r.categoryId in tops && rows.size > 1, low = r.pct < LOW_PCT && r.categoryId !in tops) }
            .sortedByDescending { it.sold }
    }

    /** La nota de la categoría: "la que más deja", "deja poco" o nada. */
    fun categoryNote(r: CategoryRow): String = when { r.best -> "la que más deja"; r.low -> "deja poco"; else -> "" }

    // ---------------- No se mueven ----------------

    /**
     * Un producto con existencia: cuántos hay, su costo, la última vez que se vendió (null = nunca), cuándo llegó (la última
     * entrada o compra; si no hay, cuando se creó) y si está marcado "No volver a pedir".
     */
    data class StockItem(
        val productId: Long, val name: String, val stock: Double, val cost: Long, val lastSale: Long?, val arrived: Long, val noReorder: Boolean = false,
    )

    /** Un producto que no se mueve: los días sin venderse (null = nunca se ha vendido), los días desde que llegó y el dinero parado (a costo). */
    data class Stale(val item: StockItem, val daysSinceSale: Int?, val daysSinceArrival: Int, val tied: Long)

    /**
     * Los productos con existencia que no se han vendido en [days] días: los que se vendieron antes de eso, o los que nunca
     * se han vendido y llegaron hace [days] días o más (uno que llegó ayer todavía no cuenta). El que más dinero tiene
     * parado arriba.
     */
    fun stale(items: List<StockItem>, days: Int, now: Long): List<Stale> {
        val limit = now - days * DAY
        return items.filter { it.stock > 0 }.mapNotNull { i ->
            val last = i.lastSale
            val stuck = if (last != null) last < limit else i.arrived <= limit
            if (!stuck) null
            else Stale(i, last?.let { ((now - it) / DAY).toInt() }, ((now - i.arrived) / DAY).toInt().coerceAtLeast(0), Math.round(i.stock * i.cost))
        }.sortedWith(compareByDescending<Stale> { it.tied }.thenBy { it.item.name.lowercase() })
    }

    private fun daysText(n: Int) = if (n == 1) "1 día" else "$n días"

    /** "hace 74 días" o "nunca (llegó hace 70 días)". */
    fun lastSaleText(s: Stale): String = s.daysSinceSale?.let { "hace ${daysText(it)}" } ?: "nunca (llegó hace ${daysText(s.daysSinceArrival)})"

    /** El aviso de abajo: "47 productos sin venderse en 60 días = RD$38,600 parados." (la cifra va en negrita aparte). */
    fun staleCount(list: List<Stale>, days: Int): String =
        "${list.size} ${if (list.size == 1) "producto" else "productos"} sin venderse en $days días = "

    // ---------------- No volver a pedir (operación) ----------------

    /** La actividad: "No volver a pedir · 3 productos: Avena Quaker 2 lb, …" o "Volver a pedir · …". */
    fun describe(op: Op.SetProductsNoReorder, name: (Long) -> String?): Pair<String, String> {
        val ids = op.ids.distinct()
        val names = ids.take(3).mapNotNull(name)
        val more = if (ids.size > 3) " y ${ids.size - 3} más" else ""
        return (if (op.noReorder) "No volver a pedir" else "Volver a pedir") to
            "${ids.size} ${if (ids.size == 1) "producto" else "productos"}" + (if (names.isNotEmpty()) ": " + names.joinToString(", ") + more else "")
    }

    /** Un principal de la red del local de antes no conoce "No volver a pedir" (perdería la marca). */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.SetProductsNoReorder

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para usar \"No volver a pedir\""

    // ---------------- Excel ----------------

    /** Las columnas con montos o cantidades (las de texto no se convierten aunque estén aquí). */
    val NUMERIC = (1..10).toSet()

    private fun n(c: Long) = String.format(java.util.Locale.US, "%.2f", c / 100.0)
    private fun q(d: Double) = String.format(java.util.Locale.US, "%.1f", d)

    fun hourSheet(h: Hours): Pair<String, List<List<String>>> = "Por hora" to
        (listOf(listOf("Hora", "Promedio por día", "Clientes por día", "Vendido en el periodo", "Clientes en el periodo")) +
            h.rows.map { listOf(hourRange(it.hour, it.hour + 1), n(it.avgAmount), q(it.avgClients), n(it.amount), it.clients.toString()) } +
            listOf(listOf("Días con ventas: ${h.days}")))

    fun cashierSheet(rows: List<CashierRow>, money: (Long) -> String): Pair<String, List<List<String>>> = "Por cajero" to
        (listOf(listOf("Cajero", "Vendido", "Clientes", "Ticket promedio", "Anuladas", "Devoluciones", "Devuelto", "Faltó / sobró en caja", "Cierres", "Detalle")) +
            rows.map { listOf(it.name, n(it.sold), it.sales.toString(), n(it.avgTicket), it.voids.toString(), it.returns.toString(), n(it.returned), n(it.diff),
                it.closings.toString(), diffText(it, money)) })

    fun categorySheet(rows: List<CategoryRow>, name: (Long?) -> String): Pair<String, List<List<String>>> = "Por categoría" to
        (listOf(listOf("Categoría", "Vendido", "Ganancia", "% de ganancia", "Nota")) +
            rows.map { listOf(name(it.categoryId), n(it.sold), n(it.profit), it.pct.toString(), categoryNote(it)) })

    fun staleSheet(list: List<Stale>, days: Int): Pair<String, List<List<String>>> = "No se mueven $days días" to
        (listOf(listOf("Producto", "Hay", "Costo", "Dinero parado (a costo)", "Última venta", "No volver a pedir")) +
            list.map { listOf(it.item.name, it.item.stock.fmtQty(), n(it.item.cost), n(it.tied), lastSaleText(it), if (it.item.noReorder) "Sí" else "") })

    fun summarySheet(k: Kpis, period: String, more: List<Pair<String, Long>>): Pair<String, List<List<String>>> = "Resumen" to
        (listOf(listOf("Reportes · $period", "")) + listOf(listOf("Vendido", n(k.sold)), listOf("Clientes", k.clients.toString()), listOf("Ticket promedio", n(k.avgTicket)),
            listOf("Dinero parado en productos que no se mueven ($STALE_DEFAULT días)", n(k.tied))) + more.map { listOf(it.first, n(it.second)) })

    // ---------------- Resumen ----------------

    /** Los cuatro números de arriba: lo vendido, los clientes (las ventas), el ticket promedio y el dinero parado. */
    data class Kpis(val sold: Long, val clients: Int, val avgTicket: Long, val tied: Long)

    fun kpis(sold: Long, clients: Int, stale: List<Stale>): Kpis = Kpis(sold, clients, if (clients <= 0) 0 else sold / clients, stale.sumOf { it.tied })
}
