package com.vitrinapos.data

import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

// Deudas sin venta (69): lo que hace cada operación en la base de datos (dentro de la transacción) y lo que leen las pantallas.

private fun Repository.debtOrFail(id: Long, personal: Boolean): com.vitrinapos.db.Debt {
    val d = db.debtQueries.byId(id).executeAsOneOrNull()?.takeIf { it.status != Debts.DELETED } ?: throw RuleException("Esa deuda no existe")
    // Lo que dice el equipo tiene que ser verdad: el permiso se revisó con lo que dijo.
    if (Debts.isPersonal(d.kind) != personal) throw RuleException("Revisa la deuda")
    return d
}

private fun Repository.okPays(debtId: Long) = db.debtQueries.paysOf(debtId).executeAsList().filter { it.status == Banks.OK }

internal fun Repository.saveDebtLocal(op: Op.SaveDebt, now: Long): Long {
    if (op.kind !in Debts.kinds) throw RuleException("Elige de dónde viene la deuda")
    val today = Time.local(now).date
    val client = op.clientId?.let { db.clientQueries.selectById(it).executeAsOneOrNull() ?: throw RuleException("Ese cliente no existe") }
    val name = op.clientName.trim().ifBlank { client?.name.orEmpty() }.take(80).ifBlank { throw RuleException("Elige quién te debe") }
    val phone = op.clientPhone.trim().ifBlank { client?.phone.orEmpty() }.take(30)
    var since = runCatching { LocalDate.parse(op.sinceOn) }.getOrNull() ?: throw RuleException("Revisa la fecha de la deuda")
    if (since > today.plus(DatePeriod(days = 1))) throw RuleException("La deuda no puede ser de después de hoy")
    // Un préstamo del negocio sale hoy de la caja o del banco: es de hoy.
    if (op.kind == Debts.LOAN) since = today
    val first = op.firstDue.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: throw RuleException("Revisa la fecha de la primera cuota") }
    val c = Debts.calc(Debts.Terms(op.principal, op.rate, op.rateMode, op.plan, op.count, op.freq, first, op.installment, since))
    c.error?.let { throw RuleException(it) }
    val mode = if (op.rate <= 0) Debts.NONE else op.rateMode
    val by = op.user.ifBlank { userName }
    val sym = currentSettings().currencySymbol
    if (op.kind == Debts.LOAN) {
        if (op.source != Debts.FROM_CASH && op.source != Debts.FROM_BANK) throw RuleException("Elige de dónde sale el dinero: de la caja o del banco")
        if (op.source == Debts.FROM_BANK && op.bank == null) throw RuleException("Elige el banco de donde sale el dinero")
        if (op.source == Debts.FROM_CASH && op.bank != null) throw RuleException("Elige de dónde sale: de la caja o del banco")
        if (op.source == Debts.FROM_CASH) cashOut(op.deviceId, op.principal, "Préstamo a $name", by, Debts.LOAN_CASH)
    } else if (op.bank != null) throw RuleException("Solo un préstamo del negocio sale de un banco")
    // El motivo (o lo escrito en "Otro"): en la personal y en la de antes; el préstamo del negocio no lleva.
    val reason = when (op.kind) {
        Debts.PERSONAL -> op.reason.trim().take(Debts.OTHER_MAX).ifBlank { Debts.reasons.first() }
        Debts.OLD -> op.reason.trim().take(Debts.OTHER_MAX)
        else -> ""
    }
    val created = when (op.kind) {
        Debts.LOAN -> "Préstamo de ${Money.format(op.principal, sym)} " + if (op.source == Debts.FROM_CASH) "(salió de la caja)" else "(salió del banco)"
        Debts.OLD -> "Deuda de antes de ${Money.format(op.principal, sym)}"
        else -> "Deuda personal de ${Money.format(op.principal, sym)}"
    }
    db.debtQueries.insert(op.kind, client?.id, name, phone, reason, op.principal, if (mode == Debts.NONE) 0.0 else op.rate, mode, c.interest, c.total, c.total,
        op.plan, if (op.plan == Debts.CUOTAS) op.freq else "", Debts.encode(c.cuotas), since.toString(), op.guarantee.trim().take(200),
        op.guaranteePhoto.trim().take(200), op.note.trim().take(300), if (op.kind == Debts.LOAN) op.source else "", op.bank?.accountId,
        Debts.addEvent("", now, "$created · lo anotó $by"), by, op.deviceId, now, now)
    val id = lastRowId()
    tagBranch("debt", id)
    if (op.kind == Debts.LOAN && op.bank != null) bankOut(op.bank, op.principal, Banks.LENT, "debt:$id", "Préstamo a $name", op.deviceId, by, now)
    return id
}

internal fun Repository.payDebtLocal(op: Op.PayDebt, now: Long): Long {
    val d = debtOrFail(op.debtId, op.personal)
    if (d.status != Debts.OPEN || d.balance <= 0) throw RuleException("Esa deuda ya no tiene nada pendiente")
    val sym = currentSettings().currencySymbol
    if (op.amount <= 0) throw RuleException("Escribe cuánto pagó")
    if (op.amount > d.balance) throw RuleException("El abono pasa lo que debe (${Money.format(d.balance, sym)})")
    val personal = Debts.isPersonal(d.kind)
    if (personal && op.method !in Debts.personalMethods) throw RuleException("Elige dónde recibiste el dinero")
    if (!personal && op.method !in Debts.businessMethods) throw RuleException("Elige cómo paga")
    val session = op.deviceId.takeIf { it.isNotBlank() }?.let { db.cashSessionQueries.selectOpen(it).executeAsOneOrNull() }
    if (personal && op.method == Debts.DRAWER && session == null) throw RuleException("Abre la caja de este equipo para anotar lo que se cobró en ella")
    if (!personal && op.method == PaymentMethods.CASH && currentSettings().requireCash && session == null) throw RuleException("Para cobrar en efectivo abre la caja de este equipo")
    val (interest, capital) = Debts.split(op.amount, d.balance, d.interest, d.total, okPays(d.id).sumOf { it.interest })
    val by = op.user.ifBlank { userName }
    db.debtQueries.payInsert(d.id, db.debtQueries.nextNumber().executeAsOne(), if (personal) 1 else 0, op.amount, interest, capital, op.method,
        op.accountId, op.note.trim().take(200), by, op.deviceId, now, now)
    val id = lastRowId()
    tagBranch("debtPayment", id)
    val left = d.balance - op.amount
    db.debtQueries.setBalance(left, if (left == 0L) Debts.PAID else Debts.OPEN, now, d.id)
    // Del negocio por transferencia: entra al banco por confirmar; con tarjeta, a "Tarjetas por depositar" (como un abono).
    if (!personal) {
        val acc = when (op.method) {
            PaymentMethods.TRANSFER -> transferAccount(op.accountId)
            PaymentMethods.CARD -> cardsAccount(now)
            else -> null
        }
        if (acc != null) addBankMove(acc.id, op.amount, Banks.CREDIT, if (op.method == PaymentMethods.TRANSFER) Banks.PENDING else Banks.OK, null, null, null, "",
            "Abono de deuda · ${d.clientName}", op.deviceId, by, now, link = "debtPay:$id")
    }
    return id
}

internal fun Repository.voidDebtPayLocal(op: Op.VoidDebtPayment, now: Long) {
    val p = db.debtQueries.payById(op.id).executeAsOneOrNull() ?: throw RuleException("Ese abono no existe")
    if ((p.personal == 1L) != op.personal) throw RuleException("Revisa el abono")
    if (p.status != Banks.OK) throw RuleException("Ese abono ya está anulado")
    if (op.reason.isBlank()) throw RuleException("Escribe el motivo")
    val d = debtOrFail(p.debtId, op.personal)
    if (d.status == Debts.FORGIVEN) throw RuleException("Esa deuda se perdonó: ya no se le anulan abonos")
    db.debtQueries.setBalance(d.balance + p.amount, Debts.OPEN, now, d.id)
    db.bankQueries.voidByLink("debtPay:${p.id}")
    val by = op.user.ifBlank { userName }
    val session = op.deviceId.takeIf { it.isNotBlank() }?.let { db.cashSessionQueries.selectOpen(it).executeAsOneOrNull() }
    val inDrawer = (p.personal == 0L && p.method == PaymentMethods.CASH) || (p.personal == 1L && p.method == Debts.DRAWER)
    if (inDrawer && session != null) {
        val taken = p.takenAt != null
        when {
            // De otro turno y todavía en la gaveta: se devuelve de la caja de hoy.
            !taken && p.createdAt < session.openedAt -> db.cashSessionQueries.insertMove(session.id, CashMoveType.REFUND, p.amount, "Anulación de un abono · ${op.reason.trim()}".take(200), by, now)
            // Ya se había sacado en este mismo turno: el abono deja de sumar, así que el retiro se compensa (la gaveta no cambia).
            taken && p.createdAt >= session.openedAt && (p.takenAt ?: 0) >= session.openedAt -> {
                db.cashSessionQueries.insertMove(session.id, CashMoveType.IN, p.amount, "Dinero del dueño (apartado) · anulación", by, now)
                db.cashSessionQueries.setLastMove("", Debts.OWNER_CASH)
            }
        }
    }
    db.debtQueries.payVoid(now, p.id)
}

internal fun Repository.rescheduleDebtLocal(op: Op.RescheduleDebt, now: Long) {
    val d = debtOrFail(op.debtId, op.personal)
    if (d.status != Debts.OPEN || d.balance <= 0) throw RuleException("Esa deuda ya no tiene nada pendiente")
    val today = Time.local(now).date
    val first = op.firstDue.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: throw RuleException("Revisa la fecha de la primera cuota") }
    val cuotas = when (op.plan) {
        Debts.FREE -> emptyList()
        Debts.ON_DATE -> listOf(Debts.Cuota(1, first ?: throw RuleException("Elige la fecha en que te paga"), d.balance))
        Debts.CUOTAS -> {
            if (op.count !in 1..Debts.MAX_CUOTAS) throw RuleException("Las cuotas van de 1 a ${Debts.MAX_CUOTAS}")
            if (op.freq !in Debts.freqs) throw RuleException("Elige cada cuánto paga")
            val (list, err) = Debts.schedule(d.balance, op.count, op.freq, first ?: throw RuleException("Elige la fecha de la primera cuota"), op.installment)
            err?.let { throw RuleException(it) }
            list
        }
        else -> throw RuleException("Elige cómo te va a pagar")
    }
    if (first != null && first < today.plus(DatePeriod(days = -1))) throw RuleException("La primera cuota no puede ser de antes de hoy")
    val sym = currentSettings().currencySymbol
    val text = "Reprogramó lo que falta (${Money.format(d.balance, sym)}): " + when (op.plan) {
        Debts.FREE -> "cuando pueda"
        Debts.ON_DATE -> "todo el ${RepairDeposits.dmy(first!!)}"
        else -> Debts.cuotasText(cuotas, op.freq, sym) + " desde el ${RepairDeposits.dmy(first!!)}"
    } + " · ${op.user.ifBlank { userName }}"
    db.debtQueries.setPlan(op.plan, if (op.plan == Debts.CUOTAS) op.freq else "", Debts.encode(cuotas), okPays(d.id).sumOf { it.amount },
        Debts.addEvent(d.events, now, text), now, d.id)
}

internal fun Repository.forgiveDebtLocal(op: Op.ForgiveDebt, now: Long) {
    val d = debtOrFail(op.debtId, op.personal)
    if (d.status != Debts.OPEN || d.balance <= 0) throw RuleException("Esa deuda ya no tiene nada pendiente")
    if (op.reason.isBlank()) throw RuleException("Escribe por qué la perdonas")
    val sym = currentSettings().currencySymbol
    db.debtQueries.setForgiven(d.balance, Debts.addEvent(d.events, now, "Perdonó lo que faltaba (${Money.format(d.balance, sym)}) · ${op.reason.trim()} · ${op.user.ifBlank { userName }}"), now, d.id)
}

internal fun Repository.deleteDebtLocal(op: Op.DeleteDebt, now: Long) {
    val d = debtOrFail(op.debtId, op.personal)
    if (okPays(d.id).isNotEmpty()) throw RuleException("Esa deuda tiene abonos: en vez de borrarla, perdona lo que falta")
    val by = op.user.ifBlank { userName }
    // El préstamo del negocio que se borra: el dinero vuelve a donde salió.
    if (d.kind == Debts.LOAN && d.status == Debts.OPEN) {
        if (d.source == Debts.FROM_CASH) {
            val session = op.deviceId.takeIf { it.isNotBlank() }?.let { db.cashSessionQueries.selectOpen(it).executeAsOneOrNull() }
                ?: throw RuleException("Ese préstamo salió de la caja: abre la caja para devolver el efectivo")
            db.cashSessionQueries.insertMove(session.id, CashMoveType.IN, d.principal, "Préstamo a ${d.clientName} (borrado)", by, now)
            db.cashSessionQueries.setLastMove("", Debts.LOAN_CASH)
        } else db.bankQueries.voidByLink("debt:${d.id}")
    }
    db.debtQueries.setDeleted(Debts.addEvent(d.events, now, "Borró la deuda · $by"), now, d.id)
}

internal fun Repository.signDebtLocal(op: Op.SignDebt, now: Long) {
    val d = debtOrFail(op.debtId, op.personal)
    if (op.strokes.isBlank()) throw RuleException("Falta la firma")
    if (op.strokes.length > 60_000) throw RuleException("La firma es muy grande: bórrala y fírmala otra vez")
    val again = d.signature.isNotBlank()
    db.debtQueries.setSignature(op.strokes, now, Debts.addEvent(d.events, now, if (again) "Firmó otra vez el acuerdo" else "Firmó el acuerdo"), now, d.id)
}

internal fun Repository.takeOwnerCashLocal(op: Op.TakeOwnerCash, now: Long): Long {
    val session = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull() ?: throw RuleException("La caja de este equipo está cerrada")
    val pending = db.debtQueries.ownerPending(op.deviceId).executeAsList()
    if (pending.isEmpty()) throw RuleException("No hay dinero del dueño apartado en esta caja")
    val total = pending.sumOf { it.amount }
    val by = op.user.ifBlank { userName }
    db.cashSessionQueries.insertMove(session.id, CashMoveType.OUT, total, "Se sacó el dinero del dueño (no es del negocio)", by, now)
    db.cashSessionQueries.setLastMove("", Debts.OWNER_CASH)
    pending.forEach { db.debtQueries.setTaken(now, by, now, it.id) }
    return total
}

/** Lo cobrado en esta caja que entra a la gaveta: abonos en efectivo de deudas del negocio y lo personal cobrado en la caja. */
internal fun Repository.debtCashIn(session: com.vitrinapos.db.CashSession, personal: Boolean): Long =
    db.debtQueries.paysBetween(session.openedAt, session.closedAt ?: Long.MAX_VALUE).executeAsList().filter {
        it.status == Banks.OK && (session.deviceId.isBlank() || it.deviceId == session.deviceId) &&
            if (personal) it.personal == 1L && it.method == Debts.DRAWER else it.personal == 0L && it.method == PaymentMethods.CASH
    }.sumOf { it.amount }

/** El dinero del dueño que sigue en la gaveta de un equipo (cobrado en la caja y sin sacar, de este turno o de antes). */
internal fun Repository.ownerPendingSync(device: String): List<com.vitrinapos.db.DebtPayment> = db.debtQueries.ownerPending(device).executeAsList()

// ---------------- Lo que leen las pantallas ----------------

/** Las deudas sin venta ([personal]: solo las personales, solo las del negocio, o null = todas), con sus abonos. */
suspend fun Repository.debtRows(personal: Boolean?, now: Long = Time.now()): List<Debts.Row> = withContext(platform.io) {
    val today = Time.local(now).date
    db.debtQueries.listAll().executeAsList().filter { personal == null || Debts.isPersonal(it.kind) == personal }
        .map { Debts.Row(it, db.debtQueries.paysOf(it.id).executeAsList(), today) }
}

suspend fun Repository.debtRow(id: Long, now: Long = Time.now()): Debts.Row? = withContext(platform.io) {
    db.debtQueries.byId(id).executeAsOneOrNull()?.takeIf { it.status != Debts.DELETED }?.let { Debts.Row(it, db.debtQueries.paysOf(it.id).executeAsList(), Time.local(now).date) }
}

suspend fun Repository.debtRowsOfClient(clientId: Long, now: Long = Time.now()): List<Debts.Row> = withContext(platform.io) {
    val today = Time.local(now).date
    db.debtQueries.byClient(clientId).executeAsList().map { Debts.Row(it, db.debtQueries.paysOf(it.id).executeAsList(), today) }
}

/** Un abono con su deuda (para el recibo). */
suspend fun Repository.debtPayment(id: Long): Pair<com.vitrinapos.db.DebtPayment, com.vitrinapos.db.Debt>? = withContext(platform.io) {
    db.debtQueries.payById(id).executeAsOneOrNull()?.let { p -> db.debtQueries.byId(p.debtId).executeAsOneOrNull()?.let { p to it } }
}

/** El resumen de la derecha: lo que te deben, lo cobrado este mes, los intereses cobrados del año y cuántas vencidas. */
data class DebtSummary(val owed: Long, val collectedMonth: Long, val interestYear: Long, val late: Int, val lateAmount: Long, val count: Int)

fun debtSummary(rows: List<Debts.Row>, now: Long = Time.now()): DebtSummary {
    val month = Time.startOfMonth(now)
    val year = Time.startOfDay(LocalDate(Time.local(now).year, 1, 1))
    val open = rows.filter { it.open }
    val pays = rows.flatMap { it.ok }
    return DebtSummary(open.sumOf { it.d.balance }, pays.filter { it.createdAt >= month }.sumOf { it.amount }, pays.filter { it.createdAt >= year }.sumOf { it.interest },
        open.count { it.lateDays > 0 }, open.filter { it.lateDays > 0 }.sumOf { it.d.balance }, open.size)
}

/** El dinero del dueño en la gaveta de este equipo, con de quién es cada abono (lo ve el dueño). */
suspend fun Repository.ownerCashPending(device: String = deviceId): List<Pair<com.vitrinapos.db.DebtPayment, String>> = withContext(platform.io) {
    ownerPendingSync(device).map { p -> p to (db.debtQueries.byId(p.debtId).executeAsOneOrNull()?.clientName ?: "") }
}

/** Cuotas que vencen mañana (o ya vencidas) de las deudas abiertas: para el aviso de Inicio. */
suspend fun Repository.debtDueSoon(personal: Boolean, now: Long = Time.now()): List<Pair<Debts.Row, Debts.CuotaState>> {
    val tomorrow = Time.local(now).date.plus(DatePeriod(days = 1))
    return debtRows(if (personal) null else false, now).filter { it.open }.mapNotNull { r ->
        r.next?.takeIf { it.c.due <= tomorrow }?.let { r to it }
    }.sortedBy { it.second.c.due }
}

/** Lo que te deben en las deudas del negocio (para el balance y Lo que tiene el negocio). */
internal fun Repository.businessDebtBalanceSync(): Long =
    db.debtQueries.listOpen().executeAsList().filter { !Debts.isPersonal(it.kind) }.sumOf { it.balance }
