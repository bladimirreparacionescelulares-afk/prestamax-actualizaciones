package com.vitrinapos

import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.RepairBoard
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairInfo
import com.vitrinapos.data.RepairLink
import com.vitrinapos.data.RepairNews
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_REPAIR_NEWS
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Novedad al cliente (taller): el mensaje que el cliente ve en la página de su orden. Queda en el historial con quién lo
 * mandó, no cambia el estado ni "listo hace N días", cambia la entrega estimada si se pide, espera en la cola sin internet,
 * llega a la nube y a los otros equipos, y el recordatorio "N días sin novedad" sale y se quita al enviarla.
 */
class TallerNovedadTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false, businessName = "Bladi Tech"))
        val admin = r.saveUser(null, "Bladimir", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
    }

    private fun lg() = RepairDraft(clientName = "Bebelo Pérez", clientPhone = "8095551234", brand = "LG", model = "V60 ThinQ", problem = "Revisión para diagnóstico",
        technician = "Bladimir")

    private fun Repository.events(id: Long, ms: Long) = driver.execute(null, "UPDATE repairEvent SET createdAt = $ms WHERE repairId = $id", 0)
    private fun Repository.created(id: Long, ms: Long) = driver.execute(null, "UPDATE repairOrder SET createdAt = $ms, updatedAt = $ms WHERE id = $id", 0)

    @Test
    fun laNovedadQuedaEnElHistorialYNoCambiaElEstado(): Unit = runBlocking {
        val r = repo("novedad")
        val id = r.saveRepair(lg())
        r.setRepairStatus(id, RepairStatus.DIAGNOSIS)
        val before = r.repairById(id)!!
        r.sendRepairNews(id, "  Seguimos trabajando con tu equipo.\nNo te preocupes  ")
        val after = r.repairById(id)!!
        assertEquals(RepairStatus.DIAGNOSIS, after.status)
        assertEquals(before.updatedAt, after.updatedAt, "sin cambiar la entrega, la fecha de la orden no se mueve")
        val news = RepairNews.last(r.repairEvents(id))
        assertNotNull(news)
        assertEquals("Seguimos trabajando con tu equipo. No te preocupes", news.note)
        assertEquals("Bladimir", news.userName)
        // No es un cambio de estado: "Lo que ha pasado" sin novedades sigue igual y la línea de tiempo la mete arriba.
        assertEquals(listOf("En diagnóstico", "Recibido"), RepairLink.history(r.repairEvents(id), RepairStatus.defs, after.status, after.updatedAt).map { it.status })
        val tl = RepairLink.timeline(r.repairEvents(id), RepairStatus.defs, after.status, after.updatedAt)
        assertEquals(listOf(RepairLink.NEWS_TITLE, "En diagnóstico", "Recibido"), tl.map { it.status })
        assertEquals("Seguimos trabajando con tu equipo. No te preocupes", tl.first().text)
        assertTrue(tl.drop(1).all { it.text.isEmpty() })
        // Vacío o entregada no.
        assertFailsWith<RuleException> { r.sendRepairNews(id, "   ") }
        // Más de 300 letras se corta.
        r.sendRepairNews(id, "a".repeat(400))
        assertEquals(RepairNews.MAX_LEN, RepairNews.last(r.repairEvents(id))!!.note.length)
        r.setRepairStatus(id, RepairStatus.READY)
        r.deliverRepair(id, emptyList(), true, PaymentMethods.CASH, 0)
        assertFailsWith<RuleException> { r.sendRepairNews(id, "Hola") }
        r.close()
    }

    @Test
    fun cambiaLaEntregaEstimadaComoAlEditar(): Unit = runBlocking {
        val r = repo("novedad-entrega")
        val id = r.saveRepair(lg().copy(estimatedAt = Time.startOfDay() + 18 * 3_600_000L))
        val eta = Time.addDays(Time.startOfDay(), 2) + 18 * 3_600_000L
        r.sendRepairNews(id, "La falla es más compleja de lo normal", eta)
        assertEquals(eta, r.repairById(id)!!.estimatedAt)
        assertEquals(1, RepairNews.of(r.repairEvents(id)).size)
    }

    @Test
    fun noReiniciaListoHaceDias(): Unit = runBlocking {
        val r = repo("novedad-listo")
        val id = r.saveRepair(lg())
        r.setRepairStatus(id, RepairStatus.READY)
        val day = 86_400_000L
        r.events(id, Time.now() - 4 * day)
        r.sendRepairNews(id, "Ya puedes pasar a buscarlo")
        val o = r.repairById(id)!!
        assertEquals(RepairStatus.READY, o.status)
        val since = RepairInfo.readySince(r.repairEvents(id), o.status)
        assertNotNull(since)
        assertTrue(since < Time.now() - 3 * day, "listo hace 4 días, no hoy")
        r.close()
    }

    @Test
    fun recordatorioDeDiasSinNovedad(): Unit = runBlocking {
        val r = repo("novedad-recordar")
        val day = 86_400_000L
        val now = Time.now()
        val id = r.saveRepair(lg())
        r.setRepairStatus(id, RepairStatus.DIAGNOSIS)
        r.created(id, now - 3 * day); r.events(id, now - 3 * day)
        val o = r.repairById(id)!!
        assertEquals(3, RepairNews.staleDays(o, r.repairEvents(id), 2, now))
        assertNull(RepairNews.staleDays(o, r.repairEvents(id), 0, now), "Nunca")
        assertNull(RepairNews.staleDays(o, r.repairEvents(id), 5, now))
        // Un abono o una nota no cuentan como novedad.
        r.setRepairNote(id, "Trae su funda")
        assertEquals(3, RepairNews.staleDays(r.repairById(id)!!, r.repairEvents(id), 2, now))
        // Enviar la novedad lo quita.
        r.sendRepairNews(id, RepairNews.defaults.first())
        assertNull(RepairNews.staleDays(r.repairById(id)!!, r.repairEvents(id), 2, now))
        // Listo o entregado: no (Listo tiene su propio aviso por WhatsApp).
        val ready = r.saveRepair(lg())
        r.setRepairStatus(ready, RepairStatus.READY)
        r.created(ready, now - 9 * day); r.events(ready, now - 9 * day)
        assertNull(RepairNews.staleDays(r.repairById(ready)!!, r.repairEvents(ready), 2, now))
        // Con las listas del taller (el historial de las órdenes abiertas).
        val open = r.db.repairQueries.openEvents().executeAsList()
        assertNull(RepairNews.staleDays(r.repairById(id)!!, open, 2, now))
        r.close()
    }

    @Test
    fun mensajesRapidosYTexto() {
        assertEquals(RepairNews.defaults, RepairNews.quick(""))
        val mine = listOf("Ya llegó la pieza", "Hoy lo terminamos")
        val stored = RepairNews.formatQuick(mine)
        assertEquals(mine, RepairNews.quick(stored))
        assertEquals("", RepairNews.formatQuick(RepairNews.defaults), "iguales a los de fábrica se guardan vacíos")
        assertEquals(RepairNews.defaults, RepairNews.quick("\n  \n"))
        assertEquals("<b>hola</b> mundo", RepairNews.clean("<b>hola</b>\u0000\n mundo"))
        assertEquals(listOf(0, 1, 2, 3, 5, 7), RepairNews.remindOptions)
        assertEquals("Nunca", RepairNews.remindLabel(0))
        assertEquals("⏳ 3 días sin novedad · Enviar", RepairNews.staleText(3))
        assertEquals("técnico", RepairNews.senderRole("Bladimir", "bladimir", Roles.ADMIN, ""))
        assertEquals("recepcionista", RepairNews.senderRole("Ana", "Bladimir", Roles.SELLER, "Recepcionista"))
        assertEquals("administrador", RepairNews.senderRole("Ana", "", Roles.ADMIN, ""))
        assertEquals("", RepairNews.senderRole("Dueño", "", null, null))
        assertEquals("Bladimir", RepairNews.senderName("Bladimir Rodríguez Sánchez"))
    }

    @Test
    fun permisosColaYNivelDeLaRed() {
        val op = Op.SendRepairNews(1, "Hola")
        assertEquals(listOf(Permission.WORKSHOP), OpRules.permissionFor(op))
        assertEquals(OpRules.permissionFor(Op.SetRepairStatus(1, RepairStatus.READY, "", "")), OpRules.permissionFor(op), "el mismo permiso que cambiar el estado")
        assertTrue(OfflineQueue.allowed(op))
        assertTrue(RepairNews.needsNewPrincipal(op))
        assertFalse(RepairNews.needsNewPrincipal(Op.SetRepairNote(1, "x")))
        // Quien la manda es el usuario que verificó el servidor (no el nombre que diga el equipo).
        assertEquals("Dueño", (OpRules.stamp(op.copy(user = "Otro"), null, "x") as Op.SendRepairNews).user)
        assertTrue(NET_LEVEL >= NET_LEVEL_REPAIR_NEWS)
        assertTrue(RepairNews.oldPrincipalText("Caja 1").contains("actualízalo"))
    }

    // ---------------- Sin internet y con la nube ----------------

    private class Red(val cloud: Repository) : RemoteGateway {
        @Volatile var down = false
        override val knownOffline get() = down
        override suspend fun execute(op: Op, opId: String): JsonElement {
            if (down) throw OfflineException("Sin internet")
            return try { cloud.applyLocalOnce(op, "Caja", "Bladimir", opId = opId).first } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
        }
        override suspend fun uploadImage(name: String, file: File) {}
    }

    @Test
    fun sinInternetEsperaEnLaColaYLlegaALaNubeYALosOtrosEquipos(): Unit = runBlocking {
        val cloud = repo("nube-novedad")
        val id = cloud.saveRepair(lg())
        cloud.setRepairStatus(id, RepairStatus.REPAIRING)
        val d = dir("equipo-novedad")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        val device = Repository(ServerLikePlatform(d))
        val red = Red(cloud)
        device.remote = red
        fun pull(to: Repository) {
            val since = to.metaGet("lastSeq")?.toLongOrNull() ?: 0
            val page = cloud.changesPage(since, 1_000_000, false)
            to.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
            to.metaPut("lastSeq", page.last.toString())
        }
        pull(device)
        device.currentUser.value = device.db.appUserQueries.selectAll().executeAsList().first()
        red.down = true
        device.sendRepairNews(id, "Estamos esperando una pieza; en cuanto llegue seguimos.")
        // Aquí ya se ve; en la nube todavía no.
        assertNotNull(RepairNews.last(device.repairEvents(id)))
        assertNull(RepairNews.last(cloud.repairEvents(id)))
        red.down = false
        device.sendOutbox { opId, op -> cloud.applyLocalOnce(op, "Caja", "Bladimir", opId = opId).first to "" }
        val inCloud = RepairNews.last(cloud.repairEvents(id))
        assertNotNull(inCloud)
        assertEquals("Estamos esperando una pieza; en cuanto llegue seguimos.", inCloud.note)
        // Otro equipo la recibe con el historial.
        val other = Repository(ServerLikePlatform(dir("otro-novedad")))
        pull(other)
        assertEquals(1, RepairNews.of(other.repairEvents(id)).size)
        // No se repite al volver a enviar la cola.
        device.sendOutbox { opId, op -> cloud.applyLocalOnce(op, "Caja", "Bladimir", opId = opId).first to "" }
        assertEquals(1, RepairNews.of(cloud.repairEvents(id)).size)
        // Para la lista del taller, el historial abierto ya la tiene.
        assertNull(RepairNews.staleDays(cloud.repairById(id)!!, cloud.db.repairQueries.openEvents().executeAsList(), 1))
        assertTrue(RepairBoard.chips().isNotEmpty())
        other.close(); device.close(); cloud.close()
    }
}
