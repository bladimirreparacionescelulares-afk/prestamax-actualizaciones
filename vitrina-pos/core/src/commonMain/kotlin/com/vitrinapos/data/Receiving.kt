package com.vitrinapos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Una línea de "Recibir mercancía" (74): lo que se pidió ([ordered], 0 = no estaba en el pedido) y lo que llegó ([arrived]),
 * las dos en la presentación del pedido ([packName] de [packQty] unidades) o, sin presentación ([packQty] 0), en unidades.
 * [cost]: lo que cuesta cada presentación (o cada unidad) en la factura, sin ITBIS. [checked]: ya se revisó (se escaneó o se
 * escribió lo que llegó). [priceSet]: la persona eligió el precio; entonces [newPrice] es el precio nuevo (null = dejarlo como
 * está). Sin elegir, si el costo subió se sube a lo que gana lo mismo (ver [Receiving.defaultPrice]).
 */
@Serializable
data class ReceiveLine(
    val productId: Long,
    val ordered: Double = 0.0,
    val arrived: Double = 0.0,
    val cost: Long = 0,
    val packName: String = "",
    val packQty: Double = 0.0,
    val checked: Boolean = false,
    val priceSet: Boolean = false,
    val newPrice: Long? = null,
) {
    val hasPack: Boolean get() = packQty > 1
    private val per: Double get() = if (hasPack) packQty else 1.0
    /** Las unidades que llegaron. */
    val units: Double get() = arrived * per
    /** Lo que cuesta cada unidad. */
    val unitCost: Long get() = if (hasPack) Math.round(cost / packQty) else cost
    /** Lo que vale lo que llegó. */
    val amount: Long get() = Math.round(arrived * cost)
    val wasOrdered: Boolean get() = ordered > 0
}

/** Lo que se lleva recibido de un pedido (se guarda en el pedido para seguir luego, en este equipo o en otro). */
@Serializable
data class ReceiveDraft(
    val lines: List<ReceiveLine> = emptyList(),
    /** La factura del proveedor (NCF). */
    val ncf: String = "",
    /** El ITBIS de la factura (null = el que sale de cada producto). */
    val tax: Long? = null,
    /** Contado o a crédito (por defecto, a crédito: queda en Por pagar). */
    val paymentMethod: String = PaymentMethods.CREDIT,
    /** Quién lo estaba recibiendo y cuándo lo guardó. */
    val by: String = "",
    val at: Long = 0,
)

/**
 * Recibir mercancía contra el pedido con el escáner (74): cada producto que se escanea suma 1 a lo que llegó y cada fila dice
 * si llegó completo, si falta, si sobra, si no estaba en el pedido o si el costo cambió. Al terminar entra al inventario como
 * una compra (kardex, costo promedio, 606), queda en Por pagar, se cambian los precios elegidos y lo que faltó se reclama por
 * WhatsApp o se deja pendiente en el pedido. Aquí están las cuentas (sin pantalla ni base de datos).
 */
object Receiving {
    enum class Kind { COMPLETE, SHORT, NOT_ARRIVED, OVER, NOT_ORDERED, COST_UP, COST_DOWN, PENDING }

    /** El estado de una fila: [n] es cuántos faltan o sobran. */
    data class Status(val kind: Kind, val n: Double = 0.0) {
        /** "Completo", "Faltan 2", "No llegó", "Sobran 12", "No estaba en el pedido", "Costo subió", "Costo bajó", "Por revisar". */
        val text: String get() = when (kind) {
            Kind.COMPLETE -> "Completo"
            Kind.SHORT -> (if (n == 1.0) "Falta " else "Faltan ") + n.fmtQty()
            Kind.NOT_ARRIVED -> "No llegó"
            Kind.OVER -> (if (n == 1.0) "Sobra " else "Sobran ") + n.fmtQty()
            Kind.NOT_ORDERED -> "No estaba en el pedido"
            Kind.COST_UP -> "Costo subió"
            Kind.COST_DOWN -> "Costo bajó"
            Kind.PENDING -> "Por revisar"
        }
        /** Rojo: falta algo. */
        val missing: Boolean get() = kind == Kind.SHORT || kind == Kind.NOT_ARRIVED
        /** Azul: llegó de más. */
        val extra: Boolean get() = kind == Kind.OVER || kind == Kind.NOT_ORDERED
        /** Ámbar: cambió el costo. */
        val cost: Boolean get() = kind == Kind.COST_UP || kind == Kind.COST_DOWN
    }

    /** El costo de antes de cada presentación (el del producto por las unidades que trae). */
    fun oldCost(l: ReceiveLine, productCost: Long): Long = if (l.hasPack) Math.round(productCost * l.packQty) else productCost

    /** -1 bajó, 0 igual (o no se sabe), 1 subió: el costo de la factura contra el costo que tenía el producto (por unidad). */
    fun costTrend(l: ReceiveLine, productCost: Long): Int = if (l.arrived <= 0) 0 else EcfEntry.costTrend(l.unitCost, productCost)

    /**
     * El estado de una fila. Primero lo que llegó (falta, no llegó, sobra, no estaba en el pedido); si llegó justo, el costo
     * (subió o bajó); si no, completo. Una fila del pedido sin revisar y sin nada que llegó está "Por revisar" hasta que se
     * termina ([finishing]): entonces "No llegó".
     */
    fun status(l: ReceiveLine, productCost: Long, finishing: Boolean = false): Status {
        val eps = 1e-9
        return when {
            !l.wasOrdered -> Status(Kind.NOT_ORDERED)
            l.arrived <= eps && !l.checked && !finishing -> Status(Kind.PENDING)
            l.arrived <= eps -> Status(Kind.NOT_ARRIVED, l.ordered)
            l.arrived < l.ordered - eps -> Status(Kind.SHORT, round3(l.ordered - l.arrived))
            l.arrived > l.ordered + eps -> Status(Kind.OVER, round3(l.arrived - l.ordered))
            else -> when (costTrend(l, productCost)) {
                1 -> Status(Kind.COST_UP)
                -1 -> Status(Kind.COST_DOWN)
                else -> Status(Kind.COMPLETE)
            }
        }
    }

    private fun round3(x: Double) = Math.round(x * 1000) / 1000.0

    // ================= Precios =================

    /**
     * El precio que gana lo mismo con el costo nuevo (de [oldCost] a [newCost], por unidad): el precio sube o baja en la misma
     * proporción, redondeado como los demás precios de Vitrina (pesos enteros, de 5 en 5 desde RD$100). Si no se sabe lo que
     * ganaba (sin costo o sin precio), se queda [oldPrice].
     */
    fun sameMarginPrice(oldPrice: Long, oldCost: Long, newCost: Long, rate: Double, included: Boolean): Long {
        if (oldPrice <= 0 || oldCost <= 0 || newCost <= 0 || newCost == oldCost) return oldPrice
        val p = EcfEntry.roundPrice(EcfEntry.gross(EcfEntry.net(oldPrice, rate, included) * newCost / oldCost, rate, included))
        // Si bajó el costo, nunca se sugiere subir por el redondeo.
        return if (newCost < oldCost) minOf(p, oldPrice) else maxOf(p, oldPrice)
    }

    /** Cuánto gana (en % sobre el costo, sin decimales) con ese precio. Null si no se sabe. */
    fun gainPct(price: Long, cost: Long, rate: Double, included: Boolean): Int? = EcfEntry.gainPct(price, cost, rate, included)?.let { Math.round(it).toInt() }

    /** Lo que se hace sin que la persona elija: si el costo subió, el precio que gana lo mismo; si bajó, se deja. */
    fun defaultPrice(oldPrice: Long, oldCost: Long, newCost: Long, rate: Double, included: Boolean): Long? =
        if (newCost > oldCost && oldCost > 0) sameMarginPrice(oldPrice, oldCost, newCost, rate, included).takeIf { it != oldPrice } else null

    /** El precio nuevo de la fila (null = se queda como está). */
    fun chosenPrice(l: ReceiveLine, oldPrice: Long, oldCost: Long, rate: Double, included: Boolean): Long? =
        (if (l.priceSet) l.newPrice else defaultPrice(oldPrice, oldCost, l.unitCost, rate, included))?.takeIf { it > 0 && it != oldPrice }

    /** "+4.6 %" / "-3.2 %": cuánto cambió el costo. */
    fun changeText(oldCost: Long, newCost: Long): String {
        if (oldCost <= 0) return ""
        val pct = (newCost - oldCost) * 100.0 / oldCost
        val r = Math.round(abs(pct) * 10) / 10.0
        return (if (pct >= 0) "+" else "-") + r.fmtQty() + " %"
    }

    // ================= Escanear =================

    /**
     * Se escaneó (o se eligió) un producto: suma [qty] a lo que llegó en su fila (la de esa presentación si [packQty] > 1, si
     * no la primera del producto) y la marca revisada: el código del producto suma 1 en la presentación de la fila (la caja
     * del pedido) y el de una presentación, sus unidades. Si no estaba, entra una fila nueva "No estaba en el pedido" con
     * [cost]. Devuelve las líneas y el índice de la fila.
     */
    fun scan(lines: List<ReceiveLine>, productId: Long, cost: Long, packName: String = "", packQty: Double = 0.0, qty: Double = 1.0): Pair<List<ReceiveLine>, Int> {
        val i = lines.indexOfFirst { it.productId == productId && (packQty <= 1 || it.packQty == packQty) }.takeIf { it >= 0 }
            ?: lines.indexOfFirst { it.productId == productId }
        if (i >= 0) {
            val l = lines[i]
            // El código de una presentación (la caja de 12) en una fila de otra (o por unidad): entran sus unidades.
            val add = if (packQty > 1 && l.packQty != packQty) qty * packQty / (if (l.hasPack) l.packQty else 1.0) else qty
            return lines.toMutableList().also { it[i] = l.copy(arrived = round3(l.arrived + add), checked = true) } to i
        }
        val l = ReceiveLine(productId, 0.0, qty, cost, if (packQty > 1) packName else "", if (packQty > 1) packQty else 0.0, checked = true)
        return (lines + l) to lines.size
    }

    /** Las líneas para empezar a recibir un pedido: lo que se pidió con su costo (o el del producto) y nada llegado. */
    fun fromOrder(order: List<OrderLine>, productCost: (Long) -> Long?): List<ReceiveLine> = order.mapNotNull { o ->
        val pc = productCost(o.productId) ?: return@mapNotNull null
        val cost = o.cost.takeIf { it > 0 } ?: if (o.hasPack) Math.round(pc * o.packQty) else pc
        ReceiveLine(o.productId, o.qty, 0.0, cost, if (o.hasPack) o.packName else "", if (o.hasPack) o.packQty else 0.0)
    }

    // ================= Cuentas =================

    data class Totals(
        /** Productos que llegaron (con algo) y sus unidades. */
        val products: Int, val units: Double,
        /** Lo que vale lo que llegó (sin ITBIS). */
        val subtotal: Long,
        /** Filas revisadas de todas. */
        val checked: Int, val lines: Int,
    )

    fun totals(lines: List<ReceiveLine>): Totals {
        val got = lines.filter { it.arrived > 0 }
        return Totals(got.map { it.productId }.distinct().size, got.sumOf { it.units }, got.sumOf { it.amount }, lines.count { it.checked || it.arrived > 0 }, lines.size)
    }

    /** El ITBIS de lo que llegó, con la tasa de cada producto ([rateOf]: 18, 16 o 0). */
    fun tax(lines: List<ReceiveLine>, rateOf: (Long) -> Double): Long =
        lines.filter { it.arrived > 0 }.sumOf { (it.arrived * it.cost * rateOf(it.productId) / 100.0).roundToLong() }

    /** Lo que faltó: la fila y cuántos ([ReceiveLine] en la presentación del pedido). */
    data class Missing(val line: ReceiveLine, val qty: Double) {
        val amount: Long get() = Math.round(qty * line.cost)
        /** "faltan 2" o "no llegó (24)". */
        val text: String get() = if (line.arrived <= 0) "no llegó (${line.ordered.fmtQty()})" else (if (qty == 1.0) "falta 1" else "faltan ${qty.fmtQty()}")
    }

    fun missing(lines: List<ReceiveLine>): List<Missing> =
        lines.filter { it.wasOrdered && it.arrived < it.ordered - 1e-9 }.map { Missing(it, round3(it.ordered - it.arrived)) }

    /** "Dejar pendiente en el pedido": lo que faltó, como las líneas del pedido (con su presentación y su costo). */
    fun remaining(lines: List<ReceiveLine>): List<OrderLine> =
        missing(lines).map { m -> OrderLine(m.line.productId, m.qty, m.line.cost, m.line.packName, m.line.packQty) }

    /** Lo que entra al inventario como compra: en unidades, al costo de cada unidad. */
    fun purchaseLines(lines: List<ReceiveLine>): List<PurchaseLine> =
        lines.filter { it.arrived > 0 }.groupBy { it.productId }.map { (pid, ls) ->
            val units = ls.sumOf { it.units }
            val amount = ls.sumOf { it.amount }
            PurchaseLine(pid, round3(units), if (units > 0) Math.round(amount / units) else 0)
        }

    /** "2 fundas", "24 und". */
    fun qtyText(qty: Double, l: ReceiveLine, unit: String): String =
        if (l.hasPack) "${qty.fmtQty()} ${Packs.nameOf(Pack(l.packName, l.packQty, 0), qty).lowercase()}" else "${qty.fmtQty()} ${SupplierOrders.unitWord(unit, qty)}"

    /**
     * "Reclamar por WhatsApp": el negocio, el pedido, la factura y una línea por lo que faltó ("• Arroz Selecto 10 lb: faltan
     * 2"), con lo que vale. [names]: el nombre de cada producto.
     */
    fun claimText(business: String, orderNumber: Long?, ncf: String, missing: List<Missing>, names: (Long) -> String, sym: String): String = buildString {
        append("Hola, le escribe ").append(business.ifBlank { "su cliente" }).append('.').append('\n')
        append("Recibimos ").append(orderNumber?.let { "el pedido #$it" } ?: "la mercancía")
        if (ncf.isNotBlank()) append(" (factura ").append(ncf).append(')')
        append(" y faltó:").append('\n').append('\n')
        missing.forEach { m -> append("• ").append(names(m.line.productId).trim()).append(": ").append(m.text).append('\n') }
        append('\n').append("Total que faltó: ").append(Money.format(missing.sumOf { it.amount }, sym)).append('\n')
        append("¿Nos lo pueden mandar o hacer la nota de crédito? Gracias.")
    }

    /** La fecha en que vence en Por pagar: [days] días después de la factura, al final del día. */
    fun dueAt(docDate: Long, days: Int = Payables.DEFAULT_DAYS): Long = Time.addDays(Time.startOfDay(docDate), days) + 86_399_000L

    // ================= Guardar en el pedido =================

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    fun encode(d: ReceiveDraft): String = json.encodeToString(ReceiveDraft.serializer(), d)
    fun parse(s: String): ReceiveDraft? = if (s.isBlank()) null else runCatching { json.decodeFromString(ReceiveDraft.serializer(), s) }.getOrNull()

    /** "Recibiendo… 4 de 6": lo que se ve en el pedido mientras se recibe. */
    fun progressText(d: ReceiveDraft): String {
        val t = totals(d.lines)
        return "Recibiendo… ${t.checked} de ${t.lines}" + (if (d.by.isNotBlank()) " · ${d.by}" else "")
    }

    /** Antes de guardar o terminar: las líneas tienen que tener sentido. */
    fun check(lines: List<ReceiveLine>) {
        if (lines.any { it.arrived < 0 || it.ordered < 0 }) throw RuleException("Las cantidades no pueden ser negativas")
        if (lines.any { it.cost < 0 }) throw RuleException("El costo no puede ser negativo")
        if (lines.any { it.arrived > 1_000_000 || it.ordered > 1_000_000 }) throw RuleException("Revisa las cantidades")
        if (lines.any { it.newPrice != null && it.newPrice < 0 }) throw RuleException("El precio no puede ser negativo")
    }

    // ================= Red del local =================

    fun needsNewPrincipal(op: Op) = op is Op.SaveReceiving || op is Op.ReceiveGoods
    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para recibir mercancía con el escáner"
}
