package com.vitrinapos.data

import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

// Recibir mercancía (74): lo que hace cada operación en la base de datos (dentro de la transacción) y lo que piden las pantallas.

/** "Guardar y seguir luego" (o quitar el pedido al terminar). Devuelve el id del pedido. */
internal fun Repository.saveReceivingLocal(op: Op.SaveReceiving, now: Long): Long {
    if (op.close) {
        // Lo que faltó no se deja pendiente: el pedido se quita (si ya no está, no pasa nada).
        val id = op.orderId ?: throw RuleException("Ese pedido ya no está")
        db.purchaseOrderQueries.remove(id)
        return id
    }
    val draft = op.draft ?: throw RuleException("No hay nada recibido para guardar")
    Receiving.check(draft.lines)
    val text = Receiving.encode(draft.copy(by = op.user, at = now, ncf = draft.ncf.trim().uppercase()))
    if (op.orderId != null) {
        db.purchaseOrderQueries.byId(op.orderId).executeAsOneOrNull() ?: throw RuleException("Ese pedido ya se recibió o se quitó")
        db.purchaseOrderQueries.setReceiving(text, op.user, now, op.orderId)
        return op.orderId
    }
    // Sin pedido: queda como un pedido sin líneas, con lo que se lleva recibido (así otro equipo lo sigue).
    if (draft.lines.isEmpty()) throw RuleException("Escanea lo que llegó antes de guardar")
    val supplier = op.supplierId?.let { db.supplierQueries.selectById(it).executeAsOneOrNull() }
    db.purchaseOrderQueries.insertReceiving(supplier?.id, supplier?.name ?: op.supplierName.trim(), 1, op.user, now, now, text)
    return db.purchaseOrderQueries.lastId().executeAsOne().also { tagBranch("purchaseOrder", it) }
}

/**
 * "Terminar": lo que llegó entra como una compra (existencias, costo promedio, kardex, 606 y, a crédito, Por pagar), se ponen
 * los precios elegidos y el pedido queda con lo que faltó (o se quita si llegó todo). Devuelve el id de la compra.
 */
internal fun Repository.receiveGoodsLocal(op: Op.ReceiveGoods, now: Long): Long {
    Receiving.check(op.lines)
    if (op.paymentMethod != PaymentMethods.CASH && op.paymentMethod != PaymentMethods.CREDIT) throw RuleException("Elige si se pagó al contado o a crédito")
    val order = op.orderId?.let { db.purchaseOrderQueries.byId(it).executeAsOneOrNull() ?: throw RuleException("Ese pedido ya se recibió o se quitó") }
    val lines = Receiving.purchaseLines(op.lines)
    if (lines.isEmpty()) throw RuleException("No llegó nada: escanea lo que llegó antes de terminar")
    for (l in lines) {
        val p = db.productQueries.selectById(l.productId).executeAsOneOrNull() ?: throw RuleException("Un producto de lo recibido ya no existe")
        if (p.serialized == 1L) throw RuleException("${p.fullName} lleva IMEI: recíbelo con Nueva compra")
    }
    val supplier = op.supplierId?.let { db.supplierQueries.selectById(it).executeAsOneOrNull() }
    val name = supplier?.name ?: op.supplierName.trim()
    val rnc = op.supplierRnc.ifBlank { supplier?.docId.orEmpty() }
    val note = if (order != null) "Recibido del pedido #${order.id}" else "Recibido con el escáner"
    val purchaseId = savePurchaseLocal(
        Op.SavePurchase(supplier?.id, name, rnc, op.ncf, op.docDate, lines, op.tax, op.paymentMethod, note, op.user,
            dueAt = if (op.paymentMethod == PaymentMethods.CREDIT) op.dueAt ?: Receiving.dueAt(op.docDate) else null, branchId = op.branchId),
        now,
    )
    val inLines = lines.map { it.productId }.toSet()
    for (c in op.prices.distinctBy { it.id }) {
        // Solo los productos que llegaron, con el costo ya puesto por la compra.
        if (c.price <= 0 || c.id !in inLines) continue
        val p = db.productQueries.selectById(c.id).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: continue
        if (p.price == c.price) continue
        db.productQueries.update(p.name, p.code, p.categoryId, p.supplierId, p.cost, c.price, p.minStock, p.unit, p.taxable, p.trackStock,
            p.imagePath, p.description, maxOf(now, p.createdAt + 1), p.id)
    }
    // Lo que llegó de este proveedor y no tenía proveedor queda con él (para el próximo pedido sugerido).
    if (supplier != null) for (pid in inLines) db.productQueries.selectById(pid).executeAsOneOrNull()?.takeIf { it.supplierId == null }?.let { q ->
        db.productQueries.update(q.name, q.code, q.categoryId, supplier.id, q.cost, q.price, q.minStock, q.unit, q.taxable, q.trackStock, q.imagePath, q.description,
            maxOf(now, q.updatedAt), q.id)
    }
    if (order != null) {
        val left = Receiving.remaining(op.lines)
        if (left.isEmpty()) db.purchaseOrderQueries.remove(order.id)
        else {
            val number = db.inventoryQueries.purchaseById(purchaseId).executeAsOneOrNull()?.number
            db.purchaseOrderQueries.setRemaining(SupplierOrders.encode(left), "Faltó al recibir el ${Time.date(now)}" + (number?.let { " (compra #$it)" } ?: ""),
                op.user, now, order.id)
        }
    }
    return purchaseId
}

/** La actividad: qué se hizo al recibir mercancía. */
internal fun Repository.describeReceiving(op: Op): Pair<String, String>? {
    fun join(vararg parts: String?) = parts.filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
    return when (op) {
        is Op.SaveReceiving -> if (op.close) op.orderId?.let { db.purchaseOrderQueries.byId(it).executeAsOneOrNull() }?.let {
            "Cerró un pedido sin lo que faltó" to join("Pedido #${it.id}", it.supplierName.ifBlank { SupplierOrders.NO_SUPPLIER })
        } else op.draft?.let { d ->
            "Guardó lo recibido de un pedido" to join(op.orderId?.let { "Pedido #$it" } ?: "Sin pedido", op.supplierName.ifBlank { SupplierOrders.NO_SUPPLIER },
                Receiving.totals(d.lines).let { t -> "${t.checked} de ${t.lines} revisados" })
        }
        is Op.ReceiveGoods -> {
            val got = op.lines.count { it.arrived > 0 }
            "Recibió mercancía" to join(op.orderId?.let { "Pedido #$it" }, op.supplierName, op.ncf, "$got ${if (got == 1) "producto" else "productos"}",
                op.prices.size.takeIf { it > 0 }?.let { "$it ${if (it == 1) "precio cambiado" else "precios cambiados"}" })
        }
        else -> null
    }
}

// ================= Lo que piden las pantallas =================

/** "Guardar y seguir luego": guarda lo recibido en el pedido (sin pedido, crea uno). Devuelve el id del pedido. */
suspend fun Repository.saveReceiving(orderId: Long?, supplierId: Long?, supplierName: String, draft: ReceiveDraft): Long =
    runOp(Op.SaveReceiving(orderId, supplierId, supplierName, draft, user = userName)).jsonPrimitive.long

/** Lo que faltó no se deja pendiente: el pedido se quita. */
suspend fun Repository.closeReceivedOrder(orderId: Long) {
    runOp(Op.SaveReceiving(orderId, null, "", close = true, user = userName))
}

/** "Terminar": entra la compra, cambia los precios y deja lo que faltó en el pedido. Devuelve el id de la compra. */
suspend fun Repository.receiveGoods(
    orderId: Long?, supplierId: Long?, supplierName: String, ncf: String, docDate: Long, lines: List<ReceiveLine>, tax: Long, paymentMethod: String,
    dueAt: Long?, prices: List<PriceChange>, supplierRnc: String = "",
): Long = runOp(Op.ReceiveGoods(orderId, supplierId, supplierName, supplierRnc, ncf.trim().uppercase(), docDate, lines, tax, paymentMethod, dueAt, prices, user = userName))
    .jsonPrimitive.long

/** La compra con su número (para el resumen). */
suspend fun Repository.purchaseNumber(id: Long): Long? = withContext(platform.io) { db.inventoryQueries.purchaseById(id).executeAsOneOrNull()?.number }
