package com.vitrinapos

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ComboItem
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PromoDraft
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.Roles
import com.vitrinapos.data.promoList
import com.vitrinapos.data.savePromo
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.PromoPreview
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DayOfWeek
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Promociones (la maqueta aprobada): Catálogo → Promociones con "Nueva promoción", y Vender con el 3x2 y el combo aplicados
 * solos, el aviso de la que falta, el cupón, "Ahorró …" y el ticket. Capturas (computadora 2016×1260 a 1.4 y celular 824×1784 a 2):
 *   ./gradlew :composeApp:desktopTest --tests '*PromocionesShots*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
@OptIn(ExperimentalTestApi::class)
class PromocionesShots {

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
            val lacteos = r.saveCategory(null, "Lácteos", 0xFF2563C9L)
            val desayuno = r.saveCategory(null, "Desayuno", 0xFFB86E00L)
            fun d(name: String, code: String, cat: Long, cost: Long, price: Long) = ProductDraft(null, name, code, cat, null, cost, price, 100.0, 2.0, "und", true, true, null, "")
            val malta = r.saveProduct(d("Malta Morena 12 oz", "MAL-12", bebidas, 2_400, 4_500))
            val lata = r.saveProduct(d("Malta Morena lata", "MAL-LT", bebidas, 2_600, 5_000))
            val pan = r.saveProduct(d("Pan sobao", "PAN-01", desayuno, 1_000, 2_500))
            val salami = r.saveProduct(d("Salami Induveca 1 lb", "SAL-01", desayuno, 15_000, 22_500))
            val queso = r.saveProduct(d("Queso de freír 1 lb", "QUE-01", desayuno, 11_000, 16_500))
            r.saveProduct(d("Yogurt Yoplait", "YOG-01", lacteos, 5_000, 8_500))
            val vino = r.saveProduct(d("Vino tinto Gato Negro", "VIN-01", bebidas, 30_000, 60_000))
            // Las de la maqueta: el 3x2 de la malta, el combo, lácteos los miércoles (hoy no), el cupón, el pan de la tarde y la de Navidad (terminó).
            val notToday = DayOfWeek.entries.first { it != com.vitrinapos.data.Time.local(com.vitrinapos.data.Time.now()).date.dayOfWeek }
            r.savePromo(PromoDraft(name = "Navidad: 2da botella a mitad", kind = Promotions.SECOND, productIds = listOf(vino), pct = 50, startOn = "2025-12-01", endOn = "2025-12-31"))
            r.savePromo(PromoDraft(name = "Pan de la tarde −30 % después de las 3", kind = Promotions.HOURS, productIds = listOf(pan), pct = 30, fromMin = 15 * 60, toMin = 23 * 60 + 59))
            r.savePromo(PromoDraft(name = "Cupón BIENVENIDO: 10 % primera compra", kind = Promotions.COUPON, code = "BIENVENIDO", pct = 10, oncePerClient = true))
            r.savePromo(PromoDraft(name = "Cupón VERANO: RD$50 menos", kind = Promotions.COUPON, code = "VERANO", amount = 5_000))
            r.savePromo(PromoDraft(name = "Lácteos −10 % los ${Promotions.dayNames[notToday.ordinal]}", kind = Promotions.CATEGORY, categoryId = lacteos, pct = 10, days = Promotions.dayBit(notToday)))
            r.savePromo(PromoDraft(name = "Combo desayuno: pan + salami + queso", kind = Promotions.COMBO, items = listOf(ComboItem(pan), ComboItem(salami), ComboItem(queso)), amount = 35_000))
            r.savePromo(PromoDraft(name = "Malta Morena: lleva 3, paga 2", kind = Promotions.XY, productIds = listOf(malta, lata), buy = 3, pay = 2, endOn = "2026-12-31".takeIf { it >= com.vitrinapos.data.Time.local(com.vitrinapos.data.Time.now()).date.toString() } ?: ""))
        }
        return g
    }

    private fun admin(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
    private fun AppGraph.p(name: String) = repo.db.productQueries.selectActive().executeAsList().first { it.name == name }

    private fun ComposeUiTest.until(what: String, ms: Long = 15_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            mainClock.advanceTimeBy(50)
            if (runCatching(ok).getOrDefault(false)) return
            if (System.currentTimeMillis() > end) { shot("fallo-" + what.take(20).filter { it.isLetterOrDigit() }); throw AssertionError("No salió: $what") }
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
                    a.selectTab(Screen.Pos)
                    app = a; setup(a)
                }
            }
        }
        settle()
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

    /** El carrito de la maqueta: 5 maltas (3x2 y le falta 1 para otra), el combo y 2 yogures (lácteos: hoy no). */
    private fun cart(g: AppGraph, app: AppState) {
        app.clearCart()
        app.cart += CartLine.of(g.p("Malta Morena 12 oz"), 5.0)
        app.cart += CartLine.of(g.p("Pan sobao"))
        app.cart += CartLine.of(g.p("Salami Induveca 1 lb"))
        app.cart += CartLine.of(g.p("Queso de freír 1 lb"))
        app.cart += CartLine.of(g.p("Yogurt Yoplait"), 2.0)
    }

    // ---------------- Pruebas ----------------

    /** Vender: el 3x2 y el combo se aplican solos; el aviso, el ahorro, el cupón y el cobro con el ticket. */
    @Test
    fun ventaConTresPorDosYCombo() = runDesktopComposeUiTest(1280, 1600) {
        val g = graph("promo-venta")
        val app = start(g) { cart(g, it) }
        until("promociones cargadas") { app.promoCart.promos.size == 7 }
        // La hora del pan de la tarde no cuenta (no hay pan suelto: va en el combo).
        waitText("🏷️ Lleva 3, paga 2 · −RD$45.00")
        waitText("🥪 Combo desayuno · RD$350.00 (antes 415.00)")
        waitText("💡 Le falta 1 Malta para otra promo 3x2. Díselo al cliente.")
        waitText("Ahorró RD$110.00 en promociones")
        assertTrue(has(hasText("(hoy no)", substring = true)), "lácteos: la de otro día sale en gris")
        assertEquals(70_000, g.repo.totalsFor(app.promoCart.lines(), 0).total)
        waitText("Cobrar RD$700.00")
        // Cupón de RD$50: se aplica solo al escribir el código.
        onNode(hasSetTextAction() and hasText("Cupón", substring = true)).performTextInput("verano"); settle()
        waitText("🎟️ VERANO: −RD$50.00")
        waitText("Ahorró RD$160.00 en promociones")
        waitText("Cobrar RD$650.00")
        // El de 1 vez por cliente pide el cliente.
        onNode(hasSetTextAction() and hasText("Cupón", substring = true)).performTextReplacement("BIENVENIDO"); settle()
        waitText("Elige el cliente: este cupón es de 1 vez por cliente")
        onNode(hasSetTextAction() and hasText("Cupón", substring = true)).performTextReplacement("VERANO"); settle()
        waitText("🎟️ VERANO: −RD$50.00")
        // Cobrar.
        app.open(Screen.Checkout); settle()
        waitText("Cobrar · RD$650.00")
        onAllNodes(hasText("Cobrar · RD$650.00", substring = true) and hasClickAction()).onFirst().performClick()
        until("se guardó la venta") { app.current is Screen.SaleDetail }
        val saleId = (app.current as Screen.SaleDetail).id
        val sale = runBlocking { g.repo.saleById(saleId) }!!
        assertEquals(65_000, sale.total)
        val items = runBlocking { g.repo.saleItems(saleId) }
        assertEquals("Promo lleva 3 paga 2 + Cupón VERANO", items.first().promo)
        assertTrue(items.filter { it.name != "Malta Morena 12 oz" && it.name != "Yogurt Yoplait" }.all { it.promo.startsWith("Combo desayuno") })
        assertTrue(app.cart.isEmpty() && app.promoCart.coupon.isEmpty(), "el cupón se borra con el carrito")
        val text = Ticket.forSale(g.repo.settings.value.copy(ticketDesign = "DASHED", paperWidthMm = 80), sale, items).preview()
        assertTrue(Regex("Promo lleva 3 paga 2 \\+ Cupón VERANO +-").containsMatchIn(text), text)
        assertTrue(Regex("Combo desayuno").containsMatchIn(text), text)
        assertTrue(Regex("Ahorraste +160\\.00").containsMatchIn(text), text)
        assertTrue(Regex("650\\.00").containsMatchIn(text), text)
        // Cuántas veces se usó cada una.
        val uses = runBlocking { g.repo.promoList() }.associate { it.name to it.uses }
        assertEquals(1, uses["Malta Morena: lleva 3, paga 2"]); assertEquals(1, uses["Combo desayuno: pan + salami + queso"]); assertEquals(1, uses["Cupón VERANO: RD$50 menos"])
        g.repo.close()
    }

    /** Catálogo → Promociones → Nueva promoción: lleva 3, paga 2 con la ganancia; pausar y borrar. */
    @Test
    fun crearPausarYBorrar() = runDesktopComposeUiTest(1280, 1400) {
        val g = graph("promo-crear")
        start(g) { it.selectTab(Screen.Catalog) }
        waitTag("tab-promociones"); tap("tab-promociones")
        waitText("Malta Morena: lleva 3, paga 2")
        waitText("Terminó"); waitText("Hoy no"); waitText("Activa")
        tap("nueva-promo")
        waitText("¿Qué tipo?")
        tap("tipo-${Promotions.XY}")
        onNode(hasTestTag("campo-Productos")).performClick(); settle()
        waitText("Productos de la promoción")
        tap("elegir-${g.p("Yogurt Yoplait").id}")
        tap("productos-listo")
        waitText("La caja la aplica sola: al pasar la 3ra Yogurt, la más barata sale gratis. Ganancia con la promo: RD$20 por cada 3 (sigue por encima del costo ✓).")
        // 2x1 queda debajo del costo: aviso naranja y pregunta antes de guardar.
        onNode(hasSetTextAction() and hasText("Lleva")).performTextReplacement("2")
        onNode(hasSetTextAction() and hasText("Paga")).performTextReplacement("1"); settle()
        waitTag("promo-aviso-costo")
        tap("guardar-promo")
        waitText("¿Guardar debajo del costo?")
        onAllNodes(hasText("Sí, guardar") and hasClickAction()).onFirst().performClick(); settle()
        until("se guardó") { runBlocking { g.repo.promoList() }.any { it.name == "Yogurt Yoplait: lleva 2, paga 1" } }
        val p = runBlocking { g.repo.promoList() }.first { it.name == "Yogurt Yoplait: lleva 2, paga 1" }
        assertEquals(2, p.d.buy); assertEquals(1, p.d.pay)
        waitText("Yogurt Yoplait: lleva 2, paga 1")
        tap("promo-menu-${p.id}"); tap("promo-pausar")
        until("pausada") { runBlocking { g.repo.promoList() }.first { it.id == p.id }.paused }
        waitText("Pausada")
        tap("promo-menu-${p.id}"); tap("promo-borrar")
        onAllNodes(hasText("Borrar") and hasClickAction()).onFirst().performClick(); settle()
        until("borrada") { runBlocking { g.repo.promoList() }.none { it.id == p.id } }
        g.repo.close()
    }

    // ---------------- Capturas de la maqueta ----------------

    @Test fun capturaPromocionesPc() = runDesktopComposeUiTest(2016, 1260) { promos("pc", 1.4f) }
    @Test fun capturaPromocionesCelular() = runDesktopComposeUiTest(824, 1784) { promos("cel", 2f) }
    @Test fun capturaCajaPc() = runDesktopComposeUiTest(2016, 1260) { caja("pc", 1.4f) }
    @Test fun capturaCajaCelular() = runDesktopComposeUiTest(824, 1784) { caja("cel", 2f) }

    private fun ComposeUiTest.promos(suffix: String, density: Float) {
        val g = graph("shot-promos-$suffix")
        PromoPreview.reset()
        PromoPreview.formOpen = true
        PromoPreview.draft = PromoDraft(name = "", kind = Promotions.XY, productIds = listOf(g.p("Malta Morena 12 oz").id, g.p("Malta Morena lata").id), buy = 3, pay = 2, endOn = "2026-12-31")
        start(g, density) { it.selectTab(Screen.Catalog); it.open(Screen.Promotions) }
        waitText("Nueva promoción")
        waitTag("promo-aviso")
        shot("2a-promociones-$suffix", guia = if (suffix == "pc") "promociones-nueva-pc" else null)
        PromoPreview.reset()
        g.repo.close()
    }

    private fun ComposeUiTest.caja(suffix: String, density: Float) {
        val g = graph("shot-caja-$suffix")
        val app = start(g, density) { cart(g, it); if (suffix != "pc") it.open(Screen.Checkout) }
        until("promociones cargadas") { app.promoCart.promos.size == 7 }
        waitText("Ahorró RD$110.00 en promociones")
        shot("2b-promociones-en-la-caja-$suffix", guia = if (suffix == "cel") "promociones-caja-celular" else null)
        // El ticket de esta venta (texto).
        val items = app.promoCart.lines()
        val sale = runBlocking { g.repo.recordSale(items, null, 0, com.vitrinapos.data.PaymentMethods.CASH, 70_000, null) }
        val text = Ticket.forSale(g.repo.settings.value.copy(ticketDesign = "DASHED", paperWidthMm = 58), runBlocking { g.repo.saleById(sale) }!!, runBlocking { g.repo.saleItems(sale) }).preview()
        assertTrue("AHORRASTE" in text.uppercase(), text)
        System.getProperty("screenshots")?.let { File(it).mkdirs(); File(it, "2b-ticket-$suffix.txt").writeText(text) }
        g.repo.close()
    }

    /** El ticket con promociones en los 10 diseños, 58 y 80 mm: cada línea cabe y dice su promoción. */
    @Test
    fun ticketConPromocionesEnTodosLosDisenos() {
        val g = graph("promo-ticket")
        val r = g.repo
        val promos = runBlocking { r.promoList() }
        fun line(name: String, q: Double) = CartLine.of(g.p(name), q)
        val cart = listOf(line("Malta Morena 12 oz", 3.0), line("Pan sobao", 1.0), line("Salami Induveca 1 lb", 1.0), line("Queso de freír 1 lb", 1.0))
        val res = Promotions.apply(cart.mapIndexed { i, l -> Promotions.itemOf(i, l, g.p(l.name)) }, promos, com.vitrinapos.data.Time.now())
        val (sale, items) = runBlocking {
            val id = r.recordSale(Promotions.saleLines(cart, res), null, 0, com.vitrinapos.data.PaymentMethods.CASH, 50_000, null)
            r.saleById(id)!! to r.saleItems(id)
        }
        assertEquals(9_000 + 35_000L, sale.total)
        for (design in Ticket.Design.entries) for (mm in listOf(58, 80)) {
            val t = Ticket.forSale(r.settings.value.copy(ticketDesign = design.name, paperWidthMm = mm), sale, items)
            val text = t.preview()
            val where = "${design.title} $mm mm"
            assertTrue(Regex("Promo lleva 3 paga 2[ .]+-45\\.00").containsMatchIn(text), "$where:\n$text")
            assertTrue("Combo desayuno" in text, "$where:\n$text")
            assertTrue("135.00" in text, "$where: la malta con su precio normal\n$text")
            assertTrue("Ahorraste" in text && "110.00" in text, "$where:\n$text")
            assertTrue("440.00" in text, "$where: el total cobrado\n$text")
            t.lines.filter { it.qr == null && it.barcode == null && !it.logo }.forEach { l -> assertTrue(t.aligned(l).length <= t.cols(l.style), "No cabe ($where): '${t.aligned(l)}'") }
        }
        r.close()
    }
}
