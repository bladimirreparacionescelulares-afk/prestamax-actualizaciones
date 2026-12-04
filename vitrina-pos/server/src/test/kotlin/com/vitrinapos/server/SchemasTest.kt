package com.vitrinapos.server

import com.vitrinapos.data.CertWizard
import com.vitrinapos.fiscal.Ecf
import com.vitrinapos.fiscal.EcfEmitter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SchemasTest {
    private val emitter = EcfEmitter("130000001", "LAVADERO EL BRILLO SRL", "El Brillo", "Av. Principal 10, Santo Domingo", "809-555-1234", "ventas@elbrillo.do")

    @Test
    fun losEnsayosCumplenLosEsquemas() {
        val now = 1_764_000_000_000L
        val errors = CertWizard.samples(emitter, 18.0, now).mapNotNull { d ->
            DgiiSchemas.validate(Ecf.xml(d, now))?.let { "E${d.type.code}: $it" }
        }
        assertEquals(emptyList(), errors)
        val d = CertWizard.samples(emitter, 18.0, now)[1]
        assertNull(DgiiSchemas.validate(Ecf.rfce(d, "ABC123")))
    }

    @Test
    fun detectaUnErrorDeEstructura() {
        val now = 1_764_000_000_000L
        val xml = Ecf.xml(CertWizard.samples(emitter, 18.0, now)[0], now).replace("<TipoIngresos>01</TipoIngresos>", "")
        assertNotNull(DgiiSchemas.validate(xml))
    }

    @Test
    fun revisionPreviaConEsquemas() {
        val s = com.vitrinapos.data.AppSettings().copy(fiscalRnc = "130000001", fiscalName = emitter.name, fiscalAddress = emitter.address, fiscalPhone = emitter.phone)
        val checks = CertWizard.reviewLocal(s, emitter, 1_764_000_000_000L, DgiiSchemas::validate)
        assertEquals(emptyList(), checks.filter { it.level != CertWizard.Level.OK }.map { it.title + ": " + it.detail })
    }

    @Test
    fun comprasGastosMenoresYNotaDeDebito() {
        val now = 1_764_000_000_000L
        val exp = now + 300L * 86_400_000L
        // E41: servicio con ITBIS retenido 100 % e ISR 10 %; un bien sin retenciones.
        val e41 = com.vitrinapos.fiscal.EcfDraft(
            type = com.vitrinapos.fiscal.EcfType.COMPRAS, encf = "E410000000001", emitter = emitter,
            buyer = com.vitrinapos.fiscal.EcfBuyer("00112345678", "JOSE RAMIREZ PEÑA"),
            lines = listOf(
                com.vitrinapos.fiscal.EcfLine("Reparación de tubería", "", 1.0, 500_000, true, service = true, itbisRet = 90_000, isrRet = 50_000),
                com.vitrinapos.fiscal.EcfLine("Tubos PVC", "", 6.0, 25_000, true, service = false),
            ),
            pricesIncludeTax = false, taxRate = 18.0, issuedAt = now, sequenceExpires = exp,
            payments = listOf(com.vitrinapos.fiscal.EcfPayment(1, 767_000)),
        )
        val x41 = Ecf.xml(e41, now)
        assertNull(DgiiSchemas.validate(x41), x41)
        kotlin.test.assertTrue("<TotalITBISRetenido>900.00</TotalITBISRetenido>" in x41 && "<TotalISRRetencion>500.00</TotalISRRetencion>" in x41)
        kotlin.test.assertTrue("<TipoIngresos>" !in x41)
        // E43: un gasto menor exento, sin comprador.
        val e43 = com.vitrinapos.fiscal.EcfDraft(
            type = com.vitrinapos.fiscal.EcfType.GASTOS_MENORES, encf = "E430000000001", emitter = emitter,
            lines = listOf(com.vitrinapos.fiscal.EcfLine("Parqueo", "", 1.0, 35_000, false, service = true)),
            pricesIncludeTax = true, taxRate = 18.0, issuedAt = now, sequenceExpires = exp, payments = listOf(com.vitrinapos.fiscal.EcfPayment(1, 35_000)),
        )
        val x43 = Ecf.xml(e43, now)
        assertNull(DgiiSchemas.validate(x43), x43)
        kotlin.test.assertTrue("<Comprador>" !in x43 && "<TablaFormasPago>" !in x43)
        // Nota de débito sobre una factura de consumo sin comprador.
        val e33 = com.vitrinapos.fiscal.EcfDraft(
            type = com.vitrinapos.fiscal.EcfType.NOTA_DEBITO, encf = "E330000000002", emitter = emitter,
            lines = listOf(com.vitrinapos.fiscal.EcfLine("Cargo por mora", "", 1.0, 11_800, true, service = true)),
            pricesIncludeTax = true, taxRate = 18.0, issuedAt = now, sequenceExpires = exp, payments = listOf(com.vitrinapos.fiscal.EcfPayment(1, 11_800)),
            reference = com.vitrinapos.fiscal.EcfReference("E320000000009", now - 86_400_000L, 3, "Cargo por mora"),
        )
        val x33 = Ecf.xml(e33, now)
        assertNull(DgiiSchemas.validate(x33), x33)
    }
}
