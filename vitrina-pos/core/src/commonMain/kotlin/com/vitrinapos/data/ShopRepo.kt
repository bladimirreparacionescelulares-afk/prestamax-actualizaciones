package com.vitrinapos.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOne
import com.vitrinapos.db.Product
import com.vitrinapos.db.ShopOrder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

// Vitrina Pedidos (81): lo que hace cada operación en la base (dentro de la transacción) y lo que leen las pantallas.
// El cálculo del carrito está en Shop (sin base de datos).

internal object ShopOps {
    fun permissionFor(op: Op.ShopOp): List<Permission> = when (op) {
        // Lo aplica la nube con lo que mandó la página; un equipo no lo manda (solo el dueño podría).
        is Op.PlaceShopOrder -> listOf(Permission.SETTINGS)
        // Aceptar o rechazar: quien atiende los pedidos a domicilio.
        is Op.AcceptShopOrder, is Op.RejectShopOrder -> listOf(Permission.SELL, Permission.ORDER_PREPARE)
        // Bloquear un teléfono: quien maneja los clientes o la configuración.
        is Op.BlockShopPhone -> listOf(Permission.SETTINGS, Permission.CLIENTS)
        // "En la app" de los productos: quien edita el catálogo o la configuración.
        is Op.SetShopItems -> listOf(Permission.CATALOG_EDIT, Permission.SETTINGS)
    }

    fun stamp(op: Op.ShopOp, name: String): Op = when (op) {
        is Op.PlaceShopOrder -> op
        is Op.AcceptShopOrder -> op.copy(user = name)
        is Op.RejectShopOrder -> op.copy(user = name)
        is Op.BlockShopPhone -> op.copy(user = name)
        is Op.SetShopItems -> op.copy(user = name)
    }

    fun apply(r: Repository, op: Op.ShopOp, now: Long): JsonElement = with(r) {
        when (op) {
            is Op.PlaceShopOrder -> JsonPrimitive(placeShopOrderLocal(op, deviceTime(op.at, now)))
            is Op.AcceptShopOrder -> { acceptShopOrderLocal(op, deviceTime(op.at, now)); JsonNull }
            is Op.RejectShopOrder -> { rejectShopOrderLocal(op, deviceTime(op.at, now)); JsonNull }
            is Op.BlockShopPhone -> { blockShopPhoneLocal(op, now); JsonNull }
            is Op.SetShopItems -> { setShopItemsLocal(op, now); JsonNull }
        }
    }

    fun describe(r: Repository, op: Op.ShopOp): Pair<String, String>? = with(r) {
        fun num(id: Long) = db.deliveryQueries.byId(id).executeAsOneOrNull()?.let { "#${it.number} · ${it.clientName}" } ?: "pedido"
        when (op) {
            is Op.PlaceShopOrder -> "Pedido nuevo por Vitrina Pedidos" to "${Shop.firstName(op.name)} · ${op.address.trim().take(60)}"
            is Op.AcceptShopOrder -> "Aceptó un pedido de la app" to "${num(op.deliveryId)} · ${op.eta}"
            is Op.RejectShopOrder -> "Rechazó un pedido de la app" to "${num(op.deliveryId)} · ${op.reason.trim()}"
            is Op.BlockShopPhone -> (if (op.blocked) "Bloqueó un cliente en la app" else "Desbloqueó un cliente en la app") to listOf(op.name.trim(), op.phone.trim()).filter { it.isNotEmpty() }.joinToString(" · ")
            is Op.SetShopItems -> (if (op.shown) "Puso productos en la app" else "Quitó productos de la app") to "${op.productIds.size} ${if (op.productIds.size == 1) "producto" else "productos"}"
        }
    }

    private fun Repository.placeShopOrderLocal(op: Op.PlaceShopOrder, now: Long): Long {
        // Repetido (la página volvió a mandarlo): el mismo pedido.
        if (op.code.isNotBlank()) db.shopQueries.orderByCode(op.code).executeAsOneOrNull()?.let { return it.deliveryId }
        val s = currentSettings()
        val c = Shop.config(s)
        if (!c.on || !s.modDelivery) throw RuleException("Este negocio no está recibiendo pedidos por la app ahora")
        // "Pedir sin cuenta" apagado: solo con la cuenta de Vitrina Pedidos (fase 2).
        if (!c.guest && op.customerId == null) throw RuleException(Shop.ACCOUNT_NEEDED)
        if (!Shop.openNow(c, now)) throw RuleException("El negocio está cerrado ahora (${Shop.openText(c, now).removePrefix("Cerrado · ")}). Puedes hacer tu pedido cuando abra.")
        val name = op.name.trim().take(60).ifBlank { throw RuleException("Escribe tu nombre") }
        val key = Shop.phoneKey(op.phone)
        if (key.length < 10) throw RuleException("Escribe tu teléfono con el código de área (ej.: 809-555-0142)")
        val address = op.address.trim().take(200).ifBlank { throw RuleException("Escribe la dirección") }
        db.shopQueries.blockedOf(key).executeAsOneOrNull()?.let { throw RuleException("Este negocio no está recibiendo pedidos de este número por la app. Escríbele por WhatsApp.") }
        op.customerId?.let { db.shopQueries.blockedCustomer(it).executeAsOneOrNull() }
            ?.let { throw RuleException("Este negocio no está recibiendo pedidos de esta cuenta por la app. Escríbele por WhatsApp.") }
        if (op.pay !in Shop.methods(c)) throw RuleException("Elige otra forma de pago")
        if (op.pay == Shop.PAY_TRANSFER && op.payPhoto.isBlank()) throw RuleException("Sube la foto del comprobante de la transferencia")
        if (op.ifMissing.isNotBlank() && op.ifMissing !in Shop.ifMissingAll) throw RuleException("Elige qué hacemos si algo no hay")
        val zones = Delivery.zones(s.deliveryZones)
        val zone = zones.firstOrNull { it.name.equals(op.zone.trim(), true) }?.name ?: ""
        if (zones.isNotEmpty() && zone.isEmpty()) throw RuleException("Elige tu sector (zona de entrega)")
        if (op.items.isEmpty()) throw RuleException("Tu carrito está vacío")
        if (op.items.size > 80) throw RuleException("Son demasiados productos para un pedido: escríbele al negocio por WhatsApp")
        val q = shopQuote(op.items, zone, now)
        if (q.missing.isNotEmpty()) throw RuleException("Ya no hay: ${q.missing.joinToString(", ")}. Quítalo del carrito para seguir.")
        if (q.saleLines.isEmpty()) throw RuleException("Tu carrito está vacío")
        if (q.shortOfMinimum > 0) throw RuleException("El pedido mínimo es ${Money.whole(c.minimum, s.currencySymbol)}: te faltan ${Money.whole(q.shortOfMinimum, s.currencySymbol)}")
        // Un teléfono nuevo (que nunca ha recibido un pedido) no puede tener muchos pedidos abiertos que paga al recibir.
        // Fase 2: también cuenta la cuenta del cliente (sus pedidos con otro número); una cuenta con el correo confirmado deja
        // de ser nueva cuando recibe su primer pedido en este negocio.
        if (c.newPhoneOpen > 0 && op.pay != Shop.PAY_TRANSFER) {
            val byPhone = db.shopQueries.ofPhone(key).executeAsList().map { Shop.Past(it.id, it.status, it.pay) }
            val byAccount = op.customerId?.let { db.shopQueries.ofCustomer(it).executeAsList().map { o -> Shop.Past(o.id, o.status, o.pay) } }.orEmpty()
            val known = Shop.knownCustomer(byPhone, byAccount, op.verified, db.shopQueries.deliveredToPhone(key).executeAsOne() > 0)
            val open = Shop.openUnpaid(byPhone, byAccount)
            if (!known && open >= c.newPhoneOpen) throw RuleException(
                if (c.newPhoneOpen == 1) "Ya tienes un pedido abierto con este número. Espera a que te llegue o escríbele al negocio por WhatsApp."
                else "Ya tienes ${c.newPhoneOpen} pedidos abiertos con este número. Espera a que te lleguen o escríbele al negocio por WhatsApp.")
        }
        val changeFor = if (op.pay == Shop.PAY_CASH) op.changeFor.coerceIn(0, 10_000_000) else 0
        val note = op.note.trim().take(300)
        val id = saveDeliveryLocal(Op.SaveDelivery(
            id = null, uid = "app-" + op.code, clientId = null, clientName = name, phone = op.phone.trim().take(30), address = address,
            reference = op.reference.trim().take(160), mapLink = op.mapLink.trim().take(400), zone = zone, lines = q.saleLines, weigh = q.weigh, fee = q.fee,
            pay = Shop.deliveryPay(op.pay), changeFor = changeFor, payRef = if (op.pay == Shop.PAY_TRANSFER) "Por confirmar · Vitrina Pedidos" else "",
            origin = DeliveryOrigin.APP, note = note, user = Shop.BY, deviceId = Shop.DEVICE,
        ), now)
        val eta = Shop.eta(c, zone)
        db.shopQueries.insertOrder(id, op.code, op.customerId, key, op.pay, op.payPhoto.trim().take(120), op.ifMissing, op.rnc.filter(Char::isDigit).take(11),
            op.rncName.trim().take(120), eta, q.savings, now, now, if (op.customerId != null && op.verified) 1 else 0)
        // "Aceptar pedidos solo": entra aceptado (Preparando) con el tiempo de la zona.
        if (c.autoAccept) {
            db.deliveryQueries.setPreparing("${Shop.BY} (solo)", now, now, id)
            db.shopQueries.setAccepted(now, "${Shop.BY} (solo)", eta, now, id)
        }
        return id
    }

    private fun Repository.shopOrderOrFail(id: Long): Pair<com.vitrinapos.db.Delivery, ShopOrder> {
        val d = db.deliveryQueries.byId(id).executeAsOneOrNull() ?: throw RuleException("Ese pedido no existe")
        val o = db.shopQueries.orderOf(id).executeAsOneOrNull() ?: throw RuleException("Ese pedido no es de la app")
        return d to o
    }

    private fun Repository.acceptShopOrderLocal(op: Op.AcceptShopOrder, now: Long) {
        val (d, _) = shopOrderOrFail(op.deliveryId)
        val eta = Shop.etaRange(op.eta)?.let { (a, b) -> if (a == b) "$a min" else "$a–$b min" } ?: throw RuleException("Revisa el tiempo de entrega")
        val by = op.user.ifBlank { userName }
        when (d.status) {
            DeliveryStatus.NEW -> db.deliveryQueries.setPreparing(by, now, now, d.id)
            // Ya entró aceptado (solo) o lo empezaron a preparar: solo cambia el tiempo.
            DeliveryStatus.PREP -> {}
            else -> throw RuleException("El pedido #${d.number} está ${DeliveryStatus.label(d.status).lowercase()}")
        }
        db.shopQueries.setAccepted(now, by, eta, now, d.id)
    }

    private fun Repository.rejectShopOrderLocal(op: Op.RejectShopOrder, now: Long) {
        val (d, _) = shopOrderOrFail(op.deliveryId)
        val reason = op.reason.trim().take(160).ifBlank { throw RuleException("Escribe por qué no lo puedes tomar (lo verá el cliente)") }
        if (!DeliveryStatus.canMove(d.status, DeliveryStatus.VOID)) throw RuleException("El pedido #${d.number} está ${DeliveryStatus.label(d.status).lowercase()}")
        db.deliveryQueries.setVoid("No se pudo tomar: $reason", now, now, d.id)
        db.shopQueries.setRejected(reason, now, d.id)
    }

    private fun Repository.blockShopPhoneLocal(op: Op.BlockShopPhone, now: Long) {
        val key = Shop.phoneKey(op.phone)
        if (key.length < 7) throw RuleException("Ese teléfono no es válido")
        val by = op.user.ifBlank { userName }
        val b = db.shopQueries.blockOf(key).executeAsOneOrNull()
        if (b == null) {
            if (!op.blocked) return
            db.shopQueries.blockInsert(key, op.name.trim().take(80), op.reason.trim().take(160), by, now, now, op.customerId)
        } else db.shopQueries.blockSet(if (op.blocked) 1 else 0, op.name.trim().take(80).ifBlank { b.name }, op.reason.trim().take(160).ifBlank { b.reason }, by, now,
            op.customerId ?: b.customerId, b.id)
    }

    private fun Repository.setShopItemsLocal(op: Op.SetShopItems, now: Long) {
        if (op.productIds.size > 5_000) throw RuleException("Son demasiados productos de una vez")
        for (pid in op.productIds.distinct()) {
            db.productQueries.selectById(pid).executeAsOneOrNull() ?: continue
            if (db.shopQueries.itemOf(pid).executeAsOneOrNull() == null) db.shopQueries.itemInsert(pid, if (op.shown) 1 else 0, now, now)
            else db.shopQueries.itemUpdate(if (op.shown) 1 else 0, now, pid)
        }
    }
}

// ---------------- Lo que leen la nube y las pantallas ----------------

/** La marca "en la app" de cada producto que tiene una. */
fun Repository.shopMarks(): Map<Long, Boolean> = db.shopQueries.itemsAll().executeAsList().associate { it.id to (it.shown == 1L) }

/** Los productos que se ven en la página del negocio (con su marca). */
fun Repository.shopProducts(): List<Product> {
    val c = Shop.config(currentSettings())
    val marks = shopMarks()
    return db.productQueries.selectActive().executeAsList().filter { Shop.shown(it, c, marks[it.id]) }
}

/** El carrito calculado como lo cobraría la tienda (precios de ahora, promociones activas y el envío de la zona). */
fun Repository.shopQuote(items: List<ShopItemReq>, zone: String, now: Long = Time.now()): ShopQuote {
    val ids = items.map { it.productId }.distinct().take(100)
    val products = ids.mapNotNull { db.productQueries.selectById(it).executeAsOneOrNull() }.associateBy { it.id }
    val marks = ids.mapNotNull { id -> db.shopQueries.itemOf(id).executeAsOneOrNull()?.let { id to (it.shown == 1L) } }.toMap()
    return Shop.quote(items, products, marks, promoListSync(), currentSettings(), zone, now)
}

fun Repository.shopOrderOf(deliveryId: Long): ShopOrder? = db.shopQueries.orderOf(deliveryId).executeAsOneOrNull()
fun Repository.shopOrderByCode(code: String): ShopOrder? = db.shopQueries.orderByCode(code).executeAsOneOrNull()

/** Cuántos pedidos ha hecho ese teléfono por la app (este incluido) y si ya recibió alguno. */
fun Repository.shopPhoneHistory(phoneKey: String): Pair<Int, Boolean> {
    val mine = db.shopQueries.ofPhone(phoneKey).executeAsList()
    return mine.size to (mine.any { it.status == DeliveryStatus.DONE } || db.shopQueries.deliveredToPhone(phoneKey).executeAsOne() > 0)
}

/**
 * Fase 2: lo que ve la tienda del cliente de un pedido. Cuenta los pedidos de ese teléfono y de su cuenta (si pidió con
 * ella) y dice si ya recibió alguno y si es un cliente verificado (pidió con su cuenta y el correo confirmado).
 */
fun Repository.shopCustomerHistory(o: ShopOrder): Shop.Who {
    val byPhone = db.shopQueries.ofPhone(o.phoneKey).executeAsList().map { Shop.Past(it.id, it.status, it.pay) }
    val byAccount = o.customerId?.let { db.shopQueries.ofCustomer(it).executeAsList().map { r -> Shop.Past(r.id, r.status, r.pay) } }.orEmpty()
    val verified = o.customerId != null && o.verified == 1L
    val known = Shop.knownCustomer(byPhone, byAccount, verified, db.shopQueries.deliveredToPhone(o.phoneKey).executeAsOne() > 0)
    return Shop.Who((byPhone + byAccount).map { it.id }.distinct().size, known, verified)
}

fun Repository.shopPhoneBlocked(phoneKey: String): Boolean = db.shopQueries.blockedOf(phoneKey).executeAsOneOrNull() != null

fun Repository.shopBlocks(): List<com.vitrinapos.db.ShopBlock> = db.shopQueries.blocksActive().executeAsList()

/** Cambia con cada pedido de la app, marca o bloqueo. */
fun Repository.shopVersion(): Flow<Long> = db.shopQueries.version().asFlow().mapToOne(io)

// ---------------- Lo que hacen las pantallas ----------------

suspend fun Repository.acceptShopOrder(deliveryId: Long, eta: String) { shopOp(Op.AcceptShopOrder(deliveryId, eta, userName, Time.now())) }
suspend fun Repository.rejectShopOrder(deliveryId: Long, reason: String) { shopOp(Op.RejectShopOrder(deliveryId, reason, userName, Time.now())) }
suspend fun Repository.blockShopPhone(phone: String, blocked: Boolean, name: String = "", reason: String = "", customerId: Long? = null) {
    shopOp(Op.BlockShopPhone(phone, blocked, name, reason, userName, customerId))
}
suspend fun Repository.setShopItems(ids: List<Long>, shown: Boolean) { shopOp(Op.SetShopItems(ids, shown, userName)) }

/** Para la nube y las pruebas: el pedido de la página (devuelve el id del pedido a domicilio). */
suspend fun Repository.placeShopOrder(op: Op.PlaceShopOrder): Long = shopOp(op).jsonPrimitive.long

suspend fun Repository.shopMarksAsync(): Map<Long, Boolean> = withContext(io) { shopMarks() }
