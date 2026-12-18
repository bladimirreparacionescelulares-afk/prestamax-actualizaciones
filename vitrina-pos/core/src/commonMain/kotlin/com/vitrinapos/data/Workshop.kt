package com.vitrinapos.data

import com.vitrinapos.db.Product
import com.vitrinapos.db.RepairLine
import com.vitrinapos.db.RepairOrder
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable
import kotlin.math.roundToLong

/**
 * Servicios con "Precio y costo al vender" (65): liberaciones, desbloqueos, servicios de páginas… El precio y el costo
 * cambian según el modelo y el día, así que cada vez que se vende se pregunta cuánto se cobra y cuánto costó. Lo de la
 * ficha queda solo como referencia.
 */
@Serializable
data class AskPrice(val on: Boolean, val detail: String = "")

/** Entregado "Sin reparar": qué pasó con una pieza de la orden ([back] = vuelve al inventario; si no, se dañó). */
@Serializable
data class PartFate(val lineId: Long, val back: Boolean)

val Product.asksPrice: Boolean get() = askPrice == 1L && isService == 1L

object AskPrices {
    const val MAX_LABEL = 30

    /** El nombre del detalle que se pide ("Modelo / IMEI"), limpio. */
    fun cleanLabel(text: String): String = text.replace(Regex("[\\r\\n\\t]+"), " ").trim().take(MAX_LABEL).trim()

    /** Ganancia sobre el costo, como en la ficha del producto: costo 1,350 y cobrado 2,200 = 850 (63 %). Null sin costo. */
    fun pct(price: Long, cost: Long): Int? = if (cost > 0) ((price - cost) * 100.0 / cost).toInt() else null

    /** "Ganancia RD$850 (63 %)". */
    fun gainText(price: Long, cost: Long, sym: String): String =
        "Ganancia ${Money.whole(price - cost, sym)}" + (pct(price, cost)?.let { " ($it %)" } ?: "")

    /** "hace 9 días", "hoy", "ayer". */
    fun ago(at: Long, now: Long = Time.now()): String {
        val days = ((Time.startOfDay(now) - Time.startOfDay(at)) / 86_400_000L).toInt()
        return when {
            days <= 0 -> "hoy"
            days == 1 -> "ayer"
            else -> "hace $days días"
        }
    }

    /** La última vez que se vendió: "Último: Samsung A15 · costo 1,200 · cobrado 2,000 (hace 9 días)". */
    fun lastText(detail: String, cost: Long, price: Long, at: Long, showCost: Boolean, now: Long = Time.now()): String =
        "Último: " + listOfNotNull(
            SaleDetail.mask(detail).takeIf { it.isNotBlank() },
            if (showCost) "costo ${Money.whole(cost, "")}" else null,
            "cobrado ${Money.whole(price, "")}",
        ).joinToString(" · ") + " (${ago(at, now)})"

    /** La línea del carrito: siempre nueva (no se junta con otra), con lo que se escribió. */
    fun line(p: Product, price: Long, cost: Long, detail: String): CartLine =
        CartLine.of(p).copy(price = price, cost = cost, listPrice = 0, detail = SaleDetail.clean(detail))
}

/** El detalle de una línea vendida ("Samsung A15 · 356789101234567"). */
object SaleDetail {
    const val MAX = 120

    fun clean(text: String): String = text.replace(Regex("[\\r\\n\\t]+"), " ").replace(Regex(" {2,}"), " ").trim().take(MAX)

    /**
     * Para el ticket y el reporte: los números largos se tapan menos los 4 últimos. Un IMEI (14 a 17 números) sale como
     * "IMEI …4567"; otros de 8 o más, "…4567". "Samsung A15 · 356789101234567" → "Samsung A15 · IMEI …4567".
     */
    fun mask(text: String): String = clean(text).replace(Regex("(?i)(IMEI[:\\s]*)?(\\d{8,})")) { m ->
        val d = m.groupValues[2]
        if (d.length in 14..17) "IMEI …${d.takeLast(4)}" else "…${d.takeLast(4)}"
    }
}

/**
 * Piezas y servicios de una orden del taller (65). Las piezas salen del inventario al agregarlas; al entregar ya está todo
 * listo para cobrar (y no se descuentan otra vez).
 */
object RepairLines {
    const val PART = "PIEZA"
    const val SERVICE = "SERVICIO"

    /** Lo que se le cobra al cliente por la línea (sin cobrar = 0). */
    fun amount(l: RepairLine): Long = if (l.free == 1L) 0 else (l.qty * l.price).roundToLong()
    fun cost(l: RepairLine): Long = (l.qty * l.cost).roundToLong()

    /** La línea de la venta de entrega: ya salió del inventario, así que no lleva existencias. */
    fun cartLine(l: RepairLine): CartLine = CartLine(
        productId = l.productId, name = if (l.free == 1L) "${l.name} (sin cobrar)" else l.name, code = l.code, qty = l.qty,
        price = if (l.free == 1L) 0 else l.price, cost = l.cost, taxable = l.taxable == 1L, imagePath = null, trackStock = false,
        service = l.kind == SERVICE, taxRate = l.taxRate, detail = l.detail,
    )

    fun needsNewPrincipal(op: Op): Boolean = when (op) {
        is Op.AddRepairLine, is Op.RemoveRepairLine, is Op.SetRepairLabor -> true
        is Op.SaveProduct -> op.draft.askPrice?.on == true
        is Op.DeliverRepair -> op.fates.isNotEmpty()
        else -> false
    }

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para usar las piezas del taller y los servicios con precio al vender"
}

/**
 * Lo que paga el cliente por una orden: piezas y servicios ([lines], lo cobrado), su [cost] y la mano de obra. Sin mano de
 * obra puesta a mano, es lo que queda del presupuesto ([laborAuto]): así el total sigue siendo lo que se le dijo al cliente.
 */
data class RepairCharge(val lines: Long, val cost: Long, val labor: Long, val laborAuto: Boolean, val hasLines: Boolean) {
    val total: Long get() = lines + labor
    val profit: Long get() = total - cost

    /** Para "Debe pagar al retirar" ([RepairDue]): null si la orden no tiene piezas ni mano de obra puesta (va el presupuesto). */
    val dueTotal: Long? get() = if (hasLines || !laborAuto) total else null

    companion object {
        fun of(estimate: Long, labor: Long?, lines: List<RepairLine>): RepairCharge {
            val charged = lines.sumOf { RepairLines.amount(it) }
            val auto = labor == null
            val l = labor ?: (estimate - charged).coerceAtLeast(0)
            return RepairCharge(charged, lines.sumOf { RepairLines.cost(it) }, l, auto, lines.isNotEmpty())
        }
    }
}

fun RepairOrder.charge(lines: List<RepairLine>): RepairCharge = RepairCharge.of(estimate, labor, lines)

/** Reporte del taller de un mes: piezas usadas (producto y cantidad) y la ganancia de lo entregado. */
data class WorkshopReport(
    val parts: List<Part>,
    val delivered: Int,
    val charged: Long,
    val cost: Long,
    val tax: Long,
) {
    data class Part(val productId: Long?, val name: String, val qty: Double, val cost: Long)

    val profit: Long get() = charged - tax - cost

    companion object {
        /** Del 1 del mes de [ms] al 1 del siguiente. */
        fun month(ms: Long): Pair<Long, Long> {
            val d = Time.local(ms).date
            val first = LocalDate(d.year, d.monthNumber, 1)
            return first.atStartOfDayIn(kotlinx.datetime.TimeZone.currentSystemDefault()).toEpochMilliseconds() to first.plus(DatePeriod(months = 1)).atStartOfDayIn(kotlinx.datetime.TimeZone.currentSystemDefault()).toEpochMilliseconds()
        }

        /** El mes anterior o siguiente ([delta]) al de [ms]. */
        fun shift(ms: Long, delta: Int): Long {
            val d = Time.local(ms).date
            return LocalDate(d.year, d.monthNumber, 1).plus(DatePeriod(months = delta)).atStartOfDayIn(kotlinx.datetime.TimeZone.currentSystemDefault()).toEpochMilliseconds()
        }

        private val names = listOf("Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre")

        /** "Diciembre 2026". */
        fun monthName(ms: Long): String = Time.local(ms).date.let { "${names[it.monthNumber - 1]} ${it.year}" }

        /**
         * [lines]: las piezas y servicios agregados en el mes (las que siguen en sus órdenes; las que volvieron no cuentan).
         * [orders]: las órdenes entregadas en el mes con sus líneas y el ITBIS de lo cobrado (la ganancia es sin ITBIS).
         */
        fun of(lines: List<RepairLine>, orders: List<Triple<RepairOrder, List<RepairLine>, Long>>): WorkshopReport {
            val parts = lines.filter { it.kind == RepairLines.PART }.groupBy { it.productId ?: -it.name.hashCode().toLong() }.map { (_, ls) ->
                Part(ls.first().productId, ls.last().name, ls.sumOf { it.qty }, ls.sumOf { RepairLines.cost(it) })
            }.sortedWith(compareByDescending<Part> { it.qty }.thenBy { it.name.lowercase() })
            return WorkshopReport(
                parts, orders.size,
                orders.sumOf { it.first.total },
                orders.sumOf { (_, ls, _) -> ls.sumOf { RepairLines.cost(it) } },
                orders.sumOf { it.third },
            )
        }
    }
}
