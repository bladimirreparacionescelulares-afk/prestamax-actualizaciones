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
    fun norm(unit: String): String = when (unit.trim().lowercase().trimEnd('.').removeSuffix("(s)").removeSuffix("(es)").trim()) {
        "lb", "lbs", "libra", "libras", "lib", "libs" -> "lb"
        "kg", "kgs", "kilo", "kilos", "kilogramo", "kilogramos", "kgr" -> "kg"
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
            // El cliente paga lo que dice la etiqueta; las libras salen del precio de Vitrina (para el inventario). En oferta,
            // la báscula imprimió con el precio de oferta (el que se le envía).
            val w = round3(total.toDouble() / p.sellPrice)
            if (w <= 0) return Read.Bad("La etiqueta de ${p.name} no trae peso.", item)
            val line = CartLine.of(p, 1.0).copy(name = "${p.fullName} · ${fmt3(w)} $unit", price = total, cost = (p.cost * w).roundToLong(),
                packQty = w, scale = c, listPrice = if (p.onOffer) (p.price * w).roundToLong() else 0)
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

    /**
     * Parece una etiqueta de báscula de cualquier marca: 13 números que empiezan con 2 (20 a 29, los códigos de uso
     * interno de la tienda) y con el dígito de control bien.
     */
    fun looksLikeLabel(code: String): Boolean {
        val c = code.trim()
        return c.length == 13 && c.all(Char::isDigit) && c[0] == '2' && checkDigit(c.take(12)) == c[12] - '0'
    }

    /**
     * Lo escaneado en la caja, con el producto que tiene ese código exacto ([exact], o null). La etiqueta de báscula va
     * primero cuando es la de ese mismo producto (su número de báscula sale en la etiqueta): pasa cuando la etiqueta se
     * guardó como su código ("Escanear y crear" o "Crear" desde Vender), y como cambia con cada peso se cobra el peso de la
     * etiqueta, nunca 1 libra. Si el código es de otro producto (un código interno de Vitrina que empieza con 20, uno de la
     * tienda), se vende ese producto como siempre.
     */
    fun readScan(code: String, s: AppSettings, products: List<Product>, exact: Product?): Read {
        if (s.scaleOn) {
            when (val r = read(code, s, products)) {
                is Read.Ok -> return if (exact == null || exact.id == r.product.id) r else Read.NotScale
                is Read.Bad -> return if (exact == null) r else Read.NotScale
                Read.NotScale -> {}
            }
        }
        // La caja no está ajustada para leer esta etiqueta: se avisa en vez de cobrar 1 libra o de crear un producto con ella.
        if (!looksLikeLabel(code)) return Read.NotScale
        val c = code.trim()
        if (exact != null) return if (codeIsLabel(exact.copy(code = c))) Read.Bad(notSetUp(s) + " Además, ${exact.name} tiene esa etiqueta guardada como su código: quítala en su ficha.") else Read.NotScale
        if (labelOwner(c, products) != null) return Read.Bad(notSetUp(s))
        return Read.NotScale
    }

    /** El producto por peso cuyo número de báscula sale en la etiqueta (con el largo de código que sea: 4, 5 o 6). */
    fun labelOwner(code: String, products: List<Product>): Product? = (5 downTo 4).plus(6).firstNotNullOfOrNull { len ->
        val n = code.substring(2, 2 + len).toIntOrNull()?.takeIf { it > 0 } ?: return@firstNotNullOfOrNull null
        products.firstOrNull { it.active == 1L && isWeight(it.unit) && it.scaleCode.toIntOrNull() == n }
    }

    private fun notSetUp(s: AppSettings) =
        if (!s.scaleOn) "Es una etiqueta de la báscula, pero la caja todavía no lee etiquetas. Enciéndelo en Báscula → Ajustes de etiquetas (o toca \"Ajustar la caja para esta báscula\" en Enviar a la báscula)."
        else "Es una etiqueta de la báscula, pero la caja no está ajustada para leerla (empieza con ${s.scalePrefixes}). Revisa Báscula → Ajustes de etiquetas."

    /**
     * El código guardado en un producto por peso es una de sus etiquetas de báscula (lleva su propio número de báscula):
     * cambia con cada peso, no sirve como código. Los códigos internos de Vitrina (20 + números al azar) no cuentan.
     */
    fun codeIsLabel(p: Product): Boolean = isWeight(p.unit) && looksLikeLabel(p.code) && labelOwner(p.code.trim(), listOf(p)) != null

    /** 2.350 (siempre con tres decimales, como la báscula). */
    fun fmt3(x: Double): String = String.format(java.util.Locale.US, "%.3f", x)
}
