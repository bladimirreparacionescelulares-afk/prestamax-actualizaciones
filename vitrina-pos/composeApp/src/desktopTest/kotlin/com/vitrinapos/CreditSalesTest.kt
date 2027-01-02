package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CreditStatus
import com.vitrinapos.data.FiscalChoice
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.SampleData
import com.vitrinapos.data.Time
import com.vitrinapos.data.mainEcf
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Ventas a crédito: límite del cliente, abono inicial, abonos con recibo, caja, devoluciones, anulaciones y e-CF a crédito. */
class CreditSalesTest {
    private suspend fun graph(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("vitrina-$name").toString())
        val g = AppGraph(DesktopPlatform())
        SampleData.load(g.repo)
        g.repo.openCashSession(100_000)
        return g
    }

    private suspend fun AppGraph.client(limit: Long): com.vitrinapos.db.Client {
        val id = repo.saveClient(null, "Juan Pérez", "809-555-0101", "", "", "", "")
        val c = repo.db.clientQueries.selectById(id).executeAsOne()
        if (limit > 0) repo.setCreditLimit(c, limit)
        return repo.db.clientQueries.selectById(id).executeAsOne()
    }

    private suspend fun AppGraph.sellCredit(c: com.vitrinapos.db.Client?, qty: Double = 1.0, down: Long = 0, downMethod: String = PaymentMethods.CASH, fiscal: FiscalChoice? = null): Long {
        val p = repo.db.productQueries.selectActive().executeAsList().first { it.code == "CBL-001" }
        return repo.recordSale(listOf(CartLine.of(p, qty)), c, 0, PaymentMethods.CREDIT, down, null, fiscal,
            dueAt = Time.now() + 30 * 86_400_000L, downMethod = downMethod)
    }

    @Test
    fun ventaACreditoYAbonos(): Unit = runBlocking {
        val g = graph("credito")
        val repo = g.repo
        val price = repo.db.productQueries.selectActive().executeAsList().first { it.code == "CBL-001" }.price
        // Sin cliente o sin límite, no.
        assertFailsWith<IllegalStateException> { g.sellCredit(null) }
        val sinCredito = g.client(0)
        assertFailsWith<IllegalStateException> { g.sellCredit(sinCredito) }

        val c = g.client(price * 3)
        val cash0 = repo.expectedCash(repo.db.cashSessionQueries.selectOpen(repo.deviceId).executeAsOne())
        // Venta 1: con abono inicial en efectivo.
        val s1 = g.sellCredit(c, 1.0, down = price / 4)
        val sale1 = repo.saleById(s1)!!
        assertEquals(PaymentMethods.CREDIT, sale1.paymentMethod)
        assertEquals(price - price / 4, sale1.balance)
        assertTrue(sale1.dueAt!! > Time.now())
        assertEquals(listOf("Abono inicial"), repo.paymentsOfSale(s1).map { it.note })
        // Venta 2.
        val s2 = g.sellCredit(c, 1.0)
        assertEquals(price * 2 - price / 4, repo.clientBalance(c.id))
        // Pasa el límite: no.
        val e = assertFailsWith<IllegalStateException> { g.sellCredit(c, 2.0) }
        assertTrue(e.message!!.contains("límite"), e.message)

        // Abono que cubre la venta 1 y parte de la 2 (de la más vieja a la más nueva), con un solo recibo.
        val pay = price - price / 4 + 1000
        val n = repo.receiveCreditPayment(c.id, null, pay, PaymentMethods.CASH)
        val rows = repo.creditReceipt(n)
        assertEquals(listOf(s1, s2), rows.map { it.saleId })
        assertEquals(0L, repo.saleById(s1)!!.balance)
        assertEquals(price - 1000, repo.saleById(s2)!!.balance)
        // La caja cuenta el abono inicial y el abono en efectivo.
        val session = repo.db.cashSessionQueries.selectOpen(repo.deviceId).executeAsOne()
        assertEquals(cash0 + price / 4 + pay, repo.expectedCash(session))
        val sm = repo.cashSummary(session)
        assertEquals(price * 2, sm.creditSales)
        assertEquals(price / 4 + pay, sm.collected)
        // No se abona más de lo que debe.
        assertFailsWith<IllegalStateException> { repo.receiveCreditPayment(c.id, null, price * 5, PaymentMethods.CASH) }
        // El recibo se puede imprimir.
        val t = com.vitrinapos.print.Ticket.forCreditPayment(repo.settings.value, rows, c.name, mapOf(s1 to 1L, s2 to 2L), repo.clientBalance(c.id), repo.clientBalance(c.id) + pay).preview()
        assertTrue(t.contains("RECIBO DE ABONO") && t.contains("Saldo pendiente"), t)

        // Anular el recibo: lo abonado vuelve a deberse y sale de lo esperado en caja.
        repo.voidCreditPayment(n, "Se registró dos veces")
        assertEquals(price - price / 4, repo.saleById(s1)!!.balance)
        assertEquals(price, repo.saleById(s2)!!.balance)
        assertTrue(repo.creditReceipt(n).all { it.status == CreditStatus.VOID })
        assertEquals(cash0 + price / 4, repo.expectedCash(session))

        // Devolución de la venta 2 (aún debida completa): baja la deuda, no sale efectivo.
        val item = repo.saleItems(s2).single()
        repo.returnSale(s2, listOf(ReturnLine(item.id, 1.0, true)), "No le sirvió", PaymentMethods.CASH)
        assertEquals(0L, repo.saleById(s2)!!.balance)
        assertEquals(cash0 + price / 4, repo.expectedCash(session), "no sale efectivo por lo que aún no pagaba")

        // Anular la venta 1: ya no debe nada y su abono inicial queda anulado.
        repo.voidSale(s1, "Error")
        assertEquals(0L, repo.clientBalance(c.id))
        assertTrue(repo.paymentsOfSale(s1).all { it.status == CreditStatus.VOID })
        assertEquals(cash0, repo.expectedCash(session))
        repo.close()
    }

    @Test
    fun clienteConDeudaNoSeBorra(): Unit = runBlocking {
        val g = graph("borrar")
        val c = g.client(10_000_000)
        g.sellCredit(c)
        assertFailsWith<IllegalStateException> { g.repo.deleteClient(c.id) }
        assertTrue(g.repo.receivables().single().balance > 0)
        g.repo.close()
    }

    @Test
    fun ecfAcredito(): Unit = runBlocking {
        val g = graph("credito-ecf")
        val repo = g.repo
        val pw = "clave-de-prueba".toCharArray()
        val f = File(Files.createTempDirectory("c").toFile(), "c.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname",
            "CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO", "-validity", "365", "-storetype", "PKCS12",
            "-keystore", f.path, "-storepass", String(pw), "-keypass", String(pw)).redirectErrorStream(true).start()
        p.inputStream.readBytes(); check(p.waitFor() == 0)
        repo.saveSettings(repo.settings.value.copy(fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "MI TIENDA SRL",
            fiscalAddress = "Av. Principal #24", taxRate = 18.0, pricesIncludeTax = true))
        repo.fiscal.installCertificate(f.readBytes(), pw)
        val exp = System.currentTimeMillis() + 300L * 86_400_000L
        repo.saveFiscalRange(31, 1, 100, exp); repo.saveFiscalRange(32, 1, 100, exp)
        val c = g.client(10_000_000)
        val s = g.sellCredit(c, 1.0, down = 50_00, downMethod = PaymentMethods.TRANSFER, fiscal = FiscalChoice(31, "131880600", "CLIENTE SRL"))
        val xml = repo.ecfForSale(s).mainEcf()!!.xml
        EcfTest.validate("ecf31.xsd", xml)
        assertTrue(xml.contains("<TipoPago>2</TipoPago>"), "a crédito")
        assertTrue(xml.contains("<FechaLimitePago>"))
        assertTrue(xml.contains("<FormaPago>2</FormaPago><MontoPago>50.00</MontoPago>"), "el abono inicial por transferencia")
        assertTrue(xml.contains("<FormaPago>4</FormaPago>"), "el resto, venta a crédito")
        repo.close()
    }
}
