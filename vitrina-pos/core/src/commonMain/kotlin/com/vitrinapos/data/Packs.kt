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
     * La forma más barata de cobrar [units] unidades sueltas con el precio [unitPrice] y las [deals]:
     * cuántas veces va cada oferta y cuántas unidades quedan al precio normal. Siempre lo mejor para el cliente.
     */
    fun bestSplit(units: Double, unitPrice: Long, deals: List<Pack>): Pair<List<Pair<Pack, Int>>, Double> {
        val whole = Math.floor(units + 1e-9).toInt()
        val frac = (units - whole).coerceAtLeast(0.0)
        // De mayor a menor: si dos formas cuestan igual, gana la de ofertas más grandes (menos líneas en el ticket).
        val usable = deals.filter { it.deal && it.qty >= 2 && it.qty <= whole }.sortedByDescending { it.qty }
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
        return usable.indices.filter { counts[it] > 0 }.sortedByDescending { usable[it].qty }.map { usable[it] to counts[it] } to (loose + frac)
    }

    /** Lo que se cobra por [units] unidades sueltas (con las ofertas). */
    fun bestPrice(units: Double, unitPrice: Long, deals: List<Pack>): Long {
        val (d, loose) = bestSplit(units, unitPrice, deals)
        return d.sumOf { (k, n) -> k.price * n } + Math.round(loose * unitPrice)
    }

    /** "4 fundas y 45 sueltas (1,245)": la existencia con la presentación más grande. */
    fun stockText(p: Product, stock: Double = p.stock): String? {
        val big = presentations(p).maxByOrNull { it.qty } ?: return null
        if (stock < big.qty) return null
        val n = Math.floor(stock / big.qty + 1e-9).toLong()
        val rest = stock - n * big.qty
        val name = big.name.trim().lowercase().ifBlank { "paquete" }
        val plural = if (n == 1L) name else plural(name)
        return "$n $plural" + (if (rest > 1e-9) " y ${rest.fmtQty()} ${if (rest == 1.0) "suelta" else "sueltas"}" else "") + " (${stock.fmtQty()})"
    }

    private fun plural(w: String): String = when {
        w.endsWith("s") -> w
        w.last() in "aeiouáéó" -> w + "s"
        else -> w + "es"
    }
}
