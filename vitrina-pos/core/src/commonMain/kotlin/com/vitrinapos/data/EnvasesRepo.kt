package com.vitrinapos.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOne
import com.vitrinapos.db.EnvaseLink
import com.vitrinapos.db.EnvaseMove
import com.vitrinapos.db.EnvaseType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

// Envases retornables (74): lo que hace cada operación en la base de datos (dentro de la transacción) y lo que leen las pantallas.

private fun Repository.typeOrFail(id: Long): EnvaseType = db.envaseQueries.typeById(id).executeAsOneOrNull() ?: throw RuleException("Ese envase no existe")

private fun Repository.addMove(
    t: EnvaseType, kind: String, qty: Int, empty: Int, street: Int, deposit: Long, amount: Long, now: Long, by: String, device: String,
    saleId: Long? = null, clientId: Long? = null, clientName: String = "", supplierId: Long? = null, payableId: Long? = null, credit: Long = 0,
    reason: String = "", note: String = "", branch: Long? = null,
): Long {
    db.envaseQueries.moveInsert(t.id, kind, qty.toLong(), empty.toLong(), street.toLong(), deposit, amount, saleId, clientId, clientName.take(80), supplierId, payableId, credit,
        reason, note.take(200), by, device, now, now)
    val id = lastRowId()
    if (branch != null) tagBranch("envaseMove", id, branch) else tagBranch("envaseMove", id)
    return id
}

internal fun Repository.saveEnvaseTypeLocal(op: Op.SaveEnvaseType, now: Long): Long {
    val name = op.name.trim().take(60).ifBlank { throw RuleException("Escribe el nombre del envase (por ejemplo, Casco Presidente 650 ml)") }
    if (op.deposit <= 0) throw RuleException("Escribe el depósito del envase")
    if (op.perCase < 0 || op.perCase > 500) throw RuleException("Revisa cuántos van en una caja")
    op.supplierId?.let { db.supplierQueries.selectById(it).executeAsOneOrNull() ?: throw RuleException("Ese proveedor no existe") }
    val others = db.envaseQueries.types().executeAsList().filter { it.id != op.id }
    if (others.any { it.name.equals(name, true) && it.active == 1L }) throw RuleException("Ya hay un envase con ese nombre")
    val emoji = op.emoji.trim().take(8)
    if (op.id == null) {
        db.envaseQueries.typeInsert(name, emoji, op.deposit, op.supplierId, op.perCase.toLong(), if (op.active) 1 else 0, now, now)
        return db.envaseQueries.lastId().executeAsOne()
    }
    typeOrFail(op.id)
    db.envaseQueries.typeUpdate(name, emoji, op.deposit, op.supplierId, op.perCase.toLong(), if (op.active) 1 else 0, now, op.id)
    return op.id
}

internal fun Repository.setProductEnvasesLocal(op: Op.SetProductEnvases, now: Long) {
    val p = db.productQueries.selectById(op.productId).executeAsOneOrNull() ?: throw RuleException("Ese producto no existe")
    val packs = Packs.presentations(p).map { it.name.trim().lowercase() }
    val seen = HashSet<String>()
    for (l in op.links) {
        typeOrFail(l.envaseId)
        if (l.qty <= 0 || l.qty > 1000 || l.qty != Math.floor(l.qty)) throw RuleException("Revisa cuántos envases lleva (un número entero)")
        val pack = l.pack.trim()
        if (pack.isNotEmpty() && pack.lowercase() !in packs) throw RuleException("$pack no es una presentación de ${p.name}")
        if (!seen.add("${pack.lowercase()}:${l.envaseId}")) throw RuleException("Ese envase está repetido")
    }
    db.envaseQueries.linkDeleteOf(op.productId)
    for (l in op.links) db.envaseQueries.linkInsert(op.productId, l.pack.trim(), l.envaseId, l.qty, now, now)
}

/**
 * La venta: revisa los envases y devuelve lo que se cobra (+) o se descuenta (−) por ellos. Va dentro de la transacción de
 * la venta, antes de guardarla.
 */
internal fun Repository.envaseNetForSale(op: Op.RecordSale): Long {
    if (op.envases.isEmpty()) return 0
    for (e in op.envases) {
        typeOrFail(e.envaseId)
        if (e.out < 0 || e.back < 0 || e.deposit < 0 || e.out > 100_000 || e.back > 100_000) throw RuleException("Revisa los envases")
    }
    if (op.envases.map { it.envaseId }.toSet().size != op.envases.size) throw RuleException("Revisa los envases")
    return Envases.net(op.envases)
}

/** La venta ya guardada: cada envase que salió y cada uno que trajo el cliente queda en el libro. */
internal fun Repository.recordSaleEnvases(op: Op.RecordSale, saleId: Long, number: Long) {
    for (e in op.envases) {
        val t = typeOrFail(e.envaseId)
        val note = "Venta #$number"
        if (e.out > 0) {
            val (em, st) = Envases.deltas(Envases.SALE, e.out)
            addMove(t, Envases.SALE, e.out, em, st, e.deposit, e.out * e.deposit, op.createdAt, op.userName, op.deviceId, saleId, op.clientId, op.clientName, note = note)
        }
        if (e.back > 0) {
            val (em, st) = Envases.deltas(Envases.BROUGHT, e.back)
            addMove(t, Envases.BROUGHT, e.back, em, st, e.deposit, -e.back * e.deposit, op.createdAt, op.userName, op.deviceId, saleId, op.clientId, op.clientName, note = note)
        }
    }
}

/** Se anuló la venta: sus envases dejan de contar (el dinero sale de la caja con la venta). */
internal fun Repository.voidSaleEnvases(saleId: Long, now: Long) { db.envaseQueries.voidOfSale(now, saleId) }

internal fun Repository.returnEnvasesLocal(op: Op.ReturnEnvases, now: Long): Long {
    val items = op.items.filter { it.back > 0 }
    if (items.isEmpty()) throw RuleException("Escribe cuántos envases trajo")
    if (items.map { it.envaseId }.toSet().size != items.size) throw RuleException("Revisa los envases")
    val client = op.clientId?.let { db.clientQueries.selectById(it).executeAsOneOrNull() ?: throw RuleException("Ese cliente no existe") }
    val types = items.map { typeOrFail(it.envaseId) }
    // El depósito que se le dijo al cliente en el equipo (puede venir sin internet); si no viene, el de ahora.
    val deps = items.mapIndexed { i, e -> if (e.deposit > 0) e.deposit else types[i].deposit }
    val amount = items.indices.sumOf { items[it].back * deps[it] }
    if (items.any { it.back > 100_000 }) throw RuleException("Revisa cuántos envases trajo")
    val session = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull() ?: throw RuleException("Para devolver el dinero abre la caja de este equipo")
    if (amount > expectedCashSync(session)) throw RuleException("No hay suficiente efectivo en la caja para devolver ${Money.format(amount, currentSettings().currencySymbol)}")
    val by = op.user.ifBlank { userName }
    val what = items.indices.joinToString(" · ") { "${items[it].back} ${types[it].name}" }
    val who = client?.name ?: op.clientName.trim()
    db.cashSessionQueries.insertMove(session.id, CashMoveType.REFUND, amount, ("Devolución de envases · $what" + if (who.isNotBlank()) " · $who" else "").take(200), by, now)
    db.cashSessionQueries.setLastMove("", Envases.CASH_REF)
    items.forEachIndexed { i, e ->
        val (em, st) = Envases.deltas(Envases.RETURNED, e.back)
        addMove(types[i], Envases.RETURNED, e.back, em, st, deps[i], -e.back * deps[i], now, by, op.deviceId, clientId = client?.id, clientName = who)
    }
    return amount
}

internal fun Repository.envaseTruckLocal(op: Op.EnvaseTruck, now: Long): Long {
    val t = typeOrFail(op.envaseId)
    if (op.given < 0 || op.received < 0 || op.given > 1_000_000 || op.received > 1_000_000) throw RuleException("Revisa las cantidades")
    if (op.given == 0 && op.received == 0) throw RuleException("Escribe cuántos vacíos le das y cuántos llenos te trae")
    val supplierId = op.supplierId ?: t.supplierId
    val supplier = supplierId?.let { db.supplierQueries.selectById(it).executeAsOneOrNull() ?: throw RuleException("Ese proveedor no existe") }
    val diff = Envases.truckDiff(op.given, op.received, t.deposit)
    if (diff != 0L && supplier == null) throw RuleException("Elige el proveedor del camión: la diferencia de los depósitos va a su cuenta")
    val by = op.user.ifBlank { userName }
    val sym = currentSettings().currencySymbol
    var payableId: Long? = null
    var credit = 0L
    val qtyDiff = op.received - op.given
    if (diff > 0 && supplier != null) {
        // Primero se usa lo que el proveedor quedó debiendo de entregas anteriores; el resto se suma a su cuenta por pagar.
        val moves = db.envaseQueries.movesOk().executeAsList()
        val use = minOf(Envases.supplierCredit(moves, supplier.id), diff).coerceAtLeast(0)
        credit = -use
        val rest = diff - use
        if (rest > 0) {
            db.payableQueries.insert(Envases.PAYABLE_KIND, supplier.id, supplier.name, "Depósito de envases · $qtyDiff ${t.name}", "", null, null, rest, rest,
                now + Payables.DEFAULT_DAYS * 86_400_000L, "", (if (use > 0) "Se usó ${Money.format(use, sym)} que el proveedor debía en envases. " else "") + op.note.trim(), by, now, now)
            payableId = db.payableQueries.lastId().executeAsOne().also { tagBranch("payable", it) }
        }
    } else if (diff < 0 && supplier != null) {
        // Se le dieron más vacíos de los que trajo llenos: baja lo que se le debe por envases; lo que sobre queda a favor.
        var owed = -diff
        for (p in db.payableQueries.open().executeAsList().filter { it.kind == Envases.PAYABLE_KIND && it.supplierId == supplier.id && it.balance > 0 }.sortedBy { it.createdAt }) {
            if (owed == 0L) break
            val take = minOf(owed, p.balance)
            db.payableQueries.setBalance(p.balance - take, if (p.balance - take == 0L) Payables.PAID else Payables.OPEN, now, p.id)
            owed -= take
        }
        credit = owed
    }
    val note = op.note.trim()
    if (op.given > 0) {
        val (em, st) = Envases.deltas(Envases.TRUCK_OUT, op.given)
        addMove(t, Envases.TRUCK_OUT, op.given, em, st, t.deposit, if (op.received == 0) diff else 0, now, by, op.deviceId, supplierId = supplier?.id,
            payableId = if (op.received == 0) payableId else null, credit = if (op.received == 0) credit else 0, note = note)
    }
    if (op.received > 0) {
        addMove(t, Envases.TRUCK_IN, op.received, 0, 0, t.deposit, diff, now, by, op.deviceId, supplierId = supplier?.id, payableId = payableId, credit = credit, note = note)
    }
    return payableId ?: 0L
}

internal fun Repository.adjustEnvasesLocal(op: Op.AdjustEnvases, now: Long) {
    val t = typeOrFail(op.envaseId)
    if (op.target != Envases.EMPTY && op.target != Envases.STREET) throw RuleException("Elige qué contaste")
    if (op.reason !in Envases.reasons) throw RuleException("Elige el motivo")
    if (op.counted < 0 || op.counted > 1_000_000) throw RuleException("Revisa lo que contaste")
    val (empty, street) = Envases.balances(db.envaseQueries.movesOk().executeAsList())[t.id] ?: (0L to 0L)
    val now0 = if (op.target == Envases.EMPTY) empty else street
    val d = (op.counted - now0).toInt()
    if (d == 0) throw RuleException("El conteo es igual a lo que ya dice el programa")
    if (d > 0 && op.reason != Envases.COUNT) throw RuleException("Lo roto o perdido baja el conteo: para subirlo elige Conteo")
    val by = op.user.ifBlank { userName }
    addMove(t, Envases.ADJUST, kotlin.math.abs(d), if (op.target == Envases.EMPTY) d else 0, if (op.target == Envases.STREET) d else 0, t.deposit, 0, now, by,
        op.deviceId, reason = op.reason, note = op.note.trim())
}

// ---------------- Lo que leen las pantallas ----------------

/** Cambia cada vez que cambian los envases (tipos, productos o movimientos). */
fun Repository.envasesVersion(): Flow<Long> = db.envaseQueries.version().asFlow().mapToOne(io)

fun Repository.envaseTypes(): List<EnvaseType> = db.envaseQueries.types().executeAsList()
fun Repository.envaseLinks(): List<EnvaseLink> = db.envaseQueries.links().executeAsList()
fun Repository.envaseLinksOf(productId: Long): List<EnvaseLink> = db.envaseQueries.linksOf(productId).executeAsList()
fun Repository.envaseMovesOk(): List<EnvaseMove> = db.envaseQueries.movesOk().executeAsList()
fun Repository.envaseMovesOfSale(saleId: Long): List<EnvaseMove> = db.envaseQueries.movesOfSale(saleId).executeAsList()
fun Repository.envaseRecent(limit: Long = 30): List<EnvaseMove> = db.envaseQueries.recent(limit).executeAsList()

/** Lo que el cliente tiene en la calle por tipo. */
fun Repository.envasesOfClient(clientId: Long): Map<Long, Int> = Envases.clientLeft(db.envaseQueries.movesOfClient(clientId).executeAsList(), clientId)

/** Los llenos en la tienda de cada tipo: la existencia de los productos que lo llevan (por unidad y por presentación). */
fun Repository.envaseFulls(): Map<Long, Long> {
    val products = db.productQueries.selectActive().executeAsList().associateBy { it.id }
    val out = HashMap<Long, Long>()
    for (l in envaseLinks()) {
        val p = products[l.productId]?.takeIf { it.trackStock == 1L && it.stock > 0 } ?: continue
        val n = if (l.pack.isEmpty()) p.stock * l.qty
            else Packs.presentations(p).firstOrNull { it.name.trim().equals(l.pack, true) }?.let { k -> Math.floor(p.stock / k.qty) * l.qty } ?: 0.0
        out[l.envaseId] = (out[l.envaseId] ?: 0L) + Math.round(n)
    }
    return out
}

suspend fun Repository.envaseSummary(now: Long = Time.now()): Envases.Summary = withContext(io) {
    val suppliers = db.supplierQueries.selectAll().executeAsList().associate { it.id to it.name }
    val from = Time.startOfMonth(now)
    Envases.summary(envaseTypes(), envaseMovesOk(), envaseFulls(), suppliers, from, Payables.nextMonth(from))
}

/** El bloque del ticket de una venta ya guardada (null si la venta no tiene envases). */
fun Repository.envaseTicketForSale(saleId: Long, clientId: Long?): EnvaseTicket? {
    val moves = envaseMovesOfSale(saleId).filter { it.status == Envases.OK }
    if (moves.isEmpty()) return null
    val types = envaseTypes().associateBy { it.id }
    val items = moves.groupBy { it.envaseId }.map { (id, l) ->
        EnvaseQty(id, l.filter { it.kind == Envases.SALE }.sumOf { it.qty }.toInt(), l.filter { it.kind == Envases.BROUGHT }.sumOf { it.qty }.toInt(),
            l.firstOrNull()?.deposit ?: types[id]?.deposit ?: 0)
    }
    // Lo que le queda al cliente: lo que tiene ahora (con esta venta ya en el libro).
    val left = clientId?.let { envasesOfClient(it) } ?: emptyMap()
    return envaseTicket(items, types, left, currentSettings().currencySymbol)
}

/** El bloque del ticket con los envases de la venta y lo que le queda al cliente (por tipo). */
fun envaseTicket(items: List<EnvaseQty>, types: Map<Long, EnvaseType>, left: Map<Long, Int>, sym: String): EnvaseTicket? {
    if (items.isEmpty() && left.isEmpty()) return null
    val deposits = items.filter { it.out > 0 }.map { Triple(Envases.childLabel(types[it.envaseId]?.name ?: "Envase"), it.out, it.out * it.deposit) }
    val leftLines = left.filter { it.value > 0 }.mapNotNull { (id, q) -> types[id]?.let { Envases.leftText(it.name, q, it.deposit, sym) } }
    return EnvaseTicket(deposits, items.sumOf { it.back }, items.sumOf { it.back * it.deposit }, leftLines).takeIf { !it.isEmpty }
}

// ---------------- Lo que hacen las pantallas ----------------

private fun kotlinx.serialization.json.JsonElement.envId(): Long = jsonPrimitive.long

suspend fun Repository.saveEnvaseType(id: Long?, name: String, emoji: String, deposit: Long, supplierId: Long?, perCase: Int = 0, active: Boolean = true): Long =
    envaseOp(Op.SaveEnvaseType(id, name, emoji, deposit, supplierId, perCase, active, userName)).envId()

suspend fun Repository.setProductEnvases(productId: Long, links: List<EnvaseLinkIn>) { envaseOp(Op.SetProductEnvases(productId, links, userName)) }

/** "Devolver envases": devuelve lo que salió de la caja. */
suspend fun Repository.returnEnvases(items: List<EnvaseQty>, clientId: Long?, clientName: String): Long =
    envaseOp(Op.ReturnEnvases(items, clientId, clientName, deviceId, userName, at = Time.now())).envId()

/** "Llegó el camión": devuelve el id de la cuenta por pagar (0 si no hubo). */
suspend fun Repository.envaseTruck(envaseId: Long, given: Int, received: Int, supplierId: Long?, note: String = ""): Long =
    envaseOp(Op.EnvaseTruck(envaseId, given, received, supplierId, note, deviceId, userName)).envId()

suspend fun Repository.adjustEnvases(envaseId: Long, target: String, counted: Int, reason: String, note: String = "") {
    envaseOp(Op.AdjustEnvases(envaseId, target, counted, reason, note, deviceId, userName))
}
