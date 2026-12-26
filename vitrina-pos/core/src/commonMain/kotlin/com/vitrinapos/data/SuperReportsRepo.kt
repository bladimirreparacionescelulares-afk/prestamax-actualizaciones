package com.vitrinapos.data

import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

// Reportes de súper (77): lo que leen las pestañas Por cajero, Por categoría y No se mueven, y "No volver a pedir".
// Las cuentas están en [SuperReports]; aquí solo se lee la base.

/** "No volver a pedir" varios productos (dentro de la transacción). Devuelve cuántos cambió. */
internal fun Repository.noReorderLocal(op: Op.SetProductsNoReorder): JsonElement {
    var n = 0
    for (id in op.ids.distinct()) {
        val p = db.productQueries.selectById(id).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: continue
        val v = if (op.noReorder) 1L else 0L
        if (p.noReorder != v) db.superReportQueries.setNoReorder(v, id)
        n++
    }
    return JsonPrimitive(n)
}

/**
 * Por cajero entre [from] y [to] (de una sucursal o de todas): lo vendido y las anuladas de cada quien cobró, sus
 * devoluciones y lo que faltó o sobró en las cajas que cerró.
 */
suspend fun Repository.cashierReport(from: Long, to: Long, branch: Long?): List<SuperReports.CashierRow> = withContext(io) {
    fun mine(b: Long) = branch == null || b == branch
    val sales = db.saleQueries.selectBetween(from, to).executeAsList().filter { mine(it.branchId) }
        .map { SuperReports.CashierSale(it.userName, it.total - it.giftPaid, it.status != SaleStatus.OK) }
    val returns = db.inventoryQueries.returnsBetween(from, to).executeAsList().filter { mine(it.branchId) }.map { it.userName to it.total }
    val closings = db.superReportQueries.closedBetween(from, to).executeAsList().filter { mine(it.branchId) }
        .map { SuperReports.Closing(it.userName, it.expectedAmount ?: 0, it.countedAmount ?: 0) }
    SuperReports.byCashier(sales, returns, closings)
}

/**
 * Por categoría entre [from] y [to]: lo vendido y la ganancia de cada categoría (de una sucursal o de todas; con un área,
 * solo las líneas de esa área).
 */
suspend fun Repository.categoryReport(from: Long, to: Long, branch: Long?, area: Long? = null): List<SuperReports.CategoryRow> = withContext(io) {
    val s = currentSettings()
    val areas = db.areaQueries.selectAll().executeAsList()
    val sales = db.saleQueries.selectBetween(from, to).executeAsList().filter { it.status == SaleStatus.OK && (branch == null || it.branchId == branch) }
    val ids = sales.mapTo(HashSet()) { it.id }
    val lines = db.superReportQueries.categoryLines(from, to).executeAsList().filter { it.saleId in ids }.map {
        SuperReports.Line(it.saleId, it.categoryId, it.gross ?: 0.0, it.cost ?: 0.0, area == null || !s.areasOn || Areas.ofLine(it.areaId, s, areas) == area)
    }
    SuperReports.byCategory(sales.map { SuperReports.SaleMoney(it.id, it.total - it.giftPaid, it.total - it.tax) }, lines)
}

/**
 * Los productos con existencia (de la sucursal elegida o de todas) para "No se mueven": la última venta y la última
 * entrada de cada uno. Sin servicios ni productos que no llevan existencia; con un área, solo los de esa área.
 */
suspend fun Repository.stockForStale(branch: Long?, area: Long? = null): List<SuperReports.StockItem> {
    val byBranch = if (db.branchQueries.selectAll().executeAsList().count { it.active == 1L } > 1) stockAllBranches() else null
    return withContext(io) {
        val stock: Map<Long, Double>? = byBranch?.let { all ->
            if (branch == null) all.values.flatMap { it.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() } else all[branch] ?: emptyMap()
        }
        val last = db.superReportQueries.lastSales(branch).executeAsList().mapNotNull { r -> r.productId?.let { it to (r.lastAt ?: 0L) } }.toMap()
        val arrived = db.superReportQueries.lastArrivals(branch).executeAsList().associate { it.productId to (it.lastAt ?: 0L) }
        val list = db.productQueries.selectActive().executeAsList().filter { it.trackStock == 1L && it.isService == 0L }
        inArea(list, area).map { p ->
            SuperReports.StockItem(p.id, p.fullName, stock?.get(p.id) ?: if (stock == null) p.stock else 0.0, p.cost, last[p.id],
                arrived[p.id]?.takeIf { it > 0 } ?: p.createdAt, p.noReorder == 1L)
        }
    }
}
