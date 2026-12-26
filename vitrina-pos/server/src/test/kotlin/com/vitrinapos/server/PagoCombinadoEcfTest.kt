package com.vitrinapos.server

import com.vitrinapos.data.Banks
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Op
import com.vitrinapos.data.PayPart
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Pago combinado en el e-CF: cada forma con su monto en TablaFormasPago, válido contra el XSD de la DGII; una sola forma, igual que antes. */
class PagoCombinadoEcfTest {
    private val pw = "clave-de-prueba".toCharArray()

    private fun p12(): ByteArray {
        val f = File(Files.createTempDirectory("c").toFile(), "c.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname",
            "CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO", "-validity", "365", "-storetype", "PKCS12",
            "-keystore", f.path, "-storepass", String(pw), "-keypass", String(pw)).redirectErrorStream(true).start()
        p.inputStream.readBytes(); check(p.waitFor() == 0)
        return f.readBytes()
    }

    private suspend fun repo(): Repository {
        val r = Repository(ServerPlatform(Files.createTempDirectory("combinado").toFile(), Secure.bytes(32)))
        r.saveSettings(r.currentSettings().copy(fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "MI TIENDA SRL",
            fiscalAddress = "Av. Principal #24", taxRate = 18.0, pricesIncludeTax = true))
        r.fiscal.installCertificate(p12(), pw)
        val exp = System.currentTimeMillis() + 300L * 86_400_000L
        r.saveFiscalRange(32, 1, 100, exp)
        r.saveFiscalRange(31, 1, 100, exp)
        r.openCashSession(0)
        return r
    }

    private fun Repository.xml(sale: Long) = db.fiscalQueries.docBySale(sale).executeAsList().single().xml
    private fun forms(xml: String) = Regex("<FormaDePago><FormaPago>(\\d)</FormaPago><MontoPago>([0-9.]+)</MontoPago></FormaDePago>").findAll(xml).map { it.groupValues[1] to it.groupValues[2] }.toList()
    private fun leaf(xml: String, tag: String) = Regex("<$tag>([^<]*)</$tag>").find(xml)?.groupValues?.get(1)

    /** El XML sin lo que cambia de un comprobante a otro (número, firma, hora de firma y código de seguridad). */
    private fun comparable(xml: String) = xml.replace(Regex("<Signature.*</Signature>", RegexOption.DOT_MATCHES_ALL), "")
        .replace(Regex("<eNCF>[^<]*</eNCF>"), "").replace(Regex("<FechaHoraFirma>[^<]*</FechaHoraFirma>"), "")

    @Test
    fun cadaFormaConSuMontoYUnaSolaFormaComoAntes(): Unit = runBlocking {
        val r = repo()
        val bank = r.saveBankAccount(null, Banks.BANK, "Banco Popular", Banks.CHECKING, "4521", 0, true, true)
        val p = r.productById(r.saveProduct(ProductDraft(null, "Bocina", "BOC", null, null, 100_000, 345_000, 50.0, 1.0, "und", true, true, null, "")))!!

        // Efectivo + transferencia: dos formas, en el orden en que se cobró.
        val mixed = r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 0, null,
            pays = listOf(PayPart(PaymentMethods.CASH, 150_000, received = 200_000), PayPart(PaymentMethods.TRANSFER, 195_000, accountId = bank)))
        val x1 = r.xml(mixed)
        assertEquals(listOf("1" to "1500.00", "2" to "1950.00"), forms(x1))
        assertEquals("1", leaf(x1, "TipoPago"))
        assertNull(DgiiSchemas.validate(x1), "cumple el XSD")

        // Con crédito (crédito fiscal E31): tipo de pago a crédito, su fecha límite y la parte a crédito como forma 4.
        val cid = r.applyLocal(Op.SaveClient(null, "Taller Méndez SRL", "", "", "131000001", "", "", creditLimit = 10_000_000)).jsonPrimitive.content.toLong()
        val credit = r.recordSale(listOf(CartLine.of(p)), r.clientById(cid), 0, PaymentMethods.CASH, 0, null,
            fiscal = com.vitrinapos.data.FiscalChoice(31, "131000001", "TALLER MENDEZ SRL"),
            pays = listOf(PayPart(PaymentMethods.CARD, 45_000), PayPart(PaymentMethods.CASH, 100_000), PayPart(PaymentMethods.CREDIT, 200_000)))
        val x2 = r.xml(credit)
        assertEquals(listOf("3" to "450.00", "1" to "1000.00", "4" to "2000.00"), forms(x2))
        assertEquals("2", leaf(x2, "TipoPago"))
        assertEquals(200_000, r.saleById(credit)!!.balance)
        assertNull(DgiiSchemas.validate(x2), "cumple el XSD")

        // Una sola forma: el XML es el mismo, con o sin la fila de la forma de pago.
        val a = r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 400_000, null)
        val b = r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 400_000, null, pays = listOf(PayPart(PaymentMethods.CASH, 345_000, received = 400_000)))
        assertEquals(listOf("1" to "3450.00"), forms(r.xml(a)))
        assertEquals(comparable(r.xml(a)), comparable(r.xml(b)))
        val t1 = r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.TRANSFER, 0, null)
        val t2 = r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.TRANSFER, 0, null, pays = listOf(PayPart(PaymentMethods.TRANSFER, 345_000, accountId = bank, ref = "77")))
        assertEquals(listOf("2" to "3450.00"), forms(r.xml(t2)))
        assertEquals(comparable(r.xml(t1)), comparable(r.xml(t2)))
        r.close()
    }
}
