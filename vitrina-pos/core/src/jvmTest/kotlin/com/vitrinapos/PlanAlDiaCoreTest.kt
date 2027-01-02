package com.vitrinapos

import com.vitrinapos.data.Repository
import com.vitrinapos.data.Time
import com.vitrinapos.net.CloudClient
import com.vitrinapos.net.Entitlements
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** El plan que llega con los cambios de la nube reemplaza al guardado y, si se acaba de pagar, sale "¡Pago recibido!". */
class PlanAlDiaCoreTest {
    private val day = 86_400_000L
    private fun ent(state: String, until: Long?, plan: String = "pro", modules: List<String> = listOf("ventas")) =
        Entitlements(plan, "Pro", state, until, modules, 3, 6, 2)

    @Test
    fun cuandoEsUnPagoRecibido() {
        val now = Time.now()
        val paid = ent("ACTIVE", now + 365 * day)
        assertTrue(CloudClient.paidJustNow(ent("READ_ONLY", now - 20 * day), paid, now), "vencido → al día")
        assertTrue(CloudClient.paidJustNow(ent("GRACE", now - 2 * day), paid, now), "días de gracia → al día")
        assertTrue(CloudClient.paidJustNow(ent("ACTIVE", now + 3 * day), paid, now), "a 3 días de vencer (con el aviso) → pagó")
        assertTrue(CloudClient.paidJustNow(ent("TRIAL", now + 2 * day), paid, now), "prueba por terminar → pagó")
        assertFalse(CloudClient.paidJustNow(ent("ACTIVE", now + 90 * day), paid, now), "lejos de vencer: no había aviso")
        assertFalse(CloudClient.paidJustNow(ent("READ_ONLY", now - 20 * day), ent("READ_ONLY", now - 20 * day, modules = listOf("ventas", "taller")), now), "sumar un módulo no es un pago")
        assertFalse(CloudClient.paidJustNow(ent("SUSPENDED", now + 30 * day), ent("ACTIVE", now + 30 * day), now), "reactivar no es un pago")
        assertFalse(CloudClient.paidJustNow(ent("READ_ONLY", now - 20 * day), ent("GRACE", now - 2 * day), now))
    }

    @Test
    fun suspendidoPorFaltaDePagoQueSePaga() {
        val now = Time.now()
        fun susp(reason: String) = ent("SUSPENDED", now - 20 * day).copy(suspendedReason = reason, suspendedSince = now - 5 * day)
        val paid = ent("ACTIVE", now + 365 * day)
        assertTrue(CloudClient.paidJustNow(susp("pago"), paid, now), "suspendido por falta de pago → pagó y se reactivó")
        assertFalse(CloudClient.paidJustNow(susp("otra"), paid, now), "por otra razón lo reactiva el panel, no un pago")
        assertFalse(CloudClient.paidJustNow(susp("pago"), ent("ACTIVE", now - 20 * day), now), "reactivado sin pagar (misma fecha)")
        // El plan guardado lleva la razón y la fecha (para verlo sin internet); un plan de un servidor de antes no las trae.
        val dir = Files.createTempDirectory("plan-suspendido").toFile()
        val repo = Repository(ServerLikePlatform(dir))
        val c = CloudClient(repo, "http://127.0.0.1:1", "eq_1", "s")
        try {
            c.notePlan(susp("pago"))
            assertEquals("pago", CloudClient(repo, "http://127.0.0.1:1", "eq_1", "s").let { o -> o.plan.value!!.suspendedReason.also { o.stop() } })
            c.notePlan(paid)
            assertTrue(c.paidReactivated)
            assertEquals(now + 365 * day, c.paidNotice.value)
            val old = com.vitrinapos.data.Op.json.decodeFromString(Entitlements.serializer(), """{"plan":"pro","planName":"Pro","state":"SUSPENDED","until":null,"modules":[],"maxDevices":1,"maxUsers":1}""")
            assertEquals("", old.suspendedReason)
            assertNull(old.suspendedSince)
        } finally { c.stop(); repo.close() }
    }

    @Test
    fun elPlanSePoneAlDiaSinReiniciar() {
        val dir = Files.createTempDirectory("plan-al-dia").toFile()
        val repo = Repository(ServerLikePlatform(dir))
        val now = Time.now()
        // La nube no está (nunca se llama): solo se le pasa el plan como lo mandarían los cambios.
        val c = CloudClient(repo, "http://127.0.0.1:1", "eq_1", "s")
        try {
            c.notePlan(ent("READ_ONLY", now - 20 * day))
            assertEquals("READ_ONLY", c.plan.value?.state)
            assertNull(c.paidNotice.value, "el primer plan que se conoce no es un pago")
            c.notePlan(ent("ACTIVE", now + 365 * day))
            assertEquals("ACTIVE", c.plan.value?.state)
            assertEquals(now + 365 * day, c.paidNotice.value, "aviso verde con la fecha pagada")
            assertTrue(repo.metaGet("cloud.plan")!!.contains("ACTIVE"), "queda guardado en el equipo")
            // El mismo plan otra vez no cambia nada; quitar el aviso lo quita.
            c.notePlan(ent("ACTIVE", now + 365 * day))
            c.dismissPaidNotice()
            assertNull(c.paidNotice.value)
            c.notePlan(null)
            assertEquals("ACTIVE", c.plan.value?.state, "un servidor de antes (sin plan en los cambios) no borra nada")
        } finally { c.stop(); repo.close() }
    }
}
