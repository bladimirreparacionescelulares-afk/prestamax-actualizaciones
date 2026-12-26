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
import androidx.compose.ui.use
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
        // Reportes para la DGII: el 606 del mes con la compra, el gasto fijo, el E41 y el E43.
        val prod = repo.db.productQueries.selectActive().executeAsList().first()
        repo.savePurchase(null, "Distribuidora Caribe", "131880681", "B0100004521", System.currentTimeMillis(),
            listOf(com.vitrinapos.data.PurchaseLine(prod.id, 10.0, 4_500)), 8_100, PaymentMethods.CASH, "")
        repo.savePayable(null, Payables.EXPENSE, null, "EDESUR", "Luz", "B0100877120", 482_000, null, "", "")
        val now = java.time.LocalDate.now(com.vitrinapos.fiscal.Ecf.zone)
        var month = repo.dgiiMonth(now.year, now.monthValue)
        val bySrc = month.rows.groupBy { it.source }
        assertEquals(1, bySrc[com.vitrinapos.data.Dgii606.PURCHASE]?.size)
        assertEquals(1, bySrc[com.vitrinapos.data.Dgii606.E41]?.size)
        assertEquals(1, bySrc[com.vitrinapos.data.Dgii606.E43]?.size)
        val fixed = bySrc[com.vitrinapos.data.Dgii606.PAYABLE]!!.single()
        assertTrue(fixed.itbisUnknown && fixed.type.isBlank())
        val e41row = bySrc[com.vitrinapos.data.Dgii606.E41]!!.single()
        assertEquals(90_000, e41row.itbisRet); assertEquals(50_000, e41row.isrRet)
        assertEquals(500_000, e41row.services); assertEquals(150_000, e41row.goods)
        assertEquals("09", bySrc[com.vitrinapos.data.Dgii606.PURCHASE]!!.single().type)
        // El negocio elige el tipo y escribe el ITBIS: queda listo, y el tipo se recuerda para ese suplidor.
        repo.setDgii606Type(fixed, "02")
        repo.setDgii606Itbis(fixed, 0)
        assertEquals("Falta el RNC o la cédula del suplidor", repo.dgiiMonth(now.year, now.monthValue).rows.first { it.key == fixed.key }.problem)
        repo.setDgii606Rnc(fixed, "101821256")
        month = repo.dgiiMonth(now.year, now.monthValue)
        assertEquals(0, month.pending, month.rows.filter { it.problem != null }.toString())
        assertTrue("k:${fixed.key}" in repo.currentSettings().dgii606)
        assertEquals(140_000, month.itbisRetained + month.isrRetained)
        // El TXT: encabezado, 23 campos por línea, separados por "|", CRLF y sin salto al final.
        val txt = com.vitrinapos.data.Dgii606.txt("101010632", "202612", month.rows)
        val lines = txt.split("\r\n")
        assertEquals("606|101010632|202612|${month.rows.size}", lines[0])
        assertTrue(lines.drop(1).all { it.split('|').size == 23 }, txt)
        assertTrue(!txt.endsWith("\n"))
        val l41 = lines.first { "|E410000000001|" in it }.split('|')
        assertEquals(listOf("00112345678", "2", "02", "E410000000001"), l41.take(4))
        assertEquals("5000.00", l41[7]); assertEquals("1500.00", l41[8]); assertEquals("6500.00", l41[9])
        assertEquals("900.00", l41[11]); assertEquals("02", l41[16]); assertEquals("500.00", l41[17]); assertEquals("01", l41[22])
        // Capturas de las pantallas (solo con -Dscreenshots).
        System.getProperty("screenshots")?.let { path ->
            val dir = File(path).apply { mkdirs() }
            repo.saveSettings(repo.currentSettings().copy(onboarded = true, businessName = "Mi Tienda", currencySymbol = "RD$"))
            if (repo.db.appUserQueries.selectAll().executeAsList().isEmpty()) repo.saveUser(null, "Bladimir", "2468", com.vitrinapos.data.Roles.ADMIN, true)
            // Una factura de suplidor sin tipo todavía, para ver "Elegir tipo".
            repo.savePurchase(null, "Ferretería Ochoa", "101010672", "B0100000077", System.currentTimeMillis(), listOf(com.vitrinapos.data.PurchaseLine(prod.id, 2.0, 1_600)), 576, PaymentMethods.CARD, "")
            repo.setDgii606Type(repo.dgiiMonth(now.year, now.monthValue).rows.first { it.ncf == "B0100000077" }, "02")
            repo.savePayable(null, Payables.EXPENSE, null, "Inversiones del Sol", "Alquiler del local", "B0100000312", 2_500_000, null, "", "")
            for ((name, size, screen) in listOf(
                Triple("dgii-reportes-pc", 1360 to 900, Screen.DgiiReports),
                Triple("dgii-reportes-cel", 412 to 1500, Screen.DgiiReports),
                Triple("dgii-606-pc", 1440 to 800, Screen.Dgii606(now.year, now.monthValue)),
                Triple("dgii-606-cel", 412 to 1100, Screen.Dgii606(now.year, now.monthValue)),
            )) {
                val (w, h) = size
                androidx.compose.ui.ImageComposeScene(w * 2, h * 2, androidx.compose.ui.unit.Density(2f)) {
                    App(g) { app -> repo.db.appUserQueries.selectAll().executeAsList().firstOrNull()?.let { app.repo.currentUser.value = it }; app.selectTab(Screen.Reports); app.open(screen) }
                }.use { sc ->
                    var t = 0L
                    repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                    File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
                }
            }
        }
        g.repo.close()
    }
}
