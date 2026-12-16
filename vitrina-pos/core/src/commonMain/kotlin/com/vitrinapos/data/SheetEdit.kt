package com.vitrinapos.data

import com.vitrinapos.db.Category
import com.vitrinapos.db.Product
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Un producto en "Editar en hoja" (18-B): solo los campos que cambian (null = no se toca). [was] trae lo que se veía en la
 * hoja de esos mismos campos: si en la nube ya es otra cosa (lo cambió otra caja), se avisa en vez de pisarlo.
 */
@Serializable
data class SheetChange(
    val id: Long,
    val name: String? = null,
    val code: String? = null,
    /** La categoría nueva (0 = sin categoría). */
    val categoryId: Long? = null,
    val cost: Long? = null,
    val price: Long? = null,
    /** La existencia contada: se guarda como ajuste, con el motivo de la hoja. */
    val stock: Double? = null,
    val minStock: Double? = null,
    /** El ITBIS nuevo: 0 = exento, 16 o 18. */
    val taxRate: Double? = null,
    val was: SheetValues? = null,
)

/** Lo que se veía en la hoja antes de cambiarlo (los mismos campos de [SheetChange]). */
@Serializable
data class SheetValues(
    val name: String? = null,
    val code: String? = null,
    val categoryId: Long? = null,
    val cost: Long? = null,
    val price: Long? = null,
    val stock: Double? = null,
    val minStock: Double? = null,
    val taxRate: Double? = null,
)

/**
 * Editar en hoja: cambiar muchos productos como en Excel. Aquí está todo lo que no es pantalla (lo usan la computadora,
 * el celular, el equipo principal y la nube): qué columna se puede editar, cómo se lee lo escrito o pegado, qué está mal,
 * los cambios de "Cambiar varios a la vez", lo que se pega de Excel, lo que cambió en otra caja y la operación que se guarda.
 *
 * Lo que se va escribiendo queda como texto en un mapa de cambios pendientes ([Key] → texto). Nada se guarda hasta "Guardar".
 */
object SheetEdit {
    enum class Col(val title: String) {
        CODE("Código"), NAME("Nombre"), CATEGORY("Categoría"), COST("Costo"), PRICE("Precio"), GAIN("Ganancia"),
        STOCK("Existencia"), MIN("Mínimo"), TAX("ITBIS"),
    }

    /** Una celda: el producto y su columna. */
    data class Key(val id: Long, val col: Col)

    /**
     * Lo que puede hacer quien edita. [cost]: ve el costo (Reportes y ganancias o Cambiar costos); [costEdit]: lo cambia
     * (permiso "Cambiar costos en la hoja"); [inventory]: el plan trae inventario (existencia y mínimo).
     */
    data class Access(val catalog: Boolean, val stock: Boolean, val cost: Boolean, val inventory: Boolean = true, val costEdit: Boolean = cost)

    /** Un valor ya leído. */
    sealed interface V {
        data class Text(val v: String) : V
        data class Money(val cents: Long) : V
        data class Qty(val q: Double) : V
        /** null = sin categoría. */
        data class Cat(val id: Long?) : V
        /** 0 = exento. */
        data class Tax(val rate: Double) : V
    }

    /** Un problema de una celda: [blocks] = no deja guardar (número mal escrito, código repetido…); si no, es "revisa". */
    data class Issue(val text: String, val blocks: Boolean)

    /** Las categorías y la tasa del negocio (para leer "Granos" o "18 %"). */
    class Ctx(categories: List<Category>, val business: Double) {
        val catName: Map<Long, String> = categories.associate { it.id to it.name }
        val catByName: Map<String, Long> = categories.associate { norm(it.name) to it.id }
    }

    /** Motivos del ajuste de existencia. */
    const val COUNT = "Conteo"
    val reasons = listOf(COUNT, "Mercancía dañada", "Corrección", "Otro")

    /** El motivo que se guarda: "Conteo" o, con Otro, lo que se escribió ("Otro" si no se escribió nada). */
    fun reason(choice: String, other: String): String = if (choice == "Otro") other.trim().ifBlank { "Otro" }.take(80) else choice

    /** Lo que sale en el kardex: "Conteo (hoja)" (junto a "Ajuste"). */
    fun moveNote(reason: String) = "${reason.trim().ifBlank { COUNT }} (hoja)"

    /** Las columnas que se ven: sin permiso de ver costos no salen Costo ni Ganancia; sin inventario en el plan, ni Existencia ni Mínimo. */
    fun columns(a: Access): List<Col> = Col.entries.filter {
        when (it) {
            Col.COST, Col.GAIN -> a.cost
            Col.STOCK, Col.MIN -> a.inventory
            else -> true
        }
    }

    fun norm(s: String) = java.text.Normalizer.normalize(s.trim().lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").replace(Regex("\\s+"), " ")

    fun isWeighed(p: Product) = Scale.isWeight(p.unit)

    /** Por qué la existencia de este producto no se cambia en la hoja (null = sí se cambia). */
    fun stockLock(p: Product): String? = when {
        p.isService == 1L -> "Es un servicio: no lleva existencia"
        p.serialized == 1L -> "Se controla por IMEI: la existencia se cambia en su ficha, unidad por unidad"
        p.variantGroup.isNotBlank() -> "Tiene variantes (talla, color…): la existencia de cada una se cambia en su ficha"
        p.trackStock != 1L -> "No lleva control de existencia (se activa en su ficha)"
        else -> null
    }

    /** Por qué esta celda no se edita (gris), o null si se edita. */
    fun lock(p: Product, col: Col, a: Access): String? = when (col) {
        Col.GAIN -> "Se calcula sola con el precio y el costo"
        Col.STOCK -> when {
            !a.inventory -> "Tu plan no trae inventario"
            !a.stock -> "No tienes permiso de inventario (ajustar existencias)"
            else -> stockLock(p)
        }
        Col.COST -> when {
            !a.cost -> "No tienes permiso para ver costos"
            !a.costEdit -> "No tienes permiso para cambiar costos (${Permission.COST_EDIT.title})"
            !a.catalog -> "No tienes permiso para editar productos"
            else -> null
        }
        Col.MIN -> if (!a.inventory) "Tu plan no trae inventario" else if (!a.catalog) "No tienes permiso para editar productos" else null
        Col.NAME -> if (!a.catalog) "No tienes permiso para editar productos"
            else if (p.variantName.isNotBlank()) "Es una variante: el nombre se cambia en su ficha" else null
        else -> if (!a.catalog) "No tienes permiso para editar productos" else null
    }

    /** Una nota de ayuda que no impide editar (por ejemplo, el precio de un producto con presentaciones). */
    fun hint(p: Product, col: Col): String? = when {
        col == Col.PRICE && Packs.presentations(p).isNotEmpty() -> "Es el precio por unidad. Las presentaciones (funda, caja…) se cambian en su ficha"
        col == Col.STOCK && isWeighed(p) && stockLock(p) == null -> "Se vende por peso: la existencia puede llevar decimales"
        else -> null
    }

    // ---------- Valores ----------

    fun taxOf(p: Product, business: Double): Double = Itbis.lineRate(p.taxable == 1L, p.taxRate, business.takeIf { it > 0 } ?: Itbis.NORMAL)

    /** El valor guardado de la celda. */
    fun original(p: Product, col: Col, ctx: Ctx): V = when (col) {
        Col.CODE -> V.Text(p.code)
        Col.NAME -> V.Text(p.name)
        Col.CATEGORY -> V.Cat(p.categoryId?.takeIf { ctx.catName.containsKey(it) })
        Col.COST -> V.Money(p.cost)
        Col.PRICE -> V.Money(p.price)
        Col.GAIN -> V.Text("")
        Col.STOCK -> V.Qty(p.stock)
        Col.MIN -> V.Qty(p.minStock)
        Col.TAX -> V.Tax(taxOf(p, ctx.business))
    }

    /** Cómo se ve un valor en la celda. */
    fun format(v: V, ctx: Ctx): String = when (v) {
        is V.Text -> v.v
        is V.Money -> com.vitrinapos.data.Money.plain(v.cents)
        is V.Qty -> v.q.fmtQty()
        is V.Cat -> v.id?.let { ctx.catName[it] } ?: "Sin categoría"
        is V.Tax -> Itbis.label(v.rate)
    }

    /** El texto que se edita (al empezar a escribir con F2 o doble clic). */
    fun editText(v: V, ctx: Ctx): String = when (v) {
        is V.Money -> com.vitrinapos.data.Money.toInput(v.cents).ifEmpty { "0" }
        is V.Cat -> v.id?.let { ctx.catName[it] } ?: ""
        else -> format(v, ctx)
    }

    /** Un número como lo escribe la gente o lo pega Excel: "RD$ 1,200.50", "1.200,50", "45". Null si tiene letras u otra cosa. */
    fun number(raw: String): Double? {
        val t = raw.trim().replace(Regex("(?i)rd\\$|rd|\\$|\\s| "), "")
        if (t.isEmpty() || t.any { !it.isDigit() && it != ',' && it != '.' && it != '-' }) return null
        if (t.lastIndexOf('-') > 0) return null
        return ProductImport.parseNumber(t)
    }

    /** Lee lo escrito en una celda: el valor o el problema. */
    fun parse(col: Col, raw: String, p: Product, ctx: Ctx): Pair<V?, String?> {
        val t = raw.trim()
        return when (col) {
            Col.CODE -> if (t.isEmpty()) null to "El código no puede quedar vacío" else if (t.length > 40) null to "El código es muy largo" else V.Text(t) to null
            Col.NAME -> if (t.isEmpty()) null to "El nombre no puede quedar vacío" else V.Text(t.take(120)) to null
            Col.CATEGORY -> when {
                t.isEmpty() || norm(t) == "sin categoria" -> V.Cat(null) to null
                else -> ctx.catByName[norm(t)]?.let { V.Cat(it) to null } ?: (null to "No existe la categoría \"$t\": créala primero en Categorías")
            }
            Col.COST, Col.PRICE -> {
                val n = number(t) ?: return null to "No es un número"
                val c = Math.round(n * 100)
                when {
                    c < 0 -> null to (if (col == Col.PRICE) "El precio no puede ser negativo" else "El costo no puede ser negativo")
                    col == Col.PRICE && c == 0L -> null to "El precio debe ser mayor que cero"
                    else -> V.Money(c) to null
                }
            }
            Col.STOCK, Col.MIN -> {
                val n = number(t) ?: return null to "No es un número"
                when {
                    n < 0 -> null to "No puede ser negativo"
                    !isWeighed(p) && p.unit.trim().lowercase() in unitWords && abs(n - Math.round(n)) > 1e-9 -> null to "Se cuenta por unidad: sin decimales"
                    else -> V.Qty(Scale.round3(n)) to null
                }
            }
            Col.TAX -> ProductImport.parseTax(t)?.let { (taxable, rate) ->
                V.Tax(if (!taxable) 0.0 else rate ?: ctx.business.takeIf { it > 0 } ?: Itbis.NORMAL) to null
            } ?: (null to "Escribe 18, 16 o exento")
            Col.GAIN -> null to "Se calcula sola"
        }
    }

    /** Unidades que se cuentan enteras (los pesos, metros, galones… aceptan decimales): und, funda, caja, docena… ([Units]). */
    private val unitWords = setOf("und", "unidad", "unidades", "u", "pza", "pieza", "") + (Units.countCodes - "servicio")

    /** El valor que se ve en la celda: lo pendiente (si se entiende) o lo guardado. */
    fun current(p: Product, col: Col, pending: Map<Key, String>, ctx: Ctx): V {
        val raw = pending[Key(p.id, col)] ?: return original(p, col, ctx)
        return parse(col, raw, p, ctx).first ?: original(p, col, ctx)
    }

    /** Ganancia sobre el costo (como en la ficha del producto y en Catálogo listo): (precio − costo) / costo. Null sin costo o sin precio. */
    fun gainPct(price: Long, cost: Long): Double? = if (price <= 0 || cost <= 0) null else (price - cost) * 100.0 / cost

    fun gainText(price: Long, cost: Long): String = gainPct(price, cost)?.let { "%.1f %%".format(it).replace("-", "−") } ?: "—"

    /**
     * Pone lo escrito en [pending]: si es igual a lo guardado, quita el cambio (la celda deja de estar amarilla).
     * Devuelve el mapa nuevo.
     */
    fun put(pending: Map<Key, String>, p: Product, col: Col, raw: String, ctx: Ctx): Map<Key, String> {
        val k = Key(p.id, col)
        val v = parse(col, raw, p, ctx).first
        return if (v != null && same(v, original(p, col, ctx))) pending - k else pending + (k to raw.trim())
    }

    fun same(a: V, b: V): Boolean = when {
        a is V.Qty && b is V.Qty -> abs(a.q - b.q) < 1e-9
        a is V.Tax && b is V.Tax -> abs(a.rate - b.rate) < 1e-9
        else -> a == b
    }

    // ---------- Problemas ----------

    /** Códigos que ya usa cada producto (código, códigos alternos y los de sus presentaciones), en minúsculas. */
    fun codeOwners(products: Collection<Product>): Map<String, Long> {
        val m = HashMap<String, Long>()
        for (p in products) {
            if (p.active != 1L) continue
            p.altCodes.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.forEach { m.putIfAbsent(it, p.id) }
            Packs.presentations(p).map { it.code.trim().lowercase() }.filter { it.isNotEmpty() }.forEach { m.putIfAbsent(it, p.id) }
        }
        for (p in products) if (p.active == 1L && p.code.isNotBlank()) m[p.code.trim().lowercase()] = p.id
        return m
    }

    /**
     * Los problemas de los cambios pendientes: números mal escritos, códigos repetidos, categorías que no existen (no dejan
     * guardar) y precios por debajo del costo (se avisan: "revisa"). [seeCost] = false no revisa el costo (no se ve).
     */
    fun issues(products: Map<Long, Product>, pending: Map<Key, String>, ctx: Ctx, owners: Map<String, Long>, seeCost: Boolean = true): Map<Key, Issue> {
        val out = HashMap<Key, Issue>()
        val newCodes = HashMap<String, MutableList<Long>>()
        for ((k, raw) in pending) {
            val p = products[k.id] ?: continue
            val (v, err) = parse(k.col, raw, p, ctx)
            if (err != null) { out[k] = Issue(err, true); continue }
            if (k.col == Col.CODE && v is V.Text) newCodes.getOrPut(v.v.lowercase()) { mutableListOf() } += p.id
        }
        // Códigos: de otro producto (que no lo esté cambiando por otro) o repetidos en la misma hoja.
        val leaving = pending.filterKeys { it.col == Col.CODE }.keys.mapNotNull { k -> products[k.id]?.code?.trim()?.lowercase() }.toSet()
        for ((code, ids) in newCodes) {
            val owner = owners[code]
            for (id in ids) {
                val k = Key(id, Col.CODE)
                when {
                    ids.size > 1 -> out[k] = Issue("Código repetido en la hoja", true)
                    owner != null && owner != id && !(code in leaving && products[owner]?.code?.trim()?.lowercase() == code && pending.containsKey(Key(owner, Col.CODE))) ->
                        out[k] = Issue("Ese código ya lo tiene \"${products[owner]?.fullName ?: "otro producto"}\"", true)
                }
            }
        }
        if (seeCost) {
            val touched = pending.keys.filter { it.col == Col.PRICE || it.col == Col.COST }.map { it.id }.toSet()
            for (id in touched) {
                val p = products[id] ?: continue
                val k = Key(id, Col.PRICE)
                if (out.containsKey(k) || out.containsKey(Key(id, Col.COST))) continue
                val price = (current(p, Col.PRICE, pending, ctx) as V.Money).cents
                val cost = (current(p, Col.COST, pending, ctx) as V.Money).cents
                if (cost > 0 && price < cost) out[k] = Issue("Precio por debajo del costo: vendes a ${com.vitrinapos.data.Money.plain(price)} y te cuesta ${com.vitrinapos.data.Money.plain(cost)}", false)
            }
        }
        return out
    }

    /** Lo que se cambia en un producto, para el resumen: "5 precios", "1 costo", "3 existencias" y lo demás. */
    data class Summary(val prices: Int, val costs: Int, val stocks: Int, val others: Int, val products: Int) {
        val total get() = prices + costs + stocks + others
    }

    fun summary(pending: Map<Key, String>): Summary = Summary(
        prices = pending.keys.count { it.col == Col.PRICE }, costs = pending.keys.count { it.col == Col.COST },
        stocks = pending.keys.count { it.col == Col.STOCK }, others = pending.keys.count { it.col !in setOf(Col.PRICE, Col.COST, Col.STOCK) },
        products = pending.keys.map { it.id }.toSet().size,
    )

    // ---------- Guardar ----------

    /**
     * La operación que se guarda: un [SheetChange] por producto con sus campos nuevos y lo que se veía ([base]: el producto
     * como estaba al cargar la hoja). Lo que no se entiende no entra (la pantalla no deja guardar con problemas).
     */
    fun changes(base: Map<Long, Product>, pending: Map<Key, String>, ctx: Ctx): List<SheetChange> =
        pending.entries.groupBy { it.key.id }.mapNotNull { (id, cells) ->
            val p = base[id] ?: return@mapNotNull null
            var c = SheetChange(id)
            var w = SheetValues()
            for ((k, raw) in cells) {
                val v = parse(k.col, raw, p, ctx).first ?: continue
                if (same(v, original(p, k.col, ctx))) continue
                when (k.col) {
                    Col.NAME -> { c = c.copy(name = (v as V.Text).v); w = w.copy(name = p.name) }
                    Col.CODE -> { c = c.copy(code = (v as V.Text).v); w = w.copy(code = p.code) }
                    Col.CATEGORY -> { c = c.copy(categoryId = (v as V.Cat).id ?: 0L); w = w.copy(categoryId = p.categoryId ?: 0L) }
                    Col.COST -> { c = c.copy(cost = (v as V.Money).cents); w = w.copy(cost = p.cost) }
                    Col.PRICE -> { c = c.copy(price = (v as V.Money).cents); w = w.copy(price = p.price) }
                    Col.STOCK -> { c = c.copy(stock = (v as V.Qty).q); w = w.copy(stock = p.stock) }
                    Col.MIN -> { c = c.copy(minStock = (v as V.Qty).q); w = w.copy(minStock = p.minStock) }
                    Col.TAX -> { c = c.copy(taxRate = (v as V.Tax).rate); w = w.copy(taxRate = taxOf(p, ctx.business)) }
                    Col.GAIN -> {}
                }
            }
            if (c == SheetChange(id)) null else c.copy(was = w)
        }.sortedBy { it.id }

    /** Un producto que cambió en otra caja mientras se editaba: el campo, lo que se veía, lo que puse y lo que hay ahora. */
    data class Conflict(val id: Long, val name: String, val col: Col, val was: String, val mine: String, val theirs: String)

    /**
     * Lo que cambió en otra caja desde que se cargó la hoja ([base] contra [now]), solo en los campos que se están cambiando.
     * La existencia no cuenta: se guarda la diferencia contada (lo vendido mientras tanto no se borra).
     * Un producto que ya no existe sale con theirs = "Lo borraron".
     */
    fun conflicts(base: Map<Long, Product>, now: Map<Long, Product>, pending: Map<Key, String>, ctx: Ctx): List<Conflict> =
        pending.entries.filter { it.key.col != Col.STOCK && it.key.col != Col.GAIN }.mapNotNull { (k, raw) ->
            val b = base[k.id] ?: return@mapNotNull null
            val n = now[k.id]
            val mine = parse(k.col, raw, b, ctx).first?.let { format(it, ctx) } ?: raw
            if (n == null || n.active != 1L) return@mapNotNull Conflict(k.id, b.fullName, k.col, format(original(b, k.col, ctx), ctx), mine, "Lo borraron")
            val was = original(b, k.col, ctx); val theirs = original(n, k.col, ctx)
            if (same(was, theirs)) null else Conflict(k.id, b.fullName, k.col, format(was, ctx), mine, format(theirs, ctx))
        }.sortedWith(compareBy({ it.name.lowercase() }, { it.col.ordinal }))

    /** Revisa en el principal o en la nube lo que llega: el motivo que se ve en la actividad, o null. */
    fun serverConflicts(c: SheetChange, p: Product, business: Double): List<String> {
        val w = c.was ?: return emptyList()
        val out = mutableListOf<String>()
        if (c.name != null && w.name != null && w.name != p.name) out += "nombre"
        if (c.code != null && w.code != null && w.code != p.code) out += "código"
        if (c.categoryId != null && w.categoryId != null && w.categoryId != (p.categoryId ?: 0L)) out += "categoría"
        if (c.cost != null && w.cost != null && w.cost != p.cost) out += "costo"
        if (c.price != null && w.price != null && w.price != p.price) out += "precio"
        if (c.minStock != null && w.minStock != null && abs(w.minStock - p.minStock) > 1e-9) out += "mínimo"
        if (c.taxRate != null && w.taxRate != null && abs(w.taxRate - taxOf(p, business)) > 1e-9) out += "ITBIS"
        return out
    }

    /** Qué permiso pide la operación: los campos del producto, la existencia y el costo (el motivo del rechazo o null). */
    fun deny(op: Op.EditProductsBatch, can: (Permission) -> Boolean): String? {
        val catalog = op.items.any { it.name != null || it.code != null || it.categoryId != null || it.price != null || it.minStock != null || it.taxRate != null || it.cost != null }
        if (catalog && !can(Permission.CATALOG_EDIT)) return "No tienes permiso para esto (${Permission.CATALOG_EDIT.title})"
        if (op.items.any { it.stock != null } && !can(Permission.ADJUST_STOCK)) return "No tienes permiso para cambiar existencias (${Permission.ADJUST_STOCK.title})"
        if (op.items.any { it.cost != null } && !can(Permission.COST_EDIT)) return "No tienes permiso para cambiar costos (${Permission.COST_EDIT.title})"
        return null
    }

    // ---------- Cambiar varios a la vez ----------

    enum class Mode(val title: String) {
        PERCENT("Subir o bajar un porcentaje"), MARGIN("Poner esta ganancia sobre el costo"), AMOUNT("Sumar o restar un monto"), SET("Poner el mismo valor a todos"),
    }

    /** Las columnas que se cambian a la vez (en este orden en la ventana). */
    val bulkCols = listOf(Col.PRICE, Col.COST, Col.STOCK, Col.MIN, Col.CATEGORY, Col.TAX)

    /**
     * El valor nuevo de un producto con "Cambiar varios": [amount] es el porcentaje (5 = +5 %, −5 = −5 %), el monto en
     * pesos o la cantidad. [round]: el dinero se redondea hacia arriba como al entrar mercancía (a peso entero; de 5 en 5
     * desde RD$100). La ganancia (solo precio) es sobre el costo, sin el ITBIS si los precios lo incluyen (como al entrar
     * mercancía). Null si a este producto no le aplica (sin costo para la ganancia, o la celda no se edita).
     */
    fun bulkValue(p: Product, col: Col, mode: Mode, amount: Double, round: Boolean, pending: Map<Key, String>, ctx: Ctx, included: Boolean): V? {
        val cur = current(p, col, pending, ctx)
        return when (cur) {
            is V.Money -> {
                val cost = if (mode == Mode.MARGIN && col == Col.PRICE) (current(p, Col.COST, pending, ctx) as V.Money).cents else 0L
                bulkMoney(cur.cents, cost, col == Col.PRICE, mode, amount, round, taxOf(p, ctx.business), included)?.let { V.Money(it) }
            }
            is V.Qty -> bulkQty(cur.q, mode, amount, decimalUnit(p.unit))?.let { V.Qty(it) }
            else -> null
        }
    }

    /**
     * El dinero nuevo con "Cambiar varios" (lo usan la hoja y la revisión de Importar): [cur] es lo que hay, [cost] el
     * costo (para la ganancia, solo en el precio). Null si no aplica (ganancia sin costo, o un precio que queda en 0).
     */
    fun bulkMoney(cur: Long, cost: Long, price: Boolean, mode: Mode, amount: Double, round: Boolean, rate: Double, included: Boolean): Long? {
        fun money(c: Double): Long = if (round) EcfEntry.roundPrice(c) else c.coerceAtLeast(0.0).roundToLong()
        val v = when (mode) {
            Mode.PERCENT -> money(cur * (1 + amount / 100.0))
            Mode.AMOUNT -> money(cur + amount * 100)
            Mode.SET -> money(amount * 100)
            Mode.MARGIN -> {
                if (!price || cost <= 0) return null
                money(EcfEntry.gross(cost * (1 + amount / 100.0), rate, included))
            }
        }
        return v.takeIf { !price || it > 0 }
    }

    /** La cantidad nueva con "Cambiar varios" ([decimals] = se vende por peso, metro…). Null con la ganancia. */
    fun bulkQty(cur: Double, mode: Mode, amount: Double, decimals: Boolean): Double? {
        fun qty(q: Double): Double { val x = q.coerceAtLeast(0.0); return if (decimals) Scale.round3(x) else Math.round(x).toDouble() }
        return when (mode) {
            Mode.PERCENT -> qty(cur * (1 + amount / 100.0))
            Mode.AMOUNT -> qty(cur + amount)
            Mode.SET -> qty(amount)
            Mode.MARGIN -> null
        }
    }

    /** ¿La unidad acepta decimales? (los pesos, metros, galones…; "und" se cuenta entera). */
    fun decimalUnit(unit: String): Boolean = Scale.isWeight(unit) || unit.trim().lowercase() !in unitWords

    /** El texto que queda en la hoja para un valor (lo que se pondría al escribirlo). */
    fun rawOf(v: V, ctx: Ctx): String = when (v) {
        is V.Money -> com.vitrinapos.data.Money.plain(v.cents)
        is V.Cat -> v.id?.let { ctx.catName[it] } ?: "Sin categoría"
        else -> format(v, ctx)
    }

    // ---------- Pegar desde Excel ----------

    /**
     * Lo que se copia en Excel o Google Sheets: celdas separadas por tabuladores y filas por saltos de línea (una celda con
     * salto de línea viene entre comillas). La línea vacía del final no cuenta.
     */
    fun clipboard(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var i = 0
        var quoted = false
        var atStart = true
        val t = text.replace("\r\n", "\n").replace('\r', '\n')
        while (i < t.length) {
            val ch = t[i]
            when {
                quoted -> if (ch == '"') {
                    if (i + 1 < t.length && t[i + 1] == '"') { cell.append('"'); i++ } else quoted = false
                } else cell.append(ch)
                ch == '"' && atStart -> { quoted = true; atStart = false }
                ch == '\t' -> { row += cell.toString(); cell.clear(); atStart = true }
                ch == '\n' -> { row += cell.toString(); cell.clear(); rows += row; row = mutableListOf(); atStart = true }
                else -> { cell.append(ch); atStart = false }
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); rows += row }
        return rows.map { r -> r.map { it.trim() } }
    }

    /**
     * Pega un bloque copiado de Excel desde la celda ([startRow], [startCol]) hacia abajo y a la derecha, sobre las filas
     * [rowIds] (en el orden en que se ven) y las columnas [cols]. Las celdas que no se editan se saltan. Devuelve el texto
     * de cada celda que se pega y cuántas se saltaron.
     */
    fun paste(grid: List<List<String>>, rowIds: List<Long>, cols: List<Col>, startRow: Int, startCol: Int, editable: (Long, Col) -> Boolean): Pair<Map<Key, String>, Int> {
        val out = LinkedHashMap<Key, String>()
        var skipped = 0
        grid.forEachIndexed { r, cells ->
            val id = rowIds.getOrNull(startRow + r) ?: return@forEachIndexed
            cells.forEachIndexed { c, raw ->
                val col = cols.getOrNull(startCol + c) ?: return@forEachIndexed
                if (!editable(id, col)) skipped++ else out[Key(id, col)] = raw
            }
        }
        return out to skipped
    }

    // ---------- Subir de Excel ----------

    /** Lo que se cargó de un archivo: los cambios (en amarillo), cuántos productos tocó y las filas que no se encontraron o no se leyeron. */
    data class Loaded(val pending: Map<Key, String>, val products: Int, val notFound: Int, val errors: Int)

    /**
     * "Subir de Excel": el archivo (el de "Bajar a Excel" o el de Exportar productos) se lee como al importar y lo que cambia
     * queda en la hoja como cambio pendiente. Nunca crea productos (para eso está Importar). [editable] dice qué celdas se
     * pueden cambiar (las demás se ignoran).
     */
    fun fromFile(rows: List<List<String>>, products: List<Product>, ctx: Ctx, pending: Map<Key, String>, editable: (Product, Col) -> Boolean): Loaded {
        if (rows.isEmpty()) return Loaded(pending, 0, 0, 0)
        val header = ProductImport.hasHeader(rows)
        val map = if (header) ProductImport.guess(rows[0]) else ProductImport.guess(ProductImport.exportHeader)
        val (byCode, byName) = ProductImport.indexes(products)
        var out = pending
        var notFound = 0; var errors = 0
        val touched = HashSet<Long>()
        for ((it, err) in ProductImport.items(rows, map, header)) {
            if (it == null || err != null) { errors++; continue }
            val p = ProductImport.match(it, products, byCode, byName) ?: run { notFound++; null } ?: continue
            fun set(col: Col, raw: String?) {
                if (raw == null || !editable(p, col)) return
                val before = out
                out = put(out, p, col, raw, ctx)
                if (out != before) touched += p.id
            }
            set(Col.PRICE, it.price?.takeIf { v -> v > 0 }?.let { v -> com.vitrinapos.data.Money.plain(v) })
            set(Col.COST, it.cost?.let { v -> com.vitrinapos.data.Money.plain(v) })
            set(Col.STOCK, it.stock?.fmtQty())
            set(Col.MIN, it.minStock?.fmtQty())
            set(Col.CATEGORY, it.category.takeIf { c -> c.isNotBlank() })
            set(Col.TAX, it.taxable?.let { t -> if (!t) "Exento" else (it.taxRate ?: ctx.business.takeIf { r -> r > 0 } ?: Itbis.NORMAL).fmtQty() })
            if (it.code.isNotBlank()) set(Col.NAME, it.name.takeIf { n -> n.isNotBlank() && n.trim() != p.fullName })
        }
        return Loaded(out, touched.size, notFound, errors)
    }

    /** "Bajar a Excel": las filas que se ven, con lo pendiente ya puesto (en el mismo formato de Exportar productos). */
    fun exportRows(rows: List<Product>, pending: Map<Key, String>, ctx: Ctx, seeCost: Boolean, stock: Boolean): List<List<String>> {
        val head = ProductImport.exportHeader
        return listOf(head) + rows.map { p ->
            fun cur(c: Col) = current(p, c, pending, ctx)
            val cat = (cur(Col.CATEGORY) as V.Cat).id
            val tax = (cur(Col.TAX) as V.Tax).rate
            val shown = p.copy(
                code = (cur(Col.CODE) as V.Text).v, name = (cur(Col.NAME) as V.Text).v, categoryId = cat,
                cost = (cur(Col.COST) as V.Money).cents, price = (cur(Col.PRICE) as V.Money).cents,
                stock = (cur(Col.STOCK) as V.Qty).q, minStock = (cur(Col.MIN) as V.Qty).q,
                taxable = if (tax > 0) 1L else 0L, taxRate = tax.takeIf { it > 0 },
            )
            val row = ProductImport.exportRow(shown, cat?.let { ctx.catName[it] }.orEmpty(), prices = true, stock = stock, packs = true, business = ctx.business)
            if (seeCost) row else row.toMutableList().also { it[3] = "" }
        }
    }
}
