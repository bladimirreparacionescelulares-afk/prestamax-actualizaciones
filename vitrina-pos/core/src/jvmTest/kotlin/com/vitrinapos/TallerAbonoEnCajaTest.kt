package com.vitrinapos

import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.MoneyFlow
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RepairDeposits
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairDue
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.SaleStatus
import com.vitrinapos.data.Time
import com.vitrinapos.data.YearEnd
import com.vitrinapos.data.charge
import com.vitrinapos.data.code
import com.vitrinapos.data.depositTitle
import com.vitrinapos.data.due
import com.vitrinapos.data.journal
import com.vitrinapos.data.moneyFlow
import com.vitrinapos.fiscal.EcfPay
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_REPAIR_NOTE
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Taller: el abono que el cliente dejó y se guardó en la caja sin registrarlo ("Ya está en la caja") y la nota de la orden.
 * El caso real: dejó RD$2,000 el 16/12, quedaron dentro del conteo con que se abrió la caja; al retirar pagó RD$300 más y
 * se usaron batería y tapa trasera del inventario. El abono cuenta en la orden y en Ventas, pero no se suma otra vez a la
 * caja; la nota se ve y cada cambio queda en el historial; un día de un año cerrado no se acepta.
 */
class TallerAbonoEnCajaTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String, requireCash: Boolean = true): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = requireCash))
        val admin = r.saveUser(null, "Bladimir", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
    }

    private val today get() = Time.local(Time.now()).date
    private val yesterday get() = today.minus(DatePeriod(days = 1))

    private fun Repository.session() = db.cashSessionQueries.selectOpen(deviceId).executeAsOne()

    private suspend fun Repository.part(name: String, cost: Long, price: Long) =
        productById(saveProduct(ProductDraft(null, name, "", null, null, cost, price, 5.0, 0.0, "und", true, true, null, "")))!!

    /** La mano de obra al entregar (como la pone la pantalla de entrega). */
    private fun labor() = com.vitrinapos.data.CartLine(null, "Mano de obra", "", 1.0, 230_000, 0, false, null, false, service = true)

    private fun iphone(deposit: Long = 200_000, notes: String = "") = RepairDraft(
        clientName = "Juan Pérez", brand = "Apple", model = "iPhone 12 Pro Max", serial = "356712098765432", problem = "Batería y tapa trasera",
        estimate = 230_000, deposit = deposit, notes = notes,
    )

    @Test
    fun elAbonoQueYaEstabaEnLaCajaNoSeCuentaDosVeces(): Unit = runBlocking {
        val r = repo("abono-en-caja")
        // La caja se abrió con RD$5,000: ahí ya estaban los RD$2,000 que dejó el cliente.
        r.openCashSession(500_000)
        val id = r.saveRepair(iphone(notes = "Dejó el abono el 16/12 antes de registrar el equipo"), PaymentMethods.IN_DRAWER, yesterday)
        val order = r.repairById(id)!!
        // La orden: abonado 2,000, debe 300.
        assertEquals(200_000, order.deposit)
        assertEquals(RepairDue.Kind.OWES, order.due().kind)
        assertEquals(30_000, order.due().amount)
        // La caja sigue esperando RD$5,000 (no 7,000) y el abono sale aparte en el cierre.
        val s = r.session()
        assertEquals(500_000, r.expectedCashSync(s))
        val sm = r.cashSummary(s)
        assertEquals(0, sm.cashSales)
        assertEquals(200_000, sm.inDrawer)
        assertEquals(500_000, sm.expected)
        // En Ventas es un cobro con la forma "Efectivo · ya estaba en la caja" y el día en que lo dejó.
        val deposits = r.repairDeposits(order)
        assertEquals(1, deposits.size)
        val d = deposits.single()
        assertTrue(d.inDrawer)
        assertEquals(yesterday, d.leftOn)
        assertEquals(200_000, d.amount)
        assertEquals("Bladimir", d.user)
        assertEquals("Abono (ya estaba en la caja · ${RepairDeposits.short(yesterday)})", depositTitle(deposits))
        val sale = r.saleById(d.saleId)!!
        assertEquals(PaymentMethods.IN_DRAWER, sale.paymentMethod)
        assertEquals(200_000, sale.total)
        assertEquals("Ya estaba en la caja · lo dejó el ${RepairDeposits.dmy(yesterday)}", r.saleItems(sale.id).single().detail)
        val (from, to) = Time.startOfDay() to Time.addDays(Time.startOfDay(), 1)
        val methods = r.methodTotals(from, to, r.db.saleQueries.selectBetween(from, to).executeAsList())
        assertEquals(200_000L to 1, methods[PaymentMethods.IN_DRAWER])
        assertNull(methods[PaymentMethods.CASH])
        // Queda la huella: quién, cuándo y qué día lo dejó.
        val received = r.repairEvents(id).single { it.status == RepairStatus.RECEIVED }
        assertEquals("Abono RD$2,000.00 (ya estaba en la caja, lo dejó el ${RepairDeposits.short(yesterday)})", received.note)
        assertEquals("Bladimir", received.userName)
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Recibió un equipo con un abono que ya estaba en la caja" })

        // Al retirar: batería y tapa trasera del inventario; paga RD$300 en efectivo y eso sí entra a la caja.
        val battery = r.part("Batería iPhone 12 Pro Max", 65_000, 130_000)
        val cover = r.part("Tapa trasera 12 Pro Max", 50_000, 100_000)
        r.addRepairLine(id, battery.id, 1.0, 130_000)
        r.addRepairLine(id, cover.id, 1.0, 100_000)
        r.setRepairStatus(id, RepairStatus.READY)
        val lines = r.repairLinesOf(id)
        assertEquals(30_000, r.repairById(id)!!.due(r.repairById(id)!!.charge(lines).dueTotal).amount)
        val saleId = r.deliverRepair(id, emptyList(), true, PaymentMethods.CASH, 30_000)
        assertEquals(30_000, r.saleById(saleId)!!.total)
        assertEquals(530_000, r.expectedCashSync(r.session()))
        // Reporte del taller: cobrado 2,300 (2,000 + 300), ganancia 1,150, con la nota.
        val rep = r.workshopReport(Time.now())
        val o = rep.orders.single()
        assertEquals(230_000, o.charged)
        assertEquals(115_000, o.profit)
        assertEquals("cobrado RD$2,300 (2,000 + 300)", o.chargedText("RD$"))
        assertTrue(o.hasNote)
        assertEquals(1, rep.ordersShown(onlyNotes = true).size)
        // Contabilidad: las ventas de hoy suman 2,300 (el abono y el resto), una sola vez.
        val j = r.journal(today.year, today.monthNumber).filter { it.account == "Ventas" }
        assertEquals(230_000, j.sumOf { it.credit })
        // Flujo de dinero: el abono sí es dinero que entró (en efectivo), una sola vez.
        val flow = r.moneyFlow(from, to, MoneyFlow.ALL).filter { it.category == MoneyFlow.SALES }
        assertEquals(230_000, flow.sumOf { it.amount })
        assertEquals(230_000, r.moneyFlow(from, to, MoneyFlow.CASH).filter { it.category == MoneyFlow.SALES }.sumOf { it.amount })
        r.close()
    }

    @Test
    fun noPideLaCajaAbiertaYElDiaNoPuedeSerDespuesDeHoy(): Unit = runBlocking {
        val r = repo("abono-sin-caja")
        // Con "Exigir caja abierta" y la caja cerrada: en efectivo no se puede, pero lo que ya estaba en la caja sí.
        assertEquals("La caja de este equipo está cerrada. Ábrela para poder cobrar.",
            assertFailsWith<RuleException> { r.saveRepair(iphone(), PaymentMethods.CASH) }.message)
        val id = r.saveRepair(iphone(), PaymentMethods.IN_DRAWER, today)
        assertEquals(200_000, r.repairById(id)!!.deposit)
        assertEquals(today, r.repairDeposits(r.repairById(id)!!).single().leftOn)
        // Sin día: hoy.
        val id2 = r.saveRepair(iphone(), PaymentMethods.IN_DRAWER)
        assertEquals(today, r.repairDeposits(r.repairById(id2)!!).single().leftOn)
        // Un día que todavía no llega, no.
        assertEquals("El día en que dejó el abono no puede ser después de hoy",
            assertFailsWith<RuleException> { r.saveRepair(iphone(), PaymentMethods.IN_DRAWER, today.plus(DatePeriod(days = 1))) }.message)
        // Lo que se escribe en "¿Qué día lo dejó?".
        assertNull(RepairDeposits.leftOnError(RepairDeposits.dmy(today), today))
        assertEquals("No puede ser después de hoy", RepairDeposits.leftOnError(RepairDeposits.dmy(today.plus(DatePeriod(days = 1))), today))
        assertTrue(RepairDeposits.leftOnError("16/13/2026", today)!!.startsWith("Escribe el día así"))
        assertEquals(LocalDate(2026, 12, 16), RepairDeposits.leftOn(RepairDeposits.detail(LocalDate(2026, 12, 16))))
        assertNull(RepairDeposits.leftOn(""))
        r.close()
    }

    @Test
    fun unAbonoMasALaOrdenYAnularlo(): Unit = runBlocking {
        val r = repo("abono-mas", requireCash = false)
        r.openCashSession(500_000)
        val id = r.saveRepair(iphone(deposit = 0))
        // La orden ya estaba en el taller: el abono que ya estaba en la caja se registra después.
        val saleId = r.addRepairDeposit(id, 200_000, PaymentMethods.IN_DRAWER, yesterday)
        val o = r.repairById(id)!!
        assertEquals(200_000, o.deposit)
        assertEquals(500_000, r.expectedCashSync(r.session()))
        assertEquals(PaymentMethods.IN_DRAWER, r.saleById(saleId)!!.paymentMethod)
        assertTrue(r.repairEvents(id).first().note.startsWith("Abono RD$2,000.00 (ya estaba en la caja"))
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Registró un abono del taller" })
        // Otro en efectivo: ese sí entra a la caja.
        r.addRepairDeposit(id, 10_000, PaymentMethods.CASH)
        assertEquals(510_000, r.expectedCashSync(r.session()))
        assertEquals(210_000, r.repairById(id)!!.deposit)
        assertEquals("Abonos (2)", depositTitle(r.repairDeposits(r.repairById(id)!!)))
        assertEquals("Escribe el monto del abono", assertFailsWith<RuleException> { r.addRepairDeposit(id, 0, PaymentMethods.CASH) }.message)
        // Si se anula la venta del abono que ya estaba en la caja, ese dinero sale de la caja de hoy (se le devolvió).
        r.voidSale(saleId, "Se devolvió")
        assertEquals(SaleStatus.VOID, r.saleById(saleId)!!.status)
        assertEquals(310_000, r.expectedCashSync(r.session()))
        assertTrue(r.db.cashSessionQueries.movesBySession(r.session().id).executeAsList().any { it.type == CashMoveType.REFUND && it.amount == 200_000L })
        // Los abonos anulados ya no salen en la orden.
        assertEquals(1, r.repairDeposits(r.repairById(id)!!).size)
        // Entregada, ya no se abona.
        r.setRepairStatus(id, RepairStatus.READY)
        r.deliverRepair(id, listOf(labor()), true, PaymentMethods.CASH, 20_000)
        assertFailsWith<RuleException> { r.addRepairDeposit(id, 10_000, PaymentMethods.CASH) }
        r.close()
    }

    @Test
    fun laNotaSeCambiaSiempreYQuedaEnElHistorial(): Unit = runBlocking {
        val r = repo("nota-orden", requireCash = false)
        val id = r.saveRepair(iphone(deposit = 0))
        val before = r.repairById(id)!!.updatedAt
        r.setRepairNote(id, "Dejó el abono el 16/12 antes de registrar el equipo.")
        r.setRepairNote(id, "Dejó el abono el 16/12 antes de registrar el equipo. Lleva batería y tapa trasera.")
        // La misma nota no se anota otra vez.
        r.setRepairNote(id, "  Dejó el abono el 16/12 antes de registrar el equipo. Lleva batería y tapa trasera. ")
        val o = r.repairById(id)!!
        assertEquals("Dejó el abono el 16/12 antes de registrar el equipo. Lleva batería y tapa trasera.", o.notes)
        // Cambiar la nota no mueve la fecha de la orden ("listo hace 3 días" sigue igual).
        assertEquals(before, o.updatedAt)
        val ev = r.repairEvents(id).filter { RepairDeposits.isNoteEvent(it.status) }
        assertEquals(listOf(RepairDeposits.NOTE_CHANGED, RepairDeposits.NOTE_ADDED), ev.map { it.status })
        assertEquals(o.notes, ev.first().note)
        assertEquals("Bladimir", ev.first().userName)
        assertEquals("Nota cambiada", RepairDeposits.noteLabel(ev.first().status))
        // Desde "Editar orden" también queda en el historial.
        r.saveRepair(r.repairById(id)!!.let { com.vitrinapos.data.RepairDraft(id = it.id, clientId = it.clientId, clientName = it.clientName, brand = it.brand, model = it.model, problem = it.problem, notes = "Lleva batería.") })
        assertEquals(RepairDeposits.NOTE_CHANGED, r.repairEvents(id).first().status)
        // Entregada también se puede cambiar; vacía la quita (y el historial guarda la que tenía).
        r.setRepairStatus(id, RepairStatus.READY)
        r.deliverRepair(id, listOf(labor()), true, PaymentMethods.CASH, 230_000)
        r.setRepairNote(id, "")
        assertEquals("", r.repairById(id)!!.notes)
        val last = r.repairEvents(id).first()
        assertEquals(RepairDeposits.NOTE_REMOVED, last.status)
        assertEquals("Lleva batería.", last.note)
        assertEquals("La orden no existe", assertFailsWith<RuleException> { r.setRepairNote(9_999, "x") }.message)
        r.close()
    }

    @Test
    fun unDiaDeUnAnoCerradoNoSeAcepta(): Unit = runBlocking {
        val r = repo("abono-ano-cerrado")
        val last = today.year - 1
        r.closeYear(last)
        val msg = YearEnd.lockedText(last)
        assertEquals(msg, assertFailsWith<RuleException> { r.saveRepair(iphone(), PaymentMethods.IN_DRAWER, LocalDate(last, 12, 30)) }.message)
        val id = r.saveRepair(iphone(deposit = 0))
        assertEquals(msg, assertFailsWith<RuleException> { r.addRepairDeposit(id, 200_000, PaymentMethods.IN_DRAWER, LocalDate(last, 12, 30)) }.message)
        assertEquals(0, r.repairById(id)!!.deposit)
        // Un día de este año sí.
        r.addRepairDeposit(id, 200_000, PaymentMethods.IN_DRAWER, today)
        assertEquals(200_000, r.repairById(id)!!.deposit)
        r.close()
    }

    @Test
    fun permisosColaRedYComprobante() {
        assertEquals(listOf(Permission.WORKSHOP), OpRules.permissionFor(Op.SetRepairNote(1, "x")))
        assertEquals(listOf(Permission.WORKSHOP), OpRules.permissionFor(Op.AddRepairDeposit(1, 100, PaymentMethods.IN_DRAWER, "2026-12-16")))
        // La nota espera en la cola sin internet; un abono más es una venta y pide internet.
        assertTrue(OfflineQueue.allowed(Op.SetRepairNote(1, "x")))
        assertFalse(OfflineQueue.allowed(Op.AddRepairDeposit(1, 100, PaymentMethods.CASH)))
        // Un principal viejo no lo entiende.
        assertTrue(RepairDeposits.needsNewPrincipal(Op.SetRepairNote(1, "x")))
        assertTrue(RepairDeposits.needsNewPrincipal(Op.AddRepairDeposit(1, 100, PaymentMethods.CASH)))
        assertTrue(RepairDeposits.needsNewPrincipal(Op.SaveRepair(RepairDraft(deposit = 100), PaymentMethods.IN_DRAWER, "", null, "", "2026-12-16")))
        assertFalse(RepairDeposits.needsNewPrincipal(Op.SaveRepair(RepairDraft(deposit = 100), PaymentMethods.CASH, "", null, "")))
        assertTrue(NET_LEVEL >= NET_LEVEL_REPAIR_NOTE)
        // Quien lo registra queda puesto por el servidor.
        val stamped = OpRules.stamp(Op.AddRepairDeposit(1, 100, PaymentMethods.IN_DRAWER), null, "caja-1") as Op.AddRepairDeposit
        assertEquals("Dueño", stamped.userName)
        assertEquals("caja-1", stamped.deviceId)
        // En el comprobante electrónico es efectivo.
        assertEquals(EcfPay.CASH, EcfPay.fromMethod(PaymentMethods.IN_DRAWER))
        // Viaja por la red como cualquier operación.
        val op = Op.AddRepairDeposit(7, 200_000, PaymentMethods.IN_DRAWER, "2026-12-16", "caja", 1, "Bladimir")
        assertEquals(op, Op.json.decodeFromString(Op.serializer(), Op.json.encodeToString(Op.serializer(), op)))
    }

    @Test
    fun abonoQuePagaTodoSeEntregaSinVentaVacia(): Unit = runBlocking {
        val r = repo("todo-pagado", requireCash = false)
        // Abono por el total (RD$2,300 de mano de obra): al entregar no queda nada que cobrar.
        val id = r.saveRepair(iphone(deposit = 230_000), PaymentMethods.CASH)
        val deposits = r.repairDeposits(r.repairById(id)!!)
        assertEquals(1, deposits.size)
        val ventas = r.db.saleQueries.nextNumber().executeAsOne()
        val saleId = r.deliverRepair(id, listOf(labor()), true, PaymentMethods.CASH, 0)
        assertEquals(deposits.last().saleId, saleId, "la factura es la del abono")
        assertEquals(ventas, r.db.saleQueries.nextNumber().executeAsOne(), "no se hace otra venta")
        val o = r.repairById(id)!!
        assertEquals(RepairStatus.DELIVERED, o.status)
        assertEquals(deposits.last().saleId, o.saleId)
        assertEquals(230_000, o.total)
        // Garantía sin costo y sin abono: se entrega sin venta.
        val g = r.saveRepair(iphone(deposit = 0).copy(estimate = 0))
        assertEquals(0L, r.deliverRepair(g, emptyList(), true, PaymentMethods.CASH, 0))
        assertEquals(RepairStatus.DELIVERED, r.repairById(g)!!.status)
    }
}
