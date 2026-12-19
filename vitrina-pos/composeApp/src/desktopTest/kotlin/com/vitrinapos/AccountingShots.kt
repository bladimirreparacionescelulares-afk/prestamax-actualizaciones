package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.Accounting
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payables
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.Time
import com.vitrinapos.data.accountantSheets
import com.vitrinapos.data.accountingMonth
import com.vitrinapos.data.holdings
import com.vitrinapos.data.journal
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Contabilidad ligera: resumen del mes, gastos con categoría (sin contar dos veces) y el libro diario que cuadra. */
class AccountingShots {
    private fun setup(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            r.saveSettings(r.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", requireCash = true))
            r.saveUser(null, "Bladimir Rodríguez", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            val arroz = r.saveProduct(ProductDraft(null, "Arroz Selecto 5 lb", "", null, null, 20000, 24500, 200.0, 0.0, "und", true, true, null, ""))
            val aceite = r.saveProduct(ProductDraft(null, "Aceite Crisol 1 L", "", null, null, 21000, 28000, 100.0, 0.0, "und", true, true, null, ""))
            r.openCashSession(500000)
            r.recordSale(listOf(CartLine.of(r.productById(arroz)!!, 20.0), CartLine.of(r.productById(aceite)!!, 10.0)), null, 0, PaymentMethods.CASH, 770000, null)
            r.recordSale(listOf(CartLine.of(r.productById(arroz)!!, 6.0)), null, 0, PaymentMethods.CARD, 147000, null)
            // Compra de mercancía (no es gasto) pagada después en efectivo desde la caja.
            r.savePurchase(null, "Distribuidora del Cibao", "130000000", "B0100000234", Time.now(), listOf(PurchaseLine(arroz, 50.0, 20000)), 180000, PaymentMethods.CREDIT, "")
            val purchasePayable = r.db.payableQueries.openAll().executeAsList().first { it.kind == Payables.PURCHASE }
            r.payPayable(purchasePayable.id, 100000, PaymentMethods.CASH)
            // Gastos: de la caja (con y sin categoría), un gasto fijo por pagar y un retiro (no es gasto).
            r.cashMove(CashMoveType.EXPENSE, 685000, "Pago Edenorte", category = "Luz, agua e internet")
            r.cashMove(CashMoveType.EXPENSE, 150000, "Gasolina motor delivery")
            r.cashMove(CashMoveType.OUT, 200000, "Depósito al banco")
            r.savePayable(null, Payables.EXPENSE, null, "Inmobiliaria Duarte", "Alquiler local", "", 3500000, null, "", "")
            val rent = r.db.payableQueries.openAll().executeAsList().first { it.concept == "Alquiler local" }
            r.setExpenseCategory("payable", rent.id, "Alquiler")
        }
        return g
    }

    @Test
    fun resumenYDiario() = runBlocking {
        val g = setup("conta")
        val r = g.repo
        val now = Time.local(Time.now()).date
        val m = r.accountingMonth(now.year, now.monthNumber)
        val sales = r.db.saleQueries.selectBetween(0, Long.MAX_VALUE).executeAsList()
        assertEquals(sales.sumOf { it.total - it.tax }, m.sales)
        assertEquals(sales.sumOf { it.costTotal }, m.cost)
        // Gastos: Edenorte + gasolina + alquiler. No cuentan el retiro ni el pago de la compra desde la caja.
        assertEquals(listOf(150000L, 685000L, 3500000L), m.expenses.map { it.amount }.sorted())
        assertEquals(1, m.unclassified.size)
        assertEquals(m.gross - 4335000, m.profit)
        // Vitrina sugiere por lo que se escribió.
        assertEquals("Transporte", Accounting.suggest("Gasolina motor delivery", emptyList(), Accounting.categories(r.settings.value)))
        assertEquals("Luz, agua e internet", Accounting.suggest("Factura Edenorte diciembre", listOf("Pago Edenorte" to "Luz, agua e internet"), Accounting.categories(r.settings.value)))
        // El libro diario cuadra.
        val j = r.journal(now.year, now.monthNumber)
        assertTrue(j.isNotEmpty())
        assertEquals(j.sumOf { it.debit }, j.sumOf { it.credit })
        assertTrue(j.any { it.account == "Gasto: Alquiler" && it.debit == 3500000L })
        // Lo que tiene: inventario al costo y lo que debe.
        val h = r.holdings()
        assertEquals(1180000 - 100000 + 3500000L, h.payable)
        assertTrue(h.inventory > 0 && h.cash > 0)
        // El Excel para el contador se arma con todas las hojas.
        val sheets = r.accountantSheets(now.year, now.monthNumber, setOf("resumen", "ventas", "gastos", "diario", "cuentas", "caja", "inventario"))
        assertEquals(listOf("Resumen", "Ventas", "Por cobrar", "Por pagar", "TSS y DGII", "Caja", "Inventario", "Compras y gastos (606)", "Gastos del mes", "Libro diario"), sheets.map { it.first })
        assertTrue(Sheets.writeXlsx(sheets).size > 1000)
        // Clasificar el que faltaba.
        r.setExpenseCategory("cash", m.unclassified.first().id, "Transporte")
        assertEquals(0, r.accountingMonth(now.year, now.monthNumber).unclassified.size)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = setup("conta-shots")
        val shots = listOf<Triple<String, Pair<Int, Int>, () -> Unit>>(
            Triple("conta-resumen-pc", 1440 to 900) { com.vitrinapos.ui.screens.AccountingPreview.tab = 0 },
            Triple("conta-resumen-cel", 412 to 1500) { com.vitrinapos.ui.screens.AccountingPreview.tab = 0 },
            Triple("conta-gastos-cel", 412 to 1200) { com.vitrinapos.ui.screens.AccountingPreview.tab = 1 },
            Triple("conta-contador-pc", 1440 to 900) { com.vitrinapos.ui.screens.AccountingPreview.tab = 3 },
        )
        for ((name, size, pre) in shots) {
            pre()
            val (w, h) = size
            ImageComposeScene(w * 2, h * 2, Density(2f)) {
                App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first(); app.open(Screen.Accounting) }
            }.use { sc ->
                var t = 0L
                repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }
}
