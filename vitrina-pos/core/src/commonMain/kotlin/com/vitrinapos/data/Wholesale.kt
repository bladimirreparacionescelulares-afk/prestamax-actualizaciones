package com.vitrinapos.data

import com.vitrinapos.db.Product
import kotlinx.serialization.Serializable

/**
 * Venta al por mayor de un producto en su ficha (85): [mode] = [Wholesale.GENERAL] (el % general de Configuración),
 * [Wholesale.FIXED] (precio fijo [price]) o [Wholesale.NONE] (no se vende por mayor). [min]: "Por mayor desde N unidades"
 * (0 = solo a clientes por mayor o con el botón "Por mayor").
 */
@Serializable
data class WholesaleInfo(val mode: Int = Wholesale.GENERAL, val price: Long = 0, val min: Double = 0.0)

/** Poner precio por mayor a varios: los que cambian y los que quedarían debajo del costo (con precio fijo no se tocan; con el % se venden a su costo). */
data class WholesalePlan(val apply: List<Product>, val belowCost: List<Product>)

/** Lo que pasó al poner precio por mayor a varios: cuántos cambiaron y los que no (precio fijo debajo del costo). */
data class WholesaleBatch(val done: Int, val skipped: List<String>)

/**
 * Venta al por mayor (85). Un solo nivel: el precio por mayor es el precio normal menos el % general (Configuración →
 * Venta al por mayor), redondeado al peso, de 5 en 5 o de 10 en 10, y nunca debajo del costo (si quedaría debajo, se vende a
 * su costo). Cada producto usa el % general (lo normal), tiene un precio fijo por mayor o no se vende por mayor; y puede
 * bajar solo desde N unidades.
 *
 * Toda la venta va por mayor cuando el cliente es "Cliente por mayor" o el cajero toca "Por mayor" en el carrito (con su
 * permiso o el PIN de un encargado). Sin eso, solo la línea que llega a "Por mayor desde N" baja. Nunca se suman rebajas:
 * la línea toma lo más bajo entre su precio de siempre (con oferta o descuento) y el de por mayor; las ofertas por cantidad
 * y las presentaciones se reparten para que el cliente pague lo menos; las promociones no se suman a una línea por mayor;
 * las ventas por mayor no ganan puntos. El público (catálogo en línea, TV, Vitrina Pedidos, etiquetas) ve siempre el precio
 * normal. Con la venta al por mayor apagada no cambia nada en ningún lado.
 *
 * Presentaciones (funda, saco, caja): bajan con el % general (redondeado y nunca debajo del costo de sus unidades), también
 * cuando el producto tiene precio fijo por mayor (el fijo es por unidad). Las de un producto que no se vende por mayor, no.
 */
object Wholesale {
    const val GENERAL = 0
    const val FIXED = 1
    const val NONE = 2

    /** Lo que guarda la línea vendida: por mayor con el % general o con su precio fijo. */
    const val GENERAL_LINE = 1
    const val FIXED_LINE = 2

    const val DEFAULT_PCT = 10
    const val MAX_PCT = 90

    /** De cuánto en cuánto se redondea (en pesos): al peso, de 5 en 5 o de 10 en 10. */
    val ROUNDS = listOf(1, 5, 10)

    /** [Op.RecordSale.wholesaleBy] cuando lo dejó el cliente por mayor (no hace falta permiso: el dueño marcó el cliente). */
    const val BY_CLIENT = "Cliente por mayor"

    data class Config(val on: Boolean = false, val pct: Int = DEFAULT_PCT, val round: Int = 1)

    fun of(s: AppSettings): Config = Config(s.wholesaleOn, s.wholesalePct.coerceIn(1, MAX_PCT), s.wholesaleRound.takeIf { it in ROUNDS } ?: 1)

    fun roundLabel(step: Int): String = when (step) { 5 -> "De 5 en 5"; 10 -> "De 10 en 10"; else -> "Al peso" }

    /** [cents] redondeado al múltiplo más cercano de [step] pesos (la mitad sube): 76.50 al peso = 77; 43 de 5 en 5 = 45. */
    fun roundTo(cents: Long, step: Int): Long {
        val unit = step.coerceAtLeast(1) * 100L
        return (cents + unit / 2) / unit * unit
    }

    /**
     * El precio normal menos [Config.pct] por ciento, redondeado; si queda debajo del costo (con costo anotado), el costo.
     * Si redondear de 5 o de 10 lo deja en cero, se redondea al peso. Null si no queda más barato que [price].
     */
    fun generalPrice(price: Long, cost: Long, c: Config): Long? {
        if (price <= 0 || c.pct <= 0) return null
        val raw = Math.round(price * (100 - c.pct.coerceIn(0, 100)) / 100.0)
        var r = roundTo(raw, c.round)
        if (r <= 0) r = roundTo(raw, 1)
        if (cost > 0 && r < cost) r = cost
        return r.takeIf { it in 1 until price }
    }

    /** ¿El % general lo dejaría debajo del costo? (entonces se vende a su costo). */
    fun generalBelowCost(price: Long, cost: Long, c: Config): Boolean {
        if (price <= 0 || cost <= 0) return false
        val raw = Math.round(price * (100 - c.pct.coerceIn(0, 100)) / 100.0)
        val r = roundTo(raw, c.round).let { if (it <= 0) roundTo(raw, 1) else it }
        return r < cost
    }

    /** El precio por mayor de una unidad según su ficha (sin comparar con la oferta). Null si no se vende por mayor. */
    fun listedUnit(p: Product, c: Config): Long? = when (p.wholesaleMode.toInt()) {
        NONE -> null
        FIXED -> p.wholesalePrice.takeIf { it > 0 } ?: generalPrice(p.price, p.cost, c)
        else -> generalPrice(p.price, p.cost, c)
    }

    /**
     * El precio por mayor de una unidad de [p] ahora: el de su ficha si es más barato que el precio con que se vende al
     * detalle (con oferta o descuento). Null = no se vende por mayor o no le conviene al cliente.
     */
    fun unitPrice(p: Product, c: Config, now: Long = Time.now()): Long? {
        if (!c.on) return null
        val w = listedUnit(p, c) ?: return null
        return w.takeIf { it in 1 until Offers.effectivePrice(p, now) }
    }

    /** Lo que guarda la línea de una unidad por mayor: precio fijo o el % general. */
    fun lineKind(p: Product): Int = if (p.wholesaleMode.toInt() == FIXED && p.wholesalePrice > 0) FIXED_LINE else GENERAL_LINE

    /** El precio por mayor de una presentación (siempre con el % general, nunca debajo del costo de sus unidades). Null si no baja. */
    fun packPrice(p: Product, k: Pack, c: Config): Long? {
        if (!c.on || k.deal || p.wholesaleMode.toInt() == NONE) return null
        return generalPrice(k.price, Math.round(p.cost * k.qty), c)
    }

    /** ¿Este producto baja a por mayor en el carrito? Con toda la venta por mayor, o al llegar a "desde N" unidades. */
    fun applies(p: Product, unitsInCart: Double, wholeSale: Boolean, c: Config): Boolean =
        c.on && p.wholesaleMode.toInt() != NONE && (wholeSale || (p.wholesaleMin > 0 && unitsInCart + 1e-9 >= p.wholesaleMin))

    /** ¿La línea la maneja el carrito? (no las tarjetas de regalo, ni lo de precio al vender, ni las promociones, ni las etiquetas de báscula). */
    private fun handled(l: CartLine): Boolean =
        l.productId != null && l.giftCode.isEmpty() && l.detail.isEmpty() && l.promo == null && (l.scale.isEmpty() || l.scale.startsWith("peso:"))

    /** Líneas sueltas del producto que el carrito reparte (como en Vender: por unidad al precio de detalle, o una oferta o presentación que puso él). */
    private fun loose(l: CartLine, p: Product, now: Long): Boolean =
        l.productId == p.id && l.serials.isEmpty() && l.giftCode.isEmpty() && l.scale.isEmpty() && (l.deal || (l.packQty == 1.0 && l.basePrice == Offers.effectivePrice(p, now)))

    /**
     * El carrito con los precios por mayor puestos o quitados: [wholeSale] = toda la venta por mayor. Cada línea toma lo más
     * bajo entre su precio de detalle y el de por mayor; las sueltas de un producto con ofertas o presentaciones se vuelven
     * a repartir para que el cliente pague lo menos. Las líneas con precio cambiado a mano quedan como están. Volver a
     * llamarlo con lo mismo da lo mismo (el carrito lo llama después de cada cambio).
     */
    fun reprice(lines: List<CartLine>, byId: Map<Long, Product>, c: Config, wholeSale: Boolean, sym: String = "", now: Long = Time.now(),
                /** Repartir las sueltas en ofertas y presentaciones (el carrito sí; la cotización y el pedido a domicilio no: allá cada línea queda como se puso). */
                regroup: Boolean = true): List<CartLine> {
        if (!c.on && lines.none { it.wholesale > 0 }) return lines
        val units = HashMap<Long, Double>()
        lines.forEach { l -> if (l.productId != null && handled(l)) units[l.productId] = (units[l.productId] ?: 0.0) + l.units }
        val out = ArrayList<CartLine>(lines.size)
        val split = HashSet<Long>()
        for (l in lines) {
            val p = l.productId?.let { byId[it] }
            if (p == null || !handled(l)) { out += l; continue }
            val on = applies(p, units[p.id] ?: 0.0, wholeSale, c)
            if (regroup && Packs.autoSplits(p) && loose(l, p, now)) {
                if (!split.add(p.id)) continue
                out += splitLoose(p, lines.filter { handled(it) && loose(it, p, now) }.sumOf { it.units }, on, c, sym, now)
                continue
            }
            out += line(l, p, on, c, now)
        }
        return if (out == lines) lines else out
    }

    /** Una línea (por unidad o una presentación que se eligió o se escaneó) a precio por mayor o de vuelta al detalle. */
    private fun line(l: CartLine, p: Product, on: Boolean, c: Config, now: Long): CartLine {
        val base = l.basePrice
        if (l.packQty == 1.0 && !l.deal) {
            if (base != Offers.effectivePrice(p, now)) return back(l, p, now)
            val w = if (on) unitPrice(p, c, now) else null
            return if (w != null) l.copy(price = w, wholesale = lineKind(p), retailPrice = base, listPrice = 0, listPct = 0) else back(l, p, now)
        }
        if (l.deal) return back(l, p, now)
        val k = Packs.presentations(p).firstOrNull { it.qty == l.packQty && it.price == base } ?: return back(l, p, now)
        val w = if (on) packPrice(p, k, c) else null
        return if (w != null) l.copy(price = w, wholesale = GENERAL_LINE, retailPrice = base) else back(l, p, now)
    }

    /** La línea de vuelta al precio de detalle (con su oferta o descuento si los tiene). */
    private fun back(l: CartLine, p: Product, now: Long): CartLine {
        if (l.wholesale == 0) return l
        val retail = l.retailPrice.takeIf { it > 0 } ?: l.price
        val unit = l.packQty == 1.0 && !l.deal && retail == Offers.effectivePrice(p, now)
        return l.copy(price = retail, wholesale = 0, retailPrice = 0,
            listPrice = if (unit) Offers.listPrice(p, now) else 0, listPct = if (unit) Offers.discountPctNow(p, now) else 0)
    }

    /** Las sueltas de [p] repartidas en la forma más barata, con los precios por mayor si [on]. */
    private fun splitLoose(p: Product, units: Double, on: Boolean, c: Config, sym: String, now: Long): List<CartLine> {
        if (units <= 1e-9) return emptyList()
        val all = Packs.of(p)
        val unitW = if (on) unitPrice(p, c, now) else null
        val priced = all.map { k -> if (on) packPrice(p, k, c)?.let { k.copy(price = it) } ?: k else k }
        val (split, loose) = Packs.bestSplit(units, unitW ?: Offers.effectivePrice(p, now), priced)
        val lines = split.map { (k, n) ->
            val orig = all[priced.indexOf(k)]
            val line = CartLine.ofPack(p, orig, n.toDouble(), sym, auto = true)
            if (k.price < orig.price) line.copy(price = k.price, wholesale = GENERAL_LINE, retailPrice = orig.price) else line
        }
        val rest = if (loose > 1e-9) CartLine.of(p, loose, now = now).let { l ->
            if (unitW != null) l.copy(price = unitW, wholesale = lineKind(p), retailPrice = l.price, listPrice = 0, listPct = 0) else l
        } else null
        return lines + listOfNotNull(rest)
    }

    /**
     * ¿Estas líneas (de un pedido o una venta guardada) se armaron con toda la venta por mayor? Sí si alguna va por mayor
     * sin haber llegado a su "desde N".
     */
    fun wholeSaleOf(lines: List<CartLine>, byId: Map<Long, Product>, c: Config): Boolean {
        if (!c.on) return false
        val units = lines.filter { it.productId != null }.groupBy { it.productId!! }.mapValues { (_, ls) -> ls.sumOf { it.units } }
        return lines.any { l ->
            val p = l.productId?.let { byId[it] } ?: return@any false
            l.wholesale > 0 && !(p.wholesaleMin > 0 && (units[p.id] ?: 0.0) + 1e-9 >= p.wholesaleMin)
        }
    }

    /** Lo que se ahorra el cliente por comprar al por mayor. */
    fun saving(lines: List<CartLine>): Long = lines.sumOf { it.wholesaleSaving }

    /** Las líneas del producto que no se vende por mayor, cuando toda la venta va por mayor ("· no se vende por mayor"). */
    fun notSold(l: CartLine, p: Product?, wholeSale: Boolean, c: Config): Boolean =
        c.on && wholeSale && p != null && l.wholesale == 0 && p.wholesaleMode.toInt() == NONE

    // ---------------- Ficha, Configuración y "Poner a varios" ----------------

    /** Cuántos usan el % general, cuántos tienen precio fijo y cuántos no se venden por mayor (de los activos con precio). */
    data class Counts(val general: Int, val fixed: Int, val none: Int)

    fun counts(products: List<Product>): Counts {
        val list = products.filter { it.active == 1L && it.price > 0 }
        return Counts(list.count { it.wholesaleMode.toInt() == GENERAL || (it.wholesaleMode.toInt() == FIXED && it.wholesalePrice <= 0) },
            list.count { it.wholesaleMode.toInt() == FIXED && it.wholesalePrice > 0 }, list.count { it.wholesaleMode.toInt() == NONE })
    }

    /** Los que con el % general quedarían debajo del costo (se venden a su costo) y los de precio fijo debajo del costo. */
    fun belowCost(products: List<Product>, c: Config): List<Product> = products.filter { p ->
        p.active == 1L && p.price > 0 && when (p.wholesaleMode.toInt()) {
            NONE -> false
            FIXED -> if (p.wholesalePrice > 0) Offers.belowCost(p.wholesalePrice, p.cost) else generalBelowCost(p.price, p.cost, c)
            else -> generalBelowCost(p.price, p.cost, c)
        }
    }

    /** "Ejemplo: un producto de RD$50 sale a RD$45 por mayor. Nunca queda por debajo del costo." */
    fun example(c: Config, sym: String): String {
        val base = 5_000L
        val w = generalPrice(base, 0, c) ?: base
        return "Ejemplo: un producto de ${Money.whole(base, sym)} sale a ${Money.whole(w, sym)} por mayor. Nunca queda por debajo del costo."
    }

    /** "842 con el % general · 15 con precio fijo · 9 no se venden por mayor". */
    fun countsText(k: Counts): String = "${k.general} con el % general · ${k.fixed} con precio fijo · ${k.none} ${if (k.none == 1) "no se vende" else "no se venden"} por mayor"

    /** "3 productos quedarían debajo del costo con 10 %: se venden a su costo." Null si ninguno. */
    fun belowCostText(n: Int, c: Config): String? = if (n <= 0) null
        else "$n ${if (n == 1) "producto quedaría" else "productos quedarían"} debajo del costo con ${c.pct} %: se ${if (n == 1) "vende" else "venden"} a su costo."

    /**
     * La línea de la ficha: "Por mayor: RD$45 (10 % menos · ganas RD$7)" y debajo "Desde 12 unidades, o a clientes por
     * mayor". Sin [cost] (no lo puede ver) no dice la ganancia.
     */
    fun summary(price: Long, cost: Long?, w: WholesaleInfo, c: Config, sym: String): Pair<String, String> {
        val who = if (w.min > 0) "Desde ${w.min.fmtQty()} ${if (w.min == 1.0) "unidad" else "unidades"}, o a clientes por mayor" else "A clientes por mayor o con el botón \"Por mayor\""
        if (w.mode == NONE) return "Por mayor: no se vende por mayor" to "Siempre a ${Money.whole(price, sym)}"
        val at = if (w.mode == FIXED && w.price > 0) w.price else generalPrice(price, cost ?: 0, c)
        if (at == null || price <= 0) return "Por mayor: igual que el precio normal" to who
        val pct = if (w.mode == FIXED && w.price > 0) Offers.pct(price, at).let { if (it > 0) "$it % menos" else "precio fijo" } else "${c.pct} % menos"
        val profit = cost?.takeIf { it > 0 }?.let { " · ganas ${Money.whole(at - it, sym)}" } ?: ""
        return "Por mayor: ${Money.whole(at, sym)} ($pct$profit)" to who
    }

    /** Lo que se revisa al guardar la ficha. Devuelve el problema o null. */
    fun problem(price: Long, w: WholesaleInfo): String? = when {
        w.mode !in GENERAL..NONE -> "Elige cómo se vende por mayor"
        w.mode == FIXED && w.price <= 0 -> "Escribe el precio fijo por mayor"
        w.mode == FIXED && price > 0 && w.price >= price -> "El precio por mayor debe ser menor que el precio normal"
        w.min < 0 -> "La cantidad \"desde\" no puede ser negativa"
        else -> null
    }

    /** "Desde N" de una presentación: cuántas hacen falta para llegar a las unidades del producto (al menos 1). */
    fun packFrom(p: Product, k: Pack): Int? = p.wholesaleMin.takeIf { it > 0 }?.let { kotlin.math.ceil(it / k.qty - 1e-9).toInt().coerceAtLeast(1) }

    /**
     * Poner precio por mayor a varios: con precio fijo, los que quedarían debajo del costo no se tocan; con el % general
     * todos cambian (los que quedarían debajo del costo se venden a su costo y se avisa). Los que no tienen precio no cuentan.
     */
    fun plan(products: List<Product>, mode: Int, price: Long, c: Config): WholesalePlan {
        val priced = products.filter { it.price > 0 }
        return when (mode) {
            FIXED -> { val below = priced.filter { Offers.belowCost(price, it.cost) || price >= it.price }; WholesalePlan(priced - below.toSet(), below) }
            NONE -> WholesalePlan(priced, emptyList())
            else -> WholesalePlan(priced, priced.filter { generalBelowCost(it.price, it.cost, c) })
        }
    }

    // ---------------- Lista de precios por mayor (PDF) ----------------

    /** Una fila de la lista: el producto (o su presentación), desde cuántos, el precio normal (tachado) y el de por mayor. */
    data class PriceRow(val name: String, val from: Int?, val normal: Long, val wholesale: Long)

    data class PriceGroup(val category: String, val rows: List<PriceRow>)

    /**
     * La lista de precios por mayor por categoría (las categorías en orden, "Otros" al final): los productos activos que se
     * venden por mayor con su precio normal y el de por mayor, y sus presentaciones. No salen los que no bajan.
     */
    fun priceList(products: List<Product>, categoryNames: Map<Long, String>, c: Config): List<PriceGroup> {
        val rows = ArrayList<Pair<String, PriceRow>>()
        for (p in products.filter { it.active == 1L && it.price > 0 && it.wholesaleMode.toInt() != NONE }.sortedBy { it.fullName.lowercase() }) {
            val cat = p.categoryId?.let { categoryNames[it] } ?: ""
            val unit = listedUnit(p, c)?.takeIf { it < p.price }
            if (unit != null) rows += cat to PriceRow(p.fullName, p.wholesaleMin.takeIf { it > 0 }?.let { kotlin.math.ceil(it - 1e-9).toInt() }, p.price, unit)
            for (k in Packs.presentations(p)) packPrice(p, k, c)?.let { w -> rows += cat to PriceRow("${p.fullName} · ${k.name.ifBlank { "Paquete" }} de ${k.qty.fmtQty()}", packFrom(p, k), k.price, w) }
        }
        return rows.groupBy({ it.first }, { it.second }).entries.sortedWith(compareBy<Map.Entry<String, List<PriceRow>>> { it.key.isBlank() }.thenBy { it.key.lowercase() })
            .map { (k, v) -> PriceGroup(k.ifBlank { "Otros" }, v) }
    }

    // ---------------- Reportes ----------------

    /** Lo vendido y la ganancia de una parte (sin ITBIS en la ganancia, como en Reportes). */
    data class Part(val sold: Long = 0, val profit: Long = 0, val sales: Int = 0)

    /** Una línea vendida con lo de su venta (para repartir el descuento, el ITBIS y lo pagado con tarjeta de regalo). */
    data class SoldLine(val saleId: Long, val saleWholesale: Boolean, val total: Long, val tax: Long, val gross: Long, val giftPaid: Long,
                        val qty: Double, val price: Long, val cost: Long, val lineWholesale: Boolean)

    /**
     * "Por detalle" y "Por mayor" en Reportes: cada línea en su parte (por mayor = la venta fue por mayor o la línea bajó
     * por la cantidad), con el descuento, el ITBIS y lo pagado con tarjetas de regalo repartidos en proporción, así las dos
     * suman lo vendido y la ganancia de Reportes.
     */
    fun split(lines: List<SoldLine>): Pair<Part, Part> {
        var dSold = 0.0; var dProfit = 0.0; var wSold = 0.0; var wProfit = 0.0
        val dSales = HashSet<Long>(); val wSales = HashSet<Long>()
        for (l in lines) {
            val amount = l.qty * l.price
            val share = if (l.gross > 0) amount / l.gross else 0.0
            val sold = (l.total - l.giftPaid) * share
            val profit = (l.total - l.tax) * share - l.qty * l.cost
            if (l.saleWholesale || l.lineWholesale) { wSold += sold; wProfit += profit; wSales += l.saleId } else { dSold += sold; dProfit += profit; dSales += l.saleId }
        }
        return Part(Math.round(dSold), Math.round(dProfit), dSales.size) to Part(Math.round(wSold), Math.round(wProfit), wSales.size)
    }

    // ---------------- Red del local ----------------

    /** Lo que un principal de antes no entiende (lo perdería): el precio por mayor del producto, el cliente por mayor y la venta por mayor. */
    fun needsNewPrincipal(op: Op): Boolean = when (op) {
        is Op.SetProductsWholesale -> true
        is Op.SaveProduct -> op.draft.wholesale?.let { it.mode != GENERAL || it.min > 0 } == true
        is Op.SaveClient -> op.wholesale == true
        is Op.RecordSale -> op.wholesale || op.lines.any { it.wholesale > 0 }
        is Op.SaveQuote -> op.wholesale || op.lines.any { it.wholesale > 0 }
        is Op.SaveDelivery -> op.wholesale || op.lines.any { it.wholesale > 0 }
        else -> false
    }

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para vender al por mayor"
}
