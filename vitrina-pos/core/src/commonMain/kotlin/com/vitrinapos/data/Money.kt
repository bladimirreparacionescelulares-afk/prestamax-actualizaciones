package com.vitrinapos.data

import kotlin.math.abs
import kotlin.math.roundToLong

/** Todo el dinero se guarda en centavos (Long) para evitar errores de redondeo. */
object Money {
    /** Corto para gráficas: 35000.00 → "35k", 2800.00 → "2.8k", 950.00 → "950". */
    fun short(cents: Long): String {
        val v = cents / 100.0
        return when {
            v >= 1_000_000 -> "%.1fM".format(v / 1_000_000).replace(".0M", "M")
            v >= 10_000 -> "${(v / 1000).toLong()}k"
            v >= 1_000 -> "%.1fk".format(v / 1000).replace(".0k", "k")
            else -> v.toLong().toString()
        }
    }

    fun format(cents: Long, symbol: String = "$"): String {
        val negative = cents < 0
        val value = abs(cents)
        val whole = value / 100
        val frac = (value % 100).toInt()
        val wholeText = groupThousands(whole)
        val text = "$symbol$wholeText.${frac.toString().padStart(2, '0')}"
        return if (negative) "-$text" else text
    }

    /** Sin centavos cuando son cero: 20000 → "RD$200", 16550 → "RD$165.50". */
    fun whole(cents: Long, symbol: String = "$"): String = format(cents, symbol).let { if (cents % 100 == 0L) it.removeSuffix(".00") else it }

    /** Sin símbolo, útil para tickets y columnas. */
    fun plain(cents: Long): String = format(cents, "")

    /** Acepta "1234", "1,234.5", "1234.50" o "1234,50". Devuelve null si no es un número válido. */
    fun parse(input: String): Long? {
        var t = input.trim().replace(" ", "").replace("$", "")
        if (t.isEmpty()) return null
        val lastDot = t.lastIndexOf('.')
        val lastComma = t.lastIndexOf(',')
        t = when {
            lastDot >= 0 && lastComma >= 0 ->
                if (lastDot > lastComma) t.replace(",", "") else t.replace(".", "").replace(',', '.')
            lastComma >= 0 -> {
                val decimals = t.length - lastComma - 1
                if (t.count { it == ',' } == 1 && decimals in 1..2) t.replace(',', '.') else t.replace(",", "")
            }
            else -> t
        }
        val d = t.toDoubleOrNull() ?: return null
        if (d.isNaN() || d.isInfinite()) return null
        return (d * 100).roundToLong()
    }

    /** Texto editable a partir de centavos: 125050 -> "1250.50", 120000 -> "1200". */
    fun toInput(cents: Long): String {
        if (cents == 0L) return ""
        val whole = cents / 100
        val frac = abs(cents % 100)
        return if (frac == 0L) whole.toString() else "$whole.${frac.toString().padStart(2, '0')}"
    }

    private fun groupThousands(n: Long): String {
        val s = n.toString()
        val sb = StringBuilder()
        s.forEachIndexed { i, c ->
            if (i > 0 && (s.length - i) % 3 == 0) sb.append(',')
            sb.append(c)
        }
        return sb.toString()
    }
}

fun Double.fmtQty(): String {
    if (this == this.roundToLong().toDouble()) return this.roundToLong().toString()
    val s = ((this * 1000).roundToLong() / 1000.0).toString()
    return s.trimEnd('0').trimEnd('.')
}

fun parseQty(input: String): Double? = input.trim().replace(',', '.').toDoubleOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() }

fun percentText(rate: Double): String = rate.fmtQty() + " %"

/** Una línea vendible: venta, cotización o carrito. [rate] = tasa de ITBIS de la línea (null = la del negocio). */
data class LineInput(val qty: Double, val price: Long, val taxable: Boolean, val rate: Double? = null) {
    val amount: Long get() = (qty * price).roundToLong()
}

/**
 * Totales de un documento.
 * - gross: suma de las líneas tal como están los precios.
 * - discount: monto descontado del total.
 * - tax: impuesto (incluido en el precio o sumado aparte según [taxIncluded]).
 * - total: lo que paga el cliente.
 * - byRate: el ITBIS de cada tasa (18 → …, 16 → …); suma exactamente [tax].
 * - exempt: lo que va sin ITBIS (después del descuento).
 */
data class Totals(
    val gross: Long,
    val discount: Long,
    val tax: Long,
    val total: Long,
    val taxIncluded: Boolean,
    val byRate: Map<Double, Long> = emptyMap(),
    val exempt: Long = 0,
) {
    /** Lo que se cobra sin el ITBIS. */
    val beforeTax: Long get() = total - tax

    /** Lleva más de una tasa (o tasa y exento): se muestra el ITBIS de cada una. */
    val mixed: Boolean get() = byRate.size + (if (exempt > 0) 1 else 0) > 1

    companion object {
        val Empty = Totals(0, 0, 0, 0, true)

        fun compute(lines: List<LineInput>, discount: Long, taxRatePercent: Double, taxIncluded: Boolean): Totals {
            val gross = lines.sumOf { it.amount }
            val d = discount.coerceIn(0, gross)
            val factor = if (gross == 0L) 0.0 else (gross - d).toDouble() / gross
            // ITBIS de cada tasa, sin redondear todavía.
            val raw = LinkedHashMap<Double, Double>()
            var exempt = 0.0
            for (l in lines) {
                val rate = Itbis.lineRate(l.taxable, l.rate, taxRatePercent)
                val adj = l.amount * factor
                if (rate <= 0) { if (!l.taxable) exempt += adj; continue }
                val r = rate / 100.0
                raw[rate] = (raw[rate] ?: 0.0) + if (taxIncluded) adj - adj / (1 + r) else adj * r
            }
            // Se redondea el ITBIS de cada tasa y el total es la suma (con una sola tasa, igual que siempre;
            // con varias, igual que el comprobante electrónico, que también redondea cada tasa por separado).
            val byRate = LinkedHashMap<Double, Long>()
            raw.forEach { (k, v) -> byRate[k] = v.roundToLong() }
            val taxCents = byRate.values.sum()
            val total = if (taxIncluded) gross - d else gross - d + taxCents
            return Totals(gross, d, taxCents, total, taxIncluded, byRate.filterValues { it != 0L }, exempt.roundToLong())
        }
    }
}
