package com.vitrinapos

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PartFate
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairHandoff
import com.vitrinapos.data.RepairReturns
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.RepairsTogether
import com.vitrinapos.data.Repository
import com.vitrinapos.data.ReturnLine
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.code
import com.vitrinapos.db.Product
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_REPAIRS_TOGETHER
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.minus
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Cobrar juntos varios equipos del mismo cliente (85): una sola venta con lo de cada orden; cada orden queda entregada con
 * esa venta, su garantía, su historial, sus piezas (las que vuelven y las mermas) y su abono descontado. El inventario,
 * la caja y los abonos quedan igual que si se entregaran uno por uno. Todo o nada.
 */
class TallerJuntosTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 18.0, pricesIncludeTax = true, currencySymbol = "RD$", requireCash = true))
        val admin = r.saveUser(null, "Bladimir", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        r.openCashSession(100_000)
    }

    private suspend fun Repository.part(name: String, cost: Long, price: Long, stock: Double) =
        productById(saveProduct(ProductDraft(null, name, "", null, null, cost, price, stock, 0.0, "und", true, true, null, "")))!!

    /** Tres órdenes de Milicen: OUKITEL (reparado, con pieza), Lenovo (reparado, con abono) y Samsung (sin reparar, abono que ya estaba en la caja). */
    private class Scene(val r: Repository, val pantalla: Product, val bateria: Product, val cargador: Product, val a: Long, val b: Long, val c: Long, val client: Long) {
        fun labor(id: Long, name: String, price: Long) = CartLine(null, "$name ${r.db.repairQueries.selectById(id).executeAsOne().code}", "", 1.0, price, 0, true, null, false)
        val batteryLine get() = r.db.repairQueries.linesOf(c).executeAsList().single().id
        val handoffs get() = listOf(
            RepairHandoff(a, listOf(labor(a, "Reparación OUKITEL", 50_000), CartLine.of(cargador)), true),
            RepairHandoff(b, listOf(labor(b, "Reparación Lenovo", 80_000)), true),
            RepairHandoff(c, listOf(labor(c, "Diagnóstico Samsung", 30_000)), false, listOf(PartFate(batteryLine, back = false))),
        )
    }

    private suspend fun scene(name: String): Scene {
        val r = repo(name)
        val pantalla = r.part("Pantalla", 40_000, 80_000, 3.0)
        val bateria = r.part("Batería Samsung", 25_000, 60_000, 2.0)
        val cargador = r.part("Cargador tipo C", 20_000, 45_000, 5.0)
        val client = r.saveClient(null, "Milicen Ramos", "809-555-0142", "", "", "", "")
        val a = r.saveRepair(RepairDraft(clientId = client, clientName = "Milicen Ramos", clientPhone = "809-555-0142", brand = "OUKITEL", model = "C61 Pro",
            problem = "Pantalla", estimate = 130_000))
        r.addRepairLine(a, pantalla.id, 1.0, 80_000)
        r.setRepairStatus(a, RepairStatus.READY)
        val b = r.saveRepair(RepairDraft(clientId = client, clientName = "Milicen Ramos", clientPhone = "809-555-0142", brand = "Lenovo", model = "Tab K10",
            problem = "Pantalla", estimate = 230_000, deposit = 50_000))
        r.addRepairLine(b, pantalla.id, 1.0, 150_000)
        r.setRepairStatus(b, RepairStatus.READY)
        val yesterday = Time.local(Time.now()).date.minus(DatePeriod(days = 1))
        val c = r.saveRepair(RepairDraft(clientId = client, clientName = "Milicen Ramos", clientPhone = "809-555-0142", brand = "Samsung", model = "A10",
            problem = "No enciende", diagnosisFee = 30_000, deposit = 20_000), PaymentMethods.IN_DRAWER, yesterday)
        r.addRepairLine(c, bateria.id, 1.0, 60_000)
        r.setRepairStatus(c, RepairStatus.NOT_REPAIRED)
        return Scene(r, pantalla, bateria, cargador, a, b, c, client)
    }

    private fun Repository.salesCount() = db.saleQueries.selectRecent(1000).executeAsList().size

    @Test
    fun juntosQuedaIgualQueUnoPorUnoPeroEnUnaSolaVenta(): Unit = runBlocking {
        // Uno por uno (como siempre)…
        val one = scene("juntos-uno")
        val singles = one.handoffs.map { h ->
            val due = one.r.totalsFor(h.lines + (if (h.repaired) one.r.repairLinesOf(h.id).map { com.vitrinapos.data.RepairLines.cartLine(it) } else emptyList()), 0).total -
                one.r.repairById(h.id)!!.deposit
            one.r.deliverRepair(h.id, h.lines, h.repaired, PaymentMethods.CASH, due, "", h.fates)
        }
        // …y juntos.
        val all = scene("juntos-todos")
        val before = all.r.salesCount()
        val saleId = all.r.deliverRepairs(all.handoffs, PaymentMethods.CASH, 1_000_000, "Retiró su hermana")
        assertEquals(before + 1, all.r.salesCount(), "una sola venta")
        val sale = all.r.saleById(saleId)!!
        val oneSales = singles.map { one.r.saleById(it)!! }
        assertEquals(oneSales.sumOf { it.total }, sale.total, "lo cobrado es lo mismo")
        assertEquals(oneSales.sumOf { it.gross }, sale.gross)
        assertEquals(oneSales.sumOf { it.costTotal }, sale.costTotal)
        assertTrue(kotlin.math.abs(oneSales.sumOf { it.tax } - sale.tax) <= 2, "el ITBIS (redondeo de centavos)")
        assertEquals(1_000_000 - sale.total, sale.changeDue)
        assertEquals("Milicen Ramos", sale.clientName)
        assertEquals(all.client, sale.clientId)
        // Cada orden: entregada con esa venta, su total, su garantía y su línea en el historial.
        for ((x, y) in listOf(one.a to all.a, one.b to all.b, one.c to all.c)) {
            val o1 = one.r.repairById(x)!!
            val o2 = all.r.repairById(y)!!
            assertEquals(RepairStatus.DELIVERED, o2.status)
            assertEquals(saleId, o2.saleId)
            assertEquals(o1.total, o2.total)
            assertEquals(o1.warrantyDays, o2.warrantyDays)
            val ev = all.r.repairEvents(y).single { it.status == RepairStatus.DELIVERED }
            assertEquals(RepairStatus.DELIVERED, ev.status)
            assertTrue(ev.note.contains("Retiró su hermana"), ev.note)
        }
        assertEquals(30, all.r.repairById(all.a)!!.warrantyDays)
        assertEquals(0, all.r.repairById(all.c)!!.warrantyDays, "sin reparar: sin garantía")
        assertTrue(all.r.repairEvents(all.c).single { it.status == RepairStatus.DELIVERED }.note.startsWith("Sin reparar"))
        // El inventario: igual que uno por uno (la pantalla no se descuenta otra vez; el cargador sale con la venta; la batería es merma).
        for (p in listOf(all.pantalla to one.pantalla, all.bateria to one.bateria, all.cargador to one.cargador)) assertEquals(one.r.stockAt(p.second.id), all.r.stockAt(p.first.id), p.first.name)
        assertEquals(1.0, all.r.stockAt(all.pantalla.id))
        assertEquals(4.0, all.r.stockAt(all.cargador.id))
        assertEquals(1.0, all.r.stockAt(all.bateria.id))
        val losses = all.r.lossesBetween(0, Long.MAX_VALUE)
        assertEquals(1, losses.size)
        assertTrue(losses.single().note.contains(all.r.repairById(all.c)!!.code))
        assertEquals(one.r.db.stockMoveQueries.selectByProduct(one.cargador.id).executeAsList().map { it.type to it.qty },
            all.r.db.stockMoveQueries.selectByProduct(all.cargador.id).executeAsList().map { it.type to it.qty })
        // La caja: lo mismo que uno por uno (el abono que ya estaba en la caja no se cuenta otra vez).
        val s1 = one.r.db.cashSessionQueries.selectOpen(one.r.deviceId).executeAsOne()
        val s2 = all.r.db.cashSessionQueries.selectOpen(all.r.deviceId).executeAsOne()
        assertEquals(one.r.expectedCashNow(s1), all.r.expectedCashNow(s2))
        // Los abonos de las dos órdenes se descontaron de lo suyo ("menos abono").
        val items = all.r.saleItems(saleId)
        val lenovo = all.r.repairById(all.b)!!
        val samsung = all.r.repairById(all.c)!!
        assertEquals(30_000, items.single { it.name.contains("menos abono ${lenovo.code}") }.price)
        assertEquals(10_000, items.single { it.name.contains("menos abono ${samsung.code}") }.price)
        // El ticket se agrupa por equipo, en el orden de la venta.
        val orders = all.r.repairsOfSale(saleId)
        assertEquals(listOf(all.a, all.b, all.c), orders.map { it.id })
        val groups = RepairsTogether.groups(items.map { RepairsTogether.Item(it, it.name, it.code) }, orders)
        assertEquals(listOf(3, 2, 1), groups.map { it.second.size })
        assertTrue(groups[0].second.any { it.productId == all.cargador.id })
        assertTrue(groups[1].second.any { it.productId == all.pantalla.id && it.price == 150_000L })
        // El reporte del taller cuenta cada equipo aparte.
        val rep = all.r.workshopReport(Time.now())
        assertEquals(3, rep.delivered)
        assertEquals(one.r.workshopReport(Time.now()).charged, rep.charged)
        one.r.close(); all.r.close()
    }

    @Test
    fun todoONada(): Unit = runBlocking {
        val sc = scene("juntos-nada")
        val r = sc.r
        val before = r.salesCount()
        // El Lenovo ya se entregó solo: la entrega junta no entrega ninguna (ni la merma de la batería del Samsung).
        r.deliverRepair(sc.b, sc.handoffs[1].lines, true, PaymentMethods.CASH, 1_000_000)
        val afterOne = r.salesCount()
        assertEquals(before + 1, afterOne)
        val e = assertFailsWith<Exception> { r.deliverRepairs(listOf(sc.handoffs[2], sc.handoffs[0], sc.handoffs[1]), PaymentMethods.CASH, 1_000_000) }
        assertTrue(e.message!!.contains("ya fue entregada"), e.message)
        assertEquals(afterOne, r.salesCount())
        assertFalse(RepairStatus.isClosed(r.repairById(sc.a)!!.status))
        assertFalse(RepairStatus.isClosed(r.repairById(sc.c)!!.status))
        assertEquals(1.0, r.stockAt(sc.bateria.id), "la batería sigue en la orden")
        assertEquals(1, r.repairLinesOf(sc.c).size)
        assertTrue(r.lossesBetween(0, Long.MAX_VALUE).isEmpty())
        assertEquals(5.0, r.stockAt(sc.cargador.id))
        // Un abono mayor que lo de su orden tampoco deja entregar las demás.
        val big = r.saveRepair(RepairDraft(clientId = sc.client, clientName = "Milicen Ramos", brand = "Moto", model = "G8", problem = "x", estimate = 10_000, deposit = 90_000))
        val bad = RepairHandoff(big, listOf(CartLine(null, "Reparación", "", 1.0, 10_000, 0, false, null, false)), true)
        val withBig = r.salesCount()
        val e2 = assertFailsWith<Exception> { r.deliverRepairs(listOf(sc.handoffs[2], bad), PaymentMethods.CASH, 1_000_000) }
        assertTrue(e2.message!!.contains("abono es mayor"), e2.message)
        assertTrue(r.lossesBetween(0, Long.MAX_VALUE).isEmpty())
        assertFalse(RepairStatus.isClosed(r.repairById(sc.c)!!.status))
        // Otro cliente: no se juntan.
        val other = r.saveRepair(RepairDraft(clientName = "Andrés Núñez", clientPhone = "809-222-3333", brand = "Apple", model = "XS", problem = "x", estimate = 10_000))
        r.setRepairStatus(other, RepairStatus.READY)
        assertFailsWith<RuleException> {
            r.deliverRepairs(listOf(sc.handoffs[0], RepairHandoff(other, listOf(CartLine(null, "Reparación", "", 1.0, 10_000, 0, false, null, false)), true)), PaymentMethods.CASH, 1_000_000)
        }
        // Repetida.
        assertFailsWith<RuleException> { r.deliverRepairs(listOf(sc.handoffs[0], sc.handoffs[0]), PaymentMethods.CASH, 1_000_000) }
        assertEquals(withBig, r.salesCount())
        r.close()
    }

    @Test
    fun devolucionYGarantiaDeUnaDeLasOrdenes(): Unit = runBlocking {
        val sc = scene("juntos-devolucion")
        val r = sc.r
        val saleId = r.deliverRepairs(sc.handoffs.take(2), PaymentMethods.CASH, 1_000_000)
        // Devolver el cargador (de la orden del OUKITEL) en la venta compartida.
        val item = r.saleItems(saleId).single { it.productId == sc.cargador.id }
        r.returnSale(saleId, listOf(ReturnLine(item.id, 1.0)), "No le sirvió", PaymentMethods.CASH)
        assertEquals(5.0, r.stockAt(sc.cargador.id))
        assertEquals(1, r.returnsBySale(saleId).size)
        // La garantía de una de las órdenes sigue vigente y se reingresa sola.
        val a = r.repairById(sc.a)!!
        assertTrue(RepairReturns.warrantyActive(a))
        assertTrue(RepairReturns.warrantyActive(r.repairById(sc.b)!!))
        val w = r.saveRepair(RepairReturns.prefill(a, RepairDraft(), RepairReturns.WARRANTY))
        val back = r.repairById(w)!!
        assertEquals(sc.a, back.prevId)
        assertEquals(RepairReturns.WARRANTY, back.returnKind)
        // La otra orden de la venta no cambia.
        assertEquals(RepairStatus.DELIVERED, r.repairById(sc.b)!!.status)
        r.close()
    }

    @Test
    fun abonosQuePaganTodoSinVenta(): Unit = runBlocking {
        val r = repo("juntos-pagado")
        val client = r.saveClient(null, "Ana", "8095550000", "", "", "", "")
        val a = r.saveRepair(RepairDraft(clientId = client, clientName = "Ana", brand = "Apple", model = "11", problem = "x", estimate = 10_000, deposit = 10_000))
        val b = r.saveRepair(RepairDraft(clientId = client, clientName = "Ana", brand = "Apple", model = "12", problem = "x", estimate = 20_000, deposit = 20_000))
        val before = r.salesCount()
        val line = { p: Long -> CartLine(null, "Reparación", "", 1.0, p, 0, false, null, false) }
        val id = r.deliverRepairs(listOf(RepairHandoff(a, listOf(line(10_000)), true), RepairHandoff(b, listOf(line(20_000)), true)), PaymentMethods.CASH, 0)
        assertEquals(0L, id, "nada que cobrar: no se hace una venta vacía")
        assertEquals(before, r.salesCount())
        // Cada una queda con la venta de su abono, como sola.
        assertEquals(r.repairDeposits(r.repairById(a)!!).last().saleId, r.repairById(a)!!.saleId)
        assertEquals(r.repairDeposits(r.repairById(b)!!).last().saleId, r.repairById(b)!!.saleId)
        r.close()
    }

    @Test
    fun elMismoClientePorElClienteOPorElTelefono(): Unit = runBlocking {
        val r = repo("juntos-cliente")
        val client = r.saveClient(null, "Milicen Ramos", "809-555-0142", "", "", "", "")
        val a = r.repairById(r.saveRepair(RepairDraft(clientId = client, clientName = "Milicen Ramos", brand = "OUKITEL", problem = "x")))!!
        val b = r.repairById(r.saveRepair(RepairDraft(clientId = client, clientName = "Milicen", brand = "Lenovo", problem = "x")))!!
        // Escrito otra vez a mano (la recepción le crea otro cliente): por el teléfono, escrito como sea.
        val c = r.repairById(r.saveRepair(RepairDraft(clientName = "Pedro", clientPhone = "(809) 222-3333", brand = "LG", problem = "x")))!!
        val d = r.repairById(r.saveRepair(RepairDraft(clientName = "Pedro Gómez", clientPhone = "1 809 222 3333", brand = "ZTE", problem = "x")))!!
        // Sin teléfono no se juntan aunque se llamen igual.
        val e = r.repairById(r.saveRepair(RepairDraft(clientName = "Juan", brand = "Moto", problem = "x")))!!
        val f = r.repairById(r.saveRepair(RepairDraft(clientName = "Juan", brand = "Moto", problem = "x")))!!
        assertTrue(RepairsTogether.sameClient(a, b))
        assertTrue(RepairsTogether.sameClient(c, d))
        assertFalse(RepairsTogether.sameClient(a, c))
        assertFalse(RepairsTogether.sameClient(e, f))
        assertTrue(c.clientId != d.clientId, "cada recepción escrita a mano crea su cliente")
        val all = r.repairs.value.ifEmpty { r.db.repairQueries.selectAll().executeAsList() }
        val counts = RepairsTogether.counts(all)
        assertEquals(2, counts[a.id]); assertEquals(2, counts[c.id])
        assertEquals(null, counts[e.id])
        assertEquals(listOf(a.id, b.id), RepairsTogether.openOf(a, all).map { it.id })
        assertEquals("Milicen tiene 2 equipos", RepairsTogether.chipText(a, 2))
        assertEquals("Milicen Ramos tiene 3 equipos en el taller", RepairsTogether.askTitle(a, 3))
        assertEquals("OUKITEL", RepairsTogether.shortDevice(a))
        // Uno entregado ya no cuenta.
        r.setRepairStatus(b.id, RepairStatus.READY)
        r.deliverRepair(b.id, emptyList(), true, PaymentMethods.CASH, 0)
        assertEquals(null, RepairsTogether.counts(r.db.repairQueries.selectAll().executeAsList())[a.id])
        r.close()
    }

    @Test
    fun permisosRedYReintento(): Unit = runBlocking {
        val op = Op.DeliverRepairs(listOf(RepairHandoff(1, emptyList(), true)), PaymentMethods.CASH, 0, "", "d", null, "u")
        // El mismo permiso que entregar uno; el usuario lo pone quien recibe la operación.
        assertEquals(listOf(Permission.WORKSHOP_DELIVER), OpRules.permissionFor(op))
        assertEquals(OpRules.permissionFor(Op.DeliverRepair(1, emptyList(), true, PaymentMethods.CASH, 0, "", "d", null, "u")), OpRules.permissionFor(op))
        val stamped = OpRules.stamp(op, null, "caja-1") as Op.DeliverRepairs
        assertEquals("caja-1", stamped.deviceId)
        assertEquals("Dueño", stamped.userName)
        // Como la entrega de uno: espera en la cola sin internet como una venta (nivel de red 40).
        assertEquals(OfflineQueue.allowed(Op.DeliverRepair(1, emptyList(), true, PaymentMethods.CASH, 0, "", "d", null, "u")), OfflineQueue.allowed(op))
        assertTrue(OfflineQueue.allowed(op))
        // Un principal de antes no la conoce.
        assertTrue(RepairsTogether.needsNewPrincipal(op))
        assertTrue(NET_LEVEL >= NET_LEVEL_REPAIRS_TOGETHER)
        assertEquals(34, NET_LEVEL_REPAIRS_TOGETHER)
        // Viaja por la red y vuelve igual.
        val json = Op.json.encodeToString(Op.serializer(), op)
        assertTrue(json.contains("repairsDeliver"))
        assertEquals(op, Op.json.decodeFromString(Op.serializer(), json))
        // Reenviada con el mismo identificador (se cortó la red): no se cobra ni se entrega dos veces.
        val sc = scene("juntos-reintento")
        val real = Op.DeliverRepairs(sc.handoffs, PaymentMethods.CASH, 1_000_000, "", sc.r.deviceId, null, "Bladimir")
        val before = sc.r.salesCount()
        val first = sc.r.applyLocal(real, opId = "op-juntos-1")
        val again = sc.r.applyLocal(real, opId = "op-juntos-1")
        assertEquals(first, again)
        assertEquals(before + 1, sc.r.salesCount())
        assertEquals(1, sc.r.lossesBetween(0, Long.MAX_VALUE).size)
        assertEquals(MoveType.LOSS, sc.r.lossesBetween(0, Long.MAX_VALUE).single().type)
        sc.r.close()
    }
}
