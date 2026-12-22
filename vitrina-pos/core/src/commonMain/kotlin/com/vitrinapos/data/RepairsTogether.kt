package com.vitrinapos.data

import com.vitrinapos.db.RepairOrder
import kotlinx.serialization.Serializable

/**
 * Una orden dentro de "Cobrar juntos" (85): lo mismo que manda una entrega sola. [lines]: la mano de obra (o el
 * diagnóstico) y los repuestos del inventario que se agregaron al entregar; las piezas y servicios de la orden los pone
 * quien guarda la entrega. [fates]: sin reparar, las piezas que se dañaron (las demás vuelven al inventario).
 */
@Serializable
data class RepairHandoff(
    val id: Long,
    val lines: List<CartLine>,
    val repaired: Boolean,
    val fates: List<PartFate> = emptyList(),
)

/**
 * Cobrar juntos varios equipos del mismo cliente (85): un solo cobro, un solo ticket y una sola factura. Aquí: quién es
 * "el mismo cliente", sus otras órdenes abiertas y cómo se agrupa el ticket por equipo.
 */
object RepairsTogether {
    /** "Abierta": sigue en el taller (no se ha entregado). */
    fun isOpen(r: RepairOrder) = !RepairStatus.isClosed(r.status)

    /** Lo que se compara del teléfono: los 10 últimos números (con o sin el 1 del país). Vacío si es muy corto. */
    fun phoneKey(phone: String): String = phone.filter(Char::isDigit).takeLast(10).takeIf { it.length >= 7 } ?: ""

    /**
     * El mismo cliente: el mismo cliente registrado o, si no, el mismo teléfono en la orden. Al recibir un equipo escribiendo
     * el nombre a mano (sin elegirlo de la lista) se registra otro cliente: por eso también cuenta el teléfono, escrito como
     * sea. Dos órdenes de clientes distintos y sin teléfono nunca se juntan (podrían ser dos personas con el mismo nombre).
     */
    fun sameClient(a: RepairOrder, b: RepairOrder): Boolean =
        (a.clientId != null && a.clientId == b.clientId) || phoneKey(a.clientPhone).let { it.isNotEmpty() && it == phoneKey(b.clientPhone) }

    /** Las órdenes abiertas del mismo cliente que [r]: ella primero, luego las listas y después las demás (las más viejas antes). */
    fun openOf(r: RepairOrder, all: List<RepairOrder>): List<RepairOrder> =
        listOf(r) + all.filter { it.id != r.id && isOpen(it) && sameClient(r, it) }.sortedWith(compareBy({ !preselected(it) }, { it.createdAt }))

    /** Cuántos equipos tiene en el taller cada orden abierta que comparte cliente con otra (para el aviso azul de la lista). */
    fun counts(all: List<RepairOrder>): Map<Long, Int> {
        val open = all.filter(::isOpen)
        return open.associate { r -> r.id to open.count { it.id == r.id || sameClient(r, it) } }.filterValues { it >= 2 }
    }

    /** "Milicen tiene 3 equipos": el primer nombre del cliente. */
    fun firstName(name: String): String = name.trim().split(Regex("\\s+")).firstOrNull().orEmpty().ifBlank { "El cliente" }

    fun chipText(r: RepairOrder, n: Int) = "${firstName(r.clientName)} tiene $n equipos"

    /** El título de la pregunta al tocar "Entregar": "Milicen Ramos tiene 3 equipos en el taller". */
    fun askTitle(r: RepairOrder, n: Int) = "${r.clientName.trim().ifBlank { "El cliente" }} tiene $n equipos en el taller"

    /** "Entregar solo el OUKITEL": la marca (o el tipo) del equipo. */
    fun shortDevice(r: RepairOrder): String = r.brand.trim().ifBlank { r.deviceName }

    /** Se preselecciona lo que está listo para entregar (también "No reparado": se entrega sin reparar). */
    fun preselected(r: RepairOrder) = RepairStatus.isReady(r.status)

    // ---------- La venta y el ticket ----------

    /** Una línea de la venta (para agrupar el ticket sin depender de la base de datos). */
    data class Item<T>(val value: T, val name: String, val code: String)

    /**
     * El ticket agrupado por equipo: cada orden con sus líneas, en el orden de la venta. La venta de "Cobrar juntos" pone
     * primero la línea de la orden (mano de obra o diagnóstico, con el código REP-…) y detrás sus piezas y servicios, así
     * que una línea es de la última orden cuya línea apareció antes. Las órdenes sin líneas (el abono pagó todo) van al
     * final, con lo suyo vacío. Lo que no es de ninguna (no debería pasar) queda con la primera.
     */
    fun <T> groups(items: List<Item<T>>, orders: List<RepairOrder>): List<Pair<RepairOrder, List<T>>> {
        if (orders.isEmpty()) return emptyList()
        val byOrder = linkedMapOf<Long, MutableList<T>>()
        var current: RepairOrder? = null
        val loose = mutableListOf<T>()
        for (it in items) {
            orders.firstOrNull { o -> it.code == o.code }?.let { current = it }
            val c = current
            if (c == null) loose += it.value else byOrder.getOrPut(c.id) { mutableListOf() } += it.value
        }
        val seen = orders.filter { it.id in byOrder }.sortedBy { o -> items.indexOfFirst { it.code == o.code } }
        val ordered = seen + orders.filter { it.id !in byOrder }
        return ordered.mapIndexed { i, o -> o to ((if (i == 0) loose else emptyList<T>()) + byOrder[o.id].orEmpty()) }
    }

    /** Un principal de antes no conoce "Cobrar juntos". */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.DeliverRepairs

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para cobrar juntos varios equipos del mismo cliente"
}
