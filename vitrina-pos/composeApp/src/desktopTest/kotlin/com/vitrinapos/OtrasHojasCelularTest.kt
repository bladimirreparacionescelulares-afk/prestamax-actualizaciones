package com.vitrinapos

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.vitrinapos.data.Roles
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.components.LocalSheetInsets
import com.vitrinapos.ui.components.SheetInsets
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Las otras hojas de abajo (pesar, venta con seguro, depositar en el banco) en un celular chico (360 × 640) con la barra
 * de estado, la barra de gestos y el teclado simulados: el botón principal queda fijo abajo y se ve completo, encima de
 * la barra y del teclado; lo de arriba se desliza. Antes, en el teléfono, quedaban cortadas debajo de la barra de gestos.
 */
@OptIn(ExperimentalTestApi::class)
class OtrasHojasCelularTest {
    private val status = 24f
    private val gestures = 24f
    private var insets by mutableStateOf(bars())

    private fun bars() = SheetInsets(WindowInsets(top = 24.dp), WindowInsets(bottom = 24.dp), WindowInsets(0))
    private fun keyboard(h: Int) { insets = SheetInsets(WindowInsets(top = 24.dp), WindowInsets(bottom = 24.dp), WindowInsets(bottom = (h + 24).dp)) }

    private fun ComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(250) } }

    private fun SemanticsNodeInteraction.bounds(): Rect = getUnclippedBoundsInRoot().let { Rect(it.left.value, it.top.value, it.right.value, it.bottom.value) }

    /** La app entera, con las barras simuladas. */
    private fun ComposeUiTest.startApp(setup: (AppState) -> Unit): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        val g = VentaRapidaColmadoTest.sample("otras-hojas")
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalSheetInsets provides insets) {
                App(g) { a ->
                    a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    app = a; setup(a)
                }
            }
        }
        settle()
        return app!!
    }

    /** Solo la hoja (como en las capturas), con las barras simuladas. */
    private fun ComposeUiTest.startSheet(tag: String, prepare: suspend (com.vitrinapos.data.AppGraph) -> Unit = {}, sheet: @Composable () -> Unit) {
        ScanWedge.reset(); TypingFocus.reset()
        val g = VentaRapidaColmadoTest.sample(tag)
        runBlocking { prepare(g) }
        val st = AppState(g, kotlinx.coroutines.MainScope())
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalAppState provides st, LocalSheetInsets provides insets) {
                com.vitrinapos.ui.theme.VitrinaTheme(dark = false) {
                    androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize()) { sheet() }
                    }
                }
            }
        }
        settle()
    }

    /**
     * La hoja llega hasta abajo (el fondo pasa por debajo de la barra de gestos), mide como mucho el 90 %, y su pie (el
     * botón principal) se ve completo encima de [bottom] y dentro de la hoja.
     */
    private fun ComposeUiTest.assertFooterVisible(sheet: String, bottom: Float, available: Float) {
        val s = onNodeWithTag(sheet).bounds()
        val pie = onNodeWithTag("$sheet-pie").bounds()
        assertTrue(s.height <= 0.9f * available + 0.5f, "$sheet como mucho el 90 % de $available: $s")
        assertTrue(pie.top >= s.top && pie.bottom <= s.bottom + 0.5f, "el pie queda dentro de la hoja $s: $pie")
        assertTrue(pie.top >= status && pie.bottom <= bottom + 0.5f, "el pie se ve completo encima de $bottom: $pie")
        assertTrue(pie.height >= 48f, "el botón entra entero: $pie")
    }

    @Test
    fun pesarConLaBarraYConElTeclado() = runDesktopComposeUiTest(width = 360, height = 640) {
        val app = startApp { it.selectTab(Screen.Pos) }
        val jamon = app.repo.products.value.first { it.code == "JAM-1" }
        app.weighing = jamon.id
        settle()
        val sheet = onNodeWithTag("ventana-pesar").bounds()
        assertEquals(640f, sheet.bottom, 0.5f, "llega hasta abajo, por debajo de la barra")
        assertFooterVisible("ventana-pesar", 640 - gestures, 640 - status)
        // Escribir el peso a mano abre el teclado: la hoja entera sube y "Agregar" sigue a la vista encima de él.
        onNodeWithText("Escribir peso").performClick()
        keyboard(300)
        settle()
        val kb = 640f - 300 - gestures
        assertFooterVisible("ventana-pesar", kb, kb - status)
        assertTrue(onNodeWithTag("ventana-pesar").bounds().bottom <= kb + 0.5f, "la hoja entera encima del teclado")
        val add = onNodeWithTag("pesar-agregar").bounds()
        assertTrue(add.bottom <= kb && add.height >= 47.5f, "Agregar completo encima del teclado: $add")
    }

    @Test
    fun ventaConSeguroLargaSeDesplazaYElBotonQuedaFijo() = runDesktopComposeUiTest(width = 360, height = 640) {
        startSheet("hoja-seguro-cel", prepare = { g ->
            g.repo.saveInsurer(null, "ARS Humano", "101-00000-0", 70, 45, "FAR-1", "https://portal.ejemplo.com", true, true)
            g.repo.saveInsurer(null, "SENASA", "", 80, 60, "", "", false, true)
        }) { com.vitrinapos.ui.screens.InsuranceSheet(120_000) {} }
        // El formulario es más alto que la pantalla: el cuerpo se desliza y "Listo" queda fijo encima de la barra.
        assertEquals(640f, onNodeWithTag("hoja-seguro").bounds().bottom, 0.5f)
        assertFooterVisible("hoja-seguro", 640 - gestures, 640 - status)
        assertTrue(onNodeWithTag("hoja-seguro-cuerpo").bounds().bottom <= onNodeWithTag("hoja-seguro-pie").bounds().top + 0.5f, "el cuerpo termina donde empieza el pie")
        keyboard(300)
        settle()
        assertFooterVisible("hoja-seguro", 640f - 300 - gestures, 640f - 300 - gestures - status)
    }

    @Test
    fun depositarEnElBancoConElTeclado() = runDesktopComposeUiTest(width = 360, height = 640) {
        startSheet("hoja-banco-cel", prepare = { g ->
            g.repo.saveBankAccount(null, com.vitrinapos.data.Banks.BANK, "Banco Popular", com.vitrinapos.data.Banks.CHECKING, "4521", 0, true, true)
            g.repo.openCashSession(500_000)
        }) { com.vitrinapos.ui.screens.DepositCashDialog(onDismiss = {}, onDone = {}) }
        assertEquals(640f, onNodeWithTag("hoja-banco").bounds().bottom, 0.5f)
        assertFooterVisible("hoja-banco", 640 - gestures, 640 - status)
        keyboard(300)
        settle()
        val kb = 640f - 300 - gestures
        assertFooterVisible("hoja-banco", kb, kb - status)
        onNodeWithText("Ahora no").assertExistsOnScreenAbove(kb)
    }

    private fun SemanticsNodeInteraction.assertExistsOnScreenAbove(y: Float) {
        val b = bounds()
        assertTrue(b.bottom <= y + 0.5f, "se ve encima de $y: $b")
    }
}
