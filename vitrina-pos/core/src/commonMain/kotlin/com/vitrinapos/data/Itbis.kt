package com.vitrinapos.data

import com.vitrinapos.db.Product

/**
 * ITBIS por producto: cada producto lleva la tasa normal (18 %), la reducida (16 %) o va exento.
 *
 * En la base: `taxable` = 0 es exento; `taxRate` NULL es "la tasa del negocio" (la de Ajustes, normalmente 18 %)
 * y 16 es la tasa reducida. En las ventas y cotizaciones se guarda la tasa que se usó; las viejas (NULL) usan la del negocio.
 */
object Itbis {
    const val NORMAL = 18.0
    const val REDUCED = 16.0

    /** Las tres opciones que ve el dueño. */
    /**
     * Si el tipo de negocio vende productos con tasas distintas (16 % o exentos: alimentos, medicinas). Solo ahí la ficha
     * del producto muestra las tres opciones y la guía "¿Cuál le toca?"; en los demás (celulares, ferretería, ropa...)
     * queda el 18 % con un "Cambiar" para algún caso raro. Sin tipo elegido, se muestran (como antes).
     */
    fun mixedRates(type: BusinessType?): Boolean =
        type == null || type == BusinessType.COLMADO || type == BusinessType.SUPER || type == BusinessType.PHARMACY || type == BusinessType.OTHER

    enum class Choice(val title: String, val hint: String) {
        NORMAL("18 %", "Normal"),
        REDUCED("16 %", "Tasa reducida"),
        EXEMPT("Exento", "Sin ITBIS"),
    }

    /**
     * Tasa que paga una línea. 0 si es exenta o si el negocio no cobra ITBIS (tasa 0 en Ajustes).
     * [rate] null (o 0) = la tasa del negocio.
     */
    fun lineRate(taxable: Boolean, rate: Double?, business: Double): Double =
        if (!taxable || business <= 0) 0.0 else rate?.takeIf { it > 0 } ?: business

    /** Lo que se guarda en el producto: null cuando es la misma tasa del negocio (o exento). */
    fun stored(rate: Double?, business: Double): Double? = rate?.takeIf { it > 0 && it != business }

    /** Tasa que se anota en la línea de una venta o cotización (null si es exenta o no lleva ITBIS). */
    fun used(taxable: Boolean, rate: Double?, business: Double): Double? = lineRate(taxable, rate, business).takeIf { it > 0 }

    fun choiceOf(taxable: Boolean, rate: Double?, business: Double): Choice = when {
        !taxable -> Choice.EXEMPT
        (rate?.takeIf { it > 0 } ?: business) == REDUCED -> Choice.REDUCED
        else -> Choice.NORMAL
    }

    /** taxable y la tasa (para el producto) de cada opción. */
    fun draftOf(c: Choice): Pair<Boolean, Double> = when (c) {
        Choice.NORMAL -> true to NORMAL
        Choice.REDUCED -> true to REDUCED
        Choice.EXEMPT -> false to 0.0
    }

    /** "18 %", "16 %" o "Exento". */
    fun label(rate: Double): String = if (rate <= 0) "Exento" else percentText(rate)

    /** Etiqueta corta sin espacio: "18%", "16%" o "Exento". */
    fun short(rate: Double): String = if (rate <= 0) "Exento" else rate.fmtQty() + "%"

    /** Letra del ticket: G gravado 18 %, R reducido 16 %, E exento (otra tasa: G). */
    fun letter(rate: Double): String = when {
        rate <= 0 -> "E"
        rate == REDUCED -> "R"
        else -> "G"
    }

    /** ¿Las líneas llevan más de una tasa (contando el exento como una)? */
    fun mixed(rates: Collection<Double>): Boolean = rates.toSet().size > 1
}

/** Tasa de ITBIS de un producto según la del negocio (0 = exento). */
fun Product.itbisRate(business: Double): Double = Itbis.lineRate(taxable == 1L, taxRate, business)
