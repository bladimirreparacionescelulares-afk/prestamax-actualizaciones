package com.vitrinapos

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.HeldSale
import com.vitrinapos.data.HeldSales
import com.vitrinapos.data.PriceChange
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.FunctionKeys
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.HeldCloseDialog
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Ventas en espera (la maqueta aprobada): "En espera" (botón y F8) guarda la venta y deja el carrito listo; las pestañas
 * con cuántos y hace cuánto (amarillo a los 30 min); tocar una la retoma y guarda sola la de ahora; el precio que cambió
 * mientras esperaba; siguen ahí al reabrir la app; el cierre de caja no deja cerrar sin decidir y borrar queda en la
 * Actividad. Y las capturas:
 *   ./gradlew :composeApp:desktopTest --tests '*VentasEnEspera*' -Dscreenshots=CARPETA [-Dguia=.../guia/capturas]
 */
@OptIn(ExperimentalTestApi::class)
class VentasEnEsperaShots {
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
                r.saveUser(null, "Luis", "1357", Roles.SELLER, true)
                r.currentUser.value = admin(g)
                r.saveProduct(ProductDraft(null, "Arroz Selecto", "7460001", null, null, 3_800, 4_500, 50.0, 0.0, "und", true, true, null, ""))
                r.saveProduct(ProductDraft(null, "Aceite Crisol", "7460002", null, null, 13_000, 16_000, 30.0, 0.0, "und", true, true, null, ""))
                r.saveProduct(ProductDraft(null, "Leche Rica 1 L", "7460003", null, null, 9_000, 11_000, 40.0, 0.0, "und", true, true, null, ""))
                r.saveProduct(ProductDraft(null, "Menta Halls", "7460004", null, null, 150, 250, 500.0, 0.0, "und", true, true, null, ""))
                r.saveProduct(ProductDraft(null, "Salami", "7460005", null, null, 12_000, 18_000, 20.0, 0.0, "lb", true, true, null, ""))
                r.saveProduct(ProductDraft(null, "Pan sobao", "7460006", null, null, 600, 1_000, 100.0, 0.0, "und", true, true, null, ""))
                r.saveClient(null, "Juan Pérez", "809-555-0101", "", "", "", "")
            }
        }
        return g
    }

    private fun admin(g: AppGraph) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
    private fun user(g: AppGraph, name: String) = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.name == name }
    private fun AppState.p(name: String) = repo.products.value.first { it.name == name }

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

    private fun ComposeUiTest.start(g: AppGraph, who: String? = null, setup: (AppState) -> Unit = {}): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = if (who == null) admin(g) else user(g, who)
                a.selectTab(Screen.Pos)
                app = a; setup(a)
            }
        }
        settle()
        return app!!
    }

    private fun ComposeUiTest.pill(name: String) = onNode(hasTestTag("espera-tab") and hasText(name, substring = true))

    @Test
    fun ponerEnEsperaConElBotonYConF8() = runDesktopComposeUiTest(1280, 800) {
        val g = graph("espera-boton")
        val app = start(g)
        // Con el carrito vacío no hay nada que poner en espera.
        onNodeWithTag("espera-boton").assertIsNotEnabled()
        assertTrue(!FunctionKeys.press(8)); assertTrue(!app.holdAsk)
        app.addToCart(app.p("Aceite Crisol")); app.addToCart(app.p("Aceite Crisol")); app.addToCart(app.p("Pan sobao"))
        app.cartClient = app.repo.db.clientQueries.selectAll().executeAsList().first()
        settle()
        onNodeWithTag("espera-boton").performClick()
        waitTag("espera-dialogo")
        waitText("2 productos · RD$330.00")
        onNodeWithText("Cliente: Juan Pérez").assertExists()
        onNodeWithText("Vacío = \"Venta 1\"").assertExists()
        onNodeWithTag("espera-nombre").performTextInput("Juan")
        onNodeWithTag("espera-guardar").performClick()
        until("se guardó") { app.heldSales.size == 1 }
        val juan = app.heldSales.single()
        assertEquals("Juan", juan.name); assertEquals(2, juan.count); assertEquals("Juan Pérez", juan.clientName)
        assertEquals("Ana Martínez", juan.userName)
        // El carrito quedó vacío y sin cliente, listo para el siguiente.
        assertTrue(app.cart.isEmpty()); assertNull(app.cartClient)
        waitTag("espera-pestanas")
        // F8 con algo en el carrito abre la ventana; Enter guarda con el nombre "Venta 2".
        app.addToCart(app.p("Leche Rica 1 L"))
        settle()
        assertTrue(FunctionKeys.press(8))
        waitTag("espera-nombre")
        onNodeWithTag("espera-nombre").performImeAction()
        until("Venta 2") { app.heldSales.size == 2 }
        assertEquals("Venta 2", app.heldSales.last().name)
        assertTrue(app.cart.isEmpty())
        g.repo.close()
    }

    @Test
    fun pestanasConCuantosYHaceCuantoAmarilloALos30() = runDesktopComposeUiTest(1280, 800) {
        val g = graph("espera-pestanas")
        var now = Time.now()
        val app = start(g) { it.clock = { now } }
        app.addToCart(app.p("Arroz Selecto")); app.addToCart(app.p("Arroz Selecto")); app.addToCart(app.p("Menta Halls"))
        app.holdCart("Juan")
        app.addToCart(app.p("Leche Rica 1 L")); app.addToCart(app.p("Leche Rica 1 L"))
        now += 4 * 60_000L
        mainClock.advanceTimeBy(21_000)
        settle()
        waitText("Actual · 1")
        until("Juan · 2 · 4 min") { has(hasTestTag("espera-tab") and hasText("Juan · 2 · 4 min")) }
        assertTrue(!has(hasTestTag("espera-tab-vieja")))
        // A los 30 minutos sale en amarillo.
        now += 30 * 60_000L
        mainClock.advanceTimeBy(21_000)
        waitTag("espera-tab-vieja")
        until("34 min") { has(hasTestTag("espera-tab-vieja") and hasText("Juan · 2 · 34 min")) }
        g.repo.close()
    }

    @Test
    fun cambiarDeVentaGuardaLaDeAhora() = runDesktopComposeUiTest(1280, 800) {
        val g = graph("espera-cambiar")
        val app = start(g)
        val aceite = app.p("Aceite Crisol"); val arroz = app.p("Arroz Selecto")
        app.addToCart(aceite); app.addToCart(aceite)
        app.cartDiscount = 1_000
        app.holdCart("Juan")
        app.addToCart(arroz)
        settle()
        waitTag("espera-tab")
        // Tocar "Juan": vuelve su venta (con su descuento) y la de ahora queda en espera como "Venta 2".
        pill("Juan").performClick()
        until("retomó Juan") { app.cart.singleOrNull()?.productId == aceite.id }
        assertEquals(2.0, app.cart.single().qty); assertEquals(1_000L, app.cartDiscount)
        assertEquals(listOf("Venta 2"), app.heldSales.map { it.name })
        assertEquals(arroz.id, app.heldSales.single().cart.single().productId)
        // "+ Nueva": la de ahora a espera y el carrito vacío.
        onNodeWithTag("espera-nueva").performClick()
        until("nueva") { app.cart.isEmpty() && app.heldSales.size == 2 }
        // Con el carrito vacío, tocar una no crea una espera vacía.
        pill("Venta 2").performClick()
        until("retomó Venta 2") { app.cart.singleOrNull()?.productId == arroz.id }
        assertEquals(1, app.heldSales.size)
        // No aparta mercancía: la existencia sigue igual.
        assertEquals(30.0, app.p("Aceite Crisol").stock)
        g.repo.close()
    }

    @Test
    fun retomarConUnPrecioQueCambioConPermiso() = runDesktopComposeUiTest(1280, 800) {
        val g = graph("espera-precio-admin")
        val app = start(g)
        val aceite = app.p("Aceite Crisol")
        app.addToCart(aceite); app.addToCart(app.p("Pan sobao"))
        app.holdCart("Juan")
        runBlocking { app.repo.setPrices(listOf(PriceChange(aceite.id, 16_500))) }
        until("precio nuevo") { app.p("Aceite Crisol").price == 16_500L }
        settle()
        pill("Juan").performClick()
        waitTag("espera-precios")
        waitText("Juan · en espera hace 0 min")
        waitText("1 precio cambió mientras esperaba:")
        waitText("Aceite Crisol: RD$160 → RD$165")
        assertEquals(16_500L, app.cart.first { it.productId == aceite.id }.price, "entra con el nuevo")
        onNodeWithTag("espera-precio-antes").performClick()
        until("precio de antes") { app.cart.first { it.productId == aceite.id }.price == 16_000L }
        assertNull(app.heldResume)
        g.repo.close()
    }

    @Test
    fun retomarConUnPrecioQueCambioSinPermiso() = runDesktopComposeUiTest(1280, 800) {
        val g = graph("espera-precio-vendedor")
        val app = start(g, who = "Luis")
        assertTrue(!app.can(com.vitrinapos.data.Permission.CHANGE_PRICES))
        val aceite = app.p("Aceite Crisol")
        app.addToCart(aceite)
        app.addToCart(app.p("Menta Halls"))
        app.holdCart("Mesa 1")
        runBlocking { app.repo.setPrices(listOf(PriceChange(aceite.id, 16_500))); app.repo.deleteProduct(app.p("Menta Halls").id) }
        until("cambios") { app.p("Aceite Crisol").price == 16_500L && app.repo.products.value.none { it.name == "Menta Halls" } }
        settle()
        pill("Mesa 1").performClick()
        waitTag("espera-precios")
        waitText("Se quitó Menta Halls: ya no está a la venta")
        assertTrue(!has(hasTestTag("espera-precio-antes")), "sin permiso solo sale el precio nuevo")
        onNodeWithTag("espera-precio-nuevo").performClick()
        until("cerró") { app.heldResume == null }
        assertEquals(listOf(16_500L), app.cart.map { it.price })
        g.repo.close()
    }

    @Test
    fun sigueAhiAlVolverAAbrirLaApp() {
        val dir = Files.createTempDirectory("espera-reabrir").toFile()
        val g = graph("espera-reabrir", dir)
        val scope = CoroutineScope(Dispatchers.Default)
        val app = AppState(g, scope)
        app.addToCart(app.p("Leche Rica 1 L"), 2.0)
        app.cartNote = "Sin funda"
        app.cartEcfType = 31
        val held = app.holdCart("Mesa 2")!!
        scope.cancel(); g.repo.close()
        // Otra vez la app, con los mismos datos (como después de un apagón).
        val g2 = graph("espera-reabrir", dir)
        val scope2 = CoroutineScope(Dispatchers.Default)
        try {
            val again = AppState(g2, scope2)
            assertEquals(listOf(held), again.heldSales.toList())
            again.resumeHeld(held.id)
            assertEquals(2.0, again.cart.single().qty); assertEquals("Sin funda", again.cartNote); assertEquals(31, again.cartEcfType)
            assertTrue(again.heldSales.isEmpty())
            assertEquals("", g2.repo.metaGet(HeldSales.KEY))
        } finally { scope2.cancel(); g2.repo.close() }
    }

    private fun ComposeUiTest.toCashClose(app: AppState) {
        app.selectTab(Screen.More); app.open(Screen.Cash)
        settle()
        // Sin contar por billete: "¿Ya lo contaste? Escribe el total" abre el campo del total.
        // (si la caja recuerda lo que se escribió antes, el campo ya está abierto).
        until("el total") { has(hasText("¿Ya lo contaste? Escribe el total")) || has(hasSetTextAction() and hasText("Efectivo contado", substring = true)) }
        if (has(hasText("¿Ya lo contaste? Escribe el total"))) { onNodeWithText("¿Ya lo contaste? Escribe el total").performClick(); settle() }
        waitText("Efectivo contado")
        onNode(hasSetTextAction() and hasText("Efectivo contado", substring = true)).performTextReplacement("0")
        settle()
        // Enseguida (sin mover el reloj): con el cursor parpadeando en el campo la pantalla nunca queda quieta.
        onNodeWithTag("cerrar-caja").performClick()
    }

    @Test
    fun cierreDeCajaIrACobrarlasOBorrarlas() = runDesktopComposeUiTest(1280, 1600) {
        val g = graph("espera-cierre")
        runBlocking { g.repo.openCashSession(0) }
        val app = start(g)
        app.addToCart(app.p("Arroz Selecto")); app.addToCart(app.p("Pan sobao"))
        app.holdCart("Juan")
        app.addToCart(app.p("Leche Rica 1 L"))
        app.holdCart("")
        until("caja abierta") { app.repo.openCash.value != null }
        // 1 · Ir a cobrarlas: vuelve a Vender y no se borra nada.
        toCashClose(app)
        waitTag("espera-cierre")
        waitText("Tienes 2 ventas en espera")
        waitText("Si cierras así, se borran. ¿Las cobras primero?")
        onNodeWithTag("espera-ir-cobrar").performClick()
        until("Vender") { app.current == Screen.Pos }
        assertEquals(2, app.heldSales.size)
        assertTrue(app.repo.openCash.value != null)
        // 2 · Borrarlas y cerrar: sigue el cierre y, al cerrar, se borran (queda en la Actividad).
        toCashClose(app)
        waitTag("espera-cierre")
        onNodeWithTag("espera-borrar-cerrar").performClick()
        waitText("La caja cuadra")
        assertEquals(2, app.heldSales.size, "no se borran hasta que la caja se cierra")
        // El "Cerrar caja" de la ventana (el último: la ventana está encima de la pantalla).
        val closes = onAllNodes(hasClickAction() and hasText("Cerrar caja"))
        closes[closes.fetchSemanticsNodes().size - 1].performClick()
        until("cerrada y borradas") { app.repo.openCash.value == null && app.heldSales.isEmpty() }
        until("en la actividad") {
            runBlocking { app.repo.activity(0, Long.MAX_VALUE) }.map { it.action }
                .containsAll(listOf("Borró la venta en espera 'Juan' (2 productos, RD$55.00)", "Borró la venta en espera 'Venta 2' (1 producto, RD$110.00)"))
        }
        assertEquals("", g.repo.metaGet(HeldSales.KEY))
        g.repo.close()
    }

    @Test
    fun borrarUnaPideConfirmarYQuedaEnLaActividad() = runDesktopComposeUiTest(1280, 800) {
        val g = graph("espera-borrar")
        val app = start(g)
        app.addToCart(app.p("Arroz Selecto"), 3.0)
        app.holdCart("Juan")
        settle()
        waitTag("espera-tab")
        pill("Juan").performTouchInput { longClick() }
        waitTag("espera-borrar")
        waitText("Guardada por Ana Martínez")
        onNodeWithTag("espera-borrar").performClick()
        waitText("Borrar la venta en espera")
        assertEquals(1, app.heldSales.size, "todavía no: falta confirmar")
        onNode(hasClickAction() and hasText("Borrar", substring = false)).performClick()
        until("borrada") { app.heldSales.isEmpty() }
        until("en la actividad") {
            runBlocking { app.repo.activity(0, Long.MAX_VALUE) }.any { it.action == "Borró la venta en espera 'Juan' (1 producto, RD$135.00)" }
        }
        g.repo.close()
    }

    @Test
    fun celularConLasFichasArribaDeLaBarra() = runDesktopComposeUiTest(412, 860) {
        val g = graph("espera-celular")
        val app = start(g)
        app.addToCart(app.p("Leche Rica 1 L")); app.addToCart(app.p("Pan sobao"))
        settle()
        waitTag("espera-boton-cel")
        onNodeWithTag("espera-boton-cel").performClick()
        waitTag("espera-nombre")
        onNodeWithText("Mesa 2").performClick()
        onNodeWithTag("espera-guardar").performClick()
        until("guardada") { app.heldSales.singleOrNull()?.name == "Mesa 2" }
        // La ficha se ve aunque el carrito esté vacío (no hay barra del carrito).
        waitTag("espera-chips")
        until("Mesa 2 · 2") { has(hasTestTag("espera-tab") and hasText("Mesa 2 · 2")) }
        assertTrue(!has(hasTestTag("barra-carrito")))
        pill("Mesa 2").performClick()
        until("retomada") { app.cart.size == 2 && app.heldSales.isEmpty() }
        waitTag("barra-carrito")
        g.repo.close()
    }

    // ---------- Capturas ----------

    /** Ventas en espera como en la maqueta: Juan (4 min), Señora de rojo (9 min) y Venta 3 (34 min). */
    private fun seed(g: AppGraph) {
        val r = g.repo
        // La lista de productos se refresca aparte: se espera a que estén todos (en GitHub a veces faltaba uno).
        val names = listOf("Arroz Selecto", "Aceite Crisol", "Salami", "Leche Rica 1 L", "Pan sobao", "Menta Halls")
        var ps = r.products.value.associateBy { it.name }
        val until = System.currentTimeMillis() + 10_000
        while (!names.all { it in ps } && System.currentTimeMillis() < until) { Thread.sleep(50); ps = r.products.value.associateBy { it.name } }
        val now = Time.now()
        fun line(n: String, q: Double) = HeldSales.lineOf(CartLine.of(ps.getValue(n), q), ps.getValue(n))
        val ana = admin(g)
        val juan = r.db.clientQueries.selectAll().executeAsList().first()
        val sales = listOf(
            HeldSale("h1", "Juan", now - 4 * 60_000L, ana.id, ana.name, listOf(line("Arroz Selecto", 1.0), line("Aceite Crisol", 1.0), line("Salami", 1.0)), juan.id, juan.name),
            HeldSale("h2", "Señora de rojo", now - 9 * 60_000L, ana.id, ana.name, listOf(line("Leche Rica 1 L", 3.0), line("Pan sobao", 2.0))),
            HeldSale("h3", "Venta 3", now - 34 * 60_000L, ana.id, ana.name, listOf(line("Menta Halls", 1.0), line("Pan sobao", 1.0))),
        )
        r.metaPut(HeldSales.KEY, HeldSales.encode(sales))
    }

    private fun current(a: AppState) {
        a.clearCart()
        a.cart += CartLine.of(a.p("Leche Rica 1 L"), 2.0)
        a.cart += CartLine.of(a.p("Pan sobao"), 1.0)
    }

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
        val g = graph("espera-shots")
        seed(g)
        app(g, "espera-pc", 1280, 800) { current(it); it.selectTab(Screen.Pos) }
        app(g, "espera-dialogo-pc", 1280, 800) { current(it); it.selectTab(Screen.Pos); it.holdAsk = true }
        seed(g)
        app(g, "espera-celular", 412, 880) { current(it); it.selectTab(Screen.Pos) }
        seed(g)
        // Retomar a Juan con el aceite más caro (RD$160 → RD$165).
        runBlocking { g.repo.setPrices(listOf(PriceChange(g.repo.products.value.first { it.name == "Aceite Crisol" }.id, 16_500))) }
        Thread.sleep(300)
        app(g, "espera-precios-pc", 1280, 800) { it.clearCart(); it.selectTab(Screen.Pos); it.resumeHeld("h1") }
        seed(g)
        runBlocking { g.repo.openCashSession(0) }
        for ((name, w, h) in listOf(Triple("espera-cierre-pc", 1280, 800), Triple("espera-cierre-celular", 412, 880))) scene(name, w, h) {
            var holder by remember { mutableStateOf<AppState?>(null) }
            Box {
                App(g) { a -> a.repo.currentUser.value = admin(g); a.clearCart(); a.selectTab(Screen.More); a.open(Screen.Cash); holder = a }
                holder?.let { a -> CompositionLocalProvider(LocalAppState provides a) { VitrinaTheme(dark = false) { HeldCloseDialog(a, {}, {}, {}) } } }
            }
        }
        g.repo.close()
    }
}
