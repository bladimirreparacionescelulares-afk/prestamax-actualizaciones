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
}
