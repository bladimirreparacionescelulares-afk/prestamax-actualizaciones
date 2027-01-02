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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ChangeVouchers
import com.vitrinapos.data.GiftCards
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.changeVoucher
import com.vitrinapos.data.changeVoucherOfReturn
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.saleChangeLines
import com.vitrinapos.ui.screens.useVoucherCode
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Cambiar por otro producto (la maqueta aprobada): devolver sin cliente con "Cambiar por otro producto", Vender con el
 * cambio arriba, uno más caro paga solo la diferencia (la caja recibe solo eso) y el ticket lo dice; uno más barato
 * devuelve lo que sobra en efectivo o lo deja en el vale; la ✕ imprime el vale, que luego se escanea en Vender; uno
 * vencido no sirve. Y las capturas:
 *   ./gradlew :composeApp:desktopTest --tests '*CambioPorOtroProducto*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
@OptIn(ExperimentalTestApi::class)
class CambioPorOtroProductoUiTest {

    private fun graph(tag: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toFile().path)
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            r.saveSettings(r.settings.value.copy(
                businessName = "Bladi Tech Celular", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", requireCash = false,
                modTaller = false, modImei = false, modVariants = false, taxRate = 18.0, pricesIncludeTax = true,
            ))
            r.metaPut("deviceName", "Caja 1")
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = admin(g)
            for ((name, price) in listOf("Forro Samsung A54 transparente" to 45_000L, "Mica de cristal A54" to 35_000L, "Forro Samsung A54 5G antichoque" to 65_000L, "Cable USB-C 1 m" to 30_000L))
                r.saveProduct(ProductDraft(null, name, "", null, null, price / 2, price, 30.0, 0.0, "und", true, true, null, ""))
            r.openCashSession(200_000)
        }
        return g
    }

    private fun admin(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
    private fun AppGraph.p(name: String) = repo.products.value.first { it.name == name }
    private fun AppGraph.expected() = runBlocking { repo.cashSummary(repo.db.cashSessionQueries.selectOpen(repo.deviceId).executeAsOne()) }

    /** La venta #… sin cliente: el forro y la mica. */
    private fun AppGraph.sale(): Long = runBlocking {
        repo.recordSale(listOf(CartLine.of(p("Forro Samsung A54 transparente")), CartLine.of(p("Mica de cristal A54"))), null, 0, PaymentMethods.CASH, 94_400, null)
    }

    /** Un vale de RD$450 hecho con una devolución (sin pasar por la pantalla). */
    private fun AppGraph.vale(): String = runBlocking {
        val s = repo.recordSale(listOf(CartLine.of(p("Forro Samsung A54 transparente"))), null, 0, PaymentMethods.CASH, 45_000, null)
        repo.changeVoucherOfReturn(repo.returnSale(s, listOf(ReturnLine(repo.saleItems(s).single().id, 1.0, true)), "Le quedó grande", ChangeVouchers.METHOD))!!.code
    }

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
    private fun ComposeUiTest.click(text: String) = onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()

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

    /** El lector de códigos (escribe rápido y da Enter) en Vender. */
    private fun scan(code: String) {
        var at = System.currentTimeMillis()
        code.forEach { ScanWedge.char(it, at); at += 5 }
        ScanWedge.enter(at)
    }

    @Test
    fun devolverSinClienteYElOtroCuestaMas() = runDesktopComposeUiTest(1280, 1100) {
        val g = graph("cambio-mas")
        val saleId = g.sale()
        val number = runBlocking { g.repo.saleById(saleId)!!.number }
        val app = start(g) { it.open(Screen.SaleReturn(saleId)) }
        waitText("Elige qué devuelve el cliente.")
        onAllNodes(hasContentDescription("Más")).onFirst().performClick(); settle()
        // Sin cliente: no sale "saldo a favor", pero sí "Cambiar por otro producto".
        assertFalse(has(hasText("Devolver como saldo a favor")))
        click("Cambiar por otro producto"); settle()
        waitTag("cambio-explica")
        assertTrue(has(hasText("No sale dinero de la caja. Los RD$450.00 quedan a favor para el otro producto", substring = true)))
        assertTrue(has(hasText("Sirve con o sin cliente en la venta.")))
        onAllNodes(hasSetTextAction()).onFirst().performTextInput("Le quedó grande: era para A54 5G"); settle()
        val before = g.expected()
        onNodeWithTag("devolver-boton").performClick()
        // Se devuelve sin sacar dinero y se abre Vender con el cambio arriba.
        until("Vender con el cambio") { app.cartVoucher != null && app.current == Screen.Pos }
        settle()
        val v = app.cartVoucher!!
        assertEquals(45_000, v.balance); assertTrue(v.fromReturn); assertEquals(number, v.originNumber)
        waitTag("cambio-aviso")
        assertTrue(has(hasText("Cambio de la venta #$number")))
        assertTrue(has(hasText("Devolvió: Forro Samsung A54 transparente")))
        assertEquals(before.expected, g.expected().expected, "no salió dinero de la caja")
        // Escoge el antichoque (RD$650): falta por pagar RD$200 y en la caja entra solo eso.
        app.cart += CartLine.of(g.p("Forro Samsung A54 5G antichoque")); settle()
        app.open(Screen.Checkout); settle()
        waitTag("cobrar-cambio")
        assertTrue(has(hasText("🔄 Cambio · venta #$number")))
        assertTrue(has(hasText("Falta por pagar")))
        click("Cobrar · RD$200.00")
        until("cobrado") { runBlocking { g.repo.changeVoucher(v.code) }?.status == GiftCards.USED }
        settle()
        assertEquals(before.expected + 20_000, g.expected().expected, "solo la diferencia entra a la caja")
        assertNull(app.cartVoucher)
        // El ticket: "Cambio venta #128  -450.00" y abajo "Cambio de: … (venta #128)".
        val sale2 = g.repo.db.saleQueries.selectRecent(1).executeAsList().first()
        assertEquals(45_000, sale2.giftPaid)
        val lines = runBlocking { app.saleChangeLines(sale2.id) }
        val items2 = runBlocking { g.repo.saleItems(sale2.id) }
        for (design in Ticket.Design.entries) for (mm in listOf(80, 58)) {
            val s = g.repo.settings.value.copy(ticketDesign = design.name, paperWidthMm = mm)
            val t = Ticket.forSale(s, sale2, items2, changes = lines)
            val text = t.preview()
            assertTrue(Regex("Cambio venta #$number[ .]+-450\\.00").containsMatchIn(text), text)
            assertTrue("Cambio de: Forro Samsung A54" in text, text)
            t.lines.forEach { l -> assertTrue(l.text.length <= t.cols(l.style), "Muy ancha (${design.name} $mm mm): '${l.text}'") }
        }
        g.repo.close()
    }

    @Test
    fun cuestaMenosLoQueSobra() = runDesktopComposeUiTest(1280, 1200) {
        val g = graph("cambio-menos")
        val a = g.vale(); val b = g.vale()
        val app = start(g)
        // Sobran RD$150: por defecto se devuelven en efectivo de la caja.
        assertTrue(runBlocking { app.useVoucherCode(a) })
        app.cart += CartLine.of(g.p("Cable USB-C 1 m")); app.open(Screen.Checkout); settle()
        waitTag("cobrar-cambio")
        assertTrue(has(hasText("Sobran"))); assertTrue(has(hasText("¿Qué hacemos con lo que sobra?")))
        // Sin cliente, el saldo a favor no se puede.
        assertTrue(has(hasText("solo con cliente")))
        val exp = g.expected()
        click("Terminar · devolver RD$150.00")
        until("devuelto") { runBlocking { g.repo.changeVoucher(a) }?.status == GiftCards.USED }
        settle()
        val sm = g.expected()
        assertEquals(exp.expected - 15_000, sm.expected, "salen RD$150 de la caja")
        assertEquals(exp.refunds + 15_000, sm.refunds)
        // Ahora "Darle un vale": lo que sobra queda en el mismo vale.
        app.selectTab(Screen.Pos); settle()
        assertTrue(runBlocking { app.useVoucherCode(b) })
        app.cart += CartLine.of(g.p("Cable USB-C 1 m")); app.open(Screen.Checkout); settle()
        waitTag("sobra-vale"); onNodeWithTag("sobra-vale").performClick(); settle()
        click("Terminar · vale de RD$150.00")
        until("queda en el vale") { runBlocking { g.repo.changeVoucher(b) }?.balance == 15_000L }
        val vb = runBlocking { g.repo.changeVoucher(b) }!!
        assertEquals(GiftCards.ACTIVE, vb.status); assertTrue(vb.usable)
        assertEquals(exp.expected - 15_000, g.expected().expected, "el vale no toca la caja")
        g.repo.close()
    }

    @Test
    fun laEquisImprimeElValeYLuegoSeEscanea() = runDesktopComposeUiTest(1280, 1000) {
        val g = graph("cambio-vale")
        val code = g.vale()
        val app = start(g)
        assertTrue(runBlocking { app.useVoucherCode(code) }); settle()
        // Salir de Vender con el cambio sin usar pregunta primero.
        app.selectTab(Screen.Clients); settle()
        waitTag("cambio-preguntar")
        assertTrue(has(hasText("¿No va a escoger ahora?")))
        assertTrue(has(hasText("Imprimir vale de cambio", substring = true))); assertTrue(has(hasText("Devolver el dinero", substring = true)))
        assertTrue(has(hasText("lo cambias en Configuración", substring = true)))
        click("Seguir vendiendo"); settle()
        assertEquals(Screen.Pos, app.current); assertEquals(code, app.cartVoucher?.code)
        // La ✕ del aviso: "Imprimir vale" (sin impresora, el vale se abre en pantalla para mostrarlo).
        onNodeWithTag("cambio-quitar").performClick(); settle()
        waitTag("cambio-preguntar-ok"); onNodeWithTag("cambio-preguntar-ok").performClick()
        until("vale en pantalla") { app.current == Screen.ChangeVoucherDetail(code) }
        assertNull(app.cartVoucher)
        assertEquals(45_000, runBlocking { g.repo.changeVoucher(code) }!!.balance, "el vale sigue con su dinero")
        // Otro día, en Vender: se escanea el vale y sale arriba como el cambio.
        app.selectTab(Screen.Pos); settle()
        scan(code); until("vale escaneado") { app.cartVoucher?.code == code }
        settle(); waitTag("cambio-aviso")
        assertTrue(has(hasText("Vale $code")))
        assertFalse(app.cartVoucher!!.fromReturn)
        g.repo.close()
    }

    @Test
    fun valeVencidoOUsadoNoSirve() = runDesktopComposeUiTest(1280, 900) {
        val g = graph("cambio-vencido")
        val code = g.vale()
        val batch = runBlocking { g.repo.changeVoucher(code) }!!.batchId
        g.repo.driver.execute(null, "UPDATE giftBatch SET expiresAt = ${Time.now() - 60_000} WHERE id = $batch", 0)
        val app = start(g)
        scan(code); settle()
        until("aviso de vencido") { has(hasText("venció", substring = true)) }
        assertNull(app.cartVoucher)
        // Uno que no existe tampoco.
        assertFalse(runBlocking { app.useVoucherCode("VC-2345") })
        assertNull(app.cartVoucher)
        g.repo.close()
    }

    // ---------------- Capturas (como la maqueta: computadora y celular) ----------------

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(name: String, w: Int, h: Int, d: Float, content: @Composable () -> Unit) {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
        val guia = System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }
        ImageComposeScene((w * d).toInt(), (h * d).toInt(), Density(d)) { content() }.use { sc ->
            var t = 0L
            repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(25) }
            val img = sc.render(t)
            dir?.let { File(it, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
            if (name.removeSuffix("-cel") in forGuide && name.endsWith("-cel")) guia?.let { gd -> img.encodeToData(EncodedImageFormat.WEBP, 80)?.let { File(gd, "${name.removeSuffix("-cel")}-celular.webp").writeBytes(it.bytes) } }
        }
    }

    /** Las que van en la Guía de uso (2.7). */
    private val forGuide = setOf("cambio-devolver", "cambio-cuesta-menos", "cambio-no-escoge")

    private fun shoot(g: AppGraph, name: String, celH: Int = 892, setup: (AppState, Boolean) -> Unit) {
        val app = @Composable { phone: Boolean -> App(g) { a -> a.repo.currentUser.value = admin(g); setup(a, phone) } }
        scene("$name-pc", 1440, 900, 1.4f) { app(false) }
        scene("$name-cel", 412, celH, 2f) { app(true) }
    }

    @Test
    fun capturas() {
        val g = graph("cambio-shots")
        val saleId = g.sale()
        val code = g.vale()
        val v = runBlocking { g.repo.changeVoucher(code) }!!
        val cart = { a: AppState, product: String ->
            a.clearCart(); a.cartVoucher = com.vitrinapos.data.VoucherInCart(v.code, v.balance, v.originNumber, v.items, fromReturn = true)
            a.cart += CartLine.of(g.p(product))
        }
        // 1 · La devolución con "Cambiar por otro producto" elegido.
        com.vitrinapos.ui.screens.ReturnPreview.preset = ReturnPreviewPreset
        try {
            shoot(g, "cambio-devolver", 1150) { a, _ -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.SaleReturn(saleId)) }
        } finally { com.vitrinapos.ui.screens.ReturnPreview.preset = null }
        // 2 · Cuesta más: falta la diferencia.
        shoot(g, "cambio-cuesta-mas", 1500) { a, _ -> cart(a, "Forro Samsung A54 5G antichoque"); a.selectTab(Screen.Pos); a.open(Screen.Checkout) }
        // 3 · Cuesta menos: lo que sobra.
        shoot(g, "cambio-cuesta-menos", 1700) { a, _ -> cart(a, "Cable USB-C 1 m"); a.selectTab(Screen.Pos); a.open(Screen.Checkout) }
        // 4 · Vender con el cambio arriba y "¿No va a escoger ahora?".
        shoot(g, "cambio-vender") { a, _ -> cart(a, "Cable USB-C 1 m"); a.cart.clear(); a.selectTab(Screen.Pos) }
        shoot(g, "cambio-no-escoge") { a, _ -> cart(a, "Cable USB-C 1 m"); a.cart.clear(); a.selectTab(Screen.Pos); a.voucherAsk = Screen.Pos }
        // El vale (como sale impreso) y la lista de vales.
        shoot(g, "cambio-vale", 1300) { a, _ -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.ChangeVoucherDetail(code)) }
        shoot(g, "cambio-lista") { a, _ -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.SalesHistory); a.open(Screen.ChangeVouchers) }
        // El vale impreso en texto (58 y 80 mm).
        val dir = System.getProperty("screenshots")?.let(::File)
        for (mm in listOf(80, 58)) {
            val t = Ticket.forChangeVoucher(g.repo.settings.value.copy(paperWidthMm = mm), v)
            val text = t.preview()
            assertTrue("VALE DE CAMBIO" in text && code in text && "No se cambia por dinero" in text, text)
            t.lines.forEach { l -> assertTrue(l.text.length <= t.cols(l.style), "Muy ancha ($mm mm): '${l.text}'") }
            dir?.let { File(it, "vale-${mm}mm.txt").writeText(text) }
        }
        g.repo.close()
    }

    /** En la captura de la devolución: el forro marcado, "Cambiar por otro producto" y el motivo. */
    private val ReturnPreviewPreset = com.vitrinapos.ui.screens.ReturnPreview.Preset(qtyFirst = 1.0, method = ChangeVouchers.METHOD, reason = "Le quedó grande: era para A54 5G")
}
