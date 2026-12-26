package com.vitrinapos.data

import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.jsonPrimitive

// Promociones (74): lo que hace cada operación en la base de datos (dentro de la transacción), lo que se anota al cobrar y
// lo que leen las pantallas. El cálculo está en Promotions (sin base de datos).

private fun ids(text: String): List<Long> = text.split(',').mapNotNull { it.trim().toLongOrNull() }
private fun items(text: String): List<ComboItem> = text.split(';').mapNotNull { p ->
    val (a, b) = p.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
    val id = a.trim().toLongOrNull() ?: return@mapNotNull null
    ComboItem(id, b.trim().toIntOrNull() ?: 1)
}

/** La fila de la base como promoción (con cuántas veces se usó). */
fun com.vitrinapos.db.Promo.toPromo(uses: Int = 0) = Promotions.Promo(
    id, PromoDraft(id, name, kind, ids(productIds), items(items), categoryId, buy.toInt(), pay.toInt(), pct.toInt(), amount, code, oncePerClient == 1L,
        maxUses.toInt(), maxPerClient.toInt(), maxPerSale.toInt(), startOn, endOn, days.toInt(), fromMin.toInt(), toMin.toInt()),
    paused == 1L, status, uses, createdAt,
)

internal object PromoOps {
    fun apply(r: Repository, op: Op.PromoOp, now: Long): JsonElement = with(r) {
        when (op) {
            is Op.SavePromo -> JsonPrimitive(savePromoLocal(op, now))
            is Op.SetPromoPaused -> {
                val p = db.promoQueries.byId(op.id).executeAsOneOrNull()?.takeIf { it.status == Promotions.ACTIVE } ?: throw RuleException("Esa promoción no existe")
                db.promoQueries.setPaused(if (op.paused) 1 else 0, now, p.id)
                JsonNull
            }
            is Op.DeletePromo -> {
                val p = db.promoQueries.byId(op.id).executeAsOneOrNull()?.takeIf { it.status == Promotions.ACTIVE } ?: throw RuleException("Esa promoción no existe")
                db.promoQueries.setDeleted(now, p.id)
                JsonNull
            }
        }
    }

    fun describe(r: Repository, op: Op.PromoOp): Pair<String, String>? = with(r) {
        fun name(id: Long) = db.promoQueries.byId(id).executeAsOneOrNull()?.name ?: "#$id"
        when (op) {
            is Op.SavePromo -> (if (op.draft.id == null) "Creó una promoción" else "Cambió una promoción") to "${op.draft.name.trim()} · ${Promotions.title(op.draft.kind)}"
            is Op.SetPromoPaused -> (if (op.paused) "Pausó una promoción" else "Volvió a activar una promoción") to name(op.id)
            is Op.DeletePromo -> "Borró una promoción" to name(op.id)
        }
    }

    private fun Repository.savePromoLocal(op: Op.SavePromo, now: Long): Long {
        val d = Promotions.clean(op.draft)
        Promotions.problem(d)?.let { throw RuleException(it) }
        // Los productos y la categoría tienen que existir.
        (d.productIds + d.items.map { it.productId }).forEach { id ->
            db.productQueries.selectById(id).executeAsOneOrNull() ?: throw RuleException("Uno de los productos de la promoción ya no existe")
        }
        d.categoryId?.let { c -> db.categoryQueries.selectAll().executeAsList().firstOrNull { it.id == c } ?: throw RuleException("Esa categoría ya no existe") }
        if (d.kind == Promotions.COUPON && db.promoQueries.byCode(d.code, d.id ?: -1).executeAsList().isNotEmpty())
            throw RuleException("Ya hay otro cupón con el código ${d.code}")
        val by = op.user.ifBlank { userName }
        val pids = d.productIds.joinToString(",")
        val its = d.items.joinToString(";") { "${it.productId}:${it.qty}" }
        if (d.id == null) {
            db.promoQueries.insert(d.name, d.kind, pids, its, d.categoryId, d.buy.toLong(), d.pay.toLong(), d.pct.toLong(), d.amount, d.code, if (d.oncePerClient) 1 else 0,
                d.maxUses.toLong(), d.maxPerClient.toLong(), d.maxPerSale.toLong(), d.startOn, d.endOn, d.days.toLong(), d.fromMin.toLong(), d.toMin.toLong(), by, now, now)
            return lastRowId()
        }
        db.promoQueries.byId(d.id).executeAsOneOrNull()?.takeIf { it.status == Promotions.ACTIVE } ?: throw RuleException("Esa promoción no existe")
        db.promoQueries.update(d.name, d.kind, pids, its, d.categoryId, d.buy.toLong(), d.pay.toLong(), d.pct.toLong(), d.amount, d.code, if (d.oncePerClient) 1 else 0,
            d.maxUses.toLong(), d.maxPerClient.toLong(), d.maxPerSale.toLong(), d.startOn, d.endOn, d.days.toLong(), d.fromMin.toLong(), d.toMin.toLong(), by, now, d.id)
        return d.id
    }

    /**
     * Al guardar la venta (dentro de la transacción): el cupón se revisa otra vez aquí (una vez por cliente y el máximo de usos,
     * con lo último de todos los equipos) y se anota cada promoción que se usó. Una venta hecha sin conexión no se rechaza:
     * se anota lo que vino.
     */
    fun checkSale(r: Repository, op: Op.RecordSale) = with(r) {
        if (op.offline) return@with
        for ((id, _) in Promotions.usesOf(op.lines)) {
            val p = db.promoQueries.byId(id).executeAsOneOrNull() ?: continue
            if (p.kind != Promotions.COUPON) continue
            val uses = db.promoQueries.usesOfPromo(id).executeAsOne()
            if (p.maxUses > 0 && uses >= p.maxUses) throw RuleException("El cupón ${p.code} ya se usó las ${p.maxUses} veces: quítalo para cobrar")
            val perClient = maxOf(if (p.oncePerClient == 1L) 1L else 0L, p.maxPerClient)
            if (perClient > 0) {
                val client = op.clientId ?: throw RuleException("El cupón ${p.code} es de 1 vez por cliente: elige el cliente")
                if (db.promoQueries.usesOfPromoClient(id, client).executeAsOne() >= perClient) throw RuleException("Este cliente ya usó el cupón ${p.code}: quítalo para cobrar")
            }
        }
    }

    /** Lo que se anota de cada línea y de la venta (el letrero del ticket y los usos de cada promoción). */
    fun saveItem(r: Repository, line: CartLine, itemId: Long) = with(r) {
        val tag = line.promo ?: return@with
        if (tag.label.isNotBlank()) db.saleQueries.setItemPromo(tag.label.take(80), itemId)
        // El precio normal va aunque la promoción deje la unidad muy barata (el ticket dice lo rebajado).
        if (line.listPrice > line.price) db.saleQueries.setItemListPrice(line.listPrice, itemId)
    }

    fun saveUses(r: Repository, op: Op.RecordSale, lines: List<CartLine>, saleId: Long) = with(r) {
        for ((id, amount) in Promotions.usesOf(lines)) {
            db.promoQueries.byId(id).executeAsOneOrNull() ?: continue
            db.promoQueries.useInsert(id, saleId, op.clientId, amount, op.createdAt)
            tagBranch("promoUse", db.promoQueries.lastUseId().executeAsOne())
        }
    }
}

// ---------------- Lo que piden las pantallas ----------------

suspend fun Repository.savePromo(d: PromoDraft): Long = runOp(Op.SavePromo(d, userName)).jsonPrimitive.long
suspend fun Repository.setPromoPaused(id: Long, paused: Boolean) { runOp(Op.SetPromoPaused(id, paused, userName)) }
suspend fun Repository.deletePromo(id: Long) { runOp(Op.DeletePromo(id, userName)) }

/** Las promociones (sin las borradas), las más nuevas primero, con cuántas ventas las usaron. */
suspend fun Repository.promoList(): List<Promotions.Promo> = withContext(platform.io) { promoListSync() }

internal fun Repository.promoListSync(): List<Promotions.Promo> {
    val uses = db.promoQueries.usesAll().executeAsList().associate { it.promoId to it.n.toInt() }
    return db.promoQueries.selectAll().executeAsList().map { it.toPromo(uses[it.id] ?: 0) }
}

suspend fun Repository.promoById(id: Long): Promotions.Promo? = withContext(platform.io) { db.promoQueries.byId(id).executeAsOneOrNull()?.toPromo() }

/** Lo que el cálculo necesita saber de los usos: los de cada promoción y los del cliente de la venta. */
suspend fun Repository.promoUsage(clientId: Long?): Promotions.Usage = withContext(platform.io) {
    Promotions.Usage(
        db.promoQueries.usesAll().executeAsList().associate { it.promoId to it.n.toInt() },
        clientId?.let { c -> db.promoQueries.usesOfClient(c).executeAsList().associate { it.promoId to it.n.toInt() } } ?: emptyMap(),
    )
}

/** Las promociones que usó una venta (para la ficha de la venta y los reportes). */
suspend fun Repository.promoUsesOfSale(saleId: Long): List<com.vitrinapos.db.PromoUse> = withContext(platform.io) { db.promoQueries.usesOfSale(saleId).executeAsList() }

// ---------------- Reportes → Promociones ----------------

/**
 * "Lo que rebajaron las promociones" de [from] a [to] (ver [PromoReport]): [branch] = solo esa sucursal (null = todas);
 * [area] = solo la parte de cada venta que es de esa área (null = todo el negocio).
 */
suspend fun Repository.promoReport(from: Long, to: Long, branch: Long? = null, area: Long? = null): PromoReport.Result = withContext(platform.io) {
    val q = db.promoQueries
    val uses = q.reportUses(from, to).executeAsList().map { PromoReport.Use(it.promoId, it.saleId, it.amount) }
    if (uses.isEmpty()) return@withContext PromoReport.Result.EMPTY
    val items = q.reportPromoItems(from, to).executeAsList().associate { it.saleId to it.amount }
    val rets = q.reportReturns(from, to).executeAsList().associateBy { it.saleId }
    val promoRet = q.reportPromoReturned(from, to).executeAsList().associate { it.saleId to it.amount }
    val rows = q.reportSales(from, to).executeAsList()
    val sales = rows.map { s ->
        val r = rets[s.id]
        PromoReport.SaleInfo(s.id, s.number, s.createdAt, s.branchId, s.total, s.tax, s.costTotal, s.giftPaid, r?.total ?: 0, r?.tax ?: 0, r?.cost ?: 0,
            items[s.id] ?: 0, promoRet[s.id] ?: 0, s.clientName)
    }
    val promos = q.selectEvery().executeAsList().associate {
        it.id to PromoReport.PromoInfo(it.id, it.name, it.kind, PromoReport.chip(it.kind, it.buy.toInt(), it.pay.toInt()))
    }
    val share = if (area == null) null else {
        val ids = rows.map { it.id }.toSet()
        areaShares(salesBetween(from, to).filter { it.id in ids }, area, from, to)
    }
    PromoReport.build(uses, sales, promos, branch, share)
}
