package com.vitrinapos.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.vitrinapos.db.PointMove
import com.vitrinapos.db.Sale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

// Puntos para clientes (74): lo que hace cada operación en la base de datos (dentro de la transacción) y lo que leen las
// pantallas. Las cuentas están en [Loyalty].

/** Los puntos de un cliente ahora (la suma de sus movimientos). */
internal fun Repository.pointsBalanceSync(clientId: Long): Long = db.pointMoveQueries.balanceOf(clientId).executeAsOne()

/** Su última compra (sin contar la venta [exceptSale]) o su último movimiento de puntos de compra o ajuste. */
internal fun Repository.pointsLastActivitySync(clientId: Long, exceptSale: Long = -1): Long =
    maxOf(db.pointMoveQueries.lastMove(clientId).executeAsOne(), db.pointMoveQueries.lastSale(clientId, exceptSale).executeAsOne())

/**
 * Anota un movimiento de puntos (+ o -) con el saldo que queda. El saldo nunca baja de cero: una salida que pasa lo que
 * tiene falla con [strict]; sin él (lo que se quita al devolver), se quita solo lo que tiene. Devuelve los puntos anotados.
 */
internal fun Repository.addPoints(
    clientId: Long, points: Long, kind: String, amount: Long, saleId: Long?, saleNumber: Long?, note: String, user: String, device: String, at: Long,
    strict: Boolean = true,
): Long {
    val before = pointsBalanceSync(clientId)
    var pts = points
    if (before + pts < 0) {
        if (strict) throw RuleException("El cliente solo tiene ${Loyalty.fmt(before)} puntos")
        pts = -before
    }
    if (pts == 0L) return 0
    db.pointMoveQueries.insert(clientId, pts, kind, amount, saleId, saleNumber, note.trim().take(200), before + pts, user.take(60), device.take(80), at)
    return pts
}

/** Si al cliente se le vencieron los puntos (pasaron los meses sin comprar), se anota que vencieron. Devuelve cuántos. */
internal fun Repository.expirePointsIfDue(clientId: Long, now: Long, user: String, device: String, exceptSale: Long = -1): Long {
    val c = Loyalty.of(currentSettings())
    val has = pointsBalanceSync(clientId)
    if (has <= 0) return 0
    val last = pointsLastActivitySync(clientId, exceptSale)
    if (!Loyalty.expired(c, has, last, now)) return 0
    val months = c.expireMonths
    addPoints(clientId, -has, Loyalty.EXPIRED, 0, null, null, "$months ${if (months == 1) "mes" else "meses"} sin comprar", user, device, now)
    return has
}

/**
 * Revisa los puntos con que se paga la venta (dentro de la transacción) y devuelve cuánto cubren (centavos). [left]: lo
 * que falta de la venta después de las tarjetas de regalo y el saldo a favor. Una venta sin internet ([Op.RecordSale.offline])
 * que llega a la nube no se rechaza por los puntos que tiene ahora (ver [applySalePoints]).
 */
internal fun Repository.checkPointsPay(op: Op.RecordSale, left: Long, local: Boolean = false): Long {
    val s = currentSettings()
    val sym = s.currencySymbol
    if (op.pointsUsed <= 0) {
        if (op.paymentMethod == Loyalty.METHOD) throw RuleException("Elige cuántos puntos se usan")
        return 0
    }
    val client = op.clientId ?: throw RuleException("Para pagar con puntos elige el cliente")
    val c = Loyalty.of(s)
    // [local]: la venta sin internet se revisa en el equipo sin anotar nada (si se le vencieron, cuenta como 0).
    val has = if (local) Loyalty.effective(c, pointsBalanceSync(client), pointsLastActivitySync(client), op.createdAt)
        else { expirePointsIfDue(client, op.createdAt, op.userName, op.deviceId); pointsBalanceSync(client) }
    // Sin internet ya se cobró con los puntos que el equipo conocía y lo que valían ahí: la venta no se rechaza por los
    // puntos que tiene ahora ni por lo que vale un punto ahora (lo que no alcance queda "por revisar": ver applySalePoints).
    val money = if (op.offline) op.pointsPay.coerceAtLeast(0) else Loyalty.value(c, op.pointsUsed)
    if (op.offline) {
        if (money > left) throw RuleException("Los puntos pagan más que lo que falta (${Money.format(left, sym)})")
    } else {
        Loyalty.redeemProblem(c, op.pointsUsed, has, left, sym)?.let { throw RuleException(it) }
        // Lo que vio el cajero: si cambiaron lo que vale un punto mientras cobraba, que lo vuelva a elegir.
        if (op.pointsPay != money) throw RuleException("Cambió lo que vale cada punto: vuelve a elegir los puntos")
    }
    if (money == left && op.paymentMethod != Loyalty.METHOD && op.insurance == null && op.prepaid.isEmpty())
        throw RuleException("Toda la venta se paga con puntos: la forma de pago es Puntos")
    if (money < left && op.paymentMethod == Loyalty.METHOD) throw RuleException("Falta cobrar ${Money.format(left - money, sym)}")
    return money
}

/** ¿La línea no da puntos? (su producto está en una categoría que no da puntos). */
internal fun Repository.lineExcludedSync(c: Loyalty.Config, productId: Long?): Boolean {
    if (c.excluded.isEmpty() || productId == null) return false
    return db.productQueries.selectById(productId).executeAsOneOrNull()?.categoryId?.let { it in c.excluded } == true
}

/**
 * Al guardar la venta (dentro de la transacción): lo usado sale de los puntos del cliente y gana los de esta compra. Antes,
 * si se le vencieron por no comprar, se anota que vencieron.
 */
internal fun Repository.applySalePoints(op: Op.RecordSale, lines: List<CartLine>, saleId: Long, number: Long, total: Long, pointsPaid: Long) {
    val client = op.clientId ?: return
    val c = Loyalty.of(currentSettings())
    if (!c.on && op.pointsUsed <= 0) return
    expirePointsIfDue(client, op.createdAt, op.userName, op.deviceId, exceptSale = saleId)
    if (op.pointsUsed > 0 && pointsPaid > 0) {
        // Sin internet: si otra caja usó sus puntos mientras tanto, se quita solo lo que tiene (nunca queda negativo).
        val taken = -addPoints(client, -op.pointsUsed, Loyalty.USED, pointsPaid, saleId, number, "", op.userName, op.deviceId, op.createdAt, strict = !op.offline)
        val sym = currentSettings().currencySymbol
        val who = db.clientQueries.selectById(client).executeAsOneOrNull()?.name.orEmpty()
        db.auditQueries.insert("Cobró con puntos", listOf(who, "${Loyalty.fmt(op.pointsUsed)} puntos = ${Money.format(pointsPaid, sym)}", "venta #$number")
            .filter { it.isNotBlank() }.joinToString(" · ").take(400), op.userName.ifBlank { userName }, localDeviceName, op.createdAt)
        if (taken < op.pointsUsed) {
            val short = op.pointsUsed - taken
            val money = if (op.pointsUsed > 0) pointsPaid * short / op.pointsUsed else 0L
            db.auditQueries.insert("Puntos por revisar",
                ("${who.ifBlank { op.clientName }} usó ${Loyalty.fmt(op.pointsUsed)} puntos sin internet pero solo tenía ${Loyalty.fmt(taken)}: " +
                    "${Loyalty.fmt(short)} puntos (${Money.format(money, sym)}) por revisar (venta #$number).").take(400),
                op.userName.ifBlank { userName }, localDeviceName, op.createdAt)
        }
    }
    // Venta al por mayor (85): la venta por mayor no gana puntos; una línea que bajó a por mayor tampoco.
    if (!c.on || op.wholesale) return
    val eligible = Loyalty.eligible(total, lines.map { it.amount to (it.wholesale > 0 || lineExcludedSync(c, it.productId)) }, pointsPaid)
    val earned = Loyalty.earn(c, eligible, op.createdAt)
    if (earned > 0) addPoints(client, earned, Loyalty.EARNED, eligible, saleId, number, if (Loyalty.isDouble(c, op.createdAt)) "Día doble" else "",
        op.userName, op.deviceId, op.createdAt)
}

/** Lo pagado con puntos en una venta que todavía no ha vuelto (centavos) y los puntos que se usaron por ese dinero. */
private fun Repository.pointsPaidLeft(saleId: Long): Triple<Long, Long, Long> {
    val moves = db.pointMoveQueries.bySale(saleId).executeAsList()
    val used = moves.filter { it.kind == Loyalty.USED }
    val usedMoney = used.sumOf { it.amount }
    val usedPoints = -used.sumOf { it.points }
    val back = moves.filter { it.kind == Loyalty.RESTORED }.sumOf { it.amount }
    return Triple((usedMoney - back).coerceAtLeast(0), usedPoints, usedMoney)
}

/** Al devolver: (lo que vuelve en puntos, el resto que se devuelve con la forma elegida). Ver [Loyalty.returnSplit]. */
internal fun Repository.pointsReturnSplit(sale: Sale, refund: Long): Pair<Long, Long> =
    Loyalty.returnSplit(pointsPaidLeft(sale.id).first, refund)

/**
 * Al devolver (dentro de la transacción): [backMoney] de lo pagado con puntos vuelve en puntos y se quitan los ganados en
 * proporción a lo devuelto ([returnedBefore] antes, [returnedNow] ahora, de [Sale.total]).
 */
internal fun Repository.applyReturnPoints(sale: Sale, backMoney: Long, returnedBefore: Long, returnedNow: Long, note: String, user: String, device: String, now: Long) {
    val client = sale.clientId ?: return
    val moves = db.pointMoveQueries.bySale(sale.id).executeAsList()
    if (moves.isEmpty()) return
    if (backMoney > 0) {
        val (_, usedPoints, usedMoney) = pointsPaidLeft(sale.id)
        val pts = Loyalty.pointsFor(usedPoints, usedMoney, backMoney)
        if (pts > 0) addPoints(client, pts, Loyalty.RESTORED, backMoney, sale.id, sale.number, note, user, device, now)
    }
    val earned = moves.filter { it.kind == Loyalty.EARNED }.sumOf { it.points }
    val reversed = -moves.filter { it.kind == Loyalty.REVERSED }.sumOf { it.points }
    val cut = Loyalty.reversal(earned, reversed, sale.total, returnedBefore, returnedNow)
    if (cut > 0) addPoints(client, -cut, Loyalty.REVERSED, 0, sale.id, sale.number, note, user, device, now, strict = false)
}

/** Al anular la venta (dentro de la transacción): vuelve todo lo usado y se quita todo lo ganado que quedaba. */
internal fun Repository.voidSalePoints(sale: Sale, note: String, user: String, device: String, now: Long) {
    val client = sale.clientId ?: return
    val moves = db.pointMoveQueries.bySale(sale.id).executeAsList()
    if (moves.isEmpty()) return
    val (left, usedPoints, _) = pointsPaidLeft(sale.id)
    val pts = (usedPoints - moves.filter { it.kind == Loyalty.RESTORED }.sumOf { it.points }).coerceAtLeast(0)
    if (left > 0 && pts > 0) addPoints(client, pts, Loyalty.RESTORED, left, sale.id, sale.number, note, user, device, now)
    val earned = moves.filter { it.kind == Loyalty.EARNED }.sumOf { it.points }
    val reversed = -moves.filter { it.kind == Loyalty.REVERSED }.sumOf { it.points }
    if (earned - reversed > 0) addPoints(client, -(earned - reversed), Loyalty.REVERSED, 0, sale.id, sale.number, note, user, device, now, strict = false)
}

/** Ajuste a mano (con su motivo). Nunca deja el saldo por debajo de cero. */
internal fun Repository.adjustPointsLocal(op: Op.AdjustPoints, now: Long): Long {
    if (op.points == 0L) throw RuleException("Escribe cuántos puntos")
    if (op.note.isBlank()) throw RuleException("Escribe el motivo")
    db.clientQueries.selectById(op.clientId).executeAsOneOrNull() ?: throw RuleException("Ese cliente no existe")
    val at = op.at ?: now
    expirePointsIfDue(op.clientId, at, op.user, op.deviceId)
    addPoints(op.clientId, op.points, Loyalty.ADJUSTED, 0, null, null, op.note, op.user, op.deviceId, at)
    return db.pointMoveQueries.lastId().executeAsOne()
}

// ---------------- Lo que leen las pantallas ----------------

/** Los puntos de un cliente: lo que suman sus movimientos, lo que tiene de verdad (0 si vencieron) y cuándo vencen. */
data class ClientPoints(val balance: Long, val effective: Long, val lastActivity: Long, val expiresAt: Long?) {
    val expired: Boolean get() = balance > 0 && effective == 0L
}

/** El historial de los puntos de un cliente (lo más nuevo primero). */
fun Repository.pointsFlow(clientId: Long): Flow<List<PointMove>> = db.pointMoveQueries.byClient(clientId).asFlow().mapToList(io)

/** Los puntos de un cliente ahora. */
suspend fun Repository.clientPoints(clientId: Long, now: Long = Time.now()): ClientPoints = withContext(io) {
    val c = Loyalty.of(currentSettings())
    val has = pointsBalanceSync(clientId)
    val last = pointsLastActivitySync(clientId)
    ClientPoints(has, Loyalty.effective(c, has, last, now), last, Loyalty.expiresAt(c, last).takeIf { has > 0 })
}

/** Los puntos de cada cliente que tiene (cliente → puntos, sin los vencidos), para la pantalla de cobrar. */
fun Repository.pointBalancesFlow(now: () -> Long = Time::now): Flow<Map<Long, Long>> = db.pointMoveQueries.balances().asFlow().mapToList(io).map { l ->
    val c = Loyalty.of(currentSettings())
    l.associate { it.clientId to Loyalty.effective(c, it.balance ?: 0L, it.lastAt, now()) }
}

/** Los puntos de una venta: lo ganado, lo usado y lo que le quedó (para el ticket). null = la venta no movió puntos. */
suspend fun Repository.pointsOfSale(saleId: Long): Loyalty.SaleInfo? = withContext(io) {
    val moves = db.pointMoveQueries.bySale(saleId).executeAsList()
    val main = moves.filter { it.kind == Loyalty.EARNED || it.kind == Loyalty.USED }
    if (main.isEmpty()) return@withContext null
    val c = Loyalty.of(currentSettings())
    val clientId = main.first().clientId
    val name = db.clientQueries.selectById(clientId).executeAsOneOrNull()?.name.orEmpty()
    val after = main.maxBy { it.id }.balance
    Loyalty.SaleInfo(name, main.filter { it.kind == Loyalty.EARNED }.sumOf { it.points }, -main.filter { it.kind == Loyalty.USED }.sumOf { it.points },
        main.filter { it.kind == Loyalty.USED }.sumOf { it.amount }, after, Loyalty.value(c, after))
}

/** Lo pagado con puntos en las ventas de un periodo (venta → centavos). */
suspend fun Repository.pointsPaidBetween(from: Long, to: Long): Map<Long, Long> = withContext(io) {
    db.pointMoveQueries.paidBetween(from, to).executeAsList().mapNotNull { r -> r.saleId?.let { it to (r.paid ?: 0L) } }.toMap()
}

/** Los puntos que gana el carrito (lo que se ve abajo del total). [pointsPaid]: lo que se paga con puntos. */
fun Repository.pointsToEarn(lines: List<CartLine>, total: Long, pointsPaid: Long = 0, at: Long = Time.now(), s: AppSettings = settings.value, wholesale: Boolean = false): Long {
    val c = Loyalty.of(s)
    // Venta al por mayor (85): no gana puntos (ni las líneas que bajaron a por mayor).
    if (!c.on || wholesale) return 0
    val byId = products.value.associateBy { it.id }
    return Loyalty.earn(c, Loyalty.eligible(total, lines.map { l -> l.amount to (l.wholesale > 0 || l.productId?.let { byId[it]?.categoryId } in c.excluded) }, pointsPaid), at)
}

/** ¿El producto no da puntos? (para "· no da puntos" en el carrito). */
fun Repository.productGivesNoPoints(productId: Long?, s: AppSettings = settings.value): Boolean {
    val c = Loyalty.of(s)
    if (!c.on || c.excluded.isEmpty() || productId == null) return false
    return products.value.firstOrNull { it.id == productId }?.categoryId?.let { it in c.excluded } == true
}

/** Ajustar a mano los puntos de un cliente (+ o -), con su motivo. */
suspend fun Repository.adjustPoints(clientId: Long, points: Long, note: String) {
    runOp(Op.AdjustPoints(clientId, points, note.trim(), userName, deviceId, at = Time.now()))
}

/** Lo pagado con puntos en una venta que todavía no ha vuelto (centavos): al devolver, vuelve primero en puntos. */
suspend fun Repository.pointsPaidLeftOfSale(saleId: Long): Long = withContext(io) { pointsPaidLeft(saleId).first }
