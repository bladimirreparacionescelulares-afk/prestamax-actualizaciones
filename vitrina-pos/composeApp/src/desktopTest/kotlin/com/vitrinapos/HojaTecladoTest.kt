package com.vitrinapos

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.Roles
import com.vitrinapos.ui.screens.ProductSheetPreview
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * La hoja con el teclado y la app de verdad: F2, escribir, Enter, Ctrl+Z, salir con cambios (pregunta), "Cambiar varios"
 * y guardar (una sola operación; la existencia queda como ajuste con su motivo).
 */
@OptIn(ExperimentalTestApi::class)
class HojaTecladoTest {
    /** La app tiene relojes que no paran (versión, báscula…): el tiempo de la prueba se avanza a mano. */
    private fun androidx.compose.ui.test.ComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(250) } }

    private fun androidx.compose.ui.test.ComposeUiTest.settleUntil(cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        settle()
        while (!cond() && System.currentTimeMillis() < end) { Thread.sleep(50); settle() }
    }

    @Test
    fun tecladoDeshacerSalirYGuardar() = runDesktopComposeUiTest(width = 1440, height = 900) {
        val s = HojaShots.sample("hoja-teclado")
        val r = s.g.repo
        val arroz = s.ids.getValue("Arroz La Garza 5 lb")
        val cafe = s.ids.getValue("Café Santo Domingo 1 lb")
        ProductSheetPreview.reset()
        var app: AppState? = null
        mainClock.autoAdvance = false
        setContent {
            App(s.g) { a ->
                a.repo.currentUser.value = a.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                HojaShots.open(a); app = a
            }
        }
        settle()
        onNodeWithText("Sin cambios todavía").assertExists()

        // El precio del arroz: F2 edita, Enter guarda en la hoja (amarillo) y baja.
        onNodeWithText("195.00").performClick()
        settle()
        onRoot().performKeyInput { pressKey(Key.F2) }
        settle()
        onNode(hasSetTextAction() and hasText("195")).performTextReplacement("RD$ 205")
        onNode(hasSetTextAction() and hasText("RD$ 205")).performKeyInput { pressKey(Key.Enter) }
        settle()
        onNodeWithText("1 cambio sin guardar").assertExists()
        onNodeWithText("205.00").assertExists()
        // Nada se guardó todavía.
        assertEquals(19_500, r.db.productQueries.selectById(arroz).executeAsOne().price)

        // Ctrl+Z lo deshace.
        onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
        settle()
        onNodeWithText("Sin cambios todavía").assertExists()

        // Otra vez, y la existencia del café (15 → 20).
        onNodeWithText("195.00").performClick()
        settle()
        onRoot().performKeyInput { pressKey(Key.F2) }
        settle()
        onNode(hasSetTextAction() and hasText("195")).performTextReplacement("205")
        onNode(hasSetTextAction() and hasText("205")).performKeyInput { pressKey(Key.Enter) }
        settle()
        // Desde el precio del café, dos a la derecha (Ganancia, Existencia).
        onNodeWithText("395.00").performClick()
        settle()
        onRoot().performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.DirectionRight); pressKey(Key.F2) }
        settle()
        onNode(hasSetTextAction() and hasText("15")).performTextReplacement("20")
        onNode(hasSetTextAction() and hasText("20")).performKeyInput { pressKey(Key.Tab) }
        settle()
        onNodeWithText("2 cambios sin guardar").assertExists()

        // Salir con cambios pregunta (atrás y desde el menú); "Cancelar" deja todo como estaba.
        runOnUiThread { app!!.back() }
        settle()
        onNodeWithText("Tienes cambios sin guardar en esta pantalla. Si sales, se pierden.").assertExists()
        onNodeWithText("Cancelar").performClick()
        settle()
        runOnUiThread { app!!.selectTab(Screen.Home) }
        settle()
        onNodeWithText("Tienes cambios sin guardar en esta pantalla. Si sales, se pierden.").assertExists()
        onNodeWithText("Cancelar").performClick()
        settle()
        onNodeWithText("2 cambios sin guardar").assertExists()
        assertEquals(Screen.ProductSheet, app!!.current)

        // Guardar: el resumen, el motivo y una sola operación.
        onNodeWithText("Guardar 2 cambios").performClick()
        settle()
        onNodeWithText("¿Guardar 2 cambios?").assertExists()
        onNodeWithText("Corrección").performClick()
        onAllNodesWithText("Guardar 2 cambios").onLast().performClick()
        settleUntil { r.db.productQueries.selectById(arroz).executeAsOne().price == 20_500L }
        assertEquals(20_500, r.db.productQueries.selectById(arroz).executeAsOne().price)
        assertEquals(20.0, r.db.productQueries.selectById(cafe).executeAsOne().stock)
        val move = runBlocking { r.kardex(cafe, 0, Long.MAX_VALUE) }.second.last()
        assertEquals(MoveType.ADJUST, move.type)
        assertEquals("Corrección (hoja)", move.note)
        settle()
        onNodeWithText("Sin cambios todavía").assertExists()
        r.close()
    }
}
