package com.vitrinapos

import com.vitrinapos.data.Condition
import com.vitrinapos.data.Eta
import com.vitrinapos.data.Hint
import com.vitrinapos.data.Imei
import com.vitrinapos.data.Names
import com.vitrinapos.data.Phones
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairDue
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.repairBalance
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Recibir equipo y la ficha de la orden: teléfono, IMEI, "Llega con daño", lo que debe pagar y la entrega estimada. */
class TallerRecibirCoreTest {

    @Test
    fun telefonoSeVeConGuionesYSeRevisa() {
        assertEquals("809", Phones.format("809"))
        assertEquals("809-5", Phones.format("8095"))
        assertEquals("809-555", Phones.format("809555"))
        assertEquals("809-555-1", Phones.format("8095551"))
        assertEquals("809-555-1234", Phones.format("8095551234"))
        // Más de 10 números (con el código del país o de otro país): como está.
        assertEquals("18095551234", Phones.format("18095551234"))
        // Para mostrar uno guardado de antes (con guiones, espacios o el 1 delante).
        assertEquals("809-555-0101", Phones.display("809-555-0101"))
        assertEquals("809-555-0101", Phones.display("+1 (809) 555 0101"))
        assertEquals("809 55", Phones.display("809 55"))
        assertEquals("8095550101", Phones.local("1-809-555-0101"))
        assertTrue(Phones.valid("809-555-0101"))
        assertFalse(Phones.valid("80955501"))

        assertEquals(Hint(Hint.Tone.ERROR, "Faltan 2 números (son 10)"), Phones.hint("80955512"))
        assertEquals(Hint(Hint.Tone.ERROR, "Falta 1 número (son 10)"), Phones.hint("809555123"))
        assertEquals(Hint(Hint.Tone.OK, "✓ Le llegará el WhatsApp y el enlace del estado"), Phones.hint("8095551234"))
        assertEquals(Hint(Hint.Tone.OK, "✓ Le llegará el WhatsApp"), Phones.hint("8095551234", withLink = false))
        assertEquals(Hint.Tone.OK, Phones.hint("18095551234").tone)
        assertEquals(Hint(Hint.Tone.ERROR, "Sobran 2 números (son 10)"), Phones.hint("809555123456"))
        val empty = Phones.hint("")
        assertEquals(Hint.Tone.NOTE, empty.tone)
        assertEquals("Sin teléfono no se le puede avisar por WhatsApp cuando esté listo. Puedes seguir sin él.", empty.text)
    }

    @Test
    fun nombreConMayusculas() {
        assertEquals("Andrés Nuñez", Names.capitalize("andrés nuñez"))
        assertEquals("A", Names.capitalize("a"))
        assertEquals("María de los Ángeles", Names.capitalize("maría de los ángeles"))
        // Mientras se escribe "de", la última palabra sale con mayúscula hasta que se termina.
        assertEquals("María De", Names.capitalize("maría de"))
        assertEquals("María de ", Names.capitalize("maría De "))
        // Lo que ya tiene mayúsculas no se toca.
        assertEquals("José McDonald", Names.capitalize("José McDonald"))
        assertEquals("De la Cruz", Names.capitalize("de la Cruz"))
    }

    @Test
    fun imeiConLuhn() {
        // IMEI reales (dígito de control correcto) y uno con el último número cambiado.
        assertTrue(Imei.luhn("490154203237518"))
        assertTrue(Imei.luhn("356938035643809"))
        assertFalse(Imei.luhn("490154203237519"))
        assertEquals(Hint(Hint.Tone.OK, "✓ IMEI válido"), Imei.hint("490154203237518"))
        assertEquals(Hint(Hint.Tone.OK, "✓ IMEI válido"), Imei.hint("49-015420-323751-8"))
        assertEquals(Hint(Hint.Tone.WARN, "Este IMEI no parece válido, revísalo"), Imei.hint("490154203237519"))
        assertEquals(Hint(Hint.Tone.WARN, "Al IMEI le falta 1 número"), Imei.hint("35721609123456"))
        assertEquals(Hint(Hint.Tone.WARN, "Al IMEI le faltan 5 números"), Imei.hint("3572160912"))
        assertEquals(Hint(Hint.Tone.WARN, "Al IMEI le sobra 1 número"), Imei.hint("3572160912345671"))
        assertEquals(Hint(Hint.Tone.WARN, "Al IMEI le sobran 2 números"), Imei.hint("35721609123456712"))
        // Con letras es un número de serie: sin aviso y sin contador.
        assertNull(Imei.hint("C02XK1ABJG5H"))
        assertNull(Imei.count("C02XK1ABJG5H"))
        assertNull(Imei.hint(""))
        assertEquals(14, Imei.count("35721609123456"))
    }

    @Test
    fun llegaConDanoYLasOrdenesDeAntes() {
        // Como se guardaba antes: "Pantalla=mal" y "✗ Sin humedad" (mojado).
        val old = Condition.format(linkedMapOf("Enciende" to "ok", "Pantalla" to "mal", "Sin humedad" to "mal", "Tapa trasera rayada" to "mal", "Face ID" to "ok"))
        assertEquals(listOf("Pantalla", "Mojado", "Tapa trasera rayada"), Condition.damageLabels(old))
        assertEquals("Llega con daño: Pantalla, Mojado, Tapa trasera rayada", Condition.damageLine(old))
        assertEquals("Funciona: Enciende, Face ID", Condition.workingLine(old))
        assertTrue(Condition.isDamaged(old, "Mojado"))
        assertTrue(Condition.isDamaged(old, "pantalla"))
        // Quitar "Mojado" quita el "✗ Sin humedad" de antes.
        val dry = Condition.toggleDamage(old, "Mojado")
        assertFalse(Condition.isDamaged(dry, "Mojado"))
        assertFalse("Sin humedad" in dry)
        // Marcar un daño quita su "funciona" y al revés (un punto es una cosa o la otra).
        var t = Condition.toggleWorking("", "Cámara")
        assertTrue(Condition.isWorking(t, "Cámara"))
        t = Condition.toggleDamage(t, "Cámara")
        assertTrue(Condition.isDamaged(t, "Cámara"))
        assertFalse(Condition.isWorking(t, "Cámara"))
        assertEquals("Cámara=mal", t)
        t = Condition.toggleDamage(t, "Cámara")
        assertEquals("", t)
        assertNull(Condition.damageLine(""))
        // Mojado nuevo se guarda como "Mojado" y reemplaza el "Sin humedad=ok" de antes.
        val wet = Condition.toggleDamage("Sin humedad=ok", "Mojado")
        assertEquals("Mojado=mal", wet)
        assertEquals("Llega con daño: Mojado", Condition.damageLine(wet))
    }

    @Test
    fun loQueDebePagarAlRetirar() {
        // Presupuesto 1,200 sin abono: debe 1,200 (y el diagnóstico aparte).
        var d = RepairDue.of(RepairStatus.RECEIVED, 120_000, 0, 15_000, 0)
        assertEquals(RepairDue.Kind.OWES, d.kind)
        assertEquals(120_000, d.amount)
        assertEquals(15_000, d.diagnosisFee)
        // Con abono: el presupuesto menos el abono.
        d = RepairDue.of(RepairStatus.REPAIRING, 120_000, 50_000, 0, 0)
        assertEquals(70_000, d.amount)
        // Con la mano de obra y los repuestos ya cargados: el total real menos el abono.
        d = RepairDue.of(RepairStatus.READY, 120_000, 50_000, 0, 0, linesTotal = 150_000)
        assertEquals(100_000, d.amount)
        assertEquals(150_000, d.price)
        // Abonó todo (o de más): ya pagó, nunca negativo.
        d = RepairDue.of(RepairStatus.READY, 120_000, 150_000, 0, 0)
        assertEquals(RepairDue.Kind.PAID, d.kind)
        assertEquals(0, d.amount)
        // Sin presupuesto todavía.
        assertEquals(RepairDue.Kind.NO_ESTIMATE, RepairDue.of(RepairStatus.RECEIVED, 0, 0, 15_000, 0).kind)
        // No se reparó: el diagnóstico menos el abono.
        d = RepairDue.of(RepairStatus.NOT_REPAIRED, 120_000, 5_000, 15_000, 0)
        assertEquals(RepairDue.Kind.NOT_REPAIRED, d.kind)
        assertEquals(10_000, d.amount)
        // Entregado: lo que pagó.
        d = RepairDue.of(RepairStatus.DELIVERED, 120_000, 50_000, 0, 130_000)
        assertEquals(RepairDue.Kind.DELIVERED, d.kind)
        assertEquals(130_000, d.amount)
        assertEquals(0, repairBalance(100, 300))
    }

    @Test
    fun entregaEstimadaEnPalabras() {
        val today = Time.startOfDay() + 10 * 3_600_000L
        assertEquals(Eta("hoy", false), Eta.of(Time.addDays(Time.startOfDay(), 0) + 18 * 3_600_000L, today))
        assertEquals(Eta("mañana", false), Eta.of(Time.addDays(Time.startOfDay(), 1) + 18 * 3_600_000L, today))
        assertEquals(Eta("en 6 días", false), Eta.of(Time.addDays(Time.startOfDay(), 6) + 18 * 3_600_000L, today))
        assertEquals(Eta("atrasado 1 día", true), Eta.of(Time.addDays(Time.startOfDay(), -1) + 18 * 3_600_000L, today))
        assertEquals(Eta("atrasado 2 días", true), Eta.of(Time.addDays(Time.startOfDay(), -2) + 18 * 3_600_000L, today))
    }

    @Test
    fun elAbonoPideLaCajaAbierta(): Unit = runBlocking {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("taller-abono").toFile()))
        r.saveUser(null, "Luis", "2468", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
        assertTrue(r.settings.value.requireCash)
        val draft = RepairDraft(clientName = "Andrés Nuñez", brand = "Apple", model = "XS Max", problem = "Batería", estimate = 120_000, deposit = 20_000)
        // Caja cerrada con "Exigir caja abierta": el abono no se cobra (ni queda la orden a medias).
        assertFailsWith<Exception> { r.saveRepair(draft) }
        assertTrue(r.db.repairQueries.selectAll().executeAsList().isEmpty())
        // Sin abono sí se recibe.
        r.saveRepair(draft.copy(deposit = 0))
        assertEquals(1, r.db.repairQueries.selectAll().executeAsList().size)
        // Con la caja abierta, el abono se cobra.
        r.openCashSession(0)
        r.saveRepair(draft)
        assertEquals(2, r.db.repairQueries.selectAll().executeAsList().size)
        r.close()
    }
}
