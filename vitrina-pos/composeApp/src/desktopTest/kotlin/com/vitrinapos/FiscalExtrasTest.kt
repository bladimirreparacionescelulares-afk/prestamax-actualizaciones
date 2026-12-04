package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payables
import com.vitrinapos.data.PurchaseEcfLine
import com.vitrinapos.data.SampleData
import com.vitrinapos.fiscal.XmlSigner
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Comprobante de compras (E41) con retenciones, gasto menor (E43) desde la caja y nota de débito (E33). */
class FiscalExtrasTest {
    private val pw = "clave-de-prueba".toCharArray()
    private val p12: ByteArray by lazy {
        val f = File(Files.createTempDirectory("c").toFile(), "c.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname",
            "CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO", "-validity", "365", "-storetype", "PKCS12",
            "-keystore", f.path, "-storepass", String(pw), "-keypass", String(pw)).redirectErrorStream(true).start()
        p.inputStream.readBytes(); check(p.waitFor() == 0)
        f.readBytes()
    }

    @Test
    fun comprasGastosYNotaDeDebito(): Unit = runBlocking {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("extras").toString())
        val g = AppGraph(DesktopPlatform())
        val repo = g.repo
        SampleData.load(repo)
        repo.saveSettings(repo.settings.value.copy(fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "MI TIENDA SRL", fiscalAddress = "Av. Principal #24",
            fiscalPhone = "809-555-0100", taxRate = 18.0, pricesIncludeTax = true, fiscalBlockSize = 20))
        repo.fiscal.installCertificate(p12, pw)
        val exp = System.currentTimeMillis() + 300L * 86_400_000L
        for (t in listOf(31, 32, 33, 41, 43)) repo.saveFiscalRange(t, 1, 100, exp)
        repo.openCashSession(1_000_000)

        // E41: un servicio (retiene ITBIS 100 % e ISR 10 %) y unos materiales; se paga en efectivo.
        val encf = repo.issuePurchaseEcf(null, "José Ramírez Peña", "001-1234567-8",
            listOf(PurchaseEcfLine("Reparación de tubería", 1.0, 500_000, service = true), PurchaseEcfLine("Tubos PVC", 6.0, 25_000, service = false)), 100, 10, PaymentMethods.CASH)
        assertEquals("E410000000001", encf)
        val d41 = repo.db.fiscalQueries.recentDocs(50).executeAsList().single { it.encf == encf }
        EcfTest.validate("ecf41.xsd", d41.xml)
        assertTrue(XmlSigner.verify(d41.xml))
        assertEquals(767_000, d41.total)
        assertTrue("<TotalITBISRetenido>900.00</TotalITBISRetenido>" in d41.xml && "<TotalISRRetencion>500.00</TotalISRRetencion>" in d41.xml)
        val payables = repo.db.payableQueries.open().executeAsList() + repo.db.payableQueries.paidSince(0).executeAsList()
        val toSupplier = payables.single { it.docNumber == encf && it.supplierName == "José Ramírez Peña" }
        assertEquals(627_000, toSupplier.amount)
        assertEquals(Payables.PAID, toSupplier.status)
        val toDgii = payables.single { it.docNumber == encf && it.supplierName == "DGII" }
        assertEquals(140_000, toDgii.amount)
        assertEquals(Payables.OPEN, toDgii.status)
        // Sin cédula válida no se emite.
        assertFailsWith<Exception> { repo.issuePurchaseEcf(null, "Sin cédula", "123", listOf(PurchaseEcfLine("X", 1.0, 1000, true)), 100, 10, "") }

        // E43: gasto de caja con su comprobante.
        val e43 = repo.cashMove(CashMoveType.EXPENSE, 35_000, "Parqueo", ecf43 = true)
        assertEquals("E430000000001", e43)
        val d43 = repo.db.fiscalQueries.recentDocs(50).executeAsList().single { it.encf == e43 }
        EcfTest.validate("ecf43.xsd", d43.xml)
        assertEquals("Parqueo", d43.buyerName)
        // Un gasto sin E43 sigue igual que antes.
        assertEquals(null, repo.cashMove(CashMoveType.EXPENSE, 10_000, "Agua"))

        // E33: nota de débito sobre una venta facturada; el efectivo entra a la caja.
        val cable = repo.db.productQueries.selectActive().executeAsList().first { it.code == "CBL-001" }
        val sale = repo.recordSale(listOf(CartLine.of(cable, 1.0)), null, 0, PaymentMethods.CASH, 100000, null)
        val e33 = repo.issueDebitNote(sale, "Cargo por envío", 11_800, true, PaymentMethods.CASH)
        assertEquals("E330000000001", e33)
        val d33 = repo.ecfForSale(sale).single { it.type == 33L }
        EcfTest.validate("ecf33.xsd", d33.xml)
        assertTrue("<NCFModificado>E320000000001</NCFModificado>" in d33.xml)
        val moves = repo.db.cashSessionQueries.movesBySession(repo.db.cashSessionQueries.selectOpen(repo.deviceId).executeAsOne().id).executeAsList()
        assertTrue(moves.any { it.type == CashMoveType.IN && it.amount == 11_800L && it.note.startsWith("Nota de débito E330000000001") })
        g.repo.close()
    }
}
