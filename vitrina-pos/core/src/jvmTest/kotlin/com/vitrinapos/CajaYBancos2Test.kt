package com.vitrinapos

import com.vitrinapos.data.Accounting
import com.vitrinapos.data.BankReconcile
import com.vitrinapos.data.Banks
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.Gov
import com.vitrinapos.data.MoneyFlow
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PayFrom
import com.vitrinapos.data.PayPart
import com.vitrinapos.data.Payables
import com.vitrinapos.data.Payroll
import com.vitrinapos.data.PayrollRates
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.StatementField
import com.vitrinapos.data.Time
import com.vitrinapos.data.accountingMonth
import com.vitrinapos.data.journal
import com.vitrinapos.data.moneyFlow
import com.vitrinapos.net.HttpStatusException
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Caja y bancos (Fase 2): pagar desde un banco, el depósito de las tarjetas, sacar efectivo, cuadrar y el flujo de dinero. */
class CajaYBancos2Test {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(): Repository = Repository(ServerLikePlatform(dir("bancos2"))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0))
    }

    private suspend fun Repository.product(price: Long, code: String = "P-$price"): com.vitrinapos.db.Product =
        productById(saveProduct(ProductDraft(null, "Producto $code", code, null, null, price / 2, price, 100.0, 1.0, "und", false, true, null, "")))!!

    private suspend fun Repository.popular(opening: Long = 0): Long = saveBankAccount(null, Banks.BANK, "Banco Popular", Banks.CHECKING, "4521", opening, true, true)
    private suspend fun Repository.balance(id: Long) = moneyOverview().accounts.first { it.id == id }.balance
    private fun Repository.cash() = expectedCashNow(db.cashSessionQueries.selectOpen(deviceId).executeAsOne())
    private suspend fun Repository.expense(concept: String, amount: Long): Long =
        applyLocal(Op.SavePayable(null, Payables.EXPENSE, null, "Edenorte", concept, "", amount, null, "", "")).jsonPrimitive.content.toLong()

    @Test
    fun pagarSuplidorGastoYNominaDesdeElBanco(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(200_000)
        val bank = r.popular(1_000_000)
        // Cuenta por pagar desde el banco: baja el banco, la caja no.
        val luz = r.expense("Luz de noviembre", 300_000)
        val payId = r.payPayable(luz, 300_000, PaymentMethods.TRANSFER, bank = PayFrom(bank, Banks.FORM_CHECK, "000123"))
        assertEquals(700_000, r.balance(bank))
        assertEquals(200_000, r.cash())
        val out = r.db.bankQueries.movesByLink("payablePay:$payId").executeAsList().single()
        assertEquals(-300_000, out.amount); assertEquals(Banks.PAY, out.kind); assertEquals(Banks.FORM_CHECK, out.method); assertEquals("000123", out.doc)
        // Saldo insuficiente según Vitrina: se paga igual (el banco puede estar atrasado) y queda en negativo.
        val renta = r.expense("Alquiler", 900_000)
        r.payPayable(renta, 900_000, PaymentMethods.TRANSFER, bank = PayFrom(bank))
        assertEquals(-200_000, r.balance(bank))
        // Anular el pago: el dinero vuelve a contar en el banco.
        val pay2 = r.db.payableQueries.paymentsOf(renta).executeAsList().single()
        r.applyLocal(Op.VoidPayablePayment(pay2.id, "Error", r.deviceId, "Ana"))
        assertEquals(700_000, r.balance(bank))
        // Desde un banco no se paga "en efectivo".
        assertFailsWith<RuleException> { r.payPayable(renta, 100_000, PaymentMethods.CASH, bank = PayFrom(bank)) }

        // Un gasto desde el banco: entra a la contabilidad del mes con su categoría.
        val g = r.bankEntry(bank, 15_000, "Cargo por manejo de cuenta", "Cargos bancarios", Banks.FORM_DEBIT)
        assertEquals(685_000, r.balance(bank))
        val now = Time.local(Time.now()).date
        val month = r.accountingMonth(now.year, now.monthNumber)
        val e = month.expenses.single { it.source == Accounting.BANK }
        assertEquals(15_000, e.amount); assertEquals("Cargos bancarios", e.category); assertEquals(g, e.id)
        r.setExpenseCategory(Accounting.BANK, g, "Banco")
        assertEquals("Banco", r.db.bankQueries.moveById(g).executeAsOne().category)
        // En el libro diario cuadra.
        val j = r.journal(now.year, now.monthNumber)
        assertEquals(j.sumOf { it.debit }, j.sumOf { it.credit })

        // Nómina desde el banco: sale el neto del banco.
        val emp = r.saveUser(null, "María Pérez", "1357", Roles.SELLER, true)
        val (from, to) = Time.startOfDay() to Time.addDays(Time.startOfDay(), 1)
        val line = Payroll.line(emp, "María Pérez", "", 1_100_000, 0, 0, 2_200_000, 0, "", 0, "", emptyMap(), PayrollRates())
        r.payPayroll(from, to, listOf(line), false, bank = PayFrom(bank, ref = "NOM-1"))
        assertEquals(685_000 - line.net, r.balance(bank))
        assertEquals(200_000, r.cash())
        val payroll = r.db.payrollQueries.payrollOf(from, to).executeAsOne()
        assertEquals(-line.net, r.db.bankQueries.movesByLink("payroll:${payroll.id}").executeAsList().single().amount)
        assertFailsWith<RuleException> { r.payPayroll(from + 1, to, listOf(line), true, bank = PayFrom(bank)) }
        // Avance y pago a la TSS desde el banco (anular el de la TSS lo devuelve).
        r.giveAdvance(emp, 50_000, 2, "", false, PayFrom(bank))
        val before = r.balance(bank)
        val tss = r.govDues().first { it.kind == Gov.TSS }
        r.payGovernment(tss, tss.left, 0, "", Gov.BANK, Time.now(), PayFrom(bank, ref = "TSS-77"))
        assertEquals(before - tss.left, r.balance(bank))
        val gp = r.db.payrollQueries.govPaidBetween(0, Long.MAX_VALUE).executeAsList().single()
        assertEquals("TSS-77", gp.ref)
        r.voidGovPayment(gp.id)
        assertEquals(before, r.balance(bank))
        assertFailsWith<RuleException> { r.payGovernment(tss, tss.left, 0, "", Gov.CASH, Time.now(), PayFrom(bank)) }
        r.close()
    }

    @Test
    fun desdeLaCajaComoAntesYEquiposViejos(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(500_000)
        val bank = r.popular(100_000)
        val luz = r.expense("Agua", 120_000)
        r.payPayable(luz, 120_000, PaymentMethods.CASH)
        assertEquals(380_000, r.cash())
        assertEquals(100_000, r.balance(bank))
        val m = r.db.cashSessionQueries.movesBetween(0, Long.MAX_VALUE).executeAsList().single()
        assertEquals(CashMoveType.EXPENSE, m.type); assertEquals("payable:$luz", m.ref)
        // Un equipo viejo manda el pago sin "bank": se lee igual y paga desde la caja.
        val luz2 = r.expense("Agua diciembre", 80_000)
        val json = Op.json.encodeToString(Op.serializer(), Op.PayPayable(luz2, 80_000, PaymentMethods.CASH, "", r.deviceId, "Ana"))
        val old = JsonObject(Op.json.parseToJsonElement(json).jsonObject.filterKeys { it != "bank" })
        val op = Op.json.decodeFromJsonElement(Op.serializer(), old) as Op.PayPayable
        assertNull(op.bank)
        r.applyLocal(op)
        assertEquals(300_000, r.cash())
        assertEquals(100_000, r.balance(bank))
        // Nómina "sacar de la caja": como siempre (y queda marcada para el flujo de dinero).
        val emp = r.saveUser(null, "Pedro", "8642", Roles.SELLER, true)
        r.giveAdvance(emp, 50_000, 1, "", true)
        assertEquals(250_000, r.cash())
        assertEquals("advance", r.db.cashSessionQueries.movesBetween(0, Long.MAX_VALUE).executeAsList().last().ref)

        // Permisos: pagar desde la caja con Compras; desde un banco, además "Caja y bancos".
        r.saveUser(null, "Luis", "2222", Roles.SELLER, true)
        val luis = r.db.appUserQueries.selectAll().executeAsList().first { it.name == "Luis" }
        r.setUserPermissions(luis.id, setOf(Permission.PURCHASES, Permission.CASH))
        val l2 = r.db.appUserQueries.selectById(luis.id).executeAsOne()
        val fromCash = Op.PayPayable(luz2, 1, PaymentMethods.CASH, "", r.deviceId, "Luis")
        assertNull(OpRules.deny(fromCash, l2))
        assertTrue(OpRules.deny(fromCash.copy(method = PaymentMethods.TRANSFER, bank = PayFrom(bank)), l2)!!.contains("Caja y bancos"))
        assertTrue(OpRules.deny(Op.CashFromBank(bank, 1, r.deviceId), l2)!!.contains("Caja y bancos"))
        assertTrue(OpRules.deny(Op.SettleCards(1, bank, listOf(1), 1, 0.0, 0, 0, 0, 1), l2)!!.contains("Caja y bancos"))
        r.close()
    }

    @Test
    fun depositoDeLasTarjetasConComisionEItbis(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(0)
        val bank = r.popular()
        val p = r.product(155_000)
        repeat(4) { r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CARD, 0, null) }
        val cards = r.db.bankQueries.accounts().executeAsList().single { it.kind == Banks.CARDS }
        val pending = r.unsettledCards(cards.id)
        assertEquals(4, pending.size)
        assertEquals(620_000, pending.sumOf { it.amount })
        // 3.5 % de comisión y el 18 % de ITBIS sobre la comisión.
        val calc = Banks.settle(620_000, 3.5, 0)
        assertEquals(21_700, calc.fee); assertEquals(3_906, calc.feeTax); assertEquals(594_394, calc.net)
        // Llegó otro monto: la diferencia va a la comisión.
        val s = Banks.settle(620_000, 3.5, 0, arrived = 594_000)
        assertEquals(21_700 + 394, s.fee); assertEquals(394, s.diff); assertEquals(620_000, s.costs + s.net)
        val id = r.settleCards(cards.id, bank, pending, 3.5, s, "Azul", "LQ-55")
        assertEquals(0, r.balance(cards.id), "sale el bruto de tarjetas por depositar")
        assertEquals(594_000, r.balance(bank), "entra el neto al banco")
        assertTrue(r.unsettledCards(cards.id).isEmpty())
        assertEquals(3.5, r.db.bankQueries.accountById(cards.id).executeAsOne().feePct)
        assertEquals("Azul", r.db.bankQueries.accountById(cards.id).executeAsOne().processor)
        // El gasto del mes: comisión + ITBIS + retención, en "Comisiones de tarjetas".
        val now = Time.local(Time.now()).date
        val e = r.accountingMonth(now.year, now.monthNumber).expenses.single { it.source == Accounting.SETTLE }
        assertEquals(26_000, e.amount); assertEquals(Banks.CARD_FEES, e.category); assertEquals(id, e.id)
        // No se deposita dos veces lo mismo, y lo que no suma no se guarda.
        assertFailsWith<RuleException> { r.settleCards(cards.id, bank, pending, 3.5, s, "Azul") }
        r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CARD, 0, null)
        val more = r.unsettledCards(cards.id)
        assertFailsWith<RuleException> { r.settleCards(cards.id, bank, more, 3.5, s, "Azul") }
        // Con retención.
        val withRet = Banks.settle(155_000, 3.5, 3_100)
        assertEquals(155_000, withRet.costs + withRet.net)
        r.settleCards(cards.id, bank, more, 3.5, withRet, "Azul")
        assertEquals(594_000 + withRet.net, r.balance(bank))
        r.close()
    }

    @Test
    fun moverDesdeLasTarjetasMarcaLosCobrosDepositados(): Unit = runBlocking {
        val folder = dir("moverTarjetas")
        val r = Repository(ServerLikePlatform(folder)).also { it.saveSettings(it.currentSettings().copy(taxRate = 0.0)) }
        r.openCashSession(0)
        val bank = r.popular()
        val p = r.product(100_000)
        repeat(4) { r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CARD, 0, null) }
        val cards = r.db.bankQueries.accounts().executeAsList().single { it.kind == Banks.CARDS }
        val all = r.unsettledCards(cards.id)
        assertEquals(4, all.size)
        // Se movió lo que llegó de dos cobros, ya sin la comisión (196,500 de 200,000): los dos más viejos quedan depositados.
        r.moveMoney(cards.id, bank, 196_500)
        assertEquals(all.drop(2).map { it.id }, r.unsettledCards(cards.id).map { it.id })
        val st = r.recentSettles(cards.id).single()
        assertEquals(Banks.MOVED, st.status); assertEquals(200_000, st.gross); assertEquals(196_500, st.net); assertEquals(2, st.count)
        assertEquals(bank, st.bankId)
        // Sin comisión ni gasto: no sale en la contabilidad y los montos quedan como se movieron.
        val now = Time.local(Time.now()).date
        assertTrue(r.accountingMonth(now.year, now.monthNumber).expenses.none { it.source == Accounting.SETTLE })
        assertEquals(196_500, r.balance(bank))
        assertEquals(400_000 - 196_500, r.balance(cards.id))
        // Un monto que no cubre ni la mitad de un cobro no lo marca.
        r.moveMoney(cards.id, bank, 30_000)
        assertEquals(2, r.unsettledCards(cards.id).size)

        // Como en la Fase 1: el movimiento se hizo sin marcar los cobros. Al abrir, se marcan (sin tocar montos) y no se repite.
        r.driver.execute(null, "UPDATE bankMove SET settleId = NULL, link = ''", 0)
        r.driver.execute(null, "DELETE FROM cardSettle", 0)
        val before = r.db.bankQueries.allMoves(100).executeAsList().map { it.id to it.amount }
        assertEquals(4, r.unsettledCards(cards.id).size)
        r.close()
        val again = Repository(ServerLikePlatform(folder))
        assertEquals(2, again.unsettledCards(cards.id).size)
        assertEquals(before, again.db.bankQueries.allMoves(100).executeAsList().map { it.id to it.amount })
        assertEquals(0, again.markOldCardMoves())
        assertEquals(1, again.recentSettles(cards.id).size)
        // La cuenta de tarjetas sigue mostrando "Registrar depósito" solo para lo que falta.
        again.settleCards(cards.id, bank, again.unsettledCards(cards.id), 3.5, Banks.settle(200_000, 3.5, 0), "Azul")
        assertTrue(again.unsettledCards(cards.id).isEmpty())
        again.close()
    }

    @Test
    fun sacarEfectivoDelBancoParaLaCaja(): Unit = runBlocking {
        val r = repo()
        val bank = r.popular(1_000_000)
        assertFailsWith<RuleException> { r.cashFromBank(bank, 500_000) }
        r.openCashSession(100_000)
        r.cashFromBank(bank, 500_000, "Para cambio")
        assertEquals(500_000, r.balance(bank))
        assertEquals(600_000, r.cash(), "el efectivo esperado de la caja sube")
        val session = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne()
        val sm = r.cashSummary(session)
        assertEquals(600_000, sm.expected)
        val m = sm.moves.single()
        assertEquals(CashMoveType.IN, m.type)
        assertTrue(m.ref.startsWith("bank:"))
        assertTrue(m.note.startsWith("Del banco Banco Popular"))
        r.close()
    }

    private fun day(back: Int): LocalDate = Time.local(Time.now()).date.minus(DatePeriod(days = back))
    private fun dmy(d: LocalDate) = "%02d/%02d/%d".format(d.dayOfMonth, d.monthNumber, d.year)

    @Test
    fun leerEstadosDeCuentaDeDistintosBancos() {
        // Popular: CSV con coma, débito y crédito aparte, lo más viejo arriba.
        val popular = """
            Fecha,Descripción,Referencia,Débito,Crédito,Balance
            05/12/2026,DEP EFECTIVO 00451,00451,,"25,000.00","25,000.00"
            08/12/2026,CARGO MANEJO CUENTA,,150.00,,"24,850.00"
            08/12/2026,TRF 778812 ANA RODRIGUEZ,778812,,"1,950.00","26,800.00"
        """.trimIndent()
        val a = BankReconcile.read(Sheets.read("popular.csv", popular.toByteArray()))
        assertEquals(0, a.header)
        assertEquals(listOf(2_500_000L, -15_000L, 195_000L), a.lines.map { it.amount })
        assertEquals(Time.startOfDay(LocalDate(2026, 12, 8)), a.lines.last().date)
        assertEquals(2_680_000, a.closing)
        assertEquals("778812", a.lines.last().ref)
        // BHD: punto y coma, coma decimal, lo más nuevo arriba.
        val bhd = """
            Fecha Transacción;Concepto;Referencia;Retiros;Depósitos;Balance
            08-12-2026;TRANSFERENCIA RECIBIDA;778812;;1.950,00;26.800,00
            08-12-2026;COMISION MANEJO;;150,00;;24.850,00
            05-12-2026;DEPOSITO;00451;;25.000,00;25.000,00
        """.trimIndent()
        val b = BankReconcile.read(Sheets.read("bhd.csv", bhd.toByteArray(Charsets.ISO_8859_1)))
        assertEquals(listOf(2_500_000L, -15_000L, 195_000L), b.lines.map { it.amount })
        assertEquals(2_680_000, b.closing, "el balance de la fila más nueva")
        assertEquals(StatementField.DEBIT, b.map[3]); assertEquals(StatementField.CREDIT, b.map[4])
        // Banreservas: Excel con títulos arriba, la fecha como número de Excel y un solo monto con signo.
        val serial = { d: LocalDate -> (d.toEpochDays() - LocalDate(1899, 12, 30).toEpochDays()).toString() }
        val xlsx = Sheets.writeXlsx(listOf("Movimientos" to listOf(
            listOf("BANRESERVAS"), listOf("Estado de cuenta 9600012"), listOf(""),
            listOf("Fecha", "Descripción", "No. Documento", "Monto", "Balance"),
            listOf(serial(LocalDate(2026, 12, 5)), "DEPOSITO EN EFECTIVO", "00451", "25000", "25000"),
            listOf(serial(LocalDate(2026, 12, 8)), "CARGO POR SERVICIO", "", "-150", "24850"),
        )), numeric = setOf(0, 3, 4))
        val c = BankReconcile.read(Sheets.read("banreservas.xlsx", xlsx))
        assertEquals(3, c.header)
        assertEquals(listOf(Time.startOfDay(LocalDate(2026, 12, 5)), Time.startOfDay(LocalDate(2026, 12, 8))), c.lines.map { it.date })
        assertEquals(listOf(2_500_000L, -15_000L), c.lines.map { it.amount })
        assertEquals(2_485_000, c.closing)
        // Fechas y montos sueltos.
        assertEquals(LocalDate(2026, 12, 8), BankReconcile.date("08-dic-2026"))
        assertEquals(LocalDate(2026, 12, 8), BankReconcile.date("2026-12-08 00:00:00"))
        assertEquals(LocalDate(2026, 12, 31), BankReconcile.date("12/31/2026", BankReconcile.dayFirst(listOf("12/31/2026"))))
        assertEquals(-15_000, BankReconcile.money("(150.00)")); assertEquals(-15_000, BankReconcile.money("150.00-"))
        assertEquals(195_000, BankReconcile.money("RD$ 1,950.00")); assertEquals(195_000, BankReconcile.money("1.950,00"))
        assertNull(BankReconcile.money("Balance anterior"))
        // Columnas que no se reconocen: se eligen a mano.
        val raro = listOf(listOf("F. Op", "Glosa", "Valor RD"), listOf("08/12/2026", "PAGO", "-150"))
        assertTrue(!BankReconcile.read(raro).usable)
        val chosen = BankReconcile.read(raro, 0, listOf(StatementField.DATE, StatementField.TEXT, StatementField.AMOUNT))
        assertEquals(-15_000, chosen.lines.single().amount)
    }

    @Test
    fun cuadrarConElEstadoDeCuenta(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(3_000_000)
        val bank = r.popular()
        val p = r.product(195_000); val q = r.product(100_000)
        val ana = r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.TRANSFER, 0, null, pays = listOf(PayPart(PaymentMethods.TRANSFER, 195_000, accountId = bank, ref = "778812")))
        val other = r.recordSale(listOf(CartLine.of(q)), null, 0, PaymentMethods.TRANSFER, 0, null, pays = listOf(PayPart(PaymentMethods.TRANSFER, 100_000, accountId = bank)))
        r.depositCash(bank, 2_500_000, "00451")
        val today = day(0); val yesterday = day(1)
        val csv = "Fecha,Descripción,Referencia,Débito,Crédito,Balance\n" +
            "${dmy(yesterday)},DEP EFECTIVO 00451,00451,,\"25,000.00\",\"25,000.00\"\n" +
            "${dmy(today)},CARGO MANEJO CUENTA,,150.00,,\"24,850.00\"\n" +
            "${dmy(today)},TRF 778812 ANA RODRIGUEZ,,,\"1,950.00\",\"26,800.00\"\n"
        val st = BankReconcile.read(Sheets.read("estado.csv", csv.toByteArray()))
        fun matchNow() = runBlocking { BankReconcile.match(st.lines, r.reconMoves(bank, st.from!!, st.to!!), r::moveRef) }
        var m = matchNow()
        assertEquals(2, m.count { it.status == BankReconcile.MATCH })
        assertEquals(-15_000, m.single { it.status == BankReconcile.ONLY_BANK }.amount)
        val missing = m.single { it.status == BankReconcile.ONLY_APP }
        assertEquals(100_000, missing.amount)
        assertEquals(r.db.bankQueries.movesBySale(ana).executeAsList().single().id, m.first { it.amount == 195_000L }.move!!.id, "la misma referencia")
        // Cifras: según el banco y en Vitrina (al cierre del estado de cuenta).
        val appBalance = r.balanceAt(bank, st.to!! + 86_400_000L)
        assertEquals(195_000 + 100_000 + 2_500_000, appBalance)
        assertEquals(2_680_000, st.closing)
        // Acciones: anotar el cargo como gasto (con la fecha del banco) y marcar "No llegó" la que no salió.
        val line = m.single { it.status == BankReconcile.ONLY_BANK }.line!!
        r.bankEntry(bank, 15_000, line.text, "Cargos bancarios", Banks.FORM_DEBIT, at = line.date + 12 * 3_600_000L)
        r.checkTransfer(missing.move!!.id, Banks.MISSING)
        m = matchNow()
        assertTrue(m.all { it.status == BankReconcile.MATCH }, m.toString())
        val after = r.balanceAt(bank, st.to!! + 86_400_000L)
        assertEquals(2_680_000, after, "ya cuadra con el banco")
        // Terminar el cuadre: se guarda y la transferencia que salió en el banco queda confirmada.
        assertEquals(Banks.PENDING, r.db.bankQueries.movesBySale(ana).executeAsList().single().status)
        val id = r.finishRecon(bank, st, m, st.closing!!, after, "estado.csv")
        val mv = r.db.bankQueries.movesBySale(ana).executeAsList().single()
        assertEquals(Banks.OK, mv.status); assertEquals(id, mv.reconId)
        assertEquals(Banks.CONFIRMED, r.db.bankQueries.paysBySale(ana).executeAsList().single().status)
        val saved = r.recons(bank).single()
        assertEquals(2_680_000, saved.bankBalance); assertEquals(3L, saved.matched); assertTrue(saved.rows.contains("778812"))
        assertTrue(r.reconMoves(bank, st.from!!, st.to!!).isEmpty(), "lo cuadrado no se vuelve a emparejar")
        assertEquals(Banks.MISSING, r.db.bankQueries.movesBySale(other).executeAsList().single().status)
        r.close()
    }

    @Test
    fun flujoDeDineroSinMovimientosInternos(): Unit = runBlocking {
        val r = repo()
        r.openCashSession(0)
        val bank = r.popular(5_000_000)
        val p = r.product(100_000); val t = r.product(50_000); val c = r.product(40_000)
        r.recordSale(listOf(CartLine.of(p)), null, 0, PaymentMethods.CASH, 100_000, null)
        r.recordSale(listOf(CartLine.of(t)), null, 0, PaymentMethods.TRANSFER, 0, null, pays = listOf(PayPart(PaymentMethods.TRANSFER, 50_000, accountId = bank)))
        r.recordSale(listOf(CartLine.of(c)), null, 0, PaymentMethods.CARD, 0, null)
        // Entre cuentas propias: no cuenta.
        r.depositCash(bank, 60_000, "1")
        r.cashFromBank(bank, 20_000)
        val cards = r.db.bankQueries.accounts().executeAsList().single { it.kind == Banks.CARDS }
        r.settleCards(cards.id, bank, r.unsettledCards(cards.id), 5.0, Banks.settle(40_000, 5.0, 0, arrived = 38_000), "Azul")
        // Salidas.
        val luz = r.expense("Luz", 30_000)
        r.payPayable(luz, 30_000, PaymentMethods.TRANSFER, bank = PayFrom(bank))
        r.bankEntry(bank, 5_000, "Cargo", "Cargos bancarios")
        val emp = r.saveUser(null, "Pedro", "8642", Roles.SELLER, true)
        r.giveAdvance(emp, 10_000, 1, "", false, PayFrom(bank))
        val (from, to) = Time.startOfMonth() to Time.addDays(Time.startOfDay(), 1)
        val all = MoneyFlow.group(r.moneyFlow(from, to), MoneyFlow.months(6)).last()
        val cat = all.byCategory().toMap()
        assertEquals(190_000, cat[MoneyFlow.SALES])
        assertEquals(-35_000, cat[MoneyFlow.EXPENSES])
        assertEquals(-10_000, cat[MoneyFlow.PAYROLL])
        assertEquals(-2_000, cat[MoneyFlow.CARD_FEES])
        assertNull(cat[MoneyFlow.OTHER_IN], "sacar efectivo del banco no es entrada")
        assertEquals(190_000, all.inflow); assertEquals(47_000, all.outflow); assertEquals(143_000, all.left)
        // Una cuenta: el banco sin depósitos, sin el efectivo para la caja y sin el depósito de las tarjetas.
        val b = r.moneyFlow(from, to, bank.toString())
        assertEquals(50_000L - 30_000 - 5_000 - 10_000, b.sumOf { it.amount })
        assertEquals(listOf(MoneyFlow.SALES, MoneyFlow.EXPENSES, MoneyFlow.EXPENSES, MoneyFlow.PAYROLL), b.map { it.category })
        val cash = r.moneyFlow(from, to, MoneyFlow.CASH)
        assertEquals(100_000, cash.sumOf { it.amount })
        val crd = r.moneyFlow(from, to, cards.id.toString())
        assertEquals(40_000L - 2_000, crd.sumOf { it.amount })
        // Exportar: un resumen por mes y el detalle.
        val sheets = MoneyFlow.sheets(MoneyFlow.group(r.moneyFlow(from, to), MoneyFlow.months(6)), "Todas las cuentas")
        assertEquals(listOf("Flujo de dinero", "Detalle"), sheets.map { it.first })
        assertTrue(sheets[0].second.any { it.first() == "Quedó" && it.last() == "1430.00" })
        r.close()
    }

    /** La red del equipo hacia la nube. */
    private class Red(val cloud: Repository) : RemoteGateway {
        @Volatile var down = false
        override val knownOffline get() = down
        override suspend fun execute(op: Op, opId: String): JsonElement {
            if (down) throw OfflineException("Sin internet")
            return try { cloud.applyLocalOnce(op, "Caja", "Caja", opId = opId).first } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
        }
        override suspend fun uploadImage(name: String, file: File) {}
    }

    @Test
    fun sinInternetEnLaCola(): Unit = runBlocking {
        val cloud = repo()
        val bank = cloud.popular(1_000_000)
        val p = cloud.product(80_000)
        val d = dir("equipo2")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        val device = Repository(ServerLikePlatform(d))
        val red = Red(cloud)
        device.remote = red
        fun pull() {
            val since = device.metaGet("lastSeq")?.toLongOrNull() ?: 0
            val page = cloud.changesPage(since, 1_000_000, false)
            device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
            device.metaPut("lastSeq", page.last.toString())
        }
        device.openCashSession(0)
        pull()
        device.recordSale(listOf(CartLine.of(device.productById(p.id)!!)), null, 0, PaymentMethods.CARD, 0, null)
        pull()
        val cards = device.db.bankQueries.accounts().executeAsList().single { it.kind == Banks.CARDS }
        red.down = true
        assertTrue(OfflineQueue.allowed(Op.CashFromBank(bank, 1, "")) && OfflineQueue.allowed(Op.BankEntry(bank, 1, "x")))
        device.cashFromBank(bank, 300_000)
        assertEquals(300_000, device.expectedCashNow(device.db.cashSessionQueries.selectOpen(device.deviceId).executeAsOne()), "la caja ya lo cuenta sin internet")
        device.bankEntry(bank, 12_000, "Cargo del banco", "Cargos bancarios")
        device.settleCards(cards.id, bank, device.unsettledCards(cards.id), 3.5, Banks.settle(80_000, 3.5, 0), "Azul")
        assertEquals(3L, device.db.syncQueries.outboxCount().executeAsOne())
        // Terminar un cuadre pide internet.
        val st = BankReconcile.read(listOf(listOf("Fecha", "Monto"), listOf(dmy(day(0)), "-120")))
        assertFailsWith<OfflineException> { device.finishRecon(bank, st, emptyList(), 0, 0, "x.csv") }
        red.down = false
        device.sendOutbox { id, op -> cloud.applyLocalOnce(op, "Caja", "Caja", opId = id).first to "" }
        assertEquals(0L, device.db.syncQueries.outboxCount().executeAsOne())
        val net = Banks.settle(80_000, 3.5, 0).net
        assertEquals(1_000_000 - 300_000 - 12_000 + net, cloud.moneyOverview().accounts.first { it.id == bank }.balance)
        assertTrue(cloud.unsettledCards(cards.id).isEmpty())
        assertNotNull(cloud.db.bankQueries.movesBetween(0, Long.MAX_VALUE).executeAsList().firstOrNull { it.kind == Banks.WITHDRAW })
        device.close(); cloud.close()
    }
}
