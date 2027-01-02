package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.EnvaseLinkIn
import com.vitrinapos.data.Envases
import com.vitrinapos.data.Pack
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.envaseMovesOk
import com.vitrinapos.data.saveEnvaseType
import com.vitrinapos.data.setProductEnvases
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import com.vitrinapos.data.envaseTicketForSale
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Envases retornables en la pantalla (la maqueta aprobada): en Cobrar, el depósito debajo de cada producto, "¿Trajo envases?"
 * con − y + y el total de RD$3,060; "🍺 Devolver envases" en Vender (sale de la caja); la pantalla Envases con el camión
 * (la diferencia a la cuenta del proveedor); "Lleva envase" en la ficha del producto y el bloque del ticket en los 10 diseños.
 */
@OptIn(ExperimentalTestApi::class)
class EnvasesUiTest {
    class Shop(val g: AppGraph, val casco: Long, val botella: Long, val huacal: Long, val presidente: Long, val refresco: Long, val supplier: Long, val juan: Long)

    companion object {
        /** El súper de la maqueta: Presidente con su casco (y la caja de 24 con su huacal) y el refresco de 2 L con su botella. */
        fun shop(name: String): Shop {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
            val g = AppGraph(DesktopPlatform())
            return runBlocking {
                val r = g.repo
                r.saveSettings(BusinessType.SUPER.apply(r.settings.value).copy(businessName = "Súper La Esquina", onboarded = true, currencySymbol = "RD$",
                    requireCash = false, taxRate = 18.0, pricesIncludeTax = true, themeMode = "LIGHT", printerId = ""))
                r.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
                val cn = r.saveSupplier(null, "Cervecería Nacional", "", "", "", "", "", "")
                val emb = r.saveSupplier(null, "Embotelladora", "", "", "", "", "", "")
                val casco = r.saveEnvaseType(null, "Casco Presidente 650 ml", "🍺", 2_500, cn, 24)
                r.saveEnvaseType(null, "Casco One 355 ml", "🍺", 2_000, cn, 24)
                val botella = r.saveEnvaseType(null, "Botella 2 L", "🥤", 2_000, emb)
                val huacal = r.saveEnvaseType(null, "Caja de 24 (huacal)", "📦", 15_000, cn)
                val pres = r.saveProduct(ProductDraft(null, "Cerveza Presidente 650 ml", "PRES", null, cn, 12_000, 20_000, 288.0, 0.0, "und", true, true, null, "",
                    packs = listOf(Pack("Caja", 24.0, 450_000))))
                val ref = r.saveProduct(ProductDraft(null, "Refresco Country Club 2 L", "CC2", null, emb, 6_000, 9_000, 60.0, 0.0, "und", true, true, null, ""))
                r.setProductEnvases(pres, listOf(EnvaseLinkIn("", casco), EnvaseLinkIn("Caja", huacal)))
                r.setProductEnvases(ref, listOf(EnvaseLinkIn("", botella)))
                val juan = r.saveClient(null, "Juan Pérez", "8095550101", "", "", "", "")
                Shop(g, casco, botella, huacal, pres, ref, cn, juan)
            }
        }

        fun AppState.fillCart(sh: Shop, brought: Int = 0) {
            val pres = repo.products.value.first { it.id == sh.presidente }
            val ref = repo.products.value.first { it.id == sh.refresco }
            clearCart()
            cart.add(CartLine.of(pres, 12.0)); cart.add(CartLine.of(ref, 6.0))
            cartClient = repo.db.clientQueries.selectById(sh.juan).executeAsOne()
            if (brought > 0) cartEnvBack[sh.casco] = brought
        }
    }

    @Test
    fun cobrarConEnvasesYLosQueTrajo() {
        val sh = shop("envases-cobrar")
        val g = sh.g
        for (phone in listOf(true, false)) app(g, phone, { it.fillCart(sh); it.selectTab(Screen.Pos); it.open(Screen.Checkout) }) {
            waitFor { has("¿Trajo envases?") }
            onNodeWithText("↳ Envase Presidente 650 ml (depósito)").assertExists()
            onNodeWithText("↳ Envase 2 L (depósito)").assertExists()
            // Sin envases devueltos: 2,940 + 300 + 120.
            waitFor { has("RD$3,360.00") }
            repeat(12) { onNode(hasTestTag("envase-${sh.casco}-mas")).tap(); settle() }
            waitFor { has("El cliente trajo envases") }
            onNodeWithText("12 cascos Presidente 650 ml").assertExists()
            waitFor { has("RD$3,060.00") }
            onNodeWithText("Cobrar · RD$3,060.00").assertExists()
            if (!phone) {
                onNodeWithText("Cobrar · RD$3,060.00").tap()
                waitFor { runBlocking { g.repo.db.saleQueries.selectRecent(5).executeAsList() }.isNotEmpty() }
            }
        }
        val sale = g.repo.db.saleQueries.selectRecent(5).executeAsList().single()
        assertEquals(294_000, sale.total)
        assertEquals(306_000, g.repo.db.bankQueries.paysBySale(sale.id).executeAsList().single().amount)
        assertEquals(mapOf(sh.casco to (12L to 0L), sh.botella to (0L to 6L)), Envases.balances(g.repo.envaseMovesOk()))
        // El ticket: los depósitos aparte del total de la venta, lo que trajo y lo que le queda.
        val tk = Ticket.forSale(g.repo.settings.value, sale, g.repo.db.saleQueries.itemsBySale(sale.id).executeAsList(), envases = g.repo.envaseTicketForSale(sale.id, sale.clientId)).preview()
        assertTrue(tk.contains("Envases devueltos (12)"), tk)
        assertTrue(tk.contains("3,060.00"), tk)
        assertTrue(tk.contains("Le quedan 6 envases 2 L (RD$120 si los devuelve)"), tk)
        g.repo.close()
    }

    @Test
    fun devolverEnvasesSinComprar() {
        val sh = shop("envases-devolver")
        val g = sh.g
        runBlocking { g.repo.openCashSession(100_000) }
        app(g, false, { it.selectTab(Screen.Pos) }) {
            waitFor { has("🍺 Devolver envases") }
            onNode(hasTestTag("devolver-envases")).tap(); settle()
            repeat(3) { onNode(hasTestTag("envase-${sh.botella}-mas")).tap(); settle() }
            waitFor { has("Dar RD$60.00") }
            onNode(hasTestTag("devolver-dar")).tap()
            waitFor { runBlocking { g.repo.expectedCash(g.repo.db.cashSessionQueries.selectOpen(g.repo.deviceId).executeAsOne()) } == 94_000L }
        }
        g.repo.close()
    }

    @Test
    fun pantallaEnvasesYElCamion() {
        val sh = shop("envases-camion")
        val g = sh.g
        for (phone in listOf(true, false)) app(g, phone, { it.selectTab(Screen.More); it.open(Screen.Envases) }) {
            waitFor { has("Por tipo de envase") }
            onNodeWithText("En la calle (clientes)").assertExists()
            onNodeWithText("Vacíos para devolver").assertExists()
            onNodeWithText("Cuando llega el camión").assertExists()
            // El chip del casco (el último con ese nombre: el primero es la fila de la tabla).
            onAllNodesWithText("🍺 Casco Presidente 650 ml").onLast().tap(); settle()
            onNode(hasTestTag("camion-doy")).performTextReplacement("240"); settle()
            onNode(hasTestTag("camion-trae")).performTextReplacement("288"); settle()
            waitFor { has("Diferencia: 48 cascos nuevos × RD$25 = RD$1,200 de depósito que se suma a la factura del proveedor.") }
            if (!phone) {
                onNode(hasTestTag("camion-guardar")).tap()
                waitFor { g.repo.db.payableQueries.open().executeAsList().any { it.kind == Envases.PAYABLE_KIND } }
            }
        }
        val p = g.repo.db.payableQueries.open().executeAsList().single { it.kind == Envases.PAYABLE_KIND }
        assertEquals(120_000, p.amount); assertEquals(sh.supplier, p.supplierId)
        g.repo.close()
    }

    @Test
    fun llevaEnvaseEnLaFichaDelProducto() {
        val sh = shop("envases-ficha")
        val g = sh.g
        app(g, false, { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm(sh.refresco)) }) {
            waitFor { has("🍺 Lleva envase") }
            onNodeWithText("Al vender 1 se cobran RD$20.00 de depósito.").assertExists()
        }
        g.repo.close()
    }

    @Test
    fun elTicketConEnvasesEnLosDiezDisenos() {
        val sh = shop("envases-ticket")
        val g = sh.g
        val r = g.repo
        val (sale, env) = runBlocking {
            val pres = r.productById(sh.presidente)!!
            val ref = r.productById(sh.refresco)!!
            val id = r.recordSale(listOf(CartLine.of(pres, 12.0), CartLine.of(ref, 6.0)), r.db.clientQueries.selectById(sh.juan).executeAsOne(), 0,
                com.vitrinapos.data.PaymentMethods.CASH, 310_000, null,
                envases = listOf(com.vitrinapos.data.EnvaseQty(sh.casco, 12, 12, 2_500), com.vitrinapos.data.EnvaseQty(sh.botella, 6, 0, 2_000)))
            r.saleById(id)!! to r.envaseTicketForSale(id, sh.juan)
        }
        val items = r.db.saleQueries.itemsBySale(sale.id).executeAsList()
        for (d in Ticket.Design.entries) for (mm in listOf(58, 80)) {
            val t = Ticket.forSale(r.settings.value.copy(ticketDesign = d.name, paperWidthMm = mm), sale, items, envases = env)
            val text = t.preview()
            assertTrue(text.lines().all { it.length <= t.width }, "${d.name} $mm mm:\n$text")
            assertTrue(text.contains("Envases devueltos (12)") && text.contains("Le quedan 6 envases 2 L"), "${d.name} $mm mm:\n$text")
            t.escPos(ascii = false, openDrawer = false)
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

    /** La app completa en celular (412 × 1600) o computadora (1280 × 1300), ventanas altas para no tener que desplazar. */
    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 1900 else 1280 to 1300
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
