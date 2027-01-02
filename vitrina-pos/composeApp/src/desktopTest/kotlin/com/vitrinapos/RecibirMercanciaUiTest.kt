package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.OrderLine
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Receiving
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SupplierOrders
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.ReceivePreview
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Recibir mercancía con el escáner en la pantalla: escanear (el código escrito y Enter, como el lector), lo que llegó a
 * medias, el costo que subió con el precio que gana lo mismo, un código que no se conoce (crear el producto ahí mismo),
 * "Guardar y seguir luego" y seguir, y "Terminar": la compra (existencias), Por pagar, el precio y lo que faltó pendiente en
 * el pedido. En la computadora y el celular.
 */
@OptIn(ExperimentalTestApi::class)
class RecibirMercanciaUiTest {
    private class Data(val g: AppGraph, val order: Long, val leche: Long, val arroz: Long, val aceite: Long, val salsa: Long, val supplier: Long)

    private fun data(): Data {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("recibir-ui").toString())
        val g = AppGraph(DesktopPlatform())
        return runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.SUPER.apply(r.settings.value).copy(businessName = "Súper La Esquina", onboarded = true, currencySymbol = "RD$",
                requireCash = false, taxRate = 18.0, themeMode = "LIGHT"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            val sp = r.saveSupplier(null, "Distribuidora Del Caribe", "", "8095550101", "", "101555551", "", "")
            fun p(name: String, code: String, cost: Long, price: Long, taxable: Boolean = false) =
                runBlocking { r.saveProduct(ProductDraft(null, name, code, null, sp, cost, price, 0.0, 0.0, "und", taxable, true, null, "")) }
            val leche = p("Leche Rica 1 L", "7460001000011", 8_200, 11_000)
            val arroz = p("Arroz Selecto 10 lb", "7460001000028", 54_000, 69_500)
            val aceite = p("Aceite Crisol 1 gl", "7460001000035", 58_500, 76_000)
            val salsa = p("Salsa Victorina", "7460001000042", 3_800, 5_500)
            val order = r.savePurchaseOrder(null, sp, "", listOf(OrderLine(leche, 48.0, 8_200), OrderLine(arroz, 20.0, 54_000), OrderLine(aceite, 12.0, 58_500), OrderLine(salsa, 24.0, 3_800)))
            Data(g, order, leche, arroz, aceite, salsa, sp)
        }
    }

    @Test
    fun recibirEscaneandoGuardarYTerminar() {
        val d = data()
        val r = d.g.repo
        app(d.g, false, { it.selectTab(Screen.More); it.open(Screen.Purchases) }) { app ->
            // En Compras: el pedido por recibir; tocarlo abre Recibir mercancía.
            waitFor { has("Pedido #${d.order} · Distribuidora Del Caribe") }
            onNodeWithText("Pedido #${d.order} · Distribuidora Del Caribe").tap()
            waitFor { app.current == Screen.ReceiveGoods(d.order) }
            waitFor { has("Recibir mercancía") && has("Pedido #${d.order} · Distribuidora Del Caribe") }
            onNodeWithText("Escanea cada producto que llegó…").assertExists()
            assertTrue(has("Por revisar"))
            // Tres leches con el lector.
            repeat(3) { scan("7460001000011") }
            waitFor { has("Último: Leche Rica 1 L ✓") }
            waitFor { has("Faltan 45") }
            // La leche llegó toda: se toca la fila y se escribe.
            setRow(d.leche, qty = "48")
            waitFor { has("Completo") }
            setRow(d.arroz, qty = "18")
            waitFor { has("Faltan 2") }
            // El aceite llegó a RD$612: costo subió, con la ganancia de antes (30 %) va a RD$800.
            setRow(d.aceite, qty = "12", cost = "612")
            waitFor { has("Costo subió") }
            waitFor { has("💲 Costo subió: Aceite Crisol 1 gl") }
            onNodeWithText("De RD$585 a RD$612 (+4.6 %). Ahora lo vendes a RD$760.", substring = true).assertExists()
            onNodeWithText("Subir a RD$800 (misma ganancia 30 %)").assertExists()
            onNodeWithText("Dejar RD$760").assertExists()
            // Un código que no es de ningún producto: se crea ahí mismo y suma 1 ("No estaba en el pedido").
            scan("7460001000059")
            waitFor { has("No conozco este código") }
            onNode(hasTestTag("crear-producto")).tap(); settle()
            waitFor { has("Producto nuevo") }
            field("Nombre").performTextReplacement("Galletas Guarina"); settle()
            field("Costo sin").performTextReplacement("45"); settle()
            field("Precio de venta").performTextReplacement("65"); settle()
            onNode(hasTestTag("guardar-producto")).tap()
            waitFor { has("No estaba en el pedido") }
            // La factura del proveedor y guardar para seguir luego.
            field("Factura del proveedor").performTextReplacement("B0100004521"); settle()
            onNode(hasTestTag("guardar-luego")).tap()
            waitFor { app.current == Screen.Purchases }
            waitFor { has("Recibiendo… 4 de 5", substring = true) }
        }
        val saved = assertNotNull(Receiving.parse(r.db.purchaseOrderQueries.byId(d.order).executeAsOne().receiving))
        assertEquals("B0100004521", saved.ncf)
        assertEquals(48.0, saved.lines.first { it.productId == d.leche }.arrived)
        assertEquals(0.0, r.db.productQueries.selectById(d.leche).executeAsOne().stock, "todavía no entra")
        // Sigue (en este o en otro equipo): todo como se dejó. Terminar con la salsa sin revisar pregunta.
        app(d.g, false, { it.selectTab(Screen.More); it.open(Screen.Purchases); it.open(Screen.ReceiveGoods(d.order)) }) { app ->
            waitFor { has("Último", substring = true).not() && has("Faltan 2") && has("Costo subió") }
            onNode(hasTestTag("terminar")).tap(); settle()
            waitFor { has("¿Terminar de recibir?") }
            onNodeWithText("1 producto del pedido no se ha revisado", substring = true).assertExists()
            // El botón de la ventana (no el de arriba).
            onNode(hasText("Terminar") and !hasTestTag("terminar")).tap()
            waitFor { has("✅ Mercancía recibida") }
            onNodeWithText("Distribuidora Del Caribe · factura B0100004521", substring = true).assertExists()
            onNodeWithText("4 productos · 79 unidades").assertExists()
            onNodeWithText("RD$21,053.10 · vence", substring = true).assertExists()
            onNodeWithText("1 (Aceite Crisol → RD$800)").assertExists()
            onNodeWithText("Faltó mercancía · RD$1,992.00").assertExists()
            onNodeWithText("faltan 2").assertExists()
            onNodeWithText("no llegó (24)").assertExists()
            onNode(hasTestTag("reclamar")).assertExists()
            onNodeWithText("🏷️ Imprimir etiquetas de precio (1)").assertExists()
            onNode(hasTestTag("dejar-pendiente")).tap(); settle()
            waitFor { has("✓ Queda pendiente en el pedido #${d.order}") }
            onNode(hasTestTag("listo")).tap()
            waitFor { app.current == Screen.Purchases }
        }
        // La compra entró: existencias, costo y precio; Por pagar a 30 días; lo que faltó queda en el pedido.
        val leche = r.db.productQueries.selectById(d.leche).executeAsOne()
        val aceite = r.db.productQueries.selectById(d.aceite).executeAsOne()
        assertEquals(48.0, leche.stock); assertEquals(18.0, r.db.productQueries.selectById(d.arroz).executeAsOne().stock)
        assertEquals(12.0, aceite.stock); assertEquals(61_200, aceite.cost); assertEquals(80_000, aceite.price)
        assertEquals(0.0, r.db.productQueries.selectById(d.salsa).executeAsOne().stock)
        val pu = r.db.inventoryQueries.purchases(10).executeAsList().single()
        assertEquals("B0100004521", pu.ncf)
        assertEquals(2_105_310, pu.total, "con el ITBIS de las galletas que se crearon (18 %)")
        assertEquals(pu.total, r.db.payableQueries.byPurchase(pu.id).executeAsList().single().balance)
        val left = assertNotNull(r.db.purchaseOrderQueries.byId(d.order).executeAsOneOrNull(), "queda pendiente")
        assertEquals(listOf(OrderLine(d.arroz, 2.0, 54_000), OrderLine(d.salsa, 24.0, 3_800)), SupplierOrders.parse(left.lines))
        r.close()
    }

    @Test
    fun enElCelular() {
        val d = data()
        app(d.g, true, { it.selectTab(Screen.More); it.open(Screen.Purchases); it.open(Screen.ReceiveGoods(d.order)) }) {
            waitFor { has("Recibir mercancía") }
            onNodeWithText("Escanea cada producto que llegó…").assertExists()
            onNode(hasTestTag("guardar-luego")).assertExists()
            onNode(hasTestTag("terminar")).assertExists()
            scan("7460001000011")
            waitFor { has("Último: Leche Rica 1 L ✓") }
            onNodeWithText("Pedí").assertExists()
            onNodeWithText("Llegó").assertExists()
            assertTrue(!has("Costo"), "en el celular la tabla no lleva la columna del costo")
            onNode(hasTestTag("tarjeta-pedido")).assertExists()
        }
        d.g.repo.close()
    }

    // ---------------- Ayudas ----------------

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    private fun SkikoComposeUiTest.field(label: String): SemanticsNodeInteraction = onNode(hasSetTextAction() and hasText(label, substring = true))
    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }
    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(200) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    /** Lo que hace el lector: el código y Enter en el campo del escáner. */
    private fun SkikoComposeUiTest.scan(code: String) {
        onNode(hasTestTag("escanear")).performTextInput(code)
        onNode(hasTestTag("escanear")).performImeAction()
        settle()
    }

    private fun SkikoComposeUiTest.setRow(id: Long, qty: String, cost: String? = null) {
        onNode(hasTestTag("fila-$id")).tap(); settle()
        waitFor { has("¿Cuántos llegaron?", substring = true) }
        field("¿Cuántos llegaron?").performTextReplacement(qty); settle()
        if (cost != null) { field("Costo por").performTextReplacement(cost); settle() }
        onNode(hasTestTag("listo-fila")).tap(); settle()
    }

    /** La app completa en celular (412 × 1400) o computadora (1440 × 1100), ventanas altas para no tener que desplazar. */
    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        ReceivePreview.reset()
        val (w, h) = if (phone) 412 to 1400 else 1440 to 1100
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
