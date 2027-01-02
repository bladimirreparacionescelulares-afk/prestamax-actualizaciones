package com.vitrinapos

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.input.key.Key
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Pack
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Colmado: la categoría con buscador (crear y elegir), "¿Cómo lo vendes?", vender 20 mentas en la ventana pequeña y
 * "20*" en Vender (con el lector, tocando el producto, y con una cantidad que no vale).
 */
@OptIn(ExperimentalTestApi::class)
class VentaRapidaColmadoTest {
    companion object {
        const val ARROZ = "7460170303012"
        const val MENTA = "7622210100658"
        const val FUNDA = "7622210100665"

        /** Un colmado con categorías, la menta (2 por RD$5 y la funda de 100), arroz, aceite y jamón por libra. */
        fun sample(tag: String): AppGraph {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
            val g = AppGraph(DesktopPlatform())
            val r = g.repo
            runBlocking {
                r.saveSettings(r.settings.value.copy(
                    businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", requireCash = false,
                    modTaller = false, modImei = false, modVariants = false,
                ))
                r.metaPut("deviceName", "Caja 1")
                r.saveUser(null, "Juan Pérez", "2468", Roles.ADMIN, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                val dulces = r.saveCategory(null, "Galletas, dulces y picaderas", 0xFFC2185B)
                r.saveCategory(null, "galletas", 0xFF6D4C41)
                val embutidos = r.saveCategory(null, "Embutidos (por libra)", 0xFFD84315)
                val viveres = r.saveCategory(null, "Víveres", 0xFF2E7D32)
                r.saveCategory(null, "Bebés", 0xFF1565C0)
                r.saveProduct(ProductDraft(null, "Menta Halls", MENTA, dulces, null, 150, 300, 500.0, 50.0, "und", true, true, null, "", packs = listOf(
                    Pack(qty = 2.0, price = 500, deal = true), Pack(name = "Funda", qty = 100.0, price = 14_500, code = FUNDA))))
                r.saveProduct(ProductDraft(null, "Galletas Club Social", "7622300441937", dulces, null, 1100, 1500, 48.0, 12.0, "und", true, true, null, ""))
                r.saveProduct(ProductDraft(null, "Arroz Selecto 5 lb", ARROZ, viveres, null, 20_000, 24_500, 50.0, 5.0, "und", true, true, null, ""))
                r.saveProduct(ProductDraft(null, "Aceite Crisol 1 lt", "7461234500017", viveres, null, 18_000, 26_000, 30.0, 5.0, "und", true, true, null, ""))
                r.saveProduct(ProductDraft(null, "Jamón picado", "JAM-1", embutidos, null, 9_000, 12_500, 40.0, 0.0, "lb", true, true, null, ""))
            }
            return g
        }
    }

    private val canvas = object : java.awt.Component() {}
    private val digits = listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)

    /** El lector: cada tecla a 5 ms y Enter al final (también el "*" que algunos lectores mandan delante del código). */
    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    private fun wedge(code: String): Boolean {
        var at = System.currentTimeMillis()
        code.forEach { ch ->
            val vk = if (ch.isDigit()) java.awt.event.KeyEvent.VK_0 + (ch - '0') else java.awt.event.KeyEvent.VK_MULTIPLY
            val key = if (ch.isDigit()) digits[ch - '0'] else Key.NumPadMultiply
            val awt = java.awt.event.KeyEvent(canvas, java.awt.event.KeyEvent.KEY_PRESSED, at, 0, vk, ch)
            com.vitrinapos.platform.DesktopWedge.key(androidx.compose.ui.input.key.KeyEvent(key, androidx.compose.ui.input.key.KeyEventType.KeyDown, ch.code, nativeEvent = awt))
            at += 5
        }
        val awt = java.awt.event.KeyEvent(canvas, java.awt.event.KeyEvent.KEY_PRESSED, at, 0, java.awt.event.KeyEvent.VK_ENTER, '\n')
        return com.vitrinapos.platform.DesktopWedge.key(androidx.compose.ui.input.key.KeyEvent(Key.Enter, androidx.compose.ui.input.key.KeyEventType.KeyDown, '\n'.code, nativeEvent = awt))
    }

    private fun ComposeUiTest.settle() { if (mainClock.autoAdvance) waitForIdle() else repeat(6) { mainClock.advanceTimeBy(250) } }

    private fun ComposeUiTest.start(g: AppGraph, auto: Boolean = false, setup: (AppState) -> Unit): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        // En la ficha el reloj corre solo (desplazar la pantalla es animado); en Vender se avanza a mano.
        mainClock.autoAdvance = auto
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                app = a; setup(a)
            }
        }
        settle()
        return app!!
    }

    @Test
    fun categoriaConBuscador() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val g = sample("colmado-categoria")
        val app = start(g) { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm()) }
        onNodeWithTag("campo-Categoría").performClick()
        settle()
        onNodeWithTag("ventana-categoria").assertExists()
        onNodeWithText("Víveres").assertExists()
        // Buscar "gal": las dos de galletas (con cuántos productos tienen) y la opción de crear.
        onNodeWithTag("categoria-buscar").performTextInput("gal")
        settle()
        onNodeWithText("Galletas, dulces y picaderas").assertExists()
        onNodeWithText("galletas").assertExists()
        onNodeWithText("Víveres").assertDoesNotExist()
        onNodeWithText("+ Crear \"gal\" como categoría nueva").assertExists()
        onNodeWithText("Borra lo escrito para ver todas (5).").assertExists()
        // Lo que ya existe (sin contar mayúsculas ni tildes) no se ofrece crear.
        onNodeWithTag("categoria-buscar").performTextReplacement("BEBES")
        settle()
        onNodeWithTag("categoria-crear").assertDoesNotExist()
        // Crear una nueva: queda creada y elegida.
        onNodeWithTag("categoria-buscar").performTextReplacement("Pan y repostería")
        settle()
        onNodeWithTag("categoria-crear").performClick()
        settle()
        // Se guarda aparte (en otro hilo): en una máquina lenta tarda un poco; se espera con reloj de verdad.
        esperar("se creó la categoría") { app.repo.categories.value.any { it.name == "Pan y repostería" } }
        val pan = app.repo.categories.value.firstOrNull { it.name == "Pan y repostería" }
        assertNotNull(pan, "se creó la categoría")
        onNodeWithTag("ventana-categoria").assertDoesNotExist()
        assertTrue(onAllNodesWithText("Pan y repostería").fetchSemanticsNodes().isNotEmpty())
        // Enter elige la primera que coincide.
        onNodeWithTag("campo-Categoría").performClick()
        settle()
        onNodeWithTag("categoria-buscar").performTextInput("embu")
        settle()
        onNodeWithTag("categoria-buscar").performKeyInput { pressKey(Key.Enter) }
        settle()
        onNodeWithTag("ventana-categoria").assertDoesNotExist()
        assertTrue(onAllNodesWithText("Embutidos (por libra)").fetchSemanticsNodes().isNotEmpty())
        // "Sin categoría" la quita.
        onNodeWithTag("campo-Categoría").performClick()
        settle()
        onNodeWithText("Sin categoría").performClick()
        settle()
        onNodeWithTag("ventana-categoria").assertDoesNotExist()
        assertEquals(6, app.repo.categories.value.size)
    }

    @Test
    fun comoLoVendes() = runDesktopComposeUiTest(width = 1440, height = 1700) {
        val g = sample("colmado-unidad")
        start(g) { it.selectTab(Screen.Catalog); it.open(Screen.ProductForm()) }
        // ③ ¿Cómo lo vendes?: Por unidad de entrada y, debajo, la unidad exacta ("Lo cuentas por").
        onNodeWithTag("vende-unidad").assertIsSelected()
        onNodeWithTag("unidad-exacta").performClick()
        settle()
        onNodeWithTag("ventana-unidad").assertExists()
        listOf("POR UNIDAD", "POR PESO (BÁSCULA)", "POR MEDIDA", "OTROS", "Funda", "Docena", "Cajetilla", "Onza", "Galón", "Yarda", "+ Otra unidad").forEach { onNodeWithText(it).assertExists() }
        onNodeWithText("Por peso: va a la báscula y se cobra con decimales (1.5 lb).").assertExists()
        onNodeWithText("Funda").performClick()
        settle()
        onNodeWithTag("ventana-unidad").assertDoesNotExist()
        assertTrue(onAllNodesWithText("Funda").fetchSemanticsNodes().isNotEmpty())
        // Libra: queda por peso (la tarjeta "Por peso"), con su número de báscula.
        onNodeWithTag("unidad-exacta").performClick()
        settle()
        onNodeWithText("Libra").performClick()
        settle()
        onNodeWithTag("vende-peso").assertIsSelected()
        onNodeWithText("Número de báscula").assertExists()
        onAllNodesWithText("Libra").fetchSemanticsNodes().isNotEmpty().let { assertTrue(it) }
        // Una unidad propia: de vuelta a "Por unidad" y "+ Otra unidad".
        onNodeWithTag("vende-unidad").performClick()
        settle()
        onNodeWithTag("unidad-exacta").performClick()
        settle()
        onNodeWithText("+ Otra unidad").performClick()
        settle()
        onNodeWithTag("unidad-otra").performTextInput("Bulto")
        onNodeWithText("Usar").performClick()
        settle()
        onNodeWithTag("ventana-unidad").assertDoesNotExist()
        assertTrue(onAllNodesWithText("Bulto").fetchSemanticsNodes().isNotEmpty())
        onNodeWithTag("vende-unidad").assertIsSelected()
        // Ya no es por peso.
        onNodeWithText("Número de báscula").assertDoesNotExist()
    }

    @Test
    fun venderVeinteMentas() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val g = sample("colmado-veinte")
        val app = start(g) { it.selectTab(Screen.Pos) }
        val menta = app.repo.products.value.first { it.code == MENTA }
        app.packPicker = menta.id
        settle()
        onNodeWithTag("ventana-vender-rapido").assertExists()
        onNodeWithTag("atajo-100").assertExists()
        onNodeWithTag("atajo-20").performClick()
        settle()
        onNodeWithTag("vender-cuenta").assertTextContains("20 con la oferta 2 por RD$5 = RD$50.00")
        onNodeWithText("Agregar 20 · RD$50.00").assertIsEnabled()
        // Más de lo que hay: no deja (y dice cuántas quedan).
        onNodeWithTag("vender-cantidad").performTextReplacement("600")
        settle()
        onNodeWithText("Solo quedan 500 unidades").assertExists()
        onNodeWithTag("vender-agregar").assertIsNotEnabled()
        // La funda de 100: 2 fundas.
        onNodeWithTag("opcion-Funda (100)").performClick()
        onNodeWithTag("vender-cantidad").performTextReplacement("2")
        settle()
        onNodeWithTag("vender-cuenta").assertTextContains("2 fundas (200 unidades) = RD$290.00")
        // De vuelta a la unidad con 20 y Enter agrega.
        onNodeWithTag("opcion-unidad").performClick()
        onNodeWithTag("vender-cantidad").performTextReplacement("20")
        settle()
        onNodeWithTag("vender-cantidad").performKeyInput { pressKey(Key.Enter) }
        settle()
        assertNull(app.packPicker, "se cerró")
        assertEquals(20.0, app.qtyInCart(menta.id))
        assertEquals(5_000, app.cart.sumOf { it.amount })
    }

    @Test
    fun veinteAsteriscoYElLector() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val g = sample("colmado-multiplicador")
        val app = start(g) { it.selectTab(Screen.Pos) }
        // "20*" en el buscador: sale "× 20" y el próximo código entra 20 veces.
        onNodeWithTag("vender-buscar").performTextInput("20*")
        settle()
        onNodeWithTag("multiplicador", useUnmergedTree = true).assertTextContains("× 20")
        onNodeWithText("El próximo producto que escanees o toques entra 20 veces. Sirve con el lector.").assertExists()
        assertTrue(wedge(ARROZ))
        settle()
        val arroz = app.repo.products.value.first { it.code == ARROZ }
        assertEquals(20.0, app.qtyInCart(arroz.id))
        onNodeWithTag("multiplicador", useUnmergedTree = true).assertDoesNotExist()
        // El siguiente vuelve a ser de uno.
        assertTrue(wedge(ARROZ))
        settle()
        assertEquals(21.0, app.qtyInCart(arroz.id))
        // El lector que escribe la cantidad pegada al código ("3*" + código): la funda de mentas entra 3 veces.
        assertTrue(wedge("3*$FUNDA"))
        settle()
        val menta = app.repo.products.value.first { it.code == MENTA }
        assertEquals(300.0, app.qtyInCart(menta.id))
        // Tocando el producto: "5 x aceite" filtra y al tocarlo entran 5.
        onNodeWithTag("vender-buscar").performTextReplacement("5 x aceite")
        settle()
        onNodeWithTag("multiplicador", useUnmergedTree = true).assertTextContains("× 5")
        onNodeWithText("Aceite Crisol 1 lt").performClick()
        settle()
        val aceite = app.repo.products.value.first { it.name.startsWith("Aceite") }
        assertEquals(5.0, app.qtyInCart(aceite.id))
        onNodeWithTag("multiplicador", useUnmergedTree = true).assertDoesNotExist()
        // Lo que se pesa abre "Vender rápido" con la cantidad puesta.
        onNodeWithTag("vender-buscar").performTextReplacement("2*")
        settle()
        val jamon = app.repo.products.value.first { it.code == "JAM-1" }
        app.tapProduct(jamon)
        settle()
        assertEquals(jamon.id, app.packPicker)
        assertEquals(2.0, app.packPickerQty)
        app.packPicker = null; app.packPickerQty = null
        settle()
        // 0 y más de 9999 no valen: se avisa y no entra nada.
        val before = app.cart.sumOf { it.units }
        onNodeWithTag("vender-buscar").performTextReplacement("0*")
        settle()
        onNodeWithTag("multiplicador", useUnmergedTree = true).assertTextContains("1 a 9999")
        assertTrue(wedge(ARROZ))
        settle()
        assertEquals(before, app.cart.sumOf { it.units })
        assertNull(app.sellTimes)
        onNodeWithTag("vender-buscar").performTextReplacement("10000*")
        settle()
        onNodeWithText("La cantidad va de 1 a 9999. Escribe, por ejemplo, 20* y luego el producto.").assertExists()
        assertFalse(app.sellTimes != null)
        // Sin existencias suficientes: el aviso de siempre, nada entra.
        onNodeWithTag("vender-buscar").performTextReplacement("80*")
        settle()
        assertTrue(wedge(ARROZ))
        settle()
        assertEquals(21.0, app.qtyInCart(arroz.id))
        ScanWedge.reset()
    }
}
