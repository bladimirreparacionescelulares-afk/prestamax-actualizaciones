package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ClientCredits
import com.vitrinapos.data.OfferInfo
import com.vitrinapos.data.Offers
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Ofertas y saldo a favor (la maqueta aprobada del punto 3): la oferta en la ficha del producto y en Vender, el cobro con
 * "Dejar el cambio como saldo a favor" y con "Usar" el saldo, la ficha del cliente con su historial y sus botones, y la
 * devolución como saldo. Y las capturas:
 *   ./gradlew :composeApp:desktopTest --tests '*OfertasYSaldo*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
@OptIn(ExperimentalTestApi::class)
class OfertasYSaldoShots {

    private fun graph(tag: String, dir: File = Files.createTempDirectory(tag).toFile()): AppGraph {
        System.setProperty("vitrina.dataDir", dir.path)
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            if (r.products.value.isEmpty()) {
                r.saveSettings(r.settings.value.copy(
                    businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", requireCash = false,
                    modTaller = false, modImei = false, modVariants = false, taxRate = 18.0, pricesIncludeTax = true,
                ))
                r.metaPut("deviceName", "Caja 1")
                r.saveUser(null, "Ana Martínez", "2468", Roles.ADMIN, true)
                r.currentUser.value = admin(g)
                val until = Time.local(Time.now()).date.plus(14, DateTimeUnit.DAY).toString()
                r.saveProduct(ProductDraft(null, "Aceite Crisol 1 gl", "7460002", null, null, 13_000, 20_000, 30.0, 0.0, "und", true, true, null, "",
                    offer = OfferInfo(16_500, until)))
                r.saveProduct(ProductDraft(null, "Leche Rica 1 L", "7460003", null, null, 9_000, 11_000, 40.0, 0.0, "und", true, true, null, ""))
                r.saveProduct(ProductDraft(null, "Arroz Selecto 5 lb", "7460001", null, null, 3_800, 18_500, 50.0, 0.0, "und", true, true, null, ""))
                r.saveProduct(ProductDraft(null, "Café Santo Domingo 1 lb", "7460004", null, null, 18_000, 26_000, 20.0, 0.0, "und", true, true, null, "",
                    offer = OfferInfo(22_000)))
                r.saveProduct(ProductDraft(null, "Pan sobao", "7460006", null, null, 600, 1_000, 100.0, 0.0, "und", true, true, null, ""))
                r.saveClient(null, "María Gómez", "809-555-0101", "", "", "", "")
                r.saveClient(null, "Juan Pérez", "809-555-0102", "", "", "", "")
            }
        }
        return g
    }

    private fun admin(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
    private fun AppState.p(name: String) = repo.products.value.first { it.name == name }
    private fun maria(g: AppGraph) = g.repo.db.clientQueries.selectAll().executeAsList().first { it.name == "María Gómez" }
    private fun balance(g: AppGraph) = g.repo.db.clientCreditQueries.balanceOf(maria(g).id).executeAsOne()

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
    private fun ComposeUiTest.click(text: String, scroll: Boolean = true) = onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().also { if (scroll) runCatching { it.performScrollTo() } }.performClick()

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

    @Test
    fun laOfertaEnLaFichaDelProducto() = runDesktopComposeUiTest(1280, 1400) {
        // Ventana alta: con el reloj detenido, performScrollTo anima el desplazamiento y nunca termina; en la ficha
        // nueva "Precio de oferta" queda justo en el borde de una ventana de 900.
        val g = graph("oferta-ficha")
        val leche = g.repo.products.value.first { it.name == "Leche Rica 1 L" }
        start(g) { it.open(Screen.ProductForm(id = leche.id)) }
        // Sin oferta, "Rebaja del precio · Agregar" está plegado: se abre al tocarlo.
        waitTag("oferta-abrir")
        assertTrue(!has(hasTestTag("oferta-precio")))
        onNodeWithTag("oferta-abrir").performScrollTo().performClick(); settle()
        // "Rebaja del precio": sin rebaja hasta elegir "Precio de oferta (RD$)".
        waitTag("rebaja-oferta"); assertTrue(!has(hasTestTag("oferta-precio")))
        onNodeWithTag("rebaja-oferta").performClick(); settle()
        waitTag("oferta-precio")
        onNodeWithTag("oferta-precio").performScrollTo().performTextInput("95")
        val until = Time.local(Time.now()).date.plus(6, DateTimeUnit.DAY)
        onNodeWithTag("oferta-hasta").performTextInput(Offers.input(until))
        // La línea verde: cuánto ahorra y cuándo vuelve al precio normal.
        waitText("El cliente ahorra RD$15.00 (13 %) · vuelve a RD$110 el ${Offers.dayText(until.plus(1, DateTimeUnit.DAY), year = false)}")
        // En la computadora, Guardar está arriba a la derecha.
        onAllNodes(hasText("Guardar") and hasClickAction()).onFirst().performClick()
        until("se guardó la oferta") { g.repo.db.productQueries.selectById(leche.id).executeAsOne().offerPrice == 9_500L }
        assertEquals(until.toString(), g.repo.db.productQueries.selectById(leche.id).executeAsOne().offerUntil)
        g.repo.close()
    }

    @Test
    fun laOfertaNoPuedeSerMayor() = runDesktopComposeUiTest(1280, 1400) {
        // Ventana alta: con el reloj detenido, performScrollTo anima el desplazamiento y nunca termina; en la ficha
        // nueva "Precio de oferta" queda justo en el borde de una ventana de 900.
        val g = graph("oferta-mayor")
        val leche = g.repo.products.value.first { it.name == "Leche Rica 1 L" }
        start(g) { it.open(Screen.ProductForm(id = leche.id)) }
        // Sin oferta, "Rebaja del precio · Agregar" está plegado: se abre al tocarlo.
        waitTag("oferta-abrir")
        assertTrue(!has(hasTestTag("oferta-precio")))
        onNodeWithTag("oferta-abrir").performScrollTo().performClick(); settle()
        // "Rebaja del precio": sin rebaja hasta elegir "Precio de oferta (RD$)".
        waitTag("rebaja-oferta"); assertTrue(!has(hasTestTag("oferta-precio")))
        onNodeWithTag("rebaja-oferta").performClick(); settle()
        waitTag("oferta-precio")
        onNodeWithTag("oferta-precio").performScrollTo().performTextInput("120")
        waitText("Debe ser menor que el precio normal")
        assertTrue(!has(hasTestTag("oferta-resumen")))
        g.repo.close()
    }

    @Test
    fun venderMuestraElPrecioTachadoYElLetrero() = runDesktopComposeUiTest(1280, 800) {
        val g = graph("oferta-vender")
        val app = start(g)
        waitText("Oferta −17 %")
        waitText("RD$165")
        assertTrue(has(hasText("RD$200.00")), "el precio de antes tachado")
        assertTrue(has(hasText("Oferta −15 %")))
        // Al agregarlo, el carrito cobra el de la oferta.
        app.addToCart(app.p("Aceite Crisol 1 gl"))
        settle()
        assertEquals(16_500, app.cart.single().price)
        assertEquals(20_000, app.cart.single().listPrice)
        g.repo.close()
    }

    @Test
    fun cobrarDejandoElCambioComoSaldo() = runDesktopComposeUiTest(1280, 900) {
        val g = graph("saldo-cambio")
        val app = start(g) { a ->
            a.clearCart(); a.cart += CartLine.of(a.p("Arroz Selecto 5 lb")); a.cart += CartLine.of(a.p("Leche Rica 1 L"), 2.0) // RD$405
            a.cartClient = maria(g); a.open(Screen.Checkout)
        }
        waitText("RD$500.00")
        click("RD$500.00")
        waitTag("cobro-dejar-cambio")
        waitText("María Gómez tendrá RD$95.00")
        onNodeWithTag("cobro-dejar-cambio").performClick()
        settle()
        waitText("Cambio · queda de saldo")
        click("Cobrar")
        until("la venta se guardó") { balance(g) == 9_500L }
        val sale = g.repo.db.saleQueries.selectRecent(5).executeAsList().first()
        assertEquals(0, sale.changeDue)
        assertEquals(ClientCredits.CHANGE, g.repo.db.clientCreditQueries.bySale(sale.id).executeAsOne().kind)
        // La venta se guarda primero y la pantalla vacía la venta justo después: en una máquina lenta, un momento más tarde.
        until("se vació la venta") { app.cart.isEmpty() }
        g.repo.close()
    }

    @Test
    fun pagarConElSaldo() = runDesktopComposeUiTest(1280, 900) {
        val g = graph("saldo-usar")
        runBlocking { g.repo.giveClientCredit(maria(g).id, 16_500, "Devolución") }
        start(g) { a ->
            a.clearCart(); a.cart += CartLine.of(a.p("Arroz Selecto 5 lb")); a.cart += CartLine.of(a.p("Leche Rica 1 L"), 2.0) // RD$405
            a.cartClient = maria(g); a.open(Screen.Checkout)
        }
        waitTag("cobro-saldo")
        waitText("RD$165.00 disponibles")
        click("Usar")
        settle()
        waitText("−RD$165.00")
        waitText("Cobrar · RD$240.00")
        click("Cobrar · RD$240.00")
        until("la venta se guardó") { balance(g) == 0L }
        val sale = g.repo.db.saleQueries.selectRecent(5).executeAsList().first()
        assertEquals(16_500, sale.creditPaid)
        assertEquals(40_500, sale.total)
        g.repo.close()
    }

    @Test
    fun laFichaDelClienteConSuSaldo() = runDesktopComposeUiTest(1280, 900) {
        val g = graph("saldo-ficha")
        val m = maria(g)
        runBlocking {
            val p = g.repo.products.value.first { it.name == "Arroz Selecto 5 lb" }
            g.repo.recordSale(listOf(CartLine.of(p)), m, 0, PaymentMethods.CASH, 30_000, null, keepChange = true)
        }
        val number = g.repo.db.saleQueries.selectRecent(1).executeAsList().first().number
        start(g) { it.open(Screen.ClientDetail(m.id)) }
        waitTag("ficha-saldo")
        waitText("Cambio guardado · venta #$number")
        waitText("+115.00")
        click("+ Dar saldo")
        waitTag("saldo-monto")
        onNodeWithTag("saldo-monto").performTextInput("50")
        onNodeWithTag("saldo-nota").performTextInput("Compensación")
        waitText("Tendrá RD$165.00")
        onAllNodes(hasText("Dar saldo") and hasClickAction()).fetchSemanticsNodes().size.let { assertTrue(it >= 1) }
        onAllNodes(hasText("Dar saldo") and hasClickAction()).onFirst().performClick()
        until("se dio el saldo") { balance(g) == 16_500L }
        waitText("Saldo dado")
        // Devolver en efectivo pide la caja abierta.
        click("Devolver en efectivo")
        waitTag("saldo-monto")
        assertTrue(has(hasText("El efectivo sale de la caja abierta", substring = true)))
        g.repo.close()
    }

    @Test
    fun devolverComoSaldoAFavor() = runDesktopComposeUiTest(1280, 900) {
        val g = graph("saldo-devolver")
        val m = maria(g)
        val sale = runBlocking {
            val p = g.repo.products.value.first { it.name == "Leche Rica 1 L" }
            g.repo.recordSale(listOf(CartLine.of(p, 2.0)), m, 0, PaymentMethods.CASH, 22_000, null)
        }
        start(g) { it.open(Screen.SaleReturn(sale)) }
        waitText("Elige qué devuelve el cliente.")
        onAllNodes(hasContentDescription("Más")).onFirst().performClick()
        settle()
        click("Devolver como saldo a favor")
        waitText("Queda en el saldo a favor de María Gómez")
        onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size
        onAllNodes(hasSetTextAction()).onFirst().performTextInput("No la quería")
        settle()
        click("Devolver RD$110.00")
        until("quedó en el saldo") { balance(g) == 11_000L }
        assertEquals(ClientCredits.RETURN, g.repo.db.clientCreditQueries.bySale(sale).executeAsList().single().kind)
        g.repo.close()
    }

    /** El ticket con la oferta, lo ahorrado y el saldo: nada más ancho que el papel (58 y 80 mm). */
    @Test
    fun ticketDeOfertaYSaldo() {
        val g = graph("saldo-ticket")
        val r = g.repo
        val m = maria(g)
        val (sale, items, credits) = runBlocking {
            r.giveClientCredit(m.id, 5_000, "Inicio")
            val aceite = r.products.value.first { it.name == "Aceite Crisol 1 gl" }
            val leche = r.products.value.first { it.name == "Leche Rica 1 L" }
            val id = r.recordSale(listOf(CartLine.of(aceite), CartLine.of(leche, 2.0)), m, 0, PaymentMethods.CASH, 40_000, null, creditPay = 5_000, keepChange = true)
            Triple(r.saleById(id)!!, r.saleItems(id), r.creditOfSale(id))
        }
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        for (mm in listOf(80, 58)) for (design in listOf("CLASSIC", "MODERN")) {
            val s = r.settings.value.copy(paperWidthMm = mm, ticketDesign = design)
            val t = Ticket.forSale(s, sale, items, credits = credits)
            val text = t.preview()
            // El artículo con su precio normal y debajo lo rebajado con la oferta.
            assertTrue(Regex("Oferta +-35\\.00").containsMatchIn(text) && "200.00" in text, text)
            assertTrue(Regex("Ahorraste +35\\.00").containsMatchIn(text), text)
            assertTrue("Pagado con saldo a favor" in text && "Saldo a favor restante" in text, text)
            assertTrue("Cambio a saldo a favor" in text, text)
            t.lines.forEach { l -> assertTrue(l.text.length <= t.cols(l.style), "Muy ancha ($mm mm $design): '${l.text}'") }
            dir?.let { File(it, "ticket-oferta-saldo-${mm}mm-${design.lowercase()}.txt").writeText(text) }
        }
        // El cierre de caja con el saldo recibido y el devuelto.
        runBlocking { r.openCashSession(100_000) }
        runBlocking {
            val p = r.products.value.first { it.name == "Arroz Selecto 5 lb" }
            r.recordSale(listOf(CartLine.of(p)), m, 0, PaymentMethods.CASH, 20_000, null, keepChange = true)
            r.cashOutClientCredit(m.id, 1_000, "Lo pidió")
        }
        val session = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        val sm = runBlocking { r.cashSummary(session) }
        assertEquals(1_500, sm.creditIn)
        assertEquals(1_000, sm.creditOut)
        val close = Ticket.forCashClose(r.settings.value.copy(paperWidthMm = 58), session.openedAt, Time.now(), sm, sm.expected, "Ana", "").preview()
        assertTrue("Saldo a favor recibido" in close && "Saldo a favor devuelto" in close, close)
        dir?.let { File(it, "ticket-cierre-saldo-58mm.txt").writeText(close) }
        r.close()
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

    /** Guarda lo que se ve en la prueba (con -Dscreenshots y -Dguia), a 1 punto por dp. */
    private fun ComposeUiTest.shot(name: String) {
        settle(); Thread.sleep(300); settle()
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        if (dir == null && guia == null) return
        val img = Image.makeFromBitmap((this as SkikoComposeUiTest).captureToImage().asSkiaBitmap())
        dir?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        guia?.let { d -> img.encodeToData(EncodedImageFormat.WEBP, 85)?.let { File(d, "$name.webp").writeBytes(it.bytes) } }
    }

    /** El cobro con el cambio guardado como saldo (lo que muestra la maqueta), en la computadora y en el celular. */
    @Test fun capturaCobroCambioPc() = runDesktopComposeUiTest(1280, 1000) { cobroCambio("pc") }
    @Test fun capturaCobroCambioCelular() = runDesktopComposeUiTest(412, 1400) { cobroCambio("celular") }
    @Test fun capturaCobroUsarPc() = runDesktopComposeUiTest(1280, 1000) { cobroUsar("pc") }
    @Test fun capturaCobroUsarCelular() = runDesktopComposeUiTest(412, 1400) { cobroUsar("celular") }

    private fun ComposeUiTest.cobroCambio(suffix: String) {
        val g = graph("shot-cambio-$suffix")
        start(g) { a ->
            a.clearCart(); a.cart += CartLine.of(a.p("Aceite Crisol 1 gl")); a.cart += CartLine.of(a.p("Leche Rica 1 L"), 2.0)
            a.cartClient = maria(g); a.open(Screen.Checkout)
        }
        waitText("RD$500.00"); click("RD$500.00", scroll = false)
        waitTag("cobro-dejar-cambio"); onNodeWithTag("cobro-dejar-cambio").performClick()
        waitText("Cambio · queda de saldo")
        shot("saldo-cobro-cambio-$suffix")
        g.repo.close()
    }

    private fun ComposeUiTest.cobroUsar(suffix: String) {
        val g = graph("shot-usar-$suffix")
        runBlocking { g.repo.giveClientCredit(maria(g).id, 16_500, "Devolución") }
        start(g) { a ->
            a.clearCart(); a.cart += CartLine.of(a.p("Café Santo Domingo 1 lb"), 2.0); a.cart += CartLine.of(a.p("Arroz Selecto 5 lb"))
            a.cartClient = maria(g); a.open(Screen.Checkout)
        }
        waitTag("cobro-saldo"); click("Usar", scroll = false)
        waitText("Paga con saldo a favor")
        shot("saldo-cobro-usar-$suffix")
        g.repo.close()
    }

    /** Las capturas (con -Dscreenshots y, para la guía, -Dguia); sin carpeta igual se pinta, para ver que nada se rompe. */
    @Test
    fun capturas() {
        val g = graph("saldo-shots")
        val r = g.repo
        val m = maria(g)
        val aceite = r.products.value.first { it.name == "Aceite Crisol 1 gl" }
        // El historial de María: cambio guardado, una devolución como saldo y lo usado en una venta.
        runBlocking {
            val arroz = r.products.value.first { it.name == "Arroz Selecto 5 lb" }
            val leche = r.products.value.first { it.name == "Leche Rica 1 L" }
            r.openCashSession(200_000)
            r.recordSale(listOf(CartLine.of(arroz, 2.0)), m, 0, PaymentMethods.CASH, 50_000, null, keepChange = true)          // +130
            val dev = r.recordSale(listOf(CartLine.of(leche)), m, 0, PaymentMethods.CASH, 11_000, null)
            r.returnSale(dev, listOf(ReturnLine(r.saleItems(dev).single().id, 1.0, true)), "Vencida", PaymentMethods.SALDO)   // +110
            r.recordSale(listOf(CartLine.of(leche)), m, 0, PaymentMethods.CASH, 3_500, null, creditPay = 7_500)                // −75
        }
        val lastSale = r.db.saleQueries.selectRecent(1).executeAsList().first().id
        app(g, "oferta-ficha-pc", 1280, 1250) { it.selectTab(Screen.Pos); it.open(Screen.ProductForm(id = aceite.id)) }
        app(g, "oferta-ficha-celular", 412, 2400) { it.selectTab(Screen.Pos); it.open(Screen.ProductForm(id = aceite.id)) }
        for ((suffix, w, h) in listOf(Triple("pc", 1280, 800), Triple("celular", 412, 880))) {
            app(g, "oferta-vender-$suffix", w, h) { it.clearCart(); it.selectTab(Screen.Pos); it.cart += CartLine.of(it.p("Aceite Crisol 1 gl")) }
            app(g, "saldo-ficha-$suffix", w, if (suffix == "pc") 900 else 1300) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.ClientDetail(m.id)) }
            app(g, "saldo-cierre-$suffix", w, if (suffix == "pc") 1000 else 1100) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.Cash) }
            app(g, "saldo-devolver-$suffix", w, h) { it.clearCart(); it.selectTab(Screen.More); it.open(Screen.SaleReturn(lastSale)) }
        }
        r.close()
    }
}
