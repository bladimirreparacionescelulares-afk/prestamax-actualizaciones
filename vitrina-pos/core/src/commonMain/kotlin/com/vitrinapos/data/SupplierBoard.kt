package com.vitrinapos.data

import com.vitrinapos.db.Payable
import com.vitrinapos.db.Product
import com.vitrinapos.db.Supplier
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/**
 * Proveedores (maqueta aprobada maq-modulos), como Clientes: cuántos son, cuánto les debes, cuánto les compraste este mes
 * y el principal; los filtros (les debo, con productos bajos, sin compras), el orden y la ficha de cada uno.
 */
object SupplierBoard {
    /** Lo comprado a un proveedor. */
    data class Totals(val buys: Int, val total: Long, val year: Long, val month: Long, val monthBuys: Int, val lastAt: Long?)

    data class Row(
        val s: Supplier, val t: Totals?, val products: Int, val low: Int,
        /** Lo que se le debe (cuentas por pagar abiertas) y la que vence primero. */
        val owed: Long, val nextDue: Long?, val late: Boolean, val openCount: Int,
    ) {
        val buys get() = t?.buys ?: 0
        val year get() = t?.year ?: 0L
        val month get() = t?.month ?: 0L
        val none get() = buys == 0
        val average get() = if (buys == 0) 0L else (t?.total ?: 0L) / buys
    }

    /** Bajo mínimo, igual que en Inventario: se controla, está activo y le quedan su mínimo o menos. */
    fun isLow(p: Product): Boolean = p.trackStock == 1L && p.active == 1L && p.stock >= 0 && p.stock <= p.minStock

    fun rows(suppliers: List<Supplier>, totals: Map<Long, Totals>, products: List<Product>, payables: List<Payable>, now: Long = Time.now()): List<Row> {
        val bySup = products.filter { it.active == 1L && it.supplierId != null }.groupBy { it.supplierId!! }
        val open = payables.filter { it.supplierId != null && it.balance > 0 }.groupBy { it.supplierId!! }
        return suppliers.map { s ->
            val ps = bySup[s.id].orEmpty()
            val pay = open[s.id].orEmpty()
            val due = pay.mapNotNull { it.dueAt }.minOrNull()
            Row(s, totals[s.id], ps.size, ps.count(::isLow), pay.sumOf { it.balance }, due, due != null && due < now, pay.size)
        }
    }

    enum class Filter { ALL, OWE, LOW, NONE }

    enum class Sort(val label: String) { MOST("Más comprado"), RECENT("Compra más reciente"), NAME("Nombre"), OWED("Les debo más") }

    fun matches(r: Row, f: Filter): Boolean = when (f) {
        Filter.ALL -> true; Filter.OWE -> r.owed > 0; Filter.LOW -> r.low > 0; Filter.NONE -> r.none
    }

    fun count(rows: List<Row>, f: Filter) = rows.count { matches(it, f) }

    fun shown(rows: List<Row>, f: Filter, query: String, sort: Sort): List<Row> {
        val t = query.trim().lowercase()
        val digits = t.filter(Char::isDigit)
        val list = rows.filter { matches(it, f) }.filter { r ->
            t.isEmpty() || listOf(r.s.name, r.s.contact, r.s.email).any { it.lowercase().contains(t) } ||
                (digits.length >= 3 && (r.s.phone.filter(Char::isDigit).contains(digits) || r.s.docId.filter(Char::isDigit).contains(digits)))
        }
        return when (sort) {
            Sort.MOST -> list.sortedWith(compareByDescending<Row> { it.year }.thenByDescending { it.t?.total ?: 0 }.thenBy { it.s.name.lowercase() })
            Sort.RECENT -> list.sortedWith(compareByDescending<Row> { it.t?.lastAt ?: 0 }.thenBy { it.s.name.lowercase() })
            Sort.NAME -> list.sortedBy { it.s.name.lowercase() }
            Sort.OWED -> list.sortedWith(compareByDescending<Row> { it.owed }.thenBy { it.s.name.lowercase() })
        }
    }

    data class Summary(
        val count: Int, val withProducts: Int, val owed: Long, val owing: Int, val nextDue: Long?, val late: Int,
        val month: Long, val monthBuys: Int, val main: Row?,
    )

    fun summary(rows: List<Row>): Summary {
        val owing = rows.filter { it.owed > 0 }
        val main = rows.filter { it.month > 0 }.maxByOrNull { it.month }
        return Summary(rows.size, rows.sumOf { it.products }, owing.sumOf { it.owed }, owing.size, owing.mapNotNull { it.nextDue }.minOrNull(), owing.count { it.late },
            rows.sumOf { it.month }, rows.sumOf { it.t?.monthBuys ?: 0 }, main)
    }

    /** "vence en 5 días", "vence hoy", "venció hace 2 días". */
    fun dueText(due: Long, now: Long = Time.now()): String {
        val days = ((Time.startOfDay(due) - Time.startOfDay(now)) / 86_400_000L).toInt()
        return when {
            days < -1 -> "venció hace ${-days} días"; days == -1 -> "venció ayer"; days == 0 -> "vence hoy"; days == 1 -> "vence mañana"; else -> "vence en $days días"
        }
    }

    fun yearStart(now: Long = Time.now()): Long = LocalDate(Time.local(now).date.year, 1, 1).let { Time.startOfDay(it) }
}

/** Lo comprado a cada proveedor (lo suma la base). */
suspend fun Repository.supplierTotals(now: Long = Time.now()): Map<Long, SupplierBoard.Totals> = withContext(platform.io) {
    db.inventoryQueries.supplierTotals(SupplierBoard.yearStart(now), Time.startOfMonth(now)).executeAsList().mapNotNull { r ->
        r.supplierId?.let { it to SupplierBoard.Totals(r.n.toInt(), r.amount, r.year, r.month, r.monthCount?.toInt() ?: 0, r.lastAt) }
    }.toMap()
}

/** Las últimas compras de un proveedor. */
suspend fun Repository.purchasesOfSupplier(id: Long, limit: Int = 3): List<com.vitrinapos.db.Purchase> = withContext(platform.io) {
    db.inventoryQueries.purchasesOfSupplier(id, limit.toLong()).executeAsList()
}
