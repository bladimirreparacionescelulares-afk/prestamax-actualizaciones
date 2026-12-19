package com.vitrinapos

import com.vitrinapos.data.AskPrice
import com.vitrinapos.data.AskPrices
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.HeldSales
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PartFate
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RepairCharge
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairDue
import com.vitrinapos.data.RepairLines
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Repository
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.SaleDetail
import com.vitrinapos.data.Time
import com.vitrinapos.data.WorkshopReport
import com.vitrinapos.data.asksPrice
import com.vitrinapos.data.charge
import com.vitrinapos.data.code
import com.vitrinapos.data.due
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_WORKSHOP
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Servicios con "Precio y costo al vender" (liberaciones) y las piezas y servicios dentro de la orden del taller: el costo
 * de cada venta en la ganancia, la pieza que sale del inventario al agregarla (y vuelve o va a mermas), la entrega sin
 * descontar otra vez, lo que debe al retirar, el reporte, la sincronización, los permisos y el nivel de la red.
 */
class TallerPiezasTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String = "taller-piezas"): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false))
    }

    private fun draft(name: String, cost: Long, price: Long, stock: Double = 0.0, service: Boolean = false, ask: AskPrice? = null) =
        ProductDraft(null, name, "", null, null, cost, price, stock, 0.0, if (service) "servicio" else "und", true, !service, null, "", isService = service, askPrice = ask)

    private suspend fun Repository.add(d: ProductDraft) = productById(saveProduct(d))!!

    private suspend fun Repository.order(estimate: Long = 620_000, deposit: Long = 100_000): Long =
        saveRepair(RepairDraft(clientName = "Juan Pérez", brand = "Samsung", model = "A15", problem = "Cambio de pantalla", estimate = estimate, deposit = deposit))

    // ---------------- A · Precio y costo al vender ----------------

    @Test
    fun servicioConPrecioYCostoAlVenderGuardaElCostoDeCadaVenta(): Unit = runBlocking {
        val r = repo("liberar")
        val lib = r.add(draft("Liberar Red Doctor SIM", 120_000, 200_000, service = true, ask = AskPrice(true, "Modelo / IMEI")))
        assertTrue(lib.asksPrice)
        assertEquals("Modelo / IMEI", lib.askDetail)
        // Un producto (no servicio) nunca queda con precio al vender.
        val prod = r.add(draft("Cargador", 30_000, 60_000, 5.0, ask = AskPrice(true, "x")))
        assertEquals(0, prod.askPrice)
        // Dos ventas con distinto costo y precio: cada línea con el suyo y su detalle.
        val s1 = r.recordSale(listOf(AskPrices.line(lib, 220_000, 135_000, "Samsung A15 · 356789101234567")), null, 0, PaymentMethods.CASH, 220_000, null)
        val s2 = r.recordSale(listOf(AskPrices.line(lib, 300_000, 190_000, "iPhone 12")), null, 0, PaymentMethods.CASH, 300_000, null)
        val i1 = r.saleItems(s1).single()
        assertEquals(135_000, i1.cost)
        assertEquals(220_000, i1.price)
        assertEquals("Samsung A15 · 356789101234567", i1.detail)
        assertEquals(135_000, r.saleById(s1)!!.costTotal)
        // La ganancia de los reportes usa el costo real de cada una: 850 + 1,100.
        val profit = listOf(s1, s2).sumOf { r.saleById(it)!!.let { s -> s.total - s.tax - s.costTotal } }
        assertEquals(85_000 + 110_000, profit)
        // "Último: …" para la próxima vez (con el IMEI tapado).
        val last = r.lastSoldOf(lib.id)!!
        assertEquals(300_000, last.price)
        assertEquals("iPhone 12", last.detail)
        assertEquals("Último: Samsung A15 · IMEI …4567 · costo 1,350 · cobrado 2,200 (hace 9 días)",
            AskPrices.lastText(i1.detail, 135_000, 220_000, Time.now() - 9 * 86_400_000L, true))
        assertEquals("Último: Samsung A15 · IMEI …4567 · cobrado 2,200 (hoy)", AskPrices.lastText(i1.detail, 135_000, 220_000, Time.now(), false))
        assertEquals("Ganancia RD$850 (62 %)", AskPrices.gainText(220_000, 135_000, "RD$"))
        // Apagarlo desde la ficha.
        r.saveProduct(draft("Liberar Red Doctor SIM", 120_000, 200_000, service = true, ask = AskPrice(false)).copy(id = lib.id, code = lib.code))
        assertFalse(r.productById(lib.id)!!.asksPrice)
        // Una pantalla que no lo maneja (askPrice = null) no lo toca.
        r.saveProduct(draft("Liberar", 1, 2, service = true, ask = AskPrice(true, "IMEI")).copy(id = lib.id, code = lib.code))
        r.saveProduct(draft("Liberar Red", 1, 2, service = true).copy(id = lib.id, code = lib.code))
        assertTrue(r.productById(lib.id)!!.asksPrice)
    }

    @Test
    fun elDetalleSeTapaEnElTicketYNoSeJuntaEnLaVentaEnEspera() {
        assertEquals("Samsung A15 · IMEI …4567", SaleDetail.mask("Samsung A15 · 356789101234567"))
        assertEquals("Cuenta …6789", SaleDetail.mask("Cuenta 123456789"))
        assertEquals("Moto G 2024", SaleDetail.mask("Moto G 2024"))
        assertEquals("IMEI …4567", SaleDetail.mask("IMEI: 356789101234567"))
        assertEquals("a b", SaleDetail.clean("  a\n b "))
        // El precio que se escribió no se "actualiza" al retomar una venta en espera.
        val line = CartLine(1, "Liberar", "", 1.0, 220_000, 135_000, true, null, false, detail = "A15")
        assertNull(HeldSales.catalogPrice(line, null))
    }

    // ---------------- B · Piezas y servicios en la orden ----------------

    @Test
    fun laPiezaSaleAlAgregarlaYNoSeDescuentaOtraVezAlEntregar(): Unit = runBlocking {
        val r = repo("piezas")
        val pantalla = r.add(draft("Pantalla A15 OLED", 180_000, 350_000, 3.0))
        val lib = r.add(draft("Liberar Red Doctor SIM", 120_000, 200_000, service = true, ask = AskPrice(true, "Modelo / IMEI")))
        val id = r.order()
        val o = r.repairById(id)!!
        // Agregar la pieza: sale del inventario ahora, con la orden en el kárdex.
        val partLine = r.addRepairLine(id, pantalla.id, 1.0, 350_000)
        assertEquals(2.0, r.stockAt(pantalla.id))
        val move = r.db.stockMoveQueries.selectByProduct(pantalla.id).executeAsList().first { it.type == MoveType.WORKSHOP }
        assertEquals(-1.0, move.qty)
        assertEquals("Taller ${o.code}", move.note)
        assertEquals("Taller", MoveType.label(MoveType.WORKSHOP))
        // No se puede usar más de lo que hay.
        assertFailsWith<RuleException> { r.addRepairLine(id, pantalla.id, 5.0, 350_000) }
        // El servicio con su costo y detalle.
        r.addRepairLine(id, lib.id, 1.0, 220_000, 135_000, detail = "Samsung A15 · 356789101234567")
        val lines = r.repairLinesOf(id)
        assertEquals(listOf(RepairLines.PART, RepairLines.SERVICE), lines.map { it.kind })
        // Lo que paga el cliente: el presupuesto (6,200) con la mano de obra de lo que queda (500).
        val ch = r.repairById(id)!!.charge(lines)
        assertEquals(570_000, ch.lines)
        assertEquals(50_000, ch.labor)
        assertEquals(620_000, ch.total)
        assertEquals(315_000, ch.cost)
        assertEquals(305_000, ch.profit)
        // "Debe pagar al retirar": total menos el abono.
        val due = r.repairById(id)!!.due(ch.dueTotal)
        assertEquals(RepairDue.Kind.OWES, due.kind)
        assertEquals(520_000, due.amount)
        // Entregar y cobrar: la mano de obra va de aquí; las líneas de la orden las pone la entrega.
        r.setRepairStatus(id, RepairStatus.READY)
        val labor = CartLine(null, "Reparación Samsung A15 (${o.code})", o.code, 1.0, ch.labor, 0, false, null, false)
        val saleId = r.deliverRepair(id, listOf(labor), true, PaymentMethods.CASH, 520_000, "", emptyList())
        assertEquals(2.0, r.stockAt(pantalla.id), "la pieza no se descuenta otra vez")
        // La mano de obra (500) se cubre con el abono (1,000); lo que sobra del abono va como descuento.
        val items = r.saleItems(saleId)
        assertEquals(2, items.size)
        val sold = items.first { it.productId == pantalla.id }
        assertEquals(180_000, sold.cost)
        assertEquals("Samsung A15 · 356789101234567", items.first { it.productId == lib.id }.detail)
        val sale = r.saleById(saleId)!!
        assertEquals(520_000, sale.total, "el abono ya se cobró")
        assertEquals(315_000, sale.costTotal)
        val done = r.repairById(id)!!
        assertEquals(620_000, done.total)
        assertEquals(RepairStatus.DELIVERED, done.status)
        // Ya entregada: no se agrega ni se quita nada.
        assertFailsWith<RuleException> { r.addRepairLine(id, pantalla.id, 1.0, 1) }
        assertFailsWith<RuleException> { r.removeRepairLine(partLine, true) }
        // Reporte del mes: piezas usadas y ganancia del taller (cobrado 6,200 − costo 3,150).
        val rep = r.workshopReport(Time.now())
        assertEquals(listOf("Pantalla A15 OLED" to 1.0), rep.parts.map { it.name to it.qty })
        assertEquals(1, rep.delivered)
        assertEquals(620_000, rep.charged)
        assertEquals(305_000, rep.profit)
        assertTrue(WorkshopReport.monthName(Time.now()).contains(Time.local(Time.now()).year.toString()))
    }

    @Test
    fun quitarUnaPiezaVuelveOVaAMermas(): Unit = runBlocking {
        val r = repo("quitar")
        val pantalla = r.add(draft("Pantalla A15 OLED", 180_000, 350_000, 3.0))
        val id = r.order()
        val a = r.addRepairLine(id, pantalla.id, 1.0, 350_000)
        val b = r.addRepairLine(id, pantalla.id, 1.0, 0, free = true)
        assertEquals(1.0, r.stockAt(pantalla.id))
        assertEquals(0, r.repairLinesOf(id).first { it.id == b }.price, "sin cobrar")
        // No se usó: vuelve.
        r.removeRepairLine(a, back = true)
        assertEquals(2.0, r.stockAt(pantalla.id))
        // Se dañó: queda fuera del inventario y en mermas a su costo.
        r.removeRepairLine(b, back = false)
        assertEquals(2.0, r.stockAt(pantalla.id))
        val losses = r.lossesBetween(0, Long.MAX_VALUE)
        assertEquals(1, losses.size)
        assertEquals(-1.0, losses.single().qty)
        assertEquals(180_000, losses.single().unitCost)
        assertTrue(r.repairLinesOf(id).isEmpty())
        val log = r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList()
        assertTrue(log.any { it.action == "Pieza dañada en el taller (merma)" })
        assertTrue(log.any { it.action == "Usó una pieza en el taller" })
        // Las que volvieron no cuentan como usadas.
        assertTrue(r.workshopReport(Time.now()).parts.isEmpty())
    }

    @Test
    fun entregarSinRepararDevuelveLasPiezasOLasPasaAMermas(): Unit = runBlocking {
        val r = repo("sinreparar")
        val pantalla = r.add(draft("Pantalla A15 OLED", 180_000, 350_000, 2.0))
        val bateria = r.add(draft("Batería iPhone 11", 90_000, 150_000, 2.0))
        val id = r.order(estimate = 0, deposit = 0)
        r.saveRepair(RepairDraft(id = id, clientName = "Juan Pérez", brand = "Samsung", model = "A15", problem = "x", diagnosisFee = 50_000))
        val a = r.addRepairLine(id, pantalla.id, 1.0, 350_000)
        r.addRepairLine(id, bateria.id, 1.0, 150_000)
        r.setRepairStatus(id, RepairStatus.NOT_REPAIRED)
        val o = r.repairById(id)!!
        val diag = CartLine(null, "Diagnóstico", o.code, 1.0, 50_000, 0, false, null, false)
        // La pantalla se dañó; la batería vuelve (no está en la lista).
        val saleId = r.deliverRepair(id, listOf(diag), false, PaymentMethods.CASH, 50_000, "", listOf(PartFate(a, false)))
        assertEquals(50_000, r.saleById(saleId)!!.total, "solo el diagnóstico")
        assertEquals(1, r.saleItems(saleId).size)
        assertEquals(1.0, r.stockAt(pantalla.id))
        assertEquals(2.0, r.stockAt(bateria.id))
        assertEquals(listOf(pantalla.id), r.lossesBetween(0, Long.MAX_VALUE).map { it.productId })
        assertTrue(r.repairLinesOf(id).isEmpty())
    }

    @Test
    fun ordenesDeAntesSiguenIgual(): Unit = runBlocking {
        val r = repo("antes")
        val pantalla = r.add(draft("Pantalla", 180_000, 350_000, 3.0))
        val id = r.order(estimate = 500_000, deposit = 100_000)
        val o = r.repairById(id)!!
        // Sin piezas en la orden: lo de siempre (presupuesto menos abono).
        val ch = o.charge(emptyList())
        assertNull(ch.dueTotal)
        assertEquals(400_000, o.due(ch.dueTotal).amount)
        // Repuestos agregados al entregar: los descuenta la venta, como antes.
        r.setRepairStatus(id, RepairStatus.READY)
        val service = CartLine(null, "Reparación", o.code, 1.0, 150_000, 0, false, null, false)
        r.deliverRepair(id, listOf(service, CartLine.of(pantalla)), true, PaymentMethods.CASH, 400_000)
        assertEquals(2.0, r.stockAt(pantalla.id))
        assertEquals(500_000, r.repairById(id)!!.total)
        // Mano de obra puesta a mano.
        val id2 = r.order(estimate = 500_000, deposit = 0)
        r.setRepairLabor(id2, 80_000)
        val ch2 = r.repairById(id2)!!.charge(emptyList())
        assertEquals(80_000, ch2.total)
        assertEquals(80_000L, ch2.dueTotal)
        r.setRepairLabor(id2, null)
        assertNull(r.repairById(id2)!!.labor)
        assertEquals(500_000, RepairCharge.of(500_000, null, emptyList()).total)
    }

    @Test
    fun seSincronizaConLosDemasEquipos(): Unit = runBlocking {
        val cloud = repo("nube-taller")
        val pantalla = cloud.add(draft("Pantalla", 180_000, 350_000, 3.0))
        val lib = cloud.add(draft("Liberar", 120_000, 200_000, service = true, ask = AskPrice(true, "IMEI")))
        val id = cloud.order()
        cloud.setRepairLabor(id, 40_000)
        val line = cloud.addRepairLine(id, pantalla.id, 1.0, 350_000)
        val sale = cloud.recordSale(listOf(AskPrices.line(lib, 220_000, 135_000, "A15")), null, 0, PaymentMethods.CASH, 220_000, null)
        val device = Repository(ServerLikePlatform(dir("equipo-taller")))
        val page = cloud.changesPage(0, 1_000_000, false)
        assertTrue("repairLine" in page.changes.map { it.t }.toSet())
        device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
        assertEquals(1, device.repairLinesOf(id).size)
        assertEquals(40_000L, device.repairById(id)!!.labor)
        assertTrue(device.productById(lib.id)!!.asksPrice)
        assertEquals("IMEI", device.productById(lib.id)!!.askDetail)
        assertEquals("A15", device.saleItems(sale).single().detail)
        assertEquals(135_000, device.saleItems(sale).single().cost)
        // Quitar la línea también llega.
        cloud.removeRepairLine(line, true)
        val after = cloud.changesPage(page.last, 1_000_000, false)
        device.applyRemoteChanges(after.changes.map { Triple(it.t, it.k, it.row) })
        assertTrue(device.repairLinesOf(id).isEmpty())
        assertTrue(RowCodec.tables.containsKey("repairLine"))
    }

    @Test
    fun permisosColaYNivelDeLaRed(): Unit = runBlocking {
        val add = Op.AddRepairLine(1, 2, 1.0, 100, 50)
        assertEquals(listOf(Permission.WORKSHOP), OpRules.permissionFor(add))
        assertEquals(listOf(Permission.WORKSHOP), OpRules.permissionFor(Op.RemoveRepairLine(1, false)))
        assertEquals(listOf(Permission.WORKSHOP), OpRules.permissionFor(Op.SetRepairLabor(1, 100)))
        // Las piezas salen del inventario con la orden: piden conexión (como la entrega), no van a la cola.
        assertFalse(OfflineQueue.allowed(add))
        assertFalse(OfflineQueue.allowed(Op.RemoveRepairLine(1, true)))
        // Un principal viejo no las entiende: nivel de red 13.
        assertEquals(13, NET_LEVEL_WORKSHOP)
        assertTrue(NET_LEVEL >= NET_LEVEL_WORKSHOP)
        assertTrue(RepairLines.needsNewPrincipal(add))
        assertTrue(RepairLines.needsNewPrincipal(Op.SetRepairLabor(1, null)))
        val p = draft("Liberar", 1, 2, service = true)
        assertFalse(RepairLines.needsNewPrincipal(Op.SaveProduct(p, "u")))
        assertTrue(RepairLines.needsNewPrincipal(Op.SaveProduct(p.copy(askPrice = AskPrice(true)), "u")))
        val deliver = Op.DeliverRepair(1, emptyList(), false, PaymentMethods.CASH, 0, "", "d", null, "u")
        assertFalse(RepairLines.needsNewPrincipal(deliver))
        assertTrue(RepairLines.needsNewPrincipal(deliver.copy(fates = listOf(PartFate(1, false)))))
        // El costo de un servicio solo lo pone quien ve los costos; si no, el de la ficha.
        val r = repo("permisos")
        val sid = r.saveUser(null, "Pedro", "1234", com.vitrinapos.data.Roles.SELLER, true)
        val seller = r.db.appUserQueries.selectById(sid).executeAsOne()
        val stamped = OpRules.stamp(add, seller, "d") as Op.AddRepairLine
        assertNull(stamped.cost)
        assertEquals("Pedro", stamped.user)
        assertEquals(50L, (OpRules.stamp(add, null, "d") as Op.AddRepairLine).cost)
    }
}
