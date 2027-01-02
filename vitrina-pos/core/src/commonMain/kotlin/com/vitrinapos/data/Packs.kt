package com.vitrinapos.data

import com.vitrinapos.db.Product
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Cómo se vende un producto además de por unidad (2.9a).
 * - Presentación ([deal] = false): "Funda" de 300 unidades, con su precio y su propio código de barras.
 *   Al venderla salen 300 unidades; al comprarla entran 300.
 * - Oferta por cantidad ([deal] = true): "2 por RD$5". El carrito la aplica sola cuando conviene al cliente.
 * La existencia siempre se cuenta por unidad.
 */
@Serializable
data class Pack(
    val name: String = "",
    val qty: Double,
    val price: Long,
    val code: String = "",
    val deal: Boolean = false,
) {
    /** "Funda (300)" o "2 por 5" (corto: va en el carrito, el ticket y la factura). */
    fun label(sym: String = ""): String = if (deal) "${qty.fmtQty()} por ${Money.plain(price).removeSuffix(".00")}" else "${name.ifBlank { "Paquete" }} (${qty.fmtQty()})"
}

object Packs {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val list = ListSerializer(Pack.serializer())

    fun parse(s: String): List<Pack> = if (s.isBlank()) emptyList() else runCatching { json.decodeFromString(list, s) }.getOrDefault(emptyList())
    fun encode(p: List<Pack>): String = if (p.isEmpty()) "" else json.encodeToString(list, p)

    fun of(p: Product): List<Pack> = parse(p.packs)
    fun presentations(p: Product): List<Pack> = of(p).filter { !it.deal }
    fun deals(p: Product): List<Pack> = of(p).filter { it.deal }

    /** La presentación u oferta de una línea guardada con su nombre ("Menta Halls · Funda (100)", "… · 3 por 5"). */
    fun forLine(p: Product, lineName: String): Pack? = of(p).firstOrNull { lineName.endsWith(" · " + it.label()) }

    /** Revisa lo que se escribió (antes de guardar). Devuelve el problema o null. */
    fun problem(packs: List<Pack>, price: Long): String? {
        for (k in packs) {
            if (k.qty < 2 || k.qty != Math.floor(k.qty)) return if (k.deal) "Una oferta debe ser de 2 o más unidades enteras" else "${k.name.ifBlank { "La presentación" }}: debe traer 2 o más unidades enteras"
            if (k.price <= 0) return if (k.deal) "Ponle el precio a la oferta de ${k.qty.fmtQty()}" else "Ponle el precio a ${k.name.ifBlank { "la presentación" }}"
            if (!k.deal && k.name.isBlank()) return "Ponle nombre a la presentación (por ejemplo, Funda, Caja, Fardo)"
        }
        val codes = packs.map { it.code.trim() }.filter { it.isNotEmpty() }
        if (codes.size != codes.map { it.lowercase() }.toSet().size) return "Dos presentaciones tienen el mismo código"
        if (packs.filter { it.deal }.map { it.qty }.let { it.size != it.toSet().size }) return "Hay dos ofertas de la misma cantidad"
        return null
    }

    /**
     * La forma más barata de cobrar [units] unidades sueltas con el precio [unitPrice] y las [packs]: las ofertas ("3 por 5")
     * y también las presentaciones ("Funda" de 100 a RD$145), así 100 sueltas se cobran al precio de la funda. Devuelve
     * cuántas veces va cada una y cuántas unidades quedan al precio normal. Siempre lo mejor para el cliente; si dos formas
     * cuestan igual, gana la de empaques más grandes (menos líneas en el ticket) y, a igual tamaño, la presentación.
     * La existencia no cambia: una funda saca 100 unidades, igual que 100 sueltas.
     */
    fun bestSplit(units: Double, unitPrice: Long, packs: List<Pack>): Pair<List<Pair<Pack, Int>>, Double> {
        val whole = Math.floor(units + 1e-9).toInt()
        val frac = (units - whole).coerceAtLeast(0.0)
        val usable = packs.filter { it.qty >= 2 && it.qty == Math.floor(it.qty) && it.price > 0 && it.qty <= whole }
            .sortedWith(compareByDescending<Pack> { it.qty }.thenBy { it.deal })
        if (usable.isEmpty() || whole > 200_000) return emptyList<Pair<Pack, Int>>() to units
        // Programación dinámica: costo mínimo para cada cantidad de 0 a [whole].
        val cost = LongArray(whole + 1)
        val pick = IntArray(whole + 1) { -1 }
        for (u in 1..whole) {
            cost[u] = cost[u - 1] + unitPrice
            for ((i, d) in usable.withIndex()) {
                val q = d.qty.toInt()
                if (q <= u && cost[u - q] + d.price < cost[u]) { cost[u] = cost[u - q] + d.price; pick[u] = i }
            }
        }
        val counts = IntArray(usable.size)
        var loose = 0
        var u = whole
        while (u > 0) { val i = pick[u]; if (i < 0) { loose++; u-- } else { counts[i]++; u -= usable[i].qty.toInt() } }
        return usable.indices.filter { counts[it] > 0 }.map { usable[it] to counts[it] } to (loose + frac)
    }

    /** Lo que se cobra por [units] unidades sueltas (con las ofertas y las presentaciones). */
    fun bestPrice(units: Double, unitPrice: Long, packs: List<Pack>): Long {
        val (d, loose) = bestSplit(units, unitPrice, packs)
        return d.sumOf { (k, n) -> k.price * n } + Math.round(loose * unitPrice)
    }

    /** Lo que se cobra por [units] sueltas de [p] (lo pesado, al precio por peso). */
    fun bestPrice(p: Product, units: Double): Long =
        if (Scale.isWeight(p.unit)) Math.round(units * p.sellPrice) else bestPrice(units, p.sellPrice, of(p))

    /** El carrito reparte las sueltas de [p] (tiene ofertas o presentaciones). */
    fun autoSplits(p: Product): Boolean = p.packs.isNotEmpty() && p.serialized != 1L && of(p).isNotEmpty()

    /** "funda" → "fundas", "cartón" → "cartones", "blíster" → "blísteres" (en minúscula). */
    fun nameOf(k: Pack, n: Double): String = Units.word(k.name.trim().lowercase().ifBlank { "paquete" }, n)

    /**
     * La cuenta de [n] sueltas de [p] cuando el carrito usa una presentación: "103 unidades = 1 funda (RD$145.00) +
     * 1 × (3 por RD$5.00)". null si no entra ninguna presentación (la cuenta de siempre, con las ofertas).
     */
    fun splitParts(p: Product, n: Double, sym: String): List<String>? {
        if (Scale.isWeight(p.unit)) return null
        val (split, loose) = bestSplit(n, p.sellPrice, of(p))
        if (split.none { !it.first.deal }) return null
        return split.map { (k, c) ->
            if (k.deal) "$c × (${k.qty.fmtQty()} por ${Money.format(k.price, sym)})"
            else "$c ${nameOf(k, c.toDouble())} (${Money.format(k.price * c, sym)})"
        } + (if (loose > 1e-9) listOf("${loose.fmtQty()} × ${Money.format(p.sellPrice, sym)}") else emptyList())
    }

    /**
     * En el carrito, debajo de una presentación que puso el carrito solo (100 sueltas al precio de la funda):
     * "100 unidades = 1 funda (RD$145.00)". null en las demás líneas.
     */
    fun autoNote(line: CartLine, p: Product, sym: String): String? {
        if (!line.deal || line.productId != p.id) return null
        val k = presentations(p).firstOrNull { it.qty == line.packQty && it.price == line.price } ?: return null
        return "${Units.count(line.units, p.unit)} = ${line.qty.fmtQty()} ${nameOf(k, line.qty)} (${Money.format(line.amount, sym)})"
    }

    /** Lo que se pierde en cada presentación u oferta vendida por debajo del costo ([unitCost] por unidad); null si no pierde. */
    fun lossPer(k: Pack, unitCost: Long?): Long? {
        val c = unitCost?.takeIf { it > 0 } ?: return null
        if (k.qty < 2 || k.price <= 0) return null
        val loss = Math.round(c * k.qty) - k.price
        return loss.takeIf { it > 0 }
    }

    /** "Por debajo del costo: pierdes RD$5.00 por funda" (en una oferta, "cada vez que se aplica"); null si no pierde o no hay costo. */
    fun lossText(k: Pack, unitCost: Long?, sym: String): String? = lossPer(k, unitCost)?.let {
        "Por debajo del costo: pierdes ${Money.format(it, sym)} " + if (k.deal) "cada vez que se aplica" else "por ${k.name.trim().lowercase().ifBlank { "paquete" }}"
    }

    /** "4 fundas y 45 sueltas (1245)": la existencia con la presentación más grande (null si no llega a una). */
    fun stockText(p: Product, stock: Double = p.stock): String? {
        val big = presentations(p).maxByOrNull { it.qty } ?: return null
        if (stock < big.qty) return null
        val n = Math.floor(stock / big.qty + 1e-9).toLong()
        val rest = stock - n * big.qty
        return "$n ${nameOf(big, n.toDouble())}" + (if (rest > 1e-9) " y ${rest.fmtQty()} ${if (rest == 1.0) "suelta" else "sueltas"}" else "") + " (${stock.fmtQty()})"
    }
}

object Costs {
    /**
     * El costo de una unidad después de una compra: el promedio de lo que había a su costo y lo que entra a su costo. Si el
     * costo de antes es 0 (no se escribió), no se mezcla: queda el costo de la compra (un 0 bajaría el costo de verdad).
     */
    fun average(oldStock: Double, oldCost: Long, qty: Double, unitCost: Long): Long {
        val old = oldStock.coerceAtLeast(0.0)
        if (oldCost <= 0 || old + qty <= 0) return unitCost
        return Math.round((old * oldCost + qty * unitCost) / (old + qty))
    }
}
