package com.vitrinapos

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ClientBoard
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.WorkshopBrand
import com.vitrinapos.data.WorkshopReport
import com.vitrinapos.data.clientOwed
import com.vitrinapos.data.clientTotals
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * El reporte del taller y la pantalla de Clientes rediseñados (maqueta maq-taller-clientes): los números de arriba, la
 * tabla o la lista con buscador y filtros, de dónde sale la ganancia, por marca, la ficha del cliente al lado con su
 * deuda y "Abono". En la computadora y el celular, claro y oscuro.
 */
@OptIn(ExperimentalTestApi::class)
class TallerYClientesTest {
    private val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
    private val day = 86_400_000L

    private fun graph(dark: Boolean = false): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("taller-clientes").toString())
        val g = AppGraph(DesktopPlatform())
        runBlocking {
            val r = g.repo
            r.saveSettings(BusinessType.PHONES.apply(r.settings.value).copy(businessName = "Bladi Tech Celular", onboarded = true, currencySymbol = "RD$",
                requireCash = false, taxRate = 0.0, themeMode = if (dark) "DARK" else "LIGHT"))
            r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
        }
        return g
    }

    /** Equipos entregados este mes (uno con pieza del inventario, uno con nota, uno sin ganancia) y dos el mes anterior. */
    private fun seedWorkshop(g: AppGraph) = runBlocking {
        val r = g.repo
        val part = r.productById(r.saveProduct(ProductDraft(null, "Pantalla iPhone 11", "", null, null, 120_000, 250_000, 5.0, 0.0, "und", true, true, null, "")))!!
        val monthStart = WorkshopReport.month(Time.now()).first
        val today = Time.now()
        fun labor(price: Long) = listOf(CartLine(null, "Mano de obra", "", 1.0, price, 0, false, null, false, service = true))
        suspend fun order(client: String, brand: String, model: String, price: Long, at: Long, note: String = "", withPart: Boolean = false, deposit: Long = 0): Long {
            val id = r.saveRepair(RepairDraft(clientName = client, brand = brand, model = model, problem = "Pantalla", estimate = price, deposit = deposit, notes = note),
                if (deposit > 0) PaymentMethods.CASH else "")
            if (withPart) r.addRepairLine(id, part.id, 1.0, price)
            r.setRepairStatus(id, RepairStatus.READY)
            r.deliverRepair(id, if (withPart) emptyList() else labor(price), true, PaymentMethods.CASH, price - deposit)
            r.driver.execute(null, "UPDATE repairOrder SET deliveredAt = ? WHERE id = ?", 2) { bindLong(0, at); bindLong(1, id) }
            return id
        }
        val inMonth = { d: Int -> (monthStart + d * day + 10 * 3_600_000L).coerceAtMost(today) }
        order("Juan Pérez", "Apple", "iPhone 11", 250_000, inMonth(2), withPart = true)
        order("María Gómez", "Samsung", "Galaxy A54", 180_000, inMonth(5), note = "Cliente pidió revisar también el cargador.")
        order("Pedro Rosario", "Xiaomi", "Redmi Note 12", 120_000, inMonth(8))
        order("Ana Martínez", "Apple", "iPhone 13", 130_000, inMonth(11), deposit = 100_000)
        order("Luis Fernández", "Samsung", "Galaxy S21", 95_000, inMonth(14))
        order("Carmen Díaz", "Motorola", "Moto G84", 60_000, inMonth(17))
        order("Rafael Núñez", "Apple", "iPad 9", 210_000, inMonth(20))
        order("Yuleisy Santos", "Samsung", "Galaxy A14", 75_000, inMonth(22))
        val prev = WorkshopReport.shift(monthStart, -1)
        order("Juan Pérez", "Apple", "iPhone XR", 140_000, prev + 4 * day)
        order("María Gómez", "Samsung", "Galaxy A32", 90_000, prev + 12 * day)
    }

    /** Clientes con compras, uno que debe (venta a crédito vencida), uno sin compras y uno que cumple este mes. */
    private fun seedClients(g: AppGraph): Map<String, Long> = runBlocking {
        val r = g.repo
        val p = r.productById(r.saveProduct(ProductDraft(null, "Cargador 20W", "", null, null, 40_000, 100_000, 200.0, 0.0, "und", true, true, null, "")))!!
        val mm = Time.local(Time.now()).date.monthNumber.toString().padStart(2, '0')
        val ids = mutableMapOf<String, Long>()
        suspend fun client(name: String, phone: String, doc: String = "", address: String = "", birthday: String? = null) =
            r.saveClient(null, name, phone, "", doc, address, "", birthday = birthday).also { ids[name] = it }
        suspend fun buy(id: Long, qty: Double, ago: Int, credit: Boolean = false, dueIn: Int = 0) {
            if (credit) r.setCreditLimit(r.db.clientQueries.selectById(id).executeAsOne(), 2_000_000)
            val c = r.db.clientQueries.selectById(id).executeAsOne()
            val total = (qty * 100_000).toLong()
            val sale = if (credit) r.recordSale(listOf(CartLine.of(p, qty)), c, 0, PaymentMethods.CREDIT, 0, null, downMethod = PaymentMethods.CASH)
            else r.recordSale(listOf(CartLine.of(p, qty)), c, 0, PaymentMethods.CASH, total, null)
            val at = Time.now() - ago * day
            r.driver.execute(null, "UPDATE sale SET createdAt = ? WHERE id = ?", 2) { bindLong(0, at); bindLong(1, sale) }
            if (credit) r.driver.execute(null, "UPDATE sale SET dueAt = ? WHERE id = ?", 2) { bindLong(0, at + dueIn * day); bindLong(1, sale) }
        }
        val juan = client("Juan Pérez", "809-555-0101", "001-1234567-8", "Calle Duarte 12, Santiago")
        val maria = client("María Gómez", "829-555-0190", birthday = "$mm-20")
        val pedro = client("Pedro Rosario", "849-555-0111")
        val ana = client("Ana Martínez", "")
        client("Luis Fernández", "809-555-0177")
        buy(juan, 4.0, 0); buy(juan, 2.0, 9); buy(juan, 3.0, 40)
        buy(maria, 1.0, 3); buy(maria, 2.0, 15)
        buy(pedro, 5.0, 20, credit = true, dueIn = 10)
        buy(ana, 1.0, 1)
        ids
    }

    @Test
    fun losNumerosDelReporteDelTaller() {
        val g = graph()
        seedWorkshop(g)
        val month = WorkshopReport.month(Time.now()).first
        val rep = runBlocking { g.repo.workshopReport(month) }
        assertEquals(8, rep.delivered)
        assertEquals(1_120_000, rep.charged)
        assertEquals(120_000, rep.partsCost)
        assertEquals(1.0, rep.partsQty)
        assertEquals(rep.charged / 8, rep.average)
        assertEquals(listOf("Apple" to 3, "Samsung" to 3, "Motorola" to 1, "Otras" to 1), rep.byBrand())
        assertEquals(1, rep.filtered(WorkshopReport.Filter.NOTE, "").size)
        assertEquals(listOf("Galaxy A54"), rep.filtered(WorkshopReport.Filter.ALL, "cargador").map { it.device.substringAfter(' ') })
        assertEquals(1, rep.filtered(WorkshopReport.Filter.ALL, "juan").size)
        val running = rep.dailyProfit(month)
        assertEquals(rep.profit, running.last())
        assertEquals("Apple", WorkshopBrand.of("iPhone 13 Pro")); assertEquals("Samsung", WorkshopBrand.of("Galaxy A54")); assertEquals("Xiaomi", WorkshopBrand.of("Redmi Note 12"))
        g.repo.close()
    }

    @Test
    fun reporteDelTallerEnPcYCelular() {
        for (dark in listOf(false, true)) {
            val g = graph(dark)
            seedWorkshop(g)
            for (phone in listOf(false, true)) app(g, phone, { it.open(Screen.WorkshopReport) }) {
                waitFor { has("Equipos entregados · 8") }
                onNode(hasTestTag("reporte-ganancia")).assertExists()
                onNodeWithText("Ganancia del taller").assertExists()
                onNodeWithText("De dónde sale la ganancia").assertExists()
                onNodeWithText("Por marca").assertExists()
                onNodeWithText("Pantalla iPhone 11").assertExists()
                assertTrue(has("vs. ", substring = true))
                shot("reporte-taller-" + (if (phone) "celular" else "pc") + if (dark) "-oscuro" else "")
                if (!dark) {
                    onNode(hasTestTag("solo-con-nota")).tap(); settle()
                    waitFor { onAllNodesWithTag("reporte-orden").fetchSemanticsNodes().size == 1 }
                    onNodeWithText("Cliente pidió revisar también el cargador.").assertExists()
                    onNode(hasTestTag("filtro-todos")).tap(); settle()
                    onNode(hasSetTextAction()).performTextReplacement("moto"); settle()
                    waitFor { onAllNodesWithTag("reporte-orden").fetchSemanticsNodes().size == 1 }
                    onNodeWithText("Motorola Moto G84").assertExists()
                    // El mes anterior: 2 equipos.
                    onNode(hasSetTextAction()).performTextReplacement(""); settle()
                    onNode(hasTestTag("mes-anterior")).tap(); settle()
                    waitFor { has("Equipos entregados · 2") }
                }
            }
            g.repo.close()
        }
    }

    @Test
    fun losNumerosDeClientes() {
        val g = graph()
        val ids = seedClients(g)
        val rows = runBlocking { ClientBoard.rows(g.repo.clients.value, g.repo.clientTotals(), g.repo.clientOwed(), emptyMap()) }
        val today = Time.local(Time.now()).date
        val juan = rows.first { it.c.id == ids["Juan Pérez"] }
        assertEquals(3, juan.buys); assertEquals(900_000, juan.total); assertTrue(juan.frequent)
        val pedro = rows.first { it.c.id == ids["Pedro Rosario"] }
        assertEquals(500_000, pedro.owed); assertEquals(true, pedro.owe?.late)
        assertTrue(rows.first { it.c.id == ids["Luis Fernández"] }.none)
        assertEquals(1, ClientBoard.count(rows, ClientBoard.Filter.OWE, today))
        assertEquals(1, ClientBoard.count(rows, ClientBoard.Filter.FREQUENT, today))
        assertEquals(1, ClientBoard.count(rows, ClientBoard.Filter.NONE, today))
        assertEquals(1, ClientBoard.count(rows, ClientBoard.Filter.BIRTHDAY, today))
        assertEquals(listOf("Pedro Rosario"), ClientBoard.shown(rows, ClientBoard.Filter.ALL, "0111", ClientBoard.Sort.MOST, today).map { it.c.name })
        assertEquals("Juan Pérez", ClientBoard.shown(rows, ClientBoard.Filter.ALL, "", ClientBoard.Sort.MOST, today).first().c.name)
        val sum = ClientBoard.summary(rows, Time.startOfMonth())
        assertEquals(5, sum.count); assertEquals(500_000, sum.owed); assertEquals(1, sum.owing); assertEquals(1, sum.late)
        assertEquals("Juan Pérez", sum.best?.c?.name)
        g.repo.close()
    }

    @Test
    fun clientesEnPcYCelular() {
        for (dark in listOf(false, true)) {
            val g = graph(dark)
            val ids = seedClients(g)
            for (phone in listOf(false, true)) app(g, phone, { it.selectTab(Screen.More); it.open(Screen.Clients) }) { app ->
                waitFor { has("5 registrados", substring = true) && has("Juan Pérez") }
                onNodeWithText("Te deben").assertExists()
                onNodeWithText("Mejor cliente").assertExists()
                waitFor { has("Debe RD$5,000") }
                onNodeWithText("Sin compras").assertExists()
                if (!phone) {
                    // La ficha al lado: el primero (más compras) ya elegido; al tocar a Pedro sale su deuda con "Abono".
                    onNode(hasTestTag("cliente-ficha")).assertExists()
                    onNodeWithText("Calle Duarte 12, Santiago").assertExists()
                    onAllNodesWithText("Pedro Rosario")[0].tap(); settle()
                    waitFor { onAllNodesWithTag("ficha-abono").fetchSemanticsNodes().isNotEmpty() }
                    onNodeWithText("Venta a crédito", substring = true).assertExists()
                }
                shot("clientes-" + (if (phone) "celular" else "pc") + if (dark) "-oscuro" else "")
                if (!dark) {
                    onNode(hasTestTag("clientes-deben")).tap(); settle()
                    waitFor { onAllNodesWithTag(if (phone) "cliente-tarjeta" else "cliente-fila").fetchSemanticsNodes().size == 1 }
                    onNode(hasTestTag("clientes-todos")).tap(); settle()
                    onNode(hasSetTextAction()).performTextReplacement("0177"); settle()
                    waitFor { has("Luis Fernández") && !has("María Gómez") }
                    if (phone) {
                        onNodeWithText("Luis Fernández").tap(); settle()
                        waitFor { app.current == Screen.ClientDetail(ids.getValue("Luis Fernández")) }
                    }
                }
            }
            g.repo.close()
        }
    }

    // ---------------- Ayudas ----------------

    private fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction = performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)

    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) = onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun SkikoComposeUiTest.settle() { repeat(6) { mainClock.advanceTimeBy(200) } }

    private fun SkikoComposeUiTest.waitFor(ok: () -> Boolean) {
        repeat(100) { if (runCatching(ok).getOrDefault(false)) return; mainClock.advanceTimeBy(100); Thread.sleep(25) }
        assertTrue(ok(), "no pasó a tiempo")
    }

    private fun SkikoComposeUiTest.shot(name: String) {
        val d = dir ?: return
        val img = Image.makeFromBitmap(captureToImage().asSkiaBitmap())
        File(d, "$name.png").writeBytes(img.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    /** La app completa con [setup] y luego [block], en celular (412 x 1200) o computadora (1440 x 900). */
    private fun app(g: AppGraph, phone: Boolean, setup: (AppState) -> Unit, block: SkikoComposeUiTest.(AppState) -> Unit) {
        val (w, h) = if (phone) 412 to 1200 else 1440 to 900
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
