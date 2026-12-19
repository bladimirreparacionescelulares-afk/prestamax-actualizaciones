package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Debts
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.debtRows
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.DebtPreview
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.minus
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Deudas sin venta en la pantalla: "+ Agregar deuda" con ¿de dónde viene?, la deuda personal con interés y cuotas a gusto
 * (13 semanales al 10 % al mes = RD$19,500), su ficha con el abono cobrado en la caja, el dinero del dueño en la caja ("Ya lo
 * saqué") y que la cajera no ve lo personal. En la computadora y el celular.
 */
@OptIn(ExperimentalTestApi::class)
class DeudasTest {
    private fun graph(): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("deudas").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                requireCash = false, taxRate = 0.0, themeMode = "LIGHT"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.saveUser(null, "Ana", "1357", Roles.CASHIER, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
            r.saveClient(null, "Juan Pérez", "8095550101", "", "", "", "")
        }
        return g
    }

    @Test
    fun agregarUnaDeudaPersonalConInteresYCuotas() {
        val g = graph()
        val juan = runBlocking { g.repo.clients.value.ifEmpty { g.repo.db.clientQueries.selectAll().executeAsList() }.first() }
        for (phone in listOf(false, true)) app(g, phone, { it.selectTab(Screen.More); it.open(Screen.Receivables) }) {
            waitFor { has("Por cobrar") }
            onNode(hasTestTag("agregar-deuda")).tap(); settle()
            onNodeWithText("¿De dónde viene esta deuda?", substring = true).assertExists()
            onNodeWithText("Me debía de antes").assertExists()
            onNodeWithText("Le presté dinero del negocio").assertExists()
            onNode(hasTestTag("origen-${Debts.PERSONAL}")).tap(); settle()
            onNode(hasTestTag("seguir")).tap(); settle()
            waitFor { has("Nueva deuda personal") }
        }
        app(g, false, { it.selectTab(Screen.More); it.open(Screen.DebtForm(Debts.PERSONAL, juan.id)) }) {
            waitFor { has("Juan Pérez", substring = true) }
            field("¿Cuánto te debe?").performTextReplacement("15000"); settle()
            onNode(hasTestTag("interes-si")).tap(); settle()
            field("Interés (el que acuerden)").performTextReplacement("10"); settle()
            onNode(hasTestTag("plan-${Debts.CUOTAS}")).tap(); settle()
            field("¿Cuántas cuotas?").performTextReplacement("13"); settle()
            // Cada cuánto: semanales.
            onNode(hasTestTag("lista-¿Cada cuánto?")).tap(); settle()
            onAllNodesWithText("Semanales").onLast().tap(); settle()
            waitFor { has("Interés (10 % al mes · 3 meses)") }
            onNodeWithText("RD$19,500.00").assertExists()
            onNodeWithText("13 cuotas semanales de RD$1,500", substring = true).assertExists()
            onNode(hasTestTag("nota-personal")).assertExists()
            onNode(hasTestTag("guardar-deuda")).tap()
            waitFor { has("Deuda de Juan Pérez") }
        }
        val row = runBlocking { g.repo.debtRows(true) }.single()
        assertEquals(1_950_000, row.d.total); assertEquals(13, row.cuotas.size); assertEquals("Le presté", row.d.reason)
        g.repo.close()
    }

    @Test
    fun abonoEnLaCajaYDineroDelDueno() {
        val g = graph()
        val id = runBlocking {
            val r = g.repo
            r.openCashSession(300_000)
            val c = r.db.clientQueries.selectAll().executeAsList().first()
            r.saveDebt(Debts.PERSONAL, c.id, c.name, 500_000, Time.local(Time.now()).date.minus(DatePeriod(days = 3)), plan = Debts.CUOTAS, count = 2, freq = Debts.WEEKLY,
                first = Time.local(Time.now()).date)
        }
        for (phone in listOf(false, true)) app(g, phone, { it.selectTab(Screen.More); it.open(Screen.DebtDetail(id)) }) {
            waitFor { has("Deuda de Juan Pérez") }
            onNode(hasTestTag("ficha-deuda")).assertExists()
            onNodeWithText("Cuotas").assertExists()
        }
        app(g, false, { it.selectTab(Screen.More); it.open(Screen.DebtDetail(id)) }) {
            waitFor { has("Deuda de Juan Pérez") }
            onNode(hasTestTag("registrar-abono")).tap(); settle()
            onNode(hasTestTag("donde-${Debts.DRAWER}")).tap(); settle()
            onNode(hasTestTag("nota-en-caja")).assertExists()
            onNodeWithText("Enviarle el recibo por WhatsApp", substring = true).tap(); settle()
            onNode(hasTestTag("guardar-abono")).tap()
            waitFor { runBlocking { g.repo.debtRows(true) }.single().d.balance == 250_000L }
        }
        // La caja: el dueño ve de quién es y lo saca.
        app(g, false, { it.selectTab(Screen.More); it.open(Screen.Cash) }) {
            waitFor { has("Dinero tuyo en la caja", substring = true) }
            onNodeWithText("Abono de Juan Pérez", substring = true).assertExists()
            onNodeWithText("Debe haber en la gaveta").assertExists()
        }
        // La cajera: sin nombres, y no ve las personales en Por cobrar.
        val ana = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.CASHIER }
        app(g, false, { it.selectTab(Screen.More); it.open(Screen.Cash) }, user = ana) {
            waitFor { has("Dinero del dueño (apartado)", substring = true) }
            assertTrue(!has("Juan", substring = true))
            onNode(hasTestTag("ya-lo-saque")).tap()
            waitFor { onAllNodes(hasTestTag("dinero-dueno")).fetchSemanticsNodes().isEmpty() }
        }
        assertEquals(300_000, runBlocking { g.repo.expectedCash(g.repo.db.cashSessionQueries.selectOpen(g.repo.deviceId).executeAsOne()) })
        app(g, false, { it.selectTab(Screen.More); it.open(Screen.Receivables) }, user = ana) {
            waitFor { has("Por cobrar") }
            assertTrue(!has("Personales", substring = true))
            assertTrue(!has("Juan", substring = true))
        }
        g.repo.close()
    }

    // ---------------- Ayudas ----------------

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    private fun SkikoComposeUiTest.field(label: String): SemanticsNodeInteraction = onNode(hasSetTextAction() and hasText(label, substring = true))
    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }
    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(200) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        runCatching(ok).exceptionOrNull()?.let { println("DEBUG excepción: $it") }
        assertTrue(ok(), "no pasó a tiempo")
    }

    /** La app completa en celular (412 × 1400) o computadora (1280 × 1100), ventanas altas para no tener que desplazar. */
    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, user: com.vitrinapos.db.AppUser? = null, block: SkikoComposeUiTest.(AppState) -> Unit) {
        DebtPreview.reset()
        val (w, h) = if (phone) 412 to 1400 else 1280 to 1100
        var state: AppState? = null
        SkikoComposeUiTest(w * 2, h * 2, EmptyCoroutineContext, Density(2f)).runTest {
            mainClock.autoAdvance = false
            setContent {
                App(g) { app ->
                    app.repo.currentUser.value = user ?: app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
                    setup(app); state = app
                }
            }
            settle()
            block(state!!)
        }
    }
}
