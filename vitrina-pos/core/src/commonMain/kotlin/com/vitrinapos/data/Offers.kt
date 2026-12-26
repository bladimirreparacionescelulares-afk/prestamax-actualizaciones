package com.vitrinapos.data

import com.vitrinapos.db.Product
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable

/** La oferta de un producto en su ficha: el precio de oferta (0 = sin oferta) y el último día ("2026-12-31"; vacío = sin fecha). */
@Serializable
data class OfferInfo(val price: Long = 0, val until: String = "")

/**
 * El descuento de un producto en su ficha: el por ciento entero ([pct] 10 = 10 %; 0 = sin descuento, de 1 a
 * [Offers.MAX_PCT]) y el último día ("2026-12-31"; vacío = sin fecha, se queda hasta que lo quiten). Nunca junto con la oferta.
 */
@Serializable
data class DiscountInfo(val pct: Int = 0, val until: String = "")

/** Poner descuento a varios: los que lo reciben, los que tienen oferta ahora (se les quita) y los que quedarían debajo del costo (no se les pone). */
data class DiscountPlan(val apply: List<Product>, val withOffer: List<Product>, val belowCost: List<Product>)

/**
 * Rebajas del precio: ofertas y descuentos (precio de antes tachado). La oferta es un precio fijo (casi siempre por unos
 * días); el descuento, un por ciento que se queda hasta que lo quiten y se calcula solo si cambia el precio. Un producto
 * tiene uno u otro, nunca los dos (al guardar uno se borra el otro; si por algo llegaran los dos, manda la oferta).
 * Mientras vale (sin fecha, o hoy es ese día o antes), el precio de venta es el rebajado en todo lo que vende (carrito,
 * cantidad rápida, báscula, TV, etiquetas y listas). Al pasar el día vuelve solo al precio normal: se calcula con el
 * reloj, no hace falta ningún trabajo que lo quite. Las presentaciones (funda, caja) siguen con su precio; la rebaja es
 * del precio por unidad. Este es el único cálculo: todo lo que vende usa [effectivePrice] y [listPrice].
 */
object Offers {
    /** El descuento más alto que se puede poner (90 %). */
    const val MAX_PCT = 90

    /** Los atajos del descuento en la ficha y en "Poner descuento". */
    val QUICK_PCTS = listOf(5, 10, 15, 20, 25)

    /** ¿Tiene una rebaja (oferta o descuento) que vale ahora? */
    fun active(p: Product, now: Long = Time.now()): Boolean = offerActive(p, now) || discountActive(p, now)

    /** ¿Tiene una oferta (precio fijo) que vale ahora? */
    fun offerActive(p: Product, now: Long = Time.now()): Boolean = activeFor(p.price, p.offerPrice, p.offerUntil, now)

    /** ¿Tiene un descuento (por ciento) que vale ahora? Si también tiene oferta, manda la oferta. */
    fun discountActive(p: Product, now: Long = Time.now()): Boolean =
        !offerActive(p, now) && discountActiveFor(p.price, p.discountPct.toInt(), p.discountUntil, now)

    fun activeFor(price: Long, offerPrice: Long, until: String, now: Long = Time.now()): Boolean {
        if (offerPrice <= 0 || offerPrice >= price) return false
        return dayOk(until, now)
    }

    fun discountActiveFor(price: Long, pct: Int, until: String, now: Long = Time.now()): Boolean {
        if (price <= 0 || pct !in 1..MAX_PCT || discounted(price, pct) <= 0) return false
        return dayOk(until, now)
    }

    /** Sin fecha vale siempre; con fecha, hasta ese día incluido. Una fecha que no se entiende no vale. */
    private fun dayOk(until: String, now: Long): Boolean {
        val last = day(until) ?: return until.isBlank()
        return Time.local(now).date <= last
    }

    /**
     * Lo que se rebaja con [pct] por ciento, en centavos enteros, redondeado hacia arriba: así el cliente recibe por lo
     * menos el por ciento que dice el letrero (nunca promete de más). 500.00 con 10 % = 50.00; 199.99 con 15 % = 30.00.
     */
    fun cut(price: Long, pct: Int): Long = if (price <= 0 || pct <= 0) 0 else (price * pct.coerceAtMost(100) + 99) / 100

    /** El precio con [pct] por ciento de descuento. */
    fun discounted(price: Long, pct: Int): Long = price - cut(price, pct)

    /** El precio de venta por unidad ahora: el de la oferta o el del descuento mientras vale, si no el normal. */
    fun effectivePrice(p: Product, now: Long = Time.now()): Long = when {
        offerActive(p, now) -> p.offerPrice
        discountActive(p, now) -> discounted(p.price, p.discountPct.toInt())
        else -> p.price
    }

    /** El precio normal cuando se vende rebajado (para tacharlo y para el ticket); 0 = sin rebaja. */
    fun listPrice(p: Product, now: Long = Time.now()): Long = if (active(p, now)) p.price else 0

    /** El por ciento del descuento que vale ahora (0 = sin descuento, o es una oferta). Va en la línea para el ticket. */
    fun discountPctNow(p: Product, now: Long = Time.now()): Int = if (discountActive(p, now)) p.discountPct.toInt() else 0

    /** El por ciento que se muestra en el letrero: el del descuento, o cuánto ahorra con la oferta (sin redondear hacia arriba). */
    fun shownPct(p: Product, now: Long = Time.now()): Int = when {
        offerActive(p, now) -> pct(p.price, p.offerPrice)
        discountActive(p, now) -> p.discountPct.toInt()
        else -> 0
    }

    /** El letrero del producto: "Oferta −17 %" o, con descuento, "−10 %". Vacío sin rebaja. */
    fun badge(p: Product, now: Long = Time.now()): String = when {
        offerActive(p, now) -> "Oferta −${pct(p.price, p.offerPrice)} %"
        discountActive(p, now) -> "−${p.discountPct} %"
        else -> ""
    }

    /** Cuánto ahorra el cliente, en por ciento entero sin redondear hacia arriba (200 → 165 = 17 %; nunca promete de más). */
    fun pct(price: Long, offer: Long): Int = if (price <= 0 || offer <= 0 || offer >= price) 0 else ((price - offer) * 100 / price).toInt()

    fun day(text: String): LocalDate? = text.trim().takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /** El día en que vuelve al precio normal (el siguiente al último día de la oferta). */
    fun backOn(until: String): LocalDate? = day(until)?.plus(1, DateTimeUnit.DAY)

    /** Lo que se escribe en la ficha: "31/12/2026" (también "31/12/26"). Null si no es una fecha. */
    fun parseInput(text: String): LocalDate? {
        val parts = text.trim().split('/', '-', '.').map { it.trim() }
        if (parts.size != 3 || parts.any { p -> p.isEmpty() || p.any { !it.isDigit() } }) return null
        val y = parts[2].toInt().let { if (it < 100) 2000 + it else it }
        return runCatching { LocalDate(y, parts[1].toInt(), parts[0].toInt()) }.getOrNull()
    }

    /** "31/12/2026" para el campo de la ficha. */
    fun input(d: LocalDate): String = "${d.dayOfMonth.toString().padStart(2, '0')}/${d.monthNumber.toString().padStart(2, '0')}/${d.year}"

    private val months = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")

    /** "31 dic 2026". */
    fun dayText(d: LocalDate, year: Boolean = true): String = "${d.dayOfMonth} ${months[d.monthNumber - 1]}" + if (year) " ${d.year}" else ""

    /**
     * Lo que se revisa al guardar: la oferta va por debajo del precio normal y la fecha es válida. Devuelve el problema o null.
     */
    fun problem(price: Long, o: OfferInfo): String? = when {
        o.price < 0 -> "El precio de oferta no puede ser negativo"
        o.price > 0 && o.price >= price -> "El precio de oferta debe ser menor que el precio normal"
        o.until.isNotBlank() && day(o.until) == null -> "La fecha de la oferta no es válida"
        else -> null
    }

    /** Lo que se revisa al guardar un descuento: de 1 a 90 % y la fecha válida. Devuelve el problema o null. */
    fun discountProblem(price: Long, d: DiscountInfo): String? = when {
        d.pct < 0 || d.pct > MAX_PCT -> "El descuento va de 1 a $MAX_PCT %"
        d.pct > 0 && discounted(price, d.pct) <= 0 -> "Con ese descuento el precio queda en cero"
        d.until.isNotBlank() && day(d.until) == null -> "La fecha del descuento no es válida"
        else -> null
    }

    /** ¿Con este precio de venta se vende debajo del costo? (sin costo anotado, no se sabe: no avisa). */
    fun belowCost(sellAt: Long, cost: Long): Boolean = cost > 0 && sellAt in 1 until cost

    /** El aviso amarillo de la ficha: "⚠ Ojo: con 45 % se vendería a RD$275.00, debajo del costo (RD$300.00)." */
    fun belowCostText(sellAt: Long, cost: Long, sym: String, pct: Int? = null): String =
        "⚠ Ojo: ${if (pct != null) "con $pct %" else "con la oferta"} se vendería a ${Money.format(sellAt, sym)}, debajo del costo (${Money.format(cost, sym)})."

    /**
     * La línea verde del descuento en la ficha: "Se vende a RD$450.00 (antes RD$500.00 tachado) · ganancia RD$150.00. Si
     * cambias el precio, el 10 % se calcula solo." Sin [cost] (no lo puede ver) no dice la ganancia. Null sin descuento válido.
     */
    fun discountSummary(price: Long, d: DiscountInfo, cost: Long?, sym: String): String? {
        if (discountProblem(price, d) != null || d.pct <= 0 || price <= 0) return null
        val sell = discounted(price, d.pct)
        val profit = cost?.takeIf { it > 0 }?.let { " · ganancia ${Money.format(sell - it, sym)}" } ?: ""
        val back = backOn(d.until)?.let { " Vuelve a ${Money.whole(price, sym)} el ${dayText(it, year = false)}." } ?: ""
        return "Se vende a ${Money.format(sell, sym)} (antes ${Money.format(price, sym)} tachado)$profit. Si cambias el precio, el ${d.pct} % se calcula solo.$back"
    }

    /**
     * Poner [pct] por ciento a varios productos: los que tienen oferta ahora la pierden (queda el descuento) y los que
     * quedarían debajo del costo no se tocan. Con [pct] = 0 ("Quitar descuento"): los que tienen descuento guardado.
     * Los que no tienen precio no cuentan.
     */
    fun plan(products: List<Product>, pct: Int, now: Long = Time.now()): DiscountPlan {
        val priced = products.filter { it.price > 0 }
        if (pct <= 0) return DiscountPlan(priced.filter { it.discountPct > 0 }, emptyList(), emptyList())
        val below = priced.filter { belowCost(discounted(it.price, pct), it.cost) }
        val apply = priced - below.toSet()
        return DiscountPlan(apply, apply.filter { it.offerPrice > 0 && offerActive(it, now) }, below)
    }

    /**
     * Lo que tiene que entender el principal de la red del local: uno de antes no conoce el descuento (lo perdería al
     * guardar el producto) ni "Poner descuento" a varios.
     */
    fun needsNewPrincipal(op: Op): Boolean = when (op) {
        is Op.SetProductsDiscount -> true
        is Op.SaveProduct -> (op.draft.discount?.pct ?: 0) > 0
        else -> false
    }

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para poner descuentos"

    /**
     * La línea verde de la ficha: "El cliente ahorra RD$35.00 (17 %) · vuelve a RD$200 el 1 ene". Null si no hay oferta válida.
     */
    fun summary(price: Long, o: OfferInfo, sym: String): String? {
        if (o.price <= 0 || o.price >= price) return null
        val save = "El cliente ahorra ${Money.format(price - o.price, sym)} (${pct(price, o.price)} %)"
        val back = backOn(o.until)?.let { " · vuelve a ${Money.whole(price, sym)} el ${dayText(it, year = false)}" } ?: " · hasta que la quites"
        return save + back
    }
}

/** El precio por unidad con que se vende ahora (la oferta o el descuento mientras vale). Ver [Offers.effectivePrice]. */
val Product.sellPrice: Long get() = Offers.effectivePrice(this)

/** Tiene una rebaja (oferta o descuento) que vale ahora: se vende rebajado con el precio de antes tachado. */
val Product.onOffer: Boolean get() = Offers.active(this)

/** Tiene un descuento (por ciento) que vale ahora. */
val Product.onDiscount: Boolean get() = Offers.discountActive(this)
