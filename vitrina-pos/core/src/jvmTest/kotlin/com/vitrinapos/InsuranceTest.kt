package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Insurance
import com.vitrinapos.data.InsuranceGloss
import com.vitrinapos.data.InsuranceStatus
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.SaleInsurance
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Farmacia (1.72): venta con seguro, la caja cuadra con el copago, reclamación, pago con glosas y anulación. */
class InsuranceTest {
    private fun repo() = Repository(ServerLikePlatform(Files.createTempDirectory("farmacia").toFile()))
    private fun med(name: String, code: String, price: Long, taxable: Boolean) =
        ProductDraft(null, name, code, null, null, price / 2, price, 50.0, 1.0, "und", taxable, true, null, "")

    @Test
    fun sugerenciaSoloDeLosMedicamentos() {
        val lines = listOf(
            CartLine(1, "Losartán", "", 1.0, 65000, 0, false, null, true), CartLine(2, "Metformina", "", 1.0, 42000, 0, false, null, true),
            CartLine(3, "Crema", "", 1.0, 38000, 0, true, null, true),
        )
        assertEquals(74900, Insurance.suggested(lines, 0, 70))
        assertEquals(107000, Insurance.medicines(lines, 0))
        assertEquals("HU", Insurance.initials("ARS Humano"))
        assertEquals("SE", Insurance.initials("SENASA"))
    }

    @Test
    fun ventaConSeguroReclamacionYPago(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(100000)
        val humano = r.saveInsurer(null, "ARS Humano", "101-00000-0", 70, 45, "FAR-1", "", requireRx = true, active = true)
        assertFailsWith<RuleException> { r.saveInsurer(null, "ars humano", "", 70, 45, "", "", true, true) }
        val los = r.productById(r.saveProduct(med("Losartán 50 mg", "LOS-50", 65000, false)))!!
        val met = r.productById(r.saveProduct(med("Metformina 850", "MET-85", 42000, false)))!!
        val crema = r.productById(r.saveProduct(med("Crema hidratante", "CRE-1", 38000, true)))!!
        val cart = listOf(CartLine.of(los, 1.0), CartLine.of(met, 1.0), CartLine.of(crema, 1.0))
        val ins = SaleInsurance(humano, "ARS Humano", "00145-88213-01", "A-7845123", 74900, rx = true, doctor = "Dr. Pérez")

        // Sin receta no deja; con una autorización repetida tampoco.
        assertFailsWith<RuleException> { r.recordSale(cart, null, 0, PaymentMethods.CASH, 100000, null, insurance = ins.copy(rx = false)) }
        val saleId = r.recordSale(cart, null, 0, PaymentMethods.CASH, 100000, null, insurance = ins)
        val sale = r.saleById(saleId)!!
        assertEquals(145000, sale.total)
        assertEquals(74900, sale.insured)
        assertEquals(29900, sale.changeDue, "devuelta sobre el copago: 1,000 − 701")
        assertFailsWith<RuleException> { r.recordSale(cart, null, 0, PaymentMethods.CASH, 100000, null, insurance = ins.copy(authCode = " a-7845123 ")) }
        // No se combina con crédito.
        assertFailsWith<RuleException> { r.recordSale(cart, null, 0, PaymentMethods.CREDIT, 0, null, insurance = ins.copy(authCode = "B-1")) }

        // La caja espera solo el copago en efectivo.
        val session = r.openCash.value ?: r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        assertEquals(100000 + 70100, r.expectedCash(session))

        // Otra venta con tarjeta y la ARS cubre todo lo de ella.
        val s2 = r.recordSale(listOf(CartLine.of(los, 2.0)), null, 0, PaymentMethods.CARD, 0, null, insurance = ins.copy(authCode = "A-2", covered = 91000))
        assertEquals(39000, r.saleById(s2)!!.received)
        assertEquals(100000 + 70100, r.expectedCash(session), "lo de tarjeta no entra al efectivo")
        val auth = r.insuranceForSale(saleId)!!
        assertEquals(InsuranceStatus.OPEN, auth.status)
        assertEquals(70100, auth.copay)

        // Reclamación del período: las dos autorizaciones.
        val now = System.currentTimeMillis()
        val claimId = r.createInsuranceClaim(humano, now - 86_400_000, now + 1)
        val claim = r.claimById(claimId)!!
        assertEquals(165900, claim.total)
        assertEquals(2, claim.count.toInt())
        assertEquals(InsuranceStatus.CLAIMED, r.insuranceForSale(saleId)!!.status)
        // Ya reclamada, la venta no se anula sin deshacer la reclamación.
        assertFailsWith<RuleException> { r.voidSale(saleId, "error") }
        assertFailsWith<RuleException> { r.createInsuranceClaim(humano, now - 86_400_000, now + 1) }

        // Pago con una glosa: no puede pasar de lo reclamado.
        val a2 = r.insuranceForSale(s2)!!
        assertFailsWith<RuleException> { r.payInsuranceClaim(claimId, 165900, "Transferencia", listOf(InsuranceGloss(a2.id, 100, "Receta vencida"))) }
        r.payInsuranceClaim(claimId, 100000, "Transferencia", listOf(InsuranceGloss(a2.id, 11800, "Receta vencida")))
        assertEquals(InsuranceStatus.CLAIMED, r.claimById(claimId)!!.status, "falta el resto")
        r.payInsuranceClaim(claimId, 54100, "Transferencia", emptyList())
        val paid = r.claimById(claimId)!!
        assertEquals(InsuranceStatus.PAID, paid.status)
        assertEquals(154100, paid.paid)
        assertEquals(11800, paid.gloss)
        assertEquals("Receta vencida", r.insuranceForSale(s2)!!.glossReason)
        assertEquals(InsuranceStatus.PAID, r.insuranceForSale(saleId)!!.status)
        assertFailsWith<RuleException> { r.voidInsuranceClaim(claimId) }

        // Una venta con seguro sin reclamar sí se anula, y su autorización queda anulada (se puede volver a usar).
        val s3 = r.recordSale(listOf(CartLine.of(met, 1.0)), null, 0, PaymentMethods.CASH, 20000, null, insurance = ins.copy(authCode = "A-3", covered = 29400))
        r.voidSale(s3, "Se equivocó de ARS")
        assertEquals(InsuranceStatus.VOID, r.insuranceForSale(s3)!!.status)
        r.recordSale(listOf(CartLine.of(met, 1.0)), null, 0, PaymentMethods.CASH, 20000, null, insurance = ins.copy(authCode = "A-3", covered = 29400))

        // Deshacer una reclamación sin pagos devuelve sus ventas a "por reclamar".
        val c2 = r.createInsuranceClaim(humano, now - 86_400_000, System.currentTimeMillis() + 1)
        r.voidInsuranceClaim(c2)
        assertTrue(r.db.insuranceQueries.authsAll().executeAsList().any { it.authCode == "A-3" && it.status == InsuranceStatus.OPEN })
    }
}
