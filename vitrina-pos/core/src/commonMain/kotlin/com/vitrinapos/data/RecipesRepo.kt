package com.vitrinapos.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOne
import com.vitrinapos.db.Product
import com.vitrinapos.db.Production
import com.vitrinapos.db.ProductionUse
import com.vitrinapos.db.Recipe
import com.vitrinapos.db.RecipeLine
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

// Recetas y producción (79): lo que hace cada operación en la base de datos (dentro de la transacción), lo que hace la
// venta con lo que se prepara al venderlo y lo que leen las pantallas.

private fun Repository.productOrFail(id: Long): Product = db.productQueries.selectById(id).executeAsOneOrNull() ?: throw RuleException("Ese producto no existe")

private fun RecipeLine.input() = RecipeLineIn(ingredientId, qty, unit)

/** Los ingredientes de unas líneas, como los necesita la cuenta (con la existencia de la sucursal). */
private fun Repository.ingsOf(lines: List<RecipeLineIn>, branch: Long? = null): Map<Long, Recipes.Ing> =
    lines.map { it.ingredientId }.distinct().mapNotNull { id ->
        db.productQueries.selectById(id).executeAsOneOrNull()?.let { p -> Recipes.ing(p).copy(stock = if (branch != null) stockAt(p.id, branch) else stockAt(p.id)) }
    }.associateBy { it.id }

internal fun Repository.saveRecipeLocal(op: Op.SaveRecipe, now: Long) {
    val p = productOrFail(op.productId)
    if (op.mode !in Recipes.modes) throw RuleException("Elige cómo se hace")
    if (op.mode.isBlank()) {
        db.recipeQueries.recipeDelete(p.id)
        db.recipeQueries.linesDeleteOf(p.id)
        return
    }
    if (p.isService == 1L) throw RuleException("Un servicio no lleva receta")
    if (p.serialized == 1L) throw RuleException("Un producto con IMEI no lleva receta")
    if (op.lines.isEmpty()) throw RuleException("Agrega lo que lleva (por lo menos un ingrediente)")
    val yieldQty = if (op.mode == Recipes.BATCH) op.yieldQty else 1.0
    if (yieldQty <= 0 || yieldQty > Recipes.MAX_QTY) throw RuleException("Escribe cuánto rinde cada tanda")
    if (op.minutes !in 0..(7 * 24 * 60)) throw RuleException("Revisa el tiempo")
    if (op.extraCost < 0 || op.extraCost > 100_000_000L) throw RuleException("Revisa el costo fijo")
    val seen = HashSet<Long>()
    val clean = op.lines.mapIndexed { i, l ->
        if (l.ingredientId == p.id) throw RuleException("${p.fullName} no puede llevarse a sí mismo")
        val ing = db.productQueries.selectById(l.ingredientId).executeAsOneOrNull()?.takeIf { it.active == 1L } ?: throw RuleException("Un ingrediente ya no existe")
        if (ing.isService == 1L) throw RuleException("${ing.fullName} es un servicio: no puede ser un ingrediente")
        if (ing.serialized == 1L) throw RuleException("${ing.fullName} lleva IMEI: no puede ser un ingrediente")
        if (l.qty <= 0 || l.qty > Recipes.MAX_QTY || l.qty.isNaN()) throw RuleException("Revisa la cantidad de ${ing.fullName}")
        if (!seen.add(ing.id)) throw RuleException("${ing.fullName} está dos veces")
        // Que no se lleven uno al otro (el pan lleva masa y la masa lleva pan).
        if (usesProduct(ing.id, p.id, 0)) throw RuleException("${ing.fullName} ya lleva ${p.fullName} en su receta")
        Triple(i, l, Recipes.lineUnit(l.unit, ing.unit))
    }
    db.recipeQueries.recipeUpsert(p.id, op.mode, yieldQty, op.yieldUnit.trim().take(30), op.minutes.toLong(), op.extraName.trim().take(40),
        if (op.extraName.isBlank() && op.extraCost == 0L) 0 else op.extraCost, p.id, now, now)
    db.recipeQueries.linesDeleteOf(p.id)
    for ((i, l, unit) in clean) db.recipeQueries.lineInsert(p.id, l.ingredientId, l.qty, unit, i.toLong(), now, now)
    // Por tandas se lleva la existencia (los panes que salieron); lo que se prepara al venderlo no tiene existencia propia.
    val track = if (op.mode == Recipes.BATCH) 1L else 0L
    if (p.trackStock != track) driver.execute(null, "UPDATE product SET trackStock = ?, updatedAt = ? WHERE id = ?", 3) {
        bindLong(0, track); bindLong(1, now); bindLong(2, p.id)
    }
}

/** Si la receta de [productId] lleva [target] (también dentro de lo que lleva lo que lleva, hasta 6 niveles). */
private fun Repository.usesProduct(productId: Long, target: Long, depth: Int): Boolean {
    if (depth > 6) return false
    db.recipeQueries.recipeOf(productId).executeAsOneOrNull() ?: return false
    return db.recipeQueries.linesOf(productId).executeAsList().any { it.ingredientId == target || usesProduct(it.ingredientId, target, depth + 1) }
}

/**
 * El costo de cada producto con receta sigue al de sus ingredientes ("si sube la harina, el costo se actualiza solo"):
 * después de cada operación que puede cambiar un costo, el costo del producto pasa a ser el de su receta por unidad. Una
 * receta que lleva otro producto con receta (la masa) se pone al día después de él.
 */
internal fun Repository.followRecipeCosts(now: Long) {
    if (db.recipeQueries.recipeCount().executeAsOne() == 0L) return
    val recipes = db.recipeQueries.recipes().executeAsList()
    val lines = db.recipeQueries.lines().executeAsList().groupBy { it.productId }
    val costs = HashMap<Long, Long>()
    val units = HashMap<Long, String>()
    fun load(id: Long) {
        if (id in costs) return
        db.productQueries.selectById(id).executeAsOneOrNull()?.let { costs[id] = it.cost; units[id] = it.unit }
    }
    recipes.forEach { r -> load(r.id); lines[r.id].orEmpty().forEach { load(it.ingredientId) } }
    repeat(6) {
        var changed = false
        for (r in recipes) {
            val mine = lines[r.id].orEmpty()
            if (mine.isEmpty() || r.id !in costs) continue
            val ings = mine.mapNotNull { l -> costs[l.ingredientId]?.let { Recipes.Ing(l.ingredientId, "", units[l.ingredientId] ?: "und", it) } }.associateBy { it.id }
            val cost = Recipes.costing(mine.map { it.input() }, ings, r.extraCost, r.yieldQty).perUnit
            if (cost != costs[r.id]) {
                db.productQueries.setCost(cost, now, r.id)
                costs[r.id] = cost
                changed = true
            }
        }
        if (!changed) return
    }
}

private fun Repository.recipeFor(productId: Long, mode: String): Pair<Recipe, List<RecipeLineIn>>? {
    val r = db.recipeQueries.recipeOf(productId).executeAsOneOrNull()?.takeIf { it.mode == mode } ?: return null
    val lines = db.recipeQueries.linesOf(productId).executeAsList().map { it.input() }
    return if (lines.isEmpty()) null else r to lines
}

private fun Repository.addUses(productionId: Long, uses: List<Recipes.Use>, now: Long) {
    for (u in uses) {
        db.recipeQueries.useInsert(productionId, u.ing.id, u.base, u.cost, now, now)
    }
}

/** "Producir": rebaja los ingredientes y entran las unidades (kardex de todos). Devuelve el id de la producción. */
internal fun Repository.produceLocal(op: Op.Produce, at: Long): Long {
    val p = productOrFail(op.productId).takeIf { it.active == 1L } ?: throw RuleException("Ese producto ya no existe")
    val (r, lines) = recipeFor(p.id, Recipes.BATCH) ?: throw RuleException("${p.fullName} no tiene receta por tandas")
    if (op.batches <= 0 || op.batches > 10_000 || op.batches.isNaN()) throw RuleException("Escribe cuántas tandas")
    val out = op.batches * r.yieldQty
    if (out <= 0) throw RuleException("Escribe cuántas tandas")
    val uses = Recipes.uses(lines, ingsOf(lines), op.batches)
    val cost = Recipes.produceCost(uses, r.extraCost, op.batches)
    val made = op.madeBy.trim().take(60)
    val outText = Recipes.yieldText(out, r.yieldUnit)
    for (u in uses) {
        if (!u.ing.tracked || u.base <= 0) continue
        addStockAt(u.ing.id, -u.base, at)
        logMove(u.ing.id, Recipes.MOVE_USE, -u.base, "Producción · ${p.fullName} ($outText)", at, op.user, u.ing.cost)
    }
    if (p.trackStock != 1L) driver.execute(null, "UPDATE product SET trackStock = 1, updatedAt = ? WHERE id = ?", 2) { bindLong(0, at); bindLong(1, p.id) }
    addStockAt(p.id, out, at)
    val note = "Producción · ${op.batches.fmtQty()} ${if (op.batches == 1.0) "tanda" else "tandas"}" + (if (made.isNotEmpty()) " · $made" else "")
    logMove(p.id, Recipes.MOVE_IN, out, note, at, op.user, Math.round(cost / out))
    db.recipeQueries.productionInsert(p.id, Recipes.KIND_PRODUCE, op.batches, out, cost, null, null, made, op.note.trim().take(200), op.user, op.deviceId, at, at)
    val id = db.recipeQueries.lastId().executeAsOne()
    tagBranch("production", id)
    addUses(id, uses, at)
    return id
}

/** Anular una producción: vuelven los ingredientes y salen las unidades que entraron (si no se han vendido). */
internal fun Repository.voidProductionLocal(op: Op.VoidProduction, now: Long) {
    val pr = db.recipeQueries.productionById(op.id).executeAsOneOrNull()?.takeIf { it.kind == Recipes.KIND_PRODUCE } ?: throw RuleException("Esa producción no existe")
    if (pr.status != Recipes.OK) throw RuleException("Esa producción ya está anulada")
    val p = productOrFail(pr.productId)
    val here = stockAt(p.id, pr.branchId)
    if (here + 1e-9 < pr.qty) throw RuleException("De ${p.fullName} quedan ${here.fmtQty()}: ya se vendió parte de esa producción. Anota lo que sobró como merma.")
    addStockAt(p.id, -pr.qty, now, pr.branchId)
    logMove(p.id, Recipes.MOVE_IN, -pr.qty, "Se anuló la producción" + op.reason.trim().takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty(), now, op.user, branch = pr.branchId)
    for (u in db.recipeQueries.usesOf(pr.id).executeAsList()) {
        val ing = db.productQueries.selectById(u.ingredientId).executeAsOneOrNull() ?: continue
        if (ing.trackStock != 1L || u.qty <= 0) continue
        addStockAt(ing.id, u.qty, now, pr.branchId)
        logMove(ing.id, Recipes.MOVE_USE, u.qty, "Se anuló la producción de ${p.fullName}", now, op.user, branch = pr.branchId)
    }
    db.recipeQueries.productionSetStatus(Recipes.VOID, now, pr.id)
}

// ---------------- La venta: lo que se prepara al venderlo ----------------

/**
 * Una línea de la venta con un producto que se prepara al venderlo: rebaja lo que lleva (kardex con la venta) y queda
 * anotado para devolverlo si se anula o se devuelve. Dentro de la transacción de la venta.
 */
internal fun Repository.recipeOnSale(productId: Long, units: Double, saleId: Long, itemId: Long, number: Long, at: Long, user: String, deviceId: String) {
    if (units <= 0) return
    val (r, lines) = recipeFor(productId, Recipes.ON_SALE) ?: return
    val p = db.productQueries.selectById(productId).executeAsOneOrNull() ?: return
    val uses = Recipes.uses(lines, ingsOf(lines), units)
    for (u in uses) {
        if (!u.ing.tracked || u.base <= 0) continue
        addStockAt(u.ing.id, -u.base, at)
        logMove(u.ing.id, MoveType.SALE, -u.base, "Venta #$number · ${p.fullName}", at, user, u.ing.cost)
    }
    db.recipeQueries.productionInsert(productId, Recipes.KIND_SALE, units, units, Recipes.produceCost(uses, r.extraCost, units), saleId, itemId, "", "Venta #$number", user, deviceId, at, at)
    val id = db.recipeQueries.lastId().executeAsOne()
    tagBranch("production", id)
    addUses(id, uses, at)
}

/**
 * Lo mismo en una venta sin conexión: los ingredientes bajan aquí con su movimiento provisional (como el producto) hasta
 * que llegue la venta de la nube. [ids] da el número de cada movimiento provisional.
 */
internal fun Repository.recipeOnSaleOffline(productId: Long, units: Double, number: Long, at: Long, user: String, branch: Long, ids: () -> Long) {
    if (units <= 0) return
    val (_, lines) = recipeFor(productId, Recipes.ON_SALE) ?: return
    val p = db.productQueries.selectById(productId).executeAsOneOrNull() ?: return
    for (u in Recipes.uses(lines, ingsOf(lines, branch), units)) {
        if (!u.ing.tracked || u.base <= 0) continue
        addStockAt(u.ing.id, -u.base, at, branch)
        RowCodec.upsert(driver, "stockMove", JsonObject(mapOf(
            "id" to JsonPrimitive(ids()), "productId" to JsonPrimitive(u.ing.id), "type" to JsonPrimitive(MoveType.SALE),
            "qty" to JsonPrimitive(-u.base), "note" to JsonPrimitive("Venta pendiente P$number · ${p.fullName}"), "createdAt" to JsonPrimitive(at),
            "userName" to JsonPrimitive(user), "branchId" to JsonPrimitive(branch),
        )))
    }
}

/** Devuelve [part] (de 0 a 1) de lo que se rebajó en una preparación de la venta. */
private fun Repository.restoreUses(pr: Production, part: Double, type: String, note: String, now: Long, user: String) {
    if (part <= 0) return
    for (u in db.recipeQueries.usesOf(pr.id).executeAsList()) {
        val q = u.qty * part
        val ing = db.productQueries.selectById(u.ingredientId).executeAsOneOrNull() ?: continue
        if (ing.trackStock != 1L || q <= 1e-12) continue
        addStockAt(ing.id, q, now, pr.branchId)
        logMove(ing.id, type, q, note, now, user, branch = pr.branchId)
    }
}

/** Se anuló la venta: vuelve lo que se rebajó de lo que se preparó (lo que no había vuelto ya con una devolución). */
internal fun Repository.recipeSaleVoided(saleId: Long, number: Long, now: Long, user: String) {
    for (pr in db.recipeQueries.productionOfSale(saleId).executeAsList()) {
        if (pr.kind != Recipes.KIND_SALE || pr.qty <= 0) continue
        restoreUses(pr, ((pr.qty - pr.back) / pr.qty).coerceIn(0.0, 1.0), MoveType.VOID, "Anulación venta #$number", now, user)
        db.recipeQueries.productionSetStatus(Recipes.VOID, now, pr.id)
    }
}

/** Se devolvió [units] de una línea de la venta: vuelve esa parte de lo que se rebajó. */
internal fun Repository.recipeSaleReturned(saleId: Long, saleItemId: Long, units: Double, number: Long, reason: String, now: Long, user: String) {
    val pr = db.recipeQueries.productionOfSale(saleId).executeAsList().firstOrNull { it.kind == Recipes.KIND_SALE && it.saleItemId == saleItemId } ?: return
    if (pr.qty <= 0) return
    val take = units.coerceAtMost(pr.qty - pr.back)
    if (take <= 0) return
    restoreUses(pr, take / pr.qty, MoveType.RETURN, "Devolución venta #$number" + reason.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(), now, user)
    db.recipeQueries.productionSetBack(pr.back + take, now, pr.id)
}

// ---------------- Lo que leen las pantallas ----------------

/** Cambia cada vez que cambian las recetas o la producción. */
fun Repository.recipesVersion(): Flow<Long> = db.recipeQueries.version().asFlow().mapToOne(io)

fun Repository.recipeOf(productId: Long): Recipe? = db.recipeQueries.recipeOf(productId).executeAsOneOrNull()
fun Repository.recipeLinesOf(productId: Long): List<RecipeLine> = db.recipeQueries.linesOf(productId).executeAsList()
fun Repository.allRecipes(): List<Recipe> = db.recipeQueries.recipes().executeAsList()
fun Repository.productionUses(productionId: Long): List<ProductionUse> = db.recipeQueries.usesOf(productionId).executeAsList()

/** Los ingredientes de una receta como los necesita la cuenta (costo y existencia de esta sucursal). */
fun Repository.recipeIngs(lines: List<RecipeLineIn>): Map<Long, Recipes.Ing> = ingsOf(lines, branchId)

/** Una fila de "Producción de hoy". */
data class ProductionRow(val row: Production, val product: Product?, val yieldUnit: String)

/** La pantalla Producción de un día: lo de arriba y lo producido (de esta sucursal). */
data class ProductionDay(val day: Recipes.Day, val rows: List<ProductionRow>)

suspend fun Repository.productionDay(from: Long, to: Long): ProductionDay = withContext(io) {
    val branch = branchId
    val recipes = allRecipes()
    val batch = recipes.filter { it.mode == Recipes.BATCH }.map { it.id }.toSet()
    val units = recipes.associate { it.id to it.yieldUnit }
    val rows = db.recipeQueries.productionBetween(from, to).executeAsList().filter { it.branchId == branch }
    val sold = db.recipeQueries.soldBetween(from, to, branch).executeAsList().mapNotNull { r -> r.productId?.let { it to (r.sold ?: 0.0) } }.toMap()
    val lost = db.recipeQueries.lossBetween(from, to, branch).executeAsList().associate { it.productId to ((it.lost ?: 0.0) to Math.round(it.money ?: 0.0)) }
    val products = (rows.map { it.productId }).distinct().mapNotNull { db.productQueries.selectById(it).executeAsOneOrNull() }.associateBy { it.id }
    ProductionDay(Recipes.day(rows, sold, lost, batch), rows.map { ProductionRow(it, products[it.productId], units[it.productId].orEmpty()) })
}

/** Los productos que se producen por tandas (para "+ Producir"), con su receta. */
suspend fun Repository.batchRecipes(): List<Pair<Product, Recipe>> = withContext(io) {
    allRecipes().filter { it.mode == Recipes.BATCH }.mapNotNull { r ->
        db.productQueries.selectById(r.id).executeAsOneOrNull()?.takeIf { it.active == 1L }?.let { it to r }
    }.sortedBy { it.first.fullName.lowercase() }
}

// ---------------- Lo que hacen las pantallas ----------------

private fun kotlinx.serialization.json.JsonElement.recipeId(): Long = jsonPrimitive.long

suspend fun Repository.saveRecipe(productId: Long, mode: String, yieldQty: Double, yieldUnit: String, minutes: Int, lines: List<RecipeLineIn>, extraName: String, extraCost: Long) {
    recipeOp(Op.SaveRecipe(productId, mode, yieldQty, yieldUnit, minutes, lines, extraName, extraCost, userName))
}

suspend fun Repository.produce(productId: Long, batches: Double, madeBy: String, note: String = ""): Long =
    recipeOp(Op.Produce(productId, batches, madeBy, note, deviceId, userName, at = Time.now())).recipeId()

suspend fun Repository.voidProduction(id: Long, reason: String = "") { recipeOp(Op.VoidProduction(id, reason, userName)) }

