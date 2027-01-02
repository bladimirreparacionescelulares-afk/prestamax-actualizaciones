package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Pack
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Wholesale
import com.vitrinapos.data.WholesaleInfo
import com.vitrinapos.data.saveDelivery
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.WholesalePreview
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Venta al por mayor (la maqueta aprobada): Configuración → Venta al por mayor, la línea y la ventana de la ficha, el
 * botón "Por mayor" del carrito (con permiso, y sin él con el PIN del encargado), el cliente por mayor, "desde N", el
 * ticket de una venta por mayor en los 15 diseños y la lista de precios en PDF. Y las capturas:
 *   ./gradlew :composeApp:desktopTest --tests '*VentaAlPorMayorUi*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
@OptIn(ExperimentalTestApi::class)
class VentaAlPorMayorUiTest {

    private fun graph(tag: String, on: Boolean = true): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toFile().path)
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            r.saveSettings(r.settings.value.copy(
                businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", requireCash = false,
                modTaller = false, modImei = false, modVariants = false, taxRate = 18.0, pricesIncludeTax = true, taxId = "131000002", phone = "809-555-0000",
                wholesaleOn = on, wholesalePct = 10, wholesaleRound = 1, modQuotes = true, modDelivery = true,
            ))
            r.metaPut("deviceName", "Caja 1")
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.saveUser(null, "Ana", "1357", Roles.SELLER, true)
            r.currentUser.value = user(g, "Bladimir")
            val granos = r.saveCategory(null, "Granos", 0xFF8D6E63)
            val aceites = r.saveCategory(null, "Aceites", 0xFFF9A825)
            val otros = r.saveCategory(null, "Limpieza y otros", 0xFF26A69A)
            var n = 0
            fun d(name: String, price: Long, cost: Long, cat: Long, w: WholesaleInfo = WholesaleInfo(), packs: List<Pack>? = null) =
                ProductDraft(null, name, "CE-${++n}", cat, null, cost, price, 200.0, 0.0, "und", true, true, null, "", packs = packs, wholesale = w)
            r.saveProduct(d("Arroz Selecto 5 lb", 5_000, 3_800, granos, WholesaleInfo(min = 12.0), listOf(Pack("Saco", 25.0, 125_000))))
            r.saveProduct(d("Aceite Crisol 1 gl", 48_000, 40_000, aceites, WholesaleInfo(min = 6.0), listOf(Pack("Caja", 6.0, 290_000))))
            r.saveProduct(d("Habichuelas rojas lata", 6_500, 4_000, granos, WholesaleInfo(Wholesale.FIXED, 5_800, 12.0)))
            r.saveProduct(d("Café Santo Domingo 1 lb", 32_000, 25_000, otros, WholesaleInfo(Wholesale.NONE)))
            r.saveProduct(d("Jabón Lavador", 3_500, 2_500, otros))
            r.saveProduct(d("Leche Rica 1 L", 8_500, 8_000, otros))
            r.saveClient(null, "Colmado Don Pepe", "809-555-0101", "", "131456782", "", "", wholesale = true)
            r.saveClient(null, "María Pérez", "809-555-0102", "", "", "", "")
        }
        return g
    }

    private fun user(g: AppGraph, name: String) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.name == name }
    private fun AppGraph.p(name: String) = repo.db.productQueries.selectActive().executeAsList().first { it.name == name }
    private fun AppGraph.client(name: String) = repo.db.clientQueries.selectAll().executeAsList().first { it.name == name }

    private fun ComposeUiTest.until(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            mainClock.advanceTimeBy(50)
            if (runCatching(ok).getOrDefault(false)) return
            if (System.currentTimeMillis() > end) {
                System.getProperty("screenshots")?.let { File(it, "arbol-$what.txt").writeText(onRoot(useUnmergedTree = true).printToString()) }
                throw AssertionError("No salió: $what")
            }
            Thread.sleep(20)
        }
    }

    private fun ComposeUiTest.has(m: SemanticsMatcher) = onAllNodes(m, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    private fun ComposeUiTest.waitTag(tag: String) = until(tag) { has(hasTestTag(tag)) }
    private fun ComposeUiTest.waitText(text: String) = until(text) { has(hasText(text, substring = true)) }
    private fun ComposeUiTest.settle() { repeat(4) { mainClock.advanceTimeBy(100) } }
    private fun ComposeUiTest.click(text: String) = onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()

    private fun ComposeUiTest.start(g: AppGraph, who: String = "Bladimir", setup: (AppState) -> Unit = {}): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = user(g, who)
                a.selectTab(Screen.Pos)
                app = a; setup(a)
            }
        }
        settle()
        return app!!
    }

    @Test
    fun configuracionYFicha() = runDesktopComposeUiTest(1280, 1100) {
        val g = graph("mayor-config")
        val app = start(g) { it.open(Screen.WholesaleSettings) }
        waitTag("mayor-tarjeta")
        assertTrue(has(hasText("Ejemplo: un producto de RD$50 sale a RD$45 por mayor", substring = true)))
        assertTrue(has(hasText("4 con el % general · 1 con precio fijo · 1 no se vende por mayor")))
        assertTrue(has(hasText("1 producto quedaría debajo del costo con 10 %", substring = true)))
        assertTrue(has(hasText("Las ventas por mayor no acumulan puntos")))
        // La ficha del arroz: "Por mayor: RD$45 (10 % menos · ganas RD$7)" y "Desde 12 unidades…".
        val arroz = g.p("Arroz Selecto 5 lb")
        app.open(Screen.ProductForm(arroz.id)); settle()
        waitTag("ficha-mayor")
        assertTrue(has(hasText("ganas RD$7", substring = true)))
        assertTrue(has(hasText("Desde 12 unidades, o a clientes por mayor")))
        onNodeWithTag("ficha-mayor").performClick(); settle()
        waitTag("mayor-ficha-ventana")
        assertTrue(has(hasText("Saco (25 unidades)")))
        assertTrue(has(hasText("RD$1,125")))
        onNodeWithTag("mayor-modo-fijo").performClick(); settle()
        onNodeWithTag("mayor-fijo-precio").performTextInput("42"); settle()
        onNodeWithTag("mayor-desde").performTextClearance(); onNodeWithTag("mayor-desde").performTextInput("10"); settle()
        onNodeWithTag("mayor-listo").performClick(); settle()
        waitText("Por mayor: RD$42")
        click("Guardar")
        until("guardado") { g.p("Arroz Selecto 5 lb").wholesaleMode == 1L }
        val saved = g.p("Arroz Selecto 5 lb")
        assertEquals(4_200, saved.wholesalePrice); assertEquals(10.0, saved.wholesaleMin)
        // Al guardar vuelve a Configuración → Venta al por mayor: cambiar el % y el redondeo y guardar.
        settle()
        if (app.current != Screen.WholesaleSettings) { app.open(Screen.WholesaleSettings); settle() }
        waitTag("mayor-pct")
        onNodeWithTag("mayor-pct").performTextClearance(); onNodeWithTag("mayor-pct").performTextInput("20")
        onNodeWithTag("mayor-redondeo-5").performClick(); settle()
        waitText("sale a RD$40 por mayor")
        onNodeWithTag("mayor-guardar").performClick()
        until("guardado") { g.repo.settings.value.wholesalePct == 20 }
        assertEquals(5, g.repo.settings.value.wholesaleRound)
        // Ya guardado: al volver atrás no pregunta "Salir sin guardar".
        settle(); until("sin cambios pendientes") { app.unsaved == null }
        g.repo.close()
    }

    @Test
    fun botonPorMayorConPermisoYConPin() = runDesktopComposeUiTest(1280, 1000) {
        val g = graph("mayor-boton")
        val app = start(g)
        app.cart += CartLine.of(g.p("Arroz Selecto 5 lb"), 2.0); settle()
        waitTag("chip-mayor")
        onNodeWithTag("chip-mayor").performClick(); settle()
        until("por mayor") { app.cart.single().price == 4_500L }
        assertTrue(app.cartWholesale); assertEquals("", app.cartWholesaleBy, "el administrador tiene el permiso")
        waitTag("carrito-ahorra-mayor")
        waitText("Ahorra RD$10 por comprar al por mayor")
        waitTag("linea-mayor")
        // Mientras va por mayor, los productos dicen "· mayor RD$45".
        waitTag("mayor-${g.p("Arroz Selecto 5 lb").id}")
        // Agregar otro igual se junta en la misma línea (y sigue por mayor).
        app.addToCart(g.p("Arroz Selecto 5 lb")); settle()
        until("se juntan") { app.cart.size == 1 && app.cart.single().qty == 3.0 && app.cart.single().price == 4_500L }
        onNodeWithTag("chip-mayor-on").performClick(); settle()
        until("detalle") { app.cart.single().price == 5_000L }
        assertFalse(app.cartWholesale)
        // La vendedora no tiene el permiso: pide el PIN de un encargado.
        app.repo.currentUser.value = user(g, "Ana"); settle()
        onNodeWithTag("chip-mayor").performClick(); settle()
        waitTag("mayor-pin")
        assertTrue(has(hasText("Tú no tienes permiso. Pide a un encargado que ponga su PIN.")))
        onNodeWithTag("mayor-pin-campo").performTextInput("1357"); settle()
        onNodeWithTag("mayor-pin-aceptar").performClick(); settle()
        waitText("PIN incorrecto")
        assertFalse(app.cartWholesale)
        onNodeWithTag("mayor-pin-campo").performTextInput("2468"); settle()
        onNodeWithTag("mayor-pin-aceptar").performClick(); settle()
        until("autorizado") { app.cartWholesale }
        assertEquals("Bladimir", app.cartWholesaleBy)
        until("precio") { app.cart.single().price == 4_500L }
        // Se cobra: la venta queda por mayor (sin puntos) y el ticket lo dice.
        val id = runBlocking {
            app.repo.recordSale(app.cart.toList(), null, 0, PaymentMethods.CASH, 13_500, null, wholesale = app.cartWholesale, wholesaleBy = app.cartWholesaleBy)
        }
        val sale = runBlocking { g.repo.saleById(id)!! }
        assertEquals(1, sale.wholesale)
        val text = Ticket.forSale(g.repo.settings.value, sale, runBlocking { g.repo.saleItems(id) }).preview()
        assertTrue("Venta por mayor" in text && "(mayor)" in text && "Ahorró RD$15.00 por comprar al por mayor" in text, text)
        g.repo.close()
    }

    @Test
    fun clientePorMayorYDesdeN() = runDesktopComposeUiTest(1280, 1000) {
        val g = graph("mayor-cliente")
        val app = start(g)
        // "Desde 12": 11 no bajan, 12 sí (sin tocar el botón, para cualquier cliente).
        app.cart += CartLine.of(g.p("Arroz Selecto 5 lb"), 11.0); settle()
        assertEquals(5_000, app.cart.single().price)
        app.setLineQty(0, 12.0); settle()
        until("baja") { app.cart.single().price == 4_500L }
        assertFalse(app.cartWholesale)
        app.setLineQty(0, 11.0); settle()
        until("sube") { app.cart.single().price == 5_000L }
        // El cliente por mayor: toda la venta baja sola (sin permiso); el café no se vende por mayor.
        app.cart += CartLine.of(g.p("Café Santo Domingo 1 lb"), 5.0)
        app.cart += CartLine.of(g.p("Habichuelas rojas lata"), 10.0)
        app.cartClient = g.client("Colmado Don Pepe"); settle()
        until("cliente por mayor") { app.cartWholesale && app.cart[0].price == 4_500L }
        assertEquals(Wholesale.BY_CLIENT, app.cartWholesaleBy)
        assertEquals(5_800, app.cart[2].price); assertEquals(Wholesale.FIXED_LINE, app.cart[2].wholesale)
        waitTag("linea-no-mayor")
        assertTrue(has(hasText("Cliente por mayor · RNC 131456782")))
        assertTrue(has(hasText("Precio fijo")))
        // Otro cliente: vuelve al detalle.
        app.cartClient = g.client("María Pérez"); settle()
        until("detalle") { !app.cartWholesale && app.cart[0].price == 5_000L }
        // La ficha del cliente: "Cliente por mayor".
        app.open(Screen.ClientForm(g.client("María Pérez").id)); settle()
        waitTag("cliente-mayor-switch")
        onNodeWithTag("cliente-mayor-switch").performClick(); settle()
        click("Guardar")
        until("guardada") { g.client("María Pérez").wholesale == 1L }
        g.repo.close()
    }

    @Test
    fun apagadaNoCambiaNada() = runDesktopComposeUiTest(1280, 900) {
        val g = graph("mayor-apagada", on = false)
        val app = start(g)
        app.cart += CartLine.of(g.p("Arroz Selecto 5 lb"), 30.0)
        app.cartClient = g.client("Colmado Don Pepe"); settle()
        assertFalse(has(hasTestTag("chip-mayor")))
        assertFalse(app.cartWholesale)
        assertEquals(5_000, app.cart.single().price, "ni el cliente ni \"desde 12\" cambian nada")
        g.repo.close()
    }

    /** El ticket de la venta por mayor de la maqueta: cabe en los 15 diseños (58 y 80 mm) y el de 80 mm Ordenado es el de siempre. */
    @Test
    fun ticketDeVentaPorMayor() {
        val g = graph("mayor-ticket")
        val r = g.repo
        val c = Wholesale.of(r.settings.value)
        val byId = r.db.productQueries.selectActive().executeAsList().associateBy { it.id }
        val aceite = g.p("Aceite Crisol 1 gl")
        val lines = Wholesale.reprice(listOf(
            CartLine.of(g.p("Arroz Selecto 5 lb"), 24.0), CartLine.ofPack(aceite, Pack("Caja", 6.0, 290_000), 2.0, "RD$"),
            CartLine.of(g.p("Habichuelas rojas lata"), 10.0), CartLine.of(g.p("Café Santo Domingo 1 lb"), 5.0),
        ), byId, c, wholeSale = true, sym = "RD$")
        val pepe = g.client("Colmado Don Pepe")
        val id = runBlocking { r.recordSale(lines, pepe, 0, PaymentMethods.CASH, 850_000, null, wholesale = true, wholesaleBy = Wholesale.BY_CLIENT) }
        val sale = runBlocking { r.saleById(id)!! }
        val items = runBlocking { r.saleItems(id) }
        assertEquals(848_000, sale.total)
        for (design in Ticket.Design.entries) for (mm in listOf(80, 58)) {
            val t = Ticket.forSale(r.settings.value.copy(ticketDesign = design.name, paperWidthMm = mm), sale, items)
            val text = t.preview()
            val where = "${design.title} $mm mm"
            assertTrue(Regex("Venta por mayor|VENTA POR MAYOR|Por mayor").containsMatchIn(text), "$where:\n$text")
            assertTrue("(mayor)" in text || "(MAYOR)" in text, "$where:\n$text")
            assertTrue("Ahorró RD$770.00 por comprar al por mayor" in text.replace("\n", " ").replace(Regex(" +"), " ") || design == Ticket.Design.SAVINGS, "$where:\n$text")
            t.lines.filter { it.qr == null && it.barcode == null && !it.logo }.forEach { l -> assertTrue(t.aligned(l).length <= t.cols(l.style), "No cabe ($where): '${t.aligned(l)}'") }
        }
        // El de 80 mm Ordenado, igual al guardado (sin la fecha ni el número, que cambian).
        val t80 = Ticket.forSale(r.settings.value.copy(ticketDesign = "CLASSIC", paperWidthMm = 80, ticketBarcode = false), sale.copy(createdAt = 1_797_000_000_000L, number = 128), items).preview()
        System.getenv("MAYOR_GOLDEN_WRITE")?.let { File(it).writeText(t80) }
        assertEquals(javaClass.getResource("/tickets/venta-por-mayor.txt")!!.readText(), t80)
        // La factura A4 también lo dice.
        val doc = com.vitrinapos.pdf.SalePdf.doc(r.settings.value, sale, items, pepe, null)
        assertTrue(doc.meta.any { it.second == "Venta por mayor" })
        assertTrue(doc.rows.first().name.contains("(mayor)"))
        assertTrue("Ahorró 770.00 por comprar al por mayor." in doc.notes, doc.notes)
        // La lista de precios por mayor (PDF): por categoría, con "desde" y los dos precios.
        val list = Wholesale.priceList(byId.values.toList(), r.db.categoryQueries.selectAll().executeAsList().associate { it.id to it.name }, c)
        assertEquals(listOf("Aceites", "Granos", "Limpieza y otros"), list.map { it.category })
        val granos = list.first { it.category == "Granos" }.rows
        assertEquals(listOf("Arroz Selecto 5 lb", "Arroz Selecto 5 lb · Saco de 25", "Habichuelas rojas lata"), granos.map { it.name })
        assertEquals(Wholesale.PriceRow("Arroz Selecto 5 lb", 12, 5_000, 4_500), granos[0])
        assertEquals(Wholesale.PriceRow("Aceite Crisol 1 gl · Caja de 6", 1, 290_000, 261_000), list.first().rows[1])
        assertFalse(list.flatMap { it.rows }.any { it.name.startsWith("Café") }, "no se vende por mayor")
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: Files.createTempDirectory("mayor-pdf").toFile()
        val pdf = File(dir, "lista-precios-por-mayor.pdf")
        g.platform.writePdf(pdf) { cv -> com.vitrinapos.pdf.WholesalePdf.draw(cv, r.settings.value, null, list, "23 dic 2026") }
        assertTrue(pdf.length() > 1_000)
        g.platform.openPdf(pdf)!!.use { pages ->
            assertEquals(1, pages.count)
            val img = org.jetbrains.skia.Image.makeFromBitmap(pages.render(0, 1240).asSkiaBitmap())
            File(dir, "lista-precios-por-mayor.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            // En la Guía: solo la parte de arriba de la hoja (donde están los productos).
            System.getProperty("guia")?.let(::File)?.also { it.mkdirs() }?.let { gd ->
                val top = org.jetbrains.skia.Surface.makeRasterN32Premul(1240, 900).also { sf -> sf.canvas.drawImage(img, 0f, 0f) }.makeImageSnapshot()
                top.encodeToData(EncodedImageFormat.WEBP, 80)?.let { File(gd, "mayor-lista-pdf.webp").writeBytes(it.bytes) }
            }
        }
        File(dir, "ticket-por-mayor-80mm.txt").writeText(t80)
        r.close()
    }

    /** Cotizaciones por mayor (86): el botón con permiso y con PIN, el cliente por mayor, "desde N", el PDF y convertir en venta. */
    @Test
    fun cotizacionPorMayor() = runDesktopComposeUiTest(1280, 1100) {
        val g = graph("mayor-cotizacion")
        val r = g.repo
        val arroz = g.p("Arroz Selecto 5 lb")
        val q1 = runBlocking { r.saveQuote(null, null, "Juan", listOf(CartLine.of(arroz, 5.0), CartLine.of(g.p("Café Santo Domingo 1 lb"), 2.0)), 0, 15, "", com.vitrinapos.data.QuoteStatus.DRAFT) }
        val app = start(g) { it.open(Screen.QuoteEditor(q1)) }
        waitTag("editor-mayor")
        assertTrue(has(hasText("Precios de detalle")))
        onNodeWithTag("chip-mayor").performClick(); settle()
        waitTag("cotizacion-ahorra-mayor")
        waitText("Ahorra RD$25.00 por comprar al por mayor")
        waitTag("linea-no-mayor")
        click("Guardar")
        until("guardada por mayor") { runBlocking { r.quoteById(q1) }!!.wholesale == 1L }
        val q = runBlocking { r.quoteById(q1)!! }
        val items = runBlocking { r.quoteItems(q1) }
        assertEquals(4_500, items[0].price); assertEquals(1, items[0].wholesale)
        val doc = com.vitrinapos.pdf.QuotePdf.doc(r.settings.value, q, items, null)
        assertEquals("COTIZACIÓN POR MAYOR", doc.title)
        assertTrue(doc.rows[0].name.contains("(mayor)")); assertFalse(doc.rows[1].name.contains("(mayor)"))
        assertTrue("Ahorra 25.00 por comprar al por mayor." in doc.notes, doc.notes)
        // Convertir en venta: el carrito sigue por mayor.
        click("Convertir en venta")
        until("en el cobro") { app.current == Screen.Checkout }
        assertTrue(app.cartWholesale); assertEquals(4_500, app.cart[0].price)
        g.repo.close()
    }

    @Test
    fun cotizacionConPinClienteYDesdeN() = runDesktopComposeUiTest(1280, 1100) {
        val g = graph("mayor-cotizacion-pin")
        val r = g.repo
        val arroz = g.p("Arroz Selecto 5 lb")
        val pepe = g.client("Colmado Don Pepe")
        val q1 = runBlocking { r.saveQuote(null, null, "Juan", listOf(CartLine.of(arroz, 5.0)), 0, 15, "", com.vitrinapos.data.QuoteStatus.DRAFT) }
        val q2 = runBlocking { r.saveQuote(null, pepe, pepe.name, listOf(CartLine.of(arroz, 2.0)), 0, 15, "", com.vitrinapos.data.QuoteStatus.DRAFT) }
        val q3 = runBlocking { r.saveQuote(null, null, "Pedro", listOf(CartLine.of(arroz, 12.0)), 0, 15, "", com.vitrinapos.data.QuoteStatus.DRAFT) }
        // La vendedora no tiene el permiso: el PIN del encargado.
        val app = start(g, who = "Ana") { it.open(Screen.QuoteEditor(q1)) }
        waitTag("editor-mayor")
        onNodeWithTag("chip-mayor").performClick(); settle()
        waitTag("mayor-pin")
        assertTrue(has(hasText("Cotizar al por mayor")))
        onNodeWithTag("mayor-pin-campo").performTextInput("2468"); settle()
        onNodeWithTag("mayor-pin-aceptar").performClick(); settle()
        waitText("Cotización por mayor · lo dejó Bladimir")
        click("Guardar")
        until("guardada") { runBlocking { r.quoteById(q1) }!!.wholesaleBy == "Bladimir" }
        assertEquals(4_500, runBlocking { r.quoteItems(q1) }.single().price)
        // El cliente por mayor lo enciende solo.
        app.back(); settle(); app.open(Screen.QuoteEditor(q2)); settle()
        waitText("Cliente por mayor · RNC 131456782")
        click("Guardar")
        until("cliente por mayor") { runBlocking { r.quoteById(q2) }!!.wholesaleBy == Wholesale.BY_CLIENT }
        assertEquals(4_500, runBlocking { r.quoteItems(q2) }.single().price)
        // "Desde 12": baja sola esa línea, sin el botón.
        app.back(); settle(); app.open(Screen.QuoteEditor(q3)); settle()
        waitTag("linea-mayor")
        click("Guardar")
        until("desde 12") { runBlocking { r.quoteItems(q3) }.single().wholesale == 1L }
        assertEquals(0, runBlocking { r.quoteById(q3) }!!.wholesale)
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
            if (name in forGuide) guia?.let { gd -> img.encodeToData(EncodedImageFormat.WEBP, 80)?.let {
                File(gd, name.replace(Regex("-cel$"), "-celular") + ".webp").writeBytes(it.bytes) } }
        }
    }

    /** Las que van en la Guía de uso (2.17). */
    private val forGuide = setOf("mayor-configuracion-pc", "mayor-ficha-cel", "mayor-cliente-cel", "mayor-vender-pc", "mayor-pin-cel", "mayor-venta-pc", "mayor-cotizacion-cel")

    private fun shoot(g: AppGraph, name: String, celH: Int = 892, setup: (AppState, Boolean) -> Unit) {
        val app = @Composable { phone: Boolean -> App(g) { a -> a.repo.currentUser.value = user(g, "Bladimir"); setup(a, phone) } }
        scene("$name-pc", 1440, 900, 1.4f) { app(false) }
        scene("$name-cel", 412, celH, 2f) { app(true) }
    }

    @Test
    fun capturas() {
        val g = graph("mayor-shots")
        val r = g.repo
        val byId = r.db.productQueries.selectActive().executeAsList().associateBy { it.id }
        val c = Wholesale.of(r.settings.value)
        val aceite = g.p("Aceite Crisol 1 gl")
        val sample = listOf(
            CartLine.of(g.p("Arroz Selecto 5 lb"), 24.0), CartLine.ofPack(aceite, Pack("Caja", 6.0, 290_000), 2.0, "RD$"),
            CartLine.of(g.p("Habichuelas rojas lata"), 10.0), CartLine.of(g.p("Café Santo Domingo 1 lb"), 5.0),
        )
        val pepe = g.client("Colmado Don Pepe")
        fun AppState.fill() {
            clearCart(); cartClient = pepe; cartWholesale = true; cartWholesaleBy = Wholesale.BY_CLIENT
            cart.addAll(Wholesale.reprice(sample, byId, c, wholeSale = true, sym = "RD$"))
        }
        // 1 · Configuración → Venta al por mayor.
        shoot(g, "mayor-configuracion", 1100) { a, _ -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.WholesaleSettings) }
        // 2 · La ficha con la ventana "Precio por mayor".
        WholesalePreview.productDialog = true
        try { shoot(g, "mayor-ficha", 1200) { a, _ -> a.clearCart(); a.selectTab(Screen.Catalog); a.open(Screen.ProductForm(g.p("Arroz Selecto 5 lb").id)) } }
        finally { WholesalePreview.productDialog = false }
        // 3 · Vender con el cliente por mayor (computadora) y el carrito (celular).
        shoot(g, "mayor-vender", 1100) { a, phone -> a.fill(); a.selectTab(Screen.Pos); if (phone) a.open(Screen.Checkout) }
        // 4 · Sin permiso: el PIN del encargado.
        shoot(g, "mayor-pin", 1100) { a, phone ->
            a.fill(); a.cartWholesale = false; a.cartWholesaleBy = ""; a.cartClient = null; a.cart.clear()
            a.cart.addAll(listOf(CartLine.of(g.p("Arroz Selecto 5 lb"), 5.0), CartLine.of(aceite, 2.0), CartLine.of(g.p("Habichuelas rojas lata"), 10.0),
                CartLine.of(g.p("Café Santo Domingo 1 lb"), 5.0))); a.selectTab(Screen.Pos); if (phone) a.open(Screen.Checkout); a.wholesaleAsk = true
        }
        // 5 · La ficha del cliente, Reportes y "Poner precio por mayor a varios".
        shoot(g, "mayor-cliente", 1000) { a, _ -> a.clearCart(); a.selectTab(Screen.Clients); a.open(Screen.ClientForm(pepe.id)) }
        runBlocking { r.recordSale(Wholesale.reprice(sample, byId, c, true, "RD$"), pepe, 0, PaymentMethods.CASH, 850_000, null, wholesale = true, wholesaleBy = Wholesale.BY_CLIENT) }
        runBlocking { r.recordSale(listOf(CartLine.of(g.p("Jabón Lavador"), 4.0), CartLine.of(g.p("Leche Rica 1 L"), 2.0)), null, 0, PaymentMethods.CASH, 31_000, null) }
        shoot(g, "mayor-reportes", 1500) { a, _ -> a.clearCart(); a.selectTab(Screen.Reports) }
        WholesalePreview.bulkDialog = true
        try { shoot(g, "mayor-varios", 1100) { a, _ -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.WholesaleSettings) } }
        finally { WholesalePreview.bulkDialog = false }
        // La cotización por mayor y el pedido a domicilio por mayor.
        val qid = runBlocking { r.saveQuote(null, pepe, pepe.name, Wholesale.reprice(sample, byId, c, true, "RD$", regroup = false), 0, 15, "", com.vitrinapos.data.QuoteStatus.SENT,
            wholesale = true, wholesaleBy = Wholesale.BY_CLIENT) }
        shoot(g, "mayor-cotizacion", 1500) { a, _ -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.QuoteEditor(qid)) }
        val did = runBlocking { r.saveDelivery(com.vitrinapos.data.Op.SaveDelivery(null, "u-shot", pepe.id, "", address = "Calle Duarte #45, Villa Mella",
            lines = Wholesale.reprice(sample.take(3), byId, c, true, "RD$", regroup = false), wholesale = true)) }
        shoot(g, "mayor-domicilio", 1500) { a, _ -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.DeliveryForm(did)) }
        // El ticket de la venta (pantalla de la venta).
        val last = r.db.saleQueries.selectRecent(5).executeAsList().first { it.wholesale == 1L }
        shoot(g, "mayor-venta", 1400) { a, _ -> a.clearCart(); a.selectTab(Screen.More); a.open(Screen.SaleDetail(last.id)) }
        r.close()
    }
}
