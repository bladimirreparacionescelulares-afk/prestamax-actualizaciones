package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ClientCredits
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.adjustPoints
import com.vitrinapos.data.code
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairHandoff
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Repository
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.SaleStatus
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_CHANGE_OFFLINE
import com.vitrinapos.net.NET_LEVEL_OFFLINE_MORE
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Menos cosas que piden internet (nivel de red 40): pagar con saldo a favor o con puntos y entregar en el taller sin
 * internet. Nivel 45: dejar el cambio como saldo a favor sin internet. Una "nube" (otro Repository) y un equipo conectado a ella con una red que se puede cortar, como en
 * [ColaSinInternetTest].
 */
class MenosInternetTest {
    private class Red(val cloud: Repository) : RemoteGateway {
        @Volatile var down = false
        override val knownOffline get() = down
        override suspend fun execute(op: Op, opId: String): JsonElement {
            if (down) throw OfflineException("Sin internet")
            return try { cloud.applyLocalOnce(op, "Caja", "Caja", opId = opId).first } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
        }
        override suspend fun uploadImage(name: String, file: File) {}
    }

    private class Par(val cloud: Repository, val device: Repository, val red: Red) {
        fun pull() {
            val since = device.metaGet("lastSeq")?.toLongOrNull() ?: 0
            val page = cloud.changesPage(since, 1_000_000, false)
            device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
            device.metaPut("lastSeq", page.last.toString())
        }

        suspend fun send() = device.sendOutbox { id, op ->
            try { cloud.applyLocalOnce(op, "Caja", "Caja", opId = id).first to "" } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
        }

        fun audits() = cloud.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList()
    }

    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private fun par(): Par {
        val cloud = Repository(ServerLikePlatform(dir("nube")))
        runBlocking { cloud.updateSettings { it.copy(currencySymbol = "RD$") } }
        val d = dir("equipo")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        val device = Repository(ServerLikePlatform(d))
        val red = Red(cloud)
        device.remote = red
        return Par(cloud, device, red).also { it.pull() }
    }

    private fun draft(name: String, code: String, stock: Double, price: Long) =
        ProductDraft(null, name, code, null, null, price / 2, price, stock, 1.0, "und", true, true, null, "")

    private fun Repository.clientId(name: String) = applyLocal(Op.SaveClient(null, name, "", "", "", "", "")).jsonPrimitive.content.toLong()

    @Test
    fun saldoSinInternetDentroDeLoQueTieneLlegaBien(): Unit = runBlocking {
        val p = par()
        val pid = p.cloud.saveProduct(draft("Arroz", "ARR-1", 50.0, 25_000))
        val cid = p.cloud.clientId("María Pérez")
        p.cloud.applyLocal(Op.GiveClientCredit(cid, 30_000, "Devolución"))
        p.device.openCashSession(0)
        p.pull()
        p.red.down = true
        val client = p.device.db.clientQueries.selectById(cid).executeAsOne()
        // Paga RD$200 con saldo y el resto en efectivo: queda en la cola y aquí le quedan RD$100.
        val sale = p.device.recordSale(listOf(CartLine.of(p.device.productById(pid)!!, 2.0)), client, 0, PaymentMethods.CASH, 30_000, null, creditPay = 20_000)
        assertTrue(sale < 0)
        assertEquals(10_000, p.device.db.clientCreditQueries.balanceOf(cid).executeAsOne())
        // En este equipo no se gasta dos veces lo mismo.
        assertFailsWith<RuleException> {
            p.device.recordSale(listOf(CartLine.of(p.device.productById(pid)!!, 1.0)), client, 0, PaymentMethods.SALDO, 0, null, creditPay = 25_000)
        }
        // La caja cuenta solo el efectivo de la venta (RD$300).
        assertEquals(30_000, p.device.expectedCash(p.device.db.cashSessionQueries.selectOpen(p.device.deviceId).executeAsOne()))
        p.red.down = false
        p.send()
        p.pull()
        assertEquals(emptyList(), p.device.offlineNotices.value)
        val real = p.cloud.db.saleQueries.selectRecent(10).executeAsList().single()
        assertEquals(20_000, real.creditPaid)
        assertEquals(10_000, p.cloud.db.clientCreditQueries.balanceOf(cid).executeAsOne())
        // En el equipo quedan las filas de la nube (sin las provisionales).
        assertEquals(10_000, p.device.db.clientCreditQueries.balanceOf(cid).executeAsOne())
        assertTrue(p.audits().none { it.action == "Saldo a favor por revisar" })
    }

    @Test
    fun saldoGastadoEnDosCajasLaVentaQuedaYLoDeMasPorRevisar(): Unit = runBlocking {
        val p = par()
        val pid = p.cloud.saveProduct(draft("Aceite", "ACE-1", 50.0, 20_000))
        val cid = p.cloud.clientId("María Pérez")
        p.cloud.applyLocal(Op.GiveClientCredit(cid, 15_000, "Devolución"))
        p.cloud.openCashSession(0)
        p.device.openCashSession(0)
        p.pull()
        p.red.down = true
        val client = p.device.db.clientQueries.selectById(cid).executeAsOne()
        // Sin internet usa los RD$150 que el equipo conoce.
        assertTrue(p.device.recordSale(listOf(CartLine.of(p.device.productById(pid)!!, 1.0)), client, 0, PaymentMethods.CASH, 5_000, null, creditPay = 15_000) < 0)
        // Mientras tanto, otra caja (en línea) le cobra RD$100 con su saldo.
        p.cloud.recordSale(listOf(CartLine.of(p.cloud.productById(pid)!!, 1.0)), p.cloud.db.clientQueries.selectById(cid).executeAsOne(), 0, PaymentMethods.CASH, 10_000, null,
            creditPay = 10_000)
        p.red.down = false
        p.send()
        // La venta sin internet no se rechaza: queda como se cobró, el saldo no queda negativo y lo de más queda por revisar.
        assertEquals(emptyList(), p.device.offlineNotices.value)
        val sales = p.cloud.db.saleQueries.selectRecent(10).executeAsList().filter { it.status == SaleStatus.OK }
        assertEquals(2, sales.size)
        assertEquals(listOf(10_000L, 15_000L), sales.map { it.creditPaid }.sorted())
        assertEquals(0, p.cloud.db.clientCreditQueries.balanceOf(cid).executeAsOne())
        val audit = p.audits().single { it.action == "Saldo a favor por revisar" }
        assertTrue(audit.detail.startsWith("María Pérez usó RD$150.00 de saldo sin internet pero solo tenía RD$50.00: RD$100.00 por revisar"), audit.detail)
        p.pull()
        assertEquals(0, p.device.db.clientCreditQueries.balanceOf(cid).executeAsOne())
    }

    @Test
    fun puntosSinInternetYGastadosEnOtraCaja(): Unit = runBlocking {
        val p = par()
        p.cloud.updateSettings { it.copy(currencySymbol = "RD$", taxRate = 0.0) }
        p.cloud.updateSettings { it.copy(loyalty = Loyalty.encode(Loyalty.Config(on = true))) }
        val pid = p.cloud.saveProduct(draft("Leche", "LEC-1", 50.0, 50_000))
        val cid = p.cloud.clientId("Juan Méndez")
        p.cloud.adjustPoints(cid, 600, "Bienvenida")
        p.device.openCashSession(0)
        p.pull()
        p.red.down = true
        val client = p.device.db.clientQueries.selectById(cid).executeAsOne()
        // Usa 500 puntos (RD$500) sin internet: aquí le quedan 100.
        assertTrue(p.device.recordSale(listOf(CartLine.of(p.device.productById(pid)!!, 1.0)), client, 0, Loyalty.METHOD, 0, null, pointsUsed = 500, pointsPay = 50_000) < 0)
        assertEquals(100, p.device.db.pointMoveQueries.balanceOf(cid).executeAsOne())
        assertFailsWith<RuleException> {
            p.device.recordSale(listOf(CartLine.of(p.device.productById(pid)!!, 1.0)), client, 0, PaymentMethods.CASH, 30_000, null, pointsUsed = 200, pointsPay = 20_000)
        }
        // Mientras tanto en la nube le quitan 400 a mano.
        p.cloud.adjustPoints(cid, -400, "Corrección")
        p.red.down = false
        p.send()
        assertEquals(emptyList(), p.device.offlineNotices.value)
        assertEquals(1, p.cloud.db.saleQueries.selectRecent(10).executeAsList().size)
        // Tenía 200: se le quitan 200 (nunca queda negativo) y los otros 300 quedan por revisar.
        assertTrue(p.cloud.db.pointMoveQueries.balanceOf(cid).executeAsOne() >= 0)
        val audit = p.audits().single { it.action == "Puntos por revisar" }
        assertTrue(audit.detail.contains("usó 500 puntos sin internet pero solo tenía 200: 300 puntos (RD$300.00) por revisar"), audit.detail)
    }

    @Test
    fun tallerEntregadoSinInternetLlegaComoUnaVenta(): Unit = runBlocking {
        val p = par()
        val cargador = p.cloud.saveProduct(draft("Cargador tipo C", "CRG-1", 5.0, 45_000))
        val cid = p.cloud.clientId("Milicen Ramos")
        val rid = p.cloud.saveRepair(RepairDraft(clientId = cid, clientName = "Milicen Ramos", clientPhone = "809-555-0142", brand = "OUKITEL", model = "C61",
            problem = "Pantalla", estimate = 130_000))
        p.cloud.setRepairStatus(rid, RepairStatus.READY)
        p.device.openCashSession(0)
        p.pull()
        p.red.down = true
        val labor = CartLine(null, "Reparación OUKITEL", "", 1.0, 50_000, 0, true, null, false)
        val lines = listOf(labor, CartLine.of(p.device.productById(cargador)!!))
        // Antes pedía internet; ahora espera en la cola como una venta, con número provisional.
        assertTrue(OfflineQueue.allowed(Op.DeliverRepair(rid, lines, true, PaymentMethods.CASH, 95_000, "", "d", null, "u")))
        val saleId = p.device.deliverRepair(rid, lines, true, PaymentMethods.CASH, 100_000)
        val local = p.device.saleById(saleId)!!
        assertTrue(local.number < 0, "venta pendiente: ${local.number}")
        assertEquals(RepairStatus.DELIVERED, p.device.repairById(rid)!!.status)
        assertEquals(4.0, p.device.productById(cargador)!!.stock)
        val queued = Op.json.decodeFromString(Op.serializer(), p.device.db.syncQueries.outboxAll().executeAsList().single().payload) as Op.DeliverRepair
        assertTrue(queued.offline); assertTrue(queued.at != null)
        assertTrue(OfflineQueue.needsNewPrincipal(queued))
        assertTrue(NET_LEVEL >= NET_LEVEL_OFFLINE_MORE)
        p.red.down = false
        p.send()
        p.pull()
        assertEquals(emptyList(), p.device.offlineNotices.value)
        val o = p.cloud.repairById(rid)!!
        assertEquals(RepairStatus.DELIVERED, o.status)
        val sale = p.cloud.saleById(o.saleId!!)!!
        assertTrue(sale.number > 0)
        assertEquals(95_000, sale.total)
        assertEquals(4.0, p.cloud.productById(cargador)!!.stock)
        // En el equipo: la venta de la nube y ninguna pendiente.
        assertTrue(p.device.db.saleQueries.selectRecent(10).executeAsList().none { it.number < 0 })
        assertEquals(4.0, p.device.productById(cargador)!!.stock)
    }

    @Test
    fun tallerEntregadoSinInternetYEnOtroEquipoNoMueveElInventarioDosVeces(): Unit = runBlocking {
        val p = par()
        val cargador = p.cloud.saveProduct(draft("Cargador tipo C", "CRG-1", 5.0, 45_000))
        val cid = p.cloud.clientId("Milicen Ramos")
        val rid = p.cloud.saveRepair(RepairDraft(clientId = cid, clientName = "Milicen Ramos", clientPhone = "809-555-0142", brand = "OUKITEL", model = "C61",
            problem = "Pantalla", estimate = 130_000))
        p.cloud.setRepairStatus(rid, RepairStatus.READY)
        p.cloud.openCashSession(0)
        p.device.openCashSession(0)
        p.pull()
        p.red.down = true
        val labor = CartLine(null, "Reparación OUKITEL", "", 1.0, 50_000, 0, true, null, false)
        p.device.deliverRepair(rid, listOf(labor, CartLine.of(p.device.productById(cargador)!!)), true, PaymentMethods.CASH, 95_000)
        // Mientras tanto, otro equipo (en línea) la entregó con el cargador.
        p.cloud.deliverRepair(rid, listOf(labor, CartLine.of(p.cloud.productById(cargador)!!)), true, PaymentMethods.CASH, 95_000)
        val moves = p.cloud.db.stockMoveQueries.selectByProduct(cargador).executeAsList().count { it.type == MoveType.SALE }
        assertEquals(4.0, p.cloud.productById(cargador)!!.stock)
        p.red.down = false
        p.send()
        // No se rechaza (el dinero entró): queda una venta más, sin mover el inventario otra vez, y "para revisar".
        assertEquals(emptyList(), p.device.offlineNotices.value)
        assertEquals(4.0, p.cloud.productById(cargador)!!.stock)
        assertEquals(moves, p.cloud.db.stockMoveQueries.selectByProduct(cargador).executeAsList().count { it.type == MoveType.SALE })
        assertEquals(2, p.cloud.db.saleQueries.selectRecent(10).executeAsList().count { it.status == SaleStatus.OK })
        val audit = p.audits().single { it.action == "Entrega del taller para revisar" }
        assertTrue(audit.detail.contains("ya estaba entregada en otro equipo") && audit.detail.contains("RD$950.00"), audit.detail)
        // La orden sigue con la venta del otro equipo.
        val first = p.cloud.repairById(rid)!!.saleId
        assertTrue(p.cloud.saleById(first!!)!!.number > 0)
        p.pull()
        assertEquals(4.0, p.device.productById(cargador)!!.stock)
    }

    @Test
    fun variosEquiposJuntosSinInternet(): Unit = runBlocking {
        val p = par()
        val cid = p.cloud.clientId("Milicen Ramos")
        fun repair(brand: String) = runBlocking {
            p.cloud.saveRepair(RepairDraft(clientId = cid, clientName = "Milicen Ramos", clientPhone = "809-555-0142", brand = brand, model = "X",
                problem = "Pantalla", estimate = 100_000)).also { p.cloud.setRepairStatus(it, RepairStatus.READY) }
        }
        val a = repair("OUKITEL"); val b = repair("Lenovo")
        p.cloud.openCashSession(0)
        p.device.openCashSession(0)
        p.pull()
        p.red.down = true
        fun h(id: Long, price: Long) = RepairHandoff(id, listOf(CartLine(null, "Reparación", "", 1.0, price, 0, true, null, false)), true)
        val saleId = p.device.deliverRepairs(listOf(h(a, 50_000), h(b, 80_000)), PaymentMethods.CASH, 130_000)
        assertTrue(p.device.saleById(saleId)!!.number < 0)
        // Mientras tanto, la de Lenovo se entregó en otro equipo.
        p.cloud.deliverRepair(b, h(b, 80_000).lines, true, PaymentMethods.CASH, 80_000)
        p.red.down = false
        p.send()
        assertEquals(emptyList(), p.device.offlineNotices.value)
        assertEquals(RepairStatus.DELIVERED, p.cloud.repairById(a)!!.status)
        val audit = p.audits().single { it.action == "Entrega del taller para revisar" }
        assertTrue(audit.detail.contains(p.cloud.repairById(b)!!.code), audit.detail)
        assertTrue(p.cloud.repairById(a)!!.saleId != p.cloud.repairById(b)!!.saleId)
    }

    @Test
    fun cambioComoSaldoSinInternetLlegaYLaCajaCuadraIgual(): Unit = runBlocking {
        val p = par()
        val pid = p.cloud.saveProduct(draft("Arroz", "ARR-1", 50.0, 25_000))
        val cid = p.cloud.clientId("María Pérez")
        p.cloud.applyLocal(Op.GiveClientCredit(cid, 2_000, "Devolución"))
        p.device.openCashSession(0)
        p.pull()
        p.red.down = true
        val client = p.device.db.clientQueries.selectById(cid).executeAsOne()
        // Compra RD$250, da RD$300 y deja los RD$50 de cambio como saldo: antes pedía internet, ahora queda en la cola.
        val sale = p.device.recordSale(listOf(CartLine.of(p.device.productById(pid)!!, 1.0)), client, 0, PaymentMethods.CASH, 30_000, null, keepChange = true)
        assertTrue(sale < 0)
        assertEquals(0, p.device.saleById(sale)!!.changeDue)
        // En el equipo ya se ve: el saldo sube y la caja tiene los RD$300 (la venta y el cambio guardado).
        assertEquals(7_000, p.device.db.clientCreditQueries.balanceOf(cid).executeAsOne())
        val session = p.device.db.cashSessionQueries.selectOpen(p.device.deviceId).executeAsOne()
        assertEquals(30_000, p.device.expectedCash(session))
        val queued = Op.json.decodeFromString(Op.serializer(), p.device.db.syncQueries.outboxAll().executeAsList().single().payload) as Op.RecordSale
        assertTrue(queued.offline && queued.keepChange)
        // Uno principal de antes no la recibe: espera en la cola hasta que lo actualicen.
        assertTrue(OfflineQueue.needsChangePrincipal(queued))
        assertTrue(!OfflineQueue.needsChangePrincipal(queued.copy(offline = false)))
        assertEquals(45, NET_LEVEL_CHANGE_OFFLINE); assertTrue(NET_LEVEL >= NET_LEVEL_CHANGE_OFFLINE)
        p.red.down = false
        p.send()
        p.pull()
        assertEquals(emptyList(), p.device.offlineNotices.value)
        val real = p.cloud.db.saleQueries.selectRecent(10).executeAsList().single()
        assertTrue(real.number > 0)
        assertEquals(0, real.changeDue)
        assertEquals(7_000, p.cloud.db.clientCreditQueries.balanceOf(cid).executeAsOne())
        assertEquals(30_000, p.cloud.expectedCash(p.cloud.db.cashSessionQueries.selectOpen(p.device.deviceId).executeAsOne()))
        // En el equipo quedan las filas de la nube (sin las provisionales): el saldo y la caja no se cuentan dos veces.
        assertEquals(7_000, p.device.db.clientCreditQueries.balanceOf(cid).executeAsOne())
        assertEquals(30_000, p.device.expectedCash(p.device.db.cashSessionQueries.selectOpen(p.device.deviceId).executeAsOne()))
        assertTrue(p.device.db.cashSessionQueries.movesBySession(session.id).executeAsList().none { it.id < 0 })
        assertTrue(p.audits().none { it.action == "Saldo a favor por revisar" })
    }

    @Test
    fun cambioComoSaldoConSaldoUsadoSinInternet(): Unit = runBlocking {
        val p = par()
        val pid = p.cloud.saveProduct(draft("Aceite", "ACE-1", 50.0, 40_000))
        val cid = p.cloud.clientId("Juan Méndez")
        p.cloud.applyLocal(Op.GiveClientCredit(cid, 10_000, "Devolución"))
        p.device.openCashSession(0)
        p.pull()
        p.red.down = true
        val client = p.device.db.clientQueries.selectById(cid).executeAsOne()
        // Paga RD$100 con saldo, da RD$500 por los RD$300 que faltan y deja los RD$200 de cambio como saldo.
        val sale = p.device.recordSale(listOf(CartLine.of(p.device.productById(pid)!!, 1.0)), client, 0, PaymentMethods.CASH, 50_000, null,
            creditPay = 10_000, keepChange = true)
        assertTrue(sale < 0)
        assertEquals(20_000, p.device.db.clientCreditQueries.balanceOf(cid).executeAsOne())
        val local = p.device.db.clientCreditQueries.byClient(cid).executeAsList().filter { it.saleId == sale }
        assertEquals(listOf(ClientCredits.CHANGE to 20_000L, ClientCredits.USED to 0L), local.sortedBy { it.kind }.map { it.kind to it.balance })
        assertEquals(50_000, p.device.expectedCash(p.device.db.cashSessionQueries.selectOpen(p.device.deviceId).executeAsOne()))
        p.red.down = false
        p.send()
        p.pull()
        assertEquals(emptyList(), p.device.offlineNotices.value)
        assertEquals(20_000, p.cloud.db.clientCreditQueries.balanceOf(cid).executeAsOne())
        assertEquals(20_000, p.device.db.clientCreditQueries.balanceOf(cid).executeAsOne())
        assertEquals(50_000, p.cloud.expectedCash(p.cloud.db.cashSessionQueries.selectOpen(p.device.deviceId).executeAsOne()))
        assertEquals(50_000, p.device.expectedCash(p.device.db.cashSessionQueries.selectOpen(p.device.deviceId).executeAsOne()))
    }

    @Test
    fun cambioComoSaldoSinInternetYElClienteYaNoExiste(): Unit = runBlocking {
        val p = par()
        val pid = p.cloud.saveProduct(draft("Arroz", "ARR-1", 50.0, 25_000))
        val cid = p.cloud.clientId("María Pérez")
        p.device.openCashSession(0)
        p.pull()
        p.red.down = true
        val client = p.device.db.clientQueries.selectById(cid).executeAsOne()
        assertTrue(p.device.recordSale(listOf(CartLine.of(p.device.productById(pid)!!, 1.0)), client, 0, PaymentMethods.CASH, 30_000, null, keepChange = true) < 0)
        // Mientras tanto, en otro equipo eliminan el cliente (no tenía historial).
        p.cloud.applyLocal(Op.DeleteClient(cid))
        p.red.down = false
        p.send()
        p.pull()
        // La venta no se rechaza (el dinero entró): el cambio se cuenta en la caja y queda por revisar.
        assertEquals(emptyList(), p.device.offlineNotices.value)
        val real = p.cloud.db.saleQueries.selectRecent(10).executeAsList().single()
        assertTrue(real.number > 0)
        assertEquals(30_000, p.cloud.expectedCash(p.cloud.db.cashSessionQueries.selectOpen(p.device.deviceId).executeAsOne()))
        assertEquals(30_000, p.device.expectedCash(p.device.db.cashSessionQueries.selectOpen(p.device.deviceId).executeAsOne()))
        val audit = p.audits().single { it.action == "Saldo a favor por revisar" }
        assertTrue(audit.detail.startsWith("María Pérez dejó RD$50.00 de cambio como saldo sin internet, pero el cliente ya no existe"), audit.detail)
    }
}
