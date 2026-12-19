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
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CodeLink
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.screens.UnknownCodeDialog
import com.vitrinapos.ui.theme.VitrinaTheme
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
 * Vender: "No conozco este código". Se escanea un código que no es de ningún producto, se elige cuál es y queda guardado:
 * la próxima vez entra directo. Si el producto ya tiene otro código se pregunta antes; quien no puede editar productos solo
 * lo vende. Capturas (computadora y celular) con -Dscreenshots=CARPETA.
 */
@OptIn(ExperimentalTestApi::class)
class CodigoDesconocidoUiTest {
    companion object {
        const val LECHE = "7461111111116"
        const val NUEVO = "7469999999993"
        const val NUEVO2 = "7468888888884"
        const val NUEVO3 = "7467777777775"

        /** Un colmado: menta y galleta de la lista lista (sin código de barras, con el interno), leche y arroz con su código. */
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
                r.saveUser(null, "Ana Cajera", "1357", Roles.SELLER, true)
                r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                fun d(name: String, code: String, price: Long) = ProductDraft(null, name, code, null, null, price / 2, price, 100.0, 5.0, "und", true, true, null, "")
                r.saveProduct(d("Menta Halls", "", 300))
                r.saveProduct(d("Galletas Club Social", "", 1_500))
                r.saveProduct(d("Leche Rica 1 L", LECHE, 7_500))
                r.saveProduct(d("Arroz Selecto 5 lb", "7460170303012", 24_500))
                r.saveProduct(d("Salami Induveca", "", 17_500))
            }
            return g
        }
    }

    private fun ComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(250) } }

    /** Lo que se guarda va a la base de datos en otro hilo: se espera (con el reloj de la pantalla corriendo). */
    private fun ComposeUiTest.waitFor(what: String, cond: () -> Boolean) {
        repeat(150) { if (cond()) return; Thread.sleep(20); mainClock.advanceTimeBy(50) }
        assertTrue(cond(), what)
    }

    private fun ComposeUiTest.start(g: AppGraph, role: String = Roles.ADMIN): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == role }
                a.selectTab(Screen.Pos); app = a
            }
        }
        settle()
        return app!!
    }

    private fun AppState.product(name: String) = repo.products.value.first { it.name == name }
    private fun AppState.qty(name: String) = cart.filter { it.name.startsWith(name) }.sumOf { it.qty }

    @Test
    fun eligeElProductoYQuedaGuardado() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val app = start(sample("codigo-desconocido"))
        val menta = app.product("Menta Halls")
        assertTrue(CodeLink.isInternal(menta.code), "de la lista lista: solo el código interno")
        // "3*" en el buscador y luego el lector: el código no es de nadie → "No conozco este código".
        app.sellTimes = 3
        assertTrue(VenderEscanearTest.wedge(NUEVO))
        settle()
        onNodeWithTag("ventana-codigo-desconocido").assertExists()
        onNodeWithText("No conozco este código").assertExists()
        onNodeWithTag("codigo-desconocido").assertExists()
        onNodeWithText(NUEVO).assertExists()
        onNodeWithText("¿Cuál de tus productos es? Lo eliges una vez y queda guardado.").assertExists()
        onNodeWithText("+ Crear producto nuevo").assertExists()
        // Primero los que no tienen código de barras; los dos que ya tienen dicen "ya tiene código".
        assertEquals(2, onAllNodesWithText("ya tiene código").fetchSemanticsNodes().size)
        // Buscar por nombre.
        onNodeWithTag("codigo-buscar").performTextInput("ment")
        settle()
        onNodeWithTag("codigo-producto-${app.product("Galletas Club Social").id}").assertDoesNotExist()
        onNodeWithTag("codigo-producto-${menta.id}").performClick()
        settle()
        onNodeWithTag("ventana-codigo-desconocido").assertDoesNotExist()
        // Queda guardado (y el interno sigue sirviendo) y entra a la venta con el "3*".
        waitFor("el código quedó en la menta") { app.product("Menta Halls").code == NUEVO }
        assertEquals(menta.code, app.product("Menta Halls").altCodes)
        waitFor("la menta entró a la venta") { app.qty("Menta Halls") == 3.0 }
        assertNull(app.sellTimes, "el 3* se usó")
        // La próxima vez entra directo, sin preguntar.
        assertTrue(VenderEscanearTest.wedge(NUEVO))
        settle()
        onNodeWithTag("ventana-codigo-desconocido").assertDoesNotExist()
        assertEquals(4.0, app.qty("Menta Halls"))
        // "Crear producto nuevo" abre la ficha con el código puesto.
        assertTrue(VenderEscanearTest.wedge(NUEVO2))
        settle()
        onNodeWithText("+ Crear producto nuevo").performClick()
        settle()
        assertEquals(NUEVO2, (app.current as? Screen.ProductForm)?.presetCode, "abre la ficha con el código: ${app.current}")
        ScanWedge.reset()
    }

    @Test
    fun yaTieneOtroCodigoPreguntaPrimero() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val app = start(sample("codigo-desconocido-otro"))
        val leche = app.product("Leche Rica 1 L")
        assertTrue(VenderEscanearTest.wedge(NUEVO2))
        settle()
        onNodeWithTag("codigo-producto-${leche.id}").performClick()
        settle()
        // Se pregunta antes: el que tenía no se borra, el nuevo se agrega.
        onNodeWithText("Ya tiene otro código").assertExists()
        onNodeWithText("Este producto ya tiene el código $LECHE. ¿Le agrego también el nuevo? Así los dos sirven.").assertExists()
        assertEquals(0.0, app.qty("Leche Rica"), "todavía no entra")
        onNodeWithTag("codigo-agregar").performClick()
        settle()
        waitFor("el nuevo quedó como otro código") { app.product("Leche Rica 1 L").altCodes == NUEVO2 }
        assertEquals(LECHE, app.product("Leche Rica 1 L").code)
        waitFor("la leche entró") { app.qty("Leche Rica") == 1.0 }
        // Los dos códigos sirven.
        assertTrue(VenderEscanearTest.wedge(NUEVO2)); settle()
        assertTrue(VenderEscanearTest.wedge(LECHE)); settle()
        assertEquals(3.0, app.qty("Leche Rica"))
        // "Solo venderlo": entra, pero el código no se guarda.
        assertTrue(VenderEscanearTest.wedge(NUEVO3))
        settle()
        onNodeWithTag("codigo-producto-${leche.id}").performClick()
        settle()
        onNodeWithTag("codigo-solo-vender").performClick()
        settle()
        assertEquals(4.0, app.qty("Leche Rica"))
        Thread.sleep(200); settle()
        assertFalse(NUEVO3 in app.product("Leche Rica 1 L").altCodes)
        assertTrue(VenderEscanearTest.wedge(NUEVO3))
        settle()
        onNodeWithTag("ventana-codigo-desconocido").assertExists()
        ScanWedge.reset()
    }

    @Test
    fun sinPermisoSoloLoVende() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val app = start(sample("codigo-desconocido-cajera"), role = Roles.SELLER)
        assertFalse(app.can(com.vitrinapos.data.Permission.CATALOG_EDIT))
        val galleta = app.product("Galletas Club Social")
        assertTrue(VenderEscanearTest.wedge(NUEVO))
        settle()
        onNodeWithText("¿Cuál de tus productos es? Lo vendes ahora; pídele a un administrador que le ponga el código.").assertExists()
        onNodeWithText("+ Crear producto nuevo").assertDoesNotExist()
        onNodeWithTag("codigo-producto-${galleta.id}").performClick()
        settle()
        assertEquals(1.0, app.qty("Galletas Club Social"))
        Thread.sleep(200); settle()
        assertEquals(galleta.code, app.product("Galletas Club Social").code, "no se guarda el código")
        assertEquals("", app.product("Galletas Club Social").altCodes)
        // Por eso la próxima vez se pregunta otra vez.
        assertTrue(VenderEscanearTest.wedge(NUEVO))
        settle()
        onNodeWithTag("ventana-codigo-desconocido").assertExists()
        ScanWedge.reset()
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
        val g = sample("codigo-desconocido-shots")
        val leche = g.repo.products.value.first { it.name == "Leche Rica 1 L" }
        for ((suffix, w, h) in listOf(Triple("pc", 1280, 800), Triple("cel", 412, 860))) {
            scene(dir, "elegir-$suffix", w, h) { appWith(g, Roles.ADMIN, { a -> a.clearCart(); a.selectTab(Screen.Pos); a.unknownCode = NUEVO }) }
            scene(dir, "pregunta-$suffix", w, h) {
                appWith(g, Roles.ADMIN, { a -> a.clearCart(); a.selectTab(Screen.Pos) }) { UnknownCodeDialog(NUEVO2, askFirst = leche) }
            }
            scene(dir, "cajera-$suffix", w, h) { appWith(g, Roles.SELLER, { a -> a.clearCart(); a.selectTab(Screen.Pos); a.unknownCode = NUEVO }) }
        }
    }
}
