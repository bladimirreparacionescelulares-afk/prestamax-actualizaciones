package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.adjustPoints
import com.vitrinapos.data.pointsOfSale
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.PointsPreview
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Puntos para clientes en la pantalla de cobrar: el chip del cliente, "Gana … puntos con esta compra", "Usar puntos de
 * María" con el atajo de 1,000, "Se descuenta" y "Falta por pagar", el mínimo que no deja cobrar y la venta guardada con
 * los puntos usados (la caja cuenta solo el efectivo). En la computadora y el celular.
 */
@OptIn(ExperimentalTestApi::class)
class PuntosTest {
    private class Sample(val g: AppGraph, val cart: List<CartLine>, val maria: com.vitrinapos.db.Client)

    private fun sample(): Sample {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("puntos-ui").toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        return runBlocking {
            r.saveSettings(BusinessType.SUPER.apply(r.settings.value).copy(businessName = "Súper La Esquina", onboarded = true, currencySymbol = "RD$",
                requireCash = false, taxRate = 0.0, themeMode = "LIGHT"))
            r.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
            val recargas = r.saveCategory(null, "Recargas", 0xFF607D8B)
            r.updateSettings { it.copy(loyalty = Loyalty.encode(Loyalty.Config(on = true, excluded = setOf(recargas)))) }
            suspend fun p(n: String, price: Long, cat: Long? = null) =
                r.productById(r.saveProduct(ProductDraft(null, n, "", cat, null, price / 2, price, 100.0, 1.0, "und", true, true, null, "")))!!
            val cart = listOf(CartLine.of(p("Arroz Selecto 10 lb", 59_000), 2.0), CartLine.of(p("Aceite Crisol 1 gl", 69_500)),
                CartLine.of(p("Leche Rica 1 L", 9_500), 3.0), CartLine.of(p("Recarga Claro", 20_000, recargas)))
            val maria = r.clientById(r.saveClient(null, "María Pérez", "809-555-0142", "", "", "", ""))!!
            r.adjustPoints(maria.id, 1_240, "Puntos de antes")
            Sample(g, cart, maria)
        }
    }

    @Test
    fun usarPuntosAlCobrar() {
        val s = sample()
        PointsPreview.reset()
        for (phone in listOf(false, true)) app(s, phone) {
            waitFor { has("Cobrar venta") }
            // El cliente con sus puntos y lo que gana (la recarga no da puntos).
            onNodeWithTag("chip-puntos").assertExists()
            onNodeWithText("⭐ 1,240 puntos").assertExists()
            onNodeWithText("= RD$1,240.00").assertExists()
            waitFor { has("21 puntos", substring = true) }
            onNodeWithText("No da puntos").assertExists()
            // Usar puntos de María: 1,000.
            onNodeWithText("⭐ Usar puntos de María").assertExists()
            onNodeWithText("Tiene 1,240 = RD$1,240.00").assertExists()
            onNode(hasTestTag("puntos-usar")).tap(); settle()
            onNode(hasTestTag("puntos-chip-1000")).tap(); settle()
            waitFor { onNodeWithTag("puntos-descuento").let { runCatching { it.assertExists(); true }.getOrDefault(false) } && has("RD$1,000.00") }
            onNodeWithTag("falta-por-pagar").assertTextEquals("RD$1,360.00")
            // Lo pagado con puntos no da puntos: gana 11.
            waitFor { has("11 puntos", substring = true) }
            // Menos del mínimo: dice por qué y no deja cobrar.
            onNode(hasTestTag("puntos-a-usar")).performTextReplacement("150"); settle()
            waitFor { has("Los puntos se usan desde 200") }
            onNode(hasText("Cobrar · ", substring = true)).assertIsNotEnabled()
        }
        // Cobrar con 1,000 puntos y el resto en efectivo.
        app(s, false) {
            waitFor { has("Cobrar venta") }
            onNode(hasTestTag("puntos-usar")).tap(); settle()
            onNode(hasTestTag("puntos-chip-1000")).tap(); settle()
            waitFor { has("Cobrar · RD$1,360.00", substring = true) }
            onNode(hasText("Cobrar · RD$1,360.00", substring = true)).tap()
            waitFor { s.g.repo.db.saleQueries.selectBetween(0, Long.MAX_VALUE).executeAsList().isNotEmpty() }
        }
        val r = s.g.repo
        val sale = r.db.saleQueries.selectBetween(0, Long.MAX_VALUE).executeAsList().single()
        val info = runBlocking { r.pointsOfSale(sale.id) }!!
        assertEquals(1_000, info.used); assertEquals(100_000, info.usedMoney); assertEquals(11, info.earned); assertEquals(251, info.balance)
        assertEquals(136_000, sale.received)
        assertTrue(r.db.bankQueries.paysBySale(sale.id).executeAsList().all { it.amount == 136_000L })
        r.close()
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

    /** Cobrar con el carrito y la clienta, en celular (412 × 1800) o computadora (1280 × 1400): ventanas altas para no desplazar. */
    private fun app(s: Sample, phone: Boolean, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 1800 else 1280 to 1400
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(s.g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    app.clearCart()
                    s.cart.forEach { app.cart.add(it) }
                    app.cartClient = s.maria
                    app.selectTab(Screen.Pos); app.open(Screen.Checkout)
                    state = app
                }
            }
            settle()
            block(state!!)
        }
    }
}
