package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Payables
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.Time
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Cuentas por pagar: compras a crédito, gastos fijos que se repiten, pagos por partes y la caja. */
class PayablesTest {
    private suspend fun graph(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("vitrina-$name").toString())
        val g = AppGraph(DesktopPlatform())
        g.repo.saveSettings(g.repo.settings.value.copy(businessName = "Celulares RD"))
        g.repo.openCashSession(1_000_000)
        return g
    }

    @Test
    fun compraACreditoYPagos(): Unit = runBlocking {
        val g = graph("pagar")
        val repo = g.repo
        val pid = repo.saveProduct(ProductDraft(null, "Cargador 20W", "CRG-20", null, null, 40_000, 95_000, 0.0, 1.0, "und", true, true, null, ""))
        val day = Time.startOfDay()
        // Compra a crédito a 30 días: queda en cuentas por pagar.
        val buy = repo.savePurchase(null, "Distribuidora Caribe", "", "B0100000231", day, listOf(PurchaseLine(pid, 50.0, 40_000)), 360_000, PaymentMethods.CREDIT, "",
            dueAt = Time.addDays(day, 30) + 86_399_000L)
        val p = withTimeout(5_000) { repo.openPayables.first { it.isNotEmpty() } }.single()
        assertEquals(Payables.PURCHASE, p.kind); assertEquals(2_360_000L, p.amount); assertEquals(buy, p.purchaseId)
        assertEquals("Distribuidora Caribe", p.supplierName)
        // Una compra de contado no.
        repo.savePurchase(null, "Otro", "", "", day, listOf(PurchaseLine(pid, 1.0, 40_000)), 0, "Contado", "")
        // Pago parcial en efectivo: sale de la caja.
        val cash = withTimeout(5_000) { repo.openCash.first { it != null } }!!
        repo.payPayable(p.id, 1_000_000, PaymentMethods.CASH, "Abono")
        assertEquals(0L, repo.cashSummary(cash).expected)
        assertEquals(1_360_000L, repo.payable(p.id)!!.balance)
        assertFailsWith<IllegalStateException> { repo.payPayable(p.id, 2_000_000, PaymentMethods.TRANSFER) }
        // No se anula la compra con pagos.
        assertFailsWith<IllegalStateException> { repo.voidPurchase(buy, "Error") }
        // Anular el pago devuelve el saldo y el efectivo.
        val pay = repo.payablePayments(p.id).single()
        repo.voidPayablePayment(pay.id, "Se equivocó")
        assertEquals(2_360_000L, repo.payable(p.id)!!.balance)
        assertEquals(1_000_000L, repo.cashSummary(cash).expected)
        // El resto por transferencia: queda pagada.
        repo.payPayable(p.id, 2_360_000, PaymentMethods.TRANSFER)
        assertEquals(Payables.PAID, repo.payable(p.id)!!.status)
        assertTrue(repo.paidPayables(day).any { it.id == p.id })
        repo.close()
    }

    @Test
    fun gastoFijoMensual(): Unit = runBlocking {
        val g = graph("gasto")
        val repo = g.repo
        val due = Time.addDays(Time.startOfDay(), 5) + 86_399_000L
        val id = repo.savePayable(null, Payables.EXPENSE, null, "Edesur", "Luz", "", 680_000, due, Payables.MONTHLY, "")
        // Vencida no está; esta semana sí.
        val s = repo.payablesSummary(listOf(repo.payable(id)!!))
        assertEquals(0L, s.overdue); assertEquals(680_000L, s.week)
        repo.payPayable(id, 680_000, PaymentMethods.TRANSFER)
        // Al pagarla queda la del mes siguiente.
        val next = withTimeout(5_000) { repo.openPayables.first { l -> l.any { it.id != id } } }.single()
        assertEquals("Luz", next.concept); assertEquals(Payables.MONTHLY, next.recurring)
        assertEquals(Payables.nextMonth(due), next.dueAt)
        // Una cuenta sin pagos se anula; con monto cambiado se guarda.
        val other = repo.savePayable(null, Payables.OTHER, null, "", "Préstamo de Juan", "", 500_000, null, "", "")
        repo.savePayable(other, Payables.OTHER, null, "", "Préstamo de Juan", "", 450_000, null, "", "Rebajó")
        assertEquals(450_000L, repo.payable(other)!!.balance)
        repo.voidPayable(other, "Ya se pagó por fuera")
        assertEquals(Payables.VOID, repo.payable(other)!!.status)
        assertEquals("05-01", Time.local(Payables.nextMonth(Time.startOfDay(kotlinx.datetime.LocalDate(2027, 4, 1)))).date.let { "%02d-%02d".format(it.monthNumber, it.dayOfMonth) })
        assertEquals(28, Time.local(Payables.nextMonth(Time.startOfDay(kotlinx.datetime.LocalDate(2027, 1, 31)))).date.dayOfMonth)
        assertEquals(Time.startOfDay(kotlinx.datetime.LocalDate(2026, 12, 5)) + 86_399_000L, Payables.parseEcfDate("05-12-2026"))
        repo.close()
    }
}
