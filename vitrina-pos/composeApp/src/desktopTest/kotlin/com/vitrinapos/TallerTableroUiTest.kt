package com.vitrinapos

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Roles
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * El taller nuevo: los números de arriba, los filtros por estado, buscar, lista o tablero (se recuerda en el equipo), la
 * foto en grande (‹ ›, ← → y Esc), el diagnóstico del técnico, "¿Le aviso por WhatsApp?" al marcar listo ("Ahora no"
 * cierra) y el abono en el historial. En la computadora y el celular.
 */
@OptIn(ExperimentalTestApi::class)
class TallerTableroUiTest {
    @Test
    fun tableroNumerosFiltrosYBuscar() {
        for (phone in listOf(false, true)) {
            val d = TallerTableroShots.seed("taller-tablero-ui")
            app(d.g, phone, { it.selectTab(Screen.Taller) }) { app ->
                waitFor { has("Sin retirar +7 días") }
                onNodeWithText("Nano Reyes · 9 días").assertExists()
                onNodeWithText("por cobrar RD$4,800").assertExists()
                assertEquals(!phone, has("Cobrado este mes"))
                // "En el taller": los 6 que siguen en el taller.
                waitFor { has("REP-0004") }
                // Listos: solo los listos (el de 9 días, en naranja, primero).
                onNode(hasTestTag("chip-Listos")).tap(); settle()
                waitFor { has("Listo · hace 9 días") }
                assertTrue(!has("REP-0004") && has("REP-0007"))
                // Buscar por el nombre.
                onNode(hasTestTag("chip-En el taller")).tap(); settle()
                onNode(hasSetTextAction() and hasText("Nombre, teléfono, IMEI o REP-…", substring = true)).performTextReplacement("Meris"); settle()
                waitFor { has("REP-0004") && !has("REP-0007") }
                onNode(hasSetTextAction() and hasText("Meris", substring = true)).performTextReplacement(""); settle()
                // Entregados: los de los últimos días.
                onNode(hasTestTag("chip-Entregados")).tap(); settle()
                waitFor { has("Galaxy S21", substring = true) }
                if (!phone) {
                    // Tablero: las cuatro columnas, y se recuerda en este equipo.
                    onNode(hasTestTag("vista-tablero")).tap(); settle()
                    waitFor { has("Entregados hoy", substring = true) }
                    onNode(hasTestTag("columna-Listos")).assertExists()
                    onNode(hasTestTag("tarjeta-REP-0006")).assertExists()
                    waitFor { app.repo.metaGet("taller.vista") == "tablero" }
                    // Arrastrar la tarjeta de Diagnóstico a "En proceso" la pasa a En reparación.
                    onNode(hasTestTag("tarjeta-REP-0003")).performTouchInput { down(center); repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(width * 0.1f, 0f)) }; up() }; settle()
                    waitFor { app.repo.repairs.value.first { it.number == 3L }.status == RepairStatus.REPAIRING }
                    onNode(hasTestTag("vista-lista")).tap(); settle()
                    waitFor { app.repo.metaGet("taller.vista") == "lista" }
                } else assertTrue(!has("☰ Lista"))
            }
            d.g.repo.close()
        }
    }

    @Test
    fun laFotoSeAbreEnGrandeYSePasaDeFoto() {
        for (phone in listOf(false, true)) {
            val d = TallerTableroShots.seed("taller-visor-ui")
            app(d.g, phone, { it.selectTab(Screen.Taller) }) {
                waitFor { has("REP-0006") }
                onNode(hasTestTag("chip-Listos")).tap(); settle()
                waitFor { has("Listo · hace 9 días") }
                onNode(hasTestTag("miniatura-REP-0006")).tap(); settle()
                waitFor { has("Foto · 1 de 3") }
                onNode(hasTestTag("visor-siguiente")).tap(); settle()
                waitFor { has("Foto · 2 de 3") }
                onNode(hasTestTag("visor-fotos")).performKeyInput { pressKey(Key.DirectionRight) }; settle()
                waitFor { has("Foto · 3 de 3") }
                onNode(hasTestTag("visor-anterior")).tap(); settle()
                waitFor { has("Foto · 2 de 3") }
                onNode(hasTestTag("visor-fotos")).performKeyInput { pressKey(Key.Escape) }; settle()
                waitFor { !has("Foto · 2 de 3") }
            }
            // En la orden: la tarjeta de fotos y la foto en grande desde ahí.
            app(d.g, phone, { it.selectTab(Screen.Taller); it.open(Screen.RepairDetail(d.lenovo)) }) {
                waitFor { has("📷 Fotos · 3") }
                onNode(hasTestTag("agregar-foto")).assertExists()
                onNode(hasTestTag("foto-orden-2")).tap(); settle()
                waitFor { has("Foto · 3 de 3") }
                onNode(hasTestTag("visor-cerrar")).tap(); settle()
                waitFor { !has("Foto · 3 de 3") }
                // El abono sale como abono (no como otro "Recibido") y la recepción con sus fotos.
                waitFor { has("💵 Abono RD$2,000.00", substring = true) }
                onNodeWithText("📷 2 fotos", substring = true).assertExists()
                onNodeWithText("PAGADO").assertExists()
                onNode(hasTestTag("presupuesto-aprobado")).assertExists()
            }
            d.g.repo.close()
        }
    }

    @Test
    fun diagnosticoYAvisoAlMarcarListo() {
        val d = TallerTableroShots.seed("taller-listo-ui")
        app(d.g, false, { it.selectTab(Screen.Taller); it.open(Screen.RepairDetail(d.iphone)) }) { app ->
            waitFor { has("+ Agregar diagnóstico (solo el taller)") }
            onNode(hasTestTag("agregar-diagnostico")).tap(); settle()
            onNode(hasSetTextAction() and hasText("Qué tiene el equipo", substring = true)).performTextReplacement("Display roto, táctil bien"); settle()
            onNodeWithText("Guardar").tap(); settle()
            waitFor { app.repo.repairs.value.first { it.id == d.iphone }.diagnosis == "Display roto, táctil bien" }
            waitFor { has("Display roto, táctil bien") }
            // Otro estado → Listo: pregunta si se le avisa por WhatsApp.
            onNodeWithText("Otro estado").tap(); settle()
            onNodeWithText("Listo para entregar").tap(); settle()
            onNodeWithText("Guardar").tap(); settle()
            waitFor { has("¿Le aviso a Meris Serrano por WhatsApp?") }
            onNodeWithText("Saldo pendiente: RD$3,500.00", substring = true).assertExists()
            onNodeWithText("Ahora no").tap(); settle()
            waitFor { !has("¿Le aviso a Meris Serrano por WhatsApp?") }
            assertEquals(RepairStatus.READY, app.repo.repairs.value.first { it.id == d.iphone }.status)
            // No se anotó ningún aviso.
            assertTrue(!has("avisado por WhatsApp", substring = true))
        }
        d.g.repo.close()
    }

    // ---------------- Ayudas ----------------

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)

    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }

    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(100) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 2400 else 1440 to 1400
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    setup(app); state = app
                }
            }
            settle()
            block(state!!)
        }
    }
}
