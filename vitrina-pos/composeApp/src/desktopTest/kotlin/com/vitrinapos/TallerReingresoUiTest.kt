package com.vitrinapos

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairReturns
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.data.code
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Reingresar un equipo: en la orden entregada "↻ Reingresar este equipo" → "¿Por qué vuelve?" → la recepción con los datos
 * puestos → la orden nueva con el historial del equipo (y la de antes también). La garantía vencida no se puede elegir.
 * El aviso por WhatsApp sale como aviso en el historial, no como otro "Entregado". En la computadora y el celular.
 */
@OptIn(ExperimentalTestApi::class)
class TallerReingresoUiTest {
    private val imei = "350777735227521"

    private fun graph(): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("taller-reingreso").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                requireCash = false, taxRate = 0.0, themeMode = "LIGHT"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
        }
        return g
    }

    private fun AppGraph.delivered(problem: String = "Tapa trasera y batería"): Long = runBlocking {
        val id = repo.saveRepair(RepairDraft(clientName = "Nano Reyes", clientPhone = "8494573843", brand = "", model = "iPhone 12 Pro Max", serial = imei, color = "Azul",
            problem = problem, conditionText = "Tapa trasera=mal", estimate = 30_000, technician = "Bladimir"))
        repo.setRepairStatus(id, RepairStatus.READY)
        repo.deliverRepair(id, listOf(CartLine(null, "Mano de obra", "", 1.0, 30_000, 0, false, null, false, service = true)), true, PaymentMethods.CASH, 30_000)
        id
    }

    @Test
    fun reingresarParaOtroArreglo() {
        for (phone in listOf(false, true)) {
            val g = graph()
            val old = g.delivered()
            runBlocking { g.repo.setRepairStatus(old, RepairStatus.DELIVERED, RepairReturns.whatsAppNote("Gracias")) }
            app(g, phone, { it.selectTab(Screen.Taller); it.open(Screen.RepairDetail(old)) }) { app ->
                waitFor { has("↻ Reingresar este equipo") }
                onNodeWithText("Por garantía o para otro arreglo: sus datos ya quedan puestos").assertExists()
                onNodeWithText("Ver la venta").assertExists()
                // Solo una vez en el taller: sin historial del equipo.
                assertTrue(!has("Historial del equipo", substring = true))
                // El aviso por WhatsApp no es otro "Entregado".
                onNodeWithText(RepairReturns.whatsAppLine("Gracias")).assertExists()
                onNode(hasTestTag("reingresar")).tap(); settle()
                onNodeWithText("Reingresar el iPhone 12 Pro Max").assertExists()
                onNodeWithText("vigente hasta", substring = true).assertExists()
                onNode(hasTestTag("motivo-garantia")).assertIsEnabled()
                onNode(hasTestTag("motivo-nuevo")).tap(); settle()
                onNode(hasTestTag("reingresar-seguir")).tap(); settle()
                // La recepción del reingreso: el aviso y los datos ya puestos.
                waitFor { has("Reingresar equipo") }
                onNode(hasTestTag("aviso-reingreso")).assertExists()
                onNodeWithText("Reingreso de ${runBlocking { g.repo.repairById(old) }!!.code} · otro arreglo · 2.ª vez en el taller").assertExists()
                onNodeWithText("ya puesto ✓").assertExists()
                onNodeWithText("Nano Reyes", substring = true).assertExists()
                onNodeWithText("IMEI $imei").assertExists()
                onNodeWithText("La vez pasada: llega con daño: Tapa trasera.").assertExists()
                onNodeWithText("Recibir equipo · REP-0002").assertExists()
                // Ver historial: la orden de antes.
                onNode(hasTestTag("ver-historial")).tap(); settle()
                onNodeWithText("Historial del equipo · 1 arreglo").assertExists()
                onNode(hasText("Cerrar") and hasClickAction()).tap(); settle()
                // "Cambiar" abre los campos del equipo.
                onNode(hasTestTag("cambiar-equipo")).tap(); settle()
                field("Modelo").assertExists()
                // Sin la falla no guarda.
                onNode(hasTestTag("recibir-reingreso")).tap(); settle()
                onNodeWithText("Escribe qué tiene").assertExists()
                field("Falla").performTextReplacement("No carga · cambiar pin de carga")
                field("Presupuesto").performTextReplacement("800"); settle()
                // Enter no guarda la pantalla.
                field("Falla").performKeyInput { pressKey(Key.Enter) }; settle()
                assertEquals(1, runBlocking { g.repo.db.repairQueries.selectAll().executeAsList() }.size)
                onNodeWithText("Etiqueta").tap(); settle()
                onNode(hasTestTag("recibir-reingreso")).tap()
                waitFor { runBlocking { g.repo.db.repairQueries.selectAll().executeAsList() }.size == 2 }
                val n = runBlocking { g.repo.db.repairQueries.selectAll().executeAsList() }.first { it.id != old }
                assertEquals(old, n.prevId)
                assertEquals(RepairReturns.NEW, n.returnKind)
                assertEquals(80_000, n.estimate)
                assertTrue(n.problem.startsWith("No carga · cambiar pin de carga"))
                // La orden nueva: su historial del equipo con las dos y "2.ª vez en el taller".
                waitFor { has("Historial del equipo · 2 arreglos") }
                onNodeWithText("2.ª vez en el taller").assertExists()
                onNode(hasTestTag("historial-equipo-REP-0001")).assertExists()
                onNodeWithText("Esta").assertExists()
                onNodeWithText("Ver ›").assertExists()
                // La de antes también.
                onNode(hasTestTag("historial-equipo-REP-0001")).tap(); settle()
                waitFor { has("REP-0001") }
                waitFor { has("Historial del equipo · 2 arreglos") }
                onNode(hasTestTag("historial-equipo-REP-0002")).assertExists()
                assertTrue(app.repo.repairs.value.size == 2)
            }
            // En la lista del taller: "↻ Volvió".
            app(g, phone, { it.selectTab(Screen.Taller) }) {
                waitFor { has("↻ Volvió") }
            }
            g.repo.close()
        }
    }

    @Test
    fun garantiaVencidaNoSePuedeElegirYLaVigenteNoCobra() {
        val g = graph()
        val old = g.delivered()
        // Vencida: entregada hace 60 días.
        val expired = g.delivered("Pantalla")
        g.repo.driver.execute(null, "UPDATE repairOrder SET deliveredAt = deliveredAt - ${60L * 86_400_000L} WHERE id = $expired", 0)
        // Un cambio por las consultas de la app avisa a las listas (el UPDATE a mano no).
        g.repo.db.repairQueries.setNotes("", expired)
        app(g, false, { it.selectTab(Screen.Taller); it.open(Screen.RepairDetail(expired)) }) {
            waitFor { has("↻ Reingresar este equipo") }
            assertTrue(has(" · vencida", substring = true))
            onNode(hasTestTag("reingresar")).tap(); settle()
            onNodeWithText("garantía vencida").assertExists()
            onNode(hasTestTag("motivo-garantia")).assertIsNotEnabled()
            // Esc cancela.
            onNodeWithText("Reingresar el iPhone 12 Pro Max").performKeyInput { pressKey(Key.Escape) }; settle()
            assertTrue(!has("Reingresar el iPhone 12 Pro Max"))
        }
        // Vigente: por garantía, sin costo y con la falla "Garantía de REP-…"; Enter sigue con lo elegido.
        app(g, false, { it.selectTab(Screen.Taller); it.open(Screen.RepairDetail(old)) }) { app ->
            waitFor { has("↻ Reingresar este equipo") }
            onNode(hasTestTag("reingresar")).tap(); settle()
            onNode(hasTestTag("motivo-garantia")).tap(); settle()
            onNodeWithText("Reingresar el iPhone 12 Pro Max").performKeyInput { pressKey(Key.Enter) }; settle()
            waitFor { has("Reingresar equipo") }
            onNodeWithText("Sin costo: es la garantía de REP-0001.").assertExists()
            assertTrue(!has("Presupuesto"))
            field("Falla").performTextReplacement("Garantía de REP-0001: la tapa se despegó"); settle()
            onNodeWithText("Etiqueta").tap(); settle()
            onNode(hasTestTag("recibir-reingreso")).tap()
            waitFor { runBlocking { g.repo.db.repairQueries.selectAll().executeAsList() }.size == 3 }
            val w = runBlocking { g.repo.db.repairQueries.selectAll().executeAsList() }.maxBy { it.id }
            assertEquals(RepairReturns.WARRANTY, w.returnKind)
            assertEquals(old, w.prevId)
            assertEquals(0, w.estimate)
            waitFor { has("🛡️ Garantía") }
            assertEquals(3, app.repo.repairs.value.size)
        }
        g.repo.close()
    }

    @Test
    fun alRecibirUnImeiQueYaVinoSeUsanSusDatos() {
        val g = graph()
        val old = g.delivered()
        app(g, false, { it.selectTab(Screen.Taller); it.open(Screen.RepairReceive()) }) {
            field("IMEI o serie").performTextReplacement("35 0777 7352 27521"); settle()
            waitFor { has("Este equipo ya vino 1 vez") }
            onNode(hasTestTag("usar-sus-datos")).tap(); settle()
            waitFor { has("queda en el historial del equipo", substring = true) }
            onNode(hasSetTextAction() and hasText("Nano Reyes")).assertExists()
            onNode(hasSetTextAction() and hasText("iPhone 12 Pro Max")).assertExists()
        }
        // No traba: también se puede recibir sin usarlos (y no se liga).
        app(g, false, { it.selectTab(Screen.Taller); it.open(Screen.RepairReceive()) }) {
            field("IMEI o serie").performTextReplacement(imei); settle()
            waitFor { has("Este equipo ya vino 1 vez") }
            onNodeWithText("Siguiente").assertIsEnabled()
        }
        assertEquals(1, runBlocking { g.repo.db.repairQueries.selectAll().executeAsList() }.size)
        assertEquals("", runBlocking { g.repo.repairById(old) }!!.returnKind)
        g.repo.close()
    }

    // ---------------- Ayudas ----------------

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)

    private fun SkikoComposeUiTest.field(label: String): SemanticsNodeInteraction = onNode(hasSetTextAction() and hasText(label, substring = true))

    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }

    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(100) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    /** La app completa con [setup] y luego [block], en celular (412 x 1400) o computadora (1280 x 1000). Alto de sobra: sin desplazar. */
    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 2200 else 1280 to 1100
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
