package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.data.code
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Cobrar juntos varios equipos del mismo cliente (85), en la app: el aviso azul en la lista, la pregunta solo cuando el
 * cliente tiene otros equipos en el taller (en el celular, desde la orden), "Entregar solo el …" y la entrega junta que
 * cobra una sola venta.
 */
@OptIn(ExperimentalTestApi::class)
class TallerJuntosUiTest {
    @Test
    fun avisoPreguntaYEntregaJunta() {
        val d = juntosSetup("taller-juntos-ui")
        val g = d.g
        val r = g.repo
        val (iphone, oukitel, lenovo, samsung) = runBlocking { listOf(d.iphone, d.oukitel, d.lenovo, d.samsung).map { r.repairById(it)!! } }
        // La lista (computadora): el aviso en las 3 de Milicen, no en las otras.
        app(g, false, { it.selectTab(Screen.Taller) }) {
            waitFor { has("👥 Milicen tiene 3 equipos") }
            assertEquals(3, onAllNodesWithText("👥 Milicen tiene 3 equipos").fetchSemanticsNodes().size)
            for (o in listOf(oukitel, lenovo, samsung)) onNode(hasTestTag("juntos-${o.code}"), useUnmergedTree = true).assertExists()
            assertTrue(onAllNodes(hasTestTag("juntos-${iphone.code}"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
            // Andrés no tiene otros equipos: "Entregar" va directo a la entrega de siempre.
            runBlocking { r.setRepairStatus(iphone.id, RepairStatus.READY) }
            waitFor { onAllNodes(hasTestTag("entregar-${iphone.code}")).fetchSemanticsNodes().isNotEmpty() }
            onNode(hasTestTag("entregar-${iphone.code}")).tap(); settle()
            waitFor { has("Entregar ${iphone.code}") }
            assertTrue(onAllNodes(hasTestTag("juntos-pregunta")).fetchSemanticsNodes().isEmpty())
        }
        app(g, false, { it.selectTab(Screen.Taller) }) {
            // Milicen sí: la pregunta, con los listos marcados y el Samsung sin marcar ("todavía no está listo").
            waitFor { onAllNodes(hasTestTag("entregar-${oukitel.code}")).fetchSemanticsNodes().isNotEmpty() }
            onNode(hasTestTag("entregar-${oukitel.code}")).tap(); settle()
            waitFor { has("Milicen Ramos tiene 3 equipos en el taller") }
            onNodeWithTextExists("Puedes cobrarlos juntos: un solo cobro, un solo ticket y una sola factura.")
            assertTrue(has("(todavía no está listo)", substring = true))
            assertTrue(has("Cobrar los 2 juntos"))
            assertTrue(has("Entregar solo el OUKITEL"))
            // Marcar el Samsung lo suma; desmarcarlo lo quita.
            onNode(hasTestTag("juntos-marcar-${samsung.code}")).tap(); settle()
            assertTrue(has("Cobrar los 3 juntos"))
            onNode(hasTestTag("juntos-marcar-${samsung.code}")).tap(); settle()
            onNode(hasTestTag("juntos-cobrar")).tap(); settle()
            // La entrega de los 2: la tarjeta de cada uno y el cobro de todos.
            waitFor { has("Entregar 2 equipos") }
            onNode(hasTestTag("juntos-orden-${oukitel.code}")).assertExists()
            onNode(hasTestTag("juntos-orden-${lenovo.code}")).assertExists()
            onNode(hasTestTag("juntos-agregar-${samsung.code}")).assertExists()
            assertTrue(has("Abonos recibidos"))
            // 1,300 + 2,300 − 500 de abono = 3,100.
            assertTrue(has("RD$3,100.00"))
            assertTrue(has("Cobrar RD$3,100 y entregar 2 equipos"))
            onNode(hasTestTag("juntos-entregar")).tap(); settle()
            waitFor { runBlocking { r.repairById(oukitel.id)!!.status } == RepairStatus.DELIVERED }
        }
        runBlocking {
            val a = r.repairById(oukitel.id)!!; val b = r.repairById(lenovo.id)!!
            assertEquals(RepairStatus.DELIVERED, b.status)
            assertEquals(a.saleId, b.saleId)
            val sale = r.saleById(a.saleId!!)!!
            assertEquals(310_000, sale.total)
            assertFalse(RepairStatus.isClosed(r.repairById(samsung.id)!!.status))
        }
        g.repo.close()
    }

    @Test
    fun enElCelularDesdeLaOrdenYEntregarSoloUno() {
        val d = juntosSetup("taller-juntos-ui-cel")
        val g = d.g
        val r = g.repo
        val oukitel = runBlocking { r.repairById(d.oukitel)!! }
        app(g, true, { it.selectTab(Screen.Taller); it.open(Screen.RepairDetail(oukitel.id)) }) {
            waitFor { has("Entregar y cobrar") }
            onAllNodesWithText("Entregar y cobrar").onFirst().tap(); settle()
            waitFor { has("Milicen Ramos tiene 3 equipos en el taller") }
            onNode(hasTestTag("juntos-solo")).tap(); settle()
            // La entrega de siempre, solo del OUKITEL.
            waitFor { has("Entregar ${oukitel.code}") }
            assertFalse(has("Entregar 2 equipos"))
        }
        g.repo.close()
    }

    // ---------------- Ayudas ----------------

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)

    private fun androidx.compose.ui.test.SemanticsNodeInteractionCollection.onFirst() = this[0]

    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun SkikoComposeUiTest.onNodeWithTextExists(text: String) = assertTrue(has(text), "no se ve: $text")

    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }

    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(100) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    /** La app completa con [setup] y luego [block], en celular (412 x 1100) o computadora (1280 x 860). */
    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 1100 else 1280 to 860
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
