package com.vitrinapos.data

import com.vitrinapos.db.Product
import com.vitrinapos.db.Production
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * Un ingrediente de la receta: otro producto del catálogo, [qty] en [unit]. Lo que se pesa puede ir en libras, onzas o
 * kilos aunque el producto se lleve en otra de ellas (4 oz de levadura que se compra por libra); lo demás va en la unidad
 * del producto ('' = esa).
 */
@Serializable
data class RecipeLineIn(val ingredientId: Long, val qty: Double, val unit: String = "")

/**
 * Recetas y producción (79): panadería y comida preparada.
 *
 * Un producto puede no tener receta, **producirse por tandas** (pan sobao: cada tanda rinde 40 y se produce antes de
 * venderlo; producir rebaja los ingredientes y entran los panes) o **prepararse al venderlo** (sándwich: la venta rebaja
 * lo que lleva en vez de la existencia del producto). El costo del producto es el de su receta y sigue solo a los
 * ingredientes: cuando sube la harina (una compra con otro costo), sube el costo del pan.
 */
object Recipes {
    const val BATCH = "TANDAS"
    const val ON_SALE = "AL_VENDER"
    val modes = listOf("", BATCH, ON_SALE)

    // Lo que se anota en production.
    const val KIND_PRODUCE = "PRODUCCION"
    const val KIND_SALE = "VENTA"
    const val OK = "OK"
    const val VOID = "ANULADO"

    // Movimientos del kardex: lo que entra al producir y lo que se usa de cada ingrediente.
    const val MOVE_IN = "PRODUCCION"
    const val MOVE_USE = "PRODUCCION_USO"

    const val MAX_QTY = 100_000.0

    fun modeLabel(mode: String) = when (mode) { BATCH -> "Se produce por tandas"; ON_SALE -> "Se prepara al venderlo"; else -> "Sin receta" }

    // ---------------- Unidades ----------------

    /** Las unidades en que se puede escribir un ingrediente: lo que se pesa en lb, oz o kg; lo demás, la suya. */
    fun unitsFor(ingredientUnit: String): List<String> =
        if (Scale.isWeight(ingredientUnit)) listOf("lb", "oz", "kg") else listOf(Units.code(ingredientUnit))

    /** La unidad que vale para la línea (la que se escribió si sirve; si no, la del ingrediente). */
    fun lineUnit(unit: String, ingredientUnit: String): String =
        if (Scale.isWeight(ingredientUnit)) (if (Scale.isWeight(unit)) Scale.norm(unit) else Scale.norm(ingredientUnit)) else Units.code(ingredientUnit)

    /** [qty] en [unit] llevado a la unidad en que se lleva la existencia del ingrediente (4 oz → 0.25 lb). */
    fun baseQty(qty: Double, unit: String, ingredientUnit: String): Double =
        if (Scale.isWeight(ingredientUnit) && Scale.isWeight(unit)) Scale.convert(qty, unit, ingredientUnit) else qty

    /** Lo de vuelta: una cantidad en la unidad del ingrediente vista en la unidad de la línea (150 lb, 44 oz). */
    fun shownQty(base: Double, unit: String, ingredientUnit: String): Double =
        if (Scale.isWeight(ingredientUnit) && Scale.isWeight(unit)) Scale.convert(base, ingredientUnit, unit) else base

    /** "10 lb", "4 oz", "2 und", "3 fundas". */
    fun qtyText(qty: Double, unit: String): String {
        val q = Math.round(qty * 1000) / 1000.0
        return "${q.fmtQty()} ${SupplierOrders.unitWord(unit, q)}"
    }

    // ---------------- Costos ----------------

    /** Lo que necesita la cuenta de un ingrediente. */
    data class Ing(val id: Long, val name: String, val unit: String, val cost: Long, val stock: Double = 0.0, val minStock: Double = 0.0, val tracked: Boolean = true)

    fun ing(p: Product) = Ing(p.id, p.fullName, p.unit, p.cost, p.stock, p.minStock, p.trackStock == 1L)

    /** Lo que cuesta una línea (10 lb a RD$32 la libra = RD$320). */
    fun lineCost(qty: Double, unit: String, ing: Ing): Long = Math.round(baseQty(qty, unit, ing.unit) * ing.cost)

    /** El costo de la receta: cada línea, el costo fijo, la tanda completa y cada unidad. */
    data class Costing(val lines: List<Long>, val extra: Long, val batch: Long, val perUnit: Long)

    /** Lo que cuesta cada unidad: la tanda entre lo que rinde. */
    fun perUnit(batch: Long, yieldQty: Double): Long = if (yieldQty <= 0) batch else Math.round(batch / yieldQty)

    fun costing(lines: List<RecipeLineIn>, ings: Map<Long, Ing>, extraCost: Long, yieldQty: Double): Costing {
        val each = lines.map { l -> ings[l.ingredientId]?.let { lineCost(l.qty, l.unit, it) } ?: 0L }
        val batch = each.sum() + extraCost.coerceAtLeast(0)
        return Costing(each, extraCost.coerceAtLeast(0), batch, perUnit(batch, yieldQty))
    }

    /** La ganancia sobre el costo, como en el paso del precio (costo 15, precio 25 = 66 %). Null sin costo o sin precio. */
    fun gainPct(price: Long, cost: Long): Int? = if (cost <= 0 || price <= 0) null else ((price - cost) * 100.0 / cost).toInt()

    /** "pan" de "panes", "porción" de "porciones", "bizcocho" de "bizcochos" (para "cada pan"). */
    fun singular(word: String): String {
        val w = word.trim()
        if (w.isEmpty()) return "unidad"
        val last = w.substringAfterLast(' ')
        val head = w.dropLast(last.length)
        val one = when {
            last.length > 4 && last.endsWith("ones") -> last.dropLast(4) + "ón"
            last.length > 3 && last.endsWith("es") && last[last.length - 3] !in "aeiouáéíóú" -> last.dropLast(2)
            last.length > 2 && last.endsWith("s") -> last.dropLast(1)
            else -> last
        }
        return head + one
    }

    /**
     * La cuenta de abajo de la receta: "Costo por tanda RD$600 → RD$15.00 cada pan. Lo vendes a RD$25 → ganancia RD$10.00
     * (66 %). Si sube un ingrediente, el costo se actualiza solo."
     */
    fun summaryText(mode: String, c: Costing, yieldUnit: String, price: Long, sym: String): String {
        val each = singular(yieldUnit.ifBlank { "unidades" })
        val head = if (mode == BATCH) "Costo por tanda ${Money.whole(c.batch, sym)} → ${Money.format(c.perUnit, sym)} cada $each."
            else "Hacer cada uno cuesta ${Money.format(c.perUnit, sym)}."
        val gain = if (price > 0) {
            val g = price - c.perUnit
            " Lo vendes a ${Money.whole(price, sym)} → " + (if (g >= 0) "ganancia ${Money.format(g, sym)}" else "pierdes ${Money.format(-g, sym)}") +
                (gainPct(price, c.perUnit)?.takeIf { g >= 0 }?.let { " ($it %)" } ?: "") + "."
        } else ""
        val tail = if (mode == BATCH) " Si sube un ingrediente, el costo se actualiza solo." else " Al venderlo se rebaja del inventario lo que lleva."
        return head + gain + tail
    }

    // ---------------- Producir ----------------

    /**
     * Lo que se rebaja de un ingrediente: [qty] en la unidad de la línea ([unit]), [base] en la del ingrediente, lo que
     * queda después ([left] en la unidad de la línea) y si se está acabando ([low]: queda por debajo del mínimo para
     * pedir, o se acaba) o no alcanza ([short]).
     */
    data class Use(val ing: Ing, val qty: Double, val unit: String, val base: Double, val left: Double, val low: Boolean, val short: Boolean) {
        val cost: Long get() = Math.round(base * ing.cost)
    }

    /** Si con lo que queda (en la unidad del ingrediente) hay que pedir: por debajo del mínimo, o se acabó. */
    fun isLow(leftBase: Double, minStock: Double): Boolean = leftBase <= 1e-9 || (minStock > 0 && leftBase < minStock - 1e-9)

    /** Lo que se rebaja de cada ingrediente al hacer [times] (tandas, o unidades si se prepara al venderlo). */
    fun uses(lines: List<RecipeLineIn>, ings: Map<Long, Ing>, times: Double): List<Use> = lines.mapNotNull { l ->
        val ing = ings[l.ingredientId] ?: return@mapNotNull null
        val unit = lineUnit(l.unit, ing.unit)
        val base = baseQty(l.qty, unit, ing.unit) * times
        val leftBase = ing.stock - base
        Use(ing, l.qty * times, unit, base, shownQty(leftBase, unit, ing.unit), ing.tracked && isLow(leftBase, ing.minStock), ing.tracked && leftBase < -1e-9)
    }

    /** Lo que cuesta producir: los ingredientes más el costo fijo de cada tanda. */
    fun produceCost(uses: List<Use>, extraCost: Long, batches: Double): Long = uses.sumOf { it.cost } + Math.round(extraCost.coerceAtLeast(0) * batches)

    /** "⚠ Por acabarse: Mantequilla. Se agregó al pedido sugerido." (null si ninguno se está acabando). */
    fun lowText(uses: List<Use>): String? {
        val low = uses.filter { it.low }.map { it.ing.name }.distinct()
        if (low.isEmpty()) return null
        val names = if (low.size == 1) low.first() else low.dropLast(1).joinToString(", ") + " y " + low.last()
        return "⚠ Por acabarse: $names. " + if (low.size == 1) "Se agregó al pedido sugerido." else "Se agregaron al pedido sugerido."
    }

    /** "200 panes" (lo que sale). */
    fun yieldText(qty: Double, yieldUnit: String): String {
        val q = Math.round(qty * 1000) / 1000.0
        val w = yieldUnit.trim().ifBlank { "unidades" }
        return "${q.fmtQty()} " + if (q == 1.0) singular(w) else w
    }

    // ---------------- La pantalla Producción ----------------

    /** Lo de arriba de Producción: producido, vendido, sobró o merma y lo que costó lo producido (de los productos por tandas). */
    data class Day(val produced: Double, val products: Int, val sold: Double, val lost: Double, val lostMoney: Long, val cost: Long)

    fun day(rows: List<Production>, sold: Map<Long, Double>, lost: Map<Long, Pair<Double, Long>>, batchProducts: Set<Long>): Day {
        val ok = rows.filter { it.kind == KIND_PRODUCE && it.status == OK }
        return Day(
            produced = ok.sumOf { it.qty }, products = ok.map { it.productId }.distinct().size,
            sold = batchProducts.sumOf { (sold[it] ?: 0.0).coerceAtLeast(0.0) },
            lost = batchProducts.sumOf { lost[it]?.first ?: 0.0 }, lostMoney = batchProducts.sumOf { lost[it]?.second ?: 0L },
            cost = ok.sumOf { it.cost },
        )
    }

    // ---------------- Permisos, red y operaciones ----------------

    fun permissionFor(op: Op.RecipeOp): List<Permission> = when (op) {
        is Op.SaveRecipe -> listOf(Permission.CATALOG_EDIT)
        is Op.Produce, is Op.VoidProduction -> listOf(Permission.ADJUST_STOCK)
    }

    /** Algo de las recetas: el principal de la red del local debe entenderlas. */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.RecipeOp

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para guardar recetas y producir"

    /** El usuario y el equipo que pone quien recibe la operación. */
    fun stamp(op: Op.RecipeOp, name: String, deviceId: String): Op = when (op) {
        is Op.SaveRecipe -> op.copy(user = name)
        is Op.Produce -> op.copy(user = name, deviceId = deviceId)
        is Op.VoidProduction -> op.copy(user = name)
    }

    /** Las operaciones que pueden cambiar el costo de un ingrediente (después, el costo de las recetas se pone al día). */
    fun followsCost(op: Op): Boolean = op !is Op.RecordSale && op !is Op.Produce && op !is Op.VoidProduction

    internal fun apply(r: Repository, op: Op.RecipeOp, now: Long): JsonElement = with(r) {
        when (op) {
            is Op.SaveRecipe -> { saveRecipeLocal(op, now); JsonNull }
            is Op.Produce -> JsonPrimitive(produceLocal(op, deviceTime(op.at, now)))
            is Op.VoidProduction -> { voidProductionLocal(op, now); JsonNull }
        }
    }

    /** Lo que sale en la actividad. */
    internal fun describe(r: Repository, op: Op.RecipeOp): Pair<String, String>? = with(r) {
        fun name(id: Long) = db.productQueries.selectById(id).executeAsOneOrNull()?.fullName ?: "producto"
        when (op) {
            is Op.SaveRecipe -> (if (op.mode.isBlank()) "Quitó la receta de un producto" else "Cambió la receta de un producto") to
                (name(op.productId) + " · " + modeLabel(op.mode) + if (op.mode == BATCH) " · rinde ${yieldText(op.yieldQty, op.yieldUnit)}" else "")
            is Op.Produce -> db.recipeQueries.recipeOf(op.productId).executeAsOneOrNull().let { rc ->
                "Produjo" to "${name(op.productId)} · ${op.batches.fmtQty()} ${if (op.batches == 1.0) "tanda" else "tandas"}" +
                    (rc?.let { " · ${yieldText(op.batches * it.yieldQty, it.yieldUnit)}" } ?: "") + op.madeBy.trim().takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
            }
            is Op.VoidProduction -> db.recipeQueries.productionById(op.id).executeAsOneOrNull()?.let { p ->
                "Anuló una producción" to "${name(p.productId)} · ${p.qty.fmtQty()}" + op.reason.trim().takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
            }
        }
    }
}
