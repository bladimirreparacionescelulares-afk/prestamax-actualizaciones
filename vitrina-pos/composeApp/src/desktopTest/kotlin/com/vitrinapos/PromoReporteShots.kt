package com.vitrinapos

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ComboItem
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PromoDraft
import com.vitrinapos.data.PromoReport
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.promoList
import com.vitrinapos.data.promoReport
import com.vitrinapos.data.savePromo
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.PromoPreview
import com.vitrinapos.ui.screens.PromoReportPreview
import com.vitrinapos.ui.screens.pesos
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Reportes → Promociones ("Lo que rebajaron las promociones", la maqueta aprobada): los cuatro números y la tabla en la
 * computadora, la tarjeta naranja y la lista en el celular, las ventas de una promoción, el Excel y la línea "Usada N veces ·
 * rebajó RD$X este mes" de la lista de Promociones. Capturas (computadora 2016×1260 a 1.4 y celular 824×1784 a 2):
 *   ./gradlew :composeApp:desktopTest --tests '*PromoReporteShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
@OptIn(ExperimentalTestApi::class)
class PromoReporteShots {

    private fun graph(tag: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toFile().path)
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            r.saveSettings(r.settings.value.copy(
                businessName = "Súper La Esquina", businessType = BusinessType.SUPER.name, onboarded = true, currencySymbol = "RD$", requireCash = false,
                modTaller = false, modImei = false, modVariants = false, taxRate = 18.0, pricesIncludeTax = true, themeMode = "LIGHT",
            ))
            r.metaPut("deviceName", "Caja 1")
            r.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
            r.currentUser.value = admin(g)
            val bebidas = r.saveCategory(null, "Bebidas", 0xFF2E7D6BL)
            val carnes = r.saveCategory(null, "Carnes", 0xFFB3261EL)
            val desayuno = r.saveCategory(null, "Desayuno", 0xFFB86E00L)
            fun d(name: String, code: String, cat: Long, cost: Long, price: Long) = ProductDraft(null, name, code, cat, null, cost, price, 500.0, 2.0, "und", true, true, null, "")
            val malta = r.saveProduct(d("Malta Morena 12 oz", "MAL-12", bebidas, 2_400, 4_500))
            val pan = r.saveProduct(d("Pan sobao", "PAN-01", desayuno, 1_000, 2_500))
            val salami = r.saveProduct(d("Salami Induveca 1 lb", "SAL-01", desayuno, 15_000, 22_500))
            val queso = r.saveProduct(d("Queso de freír 1 lb", "QUE-01", desayuno, 11_000, 16_500))
            r.saveProduct(d("Chuleta ahumada 1 lb", "CHU-01", carnes, 12_000, 18_500))
            val arroz = r.saveProduct(d("Arroz Campo 5 lb", "ARR-05", desayuno, 15_000, 21_500))
            val aceite = r.saveProduct(d("Aceite Crisol 32 oz", "ACE-32", desayuno, 18_000, 26_000))
            r.savePromo(PromoDraft(name = "Arroz + aceite", kind = Promotions.COMBO, items = listOf(ComboItem(arroz), ComboItem(aceite)), amount = 43_500))
            r.savePromo(PromoDraft(name = "Carnes 10 %", kind = Promotions.CATEGORY, categoryId = carnes, pct = 10))
            r.savePromo(PromoDraft(name = "Malta Morena 2x1", kind = Promotions.XY, productIds = listOf(malta), buy = 2, pay = 1))
            r.savePromo(PromoDraft(name = "Combo desayuno", kind = Promotions.COMBO, items = listOf(ComboItem(pan), ComboItem(salami), ComboItem(queso)), amount = 35_000))
            r.savePromo(PromoDraft(name = "Cupón VERANO", kind = Promotions.COUPON, code = "VERANO", amount = 5_000))
        }
        return g
    }

    private fun admin(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
    private fun AppGraph.p(name: String) = repo.db.productQueries.selectActive().executeAsList().first { it.name == name }

    /** Una venta con lo que la caja aplica sola (y el cupón, si se dice). */
    private fun AppGraph.sell(vararg lines: Pair<String, Double>, coupon: String = ""): Long = runBlocking {
        val cart = lines.map { (n, q) -> CartLine.of(p(n), q) }
        val res = Promotions.apply(cart.mapIndexed { i, l -> Promotions.itemOf(i, l, p(l.name)) }, repo.promoList(), Time.now(), null, coupon)
        val sale = Promotions.saleLines(cart, res)
        repo.recordSale(sale, null, 0, PaymentMethods.CASH, sale.sumOf { Math.round(it.qty * it.price) } + 10_000, null)
    }

    /** Las ventas del mes: maltas, combos, carnes y el cupón; una devolución y una anulada. */
    private fun AppGraph.sales() {
        repeat(6) { sell("Malta Morena 12 oz" to 4.0) }
        repeat(4) { sell("Pan sobao" to 1.0, "Salami Induveca 1 lb" to 1.0, "Queso de freír 1 lb" to 1.0) }
        repeat(3) { sell("Chuleta ahumada 1 lb" to 3.0) }
        repeat(2) { sell("Arroz Campo 5 lb" to 1.0, "Aceite Crisol 32 oz" to 1.0) }
        sell("Malta Morena 12 oz" to 2.0, "Pan sobao" to 1.0, "Salami Induveca 1 lb" to 1.0, "Queso de freír 1 lb" to 1.0, coupon = "VERANO")
        // Devuelven 2 de las 4 maltas de la primera venta y anulan otra de maltas.
        val first = runBlocking { repo.salesBetween(0, Long.MAX_VALUE) }.minBy { it.id }
        runBlocking { repo.returnSale(first.id, listOf(ReturnLine(repo.saleItems(first.id).first().id, 2.0)), "No la quiso", com.vitrinapos.data.ChangeVouchers.METHOD) }
        val void = sell("Malta Morena 12 oz" to 2.0)
        runBlocking { repo.voidSale(void) }
    }

    private fun ComposeUiTest.until(what: String, ms: Long = 60_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        var first: Throwable? = null
        while (true) {
            mainClock.advanceTimeBy(50)
            val res = runCatching(ok)
            if (first == null) first = res.exceptionOrNull()
            if (res.getOrDefault(false)) return
            if (System.currentTimeMillis() > end) {
                shot("fallo-" + what.take(20).filter { it.isLetterOrDigit() })
                throw AssertionError("No salió: $what", first ?: res.exceptionOrNull())
            }
            Thread.sleep(20)
        }
    }

    private fun ComposeUiTest.has(m: SemanticsMatcher) = onAllNodes(m).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    private fun ComposeUiTest.waitTag(tag: String) = until(tag) { has(hasTestTag(tag)) }
    private fun ComposeUiTest.waitText(text: String) = until(text) { has(hasText(text, substring = true)) }
    private fun ComposeUiTest.settle() { repeat(4) { mainClock.advanceTimeBy(100) } }
    private fun ComposeUiTest.tap(tag: String) { onNodeWithTag(tag).performClick(); settle() }

    private fun ComposeUiTest.start(g: AppGraph, density: Float = 1f, setup: (AppState) -> Unit = {}): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(density)) {
                App(g) { a ->
                    a.repo.currentUser.value = admin(g)
                    app = a; setup(a)
                }
            }
        }
        return app!!
    }

    private fun ComposeUiTest.shot(name: String, guia: String? = null) {
        settle(); Thread.sleep(300); settle()
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guiaDir = if (guia != null) System.getProperty("guia")?.let(::File)?.also { it.mkdirs() } else null
        if (dir == null && guiaDir == null) return
        val img = Image.makeFromBitmap((this as SkikoComposeUiTest).captureToImage().asSkiaBitmap())
        dir?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        guiaDir?.let { d -> img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(d, "$guia.webp").writeBytes(it.bytes) } }
    }

    private fun month(g: AppGraph): PromoReport.Result = runBlocking {
        val (f, t) = PromoReport.range(PromoReport.Period.MONTH, Time.now())
        g.repo.promoReport(f, t)
    }

    // ---------------- Pruebas ----------------

    /** Reportes → Promociones en la computadora: los números, la tabla, las ventas de una y el Excel. */
    @Test
    fun reporteEnLaComputadora() = runDesktopComposeUiTest(1500, 1100) {
        val g = graph("promo-reporte")
        g.sales()
        val r = month(g)
        assertEquals(16, r.sales, "17 ventas con promoción, menos la anulada")
        val sym = "RD$"
        PromoReportPreview.reset()
        val app = start(g) { it.selectTab(Screen.More); it.open(Screen.Reports) }
        // La entrada en Reportes (abajo de los números); se abre como al tocarla.
        waitTag("reportes-promociones")
        runOnIdle { app.open(Screen.PromoReport) }; settle()
        waitText("Lo que rebajaron las promociones")
        waitTag("promo-kpis")
        waitText(pesos(r.saved, sym)); waitText("Ventas con promoción"); waitText(pesos(r.sold, sym)); waitText(pesos(r.profit, sym))
        val malta = r.rows.first { it.name == "Malta Morena 2x1" }
        // 6 ventas de 4 maltas (2 gratis = RD$90) menos la mitad devuelta en una, y 1 de 2 maltas con el cupón.
        assertEquals(6 * 9_000 - 4_500 + 4_500L, malta.saved)
        assertEquals(7, malta.times)
        waitText("Malta Morena 2x1"); waitText("2x1"); waitText("% menos"); waitText("Combo desayuno")
        waitText("Toca una promoción para ver sus ventas.")
        tap("promo-fila-${malta.promoId}")
        waitTag("promo-ventas")
        waitText("7 ventas · rebajó ${pesos(malta.saved, sym)}")
        val saleRow = SemanticsMatcher("venta de la promoción") { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag)?.startsWith("promo-venta-") == true }
        assertEquals(7, onAllNodes(saleRow).fetchSemanticsNodes().size)
        // El Excel: el resumen, la tabla y las ventas.
        val sheets = PromoReport.sheets(r, "Este mes", "Súper La Esquina") { Time.date(it) }
        assertEquals("Lo que rebajaron las promociones · Este mes", sheets[0].second[0][0])
        assertEquals(listOf("Promoción", "Tipo", "Veces", "Rebajado", "Vendido con ella"), sheets[0].second[7])
        assertEquals(r.rows.map { it.name }, sheets[0].second.drop(8).map { it[0] })
        assertEquals(listOf("Malta Morena 2x1", "2x1", "7", String.format(java.util.Locale.US, "%.2f", malta.saved / 100.0)), sheets[0].second.first { it.firstOrNull() == "Malta Morena 2x1" }.take(4))
        assertEquals(16, sheets[1].second.size - 1, "una fila por venta")
        // Se abre como Excel de verdad.
        val back = Sheets.readXlsxSheets(Sheets.writeXlsx(sheets, numeric = PromoReport.NUMERIC))
        assertEquals(listOf("Promociones", "Ventas"), back.map { it.first })
        assertTrue(back[0].second.any { it.firstOrNull() == "Combo desayuno" })
        g.repo.close()
    }

    /** Catálogo → Promociones: cada tarjeta dice "Usada N veces · rebajó RD$X este mes". */
    @Test
    fun listaDicePorMes() = runDesktopComposeUiTest(1280, 1100) {
        val g = graph("promo-lista")
        g.sales()
        val r = month(g)
        PromoPreview.reset()
        start(g) { it.selectTab(Screen.Catalog); it.open(Screen.Promotions) }
        val combo = r.rows.first { it.name == "Combo desayuno" }
        until("la línea del mes") { onAllNodes(hasTestTag("promo-mes-${combo.promoId}"), useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
        waitText("Usada 5 veces · rebajó ${pesos(combo.saved, "RD$")} este mes")
        val cupon = r.rows.first { it.name == "Cupón VERANO" }
        waitText("Usada 1 vez · rebajó RD$50 este mes")
        assertEquals(5_000, cupon.saved)
        g.repo.close()
    }

    /** El celular: la tarjeta naranja, la lista con barras y "Descargar en Excel". */
    @Test
    fun reporteEnElCelular() = runDesktopComposeUiTest(412, 892) {
        val g = graph("promo-reporte-cel")
        g.sales()
        val r = month(g)
        PromoReportPreview.reset()
        start(g) { it.selectTab(Screen.More); it.open(Screen.Reports); it.open(Screen.PromoReport) }
        waitText("Promociones · Este mes")
        until("promo-hero") { has(hasTestTag("promo-hero")) }
        waitText("${r.sales} ventas · vendido ${pesos(r.sold, "RD$")} · ganancia ${pesos(r.profit, "RD$")}")
        waitText("Descargar en Excel")
        assertTrue(has(hasText("7 veces · vendido", substring = true)))
        g.repo.close()
    }

    // ---------------- Capturas ----------------

    @Test fun capturaReportePc() = runDesktopComposeUiTest(2016, 1260) { captura("pc", 1.4f) }
    @Test fun capturaReporteCelular() = runDesktopComposeUiTest(824, 1784) { captura("cel", 2f) }

    private fun ComposeUiTest.captura(suffix: String, density: Float) {
        val g = graph("shot-promo-reporte-$suffix")
        g.sales()
        PromoReportPreview.reset()
        start(g, density) { it.selectTab(Screen.More); it.open(Screen.Reports); it.open(Screen.PromoReport) }
        until("Combo desayuno") { has(hasText("Combo desayuno", substring = true)) }
        shot("3-promociones-reporte-$suffix", guia = if (suffix == "pc") "promociones-reporte-pc" else "promociones-reporte-celular")
        g.repo.close()
    }

    @Test fun capturaListaCelular() = runDesktopComposeUiTest(824, 1784) {
        val g = graph("shot-promo-lista")
        g.sales()
        PromoPreview.reset()
        start(g, 2f) { it.selectTab(Screen.Catalog); it.open(Screen.Promotions) }
        waitText("este mes")
        shot("4-promociones-lista-cel")
        g.repo.close()
    }
}
