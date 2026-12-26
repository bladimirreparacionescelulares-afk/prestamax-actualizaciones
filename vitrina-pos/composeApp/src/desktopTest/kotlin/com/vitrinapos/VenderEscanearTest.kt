package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.data.ScaleItem
import com.vitrinapos.data.Txp
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.platform.DesktopWedge
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.ScaleSendPreview
import com.vitrinapos.ui.screens.addByCode
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Vender: escanear enseguida con el lector USB (escribe como teclado), sin tocar el buscador. Las teclas pasan por lo mismo
 * que la ventana de la computadora ([DesktopWedge]). La etiqueta de la báscula entra con su peso (1.27 lb), y si el cursor
 * está en otro campo (el nombre del cliente) lo escrito es de ese campo. Capturas con -Dscreenshots=<carpeta>.
 */
@OptIn(ExperimentalTestApi::class)
class VenderEscanearTest {
    companion object {
        const val ARROZ = "7460170303012"
        /** 22 00001 00127 5: queso de freir, 1.27 lb. */
        const val LABEL = "2200001001275"

        fun sample(tag: String, orders: Boolean = false): AppGraph {
            System.setProperty("vitrina.dataDir", Files.createTempDirectory(tag).toString())
            val g = AppGraph(DesktopPlatform())
            val r = g.repo
            runBlocking {
                r.saveSettings(r.settings.value.copy(
                    businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, currencySymbol = "RD$", requireCash = false,
                    modTaller = false, modImei = false, modVariants = false).copy(ordersOn = orders).copy(
                    scaleOn = true, scalePrefixes = "22", scaleCodeLen = 5, scaleMode = "WEIGHT", scaleUnit = "lb", scaleDecimals = 2,
                ))
                r.metaPut("deviceName", "Caja 1")
                r.saveUser(null, "Juan Pérez", "2468", Roles.ADMIN, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                // Traídos de la báscula: sin contar existencia. El salami cuenta existencia y no tiene ("Agotado").
                r.saveProduct(ProductDraft(null, "Queso de freir", "", null, null, 0, 25_000, 0.0, 0.0, "lb", true, false, null, "", scale = ScaleInfo("00001", 15)))
                r.saveProduct(ProductDraft(null, "Salami Induveca", "", null, null, 0, 17_500, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00002", 10)))
                r.saveProduct(ProductDraft(null, "Jamón picado", "", null, null, 0, 12_500, 0.0, 0.0, "lb", true, false, null, "", scale = ScaleInfo("00003", 7)))
                r.saveProduct(ProductDraft(null, "Arroz Selecto 5 lb", ARROZ, null, null, 20_000, 24_500, 50.0, 5.0, "und", true, true, null, ""))
                r.saveProduct(ProductDraft(null, "Aceite Crisol 1 lt", "7461234500017", null, null, 18_000, 26_000, 30.0, 5.0, "und", true, true, null, ""))
                r.saveProduct(ProductDraft(null, "Habichuelas rojas 1 lb", "7461234500024", null, null, 6_000, 9_500, 40.0, 5.0, "und", true, true, null, ""))
            }
            return g
        }

        private val canvas = object : java.awt.Component() {}
        private val digits = listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)

        @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
        private fun down(ch: Char, at: Long): KeyEvent {
            val awt = java.awt.event.KeyEvent(canvas, java.awt.event.KeyEvent.KEY_PRESSED, at, 0, java.awt.event.KeyEvent.VK_0 + (ch - '0'), ch)
            return KeyEvent(digits[ch - '0'], KeyEventType.KeyDown, ch.code, nativeEvent = awt)
        }

        @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
        private fun enter(at: Long): KeyEvent {
            val awt = java.awt.event.KeyEvent(canvas, java.awt.event.KeyEvent.KEY_PRESSED, at, 0, java.awt.event.KeyEvent.VK_ENTER, '\n')
            return KeyEvent(Key.Enter, KeyEventType.KeyDown, '\n'.code, nativeEvent = awt)
        }

        /** El lector: cada número a 5 ms y Enter al final, por la misma puerta que la ventana. true si Vender lo tomó. */
        fun wedge(code: String): Boolean {
            var at = System.currentTimeMillis()
            code.forEach { ch -> DesktopWedge.key(down(ch, at)); at += 5 }
            return DesktopWedge.key(enter(at))
        }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(250) } }

    @Test
    fun escaneaSinTocarElBuscador() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val g = sample("vender-lector")
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                a.selectTab(Screen.Pos); app = a
            }
        }
        settle()
        onNodeWithText("Listo para escanear").assertExists()
        // Nadie tocó el buscador: el código entra al carrito.
        assertTrue(wedge(ARROZ), "Vender toma el código sin tocar el buscador")
        settle()
        assertEquals(listOf("Arroz Selecto 5 lb"), app!!.cart.map { it.name })
        // La etiqueta de la báscula: el queso con su peso (1.27 lb × 250 = 317.50), aunque no tenga existencia.
        assertTrue(wedge(LABEL))
        settle()
        val q = app!!.cart.last()
        assertEquals(1.27, q.qty); assertEquals(31_750, q.amount); assertEquals(LABEL, q.scale)
        // Lo que tecleó la persona despacio no es del lector.
        var at = System.currentTimeMillis()
        ARROZ.forEach { ch -> DesktopWedge.key(down(ch, at)); at += 150 }
        assertFalse(DesktopWedge.key(enter(at)))
        assertEquals(2, app!!.cart.size)
        // Un código que no existe: "No conozco este código" (elegir cuál es o crear el producto con el código).
        assertTrue(wedge("7469999999993"))
        settle()
        assertEquals("7469999999993", app!!.unknownCode)
        onNodeWithText("+ Crear producto nuevo").performClick()
        settle()
        assertTrue(app!!.current is Screen.ProductForm, "abre crear producto: ${app!!.current}")
        ScanWedge.reset()
    }

    @Test
    fun conElCursorEnOtroCampoNoSeLoRoba() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val g = sample("vender-lector-campo", orders = true)
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                a.selectTab(Screen.Pos); app = a
            }
        }
        settle()
        assertTrue(wedge(ARROZ))
        settle()
        assertEquals(1, app!!.cart.size)
        // El cursor en "¿A nombre de quién?" (el nombre del cliente del pedido): lo que escribe el lector es de ese campo.
        onNodeWithText("¿A nombre de quién?").performClick()
        settle()
        assertTrue(TypingFocus.active)
        assertFalse(wedge(ARROZ), "no se toma: el Enter sigue para el campo")
        settle()
        assertEquals(1, app!!.cart.size)
        ScanWedge.reset(); TypingFocus.reset()
    }

    /** Las capturas: "Traer de la báscula" con "Nombre distinto", Vender con "Listo para escanear" y el carrito después de la etiqueta. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = sample("vender-capturas")
        val file = Txp.write(listOf(
            ScaleItem(1, "Queso de freir", 25_000, 15), ScaleItem(2, "Salami Induveca", 17_500, 10), ScaleItem(3, "Jamón picado", 12_500, 7),
            ScaleItem(4, "Queso blanco", 21_000, 12),
        ), "22")
        // En Vitrina el número 1 era "Chinese Cabbage" (del archivo de fábrica) y la báscula tiene "Queso de freir".
        fun rename() = runBlocking {
            val q = g.repo.db.productQueries.selectActive().executeAsList().first { it.name == "Queso de freir" }
            g.repo.saveProduct(ProductDraft(q.id, "Chinese Cabbage", "", null, null, 0, 25_000, 20.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00001", 15)))
            g.repo.adjustStock(q.id, 20.0, "Conteo")
            val j = g.repo.db.productQueries.selectActive().executeAsList().first { it.name == "Jamón picado" }
            g.repo.saveProduct(ProductDraft(j.id, "Jamon picado", "", null, null, 0, 12_000, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00003", 7)))
        }
        data class Shot(val name: String, val w: Int, val h: Int, val prep: () -> Unit = {}, val act: (AppState) -> Unit)
        fun send(a: AppState) { a.selectTab(Screen.More); a.open(Screen.Inventory); a.open(Screen.ScaleSend) }
        fun label(a: AppState) { a.selectTab(Screen.Pos); a.addByCode(ARROZ, a.repo.products.value); a.addByCode(LABEL, a.repo.products.value) }
        val shots = listOf(
            Shot("2-vender-listo-para-escanear-pc", 1440, 860, act = { a -> a.selectTab(Screen.Pos) }),
            Shot("2-vender-listo-para-escanear-celular", 412, 860, act = { a -> a.wedgeSeen = true; a.selectTab(Screen.Pos) }),
            Shot("3-carrito-etiqueta-pc", 1440, 860, act = ::label),
            Shot("3-carrito-etiqueta-celular", 412, 860, act = { a -> a.wedgeSeen = true; label(a) }),
            // El salami cuenta existencia y no tiene: la ventana explica y el administrador puede permitirlo ahí mismo.
            Shot("5-etiqueta-sin-existencias-pc", 1440, 860, act = { a ->
                a.selectTab(Screen.Pos)
                val b = "2200002" + "00150"
                a.addByCode(b + com.vitrinapos.data.Scale.checkDigit(b), a.repo.products.value)
            }),
            Shot("1-traer-nombre-distinto-pc", 1440, 900, prep = { rename(); ScaleSendPreview.importFile = file }, act = ::send),
            Shot("1-traer-nombre-distinto-celular", 412, 1000, prep = { ScaleSendPreview.importFile = file }, act = ::send),
            Shot("4-ajustar-la-caja-pc", 1440, 900, prep = { runBlocking { g.repo.updateSettings { it.copy(scaleDecimals = 3) } } }, act = ::send),
            Shot("4-ajustar-la-caja-celular", 412, 1000, act = ::send),
        )
        for (sh in shots) {
            ScaleSendPreview.reset(); ScanWedge.reset(); TypingFocus.reset()
            sh.prep()
            val dens = if (sh.w < 600) 2f else 1.25f
            ImageComposeScene((sh.w * dens).toInt(), (sh.h * dens).toInt(), Density(dens)) {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    app.cart.clear()
                    sh.act(app)
                }
            }.use { sc ->
                var t = 0L
                repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(35) }
                File(dir, "${sh.name}.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        ScaleSendPreview.reset()
        g.repo.close()
    }
}
