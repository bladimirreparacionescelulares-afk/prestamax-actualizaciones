package com.vitrinapos

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.vitrinapos.data.Roles
import com.vitrinapos.ui.screens.addScanned
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import com.vitrinapos.ui.components.ToastKind
import com.vitrinapos.ui.components.Toasts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Los avisos: en Vender agregar no avisa (lo dicen el número del producto y la barra del carrito); los problemas sí, arriba
 * y en rojo; en las demás pantallas el aviso es una pastilla arriba que no tapa ni bloquea la barra de abajo.
 */
@OptIn(ExperimentalTestApi::class)
class AvisosTest {
    private fun ComposeUiTest.settle() { repeat(4) { mainClock.advanceTimeBy(200) } }

    private fun ComposeUiTest.start(setup: (AppState) -> Unit): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        val g = VentaRapidaColmadoTest.sample("avisos")
        var app: AppState? = null
        mainClock.autoAdvance = false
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
    fun laClaseSeReconocePorLoQueDice() {
        assertEquals(ToastKind.ERROR, Toasts.kindOf("No se pudo guardar: sin conexión"))
        assertEquals(ToastKind.ERROR, Toasts.kindOf("Arroz: no hay existencias. Pide el permiso"))
        assertEquals(ToastKind.ERROR, Toasts.kindOf("Falta el nombre"))
        assertEquals(ToastKind.SUCCESS, Toasts.kindOf("Producto guardado"))
        assertEquals(ToastKind.SUCCESS, Toasts.kindOf("Nota de crédito creada"))
    }

    @Test
    fun enVenderAgregarNoAvisaYElProblemaSaleArriba() = runDesktopComposeUiTest(width = 360, height = 640) {
        val app = start { it.selectTab(Screen.Pos) }
        val arroz = app.repo.products.value.first { it.code == VentaRapidaColmadoTest.ARROZ }
        // Tocar, escanear y "20*": entra sin aviso.
        val before = app.lastToast
        app.tapProduct(arroz)
        settle()
        app.addScanned(arroz)
        settle()
        app.addTimes(arroz, 20)
        settle()
        assertEquals(22.0, app.qtyInCart(arroz.id))
        assertEquals(before, app.lastToast, "no salió ningún aviso")
        onNodeWithTag("aviso").assertDoesNotExist()
        onNodeWithTag("barra-carrito").assertExists()
        // Más de lo que hay (50): el problema sí sale, en rojo y arriba (no encima de la barra del carrito).
        app.addTimes(arroz, 40)
        settle()
        onNodeWithTag("aviso-error").assertTextContains("solo hay 50", substring = true)
        val pill = onNodeWithTag("aviso-error").getUnclippedBoundsInRoot()
        val bar = onNodeWithTag("barra-carrito").getUnclippedBoundsInRoot()
        assertTrue(pill.bottom < bar.top, "el aviso no tapa la barra del carrito: $pill / $bar")
        assertTrue(pill.top.value < 160f, "arriba: $pill")
    }

    @Test
    fun fueraDeVenderLaPastillaVaArribaYNoBloquea() = runDesktopComposeUiTest(width = 360, height = 640) {
        val app = start { it.selectTab(Screen.Catalog) }
        app.toast("Producto guardado")
        settle()
        val pill = onNodeWithTag("aviso").assertTextContains("Producto guardado", substring = true).getUnclippedBoundsInRoot()
        assertTrue(pill.top.value < 160f, "arriba: $pill")
        assertTrue((pill.right - pill.left).value < 340f, "pequeña, no de lado a lado: $pill")
        // La barra de abajo se sigue tocando con el aviso a la vista.
        onNodeWithText("Vender").performClick()
        settle()
        assertEquals(Screen.Pos, app.current)
        // Desde otra pantalla, agregar sí avisa.
        app.selectTab(Screen.Catalog)
        settle()
        val arroz = app.repo.products.value.first { it.code == VentaRapidaColmadoTest.ARROZ }
        app.addTimes(arroz, 2)
        settle()
        onNodeWithTag("aviso").assertTextContains("Agregado: 2 × Arroz Selecto 5 lb", substring = true)
    }

    @Test
    fun conDeshacerSigueArriba() = runDesktopComposeUiTest(width = 360, height = 640) {
        val app = start { it.selectTab(Screen.Catalog) }
        var undone = false
        app.toastAction("Se quitó Arroz", "Deshacer") { undone = true }
        settle()
        val pill = onNodeWithTag("aviso-accion").getUnclippedBoundsInRoot()
        assertTrue(pill.top.value < 160f, "arriba: $pill")
        onNodeWithText("Deshacer").performClick()
        settle()
        assertTrue(undone, "Deshacer corrió")
    }
}
