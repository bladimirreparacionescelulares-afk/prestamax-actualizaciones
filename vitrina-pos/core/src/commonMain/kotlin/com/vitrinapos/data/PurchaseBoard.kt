package com.vitrinapos.data

import com.vitrinapos.db.Payable
import com.vitrinapos.db.Purchase
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/**
 * Compras (maqueta aprobada maq-modulos): el mes con sus flechas, cuánto compraste contra el mes anterior, cuántas compras
 * y unidades, el ITBIS de compras (el del 606) y lo comprado a crédito; los filtros y la búsqueda por proveedor, NCF o producto.
 */
object PurchaseBoard {
    data class Line(val purchaseId: Long, val productId: Long, val name: String, val qty: Double, val unitCost: Long)

    /** El mes `offset` meses antes (0 = este mes): desde y hasta. */
    data class Month(val from: Long, val to: Long, val year: Int, val month: Int)

    private val names = listOf("Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre")

    fun month(offset: Int, now: Long = Time.now()): Month {
        val d = Time.local(now).date
        val first = LocalDate(d.year, d.monthNumber, 1).plus(-offset, DateTimeUnit.MONTH)
        val next = first.plus(1, DateTimeUnit.MONTH)
        return Month(Time.startOfDay(first), Time.startOfDay(next), first.year, first.monthNumber)
    }

    fun monthName(m: Month) = "${names[m.month - 1]} ${m.year}"
    fun monthShort(m: Month) = names[m.month - 1].lowercase()

    enum class Filter(val label: String) { ALL("Todas"), CASH("💵 Contado"), CREDIT("🧾 A crédito"), NCF("✅ Con NCF"), NO_NCF("⚠️ Sin NCF") }

    fun ok(p: Purchase) = p.status == SaleStatus.OK
    fun credit(p: Purchase) = p.paymentMethod == PaymentMethods.CREDIT

    fun matches(p: Purchase, f: Filter): Boolean = when (f) {
        Filter.ALL -> true
        Filter.CASH -> !credit(p)
        Filter.CREDIT -> credit(p)
        Filter.NCF -> p.ncf.isNotBlank()
        Filter.NO_NCF -> p.ncf.isBlank()
    }

    fun count(list: List<Purchase>, f: Filter) = list.count { matches(it, f) }

    fun shown(list: List<Purchase>, lines: Map<Long, List<Line>>, f: Filter, query: String): List<Purchase> {
        val t = query.trim().lowercase()
        return list.filter { matches(it, f) }.filter { p ->
            t.isEmpty() || p.supplierName.lowercase().contains(t) || p.ncf.lowercase().contains(t) || "#${p.number}" == t || p.number.toString() == t.removePrefix("#") ||
                lines[p.id].orEmpty().any { it.name.lowercase().contains(t) }
        }
    }

    data class Summary(
        val total: Long, val count: Int, val units: Double, val tax: Long, val withNcf: Int,
        val creditTotal: Long, val creditOpen: Int, val nextDue: Long?, val prevTotal: Long,
    ) {
        /** Cuánto cambió contra el mes anterior (en %), o null si el mes anterior no hubo compras. */
        val pct: Int? get() = if (prevTotal <= 0) null else kotlin.math.round((total - prevTotal) * 100.0 / prevTotal).toInt()
    }

    fun summary(list: List<Purchase>, lines: Map<Long, List<Line>>, open: List<Payable>, prevTotal: Long): Summary {
        val ok = list.filter(::ok)
        val ids = ok.map { it.id }.toSet()
        val credit = ok.filter(::credit)
        val pend = open.filter { it.purchaseId in ids && it.balance > 0 }
        return Summary(ok.sumOf { it.total }, ok.size, ok.sumOf { p -> lines[p.id].orEmpty().sumOf { it.qty } }, ok.sumOf { it.tax }, ok.count { it.ncf.isNotBlank() },
            credit.sumOf { it.total }, pend.size, pend.mapNotNull { it.dueAt }.minOrNull(), prevTotal)
    }

    /** El total del mes anterior para comparar: si es este mes, solo hasta el mismo día del mes anterior. */
    fun prevRange(offset: Int, now: Long = Time.now()): Pair<Long, Long> {
        val prev = month(offset + 1, now)
        if (offset != 0) return prev.from to prev.to
        val day = Time.local(now).date.dayOfMonth
        val until = Time.startOfDay(LocalDate(prev.year, prev.month, 1).plus(day, DateTimeUnit.DAY))
        return prev.from to minOf(until, prev.to)
    }
}

/** Las compras de un rango (por la fecha de la factura) con lo que llegó en cada una. */
suspend fun Repository.purchaseBoard(from: Long, to: Long): Pair<List<Purchase>, Map<Long, List<PurchaseBoard.Line>>> = withContext(platform.io) {
    val list = db.inventoryQueries.purchasesByDoc(from, to).executeAsList()
    val lines = db.inventoryQueries.purchaseItemsByDoc(from, to).executeAsList().map { PurchaseBoard.Line(it.purchaseId, it.productId, it.name, it.qty, it.unitCost) }.groupBy { it.purchaseId }
    list to lines
}

/** Lo comprado (sin anuladas) en un rango, para comparar con el mes anterior. */
suspend fun Repository.purchasesTotal(from: Long, to: Long): Long = withContext(platform.io) {
    db.inventoryQueries.purchasesBetween(from, to).executeAsList().sumOf { it.total }
}
