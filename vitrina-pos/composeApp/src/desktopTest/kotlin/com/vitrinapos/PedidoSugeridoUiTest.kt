package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Pack
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SupplierOrders
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.platform.Platform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pedido sugerido por proveedor (1.97): una tarjeta por proveedor con lo que hace falta, cambiar o quitar una fila, enviar
 * por WhatsApp (con el teléfono del proveedor, o copiar/compartir si no tiene), el PDF y "Convertir en compra" (el pedido
 * por recibir que llena la compra y se quita al registrarla). Capturas con -Dscreenshots=<carpeta>.
 */
@OptIn(ExperimentalTestApi::class)
class PedidoSugeridoUiTest {
    /** El equipo con WhatsApp y compartir de mentira: guarda lo que se abrió y lo que se copió. */
    class FakePlatform(base: DesktopPlatform) : Platform by base {
        val urls = mutableListOf<String>()
        val shared = mutableListOf<String>()
        override fun openUrl(url: String): Boolean { urls += url; return true }
        override fun shareText(text: String, title: String) { shared += text }
    }

    class Sample(val g: AppGraph, val fake: FakePlatform, val rica: Long, val abc: Long, val leche: Long, val jugo: Long, val menta: Long)

    companion object {
        fun sample(tag: String): Sample {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
            val fake = FakePlatform(DesktopPlatform())
            val g = AppGraph(fake)
            val r = g.repo
            var rica = 0L; var abc = 0L; var leche = 0L; var jugo = 0L; var menta = 0L
            runBlocking {
                r.saveSettings(BusinessType.COLMADO.apply(r.settings.value).copy(
                    businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", requireCash = false, whatsappCountry = "1",
                    modTaller = false, modImei = false, modVariants = false,
                ))
                r.metaPut("deviceName", "Caja 1")
                r.saveUser(null, "Juan Pérez", "2468", Roles.ADMIN, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                rica = r.saveSupplier(null, "Distribuidora Rica", "Pedro", "809-555-0101", "", "", "", "")
                abc = r.saveSupplier(null, "Almacenes ABC", "", "", "", "", "", "")
                fun d(n: String, sp: Long?, cost: Long, stock: Double, min: Double = 0.0, packs: List<Pack>? = null) =
                    ProductDraft(null, n, "", null, sp, cost, cost * 13 / 10, stock, min, "und", true, true, null, "", packs = packs)
                leche = r.saveProduct(d("Leche Rica 1 L", rica, 5_500, 371.0))
                val desl = r.saveProduct(d("Leche deslactosada Rica", rica, 6_500, 124.0))
                jugo = r.saveProduct(d("Jugo Rica naranja", rica, 4_000, 30.0, min = 30.0))
                menta = r.saveProduct(d("Menta Halls", abc, 100, 250.0, packs = listOf(Pack("Funda", 100.0, 14_500))))
                val galleta = r.saveProduct(d("Galletas Club", abc, 1_000, 40.0, packs = listOf(Pack("Paquete", 6.0, 7_500), Pack("Caja", 24.0, 28_000))))
                val pan = r.saveProduct(d("Pan de agua", null, 500, 50.0, min = 60.0))
                r.saveProduct(d("Arroz Selecto 5 lb", null, 20_000, 300.0))
                fun p(id: Long) = r.db.productQueries.selectById(id).executeAsOne()
                // La última compra de leche fue a 58.00.
                r.savePurchase(null, "Distribuidora Rica", "", "", Time.now(), listOf(PurchaseLine(leche, 1.0, 5_800)), 0, "Contado", "")
                // Lo vendido en 60 días: 6 leches, 2 deslactosadas y 4 mentas por día; el jugo se agotó.
                r.recordSale(listOf(CartLine.of(p(leche), 360.0), CartLine.of(p(desl), 120.0), CartLine.of(p(jugo), 30.0), CartLine.of(p(menta), 240.0),
                    CartLine.of(p(galleta), 36.0), CartLine.of(p(pan), 10.0)), null, 0, PaymentMethods.CASH, 100_000_000, null)
            }
            return Sample(g, fake, rica, abc, leche, jugo, menta)
        }
    }

    private fun ComposeUiTest.settle() { repeat(8) { mainClock.advanceTimeBy(250) } }

    private fun ComposeUiTest.waitFor(ms: Long = 15_000, what: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { mainClock.advanceTimeBy(100); if (what()) return; Thread.sleep(30) }
        assertTrue(what(), "no pasó a tiempo")
    }

    /** En pantalla, "6/día" va pegado (con un separador invisible). */
    private fun ComposeUiTest.has(text: String) = onAllNodesWithText(text.replace("/día", "/\u2060día"), substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.open(g: AppGraph, go: (AppState) -> Unit): () -> AppState {
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                go(a); app = a
            }
        }
        settle()
        return { app!! }
    }

    private fun toReorder(a: AppState) { a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.Reorder) }

    /** Un botón dentro de la tarjeta de un proveedor. */
    private fun ComposeUiTest.inCard(card: String, text: String) =
        onNode(hasText(text, substring = true) and hasAnyAncestor(hasTestTag(card)))

    private fun stock(s: Sample, id: Long) = s.g.repo.db.productQueries.selectById(id).executeAsOne().stock

    private fun decoded(url: String) = java.net.URLDecoder.decode(url.substringAfter("?text="), "UTF-8")

    /** Una tarjeta por proveedor (y "Sin proveedor"), cambiar la cantidad, quitar una fila y WhatsApp con el teléfono o copiando. */
    @Test
    fun tarjetasPorProveedorEditarYWhatsApp() = runDesktopComposeUiTest(width = 1440, height = 2200) {
        val s = sample("pedido-sugerido-ui")
        val app = open(s.g, ::toReorder)
        waitFor { has("Pedido sugerido · Distribuidora Rica") }
        assertTrue(has("Pedido sugerido · Almacenes ABC"))
        assertTrue(has(SupplierOrders.NO_SUPPLIER))
        assertEquals(1, onAllNodesWithTag("pedido-${s.rica}").fetchSemanticsNodes().size)
        assertEquals(1, onAllNodesWithTag("pedido-sin").fetchSemanticsNodes().size)
        // Por defecto, 30 días: 6 por día → 180 leches; el jugo agotado (en rojo, "agotado").
        assertTrue(has("agotado · se venden 0.5/día"))
        assertTrue(has("hay 12 · se venden 6/día"))
        // La menta va por funda: 4 por día x 30 = 120, hay 10 → 2 fundas (200).
        assertTrue(onAllNodes(hasText("fundas", substring = true) and hasAnyAncestor(hasTestTag("pedido-${s.abc}"))).fetchSemanticsNodes().isNotEmpty())
        assertTrue(has("(200)"))
        // 15 días.
        onNodeWithText("15 días").performClick()
        waitFor { has("Que alcance para 15 días") }
        // Cambia la leche a 80 y quita el jugo.
        onNodeWithTag("pedir-${s.leche}").performTextClearance()
        onNodeWithTag("pedir-${s.leche}").performTextInput("80")
        onNodeWithContentDescription("Quitar Jugo Rica naranja").performClick()
        settle()
        assertTrue(has("Quitaste 1 · volver a ponerlos"))
        inCard("pedido-${s.rica}", "Enviar por WhatsApp").performClick()
        settle()
        val url = s.fake.urls.single()
        assertTrue(url.startsWith("https://wa.me/18095550101?text="), url)
        val text = decoded(url)
        assertTrue(text.startsWith("Pedido de Colmado La Esquina\nFecha: ${Time.date(Time.now())}\nPara: Distribuidora Rica\n"), text)
        assertTrue("• 80 und · Leche Rica 1 L" in text, text)
        assertTrue("• 26 und · Leche deslactosada Rica" in text, text)
        assertTrue("Jugo" !in text, "el que se quitó no va")
        assertTrue(text.endsWith("Gracias."))
        // Sin teléfono: se copia (en la computadora) y lo dice.
        inCard("pedido-${s.abc}", "Enviar por WhatsApp").performClick()
        settle()
        assertEquals(1, s.fake.urls.size, "sin teléfono no abre WhatsApp")
        val copied = s.fake.shared.single()
        assertTrue("• 1 funda (100) · Menta Halls" in copied, copied)
        assertTrue("Para: Almacenes ABC" in copied)
        assertTrue(has("El proveedor no tiene teléfono: el pedido se copió"))
        // Volver a poner el jugo.
        onNodeWithText("Quitaste 1 · volver a ponerlos").performClick()
        settle()
        assertTrue(onAllNodesWithTag("pedir-${s.jugo}").fetchSemanticsNodes().isNotEmpty())
        assertEquals(Screen.Reorder, app().current)
        s.g.repo.close()
    }

    /** El PDF abre en el visor de la app; "Convertir en compra" guarda el pedido por recibir y llena la compra; al registrarla se quita. */
    @Test
    fun pdfYConvertirEnCompra() = runDesktopComposeUiTest(width = 1440, height = 2200) {
        val s = sample("pedido-sugerido-compra")
        val app = open(s.g, ::toReorder)
        waitFor { has("Pedido sugerido · Distribuidora Rica") }
        inCard("pedido-${s.abc}", "PDF").performClick()
        waitFor { app().current is Screen.PdfViewer }
        val pdf = app().current as Screen.PdfViewer
        assertTrue(File(pdf.path).length() > 1000)
        assertTrue(pdf.title.contains("Almacenes ABC"))
        val doc = org.apache.pdfbox.Loader.loadPDF(File(pdf.path)).use { org.apache.pdfbox.text.PDFTextStripper().getText(it) }
        assertTrue("PEDIDO" in doc && "Almacenes ABC" in doc && "Último costo" in doc && "2 fundas (200)" in doc && "ESTIMADO" in doc, doc)
        // La hoja como imagen, para mirarla.
        System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }?.let { d ->
            org.apache.pdfbox.Loader.loadPDF(File(pdf.path)).use { pd ->
                javax.imageio.ImageIO.write(org.apache.pdfbox.rendering.PDFRenderer(pd).renderImageWithDPI(0, 110f), "png", File(d, "pedido-pdf.png"))
            }
        }
        app().back()
        waitFor { app().current == Screen.Reorder }
        settle()
        // Convertir en compra la de Distribuidora Rica.
        inCard("pedido-${s.rica}", "Convertir en compra").performClick()
        waitFor { app().current is Screen.StockEntry }
        val entry = app().current as Screen.StockEntry
        val order = assertNotNull(s.g.repo.db.purchaseOrderQueries.all().executeAsList().singleOrNull())
        assertEquals(order.id, entry.orderId)
        assertEquals(s.rica, order.supplierId)
        assertEquals("Distribuidora Rica", order.supplierName)
        val lines = SupplierOrders.parse(order.lines).associateBy { it.productId }
        assertEquals(168.0, lines.getValue(s.leche).qty, "6 por día x 30 días, menos las 12 que hay")
        assertEquals(5_800, lines.getValue(s.leche).cost, "el último costo")
        assertEquals(30.0, lines.getValue(s.jugo).qty)
        waitFor { has("Pedido por recibir") }
        assertTrue(has("Todavía no entra al inventario"))
        // La compra viene llena: proveedor y productos con su costo; la existencia no ha cambiado.
        assertTrue(has("Leche Rica 1 L"))
        assertEquals(12.0, stock(s, s.leche))
        // "Guardar pedido" vuelve sin registrar.
        onNodeWithText("Guardar pedido").performClick()
        waitFor { app().current == Screen.Reorder }
        assertNotNull(s.g.repo.db.purchaseOrderQueries.byId(order.id).executeAsOneOrNull())
        // Compras muestra el pedido por recibir; al tocarlo se abre Recibir mercancía (74) y, desde ahí, la compra a mano.
        app().open(Screen.Purchases)
        waitFor { has("Pedido #${order.id} · Distribuidora Rica") }
        onNodeWithText("Pedido #${order.id} · Distribuidora Rica").performClick()
        waitFor { app().current == Screen.ReceiveGoods(order.id) }
        waitFor { has("¿Prefieres la compra a mano? Abrirla") }
        onNodeWithText("¿Prefieres la compra a mano? Abrirla").performClick()
        waitFor { (app().current as? Screen.StockEntry)?.orderId == order.id }
        settle()
        onNodeWithText("Registrar compra ·", substring = true).performClick()
        waitFor { app().current is Screen.PurchaseDetail }
        assertNull(s.g.repo.db.purchaseOrderQueries.byId(order.id).executeAsOneOrNull(), "el pedido se quita al registrar la compra")
        assertEquals(180.0, stock(s, s.leche))
        s.g.repo.close()
    }

    /**
     * El pedido sugerido es de Inventario en todos los negocios (no solo en la farmacia): un colmado lo abre y no se cierra
     * al cambiar los módulos; sin el permiso Compras no se ve.
     */
    @Test
    fun enTodosLosNegociosYConPermiso() = runDesktopComposeUiTest(width = 412, height = 1800) {
        val s = sample("pedido-sugerido-permiso")
        runBlocking { s.g.repo.saveUser(null, "Ana Cajera", "1357", Roles.CASHIER, true) }
        val app = open(s.g, ::toReorder)
        waitFor { has("Pedido sugerido · Distribuidora Rica") }
        assertTrue(app().allows(Screen.Reorder))
        // Cambiar un módulo no lo saca de la pantalla (antes solo era de la farmacia).
        runBlocking { s.g.repo.updateSettings { it.copy(modQuotes = !it.modQuotes) } }
        settle(); settle()
        assertEquals(Screen.Reorder, app().current)
        // Una cajera sin Compras: ni el botón en Inventario ni la pantalla.
        app().repo.currentUser.value = app().repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.CASHIER }
        settle()
        assertTrue(!app().allows(Screen.Reorder))
        s.g.repo.close()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val s = sample("pedido-sugerido-capturas")
        val order = runBlocking {
            s.g.repo.savePurchaseOrder(null, s.abc, "", listOf(SupplierOrders.orderLine(s.menta, 2.0, Pack("Funda", 100.0, 14_500), 100)))
        }
        data class Shot(val name: String, val w: Int, val h: Int, val act: (AppState) -> Unit)
        val shots = listOf(
            Shot("pedido-pc", 1440, 1350, ::toReorder),
            Shot("pedido-celular", 412, 2300, ::toReorder),
            Shot("pedido-celular-arriba", 412, 900, ::toReorder),
            Shot("compra-desde-pedido-celular", 412, 1100) { a -> toReorder(a); a.open(purchaseEntry(s, order)) },
            Shot("compra-desde-pedido-pc", 1440, 1000) { a -> toReorder(a); a.open(purchaseEntry(s, order)) },
            Shot("compras-por-recibir-celular", 412, 800) { a -> a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.Purchases) },
        )
        for (sh in shots) {
            val dens = if (sh.w < 600) 2f else 1.25f
            ImageComposeScene((sh.w * dens).toInt(), (sh.h * dens).toInt(), Density(dens)) {
                App(s.g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    sh.act(app)
                }
            }.use { sc ->
                var t = 0L
                repeat(90) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(35) }
                File(dir, "${sh.name}.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        s.g.repo.close()
    }

    private fun purchaseEntry(s: Sample, id: Long) = purchaseOrderEntryFor(s.g, id)
}

/** La compra de un pedido por recibir (para las capturas). */
fun purchaseOrderEntryFor(g: AppGraph, id: Long): Screen.StockEntry =
    com.vitrinapos.ui.screens.purchaseOrderEntry(g.repo.db.purchaseOrderQueries.byId(id).executeAsOne())
