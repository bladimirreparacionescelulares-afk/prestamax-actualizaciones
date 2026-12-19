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
 * Ofertas (precio de antes tachado). Mientras la oferta está vigente (sin fecha, o hoy es ese día o antes), el precio de
 * venta es el de la oferta en todo lo que vende (carrito, cantidad rápida, báscula, TV, etiquetas y listas). Al pasar el
 * día vuelve sola al precio normal: se calcula con el reloj, no hace falta ningún trabajo que la quite.
 * Las presentaciones (funda, caja) siguen con su precio; la oferta es del precio por unidad.
 */
object Offers {
    /** ¿Tiene una oferta guardada que vale ahora? */
    fun active(p: Product, now: Long = Time.now()): Boolean = activeFor(p.price, p.offerPrice, p.offerUntil, now)

    fun activeFor(price: Long, offerPrice: Long, until: String, now: Long = Time.now()): Boolean {
        if (offerPrice <= 0 || offerPrice >= price) return false
        val last = day(until) ?: return until.isBlank()
        return Time.local(now).date <= last
    }

    /** El precio de venta por unidad ahora: el de la oferta mientras vale, si no el normal. */
    fun effectivePrice(p: Product, now: Long = Time.now()): Long = if (active(p, now)) p.offerPrice else p.price

    /** El precio normal cuando se vende en oferta (para tacharlo y para el "Antes" del ticket); 0 = sin oferta. */
    fun listPrice(p: Product, now: Long = Time.now()): Long = if (active(p, now)) p.price else 0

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

/** El precio por unidad con que se vende ahora (la oferta mientras vale). Ver [Offers.effectivePrice]. */
val Product.sellPrice: Long get() = Offers.effectivePrice(this)

/** Tiene una oferta que vale ahora. */
val Product.onOffer: Boolean get() = Offers.active(this)
