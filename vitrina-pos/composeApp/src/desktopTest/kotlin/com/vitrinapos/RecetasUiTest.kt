package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RecipeLineIn
import com.vitrinapos.data.Recipes
import com.vitrinapos.data.Roles
import com.vitrinapos.data.recipeOf
import com.vitrinapos.data.saveRecipe
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Recetas y producción en la pantalla (la maqueta aprobada): la receta del pan sobao con la cuenta (RD$600 la tanda →
 * RD$15 cada pan) y el costo "sale de la receta"; ponerle receta a un sándwich que se prepara al venderlo; Producir 5
 * tandas (salen 200 panes, se rebaja el inventario y avisa la mantequilla) y vender el sándwich desde Cobrar.
 */
@OptIn(ExperimentalTestApi::class)
class RecetasUiTest {
    class Bakery(
        val g: AppGraph, val harina: Long, val azucar: Long, val mantequilla: Long, val levadura: Long, val sal: Long, val pan: Long,
        val panAgua: Long, val jamon: Long, val queso: Long, val sandwich: Long,
    )

    companion object {
        /** La panadería de la maqueta: los ingredientes por libra, el pan sobao con su receta y un sándwich sin receta. */
        fun bakery(name: String, recipe: Boolean = true): Bakery {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
            val g = AppGraph(DesktopPlatform())
            return runBlocking {
                val r = g.repo
                r.saveSettings(BusinessType.SUPER.apply(r.settings.value).copy(businessName = "Súper La Esquina", onboarded = true, currencySymbol = "RD$",
                    requireCash = false, taxRate = 0.0, pricesIncludeTax = true, themeMode = "LIGHT", printerId = ""))
                r.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
                r.saveUser(null, "Ramón", "1357", Roles.SELLER, true)
                r.saveUser(null, "Marta", "8642", Roles.SELLER, true)
                suspend fun item(n: String, cost: Long, price: Long, unit: String, stock: Double, min: Double = 0.0, track: Boolean = true) =
                    r.saveProduct(ProductDraft(null, n, "", null, null, cost, price, stock, min, unit, true, track, null, ""))
                val harina = item("Harina de trigo", 3_200, 4_000, "lb", 200.0, 20.0)
                val azucar = item("Azúcar", 4_500, 5_500, "lb", 25.0, 5.0)
                val mantequilla = item("Mantequilla", 14_000, 18_000, "lb", 7.0, 3.0)
                val levadura = item("Levadura", 1_500, 2_000, "oz", 64.0, 8.0)
                val sal = item("Sal", 250, 400, "oz", 160.0, 10.0)
                val pan = item("Pan sobao", 0, 2_500, "und", 0.0)
                val panAgua = item("Pan de agua", 500, 1_000, "und", 100.0, 20.0)
                val jamon = item("Jamón", 32_000, 40_000, "lb", 6.0, 1.0)
                val queso = item("Queso de freír", 28_000, 35_000, "lb", 5.0, 1.0)
                val sandwich = item("Sándwich de jamón y queso", 0, 15_000, "und", 0.0)
                if (recipe) r.saveRecipe(pan, Recipes.BATCH, 40.0, "panes", 120, listOf(
                    RecipeLineIn(harina, 10.0, "lb"), RecipeLineIn(azucar, 1.0, "lb"), RecipeLineIn(mantequilla, 1.0, "lb"),
                    RecipeLineIn(levadura, 4.0, "oz"), RecipeLineIn(sal, 20.0, "oz"),
                ), "Gas y luz (aprox.)", 3_000)
                Bakery(g, harina, azucar, mantequilla, levadura, sal, pan, panAgua, jamon, queso, sandwich)
            }
        }
    }

    @Test
    fun laRecetaDelPanConSuCuenta() {
        val b = bakery("recetas-ficha")
        val g = b.g
        // Harina 320 + azúcar 45 + mantequilla 140 + levadura 60 + sal 50 + gas y luz 30 = RD$645 la tanda; 40 panes = RD$16.13.
        assertEquals(1_613, runBlocking { g.repo.productById(b.pan)!!.cost })
        for (phone in listOf(true, false)) app(g, phone, { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm(b.pan)) }) {
            waitFor { has("Costo por tanda", substring = true) }
            onNodeWithText("Costo por tanda RD$645 → RD$16.13 cada pan. Lo vendes a RD$25 → ganancia RD$8.87 (54 %). Si sube un ingrediente, el costo se actualiza solo.").assertExists()
            onNodeWithText("Se produce por tandas").assertExists()
            onNode(hasTestTag("costo-receta")).assertExists()
            onNodeWithText("Gas y luz (aprox.)").assertExists()
            onNodeWithText("RD$320.00").assertExists()
            onNode(hasTestTag("receta-producir")).assertExists()
            // Cambiar la cantidad de harina cambia la cuenta enseguida.
            onNode(hasTestTag("receta-cantidad-0")).performTextReplacement("12"); settle()
            waitFor { has("Costo por tanda RD$709", substring = true) }
        }
        g.repo.close()
    }

    @Test
    fun ponerleRecetaAUnSandwichQueSePreparaAlVenderlo() {
        val b = bakery("recetas-sandwich")
        val g = b.g
        app(g, true, { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm(b.sandwich)) }) {
            waitFor { has("Sin receta") }
            onNode(hasTestTag("receta-modo-AL_VENDER")).tap(); settle()
            waitFor { has("+ Agregar ingrediente") }
            onNode(hasTestTag("receta-agregar")).tap(); settle()
            waitFor { has("Agregar ingrediente") && has("Pan de agua") }
            onAllNodesWithText("Pan de agua").onFirst().tap(); settle()
            onNode(hasTestTag("receta-cantidad-0")).performTextReplacement("2"); settle()
            onNode(hasTestTag("receta-agregar")).tap(); settle()
            waitFor { has("Jamón") }
            onAllNodesWithText("Jamón").onFirst().tap(); settle()
            onNode(hasTestTag("receta-cantidad-1")).performTextReplacement("0.25"); settle()
            waitFor { has("Hacer cada uno cuesta RD$90.00", substring = true) }
            onNode(hasTestTag("existencias-receta")).assertExists()
            onNodeWithText("Guardar producto").tap()
            waitFor { runBlocking { g.repo.recipeOf(b.sandwich) } != null }
        }
        val r = runBlocking { g.repo.recipeOf(b.sandwich)!! }
        assertEquals(Recipes.ON_SALE, r.mode)
        assertEquals(2, g.repo.db.recipeQueries.linesOf(b.sandwich).executeAsList().size)
        val p = runBlocking { g.repo.productById(b.sandwich)!! }
        assertEquals(9_000, p.cost)
        assertEquals(0L, p.trackStock)
        g.repo.close()
    }

    @Test
    fun producirCincoTandas() {
        val b = bakery("recetas-producir")
        val g = b.g
        for (phone in listOf(true, false)) app(g, phone, { it.selectTab(Screen.Catalog); it.open(Screen.Production()) }) {
            waitFor { has("Producción de hoy") }
            onNodeWithText("Producido hoy").assertExists()
            onNodeWithText("Sobró / merma").assertExists()
            onNode(hasTestTag("producir-nuevo")).tap(); settle()
            waitFor { has("Producir · Pan sobao") }
            onNode(hasTestTag("producir-tandas")).performTextReplacement("5"); settle()
            waitFor { has("Producir 200 panes") }
            onNodeWithText("Se rebaja del inventario").assertExists()
            onNodeWithText("50 lb · quedan 150 lb").assertExists()
            onNodeWithText("5 lb · quedan 2 lb ⚠").assertExists()
            onNodeWithText("20 oz · quedan 44 oz").assertExists()
            onNodeWithText("⚠ Por acabarse: Mantequilla. Se agregó al pedido sugerido.").assertExists()
            if (!phone) {
                onNode(hasTestTag("producir-confirmar")).tap()
                waitFor { runBlocking { g.repo.productById(b.pan)!!.stock } == 200.0 }
                waitFor { has("Pan sobao", substring = true) && has("200 panes", substring = true) }
            }
        }
        val r = g.repo
        runBlocking {
            assertEquals(150.0, r.productById(b.harina)!!.stock)
            assertEquals(2.0, r.productById(b.mantequilla)!!.stock)
            assertEquals(44.0, r.productById(b.levadura)!!.stock)
            assertTrue(r.reorderSuggestions(7).any { it.product.id == b.mantequilla })
            assertEquals("Ana", r.db.recipeQueries.productionBetween(0, Long.MAX_VALUE).executeAsList().single().madeBy)
        }
        g.repo.close()
    }

    @Test
    fun venderElSandwichRebajaLoQueLleva() {
        val b = bakery("recetas-vender")
        val g = b.g
        runBlocking {
            g.repo.saveRecipe(b.sandwich, Recipes.ON_SALE, 1.0, "", 0, listOf(RecipeLineIn(b.panAgua, 2.0), RecipeLineIn(b.jamon, 2.0, "oz"), RecipeLineIn(b.queso, 1.0, "oz")), "", 0)
        }
        app(g, false, { a ->
            a.clearCart(); a.cart.add(CartLine.of(a.repo.products.value.first { it.id == b.sandwich }, 2.0)); a.selectTab(Screen.Pos); a.open(Screen.Checkout)
        }) {
            waitFor { has("Cobrar · RD$300.00") }
            onNodeWithText("Cobrar · RD$300.00").tap()
            waitFor { g.repo.db.saleQueries.selectRecent(5).executeAsList().isNotEmpty() }
        }
        val r = g.repo
        runBlocking {
            assertEquals(96.0, r.productById(b.panAgua)!!.stock)
            assertEquals(5.75, r.productById(b.jamon)!!.stock)
            assertEquals(5.0 - 2.0 / 16, r.productById(b.queso)!!.stock)
            val sale = r.db.saleQueries.selectRecent(5).executeAsList().single()
            val m = r.movesByProduct(b.jamon).first()
            assertEquals(MoveType.SALE, m.type)
            assertEquals("Venta #${sale.number} · Sándwich de jamón y queso", m.note)
            r.voidSale(sale.id, "Prueba")
            assertEquals(100.0, r.productById(b.panAgua)!!.stock)
        }
        g.repo.close()
    }

    // ---------------- Ayudas ----------------

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }
    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(200) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        runCatching(ok).exceptionOrNull()?.let { println("DEBUG excepción: $it") }
        assertTrue(ok(), "no pasó a tiempo")
    }

    /** La app completa en celular (412 × 2400) o computadora (1280 × 1600), ventanas altas para no tener que desplazar. */
    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 2400 else 1280 to 1600
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    setup(app); state = app
                }
            }
            settle()
            block(state!!)
        }
    }
}
