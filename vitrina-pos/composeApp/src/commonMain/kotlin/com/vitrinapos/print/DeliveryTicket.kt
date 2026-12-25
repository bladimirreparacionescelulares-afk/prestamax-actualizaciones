package com.vitrinapos.print

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryPay
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.lines
import com.vitrinapos.data.toWeigh

/**
 * Pedidos a domicilio (77): el papel para preparar el pedido ("Imprimir para preparar"): el número grande, el cliente con
 * su dirección y teléfono, cada producto con su casilla (lo que se pesa, marcado), el envío, el total, cómo paga y el
 * mensajero. No es factura: la factura sale al entregarlo (la venta).
 */
fun deliveryPrepTicket(s: AppSettings, d: com.vitrinapos.db.Delivery): Ticket {
    val t = Ticket.of(s)
    val sym = s.currencySymbol
    val weigh = d.toWeigh().toSet()
    t.center(s.businessName.ifBlank { "Mi Tienda" }, Ticket.Style.Bold)
    t.title("PEDIDO A DOMICILIO")
    t.center("#${d.number}", Ticket.Style.Big)
    t.center(d.clientName, Ticket.Style.Bold)
    t.rule()
    if (d.phone.isNotBlank()) t.kv("Tel.", d.phone)
    t.left("Dirección: ${d.address}")
    if (d.reference.isNotBlank()) t.left("Ref.: ${d.reference}")
    t.rule()
    d.lines().forEachIndexed { i, l ->
        val w = i in weigh
        t.left("[ ] ${l.qty.fmtQty()} ${l.name}" + if (w) " (SE PESA)" else "")
        // Vitrina Pedidos: la nota del cliente para ese producto, en negrita y partida al ancho del papel ("» Picado en presas,").
        if (l.note.isNotBlank()) Ticket.wrap(l.note.trim(), (t.width - NOTE_INDENT.length).coerceAtLeast(12)).forEach { t.raw(NOTE_INDENT + it, Ticket.Style.Bold) }
        t.pair("     ${if (w) "aprox. " else ""}${l.qty.fmtQty()} x ${Money.plain(l.price)}", (if (w) "~" else "") + Money.plain(Math.round(l.qty * l.price)))
    }
    if (d.fee > 0) t.pair("Envío" + d.zone.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty(), Money.plain(d.fee))
    t.rule()
    t.pair(if (weigh.isNotEmpty()) "TOTAL APROX." else "TOTAL", Money.format(d.total, sym), Ticket.Style.Bold)
    t.rule()
    t.left("Paga: ${DeliveryPay.label(d.pay)}")
    if (d.pay == DeliveryPay.CASH && d.changeFor > d.total) t.left("Cambio para ${Money.whole(d.changeFor, sym)} (llevar ${Money.whole(Delivery.changeToCarry(d.changeFor, d.total), sym)})")
    if (d.courierName.isNotBlank()) t.left("Mensajero: ${d.courierName}")
    if (d.note.isNotBlank()) t.left("Nota: ${d.note}")
    t.left("Tomado: ${Time.time(d.createdAt)}" + d.userName.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty())
    t.center("Este papel NO es factura.")
    return t
}

/** La sangría de la nota de un producto en el papel para preparar ("     » Picado en presas"). */
private const val NOTE_INDENT = "    » "

/** La forma de pago con su emoji (Mi cuadre y la lista de entregadas). */
fun methodEmoji(method: String) = when (method) {
    PaymentMethods.CASH -> "💵"; PaymentMethods.CARD -> "💳"; PaymentMethods.TRANSFER -> "🏦"; PaymentMethods.CREDIT -> "📒"; else -> ""
}
