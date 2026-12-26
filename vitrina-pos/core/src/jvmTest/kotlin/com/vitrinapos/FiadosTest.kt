package com.vitrinapos

import com.vitrinapos.data.Debts
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.SaleStatus
import com.vitrinapos.data.Time
import com.vitrinapos.data.UnitStatus
import com.vitrinapos.data.cancelFiado
import com.vitrinapos.data.collectFiado
import com.vitrinapos.data.createFiado
import com.vitrinapos.data.fiadoReport
import com.vitrinapos.data.fiadoRow
import com.vitrinapos.data.fiadoRows
import com.vitrinapos.data.fiadoSummary
import com.vitrinapos.data.fiadoRemindersToday
import com.vitrinapos.data.rescheduleFiado
import com.vitrinapos.data.saveFiadoConf
import com.vitrinapos.data.fiadoConfNow
import com.vitrinapos.data.waiveFiadoFees
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_DEVICE_CREDIT
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Fiados de equipos (88): las cuentas del plan (con los números de la maqueta aprobada), las fechas, el recargo, cómo se
 * reparte un cobro, y el fiado de punta a punta: la venta a crédito del equipo (sale del inventario y queda en Por cobrar),
 * cobrar cuotas y recargos, saldar antes, reprogramar, anular devolviendo el equipo, el cobro sin internet, el enlace de la
 * página del cliente, los recordatorios y los permisos.
 */
class FiadosTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()
    private val today get() = Time.local(Time.now()).date

    private suspend fun repo(name: String): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 18.0, pricesIncludeTax = true, currencySymbol = "RD$", requireCash = true, businessName = "Bladi Tech Celular"))
        r.applyLocal(Op.SaveSettings(mapOf(Fiados.MOD_KEY to "true")))
        val admin = r.saveUser(null, "Bladimir", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        r.openCashSession(500_000)
    }

    /** Un Galaxy A15 con 2 IMEI en el inventario. */
    private suspend fun phone(r: Repository): Long {
        val pid = r.saveProduct(ProductDraft(null, "Samsung Galaxy A15 128 GB", "A15", null, null, 1_500_000, 2_250_000, 0.0, 1.0, "und", true, true, null, "").copy(serialized = true))
        r.addUnits(pid, listOf("356789012345678", "356789012345679"))
        return pid
    }

    private fun op(pid: Long, first: LocalDate, count: Int = 16, down: Long = 450_000, rate: Double = 10.0, fee: Long = 5_000, grace: Int = 1, freq: String = Fiados.WEEKLY) =
        Op.SaveFiado(Op.FiadoClient(null, "María Pérez", "809-555-0142", "maria@correo.do", "001-1234567-8", "Pedro Pérez", "829-555-0199"),
            pid, "356789012345678", 2_250_000, down, PaymentMethods.CASH, rate = rate, count = count, freq = freq, freqDay = 5, first = first.toString(), lateFee = fee, graceDays = grace)

    /** Pone las fechas de las cuotas [daysAgo] días atrás (para probar los atrasos sin esperar). */
    private fun backdate(r: Repository, id: Long, daysAgo: Int) {
        val f = r.db.fiadoQueries.byId(id).executeAsOne()
        val cuotas = Debts.decode(f.cuotas)
        val dates = Fiados.dueDates(today.plus(DatePeriod(days = -daysAgo)), f.freq, f.freqDay.toInt(), cuotas.size)
        r.db.fiadoQueries.setPlan(f.freq, f.freqDay, Debts.encode(cuotas.mapIndexed { i, c -> c.copy(due = dates[i]) }), f.planFrom, f.planAt, f.feesCarried, f.events, Time.now(), id)
    }

    // ---------------- Cuentas ----------------

    @Test
    fun elPlanDeLaMaqueta() {
        // RD$22,500 con RD$4,500 de inicial al 10 %: RD$18,000 financiado, RD$1,800 de interés, RD$19,800 en cuotas.
        val first = LocalDate(2027, 1, 1)
        val p = Fiados.plan(2_250_000, 450_000, 10.0, 16, Fiados.WEEKLY, 5, first)
        assertNull(p.error)
        assertEquals(1_800_000, p.financed); assertEquals(180_000, p.interest); assertEquals(1_980_000, p.total); assertEquals(2_430_000, p.grand)
        // Pesos redondos: 15 cuotas de RD$1,238 y la última de RD$1,230 (se queda con la diferencia).
        assertEquals(15, p.cuotas.count { it.amount == 123_800L }); assertEquals(123_000, p.cuotas.last().amount)
        assertEquals(p.total, p.cuotas.sumOf { it.amount })
        assertTrue(p.cuotas.all { it.amount % 100 == 0L }, "sin centavos")
        assertEquals("16 cuotas semanales de RD$1,238 (la última de RD$1,230)", Fiados.cuotasText(p.cuotas, Fiados.WEEKLY, "RD$"))
        // Las tarjetas rápidas de la maqueta: 8 de RD$2,475 y 12 de RD$1,650.
        assertEquals(listOf(8 to 247_500L, 12 to 165_000L, 16 to 123_800L), Fiados.quick(2_250_000, 450_000, 10.0, listOf(8, 12, 16)))
        // Cada semana el mismo día, 16 viernes desde el primero.
        assertEquals(first.plus(DatePeriod(days = 7 * 15)), p.last)
    }

    @Test
    fun loQueNoSePuede() {
        val d = LocalDate(2027, 1, 1)
        assertEquals("El inicial cubre todo el precio: véndelo de contado", Fiados.plan(100_000, 100_000, 0.0, 4, Fiados.WEEKLY, 5, d).error)
        assertNotNull(Fiados.plan(0, 0, 0.0, 4, Fiados.WEEKLY, 5, d).error)
        assertNotNull(Fiados.plan(100_000, 0, 120.0, 4, Fiados.WEEKLY, 5, d).error)
        assertNotNull(Fiados.plan(100_000, 0, 0.0, 0, Fiados.WEEKLY, 5, d).error)
        assertNotNull(Fiados.plan(100_000, 0, 0.0, 4, Fiados.WEEKLY, 5, null).error)
        // Sin interés: lo financiado tal cual.
        assertEquals(100_000, Fiados.plan(150_000, 50_000, 0.0, 4, Fiados.MONTHLY, 10, d).total)
        // Montos chiquitos: al centavo, y la última con lo que sobra.
        assertEquals(listOf(33L, 33L, 34L), Fiados.split(100, 3))
    }

    @Test
    fun lasFechasDeLasCuotas() {
        // Semanal: el primer viernes a 4 días o más de hoy (lunes 21 dic 2026 → viernes 25 dic).
        val monday = LocalDate(2026, 12, 21)
        assertEquals(1, monday.dayOfWeek.isoDayNumber)
        assertEquals(LocalDate(2026, 12, 25), Fiados.firstDue(monday, Fiados.WEEKLY, 5))
        // Jueves 24: el viernes 25 está muy cerca, va el siguiente (1 ene).
        assertEquals(LocalDate(2027, 1, 1), Fiados.firstDue(LocalDate(2026, 12, 24), Fiados.WEEKLY, 5))
        // Quincenal: el 15 y el 30 (en febrero, el último día).
        assertEquals(listOf(LocalDate(2027, 1, 15), LocalDate(2027, 1, 30), LocalDate(2027, 2, 15), LocalDate(2027, 2, 28), LocalDate(2027, 3, 15)),
            Fiados.dueDates(LocalDate(2027, 1, 15), Fiados.BIWEEKLY, 0, 5))
        assertEquals(LocalDate(2027, 1, 15), Fiados.firstDue(LocalDate(2026, 12, 24), Fiados.BIWEEKLY, 0))
        // Mensual día 31: en los meses cortos, el último día; después vuelve al 31.
        assertEquals(listOf(LocalDate(2027, 1, 31), LocalDate(2027, 2, 28), LocalDate(2027, 3, 31), LocalDate(2027, 4, 30)),
            Fiados.dueDates(LocalDate(2027, 1, 31), Fiados.MONTHLY, 31, 4))
        // Mensual día 3: a 15 días o más de hoy.
        assertEquals(LocalDate(2027, 2, 3), Fiados.firstDue(LocalDate(2026, 12, 24), Fiados.MONTHLY, 3))
        assertEquals(LocalDate(2027, 1, 10), Fiados.firstDue(LocalDate(2026, 12, 20), Fiados.MONTHLY, 10))
        assertEquals("cada viernes", Fiados.freqText(Fiados.WEEKLY, 5))
        assertEquals("15 y 30", Fiados.freqText(Fiados.BIWEEKLY, 0))
        assertEquals("día 3", Fiados.freqText(Fiados.MONTHLY, 3))
    }

    @Test
    fun elRecargoYComoSeRepartenLosCobros() {
        val c = Debts.Cuota(1, LocalDate(2026, 12, 1), 125_000)
        // RD$50 por día después de 1 día de gracia: 4 días de atraso = 3 días de recargo.
        assertEquals(15_000, Fiados.cuotaFee(c, null, LocalDate(2026, 12, 5), 5_000, 1))
        assertEquals(0, Fiados.cuotaFee(c, null, LocalDate(2026, 12, 2), 5_000, 1), "dentro de la gracia no hay recargo")
        // Se cuenta hasta el día en que se pagó.
        assertEquals(5_000, Fiados.cuotaFee(c, LocalDate(2026, 12, 3), LocalDate(2026, 12, 20), 5_000, 1))
        // Nunca pasa de lo que vale la cuota.
        assertEquals(125_000, Fiados.cuotaFee(c, null, LocalDate(2027, 3, 1), 5_000, 0))
        // Primero el recargo, después las cuotas; no se cobra de más.
        assertEquals(Fiados.Split(15_000, 110_000), Fiados.allocate(125_000, 15_000, 500_000))
        assertEquals(Fiados.Split(10_000, 0), Fiados.allocate(10_000, 15_000, 500_000))
        assertNull(Fiados.allocate(600_000, 0, 500_000))
        // El día en que quedó pagada cada cuota: el inicial (RD$4,500) cubre lo de antes; los abonos, de la más vieja a la más nueva.
        val cuotas = listOf(Debts.Cuota(1, LocalDate(2026, 12, 1), 100_000), Debts.Cuota(2, LocalDate(2026, 12, 8), 100_000), Debts.Cuota(3, LocalDate(2026, 12, 15), 100_000))
        val t = { d: Int -> Time.startOfDay(LocalDate(2026, 12, d)) + 3_600_000 }
        val days = Fiados.payoffDays(cuotas, 450_000, listOf(Fiados.Paid(t(1), 450_000), Fiados.Paid(t(2), 150_000), Fiados.Paid(t(9), 50_000)))
        assertEquals(listOf(LocalDate(2026, 12, 2), LocalDate(2026, 12, 9), null), days)
    }

    // ---------------- El fiado de punta a punta ----------------

    @Test
    fun hacerUnFiadoVendeElEquipoACreditoYQuedaEnPorCobrar(): Unit = runBlocking {
        val r = repo("fiado-nuevo")
        val pid = phone(r)
        val first = Fiados.firstDue(today, Fiados.WEEKLY, 5)
        val id = r.createFiado(op(pid, first))
        val f = r.db.fiadoQueries.byId(id).executeAsOne()
        assertEquals("F-0001", Fiados.code(f.number))
        // La venta a crédito: el equipo y el interés (exento); debe justo la suma de las cuotas.
        val sale = r.saleById(f.saleId!!)!!
        assertEquals(PaymentMethods.CREDIT, sale.paymentMethod)
        assertEquals(2_430_000, sale.total)
        assertEquals(1_980_000, sale.balance)
        assertEquals(f.total, sale.balance)
        val items = r.saleItems(sale.id)
        assertEquals(listOf("356789012345678"), items.first().serials.split(','))
        assertTrue(items.any { it.productId == null && it.taxable == 0L && it.price == 180_000L }, "el interés va en una línea exenta")
        // El IMEI salió del inventario como en una venta; el otro sigue disponible.
        assertEquals(UnitStatus.SOLD, r.db.inventoryQueries.unitBySerial("356789012345678").executeAsList().single().status)
        assertEquals(UnitStatus.AVAILABLE, r.db.inventoryQueries.unitBySerial("356789012345679").executeAsList().single().status)
        // Queda en Por cobrar como cualquier venta a crédito, y el inicial es su abono inicial (en la caja).
        assertTrue(r.receivables().any { it.id == sale.id })
        assertEquals(450_000, r.db.creditQueries.bySale(sale.id).executeAsList().sumOf { it.amount })
        assertEquals(950_000, r.expectedCash(r.openCash.value!!))
        // El cliente nuevo quedó en Clientes con sus datos (sin límite de crédito: el fiado es su propia aprobación).
        val client = r.db.clientQueries.selectById(f.clientId!!).executeAsOne()
        assertEquals("001-1234567-8", client.docId)
        assertEquals(0, client.creditLimit)
        val row = r.fiadoRow(id)!!
        assertEquals(Fiados.Chip.OK, row.chip)
        assertEquals(16, row.cuotas.size); assertEquals(0, row.paidCount); assertEquals(1_980_000, row.owed)
        assertTrue(f.contract.contains("RD$50 por cada día de atraso después de 1 día de gracia"), f.contract)
        // Lo del bloqueo (Fase 2) queda listo y sin tocar.
        assertEquals(Fiados.LOCK_NONE, f.lockState); assertEquals("", f.lockProvider)
        // El mismo IMEI no se puede fiar dos veces.
        assertFailsWith<RuleException> { r.createFiado(op(pid, first)) }
        // Desde Ventas no se anula ni se devuelve: se anula el fiado.
        assertTrue(assertFailsWith<RuleException> { r.voidSale(sale.id, "error") }.message!!.contains("anula el fiado"))
        r.close()
    }

    @Test
    fun cobrarCuotasHastaSaldar(): Unit = runBlocking {
        val r = repo("fiado-cobrar")
        val pid = phone(r)
        val id = r.createFiado(op(pid, Fiados.firstDue(today, Fiados.WEEKLY, 5), count = 4, rate = 0.0, down = 250_000))
        // RD$20,000 en 4 cuotas de RD$5,000.
        var row = r.fiadoRow(id)!!
        assertEquals(500_000, row.oneCuota)
        val p1 = r.collectFiado(id, 500_000, 0, PaymentMethods.CASH)
        val pay = r.db.fiadoQueries.payById(p1).executeAsOne()
        assertNotNull(pay.creditNumber, "cada cobro deja su recibo de abono")
        row = r.fiadoRow(id)!!
        assertEquals(1, row.paidCount); assertEquals(1_500_000, row.balance)
        // Un abono parcial va a la cuota más vieja que falta.
        r.collectFiado(id, 200_000, 0, PaymentMethods.TRANSFER)
        row = r.fiadoRow(id)!!
        assertEquals(Debts.Status.NEXT, row.states[1].status); assertEquals(300_000, row.states[1].left)
        // No se cobra de más.
        assertFailsWith<RuleException> { r.collectFiado(id, 2_000_000, 0, PaymentMethods.CASH) }
        // Saldar antes: todo lo que falta (el interés se acordó al firmar).
        r.collectFiado(id, row.owed, 0, PaymentMethods.CASH)
        row = r.fiadoRow(id)!!
        assertEquals(Fiados.PAID, row.f.status); assertEquals(Fiados.Chip.PAID, row.chip); assertEquals(0, r.saleById(row.f.saleId!!)!!.balance)
        assertFalse(r.receivables().any { it.id == row.f.saleId })
        // Lo cobrado (sin el inicial) cuenta en el mes.
        assertEquals(2_000_000, r.fiadoSummary(r.fiadoRows()).collectedMonth)
        r.close()
    }

    @Test
    fun saldarAntesConDescuento(): Unit = runBlocking {
        val r = repo("fiado-descuento")
        val pid = phone(r)
        // El fiado de la maqueta (RD$19,800 en 16 cuotas, RD$1,800 de interés) con 6 cuotas pagadas: faltan 10 (RD$12,372).
        val id = r.createFiado(op(pid, Fiados.firstDue(today, Fiados.WEEKLY, 5)))
        repeat(6) { r.collectFiado(id, 123_800, 0, PaymentMethods.CASH) }
        var row = r.fiadoRow(id)!!
        assertEquals(1_237_200, row.balance)
        // El interés que falta: la parte de las 10 cuotas que no han vencido (12,372 × 1,800 ÷ 19,800 = RD$1,124.73).
        assertEquals(112_473, Fiados.interestLeft(row))
        // Apagado de entrada: no hay descuento y no se puede mandar uno.
        assertEquals(0, Fiados.earlyDiscount(row, r.fiadoConfNow().cfg))
        assertFailsWith<RuleException> { r.collectFiado(id, row.owed - 10_000, 0, PaymentMethods.CASH, discount = 10_000) }
        // Encendido al 50 %: RD$562 (en pesos redondos); al 25 %, RD$281; al 100 %, todo el interés que falta.
        r.saveFiadoConf(Fiados.Config(earlyDiscount = true, earlyPct = 50))
        val cfg = r.fiadoConfNow().cfg
        assertEquals(56_200, Fiados.earlyDiscount(row, cfg))
        assertEquals(28_100, Fiados.earlyDiscount(row, cfg.copy(earlyPct = 25)))
        assertEquals(112_473, Fiados.earlyDiscount(row, cfg.copy(earlyPct = 100)))
        // Un % que no es de la lista vuelve al 50; el contrato lo dice solo.
        assertEquals(50, Fiados.parse(Fiados.encode(cfg.copy(earlyPct = 30))).earlyPct)
        assertTrue(Fiados.clauses(Fiados.DEFAULT_CLAUSES, 5_000, 1, "RD$", Fiados.earlyOf(cfg)).any { it.contains("se rebaja el 50 % del interés") })
        // No más de lo configurado, y solo al pagar todo.
        assertFailsWith<RuleException> { r.collectFiado(id, row.owed - 60_000, 0, PaymentMethods.CASH, discount = 60_000) }
        assertFailsWith<RuleException> { r.collectFiado(id, 123_800, 0, PaymentMethods.CASH, discount = 56_200) }
        // Saldar con un descuento más bajo (lo bajó el negocio en este caso): RD$400.
        val cash = r.expectedCash(r.openCash.value!!)
        val sale = r.saleById(row.f.saleId!!)!!
        r.collectFiado(id, row.owed - 40_000, 0, PaymentMethods.CASH, discount = 40_000)
        row = r.fiadoRow(id)!!
        assertEquals(Fiados.PAID, row.f.status)
        assertEquals(0, r.saleById(sale.id)!!.balance)
        // El dinero: entra a la caja solo lo cobrado (nada negativo) y el descuento baja Cuentas por cobrar con una devolución
        // del interés (sin dinero de vuelta).
        assertEquals(cash + 1_237_200 - 40_000, r.expectedCash(r.openCash.value!!))
        val ret = r.db.inventoryQueries.returnsBySale(sale.id).executeAsList().single()
        assertEquals(40_000, ret.total); assertEquals(40_000, ret.owedOff); assertEquals(0, ret.tax)
        assertTrue(ret.reason.startsWith(Fiados.DISCOUNT_REASON))
        assertTrue(r.db.inventoryQueries.returnItemsBySale(sale.id).executeAsList().single().name.startsWith("Financiamiento"))
        assertTrue(Fiados.events(row.f.events).any { "descuento por saldar antes RD$400" in it.text })
        // El interés ganado ya no cuenta lo rebajado: RD$1,800 − RD$400.
        assertEquals(140_000, r.fiadoReport(Time.startOfMonth(), Long.MAX_VALUE).interestEarned)
        r.close()
    }

    @Test
    fun elInteresQueFaltaNoCuentaLasVencidas(): Unit = runBlocking {
        val r = repo("fiado-interes-vencido")
        val pid = phone(r)
        val id = r.createFiado(op(pid, Fiados.firstDue(today, Fiados.WEEKLY, 5)))
        // Las dos primeras cuotas ya vencieron (hace 8 días y ayer): su interés se paga completo.
        backdate(r, id, 8)
        val row = r.fiadoRow(id)!!
        assertEquals(2, row.late.size)
        // Faltan 14 cuotas por vencer: 13 × 1,238 + 1,230 = RD$17,324 → × 1,800 ÷ 19,800 = RD$1,574.91.
        assertEquals(157_491, Fiados.interestLeft(row))
        // Sin interés no hay nada que rebajar. (El mismo cliente tiene un fiado 8 días atrasado: "No fiar" sin el permiso del dueño.)
        val id2 = r.createFiado(op(pid, Fiados.firstDue(today, Fiados.WEEKLY, 5), rate = 0.0).copy(serial = "356789012345679", authorizedBy = "Bladimir"))
        assertEquals(0, Fiados.interestLeft(r.fiadoRow(id2)!!))
        r.close()
    }

    @Test
    fun pagarEnLineaConElRecargo(): Unit = runBlocking {
        val r = repo("fiado-en-linea")
        val pid = phone(r)
        val id = r.createFiado(op(pid, Fiados.firstDue(today, Fiados.WEEKLY, 5), count = 8, rate = 0.0, down = 250_000))
        // La primera cuota (RD$2,500) tiene 4 días de atraso: 3 días de recargo de RD$50.
        backdate(r, id, 4)
        var row = r.fiadoRow(id)!!
        val today0 = Fiados.payToday(row)
        assertEquals(listOf(250_000L), today0.lines.map { it.second })
        assertTrue(today0.lines.single().first.startsWith("Cuota 1 · "))
        assertEquals(15_000, today0.fee); assertEquals(3, today0.feeDays); assertEquals(265_000, today0.total)
        assertEquals("Recargo por atraso (3 días)", Fiados.feeLabel(today0.feeDays))
        // El enlace por la cuota con su recargo (no pasa de lo que debe con el recargo).
        r.applyLocal(Op.CreatePayLink("T-ABC", com.vitrinapos.data.Payments.TO_FIADO, row.f.clientId, null, row.f.clientName, "", "Cuota", "", today0.total, 2,
            com.vitrinapos.data.Payments.AZUL, fiadoId = id))
        assertFailsWith<RuleException> {
            r.applyLocal(Op.CreatePayLink("T-ABD", com.vitrinapos.data.Payments.TO_FIADO, row.f.clientId, null, row.f.clientName, "", "Cuota", "", row.owed + 100, 2,
                com.vitrinapos.data.Payments.AZUL, fiadoId = id))
        }
        val link = r.db.payLinkQueries.byCode("T-ABC").executeAsOne()
        val payId = r.applyLocal(Op.StartPayment(com.vitrinapos.data.Payments.LINK, com.vitrinapos.data.Payments.AZUL, "TEST", "O1", amount = today0.total, linkId = link.id))
            .toString().toLong()
        val cards = r.cardsAccount(Time.now()).id
        r.applyLocal(Op.SetPaymentResult(payId, com.vitrinapos.data.Payments.APPROVED, "123456", "Visa ···4242"))
        // Se reparte como en el negocio: primero el recargo (la venta "Recargo por atraso", con tarjeta) y después la cuota.
        row = r.fiadoRow(id)!!
        assertEquals(0, row.feesDue); assertEquals(1, row.paidCount); assertEquals(0, row.lateDays)
        val pay = row.pays.single { it.method == PaymentMethods.CARD }
        assertEquals(265_000, pay.amount); assertEquals(15_000, pay.fee); assertEquals(250_000, pay.cuota)
        val feeSale = r.saleById(pay.feeSaleId!!)!!
        assertEquals(15_000, feeSale.total); assertEquals(PaymentMethods.CARD, feeSale.paymentMethod)
        assertTrue(r.saleItems(feeSale.id).single().name.startsWith("Recargo por atraso"))
        // La tarjeta entra una sola vez a "Tarjetas por depositar": el cobro en línea completo (ni la venta ni el abono otra vez).
        val moves = r.db.bankQueries.movesOfAccount(cards, 50).executeAsList()
        assertEquals(listOf(265_000L), moves.map { it.amount })
        val p = r.db.paymentQueries.byId(payId).executeAsOne()
        assertEquals(pay.creditNumber, p.creditNumber)
        assertTrue(p.message.contains("recargo"), p.message)
        r.close()
    }

    @Test
    fun atrasoRecargoPerdonYReprogramar(): Unit = runBlocking {
        val r = repo("fiado-atraso")
        val pid = phone(r)
        val id = r.createFiado(op(pid, Fiados.firstDue(today, Fiados.WEEKLY, 5), count = 8, rate = 0.0, down = 250_000))
        // Las cuotas empezaron hace 4 días: la primera está atrasada (3 días de recargo de RD$50).
        backdate(r, id, 4)
        var row = r.fiadoRow(id)!!
        assertEquals(4, row.lateDays); assertEquals(Fiados.Chip.LATE, row.chip)
        assertEquals(15_000, row.feesDue)
        assertEquals("4 días · +RD$150 de recargo", Fiados.cardLine(row, "RD$"))
        assertEquals(250_000 + 15_000, row.oneCuota)
        // Primero se cobra el recargo.
        assertFailsWith<RuleException> { r.collectFiado(id, 250_000, 0, PaymentMethods.CASH) }
        val payId = r.collectFiado(id, 265_000, 15_000, PaymentMethods.CASH)
        val pay = r.db.fiadoQueries.payById(payId).executeAsOne()
        // El recargo es una venta aparte "Recargo por atraso" (en la caja y los reportes como cualquier venta).
        val feeSale = r.saleById(pay.feeSaleId!!)!!
        assertEquals(15_000, feeSale.total); assertEquals(PaymentMethods.CASH, feeSale.paymentMethod)
        assertTrue(r.saleItems(feeSale.id).single().name.startsWith("Recargo por atraso"))
        row = r.fiadoRow(id)!!
        assertEquals(0, row.feesDue); assertEquals(0, row.lateDays); assertEquals(1, row.paidCount)
        // Una semana después de la segunda: se atrasa otra vez y se perdona el recargo.
        backdate(r, id, 12)
        row = r.fiadoRow(id)!!
        assertTrue(row.feesDue > 0)
        r.waiveFiadoFees(id, row.feesDue, "Cliente de siempre")
        assertEquals(0, r.fiadoRow(id)!!.feesDue)
        // Reprogramar: lo que falta en un plan nuevo, mensual.
        val left = r.fiadoRow(id)!!.balance
        r.rescheduleFiado(id, 3, Fiados.MONTHLY, 10, Fiados.firstDue(today, Fiados.MONTHLY, 10), "Perdió el trabajo")
        row = r.fiadoRow(id)!!
        assertEquals(3, row.cuotas.size); assertEquals(left, row.cuotas.sumOf { it.amount }); assertEquals(0, row.paidCount); assertEquals(Fiados.Chip.OK, row.chip)
        assertTrue(Fiados.events(row.f.events).any { it.text.startsWith("Reprogramó") })
        r.close()
    }

    @Test
    fun anularDevuelveElEquipo(): Unit = runBlocking {
        val r = repo("fiado-anular")
        val pid = phone(r)
        val id = r.createFiado(op(pid, Fiados.firstDue(today, Fiados.WEEKLY, 5), count = 4, rate = 0.0, down = 250_000))
        r.collectFiado(id, 500_000, 0, PaymentMethods.CASH)
        val saleId = r.db.fiadoQueries.byId(id).executeAsOne().saleId!!
        // Lo pagado (RD$7,500) se queda en el negocio: la devolución solo baja lo que faltaba.
        r.cancelFiado(id, "No pudo seguir pagando", refund = false, refundMethod = PaymentMethods.CASH, restock = true)
        val f = r.db.fiadoQueries.byId(id).executeAsOne()
        assertEquals(Fiados.CANCELLED, f.status)
        assertEquals(UnitStatus.AVAILABLE, r.db.inventoryQueries.unitBySerial("356789012345678").executeAsList().single().status)
        assertEquals(0, r.saleById(saleId)!!.balance)
        val ret = r.db.inventoryQueries.returnsBySale(saleId).executeAsList().single()
        assertEquals(1_500_000, ret.total)
        assertEquals(0, r.fiadoRow(id)!!.owed)
        assertFalse(r.receivables().any { it.id == saleId })
        // Otro fiado del otro IMEI, anulado devolviendo lo pagado (en efectivo, sale de la caja).
        val id2 = r.createFiado(op(pid, Fiados.firstDue(today, Fiados.WEEKLY, 5), count = 4, rate = 0.0, down = 250_000).copy(serial = "356789012345679"))
        val before = r.expectedCash(r.openCash.value!!)
        r.cancelFiado(id2, "Se arrepintió", refund = true, refundMethod = PaymentMethods.CASH, restock = true)
        assertEquals(before - 250_000, r.expectedCash(r.openCash.value!!))
        r.close()
    }

    @Test
    fun cobrarSinInternetEsperaEnLaCola(): Unit = runBlocking {
        val r = repo("fiado-offline")
        val pid = phone(r)
        val id = r.createFiado(op(pid, Fiados.firstDue(today, Fiados.WEEKLY, 5), count = 4, rate = 0.0, down = 250_000))
        assertTrue(OfflineQueue.allowed(Op.CollectFiado(id, 500_000, 0, PaymentMethods.CASH)))
        assertTrue(OfflineQueue.allowed(Op.CollectFiado(id, 515_000, 15_000, PaymentMethods.CASH)), "el recargo también espera en la cola (40)")
        assertFalse(OfflineQueue.allowed(Op.CollectFiado(id, 500_000, 0, PaymentMethods.CASH, discount = 1_000)), "el descuento por saldar antes pide internet")
        assertFalse(OfflineQueue.allowed(op(pid, today)), "hacer el fiado es una venta: pide internet")
        // Sin conexión: se aplica aquí y queda en la cola marcado como cobrado sin internet.
        r.applyOffline(Op.CollectFiado(id, 500_000, 0, PaymentMethods.CASH, deviceId = r.deviceId, user = "Bladimir"), "op-1")
        assertEquals(1_500_000, r.fiadoRow(id)!!.balance)
        val queued = r.db.syncQueries.outboxAll().executeAsList().single()
        val back = Op.json.decodeFromString(Op.serializer(), queued.payload) as Op.CollectFiado
        assertTrue(back.offline)
        // Si al llegar ya se debía menos (otra caja cobró lo mismo), no se rechaza.
        r.applyLocal(back.copy(amount = 2_000_000))
        assertEquals(0, r.fiadoRow(id)!!.balance)
        r.close()
    }

    @Test
    fun recargoSinInternetEsperaEnLaColaConSuVenta(): Unit = runBlocking {
        val r = repo("fiado-recargo-offline")
        val pid = phone(r)
        val id = r.createFiado(op(pid, Fiados.firstDue(today, Fiados.WEEKLY, 5), count = 8, rate = 0.0, down = 250_000))
        backdate(r, id, 4)
        assertEquals(15_000, r.fiadoRow(id)!!.feesDue)
        // Sin conexión (40): el recargo se calcula aquí con las mismas reglas y su venta queda con número provisional.
        val payId = r.applyOffline(Op.CollectFiado(id, 265_000, 15_000, PaymentMethods.CASH, deviceId = r.deviceId, user = "Bladimir"), "op-recargo")
            .let { (it as kotlinx.serialization.json.JsonPrimitive).content.toLong() }
        val feeSale = r.saleById(r.db.fiadoQueries.payById(payId).executeAsOne().feeSaleId!!)!!
        assertTrue(feeSale.number < 0, "venta pendiente: ${feeSale.number}")
        assertEquals(15_000, feeSale.total)
        assertEquals(0, r.fiadoRow(id)!!.feesDue)
        val back = Op.json.decodeFromString(Op.serializer(), r.db.syncQueries.outboxAll().executeAsList().single().payload) as Op.CollectFiado
        assertTrue(back.offline)
        assertNull(back.feeEcf, "sin facturación electrónica no hay e-CF que mandar")
        assertTrue(OfflineQueue.needsNewPrincipal(back), "un principal viejo lo dejaría sin su e-CF: espera en la cola")
        // Si al llegar el recargo ya estaba cobrado (otro equipo), el dinero entró igual: la venta queda y lo de más queda para revisar.
        r.applyLocal(back)
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Recargo de más para revisar" && it.detail.contains("RD$150") })
        assertEquals(0, r.fiadoRow(id)!!.feesDue)
        r.close()
    }

    @Test
    fun nuevoFiadoSinInternetDiceQueNecesitaInternet(): Unit = runBlocking {
        val r = repo("fiado-nuevo-offline")
        val pid = phone(r)
        r.remote = object : com.vitrinapos.data.RemoteGateway {
            override val knownOffline = true
            override suspend fun execute(op: Op, opId: String): kotlinx.serialization.json.JsonElement = throw com.vitrinapos.data.OfflineException("Sin internet")
            override suspend fun uploadImage(name: String, file: java.io.File) {}
        }
        val e = assertFailsWith<com.vitrinapos.data.OfflineException> { r.createFiado(op(pid, Fiados.firstDue(today, Fiados.WEEKLY, 5))) }
        assertEquals(Fiados.NEW_OFFLINE_TEXT, e.message)
        assertTrue(e.message!!.contains("el cobro de cuotas sí funciona sin internet"))
        r.remote = null
        r.close()
    }

    @Test
    fun reportesYResumen(): Unit = runBlocking {
        val r = repo("fiado-reportes")
        val pid = phone(r)
        val a = r.createFiado(op(pid, Fiados.firstDue(today, Fiados.WEEKLY, 5), count = 4, rate = 10.0, down = 250_000))
        val b = r.createFiado(op(pid, Fiados.firstDue(today, Fiados.WEEKLY, 5), count = 4, rate = 0.0, down = 250_000).copy(serial = "356789012345679"))
        backdate(r, b, 10)
        r.collectFiado(a, r.fiadoRow(a)!!.oneCuota, 0, PaymentMethods.CASH)
        val s = r.fiadoSummary(r.fiadoRows())
        assertEquals(2, s.active); assertEquals(1, s.lateCount)
        val rep = r.fiadoReport(Time.startOfMonth(), Long.MAX_VALUE)
        assertEquals(1, rep.lateClients)
        assertEquals(1, rep.buckets[1].first, "10 días: en el tramo de 8 a 30")
        assertTrue(rep.interestEarned > 0, "el interés ganado sale de la parte de interés de lo cobrado")
        assertEquals(s.owed, rep.owed)
        r.close()
    }

    @Test
    fun recordatoriosDeHoy(): Unit = runBlocking {
        val r = repo("fiado-recordar")
        val pid = phone(r)
        val id = r.createFiado(op(pid, Fiados.firstDue(today, Fiados.WEEKLY, 5), count = 4, rate = 0.0, down = 250_000))
        // La cuota vence mañana: "1 día antes".
        val f = r.db.fiadoQueries.byId(id).executeAsOne()
        val tomorrow = today.plus(DatePeriod(days = 1))
        val cuotas = Debts.decode(f.cuotas).mapIndexed { i, c -> c.copy(due = tomorrow.plus(DatePeriod(days = 7 * i))) }
        r.db.fiadoQueries.setPlan(f.freq, f.freqDay, Debts.encode(cuotas), f.planFrom, f.planAt, 0, f.events, Time.now(), id)
        val due = r.fiadoRemindersToday()
        assertEquals(Fiados.Remind.BEFORE, due.single().second)
        assertTrue(Fiados.reminderText(due.single().second, due.single().first, "Bladi Tech", "RD$", "https://x/fiado/1").startsWith("Hola María, mañana vence tu cuota 1 de RD$5,000"))
        // Anotado hoy: no se repite.
        r.applyLocal(Op.LogFiado(id, Fiados.EV_EMAIL, "[antes] Mañana vence tu cuota"))
        assertTrue(r.fiadoRemindersToday().isEmpty())
        // Apagado en Configuración: no se manda.
        val cfg = Fiados.Config(remindBefore = false)
        assertNull(Fiados.remindToday(r.fiadoRow(id)!!, cfg))
        // Atrasada 4 días con "cada 2 días": le toca; con 3 días no.
        val late = r.fiadoRow(id)!!.let { Fiados.Row(it.f.copy(cuotas = Debts.encode(cuotas.map { c -> c.copy(due = c.due.plus(DatePeriod(days = -5))) })), it.balance, it.credits, today = today) }
        assertEquals(4, late.lateDays); assertEquals(Fiados.Remind.LATE, Fiados.remindToday(late, Fiados.Config(lateEvery = 2)))
        assertNull(Fiados.remindToday(late, Fiados.Config(lateEvery = 3)))
        r.close()
    }

    @Test
    fun elEnlaceDeLaPaginaDelCliente() {
        val key = "abcdefghijklmnopqrstuvwxyz012345"
        val path = Fiados.path(42, key, 12)
        assertTrue(path.startsWith("/fiado/42."))
        val (bizPart, codePart) = path.removePrefix("/fiado/").split('/')
        assertTrue(codePart.startsWith("F-0012."))
        val p = Fiados.parse(bizPart, codePart)!!
        assertEquals(42, p.biz); assertEquals(12, p.number)
        assertTrue(Fiados.valid(key, p))
        // Con otra llave, otro número o la firma cambiada no vale.
        assertFalse(Fiados.valid("otra-llave-de-mas-de-16-letras", p))
        assertFalse(Fiados.valid(key, p.copy(number = 13)))
        assertNull(Fiados.parse(bizPart, "F-0012.zzzzzzzzzzzz"))
        assertFalse(Fiados.valid("corta", p), "sin llave no hay enlaces")
    }

    @Test
    fun permisosYRedDelLocal() {
        val cashier = Permissions.defaults(Roles.CASHIER)
        assertTrue(Permission.COLLECT in cashier, "el cajero cobra cuotas")
        assertFalse(Permission.FIADOS in cashier, "pero no hace fiados")
        assertTrue(Permission.FIADOS in Permissions.defaults(Roles.TECH))
        assertEquals(listOf(Permission.COLLECT), OpRules.permissionFor(Op.CollectFiado(1, 100, 0, PaymentMethods.CASH)))
        assertEquals(listOf(Permission.FIADOS), OpRules.permissionFor(Op.RescheduleFiado(1, 2, Fiados.WEEKLY, 5, "2027-01-01", "x")))
        assertTrue(OpRules.cloudOnly(Op.SaveFiadoProof(1, 100, "fp_x.jpg")), "el comprobante del cliente lo anota la nube")
        assertEquals(37, NET_LEVEL_DEVICE_CREDIT); assertTrue(NET_LEVEL >= NET_LEVEL_DEVICE_CREDIT)
        assertTrue(Fiados.needsNewPrincipal(Op.CollectFiado(1, 100, 0, PaymentMethods.CASH)))
        // La configuración: se guarda y se lee, y lo raro se corrige.
        val c = Fiados.parse(Fiados.encode(Fiados.Config(rate = 15.0, lateEvery = 0, counts = listOf(6, 6, 300))))
        assertEquals(15.0, c.rate); assertEquals(1, c.lateEvery); assertEquals(listOf(6), c.counts)
        assertEquals(Fiados.Config(), Fiados.parse("no es json"))
    }

    @Test
    fun elContrato() {
        val clauses = Fiados.clauses(Fiados.DEFAULT_CLAUSES, 5_000, 1, "RD$")
        assertTrue(clauses.any { it == "Si una cuota se atrasa, se cobra un recargo de RD$50 por cada día de atraso después de 1 día de gracia." })
        assertTrue(clauses.last().startsWith("(Fase 2, cuando se active)"))
        // Sin recargo, la cláusula del recargo no sale.
        assertTrue(Fiados.clauses(Fiados.DEFAULT_CLAUSES, 0, 1, "RD$").none { "recargo" in it })
        val p = Fiados.plan(2_250_000, 450_000, 10.0, 16, Fiados.WEEKLY, 5, LocalDate(2027, 1, 1))
        val facts = Fiados.contractFacts("María Pérez", "001-1234567-8", "Samsung Galaxy A15 128 GB", "356789012345678", p, Fiados.WEEKLY, 5_000, 1, 10.0, "RD$").toMap()
        assertEquals("María Pérez · Cédula 001-1234567-8", facts["Cliente"])
        assertEquals("recargo de RD$50 por día desde el día 2.", facts["Atraso"])
    }
}
