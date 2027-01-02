package com.vitrinapos.data

import kotlinx.coroutines.withContext
import kotlinx.serialization.json.long
import kotlinx.serialization.json.jsonPrimitive

// Cambiar por otro producto (84): lo que hacen los vales de cambio en la base de datos (dentro de la transacción) y lo
// que leen las pantallas. Un vale es un lote de tarjetas de regalo de tipo ChangeVouchers.KIND con una sola tarjeta.

private fun Repository.voucherOf(card: com.vitrinapos.db.GiftCard, batch: com.vitrinapos.db.GiftBatch): ChangeVoucher {
    val origin = batch.originSaleId?.let { db.saleQueries.selectById(it).executeAsOneOrNull() }
    return ChangeVoucher(
        card.code, batch.amount, card.balance, card.status, batch.expiresAt, origin?.number?.takeIf { it > 0 }, batch.productName,
        batch.createdAt, batch.id, origin?.clientId, batch.returnId,
    )
}

/** El vale de un código (escrito o escaneado), o null si no hay ninguno. */
internal fun Repository.changeVoucherSync(code: String): ChangeVoucher? {
    val card = db.giftQueries.cardByCode(ChangeVouchers.normalize(code)).executeAsOneOrNull() ?: return null
    val batch = db.giftQueries.batchById(card.batchId).executeAsOneOrNull()?.takeIf { it.kind == ChangeVouchers.KIND } ?: return null
    return voucherOf(card, batch)
}

/**
 * Crea el vale de cambio de una devolución (o de lo que sobró en un cambio) con su código único. Devuelve el código.
 * [originSale]: la venta de la que sale; [returnId]: la devolución (null si sobró de un cambio).
 */
internal fun Repository.createChangeVoucherLocal(
    amount: Long, originSale: com.vitrinapos.db.Sale, returnId: Long?, items: String, user: String, now: Long,
): String {
    if (amount <= 0) throw RuleException("El vale de cambio debe ser de más de cero")
    val s = currentSettings()
    val code = ChangeVouchers.newCode { db.giftQueries.cardByCode(it).executeAsOneOrNull() != null }
    db.giftQueries.insertBatch(
        "Vale de cambio", ChangeVouchers.KIND, amount, null, items.trim().take(200), 0, 0, 1, ChangeVouchers.expiresAt(now, s.changeVoucherDays),
        "zen", "Vale de cambio", "", null, user, now,
    )
    val id = db.giftQueries.lastId().executeAsOne()
    tagBranch("giftBatch", id)
    db.giftQueries.setOrigin(originSale.id, returnId, id)
    db.giftQueries.insertCard(code, id, GiftCards.ACTIVE, amount, now, now)
    db.auditQueries.insert(
        "Dio un vale de cambio", listOf(code, Money.format(amount, s.currencySymbol), "venta #${originSale.number}", items.trim()).filter { it.isNotBlank() }.joinToString(" · ").take(400),
        user.ifBlank { userName }, localDeviceName, now,
    )
    return code
}

/** Lo que queda en un vale sale sin usarlo en una venta: en efectivo de la caja o al saldo a favor del cliente. */
internal fun Repository.changeVoucherOutLocal(op: Op.ChangeVoucherOut, now: Long): Long {
    val sym = currentSettings().currencySymbol
    val code = ChangeVouchers.normalize(op.code)
    val card = db.giftQueries.cardByCode(code).executeAsOneOrNull() ?: throw RuleException("No hay ningún vale con el código $code")
    val batch = db.giftQueries.batchById(card.batchId).executeAsOneOrNull()?.takeIf { it.kind == ChangeVouchers.KIND }
        ?: throw RuleException("$code no es un vale de cambio")
    if (card.status != GiftCards.ACTIVE || card.balance <= 0) throw RuleException("El vale $code ya se usó")
    batch.expiresAt?.takeIf { ChangeVouchers.expired(it, now) }?.let { throw RuleException("El vale $code venció el ${Time.date(it)}") }
    val amount = op.amount ?: card.balance
    if (amount <= 0 || amount > card.balance) throw RuleException("Al vale $code le quedan ${Money.format(card.balance, sym)}")
    val v = voucherOf(card, batch)
    val sale = op.saleId?.let { db.saleQueries.selectById(it).executeAsOneOrNull() }
    when (op.how) {
        ChangeVouchers.LEFT_CASH -> {
            val session = op.deviceId.takeIf { it.isNotBlank() }?.let { db.cashSessionQueries.selectOpen(it).executeAsOneOrNull() }
                ?: throw RuleException("Para devolver en efectivo abre la caja de este equipo")
            if (amount > expectedCashSync(session)) throw RuleException("No hay suficiente efectivo en la caja para devolver")
            val note = listOf("Vale de cambio $code", "devolución de la ${v.originText}", op.note.trim()).filter { it.isNotBlank() }.joinToString(" · ")
            db.cashSessionQueries.insertMove(session.id, CashMoveType.REFUND, amount, note.take(200), op.user, now)
            db.cashSessionQueries.setLastMove("", ChangeVouchers.CASH_REF)
        }
        ChangeVouchers.LEFT_SALDO -> {
            val clientId = op.clientId ?: sale?.clientId ?: throw RuleException("Para pasarlo al saldo a favor, la venta debe tener cliente")
            addClientCredit(clientId, amount, ClientCredits.RETURN, sale?.id, sale?.number, "Vale de cambio $code", op.user, op.deviceId, now)
        }
        else -> throw RuleException("Elige qué hacer con lo que queda en el vale")
    }
    val left = card.balance - amount
    db.giftQueries.setCardState(if (left <= 0) GiftCards.USED else GiftCards.ACTIVE, left.coerceAtLeast(0), if (left <= 0) now else null, now, card.id)
    db.giftQueries.insertUseKind(card.id, op.saleId, amount, op.user, now, op.how)
    return db.giftQueries.lastId().executeAsOne()
}

/**
 * Lo pagado con vales de cambio en una venta que todavía no ha vuelto en vale por sus devoluciones. Al devolver, eso
 * vuelve primero en un vale nuevo: así un vale nunca se convierte en efectivo comprando y devolviendo.
 */
internal fun Repository.voucherPaidLeft(saleId: Long): Long {
    val paid = db.giftQueries.usesOfSale(saleId).executeAsList().filter { it.kind.isBlank() }.sumOf { u ->
        val c = db.giftQueries.cardById(u.cardId).executeAsOneOrNull() ?: return@sumOf 0L
        if (db.giftQueries.batchById(c.batchId).executeAsOneOrNull()?.kind == ChangeVouchers.KIND) u.amount else 0L
    }
    if (paid == 0L) return 0L
    val back = db.inventoryQueries.returnsBySale(saleId).executeAsList().sumOf { r -> db.giftQueries.changeBatchOfReturn(r.id).executeAsList().sumOf { it.amount } }
    return (paid - back).coerceAtLeast(0)
}

/** Lo que de una venta vuelve en vale al devolverla (lo pagado con vales de cambio). Ver [voucherPaidLeft]. */
suspend fun Repository.voucherPaidLeftOfSale(saleId: Long): Long = withContext(io) { voucherPaidLeft(saleId) }

/** Lo que dice la actividad de [Op.ChangeVoucherOut]. */
internal fun Repository.describeVoucherOut(op: Op.ChangeVoucherOut): Pair<String, String>? {
    val v = changeVoucherSync(op.code) ?: return null
    val sym = currentSettings().currencySymbol
    val amount = Money.format(op.amount ?: v.balance, sym)
    return (if (op.how == ChangeVouchers.LEFT_CASH) "Devolvió un vale de cambio en efectivo" else "Pasó un vale de cambio al saldo a favor") to
        listOf(v.code, amount, v.originText, op.note.trim()).filter { it.isNotBlank() }.joinToString(" · ")
}

/** Lo devuelto en vale en las devoluciones de un periodo (no es dinero que salió): id de la devolución → monto. */
internal fun Repository.voucherOfReturnsSync(from: Long, to: Long): Map<Long, Long> =
    db.giftQueries.changeBatchesOfReturns(from - 60_000L, to + 60_000L).executeAsList().mapNotNull { b -> b.returnId?.let { it to b.amount } }.toMap()

/** Los vales devueltos en efectivo en un periodo (salieron de la caja). */
internal fun Repository.voucherCashOutsSync(from: Long, to: Long): List<com.vitrinapos.db.GiftUse> =
    db.giftQueries.usesOfKindBetween(ChangeVouchers.LEFT_CASH, from, to).executeAsList()

// ---------- Lo que leen y hacen las pantallas ----------

/** El vale de un código, o null. */
suspend fun Repository.changeVoucher(code: String): ChangeVoucher? = withContext(io) { changeVoucherSync(code) }

/** El vale que dejó una devolución ("Cambiar por otro producto"), o null. */
suspend fun Repository.changeVoucherOfReturn(returnId: Long): ChangeVoucher? = withContext(io) {
    val b = db.giftQueries.changeBatchOfReturn(returnId).executeAsList().firstOrNull() ?: return@withContext null
    val c = db.giftQueries.cardsOfBatch(b.id).executeAsList().firstOrNull() ?: return@withContext null
    voucherOf(c, b)
}

/** Todos los vales de cambio, los más nuevos primero (Ventas → Vales de cambio). */
suspend fun Repository.changeVouchers(): List<ChangeVoucher> = withContext(io) {
    val cards = db.giftQueries.allCards().executeAsList().groupBy { it.batchId }
    db.giftQueries.changeBatches().executeAsList().mapNotNull { b -> cards[b.id]?.firstOrNull()?.let { voucherOf(it, b) } }
}

/** Lo que se hizo con un vale: pagos en ventas, devuelto en efectivo o pasado al saldo. */
suspend fun Repository.changeVoucherUses(code: String): List<com.vitrinapos.db.GiftUse> = withContext(io) {
    val c = db.giftQueries.cardByCode(ChangeVouchers.normalize(code)).executeAsOneOrNull() ?: return@withContext emptyList()
    db.giftQueries.usesOfCard(c.id).executeAsList().filter { it.status == "OK" }
}

/** Los vales con que se pagó una venta (para el ticket: "Cambio venta #128  -450.00"), con lo que pagó cada uno. */
suspend fun Repository.changeVouchersOfSale(saleId: Long): List<Pair<ChangeVoucher, Long>> = withContext(io) {
    db.giftQueries.usesOfSale(saleId).executeAsList().filter { it.kind.isBlank() }.mapNotNull { u ->
        val c = db.giftQueries.cardById(u.cardId).executeAsOneOrNull() ?: return@mapNotNull null
        val b = db.giftQueries.batchById(c.batchId).executeAsOneOrNull()?.takeIf { it.kind == ChangeVouchers.KIND } ?: return@mapNotNull null
        voucherOf(c, b) to u.amount
    }
}

/** "Devolver el dinero" o "Saldo a favor": lo que queda en el vale (o [amount]) sale sin usarlo en una venta. */
suspend fun Repository.changeVoucherOut(code: String, how: String, amount: Long? = null, clientId: Long? = null, saleId: Long? = null, note: String = ""): Long =
    runOp(Op.ChangeVoucherOut(ChangeVouchers.normalize(code), how, amount, clientId, saleId, note, deviceId, userName, Time.now())).jsonPrimitive.long
