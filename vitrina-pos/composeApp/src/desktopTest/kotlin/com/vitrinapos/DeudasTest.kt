package com.vitrinapos

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Debts
import com.vitrinapos.data.RepairDeposits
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
        // "Agregar deuda": las opciones llevan directo al formulario (sin "Seguir" abajo).
        for (phone in listOf(false, true)) app(g, phone, { it.selectTab(Screen.More); it.open(Screen.Receivables) }) {
            waitFor { has("Cuentas por cobrar") }
            onNode(hasTestTag("agregar-deuda")).tap(); settle()
            onNodeWithText("¿De dónde viene?", substring = true).assertExists()
            onNodeWithText("Me debía de antes").assertExists()
            onNodeWithText("Le presté dinero del negocio").assertExists()
            assertTrue(onAllNodes(hasTestTag("seguir")).fetchSemanticsNodes().isEmpty(), "sin botón Seguir abajo")
            onNode(hasTestTag("origen-${Debts.PERSONAL}")).tap(); settle()
            waitFor { has("Nueva deuda personal") }
        }
        // En la computadora: todo en una pantalla de dos columnas.
        app(g, false, { it.selectTab(Screen.More); it.open(Screen.DebtForm(Debts.PERSONAL, juan.id)) }) {
            waitFor { has("Juan Pérez", substring = true) }
            onNode(hasTestTag("monto-deuda")).performTextReplacement("15000"); settle()
            onNode(hasTestTag("interes-si")).tap(); settle()
            field("Interés").performTextReplacement("10"); settle()
            onNode(hasTestTag("plan-${Debts.CUOTAS}")).tap(); settle()
            field("¿Cuántas cuotas?").performTextReplacement("13"); settle()
            onNode(hasTestTag("lista-¿Cada cuánto?")).tap(); settle()
            onAllNodesWithText("Semanales").onLast().tap(); settle()
            waitFor { has("Interés (10 % al mes · 3 meses)", substring = true) }
            onNodeWithText("RD$19,500.00").assertExists()
            onNodeWithText("13 cuotas de RD$1,500").assertExists()
            onNodeWithText("13 cuotas semanales de RD$1,500", substring = true).assertExists()
            onNode(hasTestTag("nota-personal")).assertExists()
            onNode(hasTestTag("guardar-deuda")).tap()
            waitFor { has("Deuda de Juan Pérez") }
        }
        val row = runBlocking { g.repo.debtRows(true) }.single()
        assertEquals(1_950_000, row.d.total); assertEquals(13, row.cuotas.size); assertEquals("Le presté", row.d.reason)
        g.repo.close()
    }

    /** "Otro" pide escribir el porqué (sin eso no sigue ni guarda), se guarda y sale en la lista y en la ficha. En el celular, en dos pasos. */
    @Test
    fun otroPideElPorqueYSeGuarda() {
        val g = graph()
        val juan = runBlocking { g.repo.db.clientQueries.selectAll().executeAsList().first() }
        val why = "Le arreglé la pantalla y quedó en pagar"
        app(g, true, { it.selectTab(Screen.More); it.open(Screen.DebtForm(Debts.OLD, juan.id)) }) {
            waitFor { has("Nueva deuda") && has("Juan Pérez", substring = true) }
            onNode(hasTestTag("monto-deuda")).performTextReplacement("3000"); settle()
            onNode(hasTestTag("razon-Fiado de antes")).assertExists()
            onNode(hasTestTag("razon-${Debts.OTHER}")).tap(); settle()
            onNode(hasTestTag("razon-otro-texto")).assertExists()
            onNode(hasTestTag("seguir-paso-2")).assertIsNotEnabled()
            onNodeWithText("Escribe el porqué").assertExists()
            onNode(hasTestTag("razon-otro-texto")).performTextReplacement(why); settle()
            onNode(hasTestTag("seguir-paso-2")).assertIsEnabled().tap(); settle()
            waitFor { has("¿Cómo te va a pagar?") }
            onNode(hasTestTag("guardar-deuda")).assertIsEnabled().tap()
            waitFor { has("Deuda de Juan Pérez") }
            onNode(hasTestTag("motivo-escrito")).assertExists()
            onNodeWithText("Por qué: $why").assertExists()
        }
        val row = runBlocking { g.repo.debtRows(false) }.single()
        assertEquals(why, row.d.reason); assertEquals(300_000, row.d.total)
        // La lista: el porqué en la etiqueta de la tarjeta.
        app(g, true, { it.selectTab(Screen.More); it.open(Screen.Receivables) }) {
            waitFor { has("Juan Pérez") }
            onNodeWithText(why).assertExists()
            onNodeWithText("Te deben en total (del negocio)").assertExists()
        }
        // En la computadora, sin escribir el porqué no se puede guardar.
        app(g, false, { it.selectTab(Screen.More); it.open(Screen.DebtForm(Debts.OLD, juan.id)) }) {
            waitFor { has("Nueva deuda") }
            onNode(hasTestTag("monto-deuda")).performTextReplacement("500"); settle()
            onNode(hasTestTag("razon-${Debts.OTHER}")).tap(); settle()
            onNode(hasTestTag("guardar-deuda")).assertIsNotEnabled()
            onNode(hasTestTag("razon-otro-texto")).performTextReplacement("Una reparación"); settle()
            onNode(hasTestTag("guardar-deuda")).assertIsEnabled()
        }
        g.repo.close()
    }

    /** El calendario del 📅: atajos, elegir un día, Esc cancela, Enter = Listo; y se sigue pudiendo escribir la fecha. */
    @Test
    fun elCalendarioDeLaFecha() {
        val g = graph()
        val juan = runBlocking { g.repo.db.clientQueries.selectAll().executeAsList().first() }
        val today = Time.local(Time.now()).date
        val yesterday = today.minus(DatePeriod(days = 1))
        for (phone in listOf(false, true)) app(g, phone, { it.selectTab(Screen.More); it.open(Screen.DebtForm(Debts.OLD, juan.id)) }) {
            waitFor { has("Nueva deuda") }
            val date = onNode(hasTestTag("desde-cuando"))
            date.assertTextContains(RepairDeposits.dmy(today))
            // Atajo "Ayer" y Listo.
            onNode(hasTestTag("calendario-desde-cuando")).tap(); settle()
            onNode(hasTestTag("calendario")).assertExists()
            onNode(hasText("¿Desde cuándo?") and hasAnyAncestor(hasTestTag("calendario"))).assertExists()
            onNode(hasTestTag("calendario-atajo-Ayer")).tap(); settle()
            onNode(hasTestTag("calendario-fecha")).assertTextContains("${yesterday.dayOfMonth} ", substring = true)
            onNode(hasTestTag("calendario-listo")).tap(); settle()
            assertTrue(onAllNodes(hasTestTag("calendario")).fetchSemanticsNodes().isEmpty())
            date.assertTextContains(RepairDeposits.dmy(yesterday))
            // Esc cancela: no cambia.
            onNode(hasTestTag("calendario-desde-cuando")).tap(); settle()
            onNode(hasTestTag("calendario-atajo-Hace 1 semana")).tap(); settle()
            onNode(hasTestTag("calendario")).performKeyInput { pressKey(Key.Escape) }; settle()
            assertTrue(onAllNodes(hasTestTag("calendario")).fetchSemanticsNodes().isEmpty(), "Esc cierra")
            date.assertTextContains(RepairDeposits.dmy(yesterday))
            // Un día del mes y Enter = Listo.
            onNode(hasTestTag("calendario-desde-cuando")).tap(); settle()
            onNode(hasTestTag("calendario-dia-1")).tap(); settle()
            onNode(hasTestTag("calendario")).performKeyInput { pressKey(Key.Enter) }; settle()
            // El calendario abre en el mes de la fecha elegida (ayer: el día 1 de cada mes, ayer es del mes pasado).
            date.assertTextContains(RepairDeposits.dmy(kotlinx.datetime.LocalDate(yesterday.year, yesterday.monthNumber, 1)))
            // El mes de antes con ‹.
            onNode(hasTestTag("calendario-desde-cuando")).tap(); settle()
            onNode(hasTestTag("calendario-antes")).tap(); settle()
            val (py, pm) = com.vitrinapos.data.DatePick.shiftMonth(yesterday.year, yesterday.monthNumber, -1)
            onNode(hasTestTag("calendario-mes")).assertTextContains(com.vitrinapos.data.DatePick.monthTitle(py, pm), substring = true)
            // Tocar el mes: se elige el año y el mes (un año atrás, enero).
            onNode(hasTestTag("calendario-mes")).tap(); settle()
            onNode(hasTestTag("calendario-antes")).tap(); settle()
            onNode(hasTestTag("calendario-mes-1")).tap(); settle()
            onNode(hasTestTag("calendario-mes")).assertTextContains(com.vitrinapos.data.DatePick.monthTitle(py - 1, 1), substring = true)
            onNode(hasTestTag("calendario-cancelar")).tap(); settle()
            // Escribirla a mano: se revisa.
            date.performTextReplacement("31/02/2026"); settle()
            onNodeWithText("Escríbela así", substring = true).assertExists()
            date.performTextReplacement("05/12/2026"); settle()
            assertTrue(!has("Escríbela así", substring = true))
        }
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
            waitFor { has("Cuentas por cobrar") }
            assertTrue(!has("Personales", substring = true))
            assertTrue(!has("Juan", substring = true))
        }
        g.repo.close()
    }

    /**
     * "Cobrado este mes" no cuenta el abono inicial de una venta a crédito (se pagó al comprar) y, al tocarlo, sale la lista de
     * los abonos: el de RD$300 sí, el inicial de RD$500 no. En la computadora y el celular.
     */
    @Test
    fun cobradoDelMesSinAbonoInicialYConSuLista() {
        val g = graph()
        runBlocking {
            val r = g.repo
            val pid = r.saveProduct(com.vitrinapos.data.ProductDraft(null, "Abanico", "ABA-1", null, null, 50_000, 100_000, 10.0, 1.0, "und", false, true, null, ""))
            val cid = r.applyLocal(com.vitrinapos.data.Op.SaveClient(null, "Marta Gómez", "", "", "", "", "", creditLimit = 1_000_000)).toString().trim('"').toLong()
            val juan = r.db.clientQueries.selectById(cid).executeAsOne()
            r.openCashSession(0)
            val sale = r.recordSale(listOf(com.vitrinapos.data.CartLine.of(r.productById(pid)!!, 1.0)), juan, 0, com.vitrinapos.data.PaymentMethods.CREDIT,
                50_000, null, downMethod = com.vitrinapos.data.PaymentMethods.CASH)
            r.receiveCreditPayment(juan.id, sale, 30_000, com.vitrinapos.data.PaymentMethods.CASH)
            val pays = r.db.creditQueries.bySale(sale).executeAsList()
            assertEquals(listOf(50_000L, 30_000L), pays.sortedBy { it.id }.map { it.amount }, "abono inicial y abono")
        }
        for (phone in listOf(false, true)) app(g, phone, { it.selectTab(Screen.More); it.open(Screen.Receivables) }) {
            waitFor { has("Cuentas por cobrar") }
            waitFor { has("RD$300", substring = true) }
            assertTrue(!has("RD$800", substring = true), "el abono inicial no entra en Cobrado este mes")
            onNode(hasTestTag("cobrado-mes-tarjeta")).tap(); settle()
            waitFor { has("1 abono · RD$300.00") }
            onNode(hasTestTag("cobrado-fila")).assertExists()
            onNode(hasTestTag("cobrado-fila") and hasText("Marta Gómez", substring = true), useUnmergedTree = false).assertExists()
            onNodeWithText("No cuenta el abono inicial", substring = true).assertExists()
            System.getProperty("screenshots")?.let { dir ->
                val img = onAllNodes(androidx.compose.ui.test.isRoot()).onLast().captureToImage()
                java.io.File(dir, "cobrado-mes-${if (phone) "celular" else "pc"}.png").writeBytes(
                    org.jetbrains.skia.Image.makeFromBitmap(img.asSkiaBitmap()).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
            }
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
