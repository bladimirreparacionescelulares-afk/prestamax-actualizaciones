package com.vitrinapos.data

import com.vitrinapos.db.Product
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Carnicería (66): "La compro por" y "si es una pieza para despiezar" en la ficha. null en el borrador = no se toca
 * (pantallas y equipos anteriores).
 */
@Serializable
data class MeatInfo(val buyUnit: String = "", val carcass: Boolean = false)

/** Un corte que sale de un despiece: el producto, cuánto salió en su unidad (libras) y su precio nuevo (0 = el que tiene). */
@Serializable
data class CutLine(val productId: Long, val qty: Double, val price: Long = 0)

/** Un corte de un despiece guardado: lo que salió, a cuánto se vende y el costo que le tocó (total y por libra). */
@Serializable
data class BreakdownCut(val productId: Long, val name: String, val qty: Double, val unit: String, val price: Long, val cost: Long, val unitCost: Long)

/**
 * Carnicería: comprar por kilo y vender por libra, recibir la carne cualquier día y despiezar las piezas (cerdo entero,
 * cuarto de res…) en sus cortes. El costo de los productos sigue siendo por la unidad en que se venden (como en toda la app).
 */
object Butcher {
    /** Las ganancias sugeridas sobre el costo, como en Catálogo listo y Editar en hoja. */
    val SUGGESTED = listOf(20, 30, 40)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** "La compro por" del producto: la unidad de peso en que se compra (si no se dijo, la misma en que se vende). */
    fun buyUnitOf(p: Product): String = buyUnitOf(p.unit, p.buyUnit)

    fun buyUnitOf(unit: String, buyUnit: String): String {
        val u = Scale.norm(unit)
        val b = Scale.norm(buyUnit)
        return if (Scale.isWeight(u) && Scale.isWeight(b)) b else u
    }

    /** Se compra en una unidad y se vende en otra (por kilo, por libra). */
    fun differs(unit: String, buyUnit: String): Boolean = buyUnitOf(unit, buyUnit) != Scale.norm(unit)

    /** Cuántas unidades de venta hay en una de compra: 1 kilo = 2.2046 libras. */
    fun factor(buy: String, sell: String): Double = Scale.convert(1.0, buy, sell)

    /** Lo que sale la unidad de venta: RD$420 el kilo → RD$190.51 la libra (centavos). */
    fun sellCost(buyCost: Long, buy: String, sell: String): Long = Math.round(buyCost / factor(buy, sell))

    /** Lo que cuesta la unidad de compra: RD$190.51 la libra → RD$420 el kilo (centavos). */
    fun buyCost(sellCost: Long, buy: String, sell: String): Long {
        val f = factor(buy, sell)
        val exact = Math.round(sellCost * f)
        // El costo se guarda por la unidad de venta (en centavos), así que al volver al kilo puede salir 330.01 en vez
        // del 330 que se escribió. Entre los costos por kilo que dan el mismo costo por libra, se prefiere el redondo.
        if (f <= 1.0) return exact
        val lo = Math.ceil((sellCost - 0.5) * f).toLong()
        val hi = Math.floor((sellCost + 0.5) * f).toLong()
        val same = (lo..hi).filter { sellCost(it, buy, sell) == sellCost }
        return same.firstOrNull { it % 100 == 0L } ?: same.firstOrNull { it % 10 == 0L } ?: exact
    }

    /** Lo que entra al inventario, en la unidad de venta: 10 kg → 22.05 lb (con tres decimales, como la báscula). */
    fun sellQty(buyQty: Double, buy: String, sell: String): Double = Scale.round3(Scale.convert(buyQty, buy, sell))

    /** "1 kilo = 2.2046 libras". */
    fun factorText(buy: String, sell: String): String {
        val f = factor(buy, sell)
        val n = BigDecimal(f).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        return "1 ${Scale.unitName(buy)} = $n ${Units.word(Scale.unitName(sell), f)}"
    }

    /** El precio con [pct] % de ganancia sobre el costo, en pesos enteros (centavos). */
    fun suggested(cost: Long, pct: Int): Long = Math.round(cost * (100 + pct) / 100.0 / 100.0) * 100

    /** La ganancia sobre el costo, en % (como en la ficha: costo 88, precio 110 = 25 %). null sin costo. */
    fun gainPct(cost: Long, price: Long): Int? = if (cost > 0) ((price - cost) * 100.0 / cost).toInt() else null

    /** La ganancia sugerida que da ese precio (para marcar el botón elegido); null si no es ninguna. */
    fun suggestedPct(cost: Long, price: Long): Int? = if (cost <= 0) null else SUGGESTED.firstOrNull { suggested(cost, it) == price }

    // ---------------- Despiezar ----------------

    /** Un corte para calcular: su cantidad en su unidad (libras) y su precio de venta (por esa unidad). */
    data class CutInput(val productId: Long, val name: String, val qty: Double, val unit: String, val price: Long)

    /** Un corte con el costo que le toca: el total (los centavos cuadran con la pieza) y por libra. */
    data class CutCost(val cut: CutInput, val cost: Long, val unitCost: Long) {
        val value: Long get() = Math.round(cut.qty * cut.price)
    }

    /**
     * El despiece calculado. [loss] = hueso y grasa en la unidad de la pieza; [show] = la unidad en que se ven las
     * cantidades (la de los cortes: libras); [pieceShown] y [lossShown] en esa unidad.
     */
    data class Plan(val pieceCost: Long, val weight: Double, val unit: String, val cuts: List<CutCost>, val loss: Double, val show: String) {
        val pieceShown: Double get() = Scale.convert(weight, unit, show)
        val lossShown: Double get() = Scale.convert(loss, unit, show)
        val sellableShown: Double get() = cuts.sumOf { Scale.convert(it.cut.qty, it.cut.unit, show) }
        /** Lo que vale si se vende todo. */
        val value: Long get() = cuts.sumOf { it.value }
        val gain: Long get() = value - pieceCost
        /** Vendible y merma en % del peso de la pieza (una decimal). */
        val sellablePct: Double get() = if (weight > 0) sellableShown * 100.0 / pieceShown else 0.0
        val lossPct: Double get() = if (weight > 0) (100.0 - sellablePct).coerceAtLeast(0.0) else 0.0
        /** Los cortes pesan más que la pieza (se escribió mal un peso). */
        val over: Boolean get() = loss < -0.0005
    }

    /**
     * Reparte el costo de la pieza entre los cortes según lo que vale cada uno (libras × precio): la chuleta carga más costo
     * que las patas. costo por libra del corte = costo de la pieza × precio del corte / Σ(libras × precio). Los totales van en
     * centavos y los que sobran del redondeo se dan a los de mayor fracción: la suma es exactamente el costo de la pieza.
     */
    fun plan(pieceCost: Long, weight: Double, unit: String, cuts: List<CutInput>): Plan {
        val list = cuts.filter { it.qty > 0 }
        val show = list.firstOrNull()?.unit?.let(Scale::norm)?.takeIf { Scale.isWeight(it) } ?: "lb"
        val values = list.map { BigDecimal.valueOf(it.qty).multiply(BigDecimal.valueOf(it.price.coerceAtLeast(0))) }
        // Sin precios (todo en 0) se reparte por peso.
        val weights = if (values.all { it.signum() == 0 }) list.map { BigDecimal.valueOf(Scale.convert(it.qty, it.unit, show)) } else values
        val totals = allocate(pieceCost, weights)
        val costs = list.mapIndexed { i, c -> CutCost(c, totals[i], if (c.qty > 0) Math.round(totals[i] / c.qty) else 0) }
        val loss = weight - list.sumOf { Scale.convert(it.qty, it.unit, unit) }
        return Plan(pieceCost, weight, Scale.norm(unit), costs, if (kotlin.math.abs(loss) < 1e-9) 0.0 else loss, show)
    }

    /** Reparte [total] centavos según [weights]; la suma da exacta (los centavos sobrantes, a las fracciones más grandes). */
    fun allocate(total: Long, weights: List<BigDecimal>): List<Long> {
        if (weights.isEmpty()) return emptyList()
        val sum = weights.fold(BigDecimal.ZERO, BigDecimal::add)
        if (sum.signum() <= 0) return List(weights.size) { i -> if (i == 0) total else 0L }
        val exact = weights.map { BigDecimal.valueOf(total).multiply(it).divide(sum, 12, RoundingMode.HALF_UP) }
        val floors = exact.map { it.setScale(0, RoundingMode.FLOOR).toLong() }.toMutableList()
        var left = total - floors.sum()
        val order = exact.indices.sortedWith(compareByDescending<Int> { exact[it].subtract(BigDecimal.valueOf(floors[it])) }.thenBy { it })
        var k = 0
        while (left > 0 && order.isNotEmpty()) { floors[order[k % order.size]]++; left--; k++ }
        return floors
    }

    /** El costo promedio después de que entra [qty] con su costo total [total] (como una compra, pero sin perder centavos). */
    fun averageTotal(oldStock: Double, oldCost: Long, qty: Double, total: Long): Long {
        val old = oldStock.coerceAtLeast(0.0)
        if (qty <= 0) return oldCost
        if (oldCost <= 0 || old <= 0) return Math.round(total / qty)
        return Math.round((old * oldCost + total) / (old + qty))
    }

    fun encodeCuts(list: List<BreakdownCut>): String = json.encodeToString(ListSerializer(BreakdownCut.serializer()), list)

    fun cutsOf(text: String): List<BreakdownCut> = runCatching { json.decodeFromString(ListSerializer(BreakdownCut.serializer()), text) }.getOrDefault(emptyList())

    /**
     * "Como la última vez": los cortes de un despiece anterior, en la misma proporción para lo que se despieza ahora
     * (80 kg la vez pasada con 40 lb de chuleta → 90 kg ahora, 45 lb). Con una decimal: solo se ajusta.
     */
    fun prefill(last: com.vitrinapos.db.Breakdown, weight: Double, unit: String): List<Pair<BreakdownCut, Double>> {
        val before = Scale.convert(last.weight, last.unit, unit)
        if (before <= 0 || weight <= 0) return emptyList()
        val ratio = weight / before
        return cutsOf(last.cuts).map { c -> c to Math.round(c.qty * ratio * 10) / 10.0 }
    }

    /** Lo que rinde cada corte de un despiece guardado, en % del peso de la pieza. */
    fun yields(b: com.vitrinapos.db.Breakdown): List<Pair<BreakdownCut, Double>> {
        val shown = cutsOf(b.cuts)
        return shown.map { c -> c to (if (b.weight > 0) Scale.convert(c.qty, c.unit, b.unit) * 100.0 / b.weight else 0.0) }
    }

    /** Los productos que son piezas para despiezar y tienen existencia (los que quedan por despiezar). */
    fun pending(products: List<Product>): List<Product> =
        products.filter { it.active == 1L && it.carcass == 1L && it.trackStock == 1L && it.stock > 0.0005 }

    /** Productos que se reciben como carne: los que se venden por peso y las piezas para despiezar. */
    fun meats(products: List<Product>): List<Product> =
        products.filter { it.active == 1L && it.isService == 0L && it.trackStock == 1L && (it.carcass == 1L || Scale.isWeight(it.unit)) }

    /** Los cortes que pueden salir de una pieza: lo que se vende por peso (no la pieza misma). */
    fun cutsFor(piece: Product, products: List<Product>): List<Product> =
        products.filter { it.active == 1L && it.id != piece.id && it.isService == 0L && it.trackStock == 1L && Scale.isWeight(it.unit) }

    /**
     * Si "Recibir carne" sale en Inventario: con permiso de compras, en los negocios que pesan (como la tarjeta Báscula) y
     * tienen productos por peso, o si ya hay piezas para despiezar o un área de carnicería.
     */
    fun shown(scaleShown: Boolean, products: List<Product>, areaNames: List<String>): Boolean =
        products.any { it.active == 1L && it.carcass == 1L } ||
            areaNames.any { PickSearch.fold(it).contains("carn") } ||
            (scaleShown && products.any { it.active == 1L && Scale.isWeight(it.unit) && it.isService == 0L })

    /** Las piezas que quedan por despiezar: "Quedan 2 piezas por despiezar". */
    fun pendingText(n: Int): String = if (n == 1) "Queda 1 pieza por despiezar" else "Quedan $n piezas por despiezar"

    /**
     * Subió el precio de compra: lo de ahora contra la última entrada de ese producto (por la unidad de compra). Devuelve
     * el costo de antes (centavos por unidad de compra) si ahora es más caro.
     */
    fun rose(previous: Long?, now: Long): Long? = previous?.takeIf { it > 0 && now > it }

    /** "Cerdo entero subió: antes RD$195 el kilo." */
    fun roseText(name: String, before: Long, unit: String, sym: String): String =
        "$name subió: antes ${Money.whole(before, sym)} el ${Scale.unitName(unit)}."

    // ---------------- Red del local ----------------

    /** Un principal de antes no entiende los despieces ni guarda "La compro por" y "Se despieza" (red nivel 14). */
    fun needsNewPrincipal(op: Op): Boolean = when (op) {
        is Op.BreakDown -> true
        is Op.SaveProduct -> op.draft.meat?.let { it.carcass || Scale.isWeight(it.buyUnit) } == true
        else -> false
    }

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para despiezar y comprar por kilo"
}
