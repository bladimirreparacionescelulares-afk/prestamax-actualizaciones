package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.pdf.DocPdf
import com.vitrinapos.pdf.SalePdf
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** ITBIS por producto: ficha con las 3 opciones, carrito con varias tasas, ticket y factura con el desglose. */
class ItbisShots {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    private class Shop(val g: AppGraph, val ids: List<Long>)

    private fun shop(): Shop {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("itbisshots").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        val ids = runBlocking {
            repo.saveSettings(repo.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, modTaller = false, currencySymbol = "RD$"))
            repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            repo.openCashSession(0)
            fun d(name: String, code: String, price: Long, taxable: Boolean, rate: Double) =
                ProductDraft(null, name, code, null, null, price * 7 / 10, price, 40.0, 5.0, "und", taxable, true, null, "", taxRate = rate)
            val ids = listOf(
                repo.saveProduct(d("Refresco Coca-Cola 20 oz", "7501031311309", 11_000, true, 18.0)),
                repo.saveProduct(d("Yogurt Yoplait fresa", "7460100100018", 18_500, true, 16.0)),
                repo.saveProduct(d("Café Santo Domingo 1 lb", "7460170100015", 29_000, true, 16.0)),
                repo.saveProduct(d("Arroz Campo 5 lb", "7460115100017", 21_000, false, 0.0)),
            )
            repo.products.first { it.size >= 4 }
            ids
        }
        return Shop(g, ids)
    }

    private fun cart(app: AppState, ids: List<Long>) {
        val ps = app.repo.products.value
        app.addToCart(ps.first { it.id == ids[0] }, 2.0)
        ids.drop(1).forEach { id -> app.addToCart(ps.first { it.id == id }) }
    }

    @Test
    fun ticketYFacturaConVariasTasas(): Unit = runBlocking {
        val shop = shop()
        val repo = shop.g.repo
        val ps = repo.products.value
        val lines = listOf(CartLine.of(ps.first { it.id == shop.ids[0] }, 2.0)) + shop.ids.drop(1).map { id -> CartLine.of(ps.first { it.id == id }) }
        val saleId = repo.recordSale(lines, null, 0, PaymentMethods.CASH, 100_000, null)
        val sale = repo.saleById(saleId)!!
        val items = repo.saleItems(saleId)
        assertEquals(9_908, sale.tax)
        val text = Ticket.forSale(repo.settings.value, sale, items).preview()
        assertTrue(text.contains("ITBIS 18% (G)") && text.contains("33.56"), text)
        assertTrue(text.contains("ITBIS 16% (R)") && text.contains("65.52"), text)
        assertTrue(text.contains("(exento E: 210.00)"), text)
        assertTrue(text.contains("G = gravado 18% · R = reducido 16% · E = exento"), text)
        val amounts = SalePdf.doc(repo.settings.value, sale, items, null, null).amounts.map { it.label to it.value }
        assertTrue(("ITBIS 18 %" to "33.56") in amounts && ("ITBIS 16 %" to "65.52") in amounts && ("Exento" to "210.00") in amounts, "$amounts")

        // Una venta de una sola tasa sale como siempre: sin letras ni leyenda.
        val one = repo.recordSale(listOf(CartLine.of(ps.first { it.id == shop.ids[0] })), null, 0, PaymentMethods.CASH, 20_000, null)
        val plain = Ticket.forSale(repo.settings.value, repo.saleById(one)!!, repo.saleItems(one)).preview()
        assertTrue(plain.contains("ITBIS 18% incl."), plain)
        assertFalse(plain.contains("(G)") || plain.contains("gravado 18%"), plain)
        val oneAmounts = SalePdf.doc(repo.settings.value, repo.saleById(one)!!, repo.saleItems(one), null, null).amounts.map(DocPdf.Amount::label)
        assertEquals(1, oneAmounts.count { it.startsWith("ITBIS") })

        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return@runBlocking
        File(dir, "itbis-ticket-80mm.txt").writeText(text)
        File(dir, "itbis-ticket-58mm.txt").writeText(Ticket.forSale(repo.settings.value.copy(paperWidthMm = 58), sale, items).preview())
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val shop = shop()
        val g = shop.g
        fun user(app: AppState) { app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first() }
        val yogurt = shop.ids[1]
        scene(dir, "itbis-ficha-cel", 412, 2150) { App(g) { user(it); it.open(Screen.ProductForm(yogurt)) } }
        scene(dir, "itbis-ficha-pc", 1280, 1800) { App(g) { user(it); it.open(Screen.ProductForm(yogurt)) } }
        scene(dir, "itbis-carrito-pc", 1280, 800) { App(g) { app -> user(app); cart(app, shop.ids); app.selectTab(Screen.Pos) } }
        scene(dir, "itbis-cobrar-cel", 412, 1100) { App(g) { app -> user(app); cart(app, shop.ids); app.selectTab(Screen.Pos); app.open(Screen.Checkout) } }
        scene(dir, "itbis-catalogo-pc", 1280, 700) { App(g) { app -> user(app); app.clearCart(); app.selectTab(Screen.Catalog) } }
        scene(dir, "itbis-catalogo-cel", 412, 800) { App(g) { app -> user(app); app.clearCart(); app.selectTab(Screen.Catalog) } }
        scene(dir, "itbis-cambiar-pc", 900, 600) {
            com.vitrinapos.ui.theme.VitrinaTheme(false) {
                com.vitrinapos.ui.screens.BulkTaxDialog(3, onDismiss = {}, initial = com.vitrinapos.data.Itbis.Choice.REDUCED, onConfirm = {})
            }
        }
    }
}
