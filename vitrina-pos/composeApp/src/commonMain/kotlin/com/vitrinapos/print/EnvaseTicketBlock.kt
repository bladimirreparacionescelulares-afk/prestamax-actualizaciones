package com.vitrinapos.print

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.EnvaseTicket
import com.vitrinapos.data.Money

/**
 * Envases retornables (74) en el ticket: el depósito no es venta (no va en el total de la venta, ni en el ITBIS, ni en el
 * e-CF), así que sale en un bloque aparte, después del total: cada depósito, los envases que trajo el cliente, lo que se
 * cobró en total y, si la venta tiene cliente, lo que le queda por devolver. [due]: lo que paga el cliente por la venta.
 */
internal fun Ticket.envaseBlock(s: AppSettings, e: EnvaseTicket, due: Long) {
    if (e.isEmpty) return
    val modern = design == Ticket.Design.MODERN
    if (e.deposits.isNotEmpty() || e.backQty > 0) {
        if (modern) separator('.') else rule()
        if (modern) band("DEPÓSITO DE ENVASES", Ticket.Align.Left) else left("Depósito de envases (no es venta)", Ticket.Style.Bold)
        e.deposits.forEach { (name, qty, amount) -> pair("$qty $name", Money.plain(amount)) }
        if (e.backQty > 0) pair("Envases devueltos (${e.backQty})", "-" + Money.plain(e.backAmount))
        val sym = s.currencySymbol
        if (modern) separator('.') else rule()
        // La venta ya se cobró: con más envases devueltos que depositados, lo que pagó al final ("TOTAL PAGADO").
        pair(if (e.net >= 0) "TOTAL COBRADO" else Ticket.PAID, Money.format(due + e.net, sym), Ticket.Style.Bold)
    }
    if (e.left.isNotEmpty()) {
        if (modern) separator('.') else rule()
        e.left.forEach { center(it) }
        if (modern) separator('.') else rule()
    }
}
