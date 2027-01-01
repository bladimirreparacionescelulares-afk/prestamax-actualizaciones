package com.vitrinapos

import com.vitrinapos.data.Accounting
import com.vitrinapos.data.Banks
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.MoneyFlow
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PayFrom
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.YearEnd
import com.vitrinapos.data.accountingMonth
import com.vitrinapos.data.journal
import com.vitrinapos.data.moneyFlow
import com.vitrinapos.data.setExpenseCategory
import com.vitrinapos.data.sheets
import com.vitrinapos.data.yearReport
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_YEAR_END
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Cierre del año (68): el desgaste de los equipos (con los números de la maqueta), la escala del IR-1, el balance que
 * cuadra, los préstamos (interés es gasto, capital no), los retiros del dueño (no bajan la ganancia), cerrar el año (lo
 * de ese año ya no se cambia; lo de hoy sí) y que todo viaja a los otros equipos.
 */
class CierreDelAnoTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, currencySymbol = "RD$", requireCash = false))
        val admin = r.saveUser(null, "Bladimir", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
    }

    private suspend fun Repository.product() =
        productById(saveProduct(ProductDraft(null, "Cover iPhone 15 Pro Max", "", null, null, 20_000, 50_000, 100.0, 1.0, "und", true, true, null, "")))!!

    private fun ms(y: Int, m: Int, d: Int) = Time.startOfDay(LocalDate(y, m, d)) + 12 * 3_600_000L

    // ---------------- Cuentas ----------------

    @Test
    fun desgasteDeLosEquiposComoEnLaMaqueta() {
        // Computadora de la caja: RD$45,000 en enero de 2025, categoría 2 (25 %) → vale RD$25,313 al terminar 2026.
        assertEquals(2_531_250, YearEnd.valueAt(4_500_000, 2025, 2, 2026))
        assertEquals("RD$25,313", YearEnd.pesos(YearEnd.valueAt(4_500_000, 2025, 2, 2026), "RD$"))
        // Vitrina de cristal: RD$38,000 en marzo de 2024 → RD$16,031.
        assertEquals("16,031", YearEnd.plain(YearEnd.valueAt(3_800_000, 2024, 2, 2026)))
        // Aire acondicionado: RD$32,000 en junio de 2026, categoría 3 (15 %) → RD$27,200 (el año de compra cuenta completo).
        assertEquals(2_720_000, YearEnd.valueAt(3_200_000, 2026, 3, 2026))
        // Estación de soldar: RD$12,500 en agosto de 2026 → RD$9,375.
        assertEquals(937_500, YearEnd.valueAt(1_250_000, 2026, 2, 2026))
        // El desgaste de 2026 de los cuatro: RD$21,706 (y lo que valen: RD$77,919).
        val wear = YearEnd.wearIn(4_500_000, 2025, 2, 2026) + YearEnd.wearIn(3_800_000, 2024, 2, 2026) +
            YearEnd.wearIn(3_200_000, 2026, 3, 2026) + YearEnd.wearIn(1_250_000, 2026, 2, 2026)
        assertEquals("RD$21,706", YearEnd.pesos(wear, "RD$"))
        val value = YearEnd.valueAt(4_500_000, 2025, 2, 2026) + YearEnd.valueAt(3_800_000, 2024, 2, 2026) +
            YearEnd.valueAt(3_200_000, 2026, 3, 2026) + YearEnd.valueAt(1_250_000, 2026, 2, 2026)
        assertEquals("77,919", YearEnd.plain(value))
        // Antes de comprarlo no vale nada; el año que se vendió ya no se desgasta.
        assertEquals(0, YearEnd.valueAt(4_500_000, 2025, 2, 2024))
        assertEquals(0, YearEnd.wearIn(4_500_000, 2025, 2, 2027, disposedYear = 2027))
        // Edificios: 5 %; los tipos fáciles van a su categoría.
        assertEquals(5, YearEnd.ratePct(1))
        assertEquals(2, YearEnd.kind("computadoras").category)
        assertEquals(3, YearEnd.kind("maquinas").category)
        assertEquals("Se desgasta 25 % al año · categoría 2 de la DGII", YearEnd.rateText(2))
    }

    @Test
    fun escalaDelIr1YElIr2() {
        // Exento hasta RD$416,220.00 (la ganancia de la maqueta, RD$367,000, no paga).
        assertEquals(0, YearEnd.ir1(36_700_000))
        assertEquals(0, YearEnd.ir1(41_622_000))
        // 15 % del excedente: RD$500,000 → (500,000 − 416,220) × 15 % = RD$12,567.
        assertEquals(1_256_700, YearEnd.ir1(50_000_000))
        // RD$31,216 + 20 % del excedente de RD$624,329: RD$700,000 → 31,216 + 15,134.20 = RD$46,350.20.
        assertEquals(4_635_020, YearEnd.ir1(70_000_000))
        // RD$79,776 + 25 % del excedente de RD$867,123: RD$1,000,000 → 79,776 + 33,219.25 = RD$112,995.25.
        assertEquals(11_299_525, YearEnd.ir1(100_000_000))
        // Los tramos se tocan casi sin saltos (la DGII redondea la base de cada tramo a pesos).
        assertTrue(kotlin.math.abs(YearEnd.Ir1Scale.BASE_20 - YearEnd.ir1(YearEnd.Ir1Scale.TOP_15)) < 200)
        assertTrue(kotlin.math.abs(YearEnd.Ir1Scale.BASE_25 - YearEnd.ir1(YearEnd.Ir1Scale.TOP_20)) < 200)
        // Empresa: 27 %; con pérdida, nada.
        assertEquals(9_909_000, YearEnd.ir2(36_700_000))
        assertEquals(0, YearEnd.ir2(-5_000))
    }

    @Test
    fun elBalanceCuadra() {
        // La maqueta: activos 605,269 = pasivos 278,269 + capital 327,000 (140,000 + 367,000 − 180,000).
        val b = YearEnd.Balance(9_640_000, 1_825_000, 41_270_000, 7_791_900, 4_180_000, 21_430_000, 2_216_900, 14_000_000, 36_700_000, 18_000_000)
        assertEquals(60_526_900, b.assets)
        assertEquals(27_826_900, b.liabilities)
        assertEquals(32_700_000, b.capital)
        assertTrue(b.balances)
        assertFalse(b.startComputed)
        // Si lo que tenías al empezar no se escribió, se calcula para que cuadre.
        val calc = b.copy(opening = null)
        assertTrue(calc.startComputed && calc.balances)
        assertEquals(14_000_000, calc.start)
        // Con otro capital al empezar, sale la diferencia.
        val off = b.copy(opening = 15_000_000)
        assertFalse(off.balances)
        assertEquals(-1_000_000, off.diff)
    }

    @Test
    fun cuotasYPorAno() {
        // Sin tasa: cuántas cuotas de RD$9,850 faltan para RD$214,300 (la maqueta dice 22).
        assertEquals(22, YearEnd.installmentsLeft(21_430_000, 0.0, 985_000))
        // Con tasa (18 % anual): el interés es un mes de la tasa sobre lo que se debe; el resto baja la deuda.
        assertEquals(321_450L to 663_550L, YearEnd.split(21_430_000, 18.0, 985_000))
        assertTrue(YearEnd.installmentsLeft(21_430_000, 18.0, 985_000)!! > 22)
        // Una cuota que no cubre el interés no baja la deuda.
        assertNull(YearEnd.installmentsLeft(21_430_000, 120.0, 100_000))
        assertEquals(LocalDate(2027, 1, 5), YearEnd.nextDue(5, LocalDate(2026, 12, 18)))
        assertEquals(LocalDate(2027, 2, 28), YearEnd.nextDue(31, LocalDate(2027, 2, 1)))
        // Anticipos y lo que tenías al empezar, por año.
        val s = YearEnd.withYear(YearEnd.withYear("", 2025, 0), 2026, 15_000)
        assertEquals(mapOf(2026 to 15_000L, 2025 to 0L), YearEnd.perYear(s))
        assertEquals(mapOf(2025 to 0L), YearEnd.perYear(YearEnd.withYear(s, 2026, null)))
        // En enero se cierra el año que acaba de terminar.
        assertEquals(2025, YearEnd.suggestedYear(LocalDate(2026, 1, 10)))
        assertEquals(2026, YearEnd.suggestedYear(LocalDate(2026, 12, 18)))
    }

    // ---------------- En el negocio ----------------

    @Test
    fun prestamoRetirosYEquiposEnLaContabilidad(): Unit = runBlocking {
        val r = repo("conta")
        r.openCashSession(5_000_000)
        val p = r.product()
        r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 50_000, null)
        val bank = r.saveBankAccount(null, Banks.BANK, "Popular", Banks.CHECKING, "4521", 10_000_000, true, true)
        val today = Time.local(Time.now()).date
        // Un préstamo de RD$214,300 al 18 % y su cuota: el interés es gasto, el capital solo baja la deuda.
        val loan = r.saveLoan(null, "Banco · capital de trabajo", 21_430_000, 18.0, 985_000, 5, LocalDate(today.year, 1, 5))
        r.payLoan(loan, 321_450, 663_550, YearEnd.BANK, PayFrom(bank))
        // Un retiro de la caja y otro del banco: no son gasto.
        r.addOwnerDraw(800_000, YearEnd.CASH, note = "Para la casa")
        r.addOwnerDraw(1_500_000, YearEnd.BANK, PayFrom(bank))
        // Un equipo pagado desde la caja (no es gasto: se desgasta).
        r.saveAsset(null, "Impresora de etiquetas", "computadoras", today, 890_000, fromCash = true)
        val m = r.accountingMonth(today.year, today.monthNumber)
        assertEquals(listOf(321_450L), m.expenses.map { it.amount })
        assertEquals(YearEnd.INTEREST, m.expenses.single().category)
        assertEquals(Accounting.LOAN, m.expenses.single().source)
        // El interés no se reclasifica (viene del préstamo).
        r.setExpenseCategory(m.expenses.single(), "Otros")
        assertEquals(YearEnd.INTEREST, r.accountingMonth(today.year, today.monthNumber).expenses.single().category)
        // El libro diario sigue cuadrando, con las cuentas nuevas.
        val j = r.journal(today.year, today.monthNumber)
        assertEquals(j.sumOf { it.debit }, j.sumOf { it.credit })
        assertTrue(j.any { it.account == "Préstamos por pagar" && it.debit == 663_550L })
        assertTrue(j.any { it.account == "Retiros del dueño" && it.debit == 2_300_000L } || j.filter { it.account == "Retiros del dueño" }.sumOf { it.debit } == 2_300_000L)
        assertTrue(j.any { it.account == "Equipos del negocio" && it.debit == 890_000L })
        // El banco bajó; en el flujo de dinero salen como otras salidas.
        val flow = r.moneyFlow(0, Long.MAX_VALUE)
        assertEquals(-(985_000L + 1_500_000L), flow.filter { it.category == MoneyFlow.OTHER_OUT && it.text.isNotBlank() && (it.text.startsWith("Cuota") || it.text.startsWith("Retiro")) && it.amount < -900_000 }.sumOf { it.amount })
        // El año en números: los retiros no bajan la ganancia; el balance cuadra (capital al empezar calculado).
        val rep = r.yearReport(today.year)
        assertEquals(2_300_000, rep.numbers.draws)
        assertEquals(rep.numbers.sales - rep.numbers.cost - 321_450 - rep.numbers.wear, rep.numbers.profit)
        assertEquals(890_000 - YearEnd.valueAt(890_000, today.year, 2, today.year), rep.numbers.wear)
        assertEquals(21_430_000 - 663_550, rep.balance.loans)
        assertTrue(rep.balance.balances && rep.balance.startComputed)
        assertTrue(rep.steps[1] && rep.steps[2] && rep.steps[4])
        assertFalse(rep.steps[6])
        // El Excel del cierre: balance, resultados, equipos, préstamos y retiros.
        assertEquals(listOf("Balance", "Resultados del año", "Equipos", "Préstamos", "Retiros del dueño"), YearEnd.sheets(rep, "Bladi Tech").map { it.first })
        // Anular un retiro de la caja devuelve el efectivo.
        val draw = r.db.yearEndQueries.drawsBetween(0, Long.MAX_VALUE).executeAsList().first { it.source == YearEnd.CASH }
        val before = r.expectedCash(r.openCash.value!!)
        r.voidOwnerDraw(draw.id)
        assertEquals(before + 800_000, r.expectedCash(r.openCash.value!!))
        // Un préstamo con cuotas no se quita.
        assertFailsWith<RuleException> { r.deleteLoan(loan) }
        r.close()
    }

    @Test
    fun elAnoCerradoNoSeCambiaYLoDeHoySi(): Unit = runBlocking {
        val r = repo("cerrado")
        r.openCashSession(5_000_000)
        val p = r.product()
        val last = Time.local(Time.now()).date.year - 1
        // Una venta y un gasto del año pasado.
        val oldSale = r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 50_000, null)
        r.cashMove(CashMoveType.EXPENSE, 150_000, "Gasolina")
        val oldMove = r.db.cashSessionQueries.movesBetween(0, Long.MAX_VALUE).executeAsList().last()
        r.driver.execute(null, "UPDATE sale SET createdAt = ${ms(last, 12, 20)} WHERE id = $oldSale", 0)
        r.driver.execute(null, "UPDATE cashMove SET createdAt = ${ms(last, 12, 20)} WHERE id = ${oldMove.id}", 0)
        val bank = r.saveBankAccount(null, Banks.BANK, "Popular", Banks.CHECKING, "4521", 10_000_000, true, true)
        // Solo el dueño cierra el año.
        val anaId = r.saveUser(null, "Ana", "2468", Roles.SELLER, true)
        val ana = r.db.appUserQueries.selectById(anaId).executeAsOne()
        assertEquals("Solo el dueño puede cerrar el año", OpRules.deny(Op.CloseYear(last), ana.copy(permissions = "REPORTS")))
        assertNull(OpRules.deny(Op.CloseYear(last), r.currentUser.value))
        r.closeYear(last)
        assertFailsWith<RuleException> { r.closeYear(last) }
        val msg = YearEnd.lockedText(last)
        assertEquals("El año $last está cerrado. Corrígelo con una nota en ${last + 1} o pide al dueño que lo reabra.", msg)
        // Un gasto con fecha del año cerrado no entra; anular su venta, cambiar la categoría de su gasto o anotar una cuota tampoco.
        assertEquals(msg, assertFailsWith<RuleException> { r.bankEntry(bank, 300_000, "Luz de diciembre", at = ms(last, 12, 28)) }.message)
        assertEquals(msg, assertFailsWith<RuleException> { r.voidSale(oldSale, "Error") }.message)
        assertEquals(msg, assertFailsWith<RuleException> { r.setExpenseCategory("cash", oldMove.id, "Transporte") }.message)
        assertEquals(msg, assertFailsWith<RuleException> { r.saveAsset(null, "Vitrina", "muebles", LocalDate(last, 3, 1), 3_800_000) }.message)
        val loan = r.saveLoan(null, "Banco", 1_000_000, 0.0, 100_000, 5, LocalDate(last + 1, 1, 5))
        assertEquals(msg, assertFailsWith<RuleException> { r.payLoan(loan, 0, 100_000, YearEnd.OTHER, paidAt = ms(last, 12, 5)) }.message)
        assertTrue(r.saleById(oldSale)!!.status != com.vitrinapos.data.SaleStatus.VOID)
        // Lo de hoy sigue funcionando: vender, un gasto, anular la venta de hoy y un equipo de este año.
        val sale = r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 50_000, null)
        r.cashMove(CashMoveType.EXPENSE, 100_000, "Parqueo")
        r.voidSale(sale, "Se equivocó")
        r.bankEntry(bank, 200_000, "Internet")
        r.saveAsset(null, "Computadora", "computadoras", Time.local(Time.now()).date, 4_500_000)
        // El dueño lo reabre (queda en la actividad) y ya se puede.
        r.reopenYear(last, "Faltó una factura")
        r.bankEntry(bank, 300_000, "Luz de diciembre", at = ms(last, 12, 28))
        val log = r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().map { it.action }
        assertTrue("Cerró el año $last" in log && "Reabrió el año $last" in log)
        // Y se vuelve a cerrar.
        r.closeYear(last)
        assertTrue(last in r.closedYearsSync())
        r.close()
    }

    @Test
    fun permisosColaYRed() {
        assertEquals(listOf(Permission.REPORTS), OpRules.permissionFor(Op.SaveAsset(null, "x", "computadoras", "2026-01-01", 100)))
        assertEquals(listOf(Permission.REPORTS, Permission.CASH), OpRules.permissionFor(Op.AddOwnerDraw(100, YearEnd.CASH)))
        // Lo que tenías al empezar y los anticipos los anota quien lleva la contabilidad.
        assertEquals(listOf(Permission.SETTINGS, Permission.REPORTS), OpRules.permissionFor(Op.SaveSettings(mapOf("taxAdvances" to "2026:0"))))
        assertEquals(listOf(Permission.SETTINGS), OpRules.permissionFor(Op.SaveSettings(mapOf("taxAdvances" to "2026:0", "businessName" to "x"))))
        // Anotar espera en la cola sin internet; cerrar y reabrir el año piden internet.
        assertTrue(OfflineQueue.allowed(Op.SaveAsset(null, "x", "computadoras", "2026-01-01", 100)))
        assertTrue(OfflineQueue.allowed(Op.AddOwnerDraw(100, YearEnd.CASH)))
        assertTrue(OfflineQueue.allowed(Op.PayLoan(1, 0, 100, YearEnd.CASH)))
        assertFalse(OfflineQueue.allowed(Op.CloseYear(2026)))
        assertFalse(OfflineQueue.allowed(Op.ReopenYear(2026)))
        // Un principal viejo no lo entiende: espera a que lo actualicen.
        assertTrue(NET_LEVEL >= NET_LEVEL_YEAR_END)
        assertTrue(YearEnd.needsNewPrincipal(Op.CloseYear(2026)))
        assertFalse(YearEnd.needsNewPrincipal(Op.LogEvent("a", "b")))
    }

    @Test
    fun viajaAOtroEquipo(): Unit = runBlocking {
        val cloud = repo("nube")
        cloud.openCashSession(5_000_000)
        val today = Time.local(Time.now()).date
        val asset = cloud.saveAsset(null, "Aire acondicionado", "maquinas", minOf(LocalDate(today.year, 6, 1), today), 3_200_000)
        val loan = cloud.saveLoan(null, "Cooperativa", 5_000_000, 12.0, 300_000, 15, minOf(LocalDate(today.year, 2, 1), today))
        val pay = cloud.payLoan(loan, 50_000, 250_000, YearEnd.CASH)
        val draw = cloud.addOwnerDraw(600_000, YearEnd.CASH)
        cloud.closeYear(today.year - 1)
        val device = Repository(ServerLikePlatform(dir("equipo")))
        val page = cloud.changesPage(0, 1_000_000, false)
        assertTrue(setOf("asset", "loan", "loanPayment", "ownerDraw", "yearClose").all { it in page.changes.map { c -> c.t }.toSet() })
        device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
        assertEquals(3, device.db.yearEndQueries.assetById(asset).executeAsOne().category)
        assertEquals(12.0, device.db.yearEndQueries.loanById(loan).executeAsOne().rate)
        assertEquals(250_000, device.db.yearEndQueries.loanPayById(pay).executeAsOne().capital)
        assertEquals(600_000, device.db.yearEndQueries.drawById(draw).executeAsOne().amount)
        assertTrue(today.year - 1 in device.closedYearsSync())
        assertEquals("maquinas", RowCodec.read(cloud.driver, "asset", asset.toString())!!["kind"]!!.jsonPrimitive.content)
        device.close(); cloud.close()
    }
}
