package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RepairBoard
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairInfo
import com.vitrinapos.data.RepairLink
import com.vitrinapos.data.RepairMessages
import com.vitrinapos.data.RepairReturns
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.daysReady
import com.vitrinapos.data.photoList
import com.vitrinapos.db.VitrinaDb
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_REPAIR_INFO
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.sql.DriverManager
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Taller (73): fotos en cualquier momento, el diagnóstico del técnico (solo lo ve el taller) y el presupuesto aprobado.
 * Ninguno mueve la fecha de la orden; cada cambio queda en el historial. Y los arreglos: "listo hace N días" desde que se
 * marcó listo, el saldo del WhatsApp con las piezas, cada mensaje en su momento y sin "0 días" con el abandono apagado.
 */
class TallerFotosDiagnosticoTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false, businessName = "Bladi Tech"))
        val admin = r.saveUser(null, "Bladimir", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
    }

    private fun lenovo(deposit: Long = 0) = RepairDraft(clientName = "Nano Reyes", clientPhone = "8494573843", brand = "Lenovo", model = "Tab M10",
        problem = "No carga", estimate = 200_000, deposit = deposit, diagnosisFee = 30_000, photos = "r_1.jpg")

    private fun Repository.back(id: Long, ms: Long) = driver.execute(null, "UPDATE repairOrder SET updatedAt = $ms WHERE id = $id", 0)

    @Test
    fun migracionAgregaLasColumnas() {
        val f = Files.createTempDirectory("migra73").resolve("t.db").toFile()
        val props = Properties().apply { put("journal_mode", "WAL") }
        com.vitrinapos.data.PooledSqliteDriver.open("jdbc:sqlite:${f.path}", props, VitrinaDb.Schema).close()
        fun sql(vararg s: String) = DriverManager.getConnection("jdbc:sqlite:${f.path}").use { c -> c.createStatement().use { st -> s.forEach { st.execute(it) } } }
        // Una base de antes (73 pasos): sin las columnas nuevas (ni las de las migraciones que vienen después: 74, lo recibido del pedido).
        sql("ALTER TABLE repairOrder DROP COLUMN diagnosis", "ALTER TABLE repairOrder DROP COLUMN approvedAt", "ALTER TABLE repairOrder DROP COLUMN approvedVia",
            "ALTER TABLE purchaseOrder DROP COLUMN receiving", "ALTER TABLE product DROP COLUMN noReorder",
            "ALTER TABLE shopOrder DROP COLUMN verified", "ALTER TABLE shopBlock DROP COLUMN customerId",
            "ALTER TABLE shopOrder DROP COLUMN paymentId", "ALTER TABLE shopOrder DROP COLUMN points", "ALTER TABLE shopOrder DROP COLUMN pointsMoney",
            "ALTER TABLE shopOrder DROP COLUMN clientId", "DROP INDEX IF EXISTS giftBatch_kind", "ALTER TABLE giftBatch DROP COLUMN originSaleId",
            "ALTER TABLE giftBatch DROP COLUMN returnId", "ALTER TABLE giftUse DROP COLUMN kind", "PRAGMA user_version = 73")
        val d = com.vitrinapos.data.PooledSqliteDriver.open("jdbc:sqlite:${f.path}", props, VitrinaDb.Schema)
        VitrinaDb(d).repairQueries.selectAll().executeAsList()
        d.close()
        val cols = DriverManager.getConnection("jdbc:sqlite:${f.path}").use { c ->
            c.createStatement().use { st -> st.executeQuery("PRAGMA table_info(repairOrder)").use { r -> buildSet { while (r.next()) add(r.getString("name")) } } }
        }
        assertTrue(cols.containsAll(listOf("diagnosis", "approvedAt", "approvedVia")), cols.toString())
    }

    @Test
    fun fotosDiagnosticoYAprobacionNoMuevenLaFechaYQuedanEnElHistorial(): Unit = runBlocking {
        val r = repo("fotos-diag")
        val id = r.saveRepair(lenovo())
        r.setRepairStatus(id, RepairStatus.READY)
        val old = Time.now() - 9 * 86_400_000L
        r.back(id, old)
        r.setRepairPhotos(id, listOf("r_1.jpg", "r_2.jpg", "r_3.jpg"))
        r.setRepairPhotos(id, listOf("r_1.jpg", "r_3.jpg"))
        r.setRepairDiagnosis(id, "  Puerto de carga sulfatado; se cambió el flex.  ")
        r.setRepairDiagnosis(id, "Puerto de carga sulfatado; se cambió el flex.") // igual: no se anota otra vez
        r.setRepairApproval(id, RepairInfo.WHATSAPP)
        val o = r.repairById(id)!!
        assertEquals(listOf("r_1.jpg", "r_3.jpg"), o.photoList)
        assertEquals("Puerto de carga sulfatado; se cambió el flex.", o.diagnosis)
        assertEquals(RepairInfo.WHATSAPP, o.approvedVia)
        assertNotNull(o.approvedAt)
        // No mueven la fecha de la orden ("listo hace 9 días" sigue igual).
        assertEquals(old, o.updatedAt)
        val ev = r.repairEvents(id).filter { RepairInfo.isInfoEvent(it.status) }.reversed()
        assertEquals(listOf("📷 2 fotos agregadas", "📷 Foto quitada", "Puerto de carga sulfatado; se cambió el flex.", "✓ Presupuesto aprobado · WhatsApp"), ev.map { it.note })
        assertTrue(ev.all { it.userName == "Bladimir" })
        // Quitar la aprobación también queda; un canal raro no se acepta.
        r.setRepairApproval(id, "")
        assertNull(r.repairById(id)!!.approvedAt)
        assertFailsWith<RuleException> { r.setRepairApproval(id, "Paloma mensajera") }
        // También después de entregar se agregan fotos.
        r.deliverRepair(id, emptyList(), true, PaymentMethods.CASH, 200_000)
        r.setRepairPhotos(id, r.repairById(id)!!.photoList + "r_4.jpg")
        assertEquals(3, r.repairById(id)!!.photoList.size)
        // Más de 20 fotos no.
        assertFailsWith<RuleException> { r.setRepairPhotos(id, (1..21).map { "x$it.jpg" }) }
        r.close()
    }

    @Test
    fun elDiagnosticoNoSaleEnLaPaginaDelClienteNiEnElWhatsApp(): Unit = runBlocking {
        val r = repo("diag-privado")
        val id = r.saveRepair(lenovo())
        r.setRepairStatus(id, RepairStatus.DIAGNOSIS)
        val secret = "SECRETO del técnico: placa con corto"
        r.setRepairDiagnosis(id, secret)
        r.setRepairPhotos(id, listOf("a.jpg"))
        r.setRepairApproval(id, RepairInfo.CALL)
        r.setRepairStatus(id, RepairStatus.READY)
        val o = r.repairById(id)!!
        val history = RepairLink.history(r.repairEvents(id), RepairStatus.defs, o.status, o.updatedAt)
        assertEquals(listOf("Listo para entregar", "En diagnóstico", "Recibido"), history.map { it.status })
        assertFalse(history.toString().contains("SECRETO"))
        val all = RepairMessages.options(r.settings.value, o) + RepairMessages.Option("", RepairMessages.ready(r.settings.value, o))
        assertTrue(all.none { it.text.contains("SECRETO") })
        // La página pública no tiene dónde llevarlo.
        assertFalse(com.vitrinapos.data.RepairPublicOut::class.java.declaredFields.any { it.name.contains("diagnos", true) })
        r.close()
    }

    @Test
    fun seSincronizaConLaNube(): Unit = runBlocking {
        val cloud = repo("nube-diag")
        val id = cloud.saveRepair(lenovo())
        cloud.setRepairDiagnosis(id, "Flex dañado")
        cloud.setRepairApproval(id, RepairInfo.IN_PERSON)
        val device = Repository(ServerLikePlatform(dir("equipo-diag")))
        device.applyRemoteChanges(cloud.changesPage(0, 1_000_000, false).changes.map { Triple(it.t, it.k, it.row) })
        assertEquals("Flex dañado", device.repairById(id)!!.diagnosis)
        assertEquals(RepairInfo.IN_PERSON, device.repairById(id)!!.approvedVia)
        // Una fila de una versión anterior (sin las columnas nuevas) se lee con todo vacío.
        val row = RowCodec.read(cloud.driver, "repairOrder", id.toString())!!
        assertEquals("Flex dañado", row["diagnosis"]!!.jsonPrimitive.content)
        val oldRow = JsonObject(row.filterKeys { it !in setOf("diagnosis", "approvedAt", "approvedVia") } + ("id" to JsonPrimitive(id + 100)) + ("number" to JsonPrimitive(900)))
        device.applyRemoteChanges(listOf(Triple("repairOrder", (id + 100).toString(), oldRow)))
        assertEquals("", device.repairById(id + 100)!!.diagnosis)
        assertNull(device.repairById(id + 100)!!.approvedAt)
        device.close(); cloud.close()
    }

    @Test
    fun permisosColaYNivelDeLaRed() {
        val ops = listOf(Op.SetRepairPhotos(1, "a.jpg"), Op.SetRepairDiagnosis(1, "x"), Op.SetRepairApproval(1, RepairInfo.WHATSAPP))
        ops.forEach { op ->
            assertEquals(listOf(Permission.WORKSHOP), OpRules.permissionFor(op))
            assertTrue(OfflineQueue.allowed(op), "$op espera en la cola sin internet")
            assertTrue(RepairInfo.needsNewPrincipal(op))
        }
        assertFalse(RepairInfo.needsNewPrincipal(Op.SetRepairNote(1, "x")))
        assertTrue(NET_LEVEL >= NET_LEVEL_REPAIR_INFO)
        assertTrue(RepairInfo.oldPrincipalText("Caja 1").contains("actualízalo"))
    }

    @Test
    fun listoHaceDiasDesdeQueSeMarcoListo(): Unit = runBlocking {
        val r = repo("listo-dias")
        val id = r.saveRepair(lenovo())
        r.setRepairStatus(id, RepairStatus.REPAIRING)
        r.setRepairStatus(id, RepairStatus.READY)
        val nine = Time.now() - 9 * 86_400_000L
        // Todo lo de hasta ahora pasó hace 9 días (se recibió, se trabajó y se marcó listo).
        r.repairEvents(id).sortedBy { it.id }.forEachIndexed { i, e -> r.driver.execute(null, "UPDATE repairEvent SET createdAt = ${nine - (2 - i) * 60_000L} WHERE id = ${e.id}", 0) }
        // Un abono (y una foto) después: antes reiniciaban "listo hace 9 días" porque movían updatedAt.
        r.addRepairDeposit(id, 50_000, PaymentMethods.CASH)
        r.setRepairPhotos(id, listOf("x.jpg"))
        r.setRepairStatus(id, RepairStatus.READY, RepairReturns.whatsAppNote(RepairMessages.READY_TITLE))
        val o = r.repairById(id)!!
        val events = r.repairEvents(id)
        val since = RepairInfo.readySince(events, o.status)
        assertEquals(nine, since)
        assertEquals(9, o.daysReady(since))
        // Sin historial (órdenes viejas): la fecha de la orden.
        assertEquals(0, o.daysReady(null))
        assertNull(RepairInfo.readySince(events, RepairStatus.REPAIRING))
        // Volver a trabajarlo y marcarlo listo otra vez cuenta desde la última vez.
        r.setRepairStatus(id, RepairStatus.REPAIRING)
        r.setRepairStatus(id, RepairStatus.READY)
        assertEquals(0, r.repairById(id)!!.daysReady(RepairInfo.readySince(r.repairEvents(id), RepairStatus.READY)))
        // El tablero: "Sin retirar +7 días" y "avisado".
        val k = RepairBoard.kpis(listOf(o), emptyList(), mapOf(o.id to since))
        assertEquals(1, k.notPicked)
        assertEquals("Nano Reyes" to 9, k.notPickedFirst)
        assertNotNull(RepairInfo.lastWhatsApp(events, since))
        r.close()
    }

    @Test
    fun abonoEnElHistorial(): Unit = runBlocking {
        val r = repo("abono-historial")
        val id = r.saveRepair(lenovo(deposit = 50_000))
        r.addRepairDeposit(id, 150_000, PaymentMethods.CASH)
        r.addRepairDeposit(id, 10_000, PaymentMethods.CARD)
        val ev = r.repairEvents(id).sortedBy { it.id }
        // La recepción es "Recibido" (con su abono al lado); los de después son abonos.
        assertNull(RepairInfo.depositLine(ev[0], first = true))
        assertEquals("💵 Abono RD$1,500.00 · Efectivo", RepairInfo.depositLine(ev[1], first = false))
        assertEquals("💵 Abono RD$100.00 · ${PaymentMethods.CARD}", RepairInfo.depositLine(ev[2], first = false))
        r.close()
    }

    @Test
    fun elSaldoDelWhatsAppIncluyeLasPiezas(): Unit = runBlocking {
        val r = repo("saldo-piezas")
        val p = r.productById(r.saveProduct(ProductDraft(null, "Pantalla Tab M10", "", null, null, 100_000, 300_000, 5.0, 0.0, "und", true, true, null, "")))!!
        val id = r.saveRepair(lenovo(deposit = 50_000))
        r.addRepairLine(id, p.id, 1.0, 300_000)
        r.setRepairStatus(id, RepairStatus.READY)
        val o = r.repairById(id)!!
        val lines = r.repairLines.value
        // "Debe pagar al retirar": pantalla 3,000 + mano de obra 0 (el presupuesto ya está cubierto) − abono 500 = 2,500.
        val due = RepairInfo.due(o, lines)
        val text = RepairMessages.options(r.settings.value, o, linesTotal = RepairInfo.linesTotal(o, lines)).first { it.title == RepairMessages.READY_TITLE }.text
        assertTrue(text.contains("Saldo pendiente: RD$${"%,.2f".format(due.amount / 100.0)}"), text)
        assertTrue(text.contains("RD$2,500.00"), text)
        // Ya pagado: "Ya está pagado, solo pasa a buscarlo".
        r.addRepairDeposit(id, 250_000, PaymentMethods.CASH)
        val paid = RepairMessages.ready(r.settings.value, r.repairById(id)!!, null, RepairInfo.linesTotal(o, r.repairLines.value))
        assertTrue(paid.contains("Ya está pagado, solo pasa a buscarlo"), paid)
        r.close()
    }

    @Test
    fun cadaMensajeEnSuMomentoYSinCeroDias() {
        val s = AppSettings().copy(businessName = "Bladi Tech", currencySymbol = "RD$")
        fun order(status: String, updated: Long = Time.now()) = com.vitrinapos.db.RepairOrder(1, 1, null, "Ana Gómez", "8095550101", "", "TELEFONO", "Apple", "iPhone 11", "", "",
            "NONE", "", "Batería", "", "", "", 250_000, 50_000, 30_000, null, "", status, "", "", 0, 30, null, null, updated, updated, 1L, null, null, "", "", null, "")
        fun titles(st: String) = RepairMessages.options(s, order(st)).map { it.title }
        // Esperando repuesto: solo el del repuesto (antes salía también "Presupuesto para aprobar").
        assertTrue("Esperando repuesto" in titles(RepairStatus.PARTS))
        assertFalse("Presupuesto para aprobar" in titles(RepairStatus.PARTS))
        // Esperando aprobación: el presupuesto, no el del repuesto.
        assertTrue("Presupuesto para aprobar" in titles(RepairStatus.APPROVAL))
        assertFalse("Esperando repuesto" in titles(RepairStatus.APPROVAL))
        assertTrue("Presupuesto para aprobar" in titles(RepairStatus.DIAGNOSIS))
        assertFalse("Presupuesto para aprobar" in titles(RepairStatus.REPAIRING))
        // Recordatorio: con abandono apagado (0 días) no dice "no retirados en 0 días".
        val old = Time.now() - 20 * 86_400_000L
        val on = RepairMessages.options(s.copy(repairAbandonDays = 90), order(RepairStatus.READY, old)).first { it.title == "Recordatorio para retirar" }.text
        assertTrue(on.contains("no retirados en 90 días"))
        val off = RepairMessages.options(s.copy(repairAbandonDays = 0), order(RepairStatus.READY, old)).first { it.title == "Recordatorio para retirar" }.text
        assertFalse(off.contains("0 días se consideran"), off)
        assertTrue(off.contains("lleva 20 días"))
    }

    @Test
    fun filtrosDelTableroSalenDeLosEstadosDelNegocio() {
        val chips = RepairBoard.chips(RepairStatus.defaults)
        assertEquals(listOf("En el taller", "Diagnóstico", "Por aprobar", "Esperando pieza", "En reparación", "Listos", "Entregados", "⚠ Atrasados"), chips.map { it.label })
        // Renombrados y uno propio: siguen los nombres del negocio.
        val custom = RepairStatus.defaults.map { if (it.key == RepairStatus.PARTS) it.copy(label = "Esperando pieza del proveedor") else it } +
            com.vitrinapos.data.StatusDef("LIMPIEZA", "En limpieza", com.vitrinapos.data.StatusKind.WORK)
        val labels = RepairBoard.chips(custom).map { it.label }
        assertTrue("Esperando pieza del proveedor" in labels && "En limpieza" in labels, labels.toString())
        // Al soltar en una columna: el primer estado de esa columna; en "Entregados hoy", nada (se abre la entrega).
        assertEquals(RepairStatus.DIAGNOSIS, RepairBoard.targetStatus(RepairBoard.Column.CHECK, RepairStatus.defaults))
        assertEquals(RepairStatus.REPAIRING, RepairBoard.targetStatus(RepairBoard.Column.WORK, RepairStatus.defaults))
        assertEquals(RepairStatus.READY, RepairBoard.targetStatus(RepairBoard.Column.READY, RepairStatus.defaults))
        assertNull(RepairBoard.targetStatus(RepairBoard.Column.DELIVERED, RepairStatus.defaults))
    }
}
