package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairReturns
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Repository
import com.vitrinapos.data.code
import com.vitrinapos.data.toDraft
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_REPAIR_RETURN
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Reingresar un equipo del taller (70): la orden nueva guarda de cuál volvió y por qué, la garantía no cobra, el
 * historial del equipo junta los reingresos y el mismo IMEI, se sincroniza, un principal viejo no la guarda suelta y los
 * avisos por WhatsApp no salen como otro "Entregado" en el historial.
 */
class TallerReingresoTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false))
    }

    private val imei = "350777735227521"

    /** Una orden del iPhone entregada (RD$300 cobrados, 30 días de garantía). */
    private suspend fun Repository.delivered(problem: String = "Tapa trasera y batería", serial: String = imei): Long {
        val id = saveRepair(RepairDraft(clientName = "Nano Reyes", clientPhone = "8494573843", brand = "Apple", model = "iPhone 12 Pro Max", serial = serial,
            color = "Azul", unlockType = "PIN", unlockCode = "1234", problem = problem, conditionText = "Tapa trasera=mal", accessories = "SIM",
            estimate = 30_000, technician = "Bladimir"))
        setRepairStatus(id, RepairStatus.READY)
        deliverRepair(id, listOf(CartLine(null, "Mano de obra", "", 1.0, 30_000, 0, false, null, false, service = true)), true, PaymentMethods.CASH, 30_000)
        return id
    }

    @Test
    fun reingresoGuardaDeCualVolvioYPorQue(): Unit = runBlocking {
        val r = repo("reingreso")
        val old = r.repairById(r.delivered())!!
        assertEquals("", old.returnKind)
        assertNull(old.prevId)
        // Otro arreglo: datos copiados, falla vacía, llega igual que la vez pasada.
        val d = RepairReturns.prefill(old, RepairDraft(diagnosisFee = 15_000, warrantyDays = 30), RepairReturns.NEW)
        assertEquals("", d.problem)
        assertEquals(old.id, d.prevId)
        assertEquals("Nano Reyes", d.clientName)
        assertEquals(imei, d.serial)
        // El código de desbloqueo se borra al entregar (no se guarda): queda el tipo para pedírselo otra vez.
        assertEquals("PIN", d.unlockType)
        assertEquals("", d.unlockCode)
        assertEquals("Tapa trasera=mal", d.conditionText)
        assertEquals(15_000, d.diagnosisFee)
        assertEquals("", RepairReturns.prefill(old, RepairDraft(), RepairReturns.NEW, sameArrival = false).conditionText)
        val newId = r.saveRepair(d.copy(problem = "No carga · cambiar pin de carga", estimate = 80_000))
        val n = r.repairById(newId)!!
        assertEquals(old.id, n.prevId)
        assertEquals(RepairReturns.NEW, n.returnKind)
        assertEquals(80_000, n.estimate)
        assertEquals(old.clientId, n.clientId)
        // El historial de la orden nueva dice de dónde viene.
        assertEquals("Reingreso de ${old.code} · otro arreglo", r.repairEvents(newId).last().note)
        // La orden de antes no cambia (su garantía sigue igual).
        assertEquals(old.warrantyDays, r.repairById(old.id)!!.warrantyDays)
        assertEquals(old.deliveredAt, r.repairById(old.id)!!.deliveredAt)
        // Editar la orden nueva no le quita el reingreso.
        r.saveRepair(n.toDraft().copy(problem = "No carga", prevId = null, returnKind = ""))
        assertEquals(old.id, r.repairById(newId)!!.prevId)
        assertEquals(RepairReturns.NEW, r.repairById(newId)!!.returnKind)
    }

    @Test
    fun laGarantiaNoCobra(): Unit = runBlocking {
        val r = repo("reingreso-garantia")
        val old = r.repairById(r.delivered())!!
        assertTrue(RepairReturns.warrantyActive(old))
        val d = RepairReturns.prefill(old, RepairDraft(diagnosisFee = 15_000), RepairReturns.WARRANTY)
        assertEquals("Garantía de ${old.code}: ", d.problem)
        assertEquals(0, d.estimate)
        assertEquals(0, d.diagnosisFee)
        // Aunque llegue con presupuesto (otro equipo, una versión vieja de la pantalla), la garantía se guarda sin costo.
        val id = r.saveRepair(d.copy(problem = d.problem + "la tapa se despegó", estimate = 50_000, diagnosisFee = 10_000))
        val w = r.repairById(id)!!
        assertEquals(RepairReturns.WARRANTY, w.returnKind)
        assertEquals(0, w.estimate)
        assertEquals(0, w.diagnosisFee)
        // Un tipo raro no se guarda; una orden de antes que ya no existe queda como un equipo nuevo.
        val odd = r.saveRepair(RepairDraft(clientName = "Ana", model = "A15", problem = "x", returnKind = "OTRA", prevId = 9_999))
        assertEquals("", r.repairById(odd)!!.returnKind)
        assertNull(r.repairById(odd)!!.prevId)
        // Garantía vencida: no está vigente.
        val expired = old.copy(deliveredAt = old.deliveredAt!! - 60L * 86_400_000L)
        assertFalse(RepairReturns.warrantyActive(expired))
        // Sin garantía (0 días): tampoco.
        assertFalse(RepairReturns.warrantyActive(old.copy(warrantyDays = 0)))
    }

    @Test
    fun historialDelEquipoPorReingresosYPorImei(): Unit = runBlocking {
        val r = repo("reingreso-historial")
        val first = r.repairById(r.delivered("Cambio de pantalla"))!!
        // La segunda vino como equipo nuevo, con el IMEI escrito con espacios y guiones: se junta por el IMEI.
        val second = r.repairById(r.delivered("Tapa trasera y batería", serial = "35-0777 7352 27521"))!!
        // La tercera es un reingreso de la segunda sin IMEI: se junta por el reingreso.
        val third = r.repairById(r.saveRepair(RepairReturns.prefill(second, RepairDraft(), RepairReturns.CHECK).copy(serial = "", problem = "Revisar")))!!
        // Otro equipo distinto y uno con un número muy corto (no se junta por la serie).
        val other = r.repairById(r.saveRepair(RepairDraft(clientName = "Otro", model = "A15", serial = "356789012345678", problem = "x")))!!
        val shortA = r.repairById(r.saveRepair(RepairDraft(clientName = "Corto", model = "PC", serial = "AB1", problem = "x")))!!
        val shortB = r.repairById(r.saveRepair(RepairDraft(clientName = "Corto 2", model = "PC", serial = "ab1", problem = "y")))!!
        val all2 = listOf(first, second, third, other, shortA, shortB)
        for (list in listOf(all2, all2.reversed())) {
            val h = RepairReturns.deviceHistory(third, list)
            assertEquals(listOf(third.id, second.id, first.id), h.map { it.id }, "la más nueva primero")
            // Desde cualquiera de las tres sale el mismo historial.
            assertEquals(h.map { it.id }, RepairReturns.deviceHistory(first, list).map { it.id })
            assertEquals(3, RepairReturns.visitNumber(third, list))
            assertEquals(1, RepairReturns.visitNumber(first, list))
            assertEquals(listOf(other.id), RepairReturns.deviceHistory(other, list).map { it.id })
            assertEquals(1, RepairReturns.deviceHistory(shortA, list).size)
        }
        assertEquals(RepairReturns.CHECK, third.returnKind)
        assertEquals("350777735227521", RepairReturns.serialKey(" 35-0777 7352 27521 "))
        assertEquals("abc123", RepairReturns.serialKey("ABC-123"))
        assertNull(RepairReturns.serialKey("AB-12"))
        // Al recibir un equipo nuevo con un IMEI que ya vino: las órdenes de antes y "Usar sus datos".
        val matches = RepairReturns.sameSerial("350777735227521", all2)
        assertEquals(listOf(second.id, first.id), matches.map { it.id })
        assertTrue(RepairReturns.sameSerial("123", all2).isEmpty())
        val used = RepairReturns.useDataOf(matches.first(), RepairDraft(serial = "350777735227521", problem = "Bocina"))
        assertEquals("Nano Reyes", used.clientName)
        assertEquals("iPhone 12 Pro Max", used.model)
        assertEquals("Bocina", used.problem)
        assertEquals(second.id, used.prevId)
        assertEquals(RepairReturns.NEW, used.returnKind)
    }

    @Test
    fun seSincronizaYLoViejoSeLeeIgual(): Unit = runBlocking {
        val cloud = repo("nube-reingreso")
        val old = cloud.repairById(cloud.delivered())!!
        val id = cloud.saveRepair(RepairReturns.prefill(old, RepairDraft(), RepairReturns.WARRANTY).copy(problem = "Garantía de ${old.code}: otra vez"))
        val device = Repository(ServerLikePlatform(dir("equipo-reingreso")))
        val page = cloud.changesPage(0, 1_000_000, false)
        device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
        assertEquals(old.id, device.repairById(id)!!.prevId)
        assertEquals(RepairReturns.WARRANTY, device.repairById(id)!!.returnKind)
        // Una fila de un equipo con una versión anterior (sin las columnas nuevas): vacías, como antes.
        val row = RowCodec.read(cloud.driver, "repairOrder", old.id.toString())!!
        val oldRow = JsonObject(row.filterKeys { it != "prevId" && it != "returnKind" } + ("id" to JsonPrimitive(old.id + 100)) + ("number" to JsonPrimitive(old.number + 100)))
        device.applyRemoteChanges(listOf(Triple("repairOrder", (old.id + 100).toString(), oldRow)))
        val fromOld = device.repairById(old.id + 100)!!
        assertNull(fromOld.prevId)
        assertEquals("", fromOld.returnKind)
        // Una operación guardada por una versión anterior (sin prevId ni returnKind) se lee igual.
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val text = json.encodeToString(Op.serializer(), Op.SaveRepair(RepairDraft(clientName = "A", problem = "b"), PaymentMethods.CASH, "", null, ""))
            .replace(",\"prevId\":null", "").replace(",\"returnKind\":\"\"", "")
        assertFalse(text.contains("returnKind"))
        val back = json.decodeFromString(Op.serializer(), text) as Op.SaveRepair
        assertNull(back.draft.prevId)
        assertEquals("", back.draft.returnKind)
    }

    @Test
    fun permisosYNivelDeLaRed() {
        val save = Op.SaveRepair(RepairDraft(prevId = 3, returnKind = RepairReturns.NEW), PaymentMethods.CASH, "", null, "")
        assertEquals(listOf(Permission.WORKSHOP), OpRules.permissionFor(save))
        // Recibir pide conexión como siempre (el número de la orden lo pone el principal).
        assertFalse(OfflineQueue.allowed(save))
        // Un principal viejo guardaría la orden suelta: hay que actualizarlo.
        assertTrue(RepairReturns.needsNewPrincipal(save))
        assertTrue(RepairReturns.needsNewPrincipal(save.copy(draft = RepairDraft(returnKind = RepairReturns.WARRANTY))))
        assertFalse(RepairReturns.needsNewPrincipal(Op.SaveRepair(RepairDraft(), PaymentMethods.CASH, "", null, "")))
        assertFalse(RepairReturns.needsNewPrincipal(Op.SaveRepair(RepairDraft(id = 5, prevId = 3), PaymentMethods.CASH, "", null, "")))
        assertTrue(NET_LEVEL >= NET_LEVEL_REPAIR_RETURN)
        assertTrue(RepairReturns.oldPrincipalText("Caja 1").contains("actualízalo"))
    }

    @Test
    fun avisoPorWhatsAppNoEsOtroEstado(): Unit = runBlocking {
        val r = repo("reingreso-whatsapp")
        val id = r.delivered()
        r.setRepairStatus(id, RepairStatus.DELIVERED, RepairReturns.whatsAppNote("Gracias"))
        // Uno de antes (con el texto escrito a mano en el código viejo) también se reconoce.
        r.setRepairStatus(id, RepairStatus.DELIVERED, "Aviso por WhatsApp: Listo para retirar")
        val events = r.repairEvents(id)
        val notices = events.mapNotNull { RepairReturns.whatsAppTitle(it) }
        assertEquals(listOf("Listo para retirar", "Gracias"), notices)
        assertEquals("💬 Aviso por WhatsApp: Gracias", RepairReturns.whatsAppLine("Gracias"))
        // Los estados de verdad no son avisos y el estado de la orden no cambia.
        assertEquals(1, events.count { it.status == RepairStatus.DELIVERED && RepairReturns.whatsAppTitle(it) == null })
        assertEquals(RepairStatus.DELIVERED, r.repairById(id)!!.status)
        assertNull(RepairReturns.whatsAppTitle("Se llamó al cliente"))
        assertEquals("mensaje", RepairReturns.whatsAppTitle("Aviso por WhatsApp:"))
    }
}
