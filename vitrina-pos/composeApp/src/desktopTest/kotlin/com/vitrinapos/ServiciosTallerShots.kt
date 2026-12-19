package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.AskPrice
import com.vitrinapos.data.AskPrices
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.WorkshopPreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Servicios con precio y costo al vender y piezas y servicios dentro de la orden del taller (la maqueta aprobada): la ficha
 * del servicio, la ventana al venderlo, el ticket con el detalle, la sección "Piezas y servicios" de la orden, agregar y
 * quitar una pieza y el reporte del taller. Y las capturas:
 *   ./gradlew :composeApp:desktopTest --tests '*ServiciosTaller*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
@OptIn(ExperimentalTestApi::class)
class ServiciosTallerShots {

    private class Data(val g: AppGraph, val lib: Long, val oled: Long, val incell: Long, val order: Long, val empty: Long)

    private fun graph(tag: String, dir: File = Files.createTempDirectory(tag).toFile()): Data {
        System.setProperty("vitrina.dataDir", dir.path)
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        return runBlocking {
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(
                businessName = "Celulares El Punto", onboarded = true, currencySymbol = "RD$", requireCash = false,
                modVariants = false, taxRate = 18.0, pricesIncludeTax = true,
            ))
            r.metaPut("deviceName", "Caja 1")
            r.saveUser(null, "Ana Martínez", "2468", Roles.ADMIN, true)
            r.currentUser.value = admin(g)
            fun d(name: String, cost: Long, price: Long, stock: Double) = ProductDraft(null, name, "", null, null, cost, price, stock, 0.0, "und", true, true, null, "")
            val oled = r.saveProduct(d("Pantalla A15 OLED", 180_000, 350_000, 3.0))
            val incell = r.saveProduct(d("Pantalla A15 Incell", 95_000, 220_000, 5.0))
            r.saveProduct(d("Pantalla A15s", 160_000, 330_000, 0.0))
            val bat = r.saveProduct(d("Batería iPhone 11", 70_000, 150_000, 6.0))
            val port = r.saveProduct(d("Puerto de carga tipo C", 15_000, 60_000, 12.0))
            val lib = r.saveProduct(ProductDraft(null, "Liberar Red Doctor SIM", "", null, null, 120_000, 200_000, 0.0, 0.0, "servicio", true, false, null, "",
                isService = true, askPrice = AskPrice(true, "Modelo / IMEI")))
            r.saveProduct(ProductDraft(null, "Desbloqueo de cuenta", "", null, null, 0, 80_000, 0.0, 0.0, "servicio", true, false, null, "", isService = true))
            // La última liberación, hace 9 días (para "Último: …").
            val p = r.productById(lib)!!
            val s = r.recordSale(listOf(AskPrices.line(p, 200_000, 120_000, "Samsung A15 · 356789101234567")), null, 0, PaymentMethods.CASH, 200_000, null)
            r.driver.execute(null, "UPDATE sale SET createdAt = ? WHERE id = ?", 2) { bindLong(0, Time.now() - 9 * 86_400_000L); bindLong(1, s) }
            // La orden de la maqueta: pantalla del inventario y la liberación; la mano de obra es lo que queda del presupuesto.
            val order = r.saveRepair(RepairDraft(clientName = "Juan Pérez", brand = "Samsung", model = "A15", problem = "Cambio de pantalla",
                estimate = 620_000, deposit = 100_000))
            r.setRepairStatus(order, RepairStatus.REPAIRING)
            r.addRepairLine(order, oled, 1.0, 350_000)
            r.addRepairLine(order, lib, 1.0, 220_000, 135_000, detail = "Samsung A15 · 356789101234567")
            // Otras del mes (para el reporte): una entregada con sus piezas.
            val other = r.saveRepair(RepairDraft(clientName = "Rosa Díaz", brand = "Apple", model = "iPhone 11", problem = "Batería y puerto", estimate = 350_000))
            r.addRepairLine(other, bat, 3.0, 150_000)
            r.addRepairLine(other, port, 2.0, 60_000)
            r.setRepairStatus(other, RepairStatus.READY)
            val o = r.repairById(other)!!
            r.deliverRepair(other, listOf(CartLine(null, "Reparación iPhone 11", o.repairCode(), 1.0, 0, 0, true, null, false)), true, PaymentMethods.CASH, 570_000, "", emptyList())
            val empty = r.saveRepair(RepairDraft(clientName = "Pedro Gil", brand = "Samsung", model = "A15", problem = "Pantalla rota", estimate = 400_000))
            Data(g, lib, oled, incell, order, empty)
        }
    }

    private fun com.vitrinapos.db.RepairOrder.repairCode() = com.vitrinapos.data.repairCode(number)
    private fun admin(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }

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
    private fun ComposeUiTest.click(text: String, scroll: Boolean = true, exact: Boolean = false) =
        onAllNodes(hasText(text, substring = !exact) and hasClickAction()).onFirst().also { if (scroll) runCatching { it.performScrollTo() } }.performClick()

    private fun ComposeUiTest.start(g: AppGraph, setup: (AppState) -> Unit = {}): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = admin(g)
                a.selectTab(Screen.Pos)
                app = a; setup(a)
            }
        }
        settle()
        return app!!
    }

    // ---------------- A · Precio y costo al vender ----------------

    @Test
    fun fichaDelServicioConPrecioYCostoAlVender() = runDesktopComposeUiTest(1280, 1000) {
        val d = graph("ficha-servicio")
        val g = d.g
        val other = g.repo.products.value.first { it.name == "Desbloqueo de cuenta" }
        start(g) { it.open(Screen.ProductForm(id = other.id)) }
        waitTag("precio-al-vender-switch")
        assertFalse(has(hasText("Costo de referencia")))
        onAllNodes(hasTestTag("precio-al-vender-switch")).onFirst().performClick()
        waitText("Precio de referencia")
        waitText("Ideal para liberaciones")
        onAllNodes(hasSetTextAction() and hasText("Pedir un detalle (opcional)", substring = true)).onFirst().performScrollTo().performTextInput("Correo / IMEI")
        waitText("Correo / IMEI")
        // En la computadora, Guardar está arriba a la derecha.
        click("Guardar", exact = true)
        until("se guardó") { g.repo.db.productQueries.selectById(other.id).executeAsOne().let { it.askPrice == 1L && it.askDetail == "Correo / IMEI" } }
        g.repo.close()
    }

    @Test
    fun alVenderPreguntaCuantoCobrasYCuantoCosto() = runDesktopComposeUiTest(1280, 900) {
        val d = graph("vender-liberar")
        val g = d.g
        val app = start(g)
        val lib = g.repo.products.value.first { it.id == d.lib }
        // Tocarlo (o escanearlo) no lo agrega directo: abre la ventana.
        assertFalse(app.addToCart(lib))
        assertEquals(d.lib, app.askPricePicker)
        waitTag("precio-al-vender")
        waitText("Último: Samsung A15 · IMEI …4567 · costo 1,200 · cobrado 2,000 (hace 9 días)")
        onAllNodes(hasSetTextAction() and hasText("Modelo / IMEI", substring = true)).onFirst().performTextInput("Samsung A15 · 356789101234567")
        settle()
        onAllNodes(hasSetTextAction() and hasText("Te costó", substring = true)).onFirst().performTextClearance()
        onAllNodes(hasSetTextAction() and hasText("Te costó", substring = true)).onFirst().performTextInput("1350")
        settle()
        onAllNodes(hasSetTextAction() and hasText("Cobras", substring = true)).onFirst().performTextClearance()
        onAllNodes(hasSetTextAction() and hasText("Cobras", substring = true)).onFirst().performTextInput("2200")
        waitText("Ganancia RD$850 (62 %)")
        click("Agregar al carrito", scroll = false)
        until("al carrito") { app.cart.any { it.productId == d.lib } }
        val line = app.cart.single { it.productId == d.lib }
        assertEquals(220_000, line.price)
        assertEquals(135_000, line.cost)
        assertEquals("Samsung A15 · 356789101234567", line.detail)
        assertEquals(null, app.askPricePicker)
        // Una segunda liberación va en otra línea (cada una con su detalle).
        app.addAskPriced(lib, 300_000, 190_000, "iPhone 12")
        assertEquals(2, app.cart.count { it.productId == d.lib })
        waitText("iPhone 12")
        g.repo.close()
    }

    /** El ticket lleva el detalle debajo de la línea, con el IMEI tapado (58 y 80 mm, los dos diseños). */
    @Test
    fun ticketConElDetalle() {
        val d = graph("ticket-detalle")
        val r = d.g.repo
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val lib = runBlocking { r.productById(d.lib)!! }
        val id = runBlocking { r.recordSale(listOf(AskPrices.line(lib, 220_000, 135_000, "Samsung A15 · 356789101234567")), null, 0, PaymentMethods.CASH, 220_000, null) }
        val sale = runBlocking { r.saleById(id)!! }
        val items = runBlocking { r.saleItems(id) }
        for (mm in listOf(58, 80)) for (design in listOf("CLASSIC", "MODERN")) {
            val t = Ticket.forSale(r.settings.value.copy(paperWidthMm = mm, ticketDesign = design), sale, items)
            val text = t.preview()
            assertTrue("Samsung A15 · IMEI …4567" in text, text)
            assertFalse("356789101234567" in text, text)
            t.lines.forEach { l -> assertTrue(l.text.length <= t.cols(l.style), "Muy ancha ($mm mm $design): '${l.text}'") }
            dir?.let { File(it, "ticket-liberacion-${mm}mm-${design.lowercase()}.txt").writeText(text) }
        }
        r.close()
    }

    // ---------------- B · Piezas y servicios en la orden ----------------

    @Test
    fun laPiezaSaleDelInventarioYSeDana() = runDesktopComposeUiTest(1280, 1100) {
        val d = graph("orden-pieza")
        val g = d.g
        start(g) { it.open(Screen.RepairDetail(d.empty)) }
        waitTag("orden-piezas")
        click("+ Pieza del inventario")
        waitTag("pieza-del-inventario")
        waitText("Agotada")
        click("Pantalla A15 Incell", scroll = false)
        settle()
        click("Usar en esta orden", scroll = false)
        until("salió del inventario") { g.repo.stockAt(d.incell) == 4.0 }
        val move = g.repo.db.stockMoveQueries.selectByProduct(d.incell).executeAsList().first { it.type == MoveType.WORKSHOP }
        assertTrue(move.note.startsWith("Taller REP-"))
        waitText("Inventario")
        onAllNodes(hasContentDescription("Quitar Pantalla A15 Incell")).onFirst().performClick()
        waitTag("quitar-pieza")
        waitText("¿Qué pasó con la pieza?")
        click("Se dañó · va a mermas", scroll = false)
        settle()
        click("Quitar", scroll = false, exact = true)
        until("quedó en mermas") { runBlocking { g.repo.lossesBetween(0, Long.MAX_VALUE) }.any { it.productId == d.incell } }
        assertEquals(4.0, g.repo.stockAt(d.incell))
        assertTrue(runBlocking { g.repo.repairLinesOf(d.empty) }.isEmpty())
        g.repo.close()
    }

    @Test
    fun laOrdenMuestraLoQueDebeYLaGanancia() = runDesktopComposeUiTest(1280, 1400) {
        val d = graph("orden-resumen")
        val g = d.g
        start(g) { it.open(Screen.RepairDetail(d.order)) }
        waitTag("orden-piezas")
        waitText("RD$6,200.00")
        waitText("RD$5,200.00")
        waitText("RD$3,150.00")
        waitText("RD$3,050.00")
        waitText("La ganancia solo la ve quien tiene permiso de ver costos.")
        waitText("Samsung A15 · IMEI …4567")
        g.repo.close()
    }

    // ---------------- Capturas ----------------

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(name: String, w: Int, h: Int, content: @Composable () -> Unit) {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
            val img = sc.render(t)
            dir?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            guia?.let { d -> img.encodeToData(EncodedImageFormat.WEBP, 80)?.let { File(d, "$name.webp").writeBytes(it.bytes) } }
        }
    }

    private fun app(g: AppGraph, name: String, w: Int, h: Int, setup: (AppState) -> Unit) = scene(name, w, h) {
        App(g) { a -> a.repo.currentUser.value = admin(g); setup(a) }
    }

    /** Las capturas (con -Dscreenshots y, para la guía, -Dguia); sin carpeta igual se pinta, para ver que nada se rompe. */
    @Test
    fun capturas() {
        val d = graph("servicios-taller-shots")
        val g = d.g
        try {
            for ((suffix, w) in listOf("pc" to 1280, "celular" to 412)) {
                val pc = suffix == "pc"
                app(g, "servicio-ficha-$suffix", w, if (pc) 1050 else 2000) { it.selectTab(Screen.Pos); it.open(Screen.ProductForm(id = d.lib)) }
                app(g, "servicio-vender-$suffix", w, if (pc) 800 else 900) { it.clearCart(); it.selectTab(Screen.Pos); it.askPricePicker = d.lib }
                app(g, "taller-piezas-orden-$suffix", w, if (pc) 1150 else 2300) { it.selectTab(Screen.Taller); it.open(Screen.RepairDetail(d.order)) }
                WorkshopPreview.part = true; WorkshopPreview.partQuery = "pantalla a15"; WorkshopPreview.partPick = d.oled
                app(g, "taller-piezas-agregar-$suffix", w, if (pc) 900 else 1000) { it.selectTab(Screen.Taller); it.open(Screen.RepairDetail(d.order)) }
                WorkshopPreview.part = false; WorkshopPreview.partQuery = ""; WorkshopPreview.partPick = null
                WorkshopPreview.removeFirst = true
                app(g, "taller-piezas-quitar-$suffix", w, if (pc) 800 else 900) { it.selectTab(Screen.Taller); it.open(Screen.RepairDetail(d.order)) }
                WorkshopPreview.removeFirst = false
                app(g, "taller-piezas-reporte-$suffix", w, if (pc) 800 else 1000) { it.selectTab(Screen.Taller); it.open(Screen.WorkshopReport) }
            }
            runBlocking { g.repo.setRepairStatus(d.order, RepairStatus.READY) }
            app(g, "taller-piezas-entregar-pc", 1280, 1200) { it.selectTab(Screen.Taller); it.open(Screen.RepairDeliver(d.order)) }
            app(g, "taller-piezas-entregar-celular", 412, 1700) { it.selectTab(Screen.Taller); it.open(Screen.RepairDeliver(d.order)) }
        } finally {
            WorkshopPreview.part = false; WorkshopPreview.removeFirst = false; WorkshopPreview.partPick = null; WorkshopPreview.partQuery = ""
            g.repo.close()
        }
    }
}
