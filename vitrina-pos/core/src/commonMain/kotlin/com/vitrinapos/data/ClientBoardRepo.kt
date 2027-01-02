package com.vitrinapos.data

import kotlinx.coroutines.withContext

/** Compras de cada cliente (cuántas, cuánto y la última). */
suspend fun Repository.clientTotals(): Map<Long, ClientBoard.Totals> = withContext(platform.io) {
    db.saleQueries.clientTotals().executeAsList().mapNotNull { r -> r.clientId?.let { it to ClientBoard.Totals(r.n.toInt(), r.amount, r.lastAt) } }.toMap()
}

/**
 * Lo que cada cliente le debe al negocio: sus ventas a crédito, sus fiados de equipos y sus deudas del negocio (las
 * personales del dueño no salen aquí). Lo que más pesa le da el nombre a su recuadro ("Fiado F-0001 · próxima cuota 15 ene").
 */
suspend fun Repository.clientOwed(now: Long = Time.now()): Map<Long, ClientBoard.Owe> {
    val today = Time.local(now).date
    val fiados = fiadoRows().filter { it.active && it.owed > 0 && it.f.clientId != null }
    val fiadoSales = fiadoRows().mapNotNull { it.f.saleId }.toSet()
    val sales = receivables().filter { it.clientId != null && it.id !in fiadoSales }
    val debts = debtRows(false, now).filter { it.open && it.d.clientId != null }
    class Piece(val amount: Long, val late: Boolean, val label: String, val fiadoId: Long? = null, val sale: Long = 0, val debt: Debts.Row? = null)
    val pieces = mutableMapOf<Long, MutableList<Piece>>()
    fiados.forEach { r ->
        val next = r.next?.c?.due?.let { " · próxima cuota ${RepairDeposits.short(it)}" }.orEmpty()
        pieces.getOrPut(r.f.clientId!!) { mutableListOf() } += Piece(r.owed, r.lateDays > 0, "Fiado ${r.code}$next", fiadoId = r.f.id)
    }
    sales.groupBy { it.clientId!! }.forEach { (id, list) ->
        val due = list.mapNotNull { it.dueAt }.minOrNull()
        val label = (if (list.size == 1) "Venta a crédito" else "${list.size} ventas a crédito") + (due?.let { " · vence ${RepairDeposits.short(Time.local(it).date)}" }.orEmpty())
        pieces.getOrPut(id) { mutableListOf() } += Piece(list.sumOf { it.balance }, due != null && Time.local(due).date < today, label, sale = list.sumOf { it.balance })
    }
    debts.forEach { r -> pieces.getOrPut(r.d.clientId!!) { mutableListOf() } += Piece(r.d.balance, r.lateDays > 0, Debts.summaryLine(r), debt = r) }
    return pieces.mapValues { (_, ps) ->
        val top = ps.maxBy { it.amount }
        ClientBoard.Owe(ps.sumOf { it.amount }, ps.any { it.late }, top.label + if (ps.size > 1) " y ${ps.size - 1} más" else "",
            fiadoId = top.fiadoId, salesBalance = ps.sumOf { it.sale }, debt = top.debt)
    }
}
