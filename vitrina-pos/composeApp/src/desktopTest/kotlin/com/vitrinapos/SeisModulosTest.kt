package com.vitrinapos

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.InventoryBoard
import com.vitrinapos.data.PayableBoard
import com.vitrinapos.data.Payables
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseBoard
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.QuoteStatus
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SupplierBoard
import com.vitrinapos.data.Time
import com.vitrinapos.data.payablesPaid
import com.vitrinapos.data.purchaseBoard
import com.vitrinapos.data.supplierTotals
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
 * Los 6 módulos rediseñados (maqueta maq-modulos): Ventas, Cotizaciones, Proveedores, Compras, Cuentas por pagar e
 * Inventario. Los números de arriba y, en la computadora y el celular, claro y oscuro, que sale lo de la maqueta.
 */
@OptIn(ExperimentalTestApi::class)
class SeisModulosTest {
    private val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() }
    private val day = 86_400_000L

    private class Ids(val caribe: Long, val tecno: Long, val santiago: Long, val nada: Long, val cargador: Long, val audifonos: Long, val power: Long)

    private fun graph(dark: Boolean = false): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("seis-modulos").toString())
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

    /** Proveedores, productos (bajos, agotado, en negativo), compras del mes (una a crédito), cuentas, ventas y cotizaciones. */
    private fun seed(g: AppGraph): Ids = runBlocking {
        val r = g.repo
        val caribe = r.saveSupplier(null, "Distribuidora Caribe", "Ramón Peña", "809-555-0140", "ventas@caribe.do", "131-12345-6", "Av. Estrella Sadhalá, Santiago", "Visita los martes")
        val tecno = r.saveSupplier(null, "TecnoImport", "Laura Cruz", "829-555-0102", "", "130-98765-4", "", "")
        val santiago = r.saveSupplier(null, "Accesorios Santiago", "", "849-555-0133", "", "", "", "")
        val nada = r.saveSupplier(null, "Fundas del Norte", "", "", "", "", "", "")
        val audio = r.saveCategory(null, "Audio", 0)
        val carg = r.saveCategory(null, "Cargadores", 0)
        fun p(name: String, cat: Long?, sup: Long?, cost: Long, price: Long, stock: Double, min: Double) =
            ProductDraft(null, name, "", cat, sup, cost, price, stock, min, "und", true, true, null, "")
        val cargador = r.saveProduct(p("Cargador USB-C 20 W", carg, caribe, 38_000, 85_000, 0.0, 5.0))
        val audifonos = r.saveProduct(p("Audífonos inalámbricos", audio, caribe, 90_000, 190_000, 0.0, 3.0))
        val power = r.saveProduct(p("Power bank 10,000 mAh", carg, tecno, 110_000, 220_000, 0.0, 2.0))
        val funda = r.saveProduct(p("Funda iPhone 13", null, santiago, 15_000, 45_000, 0.0, 2.0))
        val cable = r.saveProduct(p("Cable USB-C 1 m", carg, caribe, 12_000, 35_000, 0.0, 0.0))
        val sup = { id: Long -> r.db.supplierQueries.selectById(id).executeAsOne() }
        val monthStart = Time.startOfMonth()
        val now = Time.now()
        val inMonth = { d: Int -> (monthStart + d * day + 10 * 3_600_000L).coerceAtMost(now - 60_000) }
        // Compras del mes: a crédito a Caribe (hoy), de contado a TecnoImport y Santiago (esta sin NCF).
        r.savePurchase(sup(caribe), "Distribuidora Caribe", "131123456", "B0100000012", now - 60_000,
            listOf(PurchaseLine(cargador, 12.0, 38_000), PurchaseLine(audifonos, 6.0, 90_000), PurchaseLine(cable, 12.0, 12_000)), 110_000, PaymentMethods.CREDIT, "",
            dueAt = Time.addDays(Time.startOfDay(now), 5) + 86_399_000L)
        r.savePurchase(sup(tecno), "TecnoImport", "130987654", "B0100000441", inMonth(17), listOf(PurchaseLine(power, 4.0, 110_000)), 79_200, PaymentMethods.TRANSFER, "")
        r.savePurchase(sup(santiago), "Accesorios Santiago", "", "", inMonth(1), listOf(PurchaseLine(funda, 10.0, 15_000)), 0, PaymentMethods.CASH, "")
        // Lo que quedó después de vender: el cargador y los audífonos bajos, el power bank agotado y el cable en negativo.
        suspend fun stock(id: Long, q: Double) = r.adjustStock(id, q, "Conteo")
        stock(cargador, 2.0); stock(audifonos, 1.0); stock(power, 0.0); stock(cable, 0.0)
        // El cable quedó en negativo: se vendió sin tenerlo (por ejemplo, sin conexión).
        r.recordSale(listOf(CartLine.of(r.productById(cable)!!, 2.0)), null, 0, PaymentMethods.CASH, 70_000, null, allowNoStock = true)
        // Cuentas: la luz vencida (se repite), el alquiler pagado este mes.
        r.savePayable(null, Payables.EXPENSE, null, "Edenorte", "Luz", "", 380_000, Time.addDays(Time.startOfDay(now), -2) + 86_399_000L, Payables.MONTHLY, "")
        val rent = r.savePayable(null, Payables.EXPENSE, null, "Dueño del local", "Alquiler del local", "", 1_500_000, Time.addDays(Time.startOfDay(now), -1), "", "")
        r.payPayable(rent, 1_500_000, PaymentMethods.TRANSFER, "")
        // Ventas de hoy y una cotización de cada estado.
        val pc = r.productById(funda)!!
        repeat(3) { r.recordSale(listOf(CartLine.of(pc, 1.0)), null, 0, PaymentMethods.CASH, 45_000, null) }
        r.recordSale(listOf(CartLine.of(pc, 2.0)), null, 0, PaymentMethods.CARD, 90_000, null)
        val juan = r.db.clientQueries.selectById(r.saveClient(null, "Juan Pérez", "809-555-0101", "", "", "", "")).executeAsOne()
        r.saveQuote(null, juan, "Juan Pérez", listOf(CartLine.of(pc, 3.0)), 0, 15, "", QuoteStatus.SENT)
        r.saveQuote(null, null, "María Gómez", listOf(CartLine.of(pc, 1.0)), 0, 15, "", QuoteStatus.DRAFT)
        r.saveQuote(null, null, "Pedro Rosario", listOf(CartLine.of(pc, 5.0)), 0, 15, "", QuoteStatus.ACCEPTED)
        Ids(caribe, tecno, santiago, nada, cargador, audifonos, power)
    }

    @Test
    fun losNumerosDeLosModulos() {
        val g = graph()
        val ids = seed(g)
        val r = g.repo
        val now = Time.now()
        runBlocking {
            // Proveedores: le debes a Caribe, dos productos bajos, Fundas del Norte sin compras.
            val rows = SupplierBoard.rows(r.db.supplierQueries.selectAll().executeAsList(), r.supplierTotals(), r.db.productQueries.selectActive().executeAsList().map { it.copy(stock = r.stockAt(it.id)) },
                r.db.payableQueries.open().executeAsList())
            val caribe = rows.first { it.s.id == ids.caribe }
            assertEquals(1_250_000, caribe.owed); assertEquals(2, caribe.low); assertEquals(3, caribe.products); assertEquals(1, caribe.buys)
            assertTrue(rows.first { it.s.id == ids.nada }.none)
            assertEquals(1, SupplierBoard.count(rows, SupplierBoard.Filter.OWE))
            assertEquals(listOf("Distribuidora Caribe"), SupplierBoard.shown(rows, SupplierBoard.Filter.ALL, "0140", SupplierBoard.Sort.MOST).map { it.s.name })
            val sum = SupplierBoard.summary(rows)
            assertEquals(4, sum.count); assertEquals(1_250_000, sum.owed); assertEquals(3, sum.monthBuys)
            assertEquals("Distribuidora Caribe", sum.main?.s?.name)
            // Compras del mes: 3, 1 a crédito, ITBIS y 2 con NCF.
            val m = PurchaseBoard.month(0)
            val (list, lines) = r.purchaseBoard(m.from, m.to)
            val ps = PurchaseBoard.summary(list, lines, r.db.payableQueries.open().executeAsList(), 0)
            assertEquals(3, ps.count); assertEquals(1_250_000 + 519_200 + 150_000, ps.total); assertEquals(189_200, ps.tax); assertEquals(2, ps.withNcf)
            assertEquals(1_250_000, ps.creditTotal); assertEquals(1, ps.creditOpen); assertEquals(44.0, ps.units)
            assertEquals(1, PurchaseBoard.count(list, PurchaseBoard.Filter.NO_NCF))
            assertEquals(listOf("Distribuidora Caribe"), PurchaseBoard.shown(list, lines, PurchaseBoard.Filter.ALL, "audífonos").map { it.supplierName })
            // Por pagar: la luz vencida y la compra de esta semana; el alquiler pagado este mes.
            val open = r.db.payableQueries.open().executeAsList()
            val paid = r.payablesPaid(Time.startOfMonth(), Long.MAX_VALUE, null)
            val pay = PayableBoard.summary(open, paid, now)
            assertEquals(1_630_000, pay.total); assertEquals(380_000, pay.overdue); assertEquals(1_250_000, pay.week); assertEquals(1_500_000, pay.paidMonth)
            assertEquals(1, open.count { PayableBoard.matches(it, PayableBoard.Filter.MONTHLY, now) })
            assertEquals(listOf("Distribuidora Caribe"), PayableBoard.next30(open, now).map { it.supplierName })
            // Inventario: lo que vale, bajo mínimo, en negativo y por categoría.
            val tracked = r.db.productQueries.selectActive().executeAsList().filter { it.trackStock == 1L }.map { it.copy(stock = r.stockAt(it.id)) }
            val inv = InventoryBoard.summary(tracked)
            assertEquals(2 * 38_000L + 90_000 + 10 * 15_000 - 5 * 15_000, inv.cost)
            assertEquals(listOf(ids.power, ids.audifonos, ids.cargador), InventoryBoard.low(tracked).filter { it.minStock > 0 && it.stock < 3 }.map { it.id })
            assertEquals(1, InventoryBoard.negative(tracked).size)
            assertEquals("Fundas del Norte", rows.first { it.none }.s.name)
        }
        r.close()
    }

    @Test
    fun ventasYCotizacionesEnPcYCelular() {
        for (dark in listOf(false, true)) {
            val g = graph(dark)
            seed(g)
            for (phone in listOf(false, true)) {
                app(g, phone, { it.selectTab(Screen.More); it.open(Screen.SalesHistory) }) {
                    waitFor { has("Vendido hoy", substring = true) || has("Ventas de hoy", substring = true) }
                    onNode(hasTestTag("ventas-vendido")).assertExists()
                    waitFor { onAllNodesWithTag(if (phone) "venta-tarjeta" else "venta-fila").fetchSemanticsNodes().size == 5 }
                    if (!phone) onNode(hasTestTag("venta-ficha")).assertExists()
                    shot("ventas-" + (if (phone) "celular" else "pc") + if (dark) "-oscuro" else "")
                    if (!dark && !phone) {
                        onNode(hasTestTag("ventas-filtro-card")).tap(); settle()
                        waitFor { onAllNodesWithTag("venta-fila").fetchSemanticsNodes().size == 1 }
                    }
                }
                app(g, phone, { it.selectTab(Screen.More); it.open(Screen.Quotes) }) {
                    waitFor { has("Juan Pérez") && has("Pedro Rosario") }
                    onNode(hasTestTag("cotizaciones-pendientes")).assertExists()
                    onAllNodesWithText("Enviada", substring = true).fetchSemanticsNodes().isNotEmpty().let(::assertTrue)
                    assertTrue(!has("SENT") && !has("DRAFT"), "los estados salen en español")
                    if (!phone) onNode(hasTestTag("cotizacion-ficha")).assertExists()
                    shot("cotizaciones-" + (if (phone) "celular" else "pc") + if (dark) "-oscuro" else "")
                }
            }
            g.repo.close()
        }
    }

    @Test
    fun proveedoresYComprasEnPcYCelular() {
        for (dark in listOf(false, true)) {
            val g = graph(dark)
            seed(g)
            for (phone in listOf(false, true)) {
                app(g, phone, { it.selectTab(Screen.More); it.open(Screen.Suppliers) }) {
                    waitFor { has("Distribuidora Caribe") && has("Les debes") }
                    waitFor { has("Debes RD$12,500") }
                    onNodeWithText("Sin compras").assertExists()
                    if (!phone) {
                        onNode(hasTestTag("proveedor-ficha")).assertExists()
                        onNodeWithText("Productos que te vende").assertExists()
                        waitFor { onAllNodesWithTag("proveedor-deuda-boton").fetchSemanticsNodes().isNotEmpty() }
                    }
                    shot("proveedores-" + (if (phone) "celular" else "pc") + if (dark) "-oscuro" else "")
                    if (!dark) {
                        onNode(hasTestTag("proveedores-debo")).tap(); settle()
                        waitFor { onAllNodesWithTag(if (phone) "proveedor-tarjeta" else "proveedor-fila").fetchSemanticsNodes().size == 1 }
                        onNode(hasTestTag("proveedores-todos")).tap(); settle()
                        onNode(hasSetTextAction()).performTextReplacement("0102"); settle()
                        waitFor { has("TecnoImport") && !has("Accesorios Santiago") }
                        if (phone) {
                            onNodeWithText("TecnoImport").tap(); settle()
                            waitFor { onAllNodesWithTag("proveedor-ficha").fetchSemanticsNodes().isNotEmpty() }
                            onNode(hasTestTag("proveedor-volver")).tap(); settle()
                            waitFor { onAllNodesWithTag("proveedor-ficha").fetchSemanticsNodes().isEmpty() }
                        }
                    }
                }
                app(g, phone, { it.selectTab(Screen.More); it.open(Screen.Purchases) }) {
                    waitFor { has("Distribuidora Caribe") && has("TecnoImport") }
                    onNode(hasTestTag("compras-total")).assertExists()
                    onNodeWithText("va en el 606 · 2 con NCF").assertExists()
                    waitFor { onAllNodesWithTag(if (phone) "compra-tarjeta" else "compra-fila").fetchSemanticsNodes().size == 3 }
                    if (!phone) { onNode(hasTestTag("compra-ficha")).assertExists(); onNodeWithText("Lo que llegó").assertExists() }
                    shot("compras-" + (if (phone) "celular" else "pc") + if (dark) "-oscuro" else "")
                    if (!dark) {
                        onNode(hasTestTag("compras-no_ncf")).tap(); settle()
                        waitFor { onAllNodesWithTag(if (phone) "compra-tarjeta" else "compra-fila").fetchSemanticsNodes().size == 1 }
                        onNode(hasTestTag("compras-mes-antes")).tap(); settle()
                        waitFor { has("No hay compras en", substring = true) }
                    }
                }
            }
            g.repo.close()
        }
    }

    @Test
    fun porPagarEInventarioEnPcYCelular() {
        for (dark in listOf(false, true)) {
            val g = graph(dark)
            seed(g)
            for (phone in listOf(false, true)) {
                app(g, phone, { it.selectTab(Screen.More); it.open(Screen.Payables) }) {
                    waitFor { has("Debes en total") && has("Edenorte", substring = true) }
                    onNode(hasTestTag("porpagar-vencido")).assertExists()
                    waitFor { has("RD$16,300") }
                    if (!phone) {
                        onNode(hasTestTag("porpagar-ficha")).assertExists()
                        onNode(hasTestTag("porpagar-proximos")).assertExists()
                    }
                    shot("por-pagar-" + (if (phone) "celular" else "pc") + if (dark) "-oscuro" else "")
                    if (!dark) {
                        onNode(hasTestTag("porpagar-late")).tap(); settle()
                        waitFor { onAllNodesWithTag(if (phone) "porpagar-tarjeta" else "porpagar-fila").fetchSemanticsNodes().size == 1 }
                        onNode(hasTestTag("porpagar-paid")).tap(); settle()
                        waitFor { has("Alquiler del local", substring = true) }
                        onNode(hasTestTag("porpagar-por-proveedor")).tap(); settle()
                        waitFor { onAllNodesWithTag("porpagar-grupos").fetchSemanticsNodes().isNotEmpty() }
                    }
                }
                app(g, phone, { it.selectTab(Screen.More); it.open(Screen.Inventory) }) {
                    waitFor { has("Tu inventario vale (a costo)") }
                    onNode(hasTestTag("inv-ganancia")).assertExists()
                    onNodeWithText("Para revisar").assertExists()
                    waitFor { onAllNodesWithTag("inv-bajo-fila").fetchSemanticsNodes().size >= 3 }
                    onNodeWithText("Por categoría").assertExists()
                    onNode(hasTestTag("inv-conteo")).assertExists()
                    shot("inventario-" + (if (phone) "celular" else "pc") + if (dark) "-oscuro" else "")
                    if (!dark) {
                        onNode(hasTestTag("inv-revisar-negativo")).tap(); settle()
                        waitFor { onAllNodesWithTag("inv-negativo-fila").fetchSemanticsNodes().size == 1 }
                    }
                }
            }
            g.repo.close()
        }
    }

    @Test
    fun inicioEnPcYCelular() {
        for (dark in listOf(false, true)) {
            val g = graph(dark)
            seed(g)
            for (phone in listOf(false, true)) {
                app(g, phone, { it.selectTab(Screen.Home) }) {
                    waitFor { onAllNodesWithTag("inicio-ultimas-ventas").fetchSemanticsNodes().isNotEmpty() || onAllNodesWithTag("inicio-grafico").fetchSemanticsNodes().isNotEmpty() }
                    settle()
                    shot("inicio-" + (if (phone) "celular" else "pc") + if (dark) "-oscuro" else "")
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
