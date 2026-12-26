package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Condition
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.RepairExtras
import com.vitrinapos.data.RepairLink
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.StatusKind
import com.vitrinapos.data.parseRepairCode
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Taller: el enlace firmado de cada orden, los "+ Otro" y quién los guarda. */
class TallerEnlaceCoreTest {
    private val key = "llave0del0taller0de0prueba012345"

    @Test
    fun enlaceFirmado() {
        val path = RepairLink.path(42, key, 3)
        assertTrue(Regex("""^/equipo/42\.[0-9a-f]{10}/REP-0003\.[0-9a-f]{12}$""").matches(path), path)
        val p = RepairLink.parse("https://api.facturaprord.online$path")
        assertNotNull(p)
        assertEquals(42, p.biz); assertEquals(3, p.number)
        assertTrue(RepairLink.valid(key, p))
        // Otra llave, otra orden con la misma firma o la firma cambiada: no vale.
        assertFalse(RepairLink.valid("otra0llave0del0taller0000000000", p))
        assertFalse(RepairLink.valid(key, p.copy(number = 4)))
        assertFalse(RepairLink.valid(key, p.copy(orderSig = "0".repeat(12))))
        assertFalse(RepairLink.valid("", p))
        assertNotEquals(RepairLink.orderSig(key, 3), RepairLink.orderSig(key, 4))
        // Lo que escribe un lector con el teclado en español, y el código solo, también se lee.
        assertEquals(3L, parseRepairCode("httpsÑ--api.facturaprord.online-equipo-42." + path.substringAfter("42.").replace('/', '-')))
        assertEquals(3L, parseRepairCode("REP-0003"))
        assertNull(RepairLink.parse("https://x/equipo/42/REP-0003"))
        assertNull(parseRepairCode("7501234567893"))
        // Los 4 pasos del cliente según el tipo del estado.
        assertEquals(0, RepairLink.step(RepairStatus.RECEIVED, StatusKind.WORK))
        assertEquals(1, RepairLink.step(RepairStatus.PARTS, StatusKind.WAIT))
        assertEquals(1, RepairLink.step("MI_ESTADO", StatusKind.WORK))
        assertEquals(2, RepairLink.step(RepairStatus.NOT_REPAIRED, StatusKind.NOT_REPAIRED))
        assertEquals(3, RepairLink.step(RepairStatus.DELIVERED, StatusKind.DELIVERED))
    }

    @Test
    fun loQueHaPasado() {
        val defs = RepairStatus.decode("")
        val day = 86_400_000L
        val now = com.vitrinapos.data.Time.now()
        val today = com.vitrinapos.data.Time.startOfDay(now)
        var n = 0L
        fun ev(st: String, at: Long, note: String = "", user: String = "Pedro técnico") = com.vitrinapos.db.RepairEvent(++n, 7, st, note, user, at)
        val events = listOf(
            ev(RepairStatus.RECEIVED, today - 3 * day + 36_000_000, "Abono: RD$ 500.00 en efectivo"),
            ev(RepairStatus.RECEIVED, today - 3 * day + 40_000_000, "Aviso por WhatsApp: Recibimos tu equipo"),
            ev(RepairStatus.DIAGNOSIS, today - day + 60_000_000, "Revisar placa"),
            ev(com.vitrinapos.data.RepairDeposits.NOTE_ADDED, today - day + 61_000_000, "Cliente difícil"),
            ev(RepairStatus.DIAGNOSIS, today - day + 62_000_000, "Pieza: 1 × Pantalla iPhone"),
            ev(RepairStatus.DIAGNOSIS, today + 1_000, "Aviso por WhatsApp: Cómo va"),
            ev("BORRADO", today + 2_000),
            ev(RepairStatus.REPAIRING, today + 3_000, "Cambio de pantalla"),
        ).shuffled()
        val h = RepairLink.history(events, defs, RepairStatus.REPAIRING, today + 3_000)
        assertEquals(listOf("En reparación", "En diagnóstico", "Recibido"), h.map { it.status })
        assertTrue(h[0].at.startsWith("Hoy "), h[0].at)
        assertTrue(h[1].at.startsWith("Ayer "), h[1].at)
        assertTrue(h[2].at.matches(Regex("""\d{1,2} [a-z]{3} \d{1,2}:\d{2} [ap]\. m\.""")), h[2].at)
        // De cada evento solo sale el estado y la hora: ni notas, ni quién, ni montos.
        val all = h.joinToString { it.status + it.at }
        listOf("Abono", "500", "Pedro", "Cliente", "Pantalla", "Cambio", "WhatsApp", "Borrado", "BORRADO").forEach { assertFalse(it in all, it) }
        // Como mucho los últimos 8; y si el historial no llega al estado de ahora, se agrega.
        val many = (1..12).map { ev(if (it % 2 == 0) RepairStatus.PARTS else RepairStatus.REPAIRING, today + it * 1_000L) }
        assertEquals(RepairLink.HISTORY_MAX, RepairLink.history(many, defs, RepairStatus.PARTS, today + 12_000).size)
        assertEquals(listOf("Listo para entregar"), RepairLink.history(emptyList(), defs, RepairStatus.READY, now).map { it.status })
        // El 2.º paso con el nombre del estado de ahora, solo mientras se trabaja.
        assertEquals("Esperando repuesto", RepairLink.stepLabel(1, defs.first { it.key == RepairStatus.PARTS }))
        assertEquals("", RepairLink.stepLabel(0, defs.first { it.key == RepairStatus.RECEIVED }))
        assertEquals("", RepairLink.stepLabel(2, defs.first { it.key == RepairStatus.READY }))
    }

    @Test
    fun otroLimpioYRecordado() {
        assertEquals("Face ID", RepairExtras.clean("  Face;ID= "))
        assertEquals("Tapa trasera rayada", RepairExtras.clean("Tapa\ntrasera,  rayada"))
        assertEquals(RepairExtras.MAX_LEN, RepairExtras.clean("x".repeat(80)).length)
        var list = RepairExtras.remember("", "Face ID")
        list = RepairExtras.remember(list, "face id")
        list = RepairExtras.remember(list, "Huella")
        assertEquals(listOf("Face ID", "Huella"), RepairExtras.parse(list))
        assertEquals(listOf("Huella"), RepairExtras.parse(RepairExtras.forget(list, "FACE ID")))
        // Se guarda igual que los de siempre: las versiones de antes lo leen.
        val text = Condition.format(mapOf("Pantalla" to Condition.BAD, RepairExtras.clean("Tapa;trasera") to Condition.BAD, "Face ID" to Condition.OK))
        assertEquals(listOf("Pantalla", "Tapa trasera"), Condition.damaged(text))
        assertEquals(listOf("Face ID"), Condition.working(text))
    }

    @Test
    fun quienGuardaLosOtrosYLaLlave(): Unit = runBlocking {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("taller-enlace").toFile()))
        r.saveUser(null, "Luis", "2468", Roles.TECH, true)
        val base = r.db.appUserQueries.selectAll().executeAsList().first { it.name == "Luis" }
        val tech = base.copy(permissions = Permissions.encode(setOf(Permission.WORKSHOP)))
        val seller = base.copy(role = Roles.SELLER, permissions = Permissions.encode(setOf(Permission.SELL)))
        // El técnico recuerda los "+ Otro" (solo esas dos llaves), pero no cambia otra configuración.
        assertNull(OpRules.deny(Op.SaveSettings(mapOf("repairCustomChecks" to "Face ID", "repairCustomAccessories" to "Protector")), tech))
        assertNotNull(OpRules.deny(Op.SaveSettings(mapOf("repairCustomChecks" to "Face ID", "repairOnline" to "false")), tech))
        assertNotNull(OpRules.deny(Op.SaveSettings(mapOf("repairCustomChecks" to "Face ID")), seller))
        // La llave de los enlaces nunca la pone un equipo.
        val stamped = OpRules.stamp(Op.SaveSettings(mapOf("repairKey" to "x", "repairOnline" to "false")), null, "equipo") as Op.SaveSettings
        assertEquals(mapOf("repairOnline" to "false"), stamped.values)
        // Las llaves nuevas se guardan y se leen.
        val s = AppSettings.fromMap(AppSettings().copy(repairOnline = false, repairKey = key, repairCustomChecks = "Face ID\nHuella").toMap())
        assertFalse(s.repairOnline); assertEquals(key, s.repairKey); assertEquals("Face ID\nHuella", s.repairCustomChecks)
        assertTrue(AppSettings.fromMap(emptyMap()).repairOnline, "encendida de fábrica")
        r.close()
    }
}
