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
import kotlin.math.roundToInt
import kotlinx.datetime.daysUntil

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
        CartLine.of(p).copy(price = price, cost = cost, listPrice = 0, listPct = 0, detail = SaleDetail.clean(detail))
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
    /** Cada equipo entregado en el mes (con su nota), del más nuevo al más viejo. */
    val orders: List<Order> = emptyList(),
) {
    data class Part(val productId: Long?, val name: String, val qty: Double, val cost: Long)

    /** Un equipo entregado: lo cobrado (con el abono), la ganancia (sin ITBIS ni el costo de las piezas) y la nota de la orden. */
    data class Order(
        val id: Long, val code: String, val device: String, val client: String, val charged: Long, val deposit: Long,
        val profit: Long, val note: String, val deliveredAt: Long,
        /** El costo de las piezas y servicios de esta orden (0: no se usó nada del inventario). */
        val partsCost: Long = 0,
    ) {
        val hasNote: Boolean get() = note.isNotBlank()

        /** "cobrado RD$2,300 (2,000 + 300)": con abono se ve lo que dejó antes y lo que pagó al retirar. */
        fun chargedText(sym: String): String = "cobrado ${Money.whole(charged, sym)}" +
            if (deposit in 1 until charged) " (${Money.whole(deposit, "")} + ${Money.whole(charged - deposit, "")})" else ""
    }

    /** Solo los que tienen nota ([onlyNotes]) o todos. */
    fun ordersShown(onlyNotes: Boolean): List<Order> = if (onlyNotes) orders.filter { it.hasNote } else orders

    val profit: Long get() = charged - tax - cost

    /** Las piezas usadas en el mes (unidades). */
    val partsQty: Double get() = parts.sumOf { it.qty }
    /** El costo de las piezas usadas en el mes. */
    val partsCost: Long get() = parts.sumOf { it.cost }
    /** Lo que queda de lo cobrado (%): la ganancia sobre lo cobrado. */
    val keepPct: Int get() = if (charged <= 0) 0 else ((profit * 100.0) / charged).roundToInt().coerceIn(-999, 100)
    /** Cobrado en promedio por equipo. */
    val average: Long get() = if (delivered == 0) 0 else charged / delivered

    /** Los equipos por marca ("Apple", "Samsung"…): las [top] con más equipos y el resto en "Otras". */
    fun byBrand(top: Int = 3): List<Pair<String, Int>> {
        val all = orders.groupingBy { WorkshopBrand.of(it.device) }.eachCount().toList().sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
        val known = all.filter { it.first != WorkshopBrand.OTHER }
        val head = known.take(top)
        val rest = orders.size - head.sumOf { it.second }
        return head + if (rest > 0) listOf(WorkshopBrand.OTHER to rest) else emptyList()
    }

    /** La ganancia sumada día por día del mes que empieza en [monthStart] (para la línea del recuadro verde). */
    fun dailyProfit(monthStart: Long): List<Long> {
        val first = Time.local(monthStart).date
        val days = first.daysUntil(first.plus(DatePeriod(months = 1)))
        val per = LongArray(days)
        orders.forEach { o -> val d = first.daysUntil(Time.local(o.deliveredAt).date); if (d in 0 until days) per[d] += o.profit }
        var acc = 0L
        return per.map { acc += it; acc }
    }

    /** "Con nota" y "Sin ganancia" (la ganancia en 0 o menos). */
    fun filtered(filter: Filter, query: String): List<Order> {
        val q = PickSearch.fold(query.trim())
        return orders.filter { o ->
            when (filter) { Filter.ALL -> true; Filter.NOTE -> o.hasNote; Filter.NO_PROFIT -> o.profit <= 0 } &&
                (q.isEmpty() || listOf(o.code, o.device, o.client, o.note).any { PickSearch.fold(it).contains(q) })
        }
    }

    enum class Filter { ALL, NOTE, NO_PROFIT }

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
                orders.map { (r, ls, tax) ->
                    Order(r.id, r.code, r.deviceName, r.clientName, r.total, r.deposit, r.total - tax - ls.sumOf { RepairLines.cost(it) }, r.notes.trim(), r.deliveredAt ?: r.updatedAt,
                        ls.sumOf { RepairLines.cost(it) })
                }.sortedByDescending { it.deliveredAt },
            )
        }
    }
}

/**
 * Abonos del taller y la nota de la orden.
 *
 * "Ya está en la caja" ([PaymentMethods.IN_DRAWER]): el cliente dejó el abono en efectivo y se guardó en la caja sin
 * registrarlo, así que quedó dentro del conteo con que se abrió la caja. Al registrarlo entra a la orden (baja lo que debe)
 * y a Ventas como un cobro de hoy, pero no se suma al efectivo que espera la caja (ya estaba contado) ni pide la caja
 * abierta. El día en que lo dejó queda en la línea del abono y en el historial de la orden.
 */
object RepairDeposits {
    /** El nombre de la línea de cada abono ("Abono reparación REP-0143"): así se encuentran los abonos de una orden. */
    const val LINE_PREFIX = "Abono reparación "

    /** Lo más largo de una nota de la orden. */
    const val NOTE_MAX = 500

    /** Lo que se anota en el historial cuando cambia la nota (sale "Nota agregada", "Nota cambiada" o "Nota quitada"). */
    const val NOTE_ADDED = "NOTA_AGREGADA"
    const val NOTE_CHANGED = "NOTA_CAMBIADA"
    const val NOTE_REMOVED = "NOTA_QUITADA"

    fun isNoteEvent(status: String) = status == NOTE_ADDED || status == NOTE_CHANGED || status == NOTE_REMOVED

    fun noteLabel(status: String) = when (status) { NOTE_ADDED -> "Nota agregada"; NOTE_CHANGED -> "Nota cambiada"; else -> "Nota quitada" }

    /** Qué pasó con la nota (null = no cambió). */
    fun noteEvent(old: String, new: String): String? = when {
        old.trim() == new.trim() -> null
        old.isBlank() -> NOTE_ADDED
        new.isBlank() -> NOTE_REMOVED
        else -> NOTE_CHANGED
    }

    /** "16/12/2026". */
    fun dmy(d: LocalDate) = "${d.dayOfMonth.toString().padStart(2, '0')}/${d.monthNumber.toString().padStart(2, '0')}/${d.year}"

    /** "16/12". */
    fun short(d: LocalDate) = "${d.dayOfMonth.toString().padStart(2, '0')}/${d.monthNumber.toString().padStart(2, '0')}"

    /** El detalle de la línea del abono que ya estaba en la caja: "Ya estaba en la caja · lo dejó el 16/12/2026". */
    fun detail(day: LocalDate) = "Ya estaba en la caja · lo dejó el ${dmy(day)}"

    /** El día en que lo dejó, leído del detalle de la línea (null si no es un abono que ya estaba en la caja). */
    fun leftOn(detail: String): LocalDate? =
        Regex("""lo dejó el (\d{1,2}/\d{1,2}/\d{4})""").find(detail)?.let { Payroll.parseDay(it.groupValues[1]) }

    /** "¿Qué día lo dejó?": por qué no sirve lo escrito (null = está bien). Nunca después de hoy. */
    fun leftOnError(text: String, today: LocalDate): String? {
        val d = Payroll.parseDay(text) ?: return "Escribe el día así: ${dmy(today)}"
        return if (d > today) "No puede ser después de hoy" else null
    }

    /** En el historial: "Abono RD$2,000.00 (ya estaba en la caja, lo dejó el 16/12)" o "Abono RD$500.00 · Tarjeta". */
    fun eventText(amount: Long, method: String, leftOn: LocalDate?, sym: String): String {
        val m = Money.format(amount, sym)
        return when {
            method == PaymentMethods.IN_DRAWER -> "Abono $m (ya estaba en la caja" + (leftOn?.let { ", lo dejó el ${short(it)}" } ?: "") + ")"
            method == PaymentMethods.CASH -> "Abono $m"
            else -> "Abono $m · $method"
        }
    }

    /** Un principal de antes no conoce el abono que ya estaba en la caja ni la nota de la orden. */
    fun needsNewPrincipal(op: Op): Boolean = when (op) {
        is Op.AddRepairDeposit, is Op.SetRepairNote -> true
        is Op.SaveRepair -> op.depositMethod == PaymentMethods.IN_DRAWER
        else -> false
    }

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para registrar abonos que ya estaban en la caja y la nota de la orden"
}

/** Un abono de una orden (cada abono es una venta). [leftOn]: el día en que lo dejó, si "ya estaba en la caja". */
data class RepairDeposit(
    val saleId: Long,
    val saleNumber: Long,
    val amount: Long,
    val method: String,
    val at: Long,
    val leftOn: LocalDate?,
    val user: String,
) {
    val inDrawer: Boolean get() = method == PaymentMethods.IN_DRAWER

    /** El día del abono: el que lo dejó si ya estaba en la caja; si no, el día en que se cobró. */
    val day: LocalDate get() = leftOn ?: Time.local(at).date

    /** "ya estaba en la caja · 16/12" o "Efectivo · 16/12". */
    val label: String get() = if (inDrawer) "ya estaba en la caja · ${RepairDeposits.short(day)}" else "$method · ${RepairDeposits.short(day)}"
}

/** "Abono (ya estaba en la caja · 16/12)" con un abono; "Abonos" si hay varios; "Abono" si no se sabe cómo se pagó. */
fun depositTitle(deposits: List<RepairDeposit>, prefix: String = "Abono"): String = when {
    deposits.size == 1 -> "$prefix (${deposits[0].label})"
    deposits.size > 1 -> if (prefix == "Abono") "Abonos (${deposits.size})" else "$prefix (${deposits.size} abonos)"
    else -> prefix
}

/** La marca de un equipo por su nombre ("iPhone 12" → Apple, "Redmi Note 13" → Xiaomi). */
object WorkshopBrand {
    const val OTHER = "Otras"
    private val known = listOf(
        "Apple" to listOf("apple", "iphone", "ipad", "macbook", "airpods"),
        "Samsung" to listOf("samsung", "galaxy"),
        "Xiaomi" to listOf("xiaomi", "redmi", "poco", "mi"),
        "Motorola" to listOf("motorola", "moto"),
        "Huawei" to listOf("huawei"), "Honor" to listOf("honor"), "Lenovo" to listOf("lenovo"), "LG" to listOf("lg"),
        "Google" to listOf("google", "pixel"), "OnePlus" to listOf("oneplus"), "Oppo" to listOf("oppo"), "Vivo" to listOf("vivo"),
        "Realme" to listOf("realme"), "Tecno" to listOf("tecno"), "Infinix" to listOf("infinix"), "ZTE" to listOf("zte"),
        "Alcatel" to listOf("alcatel"), "Nokia" to listOf("nokia"), "Oukitel" to listOf("oukitel"), "Blu" to listOf("blu"),
        "Sony" to listOf("sony", "xperia"), "Asus" to listOf("asus"), "HP" to listOf("hp"), "Dell" to listOf("dell"),
    )

    fun of(device: String): String {
        val words = PickSearch.fold(device).split(' ', '-', '/', '(', ')').filter { it.isNotBlank() }
        if (words.isEmpty()) return OTHER
        known.firstOrNull { (_, keys) -> words.first() in keys }?.let { return it.first }
        return known.firstOrNull { (_, keys) -> words.take(2).any { it in keys && it.length > 2 } }?.first ?: OTHER
    }
}
