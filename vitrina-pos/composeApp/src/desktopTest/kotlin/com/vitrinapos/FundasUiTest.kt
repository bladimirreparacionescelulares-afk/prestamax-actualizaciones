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
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Pack
import com.vitrinapos.data.Packs
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.UnknownCodeDialog
import com.vitrinapos.ui.screens.summary
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * La menta que se vende suelta y por funda (guía 4.2): 100 sueltas al precio de la funda en el carrito, "¿Es el código
 * de…?" en "No conozco este código", el conteo que reconoce el código de la funda y el aviso en rojo de la funda por
 * debajo del costo. Capturas (computadora y celular) con -Dscreenshots=CARPETA.
 */
@OptIn(ExperimentalTestApi::class)
class FundasUiTest {
    companion object {
        const val MENTA = "7622210100658"
        const val FUNDA = "7622210100665"
        const val NUEVO = "7469999999993"

        /** Un colmado con la menta (RD$2.50, la funda de 100 a RD$145 sin código y "3 por 5") y la menta cara (cuesta RD$1.50). */
        fun sample(tag: String, fundaCode: String = ""): AppGraph {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
            val g = AppGraph(DesktopPlatform())
            val r = g.repo
            runBlocking {
                r.saveSettings(r.settings.value.copy(
                    businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", requireCash = false,
                    modTaller = false, modImei = false, modVariants = false, taxRate = 18.0, pricesIncludeTax = true,
                ))
                r.metaPut("deviceName", "Caja 1")
                r.saveUser(null, "Juan Pérez", "2468", Roles.ADMIN, true)
                r.saveUser(null, "Ana Cajera", "1357", Roles.SELLER, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                r.saveProduct(ProductDraft(null, "Menta Halls", MENTA, null, null, 100, 250, 1000.0, 100.0, "und", true, true, null, "", packs = listOf(
                    Pack("Funda", 100.0, 14_500, fundaCode), Pack(qty = 3.0, price = 500, deal = true))))
                r.saveProduct(ProductDraft(null, "Menta cara", "MEN-2", null, null, 150, 250, 500.0, 100.0, "und", true, true, null, "", packs = listOf(
                    Pack("Funda", 100.0, 14_500), Pack(qty = 3.0, price = 500, deal = true))))
                r.saveProduct(ProductDraft(null, "Menta sin costo", "MEN-3", null, null, 0, 250, 500.0, 100.0, "und", true, true, null, "", packs = listOf(
                    Pack("Funda", 100.0, 14_500))))
                r.saveProduct(ProductDraft(null, "Leche Rica 1 L", "7461111111116", null, null, 5_000, 7_500, 50.0, 5.0, "und", true, true, null, ""))
            }
            return g
        }
    }

    private fun ComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(250) } }

    private fun ComposeUiTest.waitFor(what: String, cond: () -> Boolean) {
        repeat(150) { if (cond()) return; Thread.sleep(20); mainClock.advanceTimeBy(50) }
        assertTrue(cond(), what)
    }

    private fun ComposeUiTest.start(g: AppGraph, role: String = Roles.ADMIN, setup: (AppState) -> Unit = { it.selectTab(Screen.Pos) }): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == role }
                setup(a); app = a
            }
        }
        settle()
        return app!!
    }

    private fun AppState.product(name: String) = repo.products.value.first { it.name == name }
    private fun AppState.toastText() = snackbar.currentSnackbarData?.visuals?.message

    @Test
    fun cienSueltasSeCobranComoFunda() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val app = start(sample("fundas-carrito"))
        val menta = app.product("Menta Halls")
        // 103 sueltas (como si se escribieran en la ventana): la funda la pone el carrito + la oferta.
        assertTrue(app.addToCart(menta, 103.0))
        settle()
        assertEquals(listOf("Menta Halls · Funda (100)" to 1.0, "Menta Halls · 3 por 5" to 1.0), app.cart.map { it.name to it.qty })
        assertEquals(15_000, app.cart.sumOf { it.amount })
        onNodeWithTag("carrito-funda-sola", useUnmergedTree = true).assertExists()
        onNodeWithText("100 unidades = 1 funda (RD$145.00)", useUnmergedTree = true).assertExists()
        // Al quitar 3 queda la funda sola; al quitar una más ya no llega a la funda (99 sueltas con la oferta).
        app.setLineQty(1, 0.0); settle()
        assertEquals(14_500, app.cart.sumOf { it.amount })
        app.setLineQty(0, 2.0); settle()
        assertEquals(listOf("Menta Halls · Funda (100)" to 2.0), app.cart.map { it.name to it.qty }, "200 sueltas = 2 fundas")
        app.removeOne(menta.id); settle()
        assertEquals(199.0, app.cart.sumOf { it.units })
        assertEquals(14_500L + 33 * 500, app.cart.sumOf { it.amount }, "1 funda + 33 × (3 por 5)")
        // La funda que se elige (o se escanea) queda como está y no se mezcla.
        app.clearCart()
        app.addPack(menta, Packs.presentations(menta).first()); app.addToCart(menta, 3.0); settle()
        assertEquals(listOf(false, true), app.cart.map { it.deal })
        onNodeWithTag("carrito-funda-sola", useUnmergedTree = true).assertDoesNotExist()
        // La cuenta de la ventana "Vender rápido".
        assertEquals("100 unidades = 1 funda (RD$145.00)", summary(menta, null, 100.0, Packs.bestPrice(menta, 100.0), "RD$").text)
        assertEquals("103 unidades = 1 funda (RD$145.00) + 1 × (3 por RD$5.00) = RD$150.00", summary(menta, null, 103.0, Packs.bestPrice(menta, 103.0), "RD$").text)
        assertEquals("20 con la oferta 3 por RD$5 (18) + 2 sueltas = RD$35.00", summary(menta, null, 20.0, Packs.bestPrice(menta, 20.0), "RD$").text)
    }

    @Test
    fun elCodigoDesconocidoVaALaFunda() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val app = start(sample("fundas-codigo"))
        val menta = app.product("Menta Halls")
        assertTrue(VenderEscanearTest.wedge(NUEVO))
        settle()
        onNodeWithTag("ventana-codigo-desconocido").assertExists()
        onNodeWithTag("codigo-producto-${menta.id}").performClick()
        settle()
        // Tiene funda: antes de guardar se pregunta de cuál es el código.
        onNodeWithText("¿Es el código de…?").assertExists()
        onNodeWithTag("codigo-de-unidad").assertExists()
        onNodeWithText("La unidad").assertExists()
        onNodeWithTag("codigo-de-Funda (100)").performClick()
        settle()
        waitFor("el código quedó en la funda") { Packs.presentations(app.product("Menta Halls")).first().code == NUEVO }
        assertEquals(MENTA, app.product("Menta Halls").code, "la unidad queda como estaba")
        assertEquals("", app.product("Menta Halls").altCodes)
        waitFor("la funda entró a la venta") { app.cart.any { it.packQty == 100.0 } }
        assertEquals(listOf("Menta Halls · Funda (100)" to 1.0), app.cart.map { it.name to it.qty })
        assertEquals(14_500, app.cart.sumOf { it.amount })
        // La próxima vez vende la funda directo.
        assertTrue(VenderEscanearTest.wedge(NUEVO))
        settle()
        onNodeWithTag("ventana-codigo-desconocido").assertDoesNotExist()
        assertEquals(listOf("Menta Halls · Funda (100)" to 2.0), app.cart.map { it.name to it.qty })
        // "La unidad" sigue el camino de siempre: ya tiene código, así que se pregunta antes de agregarle otro.
        assertTrue(VenderEscanearTest.wedge("7468888888884"))
        settle()
        onNodeWithTag("codigo-producto-${menta.id}").performClick(); settle()
        onNodeWithTag("codigo-de-unidad").performClick(); settle()
        onNodeWithText("Ya tiene otro código").assertExists()
        onNodeWithTag("codigo-solo-vender").performClick(); settle()
        assertEquals(1.0, app.cart.filter { it.packQty == 1.0 }.sumOf { it.qty })
        // La funda que ya tiene código: se pregunta antes de cambiarlo.
        assertTrue(VenderEscanearTest.wedge("7467777777775"))
        settle()
        onNodeWithTag("codigo-producto-${menta.id}").performClick(); settle()
        onNodeWithTag("codigo-de-Funda (100)").performClick(); settle()
        onNodeWithText("La funda ya tiene el código $NUEVO. ¿Se lo cambio por el nuevo? El código de antes deja de vender la funda.").assertExists()
        onNodeWithTag("codigo-cambiar").performClick(); settle()
        waitFor("cambió el código de la funda") { Packs.presentations(app.product("Menta Halls")).first().code == "7467777777775" }
        ScanWedge.reset()
    }

    @Test
    fun laCajeraEligeLaFundaPeroNoGuarda() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val app = start(sample("fundas-codigo-cajera"), role = Roles.SELLER)
        val menta = app.product("Menta Halls")
        assertTrue(VenderEscanearTest.wedge(NUEVO))
        settle()
        onNodeWithTag("codigo-producto-${menta.id}").performClick(); settle()
        onNodeWithText("Menta Halls se vende suelto y en presentación. Elige cuál vas a vender.").assertExists()
        onNodeWithTag("codigo-de-Funda (100)").performClick(); settle()
        assertEquals(listOf("Menta Halls · Funda (100)" to 1.0), app.cart.map { it.name to it.qty })
        Thread.sleep(200); settle()
        assertEquals("", Packs.presentations(app.product("Menta Halls")).first().code, "sin permiso no se guarda")
        ScanWedge.reset()
    }

    @Test
    fun elConteoReconoceLaFunda() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val app = start(sample("fundas-conteo", fundaCode = FUNDA)) { it.selectTab(Screen.More); it.open(Screen.Inventory); it.open(Screen.StockCount) }
        val menta = app.product("Menta Halls")
        onNodeWithTag("conteo-buscar").performTextInput(FUNDA)
        onNodeWithTag("conteo-buscar").performImeAction()
        settle()
        assertEquals(100.0, app.repo.countDraft()[menta.id]?.first, "la funda cuenta 100")
        assertEquals("Menta Halls · Funda (100): +100 · van 100", app.toastText())
        onNodeWithTag("conteo-buscar").performTextInput(MENTA)
        onNodeWithTag("conteo-buscar").performImeAction()
        settle()
        assertEquals(101.0, app.repo.countDraft()[menta.id]?.first, "la menta suelta cuenta 1")
        assertEquals("Menta Halls · van 101", app.toastText())
    }

    @Test
    fun avisoPorDebajoDelCosto() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val g = sample("fundas-costo")
        val cara = g.repo.products.value.first { it.name == "Menta cara" }
        val app = start(g) { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm(cara.id)) }
        // Costo RD$1.50: la funda de 100 cuesta RD$150 y se vende a RD$145; 3 mentas cuestan RD$4.50 y la oferta deja ganancia.
        onNodeWithText("Por debajo del costo: pierdes RD$5.00 por funda").assertExists()
        assertEquals(1, onAllNodesWithTag("bajo-costo").fetchSemanticsNodes().size)
        // No impide guardar.
        // En la computadora, Guardar está arriba a la derecha.
        onAllNodesWithText("Guardar")[0].performClick()
        waitFor("se guardó") { app.current !is Screen.ProductForm }
        // Sin costo no se dice nada; con costo RD$1.00 tampoco.
        app.open(Screen.ProductForm(app.product("Menta sin costo").id)); settle()
        onNodeWithTag("bajo-costo").assertDoesNotExist()
        app.back(); settle()
        app.open(Screen.ProductForm(app.product("Menta Halls").id)); settle()
        onNodeWithTag("bajo-costo").assertDoesNotExist()
        onNodeWithText("1000 unidades · Ajustar").assertExists()
        assertNull(app.cart.firstOrNull())
    }

    // ---------------- Capturas ----------------

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(40) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    @Composable
    private fun appWith(g: AppGraph, role: String, setup: (AppState) -> Unit, over: (@Composable (AppState) -> Unit)? = null) {
        var holder by remember { mutableStateOf<AppState?>(null) }
        Box {
            App(g) { a -> a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == role }; setup(a); holder = a }
            val a = holder
            if (over != null && a != null) CompositionLocalProvider(LocalAppState provides a) { VitrinaTheme(false) { over(a) } }
        }
    }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = sample("fundas-shots", fundaCode = FUNDA)
        val menta = g.repo.products.value.first { it.name == "Menta Halls" }
        val cara = g.repo.products.value.first { it.name == "Menta cara" }
        g.repo.saveCountDraft(mapOf(menta.id to (100.0 to 1000.0)))
        for ((suffix, w, h) in listOf(Triple("pc", 1280, 800), Triple("cel", 412, 860))) {
            scene(dir, "2-codigo-de-$suffix", w, h) {
                appWith(g, Roles.ADMIN, { a -> a.clearCart(); a.selectTab(Screen.Pos) }) { UnknownCodeDialog(NUEVO, whichFirst = menta) }
            }
            scene(dir, "3-conteo-$suffix", w, h) {
                appWith(g, Roles.ADMIN, { a -> a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.StockCount); a.toast("Menta Halls · Funda (100): +100 · van 100") })
            }
            scene(dir, "4-bajo-costo-$suffix", w, if (suffix == "pc") 1900 else 2300) {
                appWith(g, Roles.ADMIN, { a -> a.selectTab(Screen.Catalog); a.open(Screen.ProductForm(cara.id)) })
            }
            scene(dir, "1-carrito-$suffix", w, h) {
                appWith(g, Roles.ADMIN, { a -> a.clearCart(); a.selectTab(Screen.Pos); a.addToCart(menta, 103.0) })
            }
        }
    }
}
