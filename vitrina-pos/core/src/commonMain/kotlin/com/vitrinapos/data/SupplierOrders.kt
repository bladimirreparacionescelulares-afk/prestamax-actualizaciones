package com.vitrinapos.data

import com.vitrinapos.db.Product
import com.vitrinapos.db.Supplier
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Una línea del pedido por recibir (63): [qty] presentaciones ([packName] de [packQty] unidades) o, sin presentación
 * ([packQty] 0), [qty] unidades; [cost] es el costo de cada presentación (o de cada unidad), sin ITBIS.
 */
@Serializable
data class OrderLine(val productId: Long, val qty: Double, val cost: Long = 0, val packName: String = "", val packQty: Double = 0.0) {
    val hasPack: Boolean get() = packQty > 1
    /** Las unidades que entran. */
    val units: Double get() = qty * (if (hasPack) packQty else 1.0)
}

/**
 * Pedido sugerido por proveedor: lo que hace falta pedir, separado por proveedor, con lo sugerido en presentaciones
 * enteras ("2 fundas (200)") cuando el producto se compra así, el último costo y el texto para mandarlo por WhatsApp.
 * Sirve para todos los negocios (Inventario → Pedido sugerido).
 */
object SupplierOrders {
    const val NO_SUPPLIER = "Sin proveedor"

    /** Una fila del pedido: [qty] en [pack] (o en unidades si es null), con el último costo de cada unidad. */
    data class Item(val reorder: Repository.Reorder, val pack: Pack?, val qty: Double, val unitCost: Long) {
        val product: Product get() = reorder.product
        val units: Double get() = qty * (pack?.qty ?: 1.0)
        /** Lo que cuesta, aproximado al último costo. */
        val amount: Long get() = Math.round(units * unitCost)
    }

    /** Lo que se le pide a un proveedor ([supplierId] null: los productos sin proveedor). */
    data class Group(val supplierId: Long?, val name: String, val phone: String, val items: List<Item>)

    /**
     * La presentación en que se pide: la que el suplidor manda (lo que Vitrina recuerda de sus facturas, [supplierPackQty])
     * si el producto la tiene; si no, la más pequeña (así lo que sobra es lo menos posible). Null si se pide por unidad
     * (sin presentaciones, por peso o con IMEI).
     */
    fun packFor(p: Product, supplierPackQty: Double? = null): Pack? {
        if (p.serialized == 1L || Scale.isWeight(p.unit)) return null
        val pres = Packs.presentations(p).filter { it.qty >= 2 }
        if (pres.isEmpty()) return null
        supplierPackQty?.let { q -> pres.firstOrNull { it.qty == q }?.let { return it } }
        return pres.minByOrNull { it.qty }
    }

    /** Lo sugerido en presentaciones enteras (redondeado hacia arriba) o en unidades enteras; lo pesado queda tal cual. */
    fun rounded(units: Double, pack: Pack?, unit: String = "und"): Double = when {
        units <= 0 -> 0.0
        pack != null -> Math.ceil(units / pack.qty - 1e-9)
        Scale.isWeight(unit) -> Math.ceil(units * 100 - 1e-9) / 100
        else -> Math.ceil(units - 1e-9)
    }

    /** "und", "lb", "fundas", "galones": la unidad corta, en plural si hace falta. */
    fun unitWord(unit: String, n: Double): String {
        val c = Units.code(unit)
        return if (c == "und" || Scale.isWeight(c) || c == "m") c else Units.word(c, n)
    }

    /** "78 und", "2 fundas (200)", "3.5 lb". */
    fun qtyText(qty: Double, pack: Pack?, unit: String): String =
        if (pack != null) "${qty.fmtQty()} ${Packs.nameOf(pack, qty)} (${(qty * pack.qty).fmtQty()})" else "${qty.fmtQty()} ${unitWord(unit, qty)}"

    /** "6/día", "0.5/día". */
    fun perDayText(perDay: Double): String = (if (perDay >= 10) Math.round(perDay).toDouble() else Math.round(perDay * 10) / 10.0).fmtQty() + "/día"

    /** Lo que se ve bajo el nombre: "agotado", "hay 12 · se venden 6/día", "hay 4 · mínimo 10", con lo que vence pronto. */
    fun detail(r: Repository.Reorder): String = listOfNotNull(
        if (r.stock <= 0) "agotado" else "hay ${r.stock.fmtQty()}",
        if (r.perDay > 0) "se venden ${perDayText(r.perDay)}" else r.product.minStock.takeIf { it > 0 }?.let { "mínimo ${it.fmtQty()}" },
        r.expiring.takeIf { it > 0 }?.let { "${it.fmtQty()} vencen pronto" },
    ).joinToString(" · ")

    /** Una fila con lo sugerido ya en presentaciones. */
    fun item(r: Repository.Reorder, lastCosts: Map<Long, Long>, supplierPackQty: Double? = null): Item {
        val pack = packFor(r.product, supplierPackQty)
        return Item(r, pack, rounded(r.suggested, pack, r.product.unit), lastCosts[r.product.id] ?: r.product.cost)
    }

    /**
     * Separa lo sugerido por proveedor: uno por proveedor (por nombre) y al final los que no tienen proveedor (o cuyo
     * proveedor se borró). [supplierPacks]: (proveedor, producto) → unidades del empaque en que ese proveedor lo manda.
     */
    fun build(
        list: List<Repository.Reorder>, suppliers: List<Supplier>, lastCosts: Map<Long, Long> = emptyMap(),
        supplierPacks: Map<Pair<Long, Long>, Double> = emptyMap(),
    ): List<Group> {
        val byId = suppliers.associateBy { it.id }
        // Lo más urgente primero (lo que alcanza para menos días); a igual urgencia, por nombre.
        val sorted = list.sortedWith(compareBy<Repository.Reorder>({ it.coverDays ?: 0.0 }, { PickSearch.fold(it.product.fullName) }))
        val grouped = sorted.groupBy { r -> r.product.supplierId?.takeIf { it in byId } }
        val named = grouped.keys.filterNotNull().sortedBy { PickSearch.fold(byId.getValue(it).name) }.map { id ->
            val sp = byId.getValue(id)
            Group(id, sp.name, sp.phone, grouped.getValue(id).map { item(it, lastCosts, supplierPacks[id to it.product.id]) })
        }
        val none = grouped[null]?.let { rs -> Group(null, NO_SUPPLIER, "", rs.map { item(it, lastCosts) }) }
        return named + listOfNotNull(none)
    }

    /**
     * El pedido para mandar por WhatsApp: el negocio, la fecha, el proveedor, una línea por producto
     * ("• 78 und · Leche Rica 1 L") y "Gracias.". [lines]: (cantidad, producto); las que tienen cantidad vacía no van.
     */
    fun whatsappText(business: String, date: Long, supplier: String?, lines: List<Pair<String, String>>): String = buildString {
        append("Pedido de ").append(business.ifBlank { "mi negocio" }).append('\n')
        append("Fecha: ").append(Time.date(date)).append('\n')
        supplier?.takeIf { it.isNotBlank() && it != NO_SUPPLIER }?.let { append("Para: ").append(it).append('\n') }
        append('\n')
        lines.filter { it.first.isNotBlank() }.forEach { (q, name) -> append("• ").append(q).append(" · ").append(name.trim()).append('\n') }
        append('\n').append("Gracias.")
    }

    /** El enlace que abre WhatsApp con el pedido escrito para ese número (ya con el código del país). */
    fun whatsappUrl(number: String, text: String): String = "https://wa.me/$number?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    /** Las líneas del pedido por recibir, de una fila del pedido sugerido (con su presentación y el último costo). */
    fun orderLine(productId: Long, qty: Double, pack: Pack?, unitCost: Long): OrderLine =
        if (pack != null) OrderLine(productId, qty, Math.round(unitCost * pack.qty), pack.name, pack.qty) else OrderLine(productId, qty, unitCost)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val lineList = ListSerializer(OrderLine.serializer())
    fun encode(lines: List<OrderLine>): String = json.encodeToString(lineList, lines)
    fun parse(s: String): List<OrderLine> = if (s.isBlank()) emptyList() else runCatching { json.decodeFromString(lineList, s) }.getOrDefault(emptyList())

    /** Un principal de la red del local de antes de los pedidos por recibir no los conoce. */
    fun needsNewPrincipal(op: Op) = op is Op.SavePurchaseOrder || op is Op.DeletePurchaseOrder
    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para guardar pedidos por recibir"

    /** "Antes de registrar": las líneas que se guardan (sin las que no tienen cantidad). Lanza el problema si no se puede. */
    fun check(lines: List<OrderLine>): List<OrderLine> {
        val ok = lines.filter { it.qty > 0 }
        if (ok.isEmpty()) throw RuleException("El pedido no tiene productos")
        if (ok.any { it.cost < 0 }) throw RuleException("El costo no puede ser negativo")
        if (ok.any { it.qty > 1_000_000 }) throw RuleException("Revisa las cantidades del pedido")
        return ok
    }
}
