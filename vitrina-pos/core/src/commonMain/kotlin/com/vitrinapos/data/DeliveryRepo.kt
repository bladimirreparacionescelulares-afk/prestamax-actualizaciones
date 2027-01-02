package com.vitrinapos.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOne
import com.vitrinapos.db.AppUser
import com.vitrinapos.db.Courier
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.util.UUID

// Pedidos a domicilio (80): lo que hace cada operación en la base de datos (dentro de la transacción) y lo que leen las pantallas.

private fun Repository.deliveryOrFail(id: Long): com.vitrinapos.db.Delivery =
    db.deliveryQueries.byId(id).executeAsOneOrNull() ?: throw RuleException("Ese pedido no existe")

/** Quien hace la operación (null = el dueño o un negocio sin usuarios). */
private fun Repository.actor(userId: Long?): AppUser? = userId?.let { db.appUserQueries.selectById(it).executeAsOneOrNull() }

private fun Repository.courierUser(id: Long): AppUser {
    val u = db.appUserQueries.selectById(id).executeAsOneOrNull() ?: throw RuleException("Ese mensajero no existe")
    if (u.role != Roles.COURIER) throw RuleException("${u.name} no es mensajero: cámbiale el rol en Usuarios")
    if (u.active != 1L) throw RuleException("${u.name} está desactivado")
    return u
}

internal fun Courier?.rules() = if (this == null) CourierRules() else CourierRules(fee, byZone == 1L, canCard == 1L, canCredit == 1L, shareLocation == 1L)

/** Un mensajero solo toca sus pedidos. */
private fun Repository.checkCourierOwns(d: com.vitrinapos.db.Delivery, by: AppUser?) {
    if (by?.role == Roles.COURIER && d.courierId != by.id) throw RuleException("Ese pedido es de otro mensajero")
}

internal fun Repository.saveDeliveryLocal(op: Op.SaveDelivery, now: Long): Long {
    if (op.id == null && op.uid.isNotBlank()) db.deliveryQueries.byUid(op.uid).executeAsOneOrNull()?.let { return it.id }
    val s = currentSettings()
    val client = op.clientId?.let { db.clientQueries.selectById(it).executeAsOneOrNull() ?: throw RuleException("Ese cliente no existe") }
    val name = (client?.name ?: op.clientName).trim().take(80).ifBlank { throw RuleException("Escribe el nombre del cliente") }
    val address = op.address.trim().take(200).ifBlank { throw RuleException("Escribe la dirección") }
    if (op.lines.isEmpty()) throw RuleException("Agrega los productos del pedido")
    op.lines.forEach { l ->
        if (l.qty <= 0) throw RuleException("${l.name}: la cantidad debe ser mayor que cero")
        if (l.price < 0) throw RuleException("${l.name}: el precio no puede ser negativo")
    }
    if (op.fee < 0) throw RuleException("Revisa lo que se cobra del envío")
    if (op.changeFor < 0) throw RuleException("Revisa el cambio")
    if (op.pay !in DeliveryPay.valid) throw RuleException("Elige cómo va a pagar")
    if (op.weigh.any { it !in op.lines.indices }) throw RuleException("Revisa lo que se pesa al preparar")
    if (op.origin.isNotBlank() && op.origin !in DeliveryOrigin.valid) throw RuleException("Revisa por dónde llegó el pedido")
    val courier = op.courierId?.let { courierUser(it) }
    val total = Delivery.total(op.lines, op.fee, op.zone, s)
    // Fiao: solo a un cliente con crédito y dentro de su límite (se vuelve a revisar al entregarlo).
    if (op.pay == DeliveryPay.CREDIT) {
        val owed = client?.let { db.saleQueries.balanceOfClient(it.id).executeAsOne() } ?: 0L
        Delivery.creditProblem(total, null, client?.id, name, client?.creditLimit ?: 0, owed, s.currencySymbol)?.let { throw RuleException(it) }
    }
    val acc = if (op.pay == DeliveryPay.PAID) (transferAccount(op.accountId)?.id ?: op.accountId) else null
    val phone = op.phone.trim().ifBlank { client?.phone.orEmpty() }.take(30)
    val by = op.user.ifBlank { userName }
    // Vitrina Pedidos: la nota de cada producto, limpia (como la manda la página).
    val items = Delivery.encodeItems(op.lines.map { if (it.note.isEmpty()) it else it.copy(note = Shop.cleanNote(it.note)) })
    val weigh = Delivery.encodeWeigh(op.weigh)
    if (op.id == null) {
        val number = db.deliveryQueries.nextNumber().executeAsOne()
        db.deliveryQueries.insert(op.uid.ifBlank { UUID.randomUUID().toString() }, number, op.origin, client?.id, name, phone, address, op.reference.trim().take(160),
            op.mapLink.trim().take(400), op.zone.trim().take(60), items, weigh, op.fee, total, op.pay, op.changeFor, acc, op.payRef.trim().take(40), op.note.trim().take(300),
            courier?.id, courier?.name.orEmpty(), op.userId, by, op.deviceId, now, now)
        val id = db.deliveryQueries.lastId().executeAsOne()
        tagBranch("delivery", id)
        if (op.wholesale) db.deliveryQueries.setWholesale(1, id)
        return id
    }
    val d = deliveryOrFail(op.id)
    if (!DeliveryStatus.editable(d.status)) throw RuleException("El pedido #${d.number} ya ${if (d.status == DeliveryStatus.OUT) "salió" else "está ${DeliveryStatus.label(d.status).lowercase()}"}: ya no se cambia")
    // Vitrina Pedidos (83): pagado con tarjeta en la app, no baja de lo que pagó ni deja de estar pagado.
    if (d.pay == DeliveryPay.ONLINE && op.pay != DeliveryPay.ONLINE) throw RuleException("Este pedido ya se pagó con tarjeta en la app")
    checkShopEdit(d.id, total)
    db.deliveryQueries.edit(op.origin, client?.id, name, phone, address, op.reference.trim().take(160), op.mapLink.trim().take(400), op.zone.trim().take(60), items, weigh,
        op.fee, total, op.pay, op.changeFor, acc, op.payRef.trim().take(40), op.note.trim().take(300), courier?.id, courier?.name.orEmpty(), now, d.id)
    db.deliveryQueries.setWholesale(if (op.wholesale) 1 else 0, d.id)
    return d.id
}

internal fun Repository.weighDeliveryLocal(op: Op.WeighDelivery, now: Long) {
    val d = deliveryOrFail(op.id)
    if (!DeliveryStatus.editable(d.status)) throw RuleException("El pedido #${d.number} ya salió")
    val lines = Delivery.items(d.items).toMutableList()
    val weigh = Delivery.parseWeigh(d.weigh).toMutableSet()
    for ((i, q) in op.weights) {
        val l = lines.getOrNull(i) ?: throw RuleException("Revisa lo que se pesó")
        if (q <= 0 || q > 10_000) throw RuleException("${l.name}: revisa el peso")
        lines[i] = l.copy(qty = Math.round(q * 1000) / 1000.0)
        weigh.remove(i)
    }
    db.deliveryQueries.setItems(Delivery.encodeItems(lines), Delivery.encodeWeigh(weigh), Delivery.total(lines, d.fee, d.zone, currentSettings()), now, d.id)
}

internal fun Repository.moveDeliveryLocal(op: Op.MoveDelivery, now: Long) {
    val d = deliveryOrFail(op.id)
    val by = actor(op.userId)
    val name = op.user.ifBlank { userName }
    // Solo el mensajero: con el mismo estado, cambiar el mensajero (antes de salir).
    if (op.status == d.status && op.courierId != null && op.courierId != d.courierId) {
        if (d.status == DeliveryStatus.OUT || !DeliveryStatus.editable(d.status)) throw RuleException("El pedido #${d.number} ya salió con ${d.courierName}")
        val c = courierUser(op.courierId)
        db.deliveryQueries.setCourier(c.id, c.name, now, d.id)
        return
    }
    if (op.status == d.status) return
    if (!DeliveryStatus.canMove(d.status, op.status)) throw RuleException("El pedido #${d.number} está ${DeliveryStatus.label(d.status).lowercase()}")
    when (op.status) {
        DeliveryStatus.PREP -> db.deliveryQueries.setPreparing(name, now, now, d.id)
        DeliveryStatus.OUT -> {
            // "Salir con este": el mensajero sale con lo suyo; la tienda elige el mensajero al marcar "Salió".
            val courierId = if (by?.role == Roles.COURIER) by.id else op.courierId ?: d.courierId ?: throw RuleException("Elige el mensajero")
            if (by?.role == Roles.COURIER && d.courierId != null && d.courierId != by.id) throw RuleException("Ese pedido es de otro mensajero")
            val c = courierUser(courierId)
            val pending = Delivery.parseWeigh(d.weigh).mapNotNull { Delivery.items(d.items).getOrNull(it)?.name }
            if (pending.isNotEmpty()) throw RuleException("Falta pesar: ${pending.joinToString(", ")}")
            db.deliveryQueries.setOut(c.id, c.name, now, now, d.id)
        }
        DeliveryStatus.NEW -> db.deliveryQueries.setAgain(now, d.id)
        DeliveryStatus.VOID -> db.deliveryQueries.setVoid(op.reason.trim().take(200).ifBlank { "Anulado" }, now, now, d.id)
        else -> throw RuleException("Revisa el estado del pedido")
    }
}

/**
 * "Entregado y cobrado": se registra la venta del pedido con el envío aparte (ITBIS, e-CF, existencia y reportes como en
 * Vender). La venta queda en el equipo del mensajero ([Delivery.saleDevice]): ninguna caja la cuenta hasta que él entrega
 * el efectivo. En un equipo sin conexión solo queda marcado (la venta la hace la nube o el principal al recibirlo).
 */
internal fun Repository.chargeDeliveryLocal(op: Op.ChargeDelivery, now: Long): Long {
    val d = deliveryOrFail(op.id)
    val by = actor(op.userId)
    checkCourierOwns(d, by)
    if (d.status == DeliveryStatus.DONE) throw RuleException("El pedido #${d.number} ya se entregó")
    if (d.status !in setOf(DeliveryStatus.NEW, DeliveryStatus.PREP, DeliveryStatus.OUT)) throw RuleException("El pedido #${d.number} está ${DeliveryStatus.label(d.status).lowercase()}")
    Delivery.parseWeigh(d.weigh).mapNotNull { Delivery.items(d.items).getOrNull(it)?.name }.takeIf { it.isNotEmpty() }?.let { throw RuleException("Falta pesar: ${it.joinToString(", ")}") }
    val s = currentSettings()
    val sym = s.currencySymbol
    val lines = Delivery.items(d.items)
    val total = Delivery.total(lines, d.fee, d.zone, s)
    // Vitrina Pedidos (83): lo que pagó con tarjeta en la app y los puntos que apartó (el mensajero cobra solo lo que falta).
    val app = if (remote == null) shopChargeOf(d, total) else null
    val split = ShopPay.Split(total, app?.prepaid ?: 0, app?.pointsMoney ?: 0)
    if (split.over > 0) throw RuleException("El pedido #${d.number} quedó en ${Money.format(total, sym)} y ya se pagaron ${Money.format(split.prepaid, sym)} con tarjeta en la app: revisa el pedido")
    val due = split.due
    // Ya pagó por transferencia: la venta va con esa transferencia (por confirmar en Caja y bancos). Ya pagó todo en la app:
    // con tarjeta (y puntos) o solo con puntos.
    val method = when {
        d.pay == DeliveryPay.PAID -> PaymentMethods.TRANSFER
        app != null && due == 0L -> if (split.prepaid > 0) PaymentMethods.CARD else Loyalty.METHOD
        d.pay == DeliveryPay.ONLINE && remote != null -> PaymentMethods.CARD
        else -> op.method
    }
    val rules = if (by?.role == Roles.COURIER && !DeliveryPay.prepaid(d.pay)) db.deliveryQueries.courierOf(by.id).executeAsOneOrNull().rules() else null
    val client = d.clientId?.let { db.clientQueries.selectById(it).executeAsOneOrNull() }
    val owed = client?.let { db.saleQueries.balanceOfClient(it.id).executeAsOne() } ?: 0L
    val received = if (method == PaymentMethods.CASH) (if (op.received <= 0) due else op.received) else 0L
    if (method != Loyalty.METHOD && !(method == PaymentMethods.CARD && due == 0L))
        Delivery.chargeProblem(method, due, received, rules, client?.id, client?.name ?: d.clientName, client?.creditLimit ?: 0, owed, sym)?.let { throw RuleException(it) }
    val accountId = if (method == PaymentMethods.TRANSFER) (op.accountId ?: d.accountId) else null
    val ref = when (method) {
        PaymentMethods.CARD -> listOf(op.cardAuth.trim().takeIf { it.isNotEmpty() }?.let { "Aprob. $it" }, op.cardLast4.filter(Char::isDigit).takeLast(4).takeIf { it.isNotEmpty() }?.let { "**$it" })
            .filterNotNull().joinToString(" · ")
        PaymentMethods.TRANSFER -> op.payRef.trim().ifBlank { d.payRef }
        else -> ""
    }
    // Un equipo conectado que lo guarda sin conexión: solo se marca; la venta la registra la nube (o el principal) al llegar.
    if (remote != null) {
        db.deliveryQueries.setDelivered(method, total, received, op.cardAuth.trim().take(20), op.cardLast4.filter(Char::isDigit).takeLast(4), accountId, ref.take(40),
            op.photo.trim().take(200), null, null, now, now, d.id)
        return 0
    }
    // Vitrina Pedidos: pidió factura con RNC (crédito fiscal ya elegido al cobrar). Sin la facturación electrónica, nada.
    val fiscal = Delivery.fiscalFor(op.fiscal, s.fiscalEnabled)
    val pays = when (method) {
        PaymentMethods.CARD, PaymentMethods.TRANSFER -> if (due > 0) listOf(PayPart(method, due, accountId = accountId, ref = ref.take(40))) else emptyList()
        else -> emptyList()
    }
    // La venta: de quien tomó el pedido (sus comisiones), sin pedir la caja abierta ni frenar por existencias (ya salió de la
    // tienda); el límite del fiao ya se revisó arriba.
    val sale = Op.RecordSale(
        Delivery.saleLines(Delivery.withNotes(lines), d.fee, d.zone, s.deliveryFeeTaxable), d.clientId, d.clientName, 0, method, if (method == PaymentMethods.CREDIT) 0 else received,
        null, Delivery.saleDevice(d.courierId), d.userId, d.userName.ifBlank { op.user.ifBlank { userName } }, now, fiscal = fiscal, offline = true, allowNoStock = true, pays = pays,
        prepaid = listOfNotNull(app?.paymentId), pointsUsed = app?.points ?: 0, pointsPay = app?.pointsMoney ?: 0,
        // Venta al por mayor (86): el pedido que se tomó por mayor queda como venta por mayor (reportes, ticket, sin puntos).
        wholesale = d.wholesale == 1L, wholesaleBy = if (d.wholesale == 1L) "Pedido a domicilio #${d.number}" else "",
    )
    val saleId = insertDeliverySale(sale)
    val row = db.saleQueries.selectById(saleId).executeAsOne()
    db.deliveryQueries.setDelivered(method, row.total, received, op.cardAuth.trim().take(20), op.cardLast4.filter(Char::isDigit).takeLast(4), accountId, ref.take(40),
        op.photo.trim().take(200), saleId, row.number, now, now, d.id)
    return saleId
}

internal fun Repository.returnDeliveryLocal(op: Op.ReturnDelivery, now: Long) {
    val d = deliveryOrFail(op.id)
    checkCourierOwns(d, actor(op.userId))
    if (d.status != DeliveryStatus.OUT && d.status != DeliveryStatus.PREP) throw RuleException("El pedido #${d.number} está ${DeliveryStatus.label(d.status).lowercase()}")
    val reason = op.reason.trim().take(200).ifBlank { throw RuleException("Escribe por qué no lo recibió") }
    // No hubo venta (se registra al entregar): la existencia no se tocó y no hay nada que devolver a la caja.
    db.deliveryQueries.setReturned(reason, now, now, d.id)
}

/** "Recibir RD$…": el efectivo del mensajero entra a la caja abierta de este equipo. Devuelve el id de la entrega. */
internal fun Repository.handoverDeliveryLocal(op: Op.HandoverDelivery, now: Long): Long {
    val c = db.appUserQueries.selectById(op.courierId).executeAsOneOrNull() ?: throw RuleException("Ese mensajero no existe")
    val sym = currentSettings().currencySymbol
    val pending = db.deliveryQueries.cashPending(c.id).executeAsList()
    val picked = if (op.ids.isEmpty()) pending else pending.filter { it.id in op.ids.toSet() }
    if (op.ids.isNotEmpty() && picked.size != op.ids.toSet().size) throw RuleException("Algunos pedidos ya se recibieron en la caja: vuelve a abrir el cuadre")
    val amount = picked.sumOf { it.paid }
    if (amount <= 0) throw RuleException("${c.name} no tiene efectivo por entregar")
    if (amount != op.amount) throw RuleException("El efectivo de ${c.name} cambió: ahora son ${Money.format(amount, sym)}. Revisa y vuelve a recibir.")
    val session = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull() ?: throw RuleException("Para recibir el efectivo abre la caja de este equipo")
    val by = op.user.ifBlank { userName }
    val note = "Efectivo de delivery · ${c.name} · ${picked.size} ${if (picked.size == 1) "pedido" else "pedidos"} (" +
        picked.joinToString(", ") { "#${it.number}" }.take(120) + ")"
    db.cashSessionQueries.insertMove(session.id, CashMoveType.IN, amount, note.take(200), by, now)
    db.cashSessionQueries.setLastMove("", Delivery.CASH_REF)
    db.deliveryQueries.handoverInsert(c.id, c.name, amount, picked.size.toLong(), session.id, note.take(200), by, op.deviceId, now, now)
    val id = db.deliveryQueries.lastId().executeAsOne()
    tagBranch("deliveryHandover", id)
    picked.forEach { db.deliveryQueries.setHandover(id, now, it.id) }
    return id
}

/** La ubicación del mensajero: solo con su permiso encendido y mientras va en camino (si no, no se guarda). */
internal fun Repository.deliveryLocationLocal(op: Op.DeliveryLocation, now: Long) {
    val d = db.deliveryQueries.byId(op.id).executeAsOneOrNull() ?: return
    val courierId = d.courierId ?: return
    if (op.userId != null && op.userId != courierId && actor(op.userId)?.role == Roles.COURIER) return
    val share = db.deliveryQueries.courierOf(courierId).executeAsOneOrNull().rules().shareLocation
    if (!Delivery.sendsLocation(share, d.status)) return
    if (op.lat !in -90.0..90.0 || op.lng !in -180.0..180.0) return
    db.deliveryQueries.setLocation(op.lat, op.lng, op.at.coerceAtMost(now), now, d.id)
}

internal fun Repository.saveCourierLocal(op: Op.SaveCourier, now: Long) {
    val u = db.appUserQueries.selectById(op.courierUserId).executeAsOneOrNull() ?: throw RuleException("Ese usuario no existe")
    if (op.fee < 0) throw RuleException("Revisa lo que cobra por envío")
    fun b(v: Boolean) = if (v) 1L else 0L
    if (db.deliveryQueries.courierOf(u.id).executeAsOneOrNull() == null) {
        db.deliveryQueries.courierInsert(u.id, op.fee, b(op.byZone), b(op.canCard), b(op.canCredit), b(op.shareLocation), now, now)
    } else db.deliveryQueries.courierUpdate(op.fee, b(op.byZone), b(op.canCard), b(op.canCredit), b(op.shareLocation), now, u.id)
}

// ---------------- Lo que leen las pantallas ----------------

/** Cambia cada vez que cambian los pedidos a domicilio, las entregas de efectivo o los mensajeros. */
fun Repository.deliveriesVersion(): Flow<Long> = db.deliveryQueries.version().asFlow().mapToOne(io)

/** Los abiertos y los de hoy (y de ayer, para "Entregados hoy" después de medianoche no hace falta: se filtra por día). */
fun Repository.liveDeliveries(now: Long = Time.now()): List<com.vitrinapos.db.Delivery> =
    db.deliveryQueries.live(Time.startOfDay(now)).executeAsList().filter { it.branchId == branchId }

fun Repository.deliveryById(id: Long): com.vitrinapos.db.Delivery? = db.deliveryQueries.byId(id).executeAsOneOrNull()

/** Los pedidos de un mensajero: los que tiene por llevar y los de hoy. */
fun Repository.courierDeliveries(courierId: Long, now: Long = Time.now()): List<com.vitrinapos.db.Delivery> =
    db.deliveryQueries.ofCourier(courierId, Time.startOfDay(now)).executeAsList()

/** Los usuarios mensajeros activos. */
fun Repository.courierUsers(): List<AppUser> = users.value.ifEmpty { db.appUserQueries.selectAll().executeAsList() }
    .filter { it.role == Roles.COURIER && it.active == 1L }

fun Repository.courierRules(userId: Long): CourierRules = db.deliveryQueries.courierOf(userId).executeAsOneOrNull().rules()

/** El cuadre del mensajero de hoy (y el efectivo que tiene en la mano, de cualquier día). */
fun Repository.courierCuadre(courierId: Long, now: Long = Time.now()): CourierDay {
    val from = Time.startOfDay(now)
    val delivered = db.deliveryQueries.ofCourier(courierId, from).executeAsList().filter { it.status == DeliveryStatus.DONE && (it.deliveredAt ?: 0) >= from }
    val pending = db.deliveryQueries.cashPending(courierId).executeAsList()
    val transfers = delivered.filter { it.method == PaymentMethods.TRANSFER }.count { d ->
        val sid = d.saleId ?: return@count true
        db.bankQueries.paysBySale(sid).executeAsList().any { it.method == PaymentMethods.TRANSFER && it.status == Banks.PENDING }
    }
    return Delivery.cuadre(delivered.map(Delivery::row), pending.map(Delivery::row), courierRules(courierId), transfers)
}

/** Las direcciones de los pedidos de antes del cliente (la última primero, sin repetir). */
fun Repository.clientAddresses(clientId: Long): List<SavedAddress> =
    db.deliveryQueries.ofClient(clientId).executeAsList().map { SavedAddress(it.address, it.reference, it.mapLink, it.zone) }
        .filter { it.address.isNotBlank() }.distinctBy { it.address.trim().lowercase() }

/** Las líneas del pedido (CartLine). */
fun com.vitrinapos.db.Delivery.lines(): List<CartLine> = Delivery.items(items)

/** Las posiciones de las líneas que faltan por pesar. */
fun com.vitrinapos.db.Delivery.toWeigh(): List<Int> = Delivery.parseWeigh(weigh)

// ---------------- Lo que hacen las pantallas ----------------

private fun kotlinx.serialization.json.JsonElement.dId(): Long = jsonPrimitive.long

private val Repository.me: AppUser? get() = currentUser.value

suspend fun Repository.saveDelivery(op: Op.SaveDelivery): Long =
    deliveryOp(op.copy(userId = op.userId ?: me?.id, user = op.user.ifBlank { userName }, deviceId = op.deviceId.ifBlank { deviceId }, at = op.at ?: Time.now())).dId()

suspend fun Repository.weighDelivery(id: Long, weights: Map<Int, Double>) { deliveryOp(Op.WeighDelivery(id, weights, me?.id, userName)) }

suspend fun Repository.moveDelivery(id: Long, status: String, courierId: Long? = null, reason: String = "") {
    deliveryOp(Op.MoveDelivery(id, status, courierId, reason, me?.id, userName, Time.now()))
}

/** Devuelve el id de la venta (0 si se guardó sin conexión: la venta se registra al llegar). */
suspend fun Repository.chargeDelivery(id: Long, method: String, received: Long = 0, cardAuth: String = "", cardLast4: String = "", accountId: Long? = null,
                                      payRef: String = "", photo: String = "", fiscal: FiscalChoice? = null): Long =
    deliveryOp(Op.ChargeDelivery(id, method, received, cardAuth, cardLast4, accountId, payRef, photo, me?.id, userName, deviceId, Time.now(), fiscal)).dId()

suspend fun Repository.returnDelivery(id: Long, reason: String) { deliveryOp(Op.ReturnDelivery(id, reason, me?.id, userName, Time.now())) }

suspend fun Repository.handoverDelivery(courierId: Long, amount: Long, ids: List<Long>): Long =
    deliveryOp(Op.HandoverDelivery(courierId, amount, ids, me?.id, userName, deviceId, Time.now())).dId()

suspend fun Repository.sendDeliveryLocation(id: Long, lat: Double, lng: Double) { deliveryOp(Op.DeliveryLocation(id, lat, lng, Time.now(), me?.id, userName)) }

suspend fun Repository.saveCourier(userId: Long, rules: CourierRules) {
    deliveryOp(Op.SaveCourier(userId, rules.fee, rules.byZone, rules.canCard, rules.canCredit, rules.shareLocation, me?.id, userName))
}

/** Para las pantallas que no son suspend. */
suspend fun Repository.liveDeliveriesAsync(): List<com.vitrinapos.db.Delivery> = withContext(io) { liveDeliveries() }
