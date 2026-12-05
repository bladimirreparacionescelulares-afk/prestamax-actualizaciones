package com.vitrinapos.data

import com.vitrinapos.db.Product
import kotlinx.serialization.Serializable
import kotlin.math.pow
import kotlin.math.roundToLong

/** Código de báscula y días que dura un producto que se vende por peso. */
@Serializable
data class ScaleInfo(val code: String, val days: Int)

/**
 * Etiquetas de báscula (cualquier marca): código EAN-13 de peso variable.
 * [prefijo 2 números][código del producto][peso o precio][dígito de control].
 */
object Scale {
    const val WEIGHT = "WEIGHT"
    const val PRICE = "PRICE"
    val weightUnits = listOf("lb", "kg", "oz")

    /** "Libras", "lbs", "kilo", "Kg." … → lb, kg u oz (lo demás queda igual). */
    fun norm(unit: String): String = when (unit.trim().lowercase().trimEnd('.')) {
        "lb", "lbs", "libra", "libras" -> "lb"
        "kg", "kgs", "kilo", "kilos", "kilogramo", "kilogramos" -> "kg"
        "oz", "onza", "onzas" -> "oz"
        else -> unit.trim().lowercase()
    }

    fun isWeight(unit: String) = norm(unit) in weightUnits

    fun unitName(unit: String) = when (norm(unit)) { "lb" -> "libra"; "kg" -> "kilo"; "oz" -> "onza"; else -> unit }

    /** Pasa un peso de una unidad a otra (lb, kg, oz). */
    fun convert(w: Double, from: String, to: String): Double {
        fun toLb(x: Double, u: String) = when (norm(u)) { "kg" -> x * 2.2046226218; "oz" -> x / 16.0; else -> x }
        fun fromLb(x: Double, u: String) = when (norm(u)) { "kg" -> x / 2.2046226218; "oz" -> x * 16.0; else -> x }
        return if (norm(from) == norm(to)) w else fromLb(toLb(w, from), to)
    }

    fun round3(x: Double) = (x * 1000).roundToLong() / 1000.0

    /** Dígito de control EAN-13 de los primeros 12 números. */
    fun checkDigit(d12: String): Int = (10 - d12.mapIndexed { i, c -> (c - '0') * if (i % 2 == 0) 1 else 3 }.sum() % 10) % 10

    fun prefixes(s: AppSettings): List<String> = s.scalePrefixes.split(',').map { it.trim() }.filter { it.length == 2 && it.all(Char::isDigit) }

    /** Siguiente código de báscula libre (con los ceros del largo configurado). */
    fun nextCode(products: List<Product>, len: Int): String {
        val used = products.mapNotNull { it.scaleCode.toIntOrNull() }.toSet()
        var n = 1
        while (n in used) n++
        return n.toString().padStart(len, '0')
    }

    sealed class Read {
        /** No es una etiqueta de báscula (se busca como código normal). */
        data object NotScale : Read()
        data class Bad(val message: String, val item: String = "") : Read()
        /** [weight] en la unidad del producto; [amount] lo que se cobra (con el precio de Vitrina o el de la etiqueta). */
        data class Ok(val product: Product, val weight: Double, val amount: Long, val fromPrice: Boolean, val item: String, val value: String, val line: CartLine) : Read()
    }

    /** Lee un código escaneado según los ajustes. Nunca adivina: si algo no cuadra, lo dice. */
    fun read(code: String, s: AppSettings, products: List<Product>): Read {
        val c = code.trim()
        if (c.length != 13 || c.any { !it.isDigit() } || c.take(2) !in prefixes(s)) return Read.NotScale
        if (checkDigit(c.take(12)) != c[12] - '0') return Read.Bad("El código de la etiqueta está dañado o se leyó mal. Escanéalo de nuevo.")
        val len = s.scaleCodeLen.coerceIn(4, 6)
        val item = c.substring(2, 2 + len)
        val value = c.substring(2 + len, 12)
        val n = item.toInt()
        val p = products.firstOrNull { it.active == 1L && it.scaleCode.toIntOrNull() == n && n > 0 }
            ?: return Read.Bad("El código $item no es de ningún producto. Revisa la báscula o busca el producto a mano.", item)
        val unit = if (isWeight(p.unit)) norm(p.unit) else "lb"
        val v = value.toLong()
        if (v <= 0) return Read.Bad("La etiqueta de ${p.name} no trae ${if (s.scaleMode == PRICE) "precio" else "peso"}.", item)
        return if (s.scaleMode == PRICE) {
            if (p.price <= 0) return Read.Bad("${p.name} no tiene precio en Vitrina.", item)
            val dec = s.scaleDecimals.coerceIn(0, 2)
            val total = v * 10.0.pow(2 - dec).roundToLong()
            // El cliente paga lo que dice la etiqueta; las libras salen del precio de Vitrina (para el inventario).
            val w = round3(total.toDouble() / p.price)
            if (w <= 0) return Read.Bad("La etiqueta de ${p.name} no trae peso.", item)
            val line = CartLine.of(p, 1.0).copy(name = "${p.fullName} · ${fmt3(w)} $unit", price = total, cost = (p.cost * w).roundToLong(),
                packQty = w, scale = c)
            Read.Ok(p, w, total, true, item, value, line)
        } else {
            if (p.price <= 0) return Read.Bad("${p.name} no tiene precio en Vitrina.", item)
            val dec = s.scaleDecimals.coerceIn(0, 3)
            val w = round3(convert(v / 10.0.pow(dec), s.scaleUnit, unit))
            if (w <= 0) return Read.Bad("La etiqueta de ${p.name} no trae peso.", item)
            val line = CartLine.of(p, w).copy(scale = c)
            Read.Ok(p, w, line.amount, false, item, value, line)
        }
    }

    /** 2.350 (siempre con tres decimales, como la báscula). */
    fun fmt3(x: Double): String = String.format(java.util.Locale.US, "%.3f", x)
}
