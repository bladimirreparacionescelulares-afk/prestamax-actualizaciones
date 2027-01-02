package com.vitrinapos

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.DiscountInfo
import com.vitrinapos.data.OfferInfo
import com.vitrinapos.data.Offers
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Descuento de productos (la maqueta aprobada): "Rebaja del precio" en la ficha con "Descuento (%)", "Poner descuento" a
 * varios en el Catálogo, y Vender con el letrero "−10 %" y el ticket con "Descuento 10 %". Y las capturas de las 3
 * pantallas de la maqueta (computadora 1440×900 a 1.4 y celular 412×892 a 2):
 *   ./gradlew :composeApp:desktopTest --tests '*DescuentoShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
@OptIn(ExperimentalTestApi::class)
class DescuentoShots {

    private fun graph(tag: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toFile().path)
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            r.saveSettings(r.settings.value.copy(
                businessName = "Celulares del Centro", businessType = BusinessType.PHONES.name, onboarded = true, currencySymbol = "RD$", requireCash = false,
                modTaller = false, modImei = false, modVariants = false, taxRate = 18.0, pricesIncludeTax = true,
            ))
            r.metaPut("deviceName", "Caja 1")
            r.saveUser(null, "Ana Martínez", "2468", Roles.ADMIN, true)
            r.currentUser.value = admin(g)
            val cat = r.saveCategory(null, "Accesorios", 0xFF2E7D6BL)
            fun d(name: String, code: String, cost: Long, price: Long, offer: OfferInfo? = null, discount: DiscountInfo? = null) =
                ProductDraft(null, name, code, cat, null, cost, price, 20.0, 2.0, "und", true, true, null, "", offer = offer, discount = discount)
            r.saveProduct(d("Funda iPhone 13 transparente", "FND-013", 30_000, 50_000, discount = DiscountInfo(10)))
            r.saveProduct(d("Cargador 20W", "CRG-020", 40_000, 90_000, offer = OfferInfo(75_000)))
            r.saveProduct(d("Audífonos Bluetooth", "AUD-001", 80_000, 150_000))
            r.saveProduct(d("Protector de pantalla", "PRT-001", 28_000, 30_000))
            r.saveProduct(d("Funda Samsung A54", "FND-054", 20_000, 45_000, offer = OfferInfo(40_000)))
            r.saveProduct(d("Cable USB-C 1 m", "CBL-001", 10_000, 25_000, discount = DiscountInfo(10)))
        }
        return g
    }

    private fun admin(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
    private fun AppGraph.p(name: String) = repo.products.value.first { it.name == name }

    private fun ComposeUiTest.until(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            mainClock.advanceTimeBy(50)
            if (runCatching(ok).getOrDefault(false)) return
            if (System.currentTimeMillis() > end) throw AssertionError("No salió: $what")
            Thread.sleep(20)
        }
    }

    private fun ComposeUiTest.has(m: SemanticsMatcher) = onAllNodes(m).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    private fun ComposeUiTest.waitTag(tag: String) = until(tag) { has(hasTestTag(tag)) }
    private fun ComposeUiTest.waitText(text: String) = until(text) { has(hasText(text, substring = true)) }
    private fun ComposeUiTest.settle() { repeat(4) { mainClock.advanceTimeBy(100) } }
    private fun ComposeUiTest.tap(tag: String) { onNodeWithTag(tag).performClick(); settle() }

    /** La app con [density] (1.4 en la computadora, 2 en el celular): la ventana va en píxeles. */
    private fun ComposeUiTest.start(g: AppGraph, density: Float = 1f, setup: (AppState) -> Unit = {}): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(density)) {
                App(g) { a ->
                    a.repo.currentUser.value = admin(g)
                    a.selectTab(Screen.Pos)
                    app = a; setup(a)
                }
            }
        }
        settle()
        return app!!
    }

    /** Baja con la rueda del mouse (sin performScrollTo, que con el reloj detenido no termina). */
    private fun ComposeUiTest.wheel(lines: Float, at: Offset? = null) {
        onRoot().performMouseInput { moveTo(at ?: center); scroll(lines) }
        repeat(10) { mainClock.advanceTimeBy(60) }
    }

    /** Guarda lo que se ve (con -Dscreenshots y -Dguia). */
    private fun ComposeUiTest.shot(name: String, guia: String? = null) {
        settle(); Thread.sleep(300); settle()
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guiaDir = if (guia != null) System.getProperty("guia")?.let(::File)?.also { it.mkdirs() } else null
        if (dir == null && guiaDir == null) return
        val img = Image.makeFromBitmap((this as SkikoComposeUiTest).captureToImage().asSkiaBitmap())
        dir?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        guiaDir?.let { d -> img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(d, "$guia.webp").writeBytes(it.bytes) } }
    }

    // ---------------- Pruebas ----------------

    /** Ficha: "Descuento (%)" con 10 % → la línea verde → guardar → en Vender, "−10 %" y el precio de antes tachado. */
    @Test
    fun descuentoEnLaFichaYEnVender() = runDesktopComposeUiTest(1280, 1600) {
        val g = graph("desc-ficha")
        val audifonos = g.p("Audífonos Bluetooth")
        val app = start(g) { it.open(Screen.ProductForm(id = audifonos.id)) }
        waitTag("oferta-abrir"); waitText("Agregar")
        tap("oferta-abrir")
        waitTag("rebaja-descuento")
        assertTrue(!has(hasTestTag("descuento-pct")), "sin rebaja hasta elegir")
        waitText("Uno u otro, nunca los dos juntos")
        tap("rebaja-descuento")
        waitTag("descuento-pct")
        tap("descuento-10")
        waitText("Se vende a RD$1,350.00 (antes RD$1,500.00 tachado) · ganancia RD$550.00. Si cambias el precio, el 10 % se calcula solo.")
        // Enter no guarda la ficha (es de pantalla completa).
        onNodeWithTag("descuento-pct").performTextClearance()
        onNodeWithTag("descuento-pct").performTextInput("10\n")
        settle()
        assertEquals(0L, g.repo.db.productQueries.selectById(audifonos.id).executeAsOne().discountPct)
        onAllNodes(hasText("Guardar") and hasClickAction()).onFirst().performClick()
        until("se guardó el descuento") { g.repo.db.productQueries.selectById(audifonos.id).executeAsOne().discountPct == 10L }
        assertEquals(0L, g.repo.db.productQueries.selectById(audifonos.id).executeAsOne().offerPrice)
        // En Vender: el letrero rojo y el precio de antes tachado.
        until("volvió a Vender") { app.current == Screen.Pos }
        waitText("RD$1,350"); waitText("RD$1,500.00")
        until("letrero") { onAllNodes(hasText("−10 %")).fetchSemanticsNodes().size >= 2 }
        app.addToCart(g.p("Audífonos Bluetooth")); settle()
        assertEquals(135_000, app.cart.single().price)
        assertEquals(10, app.cart.single().listPct)
        g.repo.close()
    }

    /** Con la rebaja debajo del costo: el aviso amarillo y la pregunta antes de guardar (no se impide). */
    @Test
    fun debajoDelCostoPregunta() = runDesktopComposeUiTest(1280, 1600) {
        val g = graph("desc-costo")
        val funda = g.p("Funda iPhone 13 transparente")
        start(g) { it.open(Screen.ProductForm(id = funda.id)) }
        waitTag("descuento-pct")
        onNodeWithTag("descuento-pct").performTextClearance()
        onNodeWithTag("descuento-pct").performTextInput("45"); settle()
        waitTag("rebaja-costo")
        waitText("⚠ Ojo: con 45 % se vendería a RD$275.00, debajo del costo (RD$300.00).")
        onAllNodes(hasText("Guardar") and hasClickAction()).onFirst().performClick(); settle()
        waitText("¿Guardar debajo del costo?")
        assertEquals(10L, g.repo.db.productQueries.selectById(funda.id).executeAsOne().discountPct)
        onAllNodes(hasText("Sí, guardar") and hasClickAction()).onFirst().performClick()
        until("guardó con 45 %") { g.repo.db.productQueries.selectById(funda.id).executeAsOne().discountPct == 45L }
        g.repo.close()
    }

    /** Catálogo: elegir varios → "Poner descuento" → 15 % (el protector queda debajo del costo y no se le pone). */
    @Test
    fun ponerDescuentoAVarios() = runDesktopComposeUiTest(1280, 1000) {
        val g = graph("desc-lote")
        start(g) { it.selectTab(Screen.Catalog) }
        lote()
        assertTrue(onAllNodes(hasTestTag("pildora-descuento"), useUnmergedTree = true).fetchSemanticsNodes().size == 2)
        assertTrue(onAllNodes(hasTestTag("pildora-oferta"), useUnmergedTree = true).fetchSemanticsNodes().size == 2)
        tap("lote-poner")
        until("se puso a 5") { g.repo.products.value.count { it.discountPct == 15L } == 5 }
        assertEquals(0L, g.p("Protector de pantalla").discountPct)
        assertEquals(0L, g.p("Cargador 20W").offerPrice, "se le quitó la oferta")
        waitText("No se le puso a Protector de pantalla (debajo del costo)")
        g.repo.close()
    }

    private fun ComposeUiTest.lote() {
        waitText("Catálogo")
        onAllNodes(hasContentDescription("Elegir varios")).onFirst().performClick(); settle()
        onAllNodes(hasText("Elegir todos") and hasClickAction()).onFirst().performClick(); settle()
        waitTag("poner-descuento"); tap("poner-descuento")
        waitText("Poner descuento a 6 productos")
        waitText("Categoría Accesorios · seleccionados en el catálogo")
        tap("lote-15")
        waitText("Poner 15 % a 5 productos")
        waitText("2 de los 6 tienen oferta ahora: se les quita la oferta y queda el descuento.")
        waitText("no se le pone: Protector de pantalla.")
    }

    // ---------------- Capturas de la maqueta ----------------

    @Test fun capturaFichaPc() = runDesktopComposeUiTest(2016, 1260) { ficha("pc", 1.4f) }
    @Test fun capturaFichaCelular() = runDesktopComposeUiTest(824, 1784) { ficha("cel", 2f) }
    @Test fun capturaLotePc() = runDesktopComposeUiTest(2016, 1260) { loteShot("pc", 1.4f) }
    @Test fun capturaLoteCelular() = runDesktopComposeUiTest(824, 1784) { loteShot("cel", 2f) }
    @Test fun capturaVenderPc() = runDesktopComposeUiTest(2016, 1260) { vender("pc", 1.4f) }
    @Test fun capturaVenderCelular() = runDesktopComposeUiTest(824, 1784) { vender("cel", 2f) }
    @Test fun capturaTicketPc() = runDesktopComposeUiTest(2016, 1260) { ticket("pc", 1.4f) }
    @Test fun capturaTicketCelular() = runDesktopComposeUiTest(824, 1784) { ticket("cel", 2f) }

    private fun ComposeUiTest.ficha(suffix: String, density: Float) {
        val g = graph("shot-ficha-$suffix")
        start(g, density) { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm(id = g.p("Funda iPhone 13 transparente").id)) }
        waitTag("descuento-resumen")
        // Hasta que la "Rebaja del precio" quede a la vista.
        var n = 0
        fun top() = onNodeWithTag("oferta-abrir").fetchSemanticsNode().positionInRoot.y
        var last = -1f
        while (n++ < 60 && top() > 140f * density && top() != last) { last = top(); wheel(2f) }
        println("Rebaja del precio arriba en ${top()} px tras $n vueltas")
        shot("1-ficha-descuento-$suffix", guia = "descuento-ficha-${if (suffix == "pc") "pc" else "celular"}")
        g.repo.close()
    }

    private fun ComposeUiTest.loteShot(suffix: String, density: Float) {
        val g = graph("shot-lote-$suffix")
        start(g, density) { it.selectTab(Screen.Catalog) }
        lote()
        shot("2-catalogo-lote-$suffix", guia = "descuento-lote-${if (suffix == "pc") "pc" else "celular"}")
        g.repo.close()
    }

    private fun ComposeUiTest.vender(suffix: String, density: Float) {
        val g = graph("shot-vender-$suffix")
        start(g, density) { it.clearCart(); it.selectTab(Screen.Pos); it.cart += CartLine.of(g.p("Funda iPhone 13 transparente")) }
        waitText("−10 %")
        shot("3-vender-ticket-$suffix")
        g.repo.close()
    }

    /** El ticket de la venta (Ventas → la venta): "1 x 500.00 / Descuento 10 % -50.00" y "Oferta -150.00". */
    private fun ComposeUiTest.ticket(suffix: String, density: Float) {
        val g = graph("shot-ticket-$suffix")
        val sale = runBlocking {
            g.repo.saveSettings(g.repo.settings.value.copy(ticketDesign = "MINIMAL", paperWidthMm = 58))
            g.repo.openCashSession(0)
            g.repo.recordSale(listOf(CartLine.of(g.p("Funda iPhone 13 transparente")), CartLine.of(g.p("Cargador 20W"))), null, 0, PaymentMethods.CASH, 120_000, null)
        }
        val text = Ticket.forSale(g.repo.settings.value, runBlocking { g.repo.saleById(sale) }!!, runBlocking { g.repo.saleItems(sale) }).preview()
        assertTrue(Regex("Descuento 10 %[ .]+-50\\.00").containsMatchIn(text), text)
        assertTrue(Regex("Oferta +-150\\.00").containsMatchIn(text), text)
        assertTrue(Regex("Ahorraste +200\\.00").containsMatchIn(text), text)
        System.getProperty("screenshots")?.let { File(it).mkdirs(); File(it, "3-ticket-descuento.txt").writeText(text) }
        start(g, density) { it.selectTab(Screen.More); it.open(Screen.SaleDetail(sale)) }
        waitText("Descuento 10 %")
        shot("3-vender-ticket-$suffix-venta")
        g.repo.close()
    }

    /** El ticket en los 10 diseños, 58 y 80 mm: el artículo con su precio normal y debajo "Descuento 10 %". */
    @Test
    fun ticketConDescuentoEnTodosLosDisenos() {
        val g = graph("desc-ticket")
        val r = g.repo
        val (sale, items) = runBlocking {
            r.openCashSession(0)
            val id = r.recordSale(listOf(CartLine.of(g.p("Funda iPhone 13 transparente")), CartLine.of(g.p("Cargador 20W"), 2.0), CartLine.of(g.p("Audífonos Bluetooth"))),
                null, 0, PaymentMethods.CASH, 300_000, null)
            r.saleById(id)!! to r.saleItems(id)
        }
        assertEquals(45_000 + 150_000 + 150_000, sale.total)
        for (design in Ticket.Design.entries) for (mm in listOf(58, 80)) {
            val t = Ticket.forSale(r.settings.value.copy(ticketDesign = design.name, paperWidthMm = mm), sale, items)
            val text = t.preview()
            val where = "${design.title} $mm mm"
            assertTrue(Regex("Descuento 10 %[ .]+-50\\.00").containsMatchIn(text), "$where:\n$text")
            assertTrue(Regex("Oferta[ .]+-300\\.00").containsMatchIn(text), "$where:\n$text")
            assertTrue("500.00" in text && "1,800.00" in text, "$where: el precio normal en el artículo\n$text")
            assertTrue("Ahorraste" in text && "350.00" in text, "$where:\n$text")
            assertTrue("3,450.00" in text, "$where: el total cobrado\n$text")
            t.lines.filter { it.qr == null && it.barcode == null && !it.logo }.forEach { l -> assertTrue(t.aligned(l).length <= t.cols(l.style), "No cabe ($where): '${t.aligned(l)}'") }
        }
        assertEquals(Offers.discounted(50_000, 10), items[0].price)
        r.close()
    }
}
