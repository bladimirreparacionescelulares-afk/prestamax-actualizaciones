package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Roles
import com.vitrinapos.ui.screens.CashCountPreview
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * La caja al contar: el resultado al momento (Faltan, ✓ Cuadra, Sobran), "Volver a contar" deja todo en 0 y "Deshacer" lo
 * devuelve, y "Anotar conteo (sin cerrar)" lo guarda en los movimientos sin cerrar la caja. Caja y bancos avisa de las cajas
 * que siguen abiertas de otros días. En la computadora y el celular.
 */
@OptIn(ExperimentalTestApi::class)
class CajaContarTest {
    @Test
    fun contarVolverAContarYAnotarConteo() {
        val g = CajaContarShots.sample("caja-contar", others = false)
        for (phone in listOf(false, true)) app(g, phone, { a -> if (phone) { a.selectTab(Screen.More); a.open(Screen.Banks) } else a.selectTab(Screen.Banks); a.open(Screen.Cash) }) {
            waitFor { has("Contar el dinero") }
            onNodeWithTag("debe-haber").assertExists()
            assertTrue(has("Cuenta los billetes\ny monedas"))
            // 1,000 + 500 + 4 × 100 + 25 + 2 × 10 = RD$1,945 de RD$1,995.
            plus(100_000); plus(50_000); repeat(4) { plus(10_000) }; plus(2_500); repeat(2) { plus(1_000) }
            waitFor { has("Faltan RD$50.00") }
            assertTrue(has("Contado RD$1,945.00 de RD$1,995.00"))
            assertTrue(has("= 400"))
            plus(5_000)
            waitFor { has("✓ Cuadra") }
            plus(5_000)
            waitFor { has("Sobran RD$50.00") }
            // Volver a contar: todo en 0, y Deshacer lo devuelve.
            onNodeWithTag("volver-a-contar").tap(); settle()
            waitFor { has("Todo quedó en 0 para volver a contar") }
            assertTrue(has("Cuenta los billetes\ny monedas"))
            assertTrue(!has("= 400"))
            onNode(hasText("Deshacer") and hasClickAction()).tap(); settle()
            waitFor { has("Sobran RD$50.00") }
            assertTrue(has("= 400"))
        }
        // Anotar conteo: queda en los movimientos y la caja sigue abierta.
        CashCountPreview.bills = mapOf(100_000L to 1, 50_000L to 1, 10_000L to 4, 2_500L to 1, 1_000L to 2)
        try {
            app(g, false, { a -> a.selectTab(Screen.Banks); a.open(Screen.Cash) }) {
                waitFor { has("Faltan RD$50.00") }
                val before = g.repo.db.cashSessionQueries.countsBySession(session(g).id).executeAsList().size
                onNodeWithTag("anotar-conteo").tap()
                waitFor { g.repo.db.cashSessionQueries.countsBySession(session(g).id).executeAsList().size == before + 1 }
                val c = g.repo.db.cashSessionQueries.countsBySession(session(g).id).executeAsList().last()
                assertEquals(194_500, c.counted); assertEquals(199_500, c.expected)
                waitFor { has("Faltaban RD$50.00") }
                assertTrue(has("contó RD$1,945.00 · faltaban RD$50.00", substring = true))
                assertNull(session(g).closedAt)
                assertEquals(199_500, g.repo.db.cashSessionQueries.selectOpen(g.repo.deviceId).executeAsOne().let { kotlinx.coroutines.runBlocking { g.repo.expectedCash(it) } })
            }
        } finally { CashCountPreview.bills = emptyMap() }
        g.repo.close()
    }

    @Test
    fun cajaYBancosAvisaLasCajasDeOtrosDias() {
        val g = CajaContarShots.sample("caja-bancos-abiertas")
        for (phone in listOf(false, true)) app(g, phone, { a -> if (phone) { a.selectTab(Screen.More); a.open(Screen.Banks) } else a.selectTab(Screen.Banks) }) {
            waitFor { has("Cajas · 5 turnos abiertos") }
            onNodeWithTag("cajas-de-otros-dias").assertExists()
            assertTrue(has("4 cajas siguen abiertas de otros días.", substring = true))
            assertTrue(has("imac-de-bladi")); assertTrue(has("Laptop")); assertTrue(has("Abierta ayer", substring = true))
            assertEquals(4, onAllNodesWithText("⚠ ¿Se quedó abierta?").fetchSemanticsNodes().size)
            assertTrue(has("Dinero del negocio hoy"))
        }
        g.repo.close()
    }

    // ---------------- Ayudas ----------------

    private fun session(g: AppGraph) = g.repo.db.cashSessionQueries.selectOpen(g.repo.deviceId).executeAsOne()
    private fun SkikoComposeUiTest.plus(v: Long) {
        onNode(hasClickAction() and hasContentDescription("Más") and hasAnyAncestor(hasTestTag("billete-$v"))).tap(); mainClock.advanceTimeBy(100)
    }
    private fun SkikoComposeUiTest.onNodeWithTag(t: String) = onNode(hasTestTag(t))
    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }
    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(200) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    /** La app completa en celular (412 × 2600) o computadora (1440 × 1200): ventanas altas para no tener que desplazar. */
    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 2600 else 1440 to 1200
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }; setup(app); state = app }
            }
            settle()
            block(state!!)
        }
    }
}
