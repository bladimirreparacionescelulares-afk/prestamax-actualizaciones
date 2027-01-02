package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.RecipeLineIn
import com.vitrinapos.data.Recipes
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.produce
import com.vitrinapos.data.productionDay
import com.vitrinapos.data.productionUses
import com.vitrinapos.data.recipeOf
import com.vitrinapos.data.saveRecipe
import com.vitrinapos.data.voidProduction
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_RECIPES
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Recetas y producción (77): el costo por unidad con los números de la maqueta (tanda de RD$600 que rinde 40 = RD$15 cada
 * pan), las libras y onzas, el aviso de lo que se acaba, producir (rebaja ingredientes y entran los panes), lo que se
 * prepara al venderlo (la venta rebaja lo que lleva; anular y devolver lo devuelven), el costo que sigue a la harina,
 * sin internet y la red.
 */
class RecetasTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()
    private fun near(a: Double, b: Double, eps: Double = 0.0005) = assertTrue(abs(a - b) < eps, "$a ≠ $b")

    private suspend fun repo(name: String): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false, businessName = "Súper La Esquina"))
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
    }

    private suspend fun Repository.item(name: String, cost: Long, price: Long, unit: String = "und", stock: Double = 0.0, min: Double = 0.0, track: Boolean = true): Long =
        saveProduct(ProductDraft(null, name, "", null, null, cost, price, stock, min, unit, true, track, null, ""))

    /** La panadería de la maqueta: harina, azúcar, mantequilla, levadura y sal (por libra) y el pan sobao. */
    private class Bakery(val harina: Long, val azucar: Long, val mantequilla: Long, val levadura: Long, val sal: Long, val pan: Long) {
        val lines get() = listOf(
            RecipeLineIn(harina, 10.0, "lb"), RecipeLineIn(azucar, 1.0, "lb"), RecipeLineIn(mantequilla, 1.0, "lb"),
            RecipeLineIn(levadura, 4.0, "oz"), RecipeLineIn(sal, 2.0, "oz"),
        )
    }

    private suspend fun Repository.bakery(): Bakery = Bakery(
        harina = item("Harina de trigo", 3_200, 4_000, "lb", 200.0, 20.0),
        azucar = item("Azúcar", 4_500, 5_500, "lb", 25.0, 5.0),
        mantequilla = item("Mantequilla", 14_000, 18_000, "lb", 7.0, 3.0),
        levadura = item("Levadura", 24_000, 30_000, "lb", 4.0, 1.0),
        sal = item("Sal", 4_000, 5_000, "lb", 10.0, 1.0),
        pan = item("Pan sobao", 0, 2_500, "und"),
    )

    // ---------------- Cuentas ----------------

    @Test
    fun costoPorUnidadConLosNumerosDeLaMaqueta() {
        val ings = mapOf(
            1L to Recipes.Ing(1, "Harina de trigo", "lb", 3_200), 2L to Recipes.Ing(2, "Azúcar", "lb", 4_500),
            3L to Recipes.Ing(3, "Mantequilla", "lb", 14_000), 4L to Recipes.Ing(4, "Levadura", "lb", 24_000), 5L to Recipes.Ing(5, "Sal", "lb", 4_000),
        )
        val lines = listOf(RecipeLineIn(1, 10.0, "lb"), RecipeLineIn(2, 1.0, "lb"), RecipeLineIn(3, 1.0, "lb"), RecipeLineIn(4, 4.0, "oz"), RecipeLineIn(5, 2.0, "oz"))
        val c = Recipes.costing(lines, ings, 3_000, 40.0)
        // 10 lb RD$320 · 1 lb RD$45 · 1 lb RD$140 · 4 oz RD$60 · 2 oz RD$5 · Gas y luz RD$30.
        assertEquals(listOf(32_000L, 4_500L, 14_000L, 6_000L, 500L), c.lines)
        assertEquals(60_000, c.batch)
        assertEquals(1_500, c.perUnit)
        // Ganancia sobre el costo, como el paso del precio: costo 15, precio 25 = 66 %.
        assertEquals(66, Recipes.gainPct(2_500, 1_500))
        assertNull(Recipes.gainPct(2_500, 0))
        assertEquals(
            "Costo por tanda RD$600 → RD$15.00 cada pan. Lo vendes a RD$25 → ganancia RD$10.00 (66 %). Si sube un ingrediente, el costo se actualiza solo.",
            Recipes.summaryText(Recipes.BATCH, c, "panes", 2_500, "RD$"),
        )
        // Por debajo del costo lo dice.
        assertTrue(Recipes.summaryText(Recipes.BATCH, c, "panes", 1_000, "RD$").contains("pierdes RD$5.00"))
        // Lo que se prepara al venderlo: la receta es para 1.
        val s = Recipes.costing(listOf(RecipeLineIn(1, 2.0, "lb")), ings, 0, 1.0)
        assertEquals("Hacer cada uno cuesta RD$64.00. Lo vendes a RD$90 → ganancia RD$26.00 (40 %). Al venderlo se rebaja del inventario lo que lleva.",
            Recipes.summaryText(Recipes.ON_SALE, s, "", 9_000, "RD$"))
        // Una tanda que no rinde se cuenta entera; sin costo fijo, solo los ingredientes.
        assertEquals(60_000, Recipes.perUnit(60_000, 0.0))
        assertEquals(57_000, Recipes.costing(lines, ings, 0, 1.0).batch)
    }

    @Test
    fun unidadesYPalabras() {
        // Lo que se pesa: lb, oz o kg aunque se lleve en otra; lo demás, en la suya.
        assertEquals(listOf("lb", "oz", "kg"), Recipes.unitsFor("Libras"))
        assertEquals(listOf("und"), Recipes.unitsFor("Unidad"))
        assertEquals("oz", Recipes.lineUnit("onzas", "lb"))
        assertEquals("lb", Recipes.lineUnit("und", "lb"))
        assertEquals("funda", Recipes.lineUnit("lb", "funda"))
        near(0.25, Recipes.baseQty(4.0, "oz", "lb"))
        near(2.2046, Recipes.baseQty(1.0, "kg", "lb"), 0.0001)
        near(3.0, Recipes.baseQty(3.0, "und", "und"))
        near(44.0, Recipes.shownQty(2.75, "oz", "lb"))
        assertEquals("10 lb", Recipes.qtyText(10.0, "lb"))
        assertEquals("2 und", Recipes.qtyText(2.0, "und"))
        assertEquals("3 fundas", Recipes.qtyText(3.0, "funda"))
        assertEquals("pan", Recipes.singular("panes"))
        assertEquals("porción", Recipes.singular("porciones"))
        assertEquals("bizcocho", Recipes.singular("bizcochos"))
        assertEquals("unidad", Recipes.singular("unidades"))
        assertEquals("pan de agua", Recipes.singular("pan de agua"))
        assertEquals("200 panes", Recipes.yieldText(200.0, "panes"))
        assertEquals("1 pan", Recipes.yieldText(1.0, "panes"))
        assertEquals("60 unidades", Recipes.yieldText(60.0, ""))
    }

    @Test
    fun loQueSeRebajaConUnidadesYElAvisoDeLoQueSeAcaba() {
        val ings = mapOf(
            1L to Recipes.Ing(1, "Harina de trigo", "lb", 3_200, stock = 200.0, minStock = 20.0),
            3L to Recipes.Ing(3, "Mantequilla", "lb", 14_000, stock = 7.0, minStock = 3.0),
            4L to Recipes.Ing(4, "Levadura", "oz", 1_500, stock = 64.0, minStock = 8.0),
            6L to Recipes.Ing(6, "Huevos", "und", 800, stock = 10.0, minStock = 0.0),
        )
        val lines = listOf(RecipeLineIn(1, 10.0, "lb"), RecipeLineIn(3, 1.0, "lb"), RecipeLineIn(4, 4.0, "oz"), RecipeLineIn(6, 2.0))
        val u = Recipes.uses(lines, ings, 5.0)
        // 5 tandas: 50 lb de harina (quedan 150), 5 lb de mantequilla (quedan 2: por debajo de 3), 20 oz de levadura (quedan 44), 10 huevos (se acaban).
        near(50.0, u[0].qty); near(150.0, u[0].left); assertFalse(u[0].low)
        near(5.0, u[1].base); near(2.0, u[1].left); assertTrue(u[1].low); assertFalse(u[1].short)
        near(20.0, u[2].qty); near(44.0, u[2].left); assertEquals("oz", u[2].unit); assertFalse(u[2].low)
        near(0.0, u[3].left); assertTrue(u[3].low)
        assertEquals(160_000 + 70_000 + 30_000 + 8_000L, Recipes.produceCost(u, 0, 5.0))
        assertEquals(160_000 + 70_000 + 30_000 + 8_000L + 15_000, Recipes.produceCost(u, 3_000, 5.0))
        assertEquals("⚠ Por acabarse: Mantequilla y Huevos. Se agregaron al pedido sugerido.", Recipes.lowText(u))
        assertEquals("⚠ Por acabarse: Mantequilla. Se agregó al pedido sugerido.", Recipes.lowText(u.take(2)))
        assertNull(Recipes.lowText(u.take(1)))
        // Lo que no alcanza y lo que no lleva existencias.
        val more = Recipes.uses(lines.take(2), ings, 8.0)
        assertTrue(more[1].short)
        assertFalse(Recipes.uses(listOf(RecipeLineIn(7, 1.0)), mapOf(7L to Recipes.Ing(7, "Agua", "und", 0, tracked = false)), 3.0).single().low)
        // Por debajo del mínimo (o se acabó).
        assertTrue(Recipes.isLow(2.0, 3.0)); assertFalse(Recipes.isLow(3.0, 3.0)); assertTrue(Recipes.isLow(0.0, 0.0)); assertFalse(Recipes.isLow(1.0, 0.0))
    }

    // ---------------- Producir ----------------

    @Test
    fun laRecetaPoneElCostoYProducirMueveElInventario(): Unit = runBlocking {
        val r = repo("producir")
        val b = r.bakery()
        r.saveRecipe(b.pan, Recipes.BATCH, 40.0, "panes", 120, b.lines, "Gas y luz (aprox.)", 3_000)
        // El costo del pan sale de la receta (RD$15) y se lleva su existencia.
        assertEquals(1_500, r.productById(b.pan)!!.cost)
        assertEquals(1L, r.productById(b.pan)!!.trackStock)
        assertEquals(Recipes.BATCH, r.recipeOf(b.pan)!!.mode)
        val id = r.produce(b.pan, 5.0, "Ramón")
        near(200.0, r.productById(b.pan)!!.stock)
        near(150.0, r.productById(b.harina)!!.stock)
        near(2.0, r.productById(b.mantequilla)!!.stock)
        near(4.0 - 1.25, r.productById(b.levadura)!!.stock)
        // Kardex de los dos lados.
        val panMoves = r.movesByProduct(b.pan)
        assertEquals(Recipes.MOVE_IN, panMoves.first().type)
        assertEquals("Producción · 5 tandas · Ramón", panMoves.first().note)
        assertEquals(1_500, panMoves.first().unitCost)
        val harinaMove = r.movesByProduct(b.harina).first()
        assertEquals(Recipes.MOVE_USE, harinaMove.type)
        near(-50.0, harinaMove.qty)
        assertEquals("Producción · Pan sobao (200 panes)", harinaMove.note)
        assertEquals("Usado en producción", MoveType.label(Recipes.MOVE_USE))
        // Lo que costó (5 tandas de RD$600) y lo que se rebajó de cada uno.
        val row = r.db.recipeQueries.productionById(id).executeAsOne()
        assertEquals(300_000, row.cost)
        assertEquals("Ramón", row.madeBy)
        assertEquals(5, r.productionUses(id).size)
        // La mantequilla quedó por debajo del mínimo: sale en el pedido sugerido (y lo usado cuenta como lo vendido).
        val reorder = r.reorderSuggestions(7)
        assertTrue(reorder.any { it.product.id == b.mantequilla })
        assertTrue(r.reorderSuggestions(365).first { it.product.id == b.harina }.perDay > 0)
        // La pantalla de hoy: 200 producidos, 1 producto, RD$3,000; vendo 12 y sobran 3 de merma.
        r.recordSale(listOf(CartLine.of(r.productById(b.pan)!!, 12.0)), null, 0, PaymentMethods.CASH, 30_000, null)
        r.stockLoss(b.pan, 3.0, "Vencido", "Pan de ayer")
        val today = Time.startOfDay(Time.now())
        val day = r.productionDay(today, today + 86_400_000L)
        near(200.0, day.day.produced); assertEquals(1, day.day.products); near(12.0, day.day.sold); near(3.0, day.day.lost)
        assertEquals(4_500, day.day.lostMoney)
        assertEquals(300_000, day.day.cost)
        assertEquals("panes", day.rows.single().yieldUnit)
        // Anular: no si ya se vendió parte; vuelve todo si no.
        assertFailsWith<RuleException> { r.voidProduction(id) }
        val id2 = r.produce(b.pan, 1.0, "Marta")
        r.voidProduction(id2, "Se quemó")
        near(185.0, r.productById(b.pan)!!.stock)
        near(150.0, r.productById(b.harina)!!.stock)
        assertEquals(Recipes.VOID, r.db.recipeQueries.productionById(id2).executeAsOne().status)
        assertFailsWith<RuleException> { r.voidProduction(id2) }
        r.close()
    }

    @Test
    fun siSubeLaHarinaSubeElCostoDelPan(): Unit = runBlocking {
        val r = repo("harina")
        val b = r.bakery()
        r.saveRecipe(b.pan, Recipes.BATCH, 40.0, "panes", 0, b.lines, "Gas y luz (aprox.)", 3_000)
        assertEquals(1_500, r.productById(b.pan)!!.cost)
        // Entran 200 lb de harina a RD$44: el costo promedio sube a RD$38 y el del pan le sigue solo.
        r.savePurchase(null, "", "", "", Time.now(), listOf(PurchaseLine(b.harina, 200.0, 4_400)), 0, "Contado", "")
        val harina = r.productById(b.harina)!!.cost
        assertEquals(3_800, harina)
        assertEquals(Math.round((60_000 + 10 * (harina - 3_200)) / 40.0), r.productById(b.pan)!!.cost)
        // Una masa con receta dentro de otra receta: se pone al día en cadena.
        val masa = r.item("Masa de pan", 0, 1, "lb")
        r.saveRecipe(masa, Recipes.BATCH, 10.0, "lb", 0, listOf(RecipeLineIn(b.harina, 10.0, "lb")), "", 0)
        assertEquals(harina, r.productById(masa)!!.cost)
        val bolita = r.item("Bolita de masa", 0, 1_000, "und")
        r.saveRecipe(bolita, Recipes.BATCH, 4.0, "bolitas", 0, listOf(RecipeLineIn(masa, 1.0, "lb")), "", 0)
        assertEquals(Math.round(harina / 4.0), r.productById(bolita)!!.cost)
        r.savePurchase(null, "", "", "", Time.now(), listOf(PurchaseLine(b.harina, 100.0, 6_000)), 0, "Contado", "")
        val h2 = r.productById(b.harina)!!.cost
        assertTrue(h2 > harina)
        assertEquals(h2, r.productById(masa)!!.cost)
        assertEquals(Math.round(h2 / 4.0), r.productById(bolita)!!.cost)
        // Guardar el producto con otro costo no lo despega de su receta.
        val p = r.productById(b.pan)!!
        r.saveProduct(ProductDraft(p.id, p.name, p.code, null, null, 999, p.price, 0.0, 0.0, p.unit, true, true, null, ""))
        assertTrue(r.productById(b.pan)!!.cost != 999L)
        // Sin receta, el costo queda donde estaba y se puede cambiar.
        r.saveRecipe(b.pan, "", 1.0, "", 0, emptyList(), "", 0)
        assertNull(r.recipeOf(b.pan))
        r.saveProduct(ProductDraft(p.id, p.name, p.code, null, null, 999, p.price, 0.0, 0.0, p.unit, true, true, null, ""))
        assertEquals(999, r.productById(b.pan)!!.cost)
        r.close()
    }

    @Test
    fun reglasDeLaReceta(): Unit = runBlocking {
        val r = repo("reglas")
        val b = r.bakery()
        val servicio = r.saveProduct(ProductDraft(null, "Delivery", "", null, null, 0, 10_000, 0.0, 0.0, "servicio", true, false, null, "", isService = true))
        // Sin ingredientes, a sí mismo, dos veces, un servicio, sin rendimiento, un modo que no existe.
        assertFailsWith<RuleException> { r.saveRecipe(b.pan, Recipes.BATCH, 40.0, "panes", 0, emptyList(), "", 0) }
        assertFailsWith<RuleException> { r.saveRecipe(b.pan, Recipes.BATCH, 40.0, "panes", 0, listOf(RecipeLineIn(b.pan, 1.0)), "", 0) }
        assertFailsWith<RuleException> { r.saveRecipe(b.pan, Recipes.BATCH, 40.0, "panes", 0, listOf(RecipeLineIn(b.harina, 1.0, "lb"), RecipeLineIn(b.harina, 2.0, "lb")), "", 0) }
        assertFailsWith<RuleException> { r.saveRecipe(b.pan, Recipes.BATCH, 40.0, "panes", 0, listOf(RecipeLineIn(servicio, 1.0)), "", 0) }
        assertFailsWith<RuleException> { r.saveRecipe(b.pan, Recipes.BATCH, 0.0, "panes", 0, b.lines, "", 0) }
        assertFailsWith<RuleException> { r.saveRecipe(b.pan, "OTRO", 40.0, "panes", 0, b.lines, "", 0) }
        assertFailsWith<RuleException> { r.saveRecipe(b.pan, Recipes.BATCH, 40.0, "panes", 0, listOf(RecipeLineIn(b.harina, -1.0, "lb")), "", 0) }
        // Que no se lleven uno al otro.
        val masa = r.item("Masa", 0, 1, "lb")
        r.saveRecipe(masa, Recipes.BATCH, 10.0, "lb", 0, listOf(RecipeLineIn(b.harina, 10.0, "lb")), "", 0)
        r.saveRecipe(b.pan, Recipes.BATCH, 40.0, "panes", 0, listOf(RecipeLineIn(masa, 5.0, "lb")), "", 0)
        val e = assertFailsWith<RuleException> { r.saveRecipe(masa, Recipes.BATCH, 10.0, "lb", 0, listOf(RecipeLineIn(b.pan, 1.0)), "", 0) }
        assertTrue(e.message!!.contains("ya lleva"))
        // Una unidad de peso que no sirve queda en la del ingrediente.
        r.saveRecipe(b.pan, Recipes.BATCH, 40.0, "panes", 0, listOf(RecipeLineIn(b.harina, 10.0, "und")), "", 0)
        assertEquals("lb", r.db.recipeQueries.linesOf(b.pan).executeAsList().single().unit)
        // Producir algo sin receta por tandas, o 0 tandas.
        assertFailsWith<RuleException> { r.produce(b.harina, 1.0, "") }
        assertFailsWith<RuleException> { r.produce(b.pan, 0.0, "") }
        r.close()
    }

    // ---------------- Se prepara al venderlo ----------------

    @Test
    fun venderLoQueSePreparaRebajaLoQueLleva(): Unit = runBlocking {
        val r = repo("sandwich")
        val pan = r.item("Pan de agua", 500, 1_000, "und", 50.0)
        val jamon = r.item("Jamón", 32_000, 40_000, "lb", 5.0, 2.0)
        val queso = r.item("Queso", 28_000, 35_000, "lb", 4.0)
        val sandwich = r.item("Sándwich de jamón y queso", 0, 15_000, "und", 10.0)
        // 2 panes + 2 onzas de jamón + 1.5 onzas de queso.
        r.openCashSession(100_000)
        r.saveRecipe(sandwich, Recipes.ON_SALE, 99.0, "", 0, listOf(RecipeLineIn(pan, 2.0), RecipeLineIn(jamon, 2.0, "oz"), RecipeLineIn(queso, 1.5, "oz")), "", 0)
        val s = r.productById(sandwich)!!
        // Sin existencia propia; la receta es para 1; cuesta 2 × 5 + 2/16 × 320 + 1.5/16 × 280 = RD$76.25.
        assertEquals(0L, s.trackStock)
        assertEquals(1.0, r.recipeOf(sandwich)!!.yieldQty)
        assertEquals(1_000 + 4_000 + 2_625L, s.cost)
        val saleId = r.recordSale(listOf(CartLine.of(s, 4.0)), null, 0, PaymentMethods.CASH, 60_000, null)
        near(42.0, r.productById(pan)!!.stock)
        near(4.5, r.productById(jamon)!!.stock)
        near(3.625, r.productById(queso)!!.stock)
        near(10.0, r.productById(sandwich)!!.stock)
        val sale = r.saleById(saleId)!!
        val jm = r.movesByProduct(jamon).first()
        assertEquals(MoveType.SALE, jm.type)
        assertEquals("Venta #${sale.number} · Sándwich de jamón y queso", jm.note)
        near(-0.5, jm.qty)
        // Devolver 1 (vuelve al inventario): vuelve lo que llevaba ese.
        val item = r.saleItems(saleId).single()
        r.returnSale(saleId, listOf(ReturnLine(item.id, 1.0, restock = true)), "Lo cambió", PaymentMethods.CASH)
        near(44.0, r.productById(pan)!!.stock)
        near(4.625, r.productById(jamon)!!.stock)
        assertEquals(MoveType.RETURN, r.movesByProduct(jamon).first().type)
        // Una devolución dañada no devuelve los ingredientes.
        r.returnSale(saleId, listOf(ReturnLine(item.id, 1.0, restock = false)), "Se cayó", PaymentMethods.CASH)
        near(44.0, r.productById(pan)!!.stock)
        // Anular la otra venta: vuelve todo lo de ella.
        val sale2 = r.recordSale(listOf(CartLine.of(s, 2.0)), null, 0, PaymentMethods.CASH, 30_000, null)
        near(40.0, r.productById(pan)!!.stock)
        r.voidSale(sale2, "Error")
        near(44.0, r.productById(pan)!!.stock)
        near(4.625, r.productById(jamon)!!.stock)
        assertEquals(MoveType.VOID, r.movesByProduct(jamon).first().type)
        assertEquals(Recipes.VOID, r.db.recipeQueries.productionOfSale(sale2).executeAsList().let { if (it.isEmpty()) Recipes.VOID else it.first().status })
        r.close()
    }

    // ---------------- Permisos, cola sin internet y red ----------------

    @Test
    fun permisosColaYRed() {
        val save = Op.SaveRecipe(1, Recipes.BATCH, 40.0, "panes", 120, listOf(RecipeLineIn(2, 10.0, "lb")), "Gas y luz", 3_000)
        val prod = Op.Produce(1, 5.0, "Ramón")
        assertEquals(listOf(Permission.CATALOG_EDIT), OpRules.permissionFor(save))
        assertEquals(listOf(Permission.ADJUST_STOCK), OpRules.permissionFor(prod))
        assertEquals(listOf(Permission.ADJUST_STOCK), OpRules.permissionFor(Op.VoidProduction(3)))
        assertTrue(OfflineQueue.allowed(save)); assertTrue(OfflineQueue.allowed(prod)); assertTrue(OfflineQueue.allowed(Op.VoidProduction(3)))
        assertTrue(Recipes.needsNewPrincipal(prod)); assertFalse(Recipes.needsNewPrincipal(Op.AdjustStock(1, 2.0, "x", "Ana")))
        assertTrue(NET_LEVEL >= NET_LEVEL_RECIPES)
        for (op in listOf(save, prod, Op.VoidProduction(3, "Se quemó")))
            assertEquals(op, Op.json.decodeFromString(Op.serializer(), Op.json.encodeToString(Op.serializer(), op)))
        assertEquals("Ana", (Recipes.stamp(prod, "Ana", "caja-1") as Op.Produce).user)
        assertTrue(listOf("recipe", "recipeLine", "production", "productionUse").all { it in RowCodec.tables })
    }

    private class Red(val cloud: Repository) : RemoteGateway {
        @Volatile var down = false
        override val knownOffline get() = down
        override suspend fun execute(op: Op, opId: String): JsonElement {
            if (down) throw OfflineException("Sin internet")
            return cloud.applyLocalOnce(op, "Caja", "Caja", opId = opId).first
        }
        override suspend fun uploadImage(name: String, file: File) {}
    }

    @Test
    fun sinInternetSeProduceYSeVendeYDespuesLlegaALaNube(): Unit = runBlocking {
        val cloud = repo("nube")
        val b = cloud.bakery()
        cloud.saveRecipe(b.pan, Recipes.BATCH, 40.0, "panes", 0, b.lines, "", 0)
        val pan = cloud.item("Pan de agua", 500, 1_000, "und", 50.0)
        val sandwich = cloud.item("Sándwich", 0, 15_000, "und")
        cloud.saveRecipe(sandwich, Recipes.ON_SALE, 1.0, "", 0, listOf(RecipeLineIn(pan, 2.0)), "", 0)
        val d = dir("equipo")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        val device = Repository(ServerLikePlatform(d))
        device.currentUser.value = cloud.currentUser.value
        val red = Red(cloud)
        device.remote = red
        fun pull() {
            val since = device.metaGet("lastSeq")?.toLongOrNull() ?: 0
            val page = cloud.changesPage(since, 1_000_000, false)
            device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
            device.metaPut("lastSeq", page.last.toString())
        }
        pull()
        // La receta llegó al equipo.
        assertNotNull(device.recipeOf(b.pan))
        assertEquals(5, device.db.recipeQueries.linesOf(b.pan).executeAsList().size)
        red.down = true
        val pid = device.produce(b.pan, 2.0, "Ramón")
        assertTrue(OfflineQueue.isProvisional(pid))
        near(80.0, device.productById(b.pan)!!.stock)
        near(180.0, device.productById(b.harina)!!.stock)
        // Vender el sándwich sin internet: el pan baja aquí con su movimiento provisional.
        val sale = device.recordSale(listOf(CartLine.of(device.productById(sandwich)!!, 3.0)), null, 0, PaymentMethods.CASH, 50_000, null)
        assertTrue(sale < 0)
        near(44.0, device.productById(pan)!!.stock)
        assertTrue(device.movesByProduct(pan).any { it.note.startsWith("Venta pendiente") && it.id < 0 })
        // Vuelve la red: la nube produce y vende lo mismo.
        red.down = false
        device.sendOutbox { id, op -> cloud.applyLocalOnce(op, "Caja", "Caja", opId = id).first to "" }
        near(80.0, cloud.productById(b.pan)!!.stock)
        near(180.0, cloud.productById(b.harina)!!.stock)
        near(44.0, cloud.productById(pan)!!.stock)
        pull()
        near(44.0, device.productById(pan)!!.stock)
        near(80.0, device.productById(b.pan)!!.stock)
        cloud.close(); device.close()
    }
}
