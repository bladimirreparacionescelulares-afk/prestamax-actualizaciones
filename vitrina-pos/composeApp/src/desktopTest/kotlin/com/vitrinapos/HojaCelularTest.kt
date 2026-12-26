package com.vitrinapos

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.vitrinapos.data.Roles
import com.vitrinapos.ui.ScanWedge
import kotlinx.coroutines.flow.first
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.components.LocalSheetInsets
import com.vitrinapos.ui.components.SheetInsets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * La hoja de abajo en un celular chico (360 × 640) con la barra de estado, la barra de gestos y el teclado simulados:
 * "Agregar" (y los botones de las otras hojas) se ven completos, encima de la barra y del teclado, y lo del medio se
 * desplaza cuando no cabe. Antes, en el teléfono, "Agregar" quedaba a medias debajo de la barra de gestos.
 */
@OptIn(ExperimentalTestApi::class)
class HojaCelularTest {
    private val status = 24f
    private val gestures = 24f
    private var insets by mutableStateOf(SheetInsets(WindowInsets(top = 24.dp), WindowInsets(bottom = 24.dp), WindowInsets(0)))

    private fun keyboard(h: Int) { insets = SheetInsets(WindowInsets(top = 24.dp), WindowInsets(bottom = 24.dp), WindowInsets(bottom = (h + 24).dp)) }

    private fun ComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(250) } }

    private fun ComposeUiTest.start(setup: (AppState) -> Unit): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        val g = VentaRapidaColmadoTest.sample("hoja-celular")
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

    private fun SemanticsNodeInteraction.bounds(): Rect = getUnclippedBoundsInRoot().let { Rect(it.left.value, it.top.value, it.right.value, it.bottom.value) }

    /** Completo, entre la barra de estado y [bottom] (la barra de gestos o el teclado), y dentro de la hoja. */
    private fun ComposeUiTest.assertFullyVisible(tag: String, sheet: String, bottom: Float, height: Float) {
        val b = onNodeWithTag(tag).bounds()
        val s = onNodeWithTag(sheet).bounds()
        assertEquals(height, b.height, 0.5f, "$tag mide lo que debe: $b")
        assertTrue(b.top >= status && b.bottom <= bottom + 0.5f, "$tag se ve completo encima de $bottom: $b")
        assertTrue(b.top >= s.top && b.bottom <= s.bottom, "$tag queda dentro de la hoja $s: $b")
    }

    @Test
    fun agregarSeVeCompletoConLaBarraYConElTeclado() = runDesktopComposeUiTest(width = 360, height = 640) {
        val app = start { it.selectTab(Screen.Pos) }
        val menta = app.repo.products.value.first { it.code == VentaRapidaColmadoTest.MENTA }
        app.packPicker = menta.id
        settle()
        // Con la barra de gestos: la hoja llega hasta abajo (el fondo pasa por debajo) y "Agregar" queda encima de la barra.
        val sheet = onNodeWithTag("ventana-vender-rapido").bounds()
        assertEquals(640f, sheet.bottom, 0.5f)
        assertTrue(sheet.height <= 0.9f * (640 - status) + 0.5f, "como mucho el 90 %: $sheet")
        assertFullyVisible("vender-agregar", "ventana-vender-rapido", 640 - gestures, 52f)
        onNodeWithTag("vender-agregar").assertIsEnabled()

        // Con el teclado abierto (300 de alto): la hoja sube, "Agregar" queda encima del teclado y lo del medio se desplaza.
        keyboard(300)
        settle()
        val kb = 640f - 300 - gestures
        assertFullyVisible("vender-agregar", "ventana-vender-rapido", kb, 52f)
        assertTrue(onNodeWithTag("ventana-vender-rapido").bounds().bottom <= kb + 0.5f, "la hoja entera encima del teclado")
        val body = onNodeWithTag("vender-cuerpo").bounds()
        assertTrue(body.height < 250f, "lo del medio se encogió para que quepa: $body")
        // Se puede bajar hasta la cuenta y tocar un atajo; "Agregar" sigue ahí.
        // (performScrollTo espera a que todo quede quieto y la app tiene relojes que no paran: se desliza con el dedo.)
        onNodeWithTag("vender-cuerpo").performTouchInput { swipeUp() }
        settle()
        val chip = onNodeWithTag("atajo-20").bounds()
        assertTrue(chip.top >= body.top - 0.5f && chip.bottom <= body.bottom + 0.5f, "el atajo quedó a la vista: $chip en $body")
        onNodeWithTag("atajo-20").performClick()
        settle()
        assertFullyVisible("vender-agregar", "ventana-vender-rapido", kb, 52f)
        onNodeWithTag("vender-agregar").performClick()
        settle()
        assertNull(app.packPicker, "se cerró")
        assertEquals(20.0, app.qtyInCart(menta.id))
    }

    @Test
    fun laCuentaExplicaLaOferta() {
        val g = VentaRapidaColmadoTest.sample("hoja-cuenta")
        val menta = kotlinx.coroutines.runBlocking { g.repo.products.first { l -> l.any { it.code == VentaRapidaColmadoTest.MENTA } } }
            .first { it.code == VentaRapidaColmadoTest.MENTA }
        fun cuenta(n: Double) = com.vitrinapos.ui.screens.summary(menta, null, n,
            com.vitrinapos.data.Packs.bestPrice(n, menta.price, com.vitrinapos.data.Packs.deals(menta)), "RD$").text
        assertEquals("21 con la oferta 2 por RD$5 (20) + 1 suelta = RD$53.00", cuenta(21.0))
        assertEquals("20 con la oferta 2 por RD$5 = RD$50.00", cuenta(20.0))
        assertEquals("1 unidad × RD$3.00 = RD$3.00", cuenta(1.0))
    }

    @Test
    fun pantallaBajitaConTecladoSigueSirviendo() = runDesktopComposeUiTest(width = 360, height = 560) {
        val app = start { it.selectTab(Screen.Pos) }
        val menta = app.repo.products.value.first { it.code == VentaRapidaColmadoTest.MENTA }
        keyboard(280)
        app.packPicker = menta.id
        settle()
        assertFullyVisible("vender-agregar", "ventana-vender-rapido", 560f - 280 - gestures, 52f)
    }

    @Test
    fun codigoDesconocidoConElTeclado() = runDesktopComposeUiTest(width = 360, height = 640) {
        val app = start { it.selectTab(Screen.Pos) }
        keyboard(300)
        app.unknownCode = "9999999999999"
        settle()
        val kb = 640f - 300 - gestures
        val b = onNodeWithTag("codigo-buscar").bounds()
        assertTrue(b.bottom <= kb + 0.5f, "el buscador encima del teclado: $b")
        assertTrue(onNodeWithTag("ventana-codigo-desconocido").bounds().bottom <= kb + 0.5f, "la hoja encima del teclado")
        // Sin teclado, la lista y "Cancelar" quedan encima de la barra de gestos.
        insets = SheetInsets(WindowInsets(top = 24.dp), WindowInsets(bottom = 24.dp), WindowInsets(0))
        settle()
        val sheet = onNodeWithTag("ventana-codigo-desconocido").bounds()
        assertEquals(640f, sheet.bottom, 0.5f)
        val list = onNodeWithTag("codigo-lista").bounds()
        assertTrue(list.bottom <= 640 - gestures, "la lista encima de la barra: $list")
    }
}
