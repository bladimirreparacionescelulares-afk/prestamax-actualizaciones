package com.vitrinapos

import com.vitrinapos.data.Banks
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Debts
import com.vitrinapos.data.MoneyFlow
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PayFrom
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.YearEnd
import com.vitrinapos.data.accountantSheets
import com.vitrinapos.data.accountingMonth
import com.vitrinapos.data.debtRow
import com.vitrinapos.data.debtRows
import com.vitrinapos.data.debtSummary
import com.vitrinapos.data.holdings
import com.vitrinapos.data.journal
import com.vitrinapos.data.moneyFlow
import com.vitrinapos.data.yearReport
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_DEBTS
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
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
 * Deudas sin venta (69): las cuentas del interés y de las cuotas (con los números de la maqueta aprobada), los abonos de la
 * cuota más vieja a la más nueva, el préstamo del negocio (sale de la caja o del banco; el interés es otro ingreso), la deuda
 * de antes (no mueve dinero), lo personal (fuera de todo lo del negocio; lo cobrado en la caja queda apartado), los permisos,
 * el año cerrado y que todo viaja a los otros equipos.
 */
class DeudasSinVentaTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()
    private val since = LocalDate(2026, 11, 2)

    private suspend fun repo(name: String): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false, businessName = "Bladi Tech"))
        val admin = r.saveUser(null, "Bladimir", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
    }

    private val today get() = Time.local(Time.now()).date

    // ---------------- Cuentas ----------------

    @Test
    fun interesAlMesConCuotasSemanalesComoEnLaMaqueta() {
        // RD$15,000 al 10 % al mes en 13 cuotas semanales: 13 semanas ≈ 3 meses → RD$4,500 de interés, RD$19,500, 13 × RD$1,500.
        val c = Debts.calc(Debts.Terms(1_500_000, 10.0, Debts.MONTH, Debts.CUOTAS, 13, Debts.WEEKLY, LocalDate(2026, 11, 9), since = since))
        assertNull(c.error)
        assertEquals(3, c.months)
        assertEquals(450_000, c.interest)
        assertEquals(1_950_000, c.total)
        assertEquals(13, c.cuotas.size)
        assertTrue(c.cuotas.all { it.amount == 150_000L })
        assertEquals(LocalDate(2027, 2, 1), c.last)
        assertEquals("13 cuotas semanales de RD$1,500", Debts.cuotasText(c.cuotas, Debts.WEEKLY, "RD$"))
        assertEquals("Interés (10 % al mes · 3 meses)", Debts.interestLabel(10.0, Debts.MONTH, c.months, 13))
    }

    @Test
    fun cadaFormaDeContarElInteres() {
        fun t(rate: Double, mode: String, plan: String, count: Int = 1, freq: String = Debts.MONTHLY, first: LocalDate? = LocalDate(2026, 12, 2), inst: Long? = null) =
            Debts.calc(Debts.Terms(1_500_000, rate, mode, plan, count, freq, first, inst, since))
        // Por cada cuota: 5 % de 15,000 en 3 cuotas = 2,250 (17,250 en 3 de 5,750), como la ficha de la maqueta.
        t(5.0, Debts.PER_CUOTA, Debts.CUOTAS, 3).let { assertEquals(225_000, it.interest); assertEquals(listOf(575_000L, 575_000L, 575_000L), it.cuotas.map { c -> c.amount }) }
        // Una sola vez sobre el total: 20 %.
        assertEquals(300_000, t(20.0, Debts.ONCE, Debts.CUOTAS, 4).interest)
        // Al mes con cuotas mensuales: las cuotas son los meses (3 % × 4 = 12 %), como el préstamo del negocio de la maqueta.
        Debts.calc(Debts.Terms(2_000_000, 3.0, Debts.MONTH, Debts.CUOTAS, 4, Debts.MONTHLY, LocalDate(2027, 1, 19), since = LocalDate(2026, 12, 19))).let {
            assertEquals(240_000, it.interest); assertEquals(2_240_000, it.total); assertTrue(it.cuotas.all { c -> c.amount == 560_000L })
            assertEquals(listOf(LocalDate(2027, 1, 19), LocalDate(2027, 2, 19), LocalDate(2027, 3, 19), LocalDate(2027, 4, 19)), it.cuotas.map { c -> c.due })
        }
        // Un por ciento con decimales (7.5 %).
        assertEquals(112_500, t(7.5, Debts.ONCE, Debts.CUOTAS, 2).interest)
        // Sin interés (0 % es sin interés aunque diga "al mes").
        t(0.0, Debts.MONTH, Debts.CUOTAS, 3).let { assertEquals(0, it.interest); assertEquals(1_500_000, it.total) }
        // Cuando pueda: sin cuotas; el interés solo una vez (al mes o por cuota no se puede).
        t(10.0, Debts.ONCE, Debts.FREE, first = null).let { assertEquals(150_000, it.interest); assertTrue(it.cuotas.isEmpty()) }
        assertNotNull(t(10.0, Debts.MONTH, Debts.FREE, first = null).error)
        assertNotNull(t(10.0, Debts.PER_CUOTA, Debts.FREE, first = null).error)
        // Todo en una fecha: al mes, los meses hasta la fecha (2/11 → 2/2 = 92 días ≈ 3 meses).
        t(10.0, Debts.MONTH, Debts.ON_DATE, first = LocalDate(2027, 2, 2)).let { assertEquals(3, it.months); assertEquals(450_000, it.interest); assertEquals(1, it.cuotas.size); assertEquals(1_950_000, it.cuotas[0].amount) }
        // Quincenales y diarias: 6 quincenas ≈ 3 meses; 30 diarias ≈ 1 mes; 4 semanales ≈ 1 mes (al menos 1).
        assertEquals(3, Debts.monthsFor(6, Debts.BIWEEKLY)); assertEquals(1, Debts.monthsFor(30, Debts.DAILY)); assertEquals(1, Debts.monthsFor(4, Debts.WEEKLY))
        assertEquals(1, Debts.monthsFor(1, Debts.DAILY))
        // Las cuotas, de 1 a 520.
        assertNotNull(t(0.0, Debts.NONE, Debts.CUOTAS, 0).error)
        assertNotNull(t(0.0, Debts.NONE, Debts.CUOTAS, 521).error)
        assertNull(t(0.0, Debts.NONE, Debts.CUOTAS, 520, Debts.DAILY).error)
        // La primera cuota no puede ser antes de la deuda; el interés, de 0 a 100 %.
        assertNotNull(t(0.0, Debts.NONE, Debts.CUOTAS, 3, first = LocalDate(2026, 10, 1)).error)
        assertNotNull(t(150.0, Debts.ONCE, Debts.CUOTAS, 3).error)
    }

    @Test
    fun redondeoYCuotaEscritaAMano() {
        // RD$10,000 en 3: pesos redondos y la última se queda con la diferencia.
        val (c, err) = Debts.schedule(1_000_000, 3, Debts.MONTHLY, LocalDate(2027, 1, 31))
        assertNull(err)
        assertEquals(listOf(333_300L, 333_300L, 333_400L), c.map { it.amount })
        assertEquals(1_000_000, c.sumOf { it.amount })
        // El mismo día de cada mes (31 de enero → 28 de febrero → 31 de marzo).
        assertEquals(listOf(LocalDate(2027, 1, 31), LocalDate(2027, 2, 28), LocalDate(2027, 3, 31)), c.map { it.due })
        // Cuota escrita a mano: 13 de 1,400 → la última de 2,700.
        val m = Debts.calc(Debts.Terms(1_500_000, 10.0, Debts.MONTH, Debts.CUOTAS, 13, Debts.WEEKLY, LocalDate(2026, 11, 9), 140_000, since))
        assertEquals(140_000, m.each); assertEquals(270_000, m.cuotas.last().amount); assertEquals(1_950_000, m.cuotas.sumOf { it.amount })
        assertFalse(m.even)
        // Muy alta: se termina antes.
        assertNotNull(Debts.calc(Debts.Terms(1_500_000, 10.0, Debts.MONTH, Debts.CUOTAS, 13, Debts.WEEKLY, LocalDate(2026, 11, 9), 200_000, since)).error)
        // Se guarda y se lee igual.
        assertEquals(c, Debts.decode(Debts.encode(c)))
    }

    @Test
    fun abonosDeLaCuotaMasViejaYSuInteres() {
        val cuotas = Debts.schedule(1_725_000, 3, Debts.MONTHLY, LocalDate(2026, 12, 2)).first
        // Pagó 5,750 + 1,000: la primera pagada, la segunda con parte (próxima), la tercera pendiente.
        val s = Debts.states(cuotas, 675_000, LocalDate(2026, 12, 19))
        assertEquals(listOf(Debts.Status.PAID, Debts.Status.NEXT, Debts.Status.PENDING), s.map { it.status })
        assertEquals(475_000, s[1].left)
        // Si pasa la fecha sin pagar, vencida (en rojo).
        assertEquals(Debts.Status.LATE, Debts.states(cuotas, 575_000, LocalDate(2027, 1, 10))[1].status)
        // El interés de un abono va en proporción; el que salda la deuda se lleva el que falta.
        assertEquals(75_000L to 500_000L, Debts.split(575_000, 1_725_000, 225_000, 1_725_000, 0))
        assertEquals(75_000L to 500_000L, Debts.split(575_000, 1_150_000, 225_000, 1_725_000, 75_000))
        assertEquals(75_000L to 500_000L, Debts.split(575_000, 575_000, 225_000, 1_725_000, 150_000))
        assertEquals(0L to 10_000L, Debts.split(10_000, 50_000, 0, 50_000, 0))
    }

    // ---------------- Del negocio ----------------

    @Test
    fun prestamoDelNegocioSaleDeLaCajaYElInteresEsOtroIngreso(): Unit = runBlocking {
        val r = repo("prestamo")
        r.openCashSession(5_000_000)
        val session = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        // RD$20,000 al 3 % al mes en 4 mensuales desde la caja.
        val id = r.saveDebt(Debts.LOAN, null, "Pedro Ruiz", 2_000_000, today, rate = 3.0, rateMode = Debts.MONTH, plan = Debts.CUOTAS, count = 4,
            freq = Debts.MONTHLY, first = today.plus(DatePeriod(months = 1)), source = Debts.FROM_CASH)
        assertEquals(3_000_000, r.expectedCash(session))
        val row = r.debtRow(id)!!
        assertEquals(2_240_000, row.d.total); assertEquals(240_000, row.d.interest); assertEquals(4, row.cuotas.size)
        // Lo que te deben sube (es del negocio); el balance lo cuenta.
        assertEquals(2_240_000, r.holdings().receivable)
        // Paga la primera cuota en efectivo: vuelve a la caja; 600 son interés (otro ingreso) y 5,000 capital.
        val pay = r.payDebt(id, false, 560_000, PaymentMethods.CASH)
        assertEquals(3_560_000, r.expectedCash(session))
        val p = r.db.debtQueries.payById(pay).executeAsOne()
        assertEquals(60_000, p.interest); assertEquals(500_000, p.capital)
        val m = r.accountingMonth(today.year, today.monthNumber)
        assertEquals(60_000, m.otherIncome)
        assertEquals(0, m.sales) // no es una venta
        assertEquals(60_000, m.profit)
        assertTrue(r.db.saleQueries.selectBetween(0, Long.MAX_VALUE).executeAsList().isEmpty())
        // El libro diario cuadra: préstamo contra caja, abono contra cuentas por cobrar y otros ingresos.
        val j = r.journal(today.year, today.monthNumber)
        assertEquals(j.sumOf { it.debit }, j.sumOf { it.credit })
        assertTrue(j.any { it.account == "Otros ingresos" && it.credit == 60_000L })
        // Flujo de dinero: el préstamo salió, el abono entró como abono de cliente.
        val flow = r.moneyFlow(0, Long.MAX_VALUE)
        assertEquals(560_000, flow.filter { it.category == MoneyFlow.CREDITS }.sumOf { it.amount })
        assertEquals(-2_000_000, flow.filter { it.category == MoneyFlow.OTHER_OUT }.sumOf { it.amount })
        // El cierre del año: la ganancia lleva el interés; el balance cuadra con lo que te deben.
        val rep = r.yearReport(today.year)
        assertEquals(60_000, rep.numbers.otherIncome); assertEquals(60_000, rep.numbers.profit)
        assertEquals(1_680_000, rep.balance.receivable)
        assertTrue(rep.balance.balances)
        // Para el contador: sale en Por cobrar.
        val sheets = r.accountantSheets(today.year, today.monthNumber, setOf("resumen", "cuentas"))
        assertTrue(sheets.first { it.first == "Por cobrar" }.second.any { "Pedro Ruiz" in it })
        assertTrue(sheets.first { it.first == "Resumen" }.second.any { it.first().startsWith("Otros ingresos") })
        // Con abonos no se borra; perdonar lo que falta deja el capital como gasto (lo prestado que no vuelve).
        assertFailsWith<RuleException> { r.deleteDebt(id, false) }
        r.forgiveDebt(id, false, "Se fue del país")
        val m2 = r.accountingMonth(today.year, today.monthNumber)
        assertEquals(1_500_000, m2.expenses.single { it.source == Debts.ACCOUNTING_SOURCE }.amount)
        assertEquals(Debts.FORGIVEN_CATEGORY, m2.expenses.single { it.source == Debts.ACCOUNTING_SOURCE }.category)
        assertEquals(0, r.holdings().receivable)
        assertTrue(r.journal(today.year, today.monthNumber).let { jj -> jj.sumOf { it.debit } == jj.sumOf { it.credit } })
        assertTrue(r.yearReport(today.year).balance.balances)
        assertTrue(r.debtRow(id)!!.d.events.contains("Perdonó lo que faltaba"))
        r.close()
    }

    @Test
    fun prestamoDesdeElBancoYTransferenciaQueNoLlego(): Unit = runBlocking {
        val r = repo("banco")
        val bank = r.saveBankAccount(null, Banks.BANK, "Popular", Banks.CHECKING, "4521", 10_000_000, true, true)
        val id = r.saveDebt(Debts.LOAN, null, "Ana", 1_000_000, today, source = Debts.FROM_BANK, bank = PayFrom(bank))
        val move = r.db.bankQueries.movesBetween(0, Long.MAX_VALUE).executeAsList().single()
        assertEquals(-1_000_000, move.amount); assertEquals(Banks.LENT, move.kind)
        // Sin abonos se puede borrar: el dinero vuelve al banco.
        r.deleteDebt(id, false)
        assertEquals(Banks.VOID, r.db.bankQueries.moveById(move.id).executeAsOne().status)
        assertNull(r.debtRow(id))
        // Un abono por transferencia que no llegó se anula y vuelve a deberse.
        val old = r.saveDebt(Debts.OLD, null, "Luis", 300_000, LocalDate(2026, 3, 1))
        r.payDebt(old, false, 100_000, PaymentMethods.TRANSFER, bank)
        assertEquals(200_000, r.debtRow(old)!!.d.balance)
        val pending = r.db.bankQueries.movesBetween(0, Long.MAX_VALUE).executeAsList().first { it.link.startsWith("debtPay:") }
        assertEquals(Banks.PENDING, pending.status)
        r.checkTransfer(pending.id, Banks.MISSING, "")
        assertEquals(300_000, r.debtRow(old)!!.d.balance)
        r.close()
    }

    @Test
    fun deudaDeAntesNoMueveDineroYSeCobraEnLaCaja(): Unit = runBlocking {
        val r = repo("antes")
        r.openCashSession(1_000_000)
        val s = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        val id = r.saveDebt(Debts.OLD, null, "Ramón", 650_000, LocalDate(2025, 3, 1))
        assertEquals(1_000_000, r.expectedCash(s))
        assertEquals(650_000, r.holdings().receivable)
        r.payDebt(id, false, 150_000, PaymentMethods.CASH)
        assertEquals(1_150_000, r.expectedCash(s))
        assertEquals(150_000, r.cashSummary(s).collected)
        assertEquals(0, r.accountingMonth(today.year, today.monthNumber).profit)
        // Pasa lo que debe: no.
        assertFailsWith<RuleException> { r.payDebt(id, false, 600_000, PaymentMethods.CASH) }
        // Anular el abono: vuelve a deberse y sale de la caja (es del mismo turno: deja de sumar).
        val pay = r.db.debtQueries.paysOf(id).executeAsList().single()
        r.voidDebtPayment(pay.id, false, "Se equivocó")
        assertEquals(650_000, r.debtRow(id)!!.d.balance)
        assertEquals(1_000_000, r.expectedCash(s))
        // Reprogramar lo que falta: 3 quincenales.
        r.rescheduleDebt(id, false, Debts.CUOTAS, 3, Debts.BIWEEKLY, today)
        val row = r.debtRow(id)!!
        assertEquals(3, row.cuotas.size); assertEquals(650_000, row.cuotas.sumOf { it.amount })
        assertEquals(Debts.Status.NEXT, row.states.first().status)
        r.close()
    }

    // ---------------- Personal ----------------

    @Test
    fun loPersonalNoEntraEnNadaDelNegocio(): Unit = runBlocking {
        val r = repo("personal")
        r.openCashSession(300_000)
        val s = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        val p = r.productById(r.saveProduct(ProductDraft(null, "Cover", "", null, null, 20_000, 50_000, 10.0, 1.0, "und", true, true, null, "")))!!
        r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 50_000, null)
        val before = r.holdings()
        val monthBefore = r.accountingMonth(today.year, today.monthNumber)
        val id = r.saveDebt(Debts.PERSONAL, null, "Juan Pérez", 1_500_000, today, reason = "Le presté", rate = 10.0, rateMode = Debts.MONTH,
            plan = Debts.CUOTAS, count = 13, freq = Debts.WEEKLY, first = today.plus(DatePeriod(days = 7)), guarantee = "Samsung A54")
        assertEquals(1_950_000, r.debtRow(id)!!.d.total)
        // Abono en su mano: nada cambia en el negocio.
        r.payDebt(id, true, 150_000, Debts.HAND)
        // Abono cobrado en la caja: entra a la gaveta pero queda apartado como dinero del dueño.
        r.payDebt(id, true, 150_000, Debts.DRAWER)
        val sm = r.cashSummary(s)
        assertEquals(300_000 + 50_000 + 150_000, sm.expected)
        assertEquals(150_000, sm.ownerIn); assertEquals(150_000, sm.ownerPending)
        assertEquals(0, sm.ins); assertEquals(0, sm.collected)
        // Nada de esto es del negocio: lo que tiene, lo que le deben, la ganancia, el flujo, el diario, el año y el contador.
        assertEquals(before, r.holdings())
        val m = r.accountingMonth(today.year, today.monthNumber)
        assertEquals(monthBefore.profit, m.profit); assertEquals(0, m.otherIncome)
        assertTrue(r.moneyFlow(0, Long.MAX_VALUE).none { "deuda" in it.text.lowercase() || it.text.contains("dueño") })
        assertTrue(r.journal(today.year, today.monthNumber).none { "Juan" in it.detail })
        val rep = r.yearReport(today.year)
        assertEquals(0, rep.numbers.otherIncome); assertEquals(before.receivable, rep.balance.receivable)
        assertTrue(r.accountantSheets(today.year, today.monthNumber, setOf("resumen", "cuentas", "caja", "diario")).flatMap { it.second }.none { row -> row.any { "Juan" in it || "dueño" in it } })
        // Las del negocio no la ven: se pide aparte.
        assertTrue(r.debtRows(false).isEmpty()); assertEquals(1, r.debtRows(true).size)
        val sum = debtSummary(r.debtRows(true))
        assertEquals(1_650_000, sum.owed); assertEquals(300_000, sum.collectedMonth); assertTrue(sum.interestYear > 0)
        // "Ya lo saqué": sale de la caja (no es gasto ni retiro del dueño) y la caja sigue cuadrando.
        assertEquals(150_000, r.takeOwnerCash())
        val sm2 = r.cashSummary(s)
        assertEquals(350_000, sm2.expected); assertEquals(0, sm2.ownerPending); assertEquals(150_000, sm2.ownerOut); assertEquals(0, sm2.outs)
        assertTrue(r.db.yearEndQueries.drawsBetween(0, Long.MAX_VALUE).executeAsList().isEmpty())
        assertEquals(before, r.holdings())
        assertTrue(r.moneyFlow(0, Long.MAX_VALUE, MoneyFlow.CASH).none { it.text.contains("dueño") })
        assertFailsWith<RuleException> { r.takeOwnerCash() }
        // Sin caja abierta no se anota "cobrado en la caja".
        r.closeCashSession(s, 350_000, "")
        assertFailsWith<RuleException> { r.payDebt(id, true, 10_000, Debts.DRAWER) }
        // No se hace pasar por una del negocio (ni al revés).
        assertFailsWith<RuleException> { r.payDebt(id, false, 10_000, PaymentMethods.CASH) }
        // Sin año cerrado que la frene: lo personal no es de la contabilidad.
        r.closeYear(today.year - 1)
        r.saveDebt(Debts.PERSONAL, null, "Carlos", 1_800_000, LocalDate(today.year - 1, 6, 1), reason = "Le vendí algo mío")
        assertEquals(YearEnd.lockedText(today.year - 1), assertFailsWith<RuleException> { r.saveDebt(Debts.OLD, null, "Carlos", 100_000, LocalDate(today.year - 1, 6, 1)) }.message)
        r.close()
    }

    @Test
    fun lenDejaParaMananaYLaCajaCuadraIgual(): Unit = runBlocking {
        val r = repo("manana")
        r.openCashSession(100_000)
        val id = r.saveDebt(Debts.PERSONAL, null, "Juan", 500_000, today)
        r.payDebt(id, true, 200_000, Debts.DRAWER)
        val s1 = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        assertEquals(300_000, r.expectedCash(s1))
        // "Lo dejo para mañana": cierra con el dinero en la gaveta; el turno de mañana lo cuenta al abrir.
        r.closeCashSession(s1, 300_000, "")
        r.openCashSession(300_000)
        val s2 = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        val sm = r.cashSummary(s2)
        assertEquals(200_000, sm.ownerPending); assertEquals(0, sm.ownerIn)
        r.takeOwnerCash()
        assertEquals(100_000, r.expectedCash(s2))
        r.close()
    }

    // ---------------- Permisos, red y otros equipos ----------------

    @Test
    fun permisosColaYRed(): Unit = runBlocking {
        val r = repo("permisos")
        // De entrada, solo el administrador ve lo personal.
        assertTrue(Permission.PERSONAL_DEBTS in Permissions.defaults(Roles.ADMIN))
        listOf(Roles.SELLER, Roles.CASHIER, Roles.TECH).forEach { assertFalse(Permission.PERSONAL_DEBTS in Permissions.defaults(it)) }
        val cajera = r.db.appUserQueries.selectById(r.saveUser(null, "Ana", "2468", Roles.CASHIER, true)).executeAsOne()
        val personal = Op.SaveDebt(Debts.PERSONAL, null, "Juan", principal = 100_000, sinceOn = "2026-11-02")
        assertNotNull(OpRules.deny(personal, cajera))
        assertNotNull(OpRules.deny(Op.PayDebt(1, true, 100, Debts.HAND), cajera))
        assertNotNull(OpRules.deny(Op.ForgiveDebt(1, true, "x"), cajera))
        assertNull(OpRules.deny(personal, r.currentUser.value))
        // Si el dueño se lo da, sí.
        assertNull(OpRules.deny(personal, cajera.copy(permissions = Permissions.encode(setOf(Permission.PERSONAL_DEBTS)))))
        // Lo del negocio: cobrar quien cobra abonos; anotar una deuda quien vende a crédito; "Ya lo saqué" quien maneja la caja.
        assertNull(OpRules.deny(Op.PayDebt(1, false, 100, PaymentMethods.CASH), cajera))
        assertNotNull(OpRules.deny(Op.SaveDebt(Debts.OLD, null, "Juan", principal = 100_000, sinceOn = "2026-11-02"), cajera))
        assertNull(OpRules.deny(Op.TakeOwnerCash(), cajera))
        // Un préstamo desde el banco pide "Caja y bancos".
        assertEquals(PayFrom(1), OpRules.bankOf(Op.SaveDebt(Debts.LOAN, null, "x", principal = 100, sinceOn = "2026-11-02", source = Debts.FROM_BANK, bank = PayFrom(1))))
        // Piden internet (el saldo y el interés se revisan con lo último) y un principal viejo no las entiende.
        assertFalse(OfflineQueue.allowed(personal)); assertFalse(OfflineQueue.allowed(Op.PayDebt(1, false, 100, PaymentMethods.CASH)))
        assertTrue(NET_LEVEL >= NET_LEVEL_DEBTS)
        assertTrue(Debts.needsNewPrincipal(Op.TakeOwnerCash())); assertFalse(Debts.needsNewPrincipal(Op.LogEvent("a", "b")))
        // La actividad de lo personal sale sin nombre ni monto.
        r.saveDebt(Debts.PERSONAL, null, "Juan Pérez", 100_000, today)
        val log = r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().filter { it.action == Debts.PERSONAL_ACTION }
        assertEquals(1, log.size); assertFalse("Juan" in log.single().detail)
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().none { "Juan" in it.detail })
        r.close()
    }

    @Test
    fun viajaAOtroEquipoConSuFirma(): Unit = runBlocking {
        val cloud = repo("nube")
        cloud.openCashSession(1_000_000)
        val id = cloud.saveDebt(Debts.PERSONAL, null, "Juan", 1_500_000, today, plan = Debts.CUOTAS, count = 3, freq = Debts.MONTHLY, first = today.plus(DatePeriod(months = 1)))
        cloud.signDebt(id, true, "M10,10L20,20")
        val pay = cloud.payDebt(id, true, 500_000, Debts.DRAWER)
        val device = Repository(ServerLikePlatform(dir("equipo")))
        val page = cloud.changesPage(0, 1_000_000, false)
        assertTrue(setOf("debt", "debtPayment").all { it in page.changes.map { c -> c.t }.toSet() })
        device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
        val d = device.db.debtQueries.byId(id).executeAsOne()
        assertEquals(1_000_000, d.balance); assertEquals("M10,10L20,20", d.signature); assertEquals(3, Debts.decode(d.cuotas).size)
        assertEquals(1L, device.db.debtQueries.payById(pay).executeAsOne().personal)
        device.close(); cloud.close()
    }
}
