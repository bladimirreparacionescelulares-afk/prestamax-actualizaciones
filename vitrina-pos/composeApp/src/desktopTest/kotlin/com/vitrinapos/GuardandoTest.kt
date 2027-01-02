package com.vitrinapos

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import com.vitrinapos.data.Roles
import com.vitrinapos.ui.ScanWedge
import com.vitrinapos.ui.TypingFocus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * "Guardando…" (cuando guardar en la nube tarda): una pastilla chiquita arriba al centro, debajo del aviso que haya. Lo
 * rápido no la hace parpadear, no tapa la barra del carrito ni "Cobrar" y no se queda con los toques.
 */
@OptIn(ExperimentalTestApi::class)
class GuardandoTest {
    private fun ComposeUiTest.wait(ms: Long) { var t = 0L; while (t < ms) { mainClock.advanceTimeBy(50); t += 50 } }

    private fun ComposeUiTest.start(setup: (AppState) -> Unit): AppState {
        ScanWedge.reset(); TypingFocus.reset()
        val g = VentaRapidaColmadoTest.sample("guardando")
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                app = a; setup(a)
            }
        }
        wait(800)
        return app!!
    }

    @Test
    fun loRapidoNoParpadeaYLoLentoSaleArriba() = runDesktopComposeUiTest(width = 360, height = 640) {
        val app = start { it.selectTab(Screen.Pos) }
        val arroz = app.repo.products.value.first { it.code == VentaRapidaColmadoTest.ARROZ }
        app.addTimes(arroz, 2)
        wait(400)
        // Un guardado rápido (menos de 0.6 s): no sale nada.
        app.repo.working.value = 1
        wait(400)
        app.repo.working.value = 0
        wait(800)
        onNodeWithTag("guardando").assertDoesNotExist()
        // Uno que tarda: sale arriba al centro, chiquito, y lejos de la barra del carrito.
        app.repo.working.value = 1
        wait(800)
        val pill = onNodeWithTag("guardando").assertExists().getUnclippedBoundsInRoot()
        val bar = onNodeWithTag("barra-carrito").getUnclippedBoundsInRoot()
        assertTrue(pill.top < 160.dp, "arriba: $pill")
        assertTrue(pill.bottom < bar.top, "no tapa la barra del carrito: $pill / $bar")
        assertTrue(pill.right - pill.left < 200.dp, "chiquita: $pill")
        val mid = (pill.left + pill.right).value / 2
        assertEquals(180f, mid, 2f, "al centro: $pill")
        // Mientras se ve, la barra del carrito se toca (abre el cobro). Se toca donde dice el total: al centro, en un
        // celular angosto, ahora está el botón de "En espera".
        onNodeWithTag("barra-carrito").performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.3f, centerY)) }
        wait(400)
        assertEquals(Screen.Checkout, app.current)
        // Termina: se va sola.
        app.repo.working.value = 0
        wait(1000)
        onNodeWithTag("guardando").assertDoesNotExist()
    }

    @Test
    fun vaDebajoDelAvisoYNoSeQuedaConLosToques() = runDesktopComposeUiTest(width = 360, height = 640) {
        val app = start { it.selectTab(Screen.Catalog) }
        app.toast("Producto guardado")
        app.repo.working.value = 1
        wait(800)
        val toast = onNodeWithTag("aviso").getUnclippedBoundsInRoot()
        val pill = onNodeWithTag("guardando").getUnclippedBoundsInRoot()
        assertTrue(pill.top >= toast.bottom, "debajo del aviso, sin taparlo: $toast / $pill")
        // La barra de abajo sigue respondiendo con la pastilla a la vista.
        onNodeWithText("Vender").performClick()
        wait(400)
        assertEquals(Screen.Pos, app.current)
        app.repo.working.value = 0
    }

    @Test
    fun unToqueEncimaLlegaALoDeAbajo() = runDesktopComposeUiTest(width = 360, height = 640) {
        val working = kotlinx.coroutines.flow.MutableStateFlow(1)
        var clicks = 0
        mainClock.autoAdvance = false
        setContent {
            com.vitrinapos.ui.theme.VitrinaTheme(dark = false) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().clickable { clicks++ })
                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.TopCenter)) {
                        com.vitrinapos.ui.components.SavingPill(working)
                    }
                }
            }
        }
        wait(800)
        // Se toca justo en el centro de la pastilla: el toque lo recibe lo que está debajo.
        onNodeWithTag("guardando").assertExists().performTouchInput { click(center) }
        wait(200)
        assertEquals(1, clicks, "el toque pasó a lo de abajo")
    }
}
