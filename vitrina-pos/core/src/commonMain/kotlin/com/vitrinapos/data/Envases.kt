package com.vitrinapos.data

import com.vitrinapos.db.EnvaseLink
import com.vitrinapos.db.EnvaseMove
import com.vitrinapos.db.EnvaseType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * Un tipo de envase en una venta o en una devolución: [out] los que salen llenos (se cobra el depósito), [back] los que
 * trajo el cliente (se le descuenta o se le devuelve). [deposit]: el depósito de cada uno al cobrar (centavos).
 */
@Serializable
data class EnvaseQty(val envaseId: Long, val out: Int = 0, val back: Int = 0, val deposit: Long = 0) {
    /** Lo que se cobra (+) o se devuelve (−) por este envase. */
    val amount: Long get() = (out - back).toLong() * deposit
}

/** Un envase de un producto: [pack] '' = por cada unidad; con el nombre de una presentación, por cada una de ella. */
@Serializable
data class EnvaseLinkIn(val pack: String = "", val envaseId: Long, val qty: Double = 1.0)

/** Lo que sale en el ticket: los depósitos, lo que trajo y lo que le queda al cliente (solo con nombre). */
data class EnvaseTicket(
    /** (texto, cantidad, monto): "Envase Presidente 650 ml (depósito)". */
    val deposits: List<Triple<String, Int, Long>>,
    /** Los envases que trajo el cliente (cantidad y monto, en positivo). */
    val backQty: Int, val backAmount: Long,
    /** "Le quedan 6 envases 2 L (RD$120.00 si los devuelve)". */
    val left: List<String>,
) {
    val net: Long get() = deposits.sumOf { it.third } - backAmount
    val isEmpty: Boolean get() = deposits.isEmpty() && backQty == 0 && left.isEmpty()
}

/**
 * Envases retornables (74): cascos, botellas y huacales con depósito.
 *
 * El depósito **no es venta**: no lleva ITBIS, no entra en los totales de la venta (reportes, 607, IT-1), ni en el e-CF;
 * va aparte en el ticket ("Depósito de envases") y se cobra junto con la venta (lo cobrado y la caja sí lo cuentan).
 * Cuando el cliente trae envases se le descuentan en la venta o, si no compra, se le da el dinero de la caja.
 *
 * El libro ([EnvaseMove]) lleva por tipo los vacíos en la tienda y los que están en la calle (con clientes); los llenos
 * en la tienda salen de la existencia de los productos que llevan ese envase.
 */
object Envases {
    // Lo que pasó con los envases.
    const val SALE = "VENTA"
    const val BROUGHT = "TRAJO"
    const val RETURNED = "DEVOLVIO"
    const val TRUCK_OUT = "CAMION_DOY"
    const val TRUCK_IN = "CAMION_TRAE"
    const val ADJUST = "AJUSTE"

    // Qué se ajusta.
    const val EMPTY = "VACIOS"
    const val STREET = "CALLE"

    // Por qué se ajusta.
    const val BROKEN = "ROTO"
    const val LOST = "PERDIDO"
    const val COUNT = "CONTEO"
    val reasons = listOf(BROKEN, LOST, COUNT)
    fun reasonLabel(r: String) = when (r) { BROKEN -> "Se rompieron"; LOST -> "Se perdieron"; COUNT -> "Conteo"; else -> r }

    const val OK = "OK"
    const val VOID = "ANULADO"

    /** La caja: la devolución del depósito sale como una devolución con esta marca. */
    const val CASH_REF = "envases"
    /** Cuenta por pagar del proveedor por los depósitos de los envases (no es gasto: es un depósito). */
    const val PAYABLE_KIND = "ENVASE"

    /** Emojis para elegir al crear un tipo. */
    val emojis = listOf("🍺", "🥤", "🍾", "📦", "🧃", "🥛", "🫙", "🧴")

    fun kindLabel(k: String) = when (k) {
        SALE -> "Vendido con depósito"; BROUGHT -> "Lo trajo en una venta"; RETURNED -> "Lo devolvió (se le dio el dinero)"
        TRUCK_OUT -> "Se le dio al proveedor"; TRUCK_IN -> "Llegó lleno del proveedor"; ADJUST -> "Ajuste"; else -> k
    }

    // ---------------- Cuentas ----------------

    /** Lo que cambia en (vacíos, en la calle) con un movimiento de [qty] envases (sin los ajustes, que van con su número). */
    fun deltas(kind: String, qty: Int): Pair<Int, Int> = when (kind) {
        SALE -> 0 to qty
        BROUGHT, RETURNED -> qty to -qty
        TRUCK_OUT -> -qty to 0
        else -> 0 to 0
    }

    /** Lo que se cobra (+) o se devuelve (−) por todos los envases de una venta. */
    fun net(items: List<EnvaseQty>): Long = items.sumOf { it.amount }

    /** Cuántos envases trajo el cliente en una venta. */
    fun backCount(items: List<EnvaseQty>): Int = items.sumOf { it.back }

    /** El nombre sin "Casco", "Botella" o "Envase" delante ("Botella 2 L" → "2 L"); si no lleva, null. */
    private fun shortName(name: String): String? {
        val n = name.trim()
        val first = n.substringBefore(' ')
        return if (first.lowercase() in setOf("casco", "cascos", "botella", "botellas", "envase", "envases") && n.length > first.length + 1) n.substringAfter(' ').trim() else null
    }

    /** La línea del depósito debajo del producto: "Envase Presidente 650 ml (depósito)", "Caja de 24 (huacal) (depósito)". */
    fun childLabel(name: String): String = (shortName(name)?.let { "Envase $it" } ?: name.trim()) + " (depósito)"

    /** Lo que le queda al cliente de un envase: "Le quedan 6 envases 2 L (RD$120 si los devuelve)" (cabe en el ticket de 80 mm). */
    fun leftText(name: String, qty: Int, deposit: Long, sym: String): String {
        val what = shortName(name)?.let { "${if (qty == 1) "envase" else "envases"} $it" } ?: name.trim()
        return "Le ${if (qty == 1) "queda" else "quedan"} $qty $what (${Money.whole(qty * deposit, sym)} si los devuelve)"
    }

    /** "12 cascos Presidente" (lo que trajo el cliente, debajo de "El cliente trajo envases"). */
    fun broughtText(parts: List<Pair<String, Int>>): String = parts.filter { it.second > 0 }.joinToString(" · ") { (name, q) ->
        val s = shortName(name)
        val first = name.trim().substringBefore(' ').lowercase()
        if (s != null) "$q ${if (q == 1) first.removeSuffix("s") else first.removeSuffix("s") + "s"} $s" else "$q $name"
    }

    /** Envases que lleva una línea del carrito: por unidad (unidades × cuántos) y, si es una presentación ([pack]), por cada una. */
    fun forLine(line: CartLine, pack: String?, links: List<EnvaseLink>, types: Map<Long, EnvaseType>): List<Pair<EnvaseType, Int>> {
        val pid = line.productId ?: return emptyList()
        if (line.giftCode.isNotEmpty() || line.qty <= 0) return emptyList()
        val mine = links.filter { it.productId == pid }
        if (mine.isEmpty()) return emptyList()
        val out = LinkedHashMap<Long, Double>()
        mine.filter { it.pack.isEmpty() }.forEach { out[it.envaseId] = (out[it.envaseId] ?: 0.0) + line.units * it.qty }
        if (!pack.isNullOrBlank()) mine.filter { it.pack.isNotEmpty() && it.pack.equals(pack.trim(), true) }
            .forEach { out[it.envaseId] = (out[it.envaseId] ?: 0.0) + line.qty * it.qty }
        return out.mapNotNull { (id, q) -> types[id]?.takeIf { it.active == 1L }?.let { t -> t to Math.round(q).toInt() } }.filter { it.second > 0 }
    }

    /** Todos los envases de la venta por tipo (los que salen con los productos y los que trajo el cliente). */
    fun forSale(perLine: List<List<Pair<EnvaseType, Int>>>, back: Map<Long, Int>, types: Map<Long, EnvaseType>): List<EnvaseQty> {
        val out = LinkedHashMap<Long, Int>()
        perLine.flatten().forEach { (t, q) -> out[t.id] = (out[t.id] ?: 0) + q }
        back.filter { it.value > 0 }.keys.forEach { if (it !in out) out[it] = 0 }
        return out.mapNotNull { (id, q) ->
            val t = types[id] ?: return@mapNotNull null
            EnvaseQty(id, q, (back[id] ?: 0).coerceAtLeast(0), t.deposit).takeIf { it.out > 0 || it.back > 0 }
        }
    }

    /**
     * El e-CF no lleva los depósitos: en un pago combinado, cada forma se rebaja (o se sube, si el cliente trajo envases)
     * para que sumen el total de la venta. Primero el efectivo, después las demás y por último lo que queda a crédito.
     */
    fun fiscalPays(pays: List<PayPart>, net: Long): List<PayPart> {
        if (net == 0L || pays.size <= 1) return pays
        val out = pays.toMutableList()
        if (net < 0) {
            val i = out.indexOfFirst { it.method == PaymentMethods.CASH }.takeIf { it >= 0 } ?: 0
            out[i] = out[i].copy(amount = out[i].amount - net)
            return out
        }
        var cut = net
        val order = out.indices.sortedBy { when (out[it].method) { PaymentMethods.CASH -> 0; PaymentMethods.CREDIT -> 2; else -> 1 } }
        for (i in order) {
            if (cut == 0L) break
            val take = minOf(cut, out[i].amount.coerceAtLeast(0))
            out[i] = out[i].copy(amount = out[i].amount - take)
            cut -= take
        }
        return out.filter { it.amount > 0 }
    }

    /** Vacíos y en la calle de cada tipo (envaseId → (vacíos, en la calle)), con los movimientos válidos. */
    fun balances(moves: List<EnvaseMove>): Map<Long, Pair<Long, Long>> =
        moves.filter { it.status == OK }.groupBy { it.envaseId }.mapValues { (_, l) -> l.sumOf { it.empty } to l.sumOf { it.street } }

    /** Lo que tiene en la calle un cliente por tipo (solo lo que le falta devolver). */
    fun clientLeft(moves: List<EnvaseMove>, clientId: Long): Map<Long, Int> =
        moves.filter { it.status == OK && it.clientId == clientId }.groupBy { it.envaseId }
            .mapValues { (_, l) -> l.sumOf { it.street }.toInt() }.filter { it.value > 0 }

    /** Lo que le queda a un cliente después de esta venta: lo que tenía + lo que se lleva − lo que trajo (por tipo). */
    fun leftAfter(before: Map<Long, Int>, items: List<EnvaseQty>): Map<Long, Int> {
        val m = before.toMutableMap()
        items.forEach { m[it.envaseId] = (m[it.envaseId] ?: 0) + it.out - it.back }
        return m.filter { it.value > 0 }
    }

    /** La diferencia del camión con el proveedor: (llenos que trajo − vacíos que se le dieron) × depósito. + = se le debe. */
    fun truckDiff(given: Int, received: Int, deposit: Long): Long = (received - given).toLong() * deposit

    /** Rotos o perdidos entre [from] y [to]: (cuántos, cuánto en depósitos). */
    fun lost(moves: List<EnvaseMove>, from: Long, to: Long): Pair<Int, Long> {
        val l = moves.filter { it.status == OK && it.kind == ADJUST && (it.reason == BROKEN || it.reason == LOST) && it.createdAt in from until to && (it.empty + it.street) < 0 }
        return l.sumOf { -(it.empty + it.street).toInt() } to l.sumOf { -(it.empty + it.street) * it.deposit }
    }

    /** Lo que el proveedor quedó debiendo en depósitos (de entregas en que se le dieron más vacíos de los que trajo llenos). */
    fun supplierCredit(moves: List<EnvaseMove>, supplierId: Long): Long =
        moves.filter { it.status == OK && it.supplierId == supplierId }.sumOf { it.credit }

    /** Una fila de "Por tipo de envase". */
    data class Row(val type: EnvaseType, val street: Long, val empty: Long, val fulls: Long, val supplier: String)

    /** Lo de arriba de la pantalla Envases. */
    data class Summary(
        val store: Long, val street: Long, val streetMoney: Long, val empty: Long, val emptyCases: String,
        val lostQty: Int, val lostMoney: Long, val rows: List<Row>,
    )

    /**
     * La pantalla Envases: en la tienda (llenos de la existencia + vacíos), en la calle con su dinero en depósitos, los
     * vacíos para devolver (en cajas, si el tipo dice cuántos van en una) y los rotos o perdidos de este mes.
     */
    fun summary(types: List<EnvaseType>, moves: List<EnvaseMove>, fulls: Map<Long, Long>, suppliers: Map<Long, String>, monthFrom: Long, monthTo: Long): Summary {
        val bal = balances(moves)
        val shown = types.filter { it.active == 1L || (bal[it.id]?.let { b -> b.first != 0L || b.second != 0L } ?: false) }
        val rows = shown.map { t ->
            val (empty, street) = bal[t.id] ?: (0L to 0L)
            Row(t, street.coerceAtLeast(0), empty.coerceAtLeast(0), (fulls[t.id] ?: 0L).coerceAtLeast(0), t.supplierId?.let { suppliers[it] }.orEmpty())
        }
        val (lq, lm) = lost(moves, monthFrom, monthTo)
        val cased = rows.filter { it.type.perCase > 0 && it.empty > 0 }
        val sizes = cased.map { it.type.perCase }.distinct()
        val cases = cased.sumOf { it.empty / it.type.perCase }
        val casesText = when {
            cased.isEmpty() -> ""
            sizes.size == 1 -> "$cases ${if (cases == 1L) "caja" else "cajas"} de ${sizes.first()}"
            else -> "$cases ${if (cases == 1L) "caja" else "cajas"}"
        }
        return Summary(
            store = rows.sumOf { it.fulls + it.empty }, street = rows.sumOf { it.street }, streetMoney = rows.sumOf { it.street * it.type.deposit },
            empty = rows.sumOf { it.empty }, emptyCases = casesText, lostQty = lq, lostMoney = lm, rows = rows,
        )
    }

    /** "240 cascos · 10 cajas" (lo que se escribe en el camión). */
    fun casesText(qty: Int, perCase: Int): String = if (perCase > 0 && qty >= perCase) "${qty / perCase} ${if (qty / perCase == 1) "caja" else "cajas"}" +
        (if (qty % perCase != 0) " y ${qty % perCase}" else "") else ""

    // ---------------- Permisos y red ----------------

    fun permissionFor(op: Op.EnvaseOp): List<Permission> = when (op) {
        is Op.SaveEnvaseType -> listOf(Permission.CATALOG_EDIT, Permission.SUPPLIERS)
        is Op.SetProductEnvases -> listOf(Permission.CATALOG_EDIT)
        // Devolver el depósito en la caja es de quien vende (como cobrarlo).
        is Op.ReturnEnvases -> listOf(Permission.SELL)
        is Op.EnvaseTruck -> listOf(Permission.PURCHASES)
        is Op.AdjustEnvases -> listOf(Permission.ADJUST_STOCK)
    }

    /** Una venta con envases o algo de los envases: el principal de la red del local debe entenderlos. */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.EnvaseOp || (op is Op.RecordSale && op.envases.isNotEmpty())

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para cobrar y devolver depósitos de envases"

    /** El usuario y el equipo que pone quien recibe la operación. */
    fun stamp(op: Op.EnvaseOp, name: String, deviceId: String): Op = when (op) {
        is Op.SaveEnvaseType -> op.copy(user = name)
        is Op.SetProductEnvases -> op.copy(user = name)
        is Op.ReturnEnvases -> op.copy(user = name, deviceId = deviceId)
        is Op.EnvaseTruck -> op.copy(user = name, deviceId = deviceId)
        is Op.AdjustEnvases -> op.copy(user = name, deviceId = deviceId)
    }

    internal fun apply(r: Repository, op: Op.EnvaseOp, now: Long): JsonElement = with(r) {
        when (op) {
            is Op.SaveEnvaseType -> JsonPrimitive(saveEnvaseTypeLocal(op, now))
            is Op.SetProductEnvases -> { setProductEnvasesLocal(op, now); JsonNull }
            is Op.ReturnEnvases -> JsonPrimitive(returnEnvasesLocal(op, deviceTime(op.at, now)))
            is Op.EnvaseTruck -> JsonPrimitive(envaseTruckLocal(op, now))
            is Op.AdjustEnvases -> { adjustEnvasesLocal(op, now); JsonNull }
        }
    }

    /** Lo que sale en la actividad. */
    internal fun describe(r: Repository, op: Op.EnvaseOp): Pair<String, String>? = with(r) {
        val sym = currentSettings().currencySymbol
        fun name(id: Long) = db.envaseQueries.typeById(id).executeAsOneOrNull()?.name ?: "envase"
        when (op) {
            is Op.SaveEnvaseType -> (if (op.id == null) "Agregó un tipo de envase" else "Cambió un tipo de envase") to "${op.name.trim()} · depósito ${Money.format(op.deposit, sym)}"
            is Op.SetProductEnvases -> db.productQueries.selectById(op.productId).executeAsOneOrNull()?.let { p ->
                "Cambió los envases de un producto" to (p.fullName + if (op.links.isEmpty()) " · sin envase" else op.links.joinToString("") { " · ${it.qty.fmtQty()} ${name(it.envaseId)}" + if (it.pack.isNotBlank()) " por ${it.pack}" else "" })
            }
            is Op.ReturnEnvases -> "Devolvió depósitos de envases" to (listOfNotNull(op.clientName.trim().ifBlank { null }) +
                op.items.filter { it.back > 0 }.map { "${it.back} ${name(it.envaseId)}" }).joinToString(" · ")
            is Op.EnvaseTruck -> "Anotó la entrega del camión" to "${name(op.envaseId)} · le dio ${op.given} vacíos · trajo ${op.received} llenos"
            is Op.AdjustEnvases -> "Ajustó el conteo de envases" to "${name(op.envaseId)} · ${if (op.target == STREET) "en la calle" else "vacíos"}: ${op.counted} · ${reasonLabel(op.reason)}"
        }
    }
}
