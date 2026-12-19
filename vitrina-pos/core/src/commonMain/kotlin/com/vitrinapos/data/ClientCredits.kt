package com.vitrinapos.data

import com.vitrinapos.db.CashSession

/**
 * Saldo a favor de los clientes (64). Cada entrada (+) o salida (-) queda en el historial del cliente con el saldo que
 * quedó; el saldo es la suma y nunca baja de cero. Todo pasa por operaciones con su permiso y queda en la actividad.
 *
 * La caja: el cambio que se guarda como saldo entró en efectivo (el cliente dio RD$500 por una venta de RD$385), así que
 * la caja lo cuenta como una entrada ("Saldo a favor recibido") y la venta cuenta solo su total. Devolver el saldo en
 * efectivo es un retiro de la caja ("Saldo a favor devuelto"). Las dos son movimientos de caja normales (entrada y retiro)
 * marcados con [CASH_REF]: un equipo de antes los cuenta bien aunque no sepa qué son.
 * Pagar con saldo no entra a la caja (como las tarjetas de regalo).
 */
object ClientCredits {
    const val CHANGE = "CAMBIO"
    const val RETURN = "DEVOLUCION"
    const val GIVEN = "DADO"
    const val USED = "USADO"
    const val CASH = "EFECTIVO"
    const val RESTORE = "ANULACION"
    /** "Quitar saldo": se puso por error, se le devolvió por fuera, venció… No sale dinero de la caja. */
    const val REMOVED = "QUITADO"

    /** Motivos rápidos de "Quitar saldo". */
    val removeReasons = listOf("Se puso por error", "Se le devolvió por fuera", "Venció")

    /** La marca de los movimientos de caja del saldo a favor (cashMove.ref). */
    const val CASH_REF = "saldo"

    fun label(kind: String) = when (kind) {
        CHANGE -> "Cambio guardado"
        RETURN -> "Devolución"
        GIVEN -> "Saldo dado"
        USED -> "Usado"
        CASH -> "Devuelto en efectivo"
        RESTORE -> "Vuelve a su saldo"
        REMOVED -> "Quitado"
        else -> kind
    }

    /** ¿Es un movimiento de caja del saldo a favor? */
    fun isCashMove(ref: String) = ref == CASH_REF

    /**
     * Al devolver una venta pagada (en parte) con saldo: lo pagado con saldo vuelve primero al saldo; solo el resto se
     * devuelve con la forma elegida. Devuelve (al saldo, el resto). [creditLeft]: lo pagado con saldo que todavía no ha vuelto.
     */
    fun returnSplit(creditLeft: Long, refund: Long): Pair<Long, Long> {
        val back = minOf(creditLeft.coerceAtLeast(0), refund.coerceAtLeast(0))
        return back to (refund - back)
    }

    /**
     * Lo que tiene que entender el principal: un principal de antes no conoce el saldo a favor (cobraría la venta sin
     * descontar el saldo, o perdería el cambio guardado) ni las ofertas (las borraría al guardar el producto).
     */
    fun needsNewPrincipal(op: Op): Boolean = when (op) {
        is Op.GiveClientCredit, is Op.CashOutClientCredit -> true
        is Op.RecordSale -> op.creditPay > 0 || op.keepChange || op.paymentMethod == PaymentMethods.SALDO
        is Op.ReturnSale -> op.refundMethod == PaymentMethods.SALDO || op.refunds.any { it.method == PaymentMethods.SALDO }
        is Op.SaveProduct -> (op.draft.offer?.price ?: 0) > 0
        else -> false
    }

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para usar el saldo a favor y las ofertas"
}

/** El saldo a favor de un cliente ahora (dentro o fuera de una transacción). */
internal fun Repository.creditBalanceSync(clientId: Long): Long = db.clientCreditQueries.balanceOf(clientId).executeAsOne()

/**
 * Anota una entrada (+) o salida (-) del saldo a favor de un cliente (dentro de la transacción). El saldo nunca baja de
 * cero. Devuelve el id del movimiento.
 */
internal fun Repository.addClientCredit(
    clientId: Long, amount: Long, kind: String, saleId: Long?, saleNumber: Long?, note: String, user: String, device: String, at: Long,
): Long {
    if (amount == 0L) throw RuleException("El monto debe ser mayor que cero")
    db.clientQueries.selectById(clientId).executeAsOneOrNull() ?: throw RuleException("Ese cliente no existe")
    val before = creditBalanceSync(clientId)
    val after = before + amount
    if (after < 0) throw RuleException("El cliente solo tiene ${Money.format(before, currentSettings().currencySymbol)} de saldo a favor")
    db.clientCreditQueries.insert(clientId, amount, kind, saleId, saleNumber, note.trim().take(200), after, user.take(60), device.take(80), at)
    val id = db.clientCreditQueries.lastId().executeAsOne()
    // Lo que pasa al cobrar o devolver queda también en la actividad ("Dar saldo" y "Devolver en efectivo" ya se anotan con su operación).
    if (kind != ClientCredits.GIVEN && kind != ClientCredits.CASH && kind != ClientCredits.REMOVED) {
        val sym = currentSettings().currencySymbol
        val who = db.clientQueries.selectById(clientId).executeAsOneOrNull()?.name.orEmpty()
        val action = when (kind) {
            ClientCredits.CHANGE -> "Guardó el cambio como saldo a favor"
            ClientCredits.USED -> "Cobró con saldo a favor"
            else -> "Devolvió al saldo a favor"
        }
        val detail = listOfNotNull(who, Money.format(kotlin.math.abs(amount), sym), saleNumber?.let { "venta #$it" }, "queda ${Money.format(after, sym)}").joinToString(" · ")
        db.auditQueries.insert(action, detail.take(400), user.ifBlank { userName }, localDeviceName, at)
    }
    return id
}

/** La caja abierta de un equipo, o null. */
private fun Repository.openSession(device: String): CashSession? =
    device.takeIf { it.isNotBlank() }?.let { db.cashSessionQueries.selectOpen(it).executeAsOneOrNull() }

/** Entrada de efectivo del saldo a favor en la caja abierta del equipo (el cambio que se guardó). Sin caja abierta no se anota. */
internal fun Repository.creditCashIn(device: String, amount: Long, note: String, user: String, at: Long) {
    if (amount <= 0) return
    val session = openSession(device) ?: return
    db.cashSessionQueries.insertMove(session.id, CashMoveType.IN, amount, note.take(200), user, at)
    db.cashSessionQueries.setLastMove("", ClientCredits.CASH_REF)
}

/** "Dar saldo": entra al saldo del cliente sin dinero de por medio. */
internal fun Repository.giveCreditLocal(op: Op.GiveClientCredit, now: Long): Long {
    if (op.amount <= 0) throw RuleException("El monto debe ser mayor que cero")
    if (op.note.isBlank()) throw RuleException("Escribe el motivo")
    return addClientCredit(op.clientId, op.amount, ClientCredits.GIVEN, null, null, op.note, op.user, op.deviceId, now)
}

/**
 * "Quitar saldo": sale del saldo del cliente sin tocar la caja (nunca más de lo que tiene) y con su motivo, que queda en
 * el historial del cliente y en la actividad con el nombre de quien lo quitó.
 */
internal fun Repository.removeCreditLocal(op: Op.RemoveClientCredit, now: Long): Long {
    if (op.amount <= 0) throw RuleException("El monto debe ser mayor que cero")
    if (op.note.isBlank()) throw RuleException("Escribe el motivo")
    db.clientQueries.selectById(op.clientId).executeAsOneOrNull() ?: throw RuleException("Ese cliente no existe")
    return addClientCredit(op.clientId, -op.amount, ClientCredits.REMOVED, null, null, op.note, op.user, op.deviceId, now)
}

/** "Devolver en efectivo": sale del saldo del cliente y de la caja abierta de este equipo (como un retiro). */
internal fun Repository.cashOutCreditLocal(op: Op.CashOutClientCredit, now: Long): Long {
    if (op.amount <= 0) throw RuleException("El monto debe ser mayor que cero")
    val client = db.clientQueries.selectById(op.clientId).executeAsOneOrNull() ?: throw RuleException("Ese cliente no existe")
    val session = openSession(op.deviceId) ?: throw RuleException("Para devolver en efectivo abre la caja de este equipo")
    if (op.amount > expectedCashSync(session)) throw RuleException("No hay tanto efectivo en la caja")
    val id = addClientCredit(op.clientId, -op.amount, ClientCredits.CASH, null, null, op.note, op.user, op.deviceId, now)
    db.cashSessionQueries.insertMove(session.id, CashMoveType.OUT, op.amount,
        listOf("Saldo a favor devuelto a ${client.name}", op.note.trim()).filter { it.isNotBlank() }.joinToString(" · ").take(200), op.user, now)
    db.cashSessionQueries.setLastMove("", ClientCredits.CASH_REF)
    return id
}
