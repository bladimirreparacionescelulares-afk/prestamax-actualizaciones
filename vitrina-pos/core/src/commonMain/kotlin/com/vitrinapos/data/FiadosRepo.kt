package com.vitrinapos.data

import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

// Fiados de equipos (88): lo que hace cada operación en la base de datos (dentro de la transacción) y lo que leen las pantallas,
// la nube (la página del cliente y los recordatorios) y los reportes. Las cuentas están en [Fiados].

private val PHOTO = Regex("[A-Za-z0-9_.-]{1,80}")

/** El módulo y su configuración, leídos ahora de la base (ver [Fiados.MOD_KEY]). */
fun Repository.fiadoConfNow(): Fiados.Conf = Fiados.conf(
    db.settingQueries.selectAll().executeAsList().filter { it.key == Fiados.MOD_KEY || it.key == Fiados.CFG_KEY }.associate { it.key to it.content })

/** Guarda la configuración de los fiados (y el interruptor del módulo, si se pasa). */
suspend fun Repository.saveFiadoConf(cfg: Fiados.Config, on: Boolean? = null) {
    runOp(Op.SaveSettings(buildMap { put(Fiados.CFG_KEY, Fiados.encode(cfg)); on?.let { put(Fiados.MOD_KEY, it.toString()) } }))
}

internal fun Repository.fiadoOrFail(id: Long): com.vitrinapos.db.Fiado =
    db.fiadoQueries.byId(id).executeAsOneOrNull() ?: throw RuleException("Ese fiado no existe")

/** Los abonos a la venta del fiado (el inicial también), sin los anulados. */
private fun Repository.fiadoCredits(saleId: Long?): List<Fiados.Paid> =
    if (saleId == null) emptyList() else db.creditQueries.bySale(saleId).executeAsList().filter { it.status == CreditStatus.OK }.map { Fiados.Paid(it.createdAt, it.amount) }

/** El fiado con lo que debe su venta y cómo va hoy ([full]: con sus cobros y los comprobantes del cliente). */
fun Repository.fiadoRowSync(f: com.vitrinapos.db.Fiado, today: LocalDate = Time.local(Time.now()).date, full: Boolean = true): Fiados.Row {
    val balance = f.saleId?.let { db.saleQueries.selectById(it).executeAsOneOrNull() }?.takeIf { it.status == SaleStatus.OK }?.balance ?: 0L
    return Fiados.Row(f, balance, fiadoCredits(f.saleId),
        if (full) db.fiadoQueries.paysOf(f.id).executeAsList() else emptyList(),
        db.fiadoQueries.proofsOf(f.id).executeAsList(), today)
}

private fun Repository.event(f: com.vitrinapos.db.Fiado, now: Long, kind: String, text: String) = Fiados.addEvent(f.events, now, kind, text)

// ================= Aplicar =================

internal fun Repository.applyFiado(op: Op.FiadoOp, now: Long): JsonElement = when (op) {
    is Op.SaveFiado -> JsonPrimitive(saveFiadoLocal(op, now))
    is Op.CollectFiado -> JsonPrimitive(collectFiadoLocal(op, now))
    is Op.RescheduleFiado -> { rescheduleFiadoLocal(op, now); JsonNull }
    is Op.WaiveFiadoFees -> { waiveFiadoLocal(op, now); JsonNull }
    is Op.CancelFiado -> { cancelFiadoLocal(op, now); JsonNull }
    is Op.SignFiado -> { signFiadoLocal(op, now); JsonNull }
    is Op.LogFiado -> { logFiadoLocal(op, now); JsonNull }
    is Op.SetFiadoPhotos -> { setFiadoPhotosLocal(op, now); JsonNull }
    is Op.SaveFiadoProof -> JsonPrimitive(saveFiadoProofLocal(op, now))
    is Op.DecideFiadoProof -> { decideFiadoProofLocal(op, now); JsonNull }
    is Op.RecoverFiado -> { recoverFiadoLocal(op, now); JsonNull }
    is Op.SetFiadoCollector -> { setCollectorLocal(op, now); JsonNull }
    is Op.RefundFiadoOverpay -> { refundOverpayLocal(op, now); JsonNull }
    is Op.SaveClientMsg -> JsonPrimitive(saveClientMsgLocal(op, now))
    is Op.SetClientMsg -> { setClientMsgLocal(op, now); JsonNull }
}

internal fun Repository.saveFiadoLocal(op: Op.SaveFiado, now: Long): Long {
    val today = Time.local(now).date
    val sym = currentSettings().currencySymbol
    val c = op.client
    val client = c.clientId?.let { db.clientQueries.selectById(it).executeAsOneOrNull() ?: throw RuleException("Ese cliente no existe") }
    val name = c.name.trim().ifBlank { client?.name.orEmpty() }.take(80).ifBlank { throw RuleException("Escribe a quién le fías") }
    val phone = c.phone.trim().ifBlank { client?.phone.orEmpty() }.take(30)
    if (phone.count { it.isDigit() } < 7) throw RuleException("Escribe el teléfono del cliente (para los recordatorios)")
    val email = c.email.trim().ifBlank { client?.email.orEmpty() }.take(120)
    if (email.isNotBlank() && !Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$").matches(email)) throw RuleException("Revisa el correo del cliente")
    val doc = c.doc.trim().ifBlank { client?.docId.orEmpty() }.take(30)
    listOf(c.photoFront, c.photoBack, c.photoFace).forEach { if (it.isNotBlank() && !PHOTO.matches(it)) throw RuleException("Vuelve a tomar las fotos") }
    val p = db.productQueries.selectById(op.productId).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: throw RuleException("Elige el equipo del inventario")
    if (p.isService == 1L) throw RuleException("${p.fullName} es un servicio: elige un equipo del inventario")
    val serial = op.serial.trim()
    if (p.serialized == 1L && serial.isBlank()) throw RuleException("Escanea o escribe el IMEI del ${p.fullName}")
    if (op.lateFee < 0) throw RuleException("El recargo no puede ser negativo")
    if (op.graceDays !in 0..30) throw RuleException("Los días de gracia van de 0 a 30")
    val first = runCatching { LocalDate.parse(op.first) }.getOrNull() ?: throw RuleException("Elige la fecha de la primera cuota")
    if (first < today) throw RuleException("La primera cuota no puede ser de antes de hoy")
    // Mejoras (90): los productos de más (accesorios, sin IMEI) van en la misma venta a crédito y salen del inventario.
    if (op.extras.size > 20) throw RuleException("Son muchos productos en un solo fiado")
    val extraLines = op.extras.filter { it.qty > 0 }.map { e ->
        val ep = db.productQueries.selectById(e.productId).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: throw RuleException("Uno de los productos ya no existe")
        if (ep.serialized == 1L) throw RuleException("${ep.fullName} lleva IMEI: fíalo como el equipo (en otro fiado)")
        if (e.price < 0 || e.qty > 999) throw RuleException("Revisa ${ep.fullName}")
        CartLine.of(ep, e.qty, emptyList(), now).copy(price = e.price, listPrice = 0, listPct = 0)
    }
    val extras = extraLines.map { Fiados.Extra(it.name, it.qty, Math.round(it.qty * it.price)) }
    val price = op.price + extras.sumOf { it.amount }
    val plan = Fiados.plan(price, op.down, op.rate, op.count, op.freq, op.freqDay, first)
    plan.error?.let { throw RuleException(it) }
    // Las reglas: la del tipo de equipo (inicial mínima y cuotas máximas) y "No fiar"; fuera de ellas, con permiso del dueño.
    val cfg = fiadoConfNow().cfg
    if (op.authorizedBy.isBlank()) {
        Fiados.ruleProblem(Fiados.ruleFor(cfg.rules, p.fullName, op.price), price, op.down, op.count, sym)?.let { throw RuleException("$it: pide permiso al dueño") }
        if (cfg.checkClient) {
            val h = Fiados.history(fiadoHistoryRowsSync(c.clientId, c.phone.ifBlank { client?.phone.orEmpty() }, today), cfg)
            if (h.risk == Fiados.Risk.NO) throw RuleException("No fiar: ${h.reason} Pide permiso al dueño")
        }
    }
    if (op.down > 0 && op.downMethod !in PaymentMethods.all) throw RuleException("Elige cómo paga el inicial")
    if (op.down > 0 && op.downMethod == PaymentMethods.CASH && currentSettings().requireCash && db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull() == null)
        throw RuleException("Para cobrar el inicial en efectivo abre la caja de este equipo")
    listOf(op.signClient, op.signSeller).forEach { if (it.isNotBlank() && (it.length > Signature.MAX || !Signature.valid(it))) throw RuleException("Vuelve a firmar") }
    val by = op.user.ifBlank { userName }
    val number = db.fiadoQueries.nextNumber().executeAsOne()
    val code = Fiados.code(number)
    // El cliente: el que se eligió (se completan sus datos que faltaban) o uno nuevo.
    val clientId = client?.id?.also { id ->
        if (client.phone.isBlank() || client.email.isBlank() || client.docId.isBlank())
            db.clientQueries.update(client.name, client.phone.ifBlank { phone }, client.email.ifBlank { email }, client.docId.ifBlank { doc }, client.address, client.notes, id)
    } ?: run {
        db.clientQueries.insert(name, phone, email, doc, "", "Fiado $code", now)
        db.clientQueries.lastId().executeAsOne()
    }
    // WhatsApp automático (89): "Acepta recibir avisos por WhatsApp" queda en el cliente (con la fecha).
    c.waOptIn?.let { setClientWaOpt(clientId, it, now) }
    // La venta a crédito del equipo (sale del inventario, con su comprobante como cualquier venta a crédito). El interés va en
    // una línea exenta: así lo que debe la venta es la suma de las cuotas.
    val device = CartLine.of(p, 1.0, if (p.serialized == 1L) listOf(serial) else emptyList(), now).copy(price = op.price, listPrice = 0, listPct = 0)
    val lines = listOf(device) + extraLines + if (plan.interest > 0)
        listOf(CartLine(null, "Financiamiento · interés del fiado $code", code, 1.0, plan.interest, 0, false, null, false, service = true)) else emptyList()
    val dueAt = Time.startOfDay(plan.last!!) + 86_399_000L
    val saleId = fiadoSale(Op.RecordSale(
        lines, clientId, name, 0, PaymentMethods.CREDIT, op.down, null, op.deviceId, op.userId, by, now, fiscal = op.fiscal, dueAt = dueAt,
        downMethod = op.downMethod, pays = if (op.down > 0) listOf(PayPart(op.downMethod, op.down, accountId = op.downAccountId, ref = op.downRef.trim().take(40))) else emptyList(),
    ))
    val sale = db.saleQueries.selectById(saleId).executeAsOne()
    // Con los precios sin ITBIS la venta suma el impuesto: las cuotas se reparten sobre lo que de verdad debe la venta.
    val cuotas = if (sale.balance == plan.total) plan.cuotas
        else Fiados.split(sale.balance, op.count).mapIndexed { i, a -> Debts.Cuota(i + 1, plan.cuotas[i].due, a) }
    val brand = Fiados.brandOf(p.fullName)
    val contract = op.contract.trim().take(8_000).ifBlank {
        val facts = Fiados.contractFacts(name, doc, p.fullName, serial, plan.copy(cuotas = cuotas, total = cuotas.sumOf { it.amount }), op.freq, op.lateFee, op.graceDays, op.rate, sym,
            extras.map { it.name })
        (facts.map { "${it.first}: ${it.second}" } + "" + Fiados.clauses(cfg.clauses, op.lateFee, op.graceDays, sym, Fiados.earlyOf(cfg)).mapIndexed { i, t -> "${i + 1}. $t" }).joinToString("\n")
    }
    val signed = if (op.signClient.isNotBlank() || op.signSeller.isNotBlank()) now else null
    db.fiadoQueries.insert(
        number, saleId, clientId, name, phone, email, doc, c.refName.trim().take(80), c.refPhone.trim().take(30), c.photoFront, c.photoBack, c.photoFace,
        p.id, p.fullName.take(80), brand, serial.take(40), price, op.down, if (op.down > 0) op.downMethod else "", op.rate, plan.interest, cuotas.sumOf { it.amount },
        op.freq, op.freqDay.toLong(), Debts.encode(cuotas), op.down, now, op.lateFee, op.graceDays.toLong(), contract, op.signClient, op.signSeller, signed,
        Fiados.addEvent("", now, Fiados.EV_NOTE, "Fiado $code: ${p.fullName}" + (if (extras.isNotEmpty()) " + ${extras.joinToString(", ") { it.name }}" else "") +
            " a $name · inicial ${Money.whole(op.down, sym)} · ${Fiados.cuotasText(cuotas, op.freq, sym)} · lo hizo $by" +
            (if (op.authorizedBy.isNotBlank()) " · fuera de las reglas, lo permitió ${op.authorizedBy.trim().take(40)}" else "")),
        by, op.deviceId, now, now,
    )
    val id = lastRowId()
    tagBranch("fiado", id)
    val sellerName = op.sellerName.trim().ifBlank { if (op.sellerId == null) by else db.appUserQueries.selectAll().executeAsList().firstOrNull { it.id == op.sellerId }?.name.orEmpty() }.take(60)
    db.fiadoQueries.setPeople(op.sellerId ?: op.userId, sellerName, cfg.commissionPct, op.collectorId, op.collectorName.trim().take(60), Fiados.encodeExtras(extras), now, id)
    return id
}

/**
 * Cobra un fiado: primero el recargo (una venta aparte "Recargo por atraso") y después las cuotas (un abono a la venta del
 * equipo). Con [Op.CollectFiado.discount] (saldar antes), antes del abono se rebaja la venta con [Repository.fiadoDiscount].
 * [online]: lo pagó el cliente en su página con tarjeta (Pagar mi cuota): el cobro ya entró a "Tarjetas por depositar".
 */
internal fun Repository.collectFiadoLocal(op: Op.CollectFiado, now: Long, online: Boolean = false, promised: Boolean = false): Long {
    val f = fiadoOrFail(op.fiadoId)
    if (f.status == Fiados.CANCELLED) throw RuleException("Ese fiado está anulado")
    val sym = currentSettings().currencySymbol
    if (op.method !in PaymentMethods.all) throw RuleException("Elige cómo pagó")
    if (op.amount <= 0) throw RuleException("Escribe cuánto pagó")
    if (op.fee < 0 || op.fee > op.amount) throw RuleException("Revisa el recargo")
    if (op.discount < 0) throw RuleException("Revisa el descuento")
    val r = fiadoRowSync(f, Time.local(now).date)
    val cuota = op.amount - op.fee
    if (!op.offline) {
        if (op.fee > r.feesDue) throw RuleException("El recargo es de ${Money.whole(r.feesDue, sym)}")
        if (r.feesDue > 0 && op.fee < minOf(r.feesDue, op.amount)) throw RuleException("Primero se cobra el recargo (${Money.whole(r.feesDue, sym)})")
        if (cuota + op.discount > r.balance) throw RuleException("El cobro pasa lo que debe (${Money.whole(r.owed, sym)})")
    }
    // Saldar antes: el descuento es solo al pagar todo lo que falta, y nunca más de lo configurado (se puede bajar o quitar).
    if (op.discount > 0) {
        if (op.offline) throw RuleException("El descuento por saldar antes necesita internet")
        // [promised]: "Pagar todo hoy" en la página del cliente: se respeta el descuento que se le mostró al crear el enlace.
        val max = if (promised) r.balance else Fiados.earlyDiscount(r, fiadoConfNow().cfg)
        if (max <= 0) throw RuleException("El descuento por saldar antes está apagado (Configuración de fiados)")
        if (op.discount > max) throw RuleException("El descuento por saldar antes es de hasta ${Money.whole(max, sym)}")
        if (cuota + op.discount != r.balance || op.fee != r.feesDue) throw RuleException("El descuento por saldar antes es solo al pagar todo lo que falta (${Money.whole(r.owed - op.discount, sym)})")
    }
    if (op.method == PaymentMethods.CASH && currentSettings().requireCash && db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull() == null)
        throw RuleException("Para cobrar en efectivo abre la caja de este equipo")
    val by = op.user.ifBlank { userName }
    val code = Fiados.code(f.number)
    // El recargo: una venta pequeña aparte ("Recargo por atraso"), con su comprobante y en la caja como cualquier venta.
    var feeSaleId: Long? = null
    if (op.fee > 0) {
        // Cobrado sin internet: el recargo se calculó en el equipo con las mismas reglas. Si al llegar ya se debía menos
        // (otro equipo lo cobró o lo perdonaron), el dinero entró igual: la venta queda y lo de más queda "para revisar".
        if (op.offline && op.fee > r.feesDue) db.auditQueries.insert("Recargo de más para revisar",
            ("${f.clientName} pagó ${Money.whole(op.fee - r.feesDue.coerceAtLeast(0), sym)} de recargo de más en el fiado $code (cobrado sin internet, " +
                "ya se debía menos). Devuélveselo o anótalo a su favor.").take(400), by, localDeviceName, now)
        feeSaleId = fiadoSale(Op.RecordSale(
            listOf(CartLine(null, "Recargo por atraso · fiado $code", code, 1.0, op.fee, 0, false, null, false, service = true)),
            f.clientId, f.clientName, 0, op.method, op.fee, null, op.deviceId, op.userId, by, now,
            pays = listOf(PayPart(op.method, op.fee, if (op.method == PaymentMethods.CASH) op.fee else 0, op.accountId, op.ref.trim().take(40))),
            // El e-CF que firmó el equipo sin internet (la nube no firma otro).
            ecf = op.feeEcf, offline = op.offline,
        ), online)
        db.fiadoQueries.setFees(f.feesPaid + if (op.offline) minOf(op.fee, r.feesDue.coerceAtLeast(0)) else op.fee, f.feesWaived, f.events, now, f.id)
    }
    // Saldar antes: la venta baja lo rebajado (devolución de parte del interés, con su nota de crédito si tiene e-CF).
    if (op.discount > 0) {
        val saleId = f.saleId ?: throw RuleException("Este fiado no tiene su venta")
        val off = fiadoDiscount(saleId, op.discount, "${Fiados.DISCOUNT_REASON} · fiado $code", op.deviceId, by, now)
        if (off != op.discount) throw RuleException("No se pudo aplicar el descuento: vuelve a intentarlo")
    }
    // Las cuotas: un abono a la venta del equipo (Por cobrar, Caja y bancos y los reportes lo ven como cualquier abono).
    var number: Long? = null
    if (cuota > 0) {
        val saleId = f.saleId ?: throw RuleException("Este fiado no tiene su venta")
        number = fiadoCredit(Op.ReceiveCreditPayment(f.clientId, saleId, cuota, op.method,
            "Cuota · fiado $code" + (if (op.note.isNotBlank()) " · ${op.note.trim()}" else ""), op.deviceId, by, op.offline, op.accountId), now, bank = !online)
    }
    val note = listOf(op.note.trim(), if (op.discount > 0) "${Fiados.DISCOUNT_REASON} ${Money.whole(op.discount, sym)}" else "").filter { it.isNotBlank() }.joinToString(" · ")
    db.fiadoQueries.payInsert(f.id, op.amount, op.fee, cuota, op.method, op.accountId, number, feeSaleId, note.take(200), by, op.deviceId, now, now)
    val payId = lastRowId()
    tagBranch("fiadoPay", payId)
    val cur = fiadoOrFail(f.id)
    db.fiadoQueries.setEvents(event(cur, now, Fiados.EV_PAY, (if (online) "Pagó en línea" else "Cobró") + " ${Money.whole(op.amount, sym)} (${op.method})" +
        (if (op.fee > 0) " · ${Money.whole(op.fee, sym)} de recargo" else "") +
        (if (op.discount > 0) " · ${Fiados.DISCOUNT_REASON.lowercase()} ${Money.whole(op.discount, sym)}" else "") + " · $by"), now, f.id)
    settleFiado(f.id, now)
    return payId
}

/** Si ya no debe nada (ni cuotas ni recargo), queda saldado. */
internal fun Repository.settleFiado(id: Long, now: Long) {
    val f = db.fiadoQueries.byId(id).executeAsOneOrNull()?.takeIf { it.status == Fiados.ACTIVE } ?: return
    val r = fiadoRowSync(f, Time.local(now).date, full = false)
    if (r.balance <= 0 && r.feesDue <= 0) {
        db.fiadoQueries.setStatus(Fiados.PAID, now, "", event(f, now, Fiados.EV_NOTE, "¡Saldado!"), now, f.id)
        // Mejoras (90): la comisión del vendedor se gana al saldarse (con el % que había al hacer el fiado).
        if (f.commissionPct > 0) db.fiadoQueries.setCommission(Fiados.commissionOf(f.price, f.commissionPct), now, f.id)
    }
}

/** Un abono a una venta (por cualquier camino: Por cobrar, un enlace de pago…): si es la de un fiado, puede quedar saldado. */
internal fun Repository.fiadoAfterCredit(saleId: Long, now: Long) {
    db.fiadoQueries.bySale(saleId).executeAsList().firstOrNull { it.status == Fiados.ACTIVE }?.let { settleFiado(it.id, now) }
}

/** Se anuló un recibo de abono: el cobro del fiado con ese recibo queda anulado (y el fiado vuelve a deber). */
internal fun Repository.fiadoAfterCreditVoid(number: Long, now: Long) {
    for (p in db.fiadoQueries.payByCredit(number).executeAsList()) {
        if (p.status != Banks.OK) continue
        if (p.fee == 0L) db.fiadoQueries.paySetStatus(Banks.VOID, now, p.id)
        val f = db.fiadoQueries.byId(p.fiadoId).executeAsOneOrNull() ?: continue
        val back = if (f.status == Fiados.PAID) Fiados.ACTIVE else f.status
        db.fiadoQueries.setStatus(back, if (back == Fiados.ACTIVE) null else f.closedAt, f.closeReason,
            event(f, now, Fiados.EV_NOTE, "Se anuló el recibo #${number.toString().padStart(4, '0')}: vuelve a deberse"), now, f.id)
        if (f.status == Fiados.PAID && f.commission > 0) db.fiadoQueries.setCommission(0, now, f.id)
    }
}

/** Se anuló la venta del recargo de un cobro: ese recargo vuelve a deberse. */
internal fun Repository.fiadoAfterSaleVoid(saleId: Long, now: Long) {
    val p = db.fiadoQueries.payByFeeSale(saleId).executeAsList().firstOrNull { it.status == Banks.OK } ?: return
    val f = db.fiadoQueries.byId(p.fiadoId).executeAsOneOrNull() ?: return
    db.fiadoQueries.setFees((f.feesPaid - p.fee).coerceAtLeast(0), f.feesWaived, event(f, now, Fiados.EV_NOTE, "Se anuló la venta del recargo: vuelve a deberse"), now, f.id)
    if (p.cuota == 0L) db.fiadoQueries.paySetStatus(Banks.VOID, now, p.id)
    if (f.status == Fiados.PAID) {
        db.fiadoQueries.setStatus(Fiados.ACTIVE, null, "", fiadoOrFail(f.id).events, now, f.id)
        if (f.commission > 0) db.fiadoQueries.setCommission(0, now, f.id)
    }
}

/** La venta de un fiado activo no se anula ni se devuelve desde Ventas: se anula el fiado (el texto del aviso). */
internal fun Repository.fiadoGuard(saleId: Long): String? =
    db.fiadoQueries.bySale(saleId).executeAsList().firstOrNull { it.status != Fiados.CANCELLED }?.let {
        "Esta venta es el fiado ${Fiados.code(it.number)}: para devolver el equipo, anula el fiado en Fiados de equipos"
    }

internal fun Repository.rescheduleFiadoLocal(op: Op.RescheduleFiado, now: Long) {
    val f = fiadoOrFail(op.fiadoId)
    if (f.status != Fiados.ACTIVE) throw RuleException("Ese fiado ya no está activo")
    if (op.reason.isBlank()) throw RuleException("Escribe por qué se reprograma")
    val today = Time.local(now).date
    val r = fiadoRowSync(f, today, full = false)
    if (r.balance <= 0) throw RuleException("Ya pagó todas las cuotas")
    if (op.count !in 1..Fiados.MAX_CUOTAS) throw RuleException("Las cuotas van de 1 a ${Fiados.MAX_CUOTAS}")
    if (op.freq !in Fiados.freqs) throw RuleException("Elige cada cuánto paga")
    val first = runCatching { LocalDate.parse(op.first) }.getOrNull() ?: throw RuleException("Elige la fecha de la primera cuota")
    if (first < today) throw RuleException("La primera cuota no puede ser de antes de hoy")
    val dates = Fiados.dueDates(first, op.freq, op.freqDay, op.count)
    val cuotas = Fiados.split(r.balance, op.count).mapIndexed { i, a -> Debts.Cuota(i + 1, dates[i], a) }
    val sym = currentSettings().currencySymbol
    val paidSoFar = r.credits.sumOf { it.amount }
    val text = "Reprogramó lo que falta (${Money.whole(r.balance, sym)}): ${Fiados.cuotasText(cuotas, op.freq, sym)} · ${op.reason.trim().take(120)} · ${op.user.ifBlank { userName }}"
    db.fiadoQueries.setPlan(op.freq, op.freqDay.toLong(), Debts.encode(cuotas), paidSoFar, now, r.feesAccrued, event(f, now, Fiados.EV_NOTE, text), now, f.id)
    f.saleId?.let { sid -> db.saleQueries.selectById(sid).executeAsOneOrNull()?.let { db.saleQueries.setCredit(it.balance, Time.startOfDay(dates.last()) + 86_399_000L, sid) } }
}

internal fun Repository.waiveFiadoLocal(op: Op.WaiveFiadoFees, now: Long) {
    val f = fiadoOrFail(op.fiadoId)
    if (f.status == Fiados.CANCELLED) throw RuleException("Ese fiado está anulado")
    if (op.reason.isBlank()) throw RuleException("Escribe por qué se perdona")
    val r = fiadoRowSync(f, Time.local(now).date, full = false)
    val sym = currentSettings().currencySymbol
    if (op.amount <= 0 || op.amount > r.feesDue) throw RuleException("El recargo pendiente es de ${Money.whole(r.feesDue, sym)}")
    db.fiadoQueries.setFees(f.feesPaid, f.feesWaived + op.amount,
        event(f, now, Fiados.EV_NOTE, "Perdonó ${Money.whole(op.amount, sym)} de recargo · ${op.reason.trim().take(120)} · ${op.user.ifBlank { userName }}"), now, f.id)
    settleFiado(f.id, now)
}

internal fun Repository.cancelFiadoLocal(op: Op.CancelFiado, now: Long) {
    val f = fiadoOrFail(op.fiadoId)
    if (f.status != Fiados.ACTIVE) throw RuleException("Solo se anula un fiado activo")
    if (op.reason.isBlank()) throw RuleException("Escribe el motivo")
    val by = op.user.ifBlank { userName }
    val sym = currentSettings().currencySymbol
    val sale = f.saleId?.let { db.saleQueries.selectById(it).executeAsOneOrNull() }?.takeIf { it.status == SaleStatus.OK }
    val paid = fiadoCredits(f.saleId).sumOf { it.amount }
    // Lo que se queda el negocio por el uso (90): de entrada, con "se le devuelve" nada y sin él todo lo pagado (como antes).
    val keep = op.keep ?: if (op.refund) 0L else paid
    if (keep < 0 || keep > paid) throw RuleException("Lo que se queda el negocio va de 0 a lo que pagó (${Money.whole(paid, sym)})")
    val back = paid - keep
    if (sale != null) {
        val items = db.saleQueries.itemsBySale(sale.id).executeAsList()
        val lines = items.map { ReturnLine(it.id, it.qty, restock = op.restock && it.productId != null, serials = it.serials.split(',').filter { s -> s.isNotBlank() }) }
        if (back > 0 && op.refundMethod !in PaymentMethods.all + PaymentMethods.SALDO) throw RuleException("Elige cómo se le devuelve")
        fiadoReturn(Op.ReturnSale(sale.id, lines, "Fiado ${Fiados.code(f.number)} anulado · ${op.reason.trim()}", op.refundMethod, op.deviceId, by, authorizedBy = by), now, keep = keep)
    }
    val text = "Anuló el fiado: el equipo " + (if (op.restock) "volvió al inventario" else "no volvió (dañado o perdido)") + " · " +
        when {
            back <= 0 -> "lo pagado (${Money.whole(paid, sym)}) se queda en el negocio"
            keep > 0 -> "se queda ${Money.whole(keep, sym)} por el uso y se le devolvió ${Money.whole(back, sym)} (${op.refundMethod})"
            else -> "se le devolvió lo pagado (${op.refundMethod})"
        } + " · ${op.reason.trim().take(120)} · $by"
    db.fiadoQueries.setStatus(Fiados.CANCELLED, now, op.reason.trim().take(120), event(fiadoOrFail(f.id), now, Fiados.EV_NOTE, text), now, f.id)
}

internal fun Repository.signFiadoLocal(op: Op.SignFiado, now: Long) {
    val f = fiadoOrFail(op.fiadoId)
    listOf(op.client, op.seller).forEach { if (it.isNotBlank() && (it.length > Signature.MAX || !Signature.valid(it))) throw RuleException("Vuelve a firmar") }
    if (op.client.isBlank() && op.seller.isBlank()) throw RuleException("Firma primero")
    db.fiadoQueries.setSign(op.client.ifBlank { f.signClient }, op.seller.ifBlank { f.signSeller }, now,
        event(f, now, Fiados.EV_NOTE, "Firmó el contrato" + (if (op.client.isNotBlank()) " (cliente)" else "") + (if (op.seller.isNotBlank()) " (negocio)" else "") + " · ${op.user.ifBlank { userName }}"), now, f.id)
}

internal fun Repository.logFiadoLocal(op: Op.LogFiado, now: Long) {
    val f = fiadoOrFail(op.fiadoId)
    val kind = op.kind.takeIf { it in listOf(Fiados.EV_WHATSAPP, Fiados.EV_EMAIL, Fiados.EV_NOTE) } ?: throw RuleException("Revisa el mensaje")
    if (op.text.isBlank()) throw RuleException("Escribe la nota")
    db.fiadoQueries.setEvents(event(f, now, kind, op.text.trim().take(300)), now, f.id)
}

internal fun Repository.setFiadoPhotosLocal(op: Op.SetFiadoPhotos, now: Long) {
    val f = fiadoOrFail(op.fiadoId)
    listOfNotNull(op.front, op.back, op.face).forEach { if (it.isNotBlank() && !PHOTO.matches(it)) throw RuleException("Vuelve a tomar la foto") }
    db.fiadoQueries.setPhotos(op.front ?: f.photoFront, op.back ?: f.photoBack, op.face ?: f.photoFace, now, f.id)
}

internal fun Repository.saveFiadoProofLocal(op: Op.SaveFiadoProof, now: Long): Long {
    val f = fiadoOrFail(op.fiadoId)
    if (f.status != Fiados.ACTIVE) throw RuleException("Este fiado ya no tiene nada pendiente")
    if (!PHOTO.matches(op.photo)) throw RuleException("Sube la foto del comprobante")
    val r = fiadoRowSync(f, Time.local(now).date)
    if (op.amount <= 0 || op.amount > r.owed) throw RuleException("Revisa el monto (debes ${Money.whole(r.owed, currentSettings().currencySymbol)})")
    if (r.pendingProofs.size >= 3) throw RuleException("Ya tienes comprobantes esperando: el negocio los está revisando")
    db.fiadoQueries.proofInsert(f.id, op.amount, op.photo, op.note.trim().take(200), now, now)
    val id = lastRowId()
    tagBranch("fiadoProof", id)
    db.fiadoQueries.setEvents(event(f, now, Fiados.EV_NOTE, "El cliente subió un comprobante de transferencia de ${Money.whole(op.amount, currentSettings().currencySymbol)}"), now, f.id)
    return id
}

internal fun Repository.decideFiadoProofLocal(op: Op.DecideFiadoProof, now: Long) {
    val p = db.fiadoQueries.proofById(op.proofId).executeAsOneOrNull() ?: throw RuleException("Ese comprobante no existe")
    if (p.status != Fiados.PROOF_PENDING) throw RuleException("Ese comprobante ya se revisó")
    val by = op.user.ifBlank { userName }
    if (!op.approve) {
        if (op.reason.isBlank()) throw RuleException("Escribe por qué no se aprueba")
        db.fiadoQueries.proofDecide(Fiados.PROOF_NO, null, by, op.reason.trim().take(160), now, p.id)
        val f = fiadoOrFail(p.fiadoId)
        db.fiadoQueries.setEvents(event(f, now, Fiados.EV_NOTE, "No aprobó el comprobante · ${op.reason.trim().take(120)} · $by"), now, f.id)
        return
    }
    val f = fiadoOrFail(p.fiadoId)
    val r = fiadoRowSync(f, Time.local(now).date)
    val amount = minOf(p.amount, r.owed)
    if (amount <= 0) throw RuleException("Ya no debe nada: no se aprueba (devuélvele la transferencia)")
    val payId = collectFiadoLocal(Op.CollectFiado(f.id, amount, minOf(amount, r.feesDue), PaymentMethods.TRANSFER, op.accountId, note = "Comprobante del cliente", deviceId = op.deviceId, user = by), now)
    db.fiadoQueries.proofDecide(Fiados.PROOF_OK, payId, by, "", now, p.id)
}

/**
 * "Pagar mi cuota" en la página del cliente: el enlace se pagó con tarjeta. Se reparte como en el negocio (primero el recargo,
 * después la cuota más vieja) con el mismo cobro de la app: el recargo queda como la venta "Recargo por atraso" y lo demás como
 * un abono a la venta del equipo. Lo que pagó de más (si mientras tanto alguien cobró) queda para devolverle.
 */
internal fun Repository.fiadoLinkPaid(l: com.vitrinapos.db.PayLink, p: com.vitrinapos.db.Payment, card: String, now: Long) {
    val f = l.fiadoId?.let { db.fiadoQueries.byId(it).executeAsOneOrNull() }
    val sym = currentSettings().currencySymbol
    val r = f?.let { fiadoRowSync(it, Time.local(now).date) }
    if (f == null || r == null || f.status != Fiados.ACTIVE || r.owed <= 0) {
        db.paymentQueries.setStatus(Payments.TO_REFUND, "Ya no debía nada cuando pagó: devuélvelo", now, p.id); return
    }
    // "Pagar todo hoy" (90): el enlace trae el descuento por saldar antes que se le mostró; si con lo pagado se salda, se anota
    // como el saldar de la tienda (el recargo aparte, la rebaja del interés con su nota de crédito y el abono). Si mientras
    // tanto cambió lo que debe y ya no alcanza, se reparte como una cuota (primero el recargo).
    val promised = Fiados.payoffDiscountOf(l.detail)
    val payoff = promised > 0 && promised <= r.balance && p.amount >= r.owed - promised
    val fee = minOf(p.amount, r.feesDue)
    val cuota = if (payoff) r.balance - promised else minOf(p.amount - fee, r.balance)
    val used = fee + cuota
    val payId = collectFiadoLocal(Op.CollectFiado(f.id, used, fee, PaymentMethods.CARD,
        note = (if (payoff) "Pagó todo en línea (Pagar todo hoy)" else "Pagó en línea (Pagar mi cuota)") + (if (card.isNotBlank()) " · $card" else ""),
        deviceId = Payments.CLOUD_DEVICE, user = "Enlace de pago", discount = if (payoff) promised else 0), now, online = true, promised = payoff)
    // De dónde vino y lo que pagó de más (sale en Reportes → "Pagos de más por devolver").
    db.fiadoQueries.payLinkInfo(p.id, (p.amount - used).coerceAtLeast(0), now, payId)
    val pay = db.fiadoQueries.payById(payId).executeAsOne()
    val what = listOfNotNull(pay.creditNumber?.let { "Abono #$it" }, pay.feeSaleId?.let { db.saleQueries.selectById(it).executeAsOneOrNull() }?.let { "recargo (venta #${it.number})" })
        .joinToString(" y ")
    db.paymentQueries.setCredit(pay.creditNumber, if (used < p.amount) "$what · pagó ${Money.format(p.amount - used, sym)} de más: devuélvele la diferencia" else "$what anotado", now, p.id)
}

/** La actividad: qué se hizo con un fiado. */
internal fun Repository.describeFiado(op: Op.FiadoOp): Pair<String, String>? {
    val sym = currentSettings().currencySymbol
    fun f(id: Long) = db.fiadoQueries.byId(id).executeAsOneOrNull()
    fun who(id: Long) = f(id)?.let { "${Fiados.code(it.number)} · ${it.clientName}" }.orEmpty()
    return when (op) {
        is Op.SaveFiado -> "Fió un equipo" to "${op.client.name.trim()} · ${Money.format(op.price, sym)} · inicial ${Money.format(op.down, sym)}" +
            if (op.authorizedBy.isNotBlank()) " · fuera de las reglas (lo permitió ${op.authorizedBy})" else ""
        is Op.CollectFiado -> "Cobró una cuota de un fiado" to "${who(op.fiadoId)} · ${Money.format(op.amount, sym)} · ${op.method}" +
            if (op.discount > 0) " · ${Fiados.DISCOUNT_REASON.lowercase()} ${Money.format(op.discount, sym)}" else ""
        is Op.RescheduleFiado -> "Reprogramó un fiado" to "${who(op.fiadoId)} · ${op.reason.trim()}"
        is Op.WaiveFiadoFees -> "Perdonó recargo de un fiado" to "${who(op.fiadoId)} · ${Money.format(op.amount, sym)} · ${op.reason.trim()}"
        is Op.CancelFiado -> "Anuló un fiado" to "${who(op.fiadoId)} · ${op.reason.trim()}"
        is Op.SignFiado -> "Firmó el contrato de un fiado" to who(op.fiadoId)
        is Op.LogFiado -> null
        is Op.SetFiadoPhotos -> "Cambió las fotos de un fiado" to who(op.fiadoId)
        is Op.SaveFiadoProof -> "Un cliente subió un comprobante" to "${who(op.fiadoId)} · ${Money.format(op.amount, sym)}"
        is Op.DecideFiadoProof -> (if (op.approve) "Aprobó un comprobante de un fiado" else "No aprobó un comprobante de un fiado") to
            (db.fiadoQueries.proofById(op.proofId).executeAsOneOrNull()?.let { who(it.fiadoId) }.orEmpty())
        is Op.RecoverFiado -> "Recuperó el equipo de un fiado" to "${who(op.fiadoId)} · ${Fiados.conditionName(op.condition)} · ${Money.format(op.value, sym)}" +
            if (op.forgive) " · perdonó lo que faltaba (${op.authorizedBy})" else ""
        is Op.SetFiadoCollector -> "Cambió el cobrador de un fiado" to "${who(op.fiadoId)} · ${op.collectorName.ifBlank { "ninguno" }}"
        is Op.RefundFiadoOverpay -> "Devolvió un pago de más de un fiado" to (db.fiadoQueries.payById(op.payId).executeAsOneOrNull()?.let { "${who(it.fiadoId)} · ${Money.format(it.overpay, sym)} · ${op.method}" }.orEmpty())
        is Op.SaveClientMsg, is Op.SetClientMsg -> null
    }
}

// ================= Para las pantallas =================

suspend fun Repository.fiadoRows(): List<Fiados.Row> = withContext(platform.io) {
    val today = Time.local(Time.now()).date
    db.fiadoQueries.listAll().executeAsList().map { fiadoRowSync(it, today, full = false) }
}

suspend fun Repository.fiadoRow(id: Long): Fiados.Row? = withContext(platform.io) { db.fiadoQueries.byId(id).executeAsOneOrNull()?.let { fiadoRowSync(it) } }

suspend fun Repository.fiadoBySale(saleId: Long): com.vitrinapos.db.Fiado? = withContext(platform.io) { db.fiadoQueries.bySale(saleId).executeAsList().firstOrNull() }

/** Los fiados de las ventas (para Por cobrar): venta → fiado. */
fun Repository.fiadosBySale(): Map<Long, com.vitrinapos.db.Fiado> = db.fiadoQueries.listAll().executeAsList().filter { it.saleId != null }.associateBy { it.saleId!! }

suspend fun Repository.fiadoProofsPending(): List<com.vitrinapos.db.FiadoProof> = withContext(platform.io) { db.fiadoQueries.proofsPending().executeAsList() }

/** El tablero: te deben, cobrado en el mes, lo que vence esta semana, los atrasados y la cartera. */
data class FiadoSummary(
    val active: Int, val paid: Int, val owed: Long, val collectedMonth: Long,
    val weekCount: Int, val weekAmount: Long, val lateCount: Int, val lateAmount: Long, val okAmount: Long, val todayCount: Int,
)

fun Repository.fiadoSummary(rows: List<Fiados.Row>, today: LocalDate = Time.local(Time.now()).date, monthStart: Long = Time.startOfMonth()): FiadoSummary {
    val act = rows.filter { it.active }
    val weekEnd = today.plus(DatePeriod(days = 7))
    val week = act.filter { it.lateDays == 0 && it.next?.c?.due?.let { d -> d <= weekEnd } == true }
    val late = act.filter { it.lateDays > 0 }
    val owed = act.sumOf { it.owed }
    return FiadoSummary(
        act.size, rows.count { it.f.status == Fiados.PAID }, owed, fiadoCollectedSync(monthStart, Long.MAX_VALUE, rows),
        week.size, week.sumOf { it.next?.left ?: 0 }, late.size, late.sumOf { it.owed }, owed - late.sumOf { it.owed } - week.sumOf { it.next?.left ?: 0 },
        act.count { it.chip == Fiados.Chip.TODAY || it.lateDays > 0 },
    )
}

/** Lo cobrado de los fiados entre dos fechas: los abonos a sus ventas (sin el inicial) y los recargos cobrados. */
fun Repository.fiadoCollectedSync(from: Long, to: Long, rows: List<Fiados.Row>? = null): Long {
    val list = rows?.map { it.f } ?: db.fiadoQueries.listAll().executeAsList()
    var sum = 0L
    for (f in list) {
        val sid = f.saleId ?: continue
        val sale = db.saleQueries.selectById(sid).executeAsOneOrNull() ?: continue
        sum += db.creditQueries.bySale(sid).executeAsList().filter { it.status == CreditStatus.OK && it.createdAt in from until to && it.createdAt != sale.createdAt }.sumOf { it.amount }
    }
    return sum + db.fiadoQueries.paysBetween(from, to).executeAsList().sumOf { it.fee }
}

/** Reportes · Fiados: cartera, cobrado, atraso por tramos, ganancia por interés y recargos, saldados. */
data class FiadoReport(
    val owed: Long, val active: Int, val collected: Long, val lateAmount: Long, val lateClients: Int,
    val interestEarned: Long, val feesEarned: Long, val buckets: List<Pair<Int, Long>>, val settledCount: Int, val settledAmount: Long, val newCount: Int, val newAmount: Long,
)

suspend fun Repository.fiadoReport(from: Long, to: Long): FiadoReport = withContext(platform.io) {
    val today = Time.local(Time.now()).date
    val rows = db.fiadoQueries.listAll().executeAsList().map { fiadoRowSync(it, today, full = false) }
    val act = rows.filter { it.active }
    val late = act.filter { it.lateDays > 0 }
    val buckets = (0..2).map { b -> late.filter { Fiados.bucket(it.lateDays) == b }.let { it.size to it.sumOf { r -> r.owed } } }
    // El interés ganado: la parte de interés de cada abono a las cuotas (en proporción al interés del plan).
    var interest = 0L
    for (r in rows) {
        val sid = r.f.saleId ?: continue
        val sale = db.saleQueries.selectById(sid).executeAsOneOrNull() ?: continue
        val financedPlusInterest = (sale.total - r.f.down).coerceAtLeast(1)
        val paid = db.creditQueries.bySale(sid).executeAsList().filter { it.status == CreditStatus.OK && it.createdAt in from until to && it.createdAt != sale.createdAt }.sumOf { it.amount }
        interest += Math.round(paid.toDouble() * r.f.interest / financedPlusInterest)
        // El descuento por saldar antes es interés que no se cobró: el reparto de arriba ya le quitó su parte de interés a lo
        // que no se abonó (D × interés ÷ total), así que falta quitar el resto (D × lo que no es interés ÷ total).
        val off = db.inventoryQueries.returnsBySale(sid).executeAsList().filter { it.createdAt in from until to && it.reason.startsWith(Fiados.DISCOUNT_REASON) }.sumOf { it.total }
        if (off > 0) interest -= Math.round(off.toDouble() * (financedPlusInterest - r.f.interest).coerceAtLeast(0) / financedPlusInterest)
    }
    val fees = db.fiadoQueries.paysBetween(from, to).executeAsList().sumOf { it.fee }
    val settled = rows.filter { it.f.status == Fiados.PAID && (it.f.closedAt ?: 0) in from until to }
    val created = rows.filter { it.f.createdAt in from until to }
    FiadoReport(act.sumOf { it.owed }, act.size, fiadoCollectedSync(from, to, rows), late.sumOf { it.owed }, late.size, interest, fees, buckets,
        settled.size, settled.sumOf { it.f.price }, created.size, created.sumOf { it.f.price })
}

/** Para los recordatorios de la nube: cada fiado activo con el recordatorio que le toca hoy (si le toca y no salió ya por correo). */
fun Repository.fiadoRemindersToday(today: LocalDate = Time.local(Time.now()).date): List<Pair<Fiados.Row, Fiados.Remind>> =
    fiadoRemindersDue(today).filter { (r, k) -> !Fiados.remindedOn(r.f.events, today, Fiados.remindTag(k)) }

/** Cada fiado activo con el recordatorio que le toca hoy, haya salido o no (cada canal revisa lo suyo con Fiados.remindedOn). */
fun Repository.fiadoRemindersDue(today: LocalDate = Time.local(Time.now()).date): List<Pair<Fiados.Row, Fiados.Remind>> {
    val cfg = fiadoConfNow().cfg
    return db.fiadoQueries.active().executeAsList().mapNotNull { f ->
        val r = fiadoRowSync(f, today, full = false)
        Fiados.remindToday(r, cfg)?.let { r to it }
    }
}

// ================= Operaciones (las piden las pantallas) =================

suspend fun Repository.createFiado(op: Op.SaveFiado): Long = try {
    runOp(op.copy(user = op.user.ifBlank { userName }, deviceId = op.deviceId.ifBlank { deviceId },
        userId = op.userId ?: currentUser.value?.id)).let { (it as JsonPrimitive).content.toLong() }
} catch (e: OfflineException) {
    // Sin internet: el fiado necesita la nube (su número, el enlace del cliente y revisar al cliente). Cobrar cuotas sí espera en la cola.
    if (e.maybeApplied || e.revoked) throw e
    throw OfflineException(Fiados.NEW_OFFLINE_TEXT)
}

suspend fun Repository.collectFiado(fiadoId: Long, amount: Long, fee: Long, method: String, accountId: Long? = null, ref: String = "", note: String = "", discount: Long = 0): Long =
    runOp(Op.CollectFiado(fiadoId, amount, fee, method, accountId, ref, note, deviceId, currentUser.value?.id, userName, discount = discount)).let { (it as JsonPrimitive).content.toLong() }

suspend fun Repository.rescheduleFiado(fiadoId: Long, count: Int, freq: String, freqDay: Int, first: LocalDate, reason: String) {
    runOp(Op.RescheduleFiado(fiadoId, count, freq, freqDay, first.toString(), reason, userName))
}

suspend fun Repository.waiveFiadoFees(fiadoId: Long, amount: Long, reason: String) { runOp(Op.WaiveFiadoFees(fiadoId, amount, reason, userName)) }

suspend fun Repository.cancelFiado(fiadoId: Long, reason: String, refund: Boolean, refundMethod: String, restock: Boolean, keep: Long? = null) {
    runOp(Op.CancelFiado(fiadoId, reason, refund, refundMethod, restock, deviceId, userName, keep))
}

suspend fun Repository.signFiado(fiadoId: Long, client: String, seller: String) { runOp(Op.SignFiado(fiadoId, client, seller, userName)) }

suspend fun Repository.logFiado(fiadoId: Long, kind: String, text: String) { runOp(Op.LogFiado(fiadoId, kind, text, userName)) }

suspend fun Repository.setFiadoPhotos(fiadoId: Long, front: String? = null, back: String? = null, face: String? = null) { runOp(Op.SetFiadoPhotos(fiadoId, front, back, face, userName)) }

suspend fun Repository.decideFiadoProof(proofId: Long, approve: Boolean, accountId: Long?, reason: String) {
    runOp(Op.DecideFiadoProof(proofId, approve, accountId, reason, deviceId, userName))
}

/** Los días de atraso de la cuota más vieja (para ordenar "Para cobrar hoy"). */
fun Fiados.Row.dueSoon(today: LocalDate): Boolean = active && (lateDays > 0 || next?.c?.due?.let { today.daysUntil(it) <= 0 } == true)

/** Un equipo del inventario para fiar: el producto y, si lleva IMEI, los que están disponibles en esta sucursal. */
data class FiadoDevice(val product: com.vitrinapos.db.Product, val serials: List<String>)

/** Los equipos que se pueden fiar: con IMEI disponible o con existencia (no servicios). */
suspend fun Repository.fiadoDevices(): List<FiadoDevice> = withContext(platform.io) {
    val units = db.inventoryQueries.availableUnits().executeAsList().filter { it.branchId == branchId }.groupBy { it.productId }
    db.productQueries.selectActive().executeAsList().filter { it.isService == 0L }.mapNotNull { p ->
        if (p.serialized == 1L) units[p.id]?.takeIf { it.isNotEmpty() }?.let { FiadoDevice(p, it.map { u -> u.serial }) }
        else if (p.trackStock == 1L && stockAt(p.id, branchId) >= 1.0) FiadoDevice(p, emptyList()) else null
    }
}

/** El equipo de un IMEI disponible (escaneado o escrito). */
suspend fun Repository.fiadoDeviceBySerial(serial: String): FiadoDevice? = withContext(platform.io) {
    val u = db.inventoryQueries.availableUnit(serial.trim()).executeAsOneOrNull() ?: return@withContext null
    db.productQueries.selectById(u.productId).executeAsOneOrNull()?.let { FiadoDevice(it, listOf(u.serial)) }
}

// ================= Mejoras (90) =================

/** Los fiados de un cliente (por su ficha o, si es nuevo, por su teléfono) para revisar su historial. */
internal fun Repository.fiadoHistoryRowsSync(clientId: Long?, phone: String, today: LocalDate = Time.local(Time.now()).date): List<Fiados.Row> {
    val digits = phone.filter(Char::isDigit).takeLast(10)
    return db.fiadoQueries.listAll().executeAsList()
        .filter { (clientId != null && it.clientId == clientId) || (digits.length >= 7 && it.clientPhone.filter(Char::isDigit).takeLast(10) == digits) }
        .map { fiadoRowSync(it, today, full = false) }
}

/** El historial con el negocio y la etiqueta (Buen pagador, Cuidado, No fiar, Cliente nuevo). [exclude]: este mismo fiado. */
suspend fun Repository.fiadoHistory(clientId: Long?, phone: String, exclude: Long? = null): Fiados.History = withContext(platform.io) {
    Fiados.history(fiadoHistoryRowsSync(clientId, phone).filter { it.f.id != exclude }, fiadoConfNow().cfg)
}

/**
 * Recuperar el equipo: vuelve al inventario como usado (con su IMEI y de costo el valor que se le puso), lo que debe baja ese
 * valor (como una devolución de la venta, con su nota de crédito si tiene e-CF) y el fiado queda "Recuperado". Lo que quede se
 * sigue cobrando en Por cobrar o, con permiso del dueño, se perdona (otra rebaja de la venta y el recargo perdonado).
 */
internal fun Repository.recoverFiadoLocal(op: Op.RecoverFiado, now: Long) {
    val f = fiadoOrFail(op.fiadoId)
    if (f.status != Fiados.ACTIVE) throw RuleException("Solo se recupera un fiado activo")
    if (op.condition !in Fiados.conditions) throw RuleException("Elige cómo está el equipo")
    val sym = currentSettings().currencySymbol
    val r = fiadoRowSync(f, Time.local(now).date, full = false)
    if (op.value < 0 || op.value > r.balance) throw RuleException("El valor del equipo va de 0 a lo que falta (${Money.whole(r.balance, sym)})")
    if (op.forgive && op.authorizedBy.isBlank()) throw RuleException("Perdonar lo que falta necesita el permiso del dueño")
    val saleId = f.saleId ?: throw RuleException("Este fiado no tiene su venta")
    val by = op.user.ifBlank { userName }
    val code = Fiados.code(f.number)
    val cond = Fiados.conditionName(op.condition)
    if (op.value > 0) fiadoWriteDown(saleId, op.value, "${Fiados.RECOVER_REASON} · fiado $code ($cond)", op.deviceId, by, now, deviceFirst = true)
    recoveredToStock(f, op.value, cond, now, by)
    var waived = f.feesWaived
    var forgiven = 0L
    if (op.forgive) {
        val left = db.saleQueries.selectById(saleId).executeAsOneOrNull()?.balance ?: 0L
        if (left > 0) forgiven += fiadoWriteDown(saleId, left, "${Fiados.FORGIVE_REASON} · fiado $code", op.deviceId, by, now)
        forgiven += r.feesDue
        waived += r.feesDue
    }
    val text = "Recuperó el equipo ($cond): volvió al inventario como usado a ${Money.whole(op.value, sym)} · " +
        (if (op.forgive) "se perdonó lo que faltaba (${Money.whole(forgiven, sym)}), lo permitió ${op.authorizedBy.trim().take(40)}"
        else "lo que falta (${Money.whole(r.owed - op.value, sym)}) se sigue cobrando") + (if (op.reason.isNotBlank()) " · ${op.reason.trim().take(120)}" else "") + " · $by"
    db.fiadoQueries.setRecovered(now, op.reason.trim().take(120).ifBlank { "Equipo recuperado" }, op.value, op.condition, r.feesAccrued, event(f, now, Fiados.EV_NOTE, text), now, f.id)
    if (waived != f.feesWaived) db.fiadoQueries.setFees(f.feesPaid, waived, fiadoOrFail(f.id).events, now, f.id)
}

/** El equipo recuperado entra al inventario como "<equipo> · Usado" (un producto aparte, con su IMEI y su costo). */
private fun Repository.recoveredToStock(f: com.vitrinapos.db.Fiado, value: Long, cond: String, now: Long, by: String) {
    val p = f.productId?.let { db.productQueries.selectById(it).executeAsOneOrNull() }
    val name = "${f.device.trim().ifBlank { p?.name ?: "Equipo" }} · Usado".take(80)
    val existing = db.productQueries.selectActive().executeAsList().firstOrNull { it.name == name && it.isService == 0L }
    val id = existing?.id ?: run {
        db.productQueries.insert(name, newCode(), p?.categoryId, null, value, value, 0.0, 0.0, p?.unit ?: "und", p?.taxable ?: 1L, 1L, p?.imagePath,
            "Equipo recuperado de un fiado (usado). Revisa el precio de venta.", now, now)
        val nid = db.productQueries.lastId().executeAsOne()
        if (f.imei.isNotBlank()) db.productQueries.setExtras(1, "", "", nid)
        nid
    }
    db.productQueries.setCost(value, now, id)
    val note = "Recuperado del fiado ${Fiados.code(f.number)} ($cond)"
    addStockAt(id, 1.0, now)
    logMove(id, MoveType.RETURN, 1.0, note, now, by, value)
    if (f.imei.isNotBlank()) {
        db.inventoryQueries.insertUnit(id, f.imei, UnitStatus.AVAILABLE, value, null, note, now, now)
        tagBranch("productUnit", lastRowId())
    }
}

internal fun Repository.setCollectorLocal(op: Op.SetFiadoCollector, now: Long) {
    val f = fiadoOrFail(op.fiadoId)
    val name = if (op.collectorId == null) "" else op.collectorName.trim().ifBlank { db.appUserQueries.selectAll().executeAsList().firstOrNull { it.id == op.collectorId }?.name.orEmpty() }.take(60)
    db.fiadoQueries.setCollector(op.collectorId, name,
        event(f, now, Fiados.EV_NOTE, if (op.collectorId == null) "Quitó el cobrador" else "Cobrador: $name · ${op.user.ifBlank { userName }}"), now, f.id)
}

/** Devuelve lo que pagó de más en línea: sale de la caja (efectivo) o del banco (transferencia o a la tarjeta). */
internal fun Repository.refundOverpayLocal(op: Op.RefundFiadoOverpay, now: Long) {
    val p = db.fiadoQueries.payById(op.payId).executeAsOneOrNull() ?: throw RuleException("Ese cobro no existe")
    if (p.overpay <= 0 || p.overpayBackAt != null) throw RuleException("Ese pago de más ya se devolvió")
    val f = fiadoOrFail(p.fiadoId)
    val sym = currentSettings().currencySymbol
    val by = op.user.ifBlank { userName }
    val what = "Pago de más del fiado ${Fiados.code(f.number)} · ${f.clientName}"
    when (op.method) {
        PaymentMethods.CASH -> {
            val session = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull() ?: throw RuleException("Para devolver en efectivo abre la caja de este equipo")
            if (p.overpay > expectedCashSync(session)) throw RuleException("No hay suficiente efectivo en la caja para devolver")
            db.cashSessionQueries.insertMove(session.id, CashMoveType.REFUND, p.overpay, what.take(200), by, now)
        }
        PaymentMethods.TRANSFER -> {
            val acc = op.accountId ?: throw RuleException("Elige de qué cuenta sale la transferencia")
            addBankMove(acc, -p.overpay, Banks.REFUND, Banks.OK, null, null, null, "", what.take(160), "", by, now)
        }
        PaymentMethods.CARD -> addBankMove(cardsAccount(now).id, -p.overpay, Banks.REFUND, Banks.OK, null, null, null, "", ("Devolución a la tarjeta · $what").take(160), "", by, now)
        else -> throw RuleException("Elige cómo se le devuelve")
    }
    db.fiadoQueries.payOverpayBack(now, "${op.method} · $by".take(80), now, p.id)
    db.fiadoQueries.setEvents(event(f, now, Fiados.EV_NOTE, "Se le devolvió lo que pagó de más en línea (${Money.whole(p.overpay, sym)}, ${op.method}) · $by"), now, f.id)
}

internal fun Repository.saveClientMsgLocal(op: Op.SaveClientMsg, now: Long): Long {
    if (op.text.isBlank()) throw RuleException("Mensaje vacío")
    db.fiadoQueries.msgInsert(op.clientId, op.fiadoId, op.phone.filter { it.isDigit() || it == '+' }.take(20), op.text.trim().take(1_000), now, now)
    val id = lastRowId()
    tagBranch("clientMsg", id)
    return id
}

internal fun Repository.setClientMsgLocal(op: Op.SetClientMsg, now: Long) {
    if (op.status !in listOf(Fiados.MSG_NEW, Fiados.MSG_SEEN, Fiados.MSG_ANSWERED)) throw RuleException("Estado no válido")
    db.fiadoQueries.msgById(op.id).executeAsOneOrNull() ?: throw RuleException("Ese mensaje no existe")
    db.fiadoQueries.msgSetStatus(op.status, now, op.id)
}

// ---------- Para las pantallas, la nube y los reportes ----------

/** "Fiados para cobrar hoy" (Inicio y el resumen): lo que vence hoy con lo atrasado, cuántos clientes y cuántos atrasados. */
data class FiadoToday(val amount: Long, val clients: Int, val late: Int, val todayCount: Int, val todayAmount: Long, val lateAmount: Long)

fun Repository.fiadoTodaySync(today: LocalDate = Time.local(Time.now()).date): FiadoToday {
    val rows = db.fiadoQueries.active().executeAsList().map { fiadoRowSync(it, today, full = false) }.filter { it.dueNow > 0 || it.feesDue > 0 }
    val late = rows.filter { it.lateDays > 0 }
    val todays = rows.filter { it.lateDays == 0 }
    return FiadoToday(rows.sumOf { Fiados.routeAmount(it) }, rows.map { it.f.clientId ?: -it.f.id }.distinct().size, late.size,
        todays.size, todays.sumOf { Fiados.routeAmount(it) }, late.sumOf { Fiados.routeAmount(it) })
}

suspend fun Repository.fiadoToday(): FiadoToday = withContext(platform.io) { fiadoTodaySync() }

/** El resumen del día para el dueño: vencen hoy, atrasados, lo cobrado ayer, pagos en línea por revisar y comprobantes. */
fun Repository.fiadoDailySync(today: LocalDate = Time.local(Time.now()).date): Fiados.Daily {
    val t = fiadoTodaySync(today)
    val from = Time.startOfDay(today.plus(DatePeriod(days = -1)))
    val to = Time.startOfDay(today)
    val pays = db.fiadoQueries.paysBetween(from, to).executeAsList()
    val links = db.paymentQueries.toRefund().executeAsList().count { it.linkId?.let { l -> db.payLinkQueries.byId(l).executeAsOneOrNull()?.target } == Payments.TO_FIADO }
    return Fiados.Daily(t.todayCount, t.todayAmount, t.late, t.lateAmount, pays.size, pays.sumOf { it.amount },
        db.fiadoQueries.overpaysPending().executeAsList().size + links, db.fiadoQueries.proofsPending().executeAsList().size)
}

/** Comisiones de vendedores: los fiados saldados en el período, por vendedor (cuántos y cuánto). */
data class SellerCommission(val name: String, val count: Int, val base: Long, val amount: Long)

suspend fun Repository.fiadoCommissions(from: Long, to: Long): List<SellerCommission> = withContext(platform.io) {
    db.fiadoQueries.listAll().executeAsList().filter { it.status == Fiados.PAID && it.commission > 0 && (it.closedAt ?: 0) in from until to }
        .groupBy { it.sellerName.ifBlank { it.userName } }
        .map { (n, l) -> SellerCommission(n.ifBlank { "Sin vendedor" }, l.size, l.sumOf { it.price }, l.sumOf { it.commission }) }
        .sortedByDescending { it.amount }
}

/** Un pago en línea que pagó de más y falta devolver (de un cobro del fiado o de un enlace que llegó cuando ya no debía). */
data class FiadoOverpay(val payId: Long?, val paymentId: Long?, val fiadoId: Long?, val clientName: String, val code: String, val amount: Long, val at: Long)

suspend fun Repository.fiadoOverpays(): List<FiadoOverpay> = withContext(platform.io) {
    val fromPays = db.fiadoQueries.overpaysPending().executeAsList().map { p ->
        val f = db.fiadoQueries.byId(p.fiadoId).executeAsOneOrNull()
        FiadoOverpay(p.id, p.paymentId, p.fiadoId, f?.clientName.orEmpty(), f?.let { Fiados.code(it.number) }.orEmpty(), p.overpay, p.createdAt)
    }
    val fromLinks = db.paymentQueries.toRefund().executeAsList().mapNotNull { p ->
        val l = p.linkId?.let { db.payLinkQueries.byId(it).executeAsOneOrNull() }?.takeIf { it.target == Payments.TO_FIADO } ?: return@mapNotNull null
        val f = l.fiadoId?.let { db.fiadoQueries.byId(it).executeAsOneOrNull() }
        FiadoOverpay(null, p.id, f?.id, p.clientName.ifBlank { f?.clientName.orEmpty() }, f?.let { Fiados.code(it.number) }.orEmpty(), p.amount, p.createdAt)
    }
    (fromPays + fromLinks).sortedBy { it.at }
}

/** Los mensajes de los clientes por WhatsApp (los más nuevos primero) con el nombre del cliente. */
data class ClientMsgRow(val m: com.vitrinapos.db.ClientMsg, val clientName: String, val phone: String, val fiadoCode: String)

suspend fun Repository.clientMessages(fiadoId: Long? = null): List<ClientMsgRow> = withContext(platform.io) {
    val list = if (fiadoId != null) db.fiadoQueries.msgsOfFiado(fiadoId).executeAsList() else db.fiadoQueries.msgsAll().executeAsList()
    list.map { m ->
        val c = m.clientId?.let { db.clientQueries.selectById(it).executeAsOneOrNull() }
        val f = m.fiadoId?.let { db.fiadoQueries.byId(it).executeAsOneOrNull() }
        ClientMsgRow(m, c?.name ?: f?.clientName ?: m.phone, c?.phone?.ifBlank { null } ?: f?.clientPhone ?: m.phone, f?.let { Fiados.code(it.number) }.orEmpty())
    }
}

/** Una línea del estado de cuenta: la fecha, qué fue y el monto (las rebajas en negativo). */
data class FiadoStatementLine(val at: Long, val detail: String, val amount: Long)

/** El estado de cuenta del fiado: el inicial, cada cuota y recargo cobrados y las rebajas (descuento, equipo recuperado, perdón). */
fun Repository.fiadoStatementSync(f: com.vitrinapos.db.Fiado): List<FiadoStatementLine> {
    val out = mutableListOf<FiadoStatementLine>()
    val sale = f.saleId?.let { db.saleQueries.selectById(it).executeAsOneOrNull() }
    if (f.down > 0) out += FiadoStatementLine(sale?.createdAt ?: f.createdAt, "Inicial", f.down)
    val pays = db.fiadoQueries.paysOf(f.id).executeAsList().filter { it.status == Banks.OK }
    // Qué cuotas cubre cada cobro (de la más vieja a la más nueva), para decir "Cuota 3" o "Cuotas 4 a 6".
    val cuotas = Debts.decode(f.cuotas)
    var paidBefore = f.planFrom - f.down
    for (p in pays) {
        if (p.fee > 0) out += FiadoStatementLine(p.createdAt, "Recargo por atraso", p.fee)
        if (p.cuota > 0) {
            val start = paidBefore; val end = paidBefore + p.cuota
            var acc = 0L; var a = -1; var b = -1
            cuotas.forEachIndexed { i, c -> val lo = acc; acc += c.amount; if (end > lo && start < acc) { if (a < 0) a = i; b = i } }
            paidBefore = end
            val label = when {
                a < 0 -> "Abono"
                a == b -> "Cuota ${cuotas[a].n}"
                else -> "Cuotas ${cuotas[a].n} a ${cuotas[b].n}"
            }
            out += FiadoStatementLine(p.createdAt, label + if (p.note.contains("línea")) " (en línea)" else "", p.cuota)
        }
    }
    f.saleId?.let { sid ->
        db.inventoryQueries.returnsBySale(sid).executeAsList().filter { it.owedOff > 0 || it.method == PaymentMethods.CREDIT }.forEach { rt ->
            val what = when {
                rt.reason.startsWith(Fiados.DISCOUNT_REASON) -> Fiados.DISCOUNT_REASON
                rt.reason.startsWith(Fiados.RECOVER_REASON) -> "Equipo recuperado (vuelve al inventario)"
                rt.reason.startsWith(Fiados.FORGIVE_REASON) -> "Perdonado"
                else -> "Devolución"
            }
            out += FiadoStatementLine(rt.createdAt, what, -rt.owedOff)
        }
    }
    return out.sortedBy { it.at }
}

suspend fun Repository.fiadoStatement(f: com.vitrinapos.db.Fiado): List<FiadoStatementLine> = withContext(platform.io) { fiadoStatementSync(f) }

/** Excel de Reportes · Fiados: los fiados, sus cuotas y los cobros. */
suspend fun Repository.fiadoSheets(): List<Pair<String, List<List<String>>>> = withContext(platform.io) {
    val today = Time.local(Time.now()).date
    fun m(v: Long) = Money.plain(v)
    val rows = db.fiadoQueries.listAll().executeAsList().map { fiadoRowSync(it, today) }
    val fiados = listOf(listOf("Fiado", "Fecha", "Cliente", "Teléfono", "Equipo", "IMEI", "Precio", "Inicial", "Interés", "Total cuotas", "Debe", "Recargo", "Estado",
        "Días de atraso", "Vendedor", "Comisión", "Cobrador")) + rows.map { r ->
        listOf(r.code, Time.date(r.f.createdAt), r.f.clientName, r.f.clientPhone, r.f.device, r.f.imei, m(r.f.price), m(r.f.down), m(r.f.interest), m(r.f.total),
            m(r.owed), m(r.feesDue), r.chip.label, r.lateDays.toString(), r.f.sellerName, m(r.f.commission), r.f.collectorName)
    }
    val cuotas = listOf(listOf("Fiado", "Cliente", "Cuota", "Vence", "Monto", "Falta", "Estado")) + rows.flatMap { r ->
        r.states.map { st -> listOf(r.code, r.f.clientName, st.c.n.toString(), st.c.due.toString(), m(st.c.amount), m(st.left),
            when (st.status) { Debts.Status.PAID -> "Pagada"; Debts.Status.LATE -> "Atrasada"; else -> "Pendiente" }) }
    }
    val pays = listOf(listOf("Fiado", "Cliente", "Fecha", "Monto", "Recargo", "Cuotas", "Forma", "Recibo", "Lo cobró", "Nota", "Estado")) + rows.flatMap { r ->
        r.pays.map { p -> listOf(r.code, r.f.clientName, Time.dateTime(p.createdAt), m(p.amount), m(p.fee), m(p.cuota), p.method, p.creditNumber?.toString().orEmpty(),
            p.userName, p.note, if (p.status == Banks.OK) "OK" else "Anulado") }
    }
    listOf("Fiados" to fiados, "Cuotas" to cuotas, "Cobros" to pays)
}

/** La ruta de cobro de hoy (de un cobrador o de todos) con la dirección de cada cliente. */
data class RouteStop(val r: Fiados.Row, val address: String)

suspend fun Repository.fiadoRoute(collectorId: Long?): List<RouteStop> = withContext(platform.io) {
    val today = Time.local(Time.now()).date
    val rows = db.fiadoQueries.active().executeAsList().filter { collectorId == null || it.collectorId == collectorId }.map { fiadoRowSync(it, today, full = false) }
    val addr = rows.associate { r -> r.f.id to (r.f.clientId?.let { db.clientQueries.selectById(it).executeAsOneOrNull()?.address }.orEmpty()) }
    Fiados.route(rows) { addr[it.f.id].orEmpty() }.map { RouteStop(it, addr[it.f.id].orEmpty()) }
}

/** Lo cobrado hoy en los fiados por quien hace la ruta (para "Cerrar la ruta"). */
suspend fun Repository.fiadoCollectedToday(): List<Pair<com.vitrinapos.db.FiadoPay, com.vitrinapos.db.Fiado?>> = withContext(platform.io) {
    val from = Time.startOfDay()
    val me = userName
    db.fiadoQueries.paysBetween(from, Long.MAX_VALUE).executeAsList().filter { (me.isBlank() || it.userName == me) && it.deviceId != Payments.CLOUD_DEVICE }
        .map { it to db.fiadoQueries.byId(it.fiadoId).executeAsOneOrNull() }
}

suspend fun Repository.recoverFiado(fiadoId: Long, condition: String, value: Long, forgive: Boolean, reason: String, authorizedBy: String) {
    runOp(Op.RecoverFiado(fiadoId, condition, value, forgive, reason, authorizedBy, deviceId, userName))
}

suspend fun Repository.setFiadoCollector(fiadoId: Long, collectorId: Long?, name: String) { runOp(Op.SetFiadoCollector(fiadoId, collectorId, name, userName)) }

suspend fun Repository.refundFiadoOverpay(payId: Long, method: String, accountId: Long?) { runOp(Op.RefundFiadoOverpay(payId, method, accountId, deviceId, userName)) }

suspend fun Repository.setClientMsg(id: Long, status: String) { runOp(Op.SetClientMsg(id, status, userName)) }
