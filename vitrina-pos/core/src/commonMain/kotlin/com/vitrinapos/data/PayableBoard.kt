package com.vitrinapos.data

import com.vitrinapos.db.Payable
import kotlinx.coroutines.withContext

/**
 * Cuentas por pagar (maqueta aprobada maq-modulos): cuánto debes en total, lo vencido, lo de esta semana y lo pagado este
 * mes; los filtros, la búsqueda, los próximos 30 días y los pagos anteriores de una cuenta que se repite.
 */
object PayableBoard {
    private const val DAY = 86_400_000L

    enum class Filter(val label: String) { OPEN("Por pagar"), LATE("⚠️ Vencidas"), WEEK("📅 Esta semana"), MONTHLY("🔁 Mensuales"), PAID("✅ Pagadas") }

    fun late(p: Payable, now: Long) = p.status == Payables.OPEN && (p.dueAt ?: Long.MAX_VALUE) < now
    fun thisWeek(p: Payable, now: Long) = p.status == Payables.OPEN && (p.dueAt ?: Long.MAX_VALUE) in now..Time.addDays(Time.startOfDay(now), 7)

    fun matches(p: Payable, f: Filter, now: Long): Boolean = when (f) {
        Filter.OPEN -> p.status == Payables.OPEN
        Filter.LATE -> late(p, now)
        Filter.WEEK -> thisWeek(p, now)
        Filter.MONTHLY -> p.status == Payables.OPEN && p.recurring == Payables.MONTHLY
        Filter.PAID -> p.status == Payables.PAID
    }

    fun search(list: List<Payable>, query: String): List<Payable> {
        val t = query.trim().lowercase()
        if (t.isEmpty()) return list
        return list.filter { p -> listOf(p.supplierName, p.concept, p.docNumber, p.note).any { it.lowercase().contains(t) } }
    }

    /** Quién: el proveedor o, si no hay, el concepto (Alquiler del local). */
    fun who(p: Payable) = p.supplierName.ifBlank { p.concept }

    /** Qué: "Mercancía", "Luz"… (el concepto, si el proveedor ya dice quién). */
    fun what(p: Payable) = if (p.supplierName.isBlank()) Payables.kindLabel(p.kind) else p.concept

    data class Summary(
        val total: Long, val openCount: Int,
        val overdue: Long, val overdueCount: Int, val firstLate: Payable?,
        val week: Long, val weekCount: Int, val firstWeek: Payable?,
        val paidMonth: Long, val paidMonthCount: Int,
    )

    fun summary(open: List<Payable>, paidMonth: List<Long>, now: Long): Summary {
        val late = open.filter { late(it, now) }.sortedBy { it.dueAt }
        val week = open.filter { thisWeek(it, now) }.sortedBy { it.dueAt }
        return Summary(open.sumOf { it.balance }, open.size, late.sumOf { it.balance }, late.size, late.firstOrNull(),
            week.sumOf { it.balance }, week.size, week.firstOrNull(), paidMonth.sum(), paidMonth.size)
    }

    /** Lo que vence en los próximos 30 días (lo vencido no: eso ya sale arriba). */
    fun next30(open: List<Payable>, now: Long): List<Payable> {
        val until = Time.addDays(Time.startOfDay(now), 31)
        return open.filter { (it.dueAt ?: Long.MAX_VALUE) in now until until }.sortedBy { it.dueAt }
    }

    /** Agrupado por proveedor: quién, cuántas cuentas y cuánto. */
    fun bySupplier(open: List<Payable>): List<Triple<String, Int, Long>> =
        open.groupBy { who(it) }.map { (k, v) -> Triple(k, v.size, v.sumOf { it.balance }) }.sortedByDescending { it.third }

    data class Pay(val id: Long, val payableId: Long, val amount: Long, val method: String, val note: String, val userName: String, val createdAt: Long)

    /** Pagado este año y el promedio de cada mes en que se pagó. */
    fun yearStats(pays: List<Pay>, now: Long): Pair<Long, Long> {
        val year = Time.local(now).date.year
        val mine = pays.filter { Time.local(it.createdAt).date.year == year }
        val months = mine.map { Time.local(it.createdAt).date.monthNumber }.toSet().size
        val total = mine.sumOf { it.amount }
        return total to (if (months == 0) 0L else total / months)
    }

    fun daysLeft(due: Long, now: Long) = ((Time.startOfDay(due) - Time.startOfDay(now)) / DAY).toInt()
}

/** Lo pagado en un rango (montos), solo del área elegida si hay una. */
suspend fun Repository.payablesPaid(from: Long, to: Long, area: Long?): List<Long> = withContext(platform.io) {
    db.payableQueries.paidBetween(from, to).executeAsList().filter { area == null || it.areaId == area }.map { it.amount }
}

/** Los pagos de la misma cuenta que se repite (y de esta), el más nuevo primero. */
suspend fun Repository.payableSeries(p: Payable): List<PayableBoard.Pay> = withContext(platform.io) {
    db.payableQueries.seriesPayments(p.supplierName, p.concept, p.kind).executeAsList().map { PayableBoard.Pay(it.id, it.payableId, it.amount, it.method, it.note, it.userName, it.createdAt) }
}
