package com.vitrinapos

import com.vitrinapos.data.Banks
import com.vitrinapos.data.Bonus
import com.vitrinapos.data.EmployeeDraft
import com.vitrinapos.data.EmployeePay
import com.vitrinapos.data.Hr
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.OfflineException
import com.vitrinapos.data.PayFrom
import com.vitrinapos.data.Payroll
import com.vitrinapos.data.PayrollRates
import com.vitrinapos.data.Permission
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.decideLeave
import com.vitrinapos.data.giveLoan
import com.vitrinapos.data.giveRaise
import com.vitrinapos.data.hrFile
import com.vitrinapos.data.importHrFile
import com.vitrinapos.data.repayAdvance
import com.vitrinapos.data.saveEmployee
import com.vitrinapos.data.saveHrDoc
import com.vitrinapos.data.saveLeave
import com.vitrinapos.data.saveOvertime
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.RowCodec
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Recursos Humanos (59): empleados sin entrada al programa, préstamos en cuotas, vacaciones por ley, horas extras,
 * aumentos, la nómina semanal, el volante y que todo viaje a los otros equipos.
 */
class RecursosHumanosTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private suspend fun repo(name: String = "rrhh"): Repository = Repository(ServerLikePlatform(dir(name))).also { r ->
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, requireCash = false))
    }

    private fun Repository.user(id: Long) = db.appUserQueries.selectById(id).executeAsOne()

    private suspend fun Repository.admin(): Long {
        val id = saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
        currentUser.value = user(id)
        return id
    }

    private fun draft(name: String, salary: Long = 3_200_000, freq: String = Bonus.FORTNIGHTLY, hired: LocalDate = LocalDate(2021, 10, 1), usesApp: Boolean = false, job: String = "Encargada") =
        EmployeeDraft(null, name, "809-555-0145", hiredAt = Time.startOfDay(hired), jobTitle = job, contract = Hr.FIXED,
            pay = EmployeePay(salary, 0.0, freq, Hr.TRANSFER, "Banreservas", "9600123344410", "001-1234567-8", "01234567", "Popular", "Humano"), usesApp = usesApp)

    @Test
    fun empleadoSinEntradaNoPuedeEntrar(): Unit = runBlocking {
        val r = repo()
        // Sin usuarios con PIN el negocio trabaja sin usuarios; un empleado sin entrada no cambia eso.
        val pedro = r.saveEmployee(draft("Pedro Gómez Lara", job = "Delivery"))
        val p = r.user(pedro)
        assertEquals(0L, p.usesApp)
        assertEquals("", p.pinHash)
        assertTrue(Hr.loginUsers(r.db.appUserQueries.selectAll().executeAsList()).isEmpty(), "sigue siendo un negocio sin usuarios")
        // Ningún PIN le sirve (ni uno vacío).
        assertTrue(r.pinAttempt(p, "", true) !is Repository.PinResult.Ok)
        assertTrue(r.pinAttempt(p, "1234", true) !is Repository.PinResult.Ok)
        // No puede hacer nada en el programa aunque un equipo diga que es él.
        assertEquals("Ese empleado no entra al programa", OpRules.deny(Op.OpenCash(0, "x", "x"), p))
        // Los datos privados quedan guardados.
        assertEquals("001-1234567-8", p.cedula); assertEquals("9600123344410", p.bankAccount); assertEquals("Popular", p.afp)
        assertEquals("••• 4410", Hr.mask(p.bankAccount))

        // Con el administrador ya hay usuarios; el empleado sin entrada sigue fuera.
        r.admin()
        val logins = Hr.loginUsers(r.db.appUserQueries.selectAll().executeAsList())
        assertEquals(listOf("Bladimir Sánchez"), logins.map { it.name })
        // Encenderle "Usa el programa" pide el PIN; con él, entra.
        assertFailsWith<RuleException> { r.saveEmployee(draft("Pedro Gómez Lara", job = "Delivery").copy(id = pedro, usesApp = true)) }
        r.saveEmployee(draft("Pedro Gómez Lara", job = "Delivery").copy(id = pedro, usesApp = true, role = Roles.SELLER), "1357")
        assertTrue(r.pinAttempt(r.user(pedro), "1357", true) is Repository.PinResult.Ok)
        // Apagarlo otra vez le borra el PIN: nunca más entra (tampoco en un equipo viejo, que no sabe de "usa el programa").
        r.saveEmployee(draft("Pedro Gómez Lara", job = "Delivery").copy(id = pedro, usesApp = false))
        assertEquals("", r.user(pedro).pinHash)
        assertTrue(r.pinAttempt(r.user(pedro), "1357", true) !is Repository.PinResult.Ok)
        // El historial lo cuenta.
        val events = r.db.hrQueries.eventsOf(pedro).executeAsList().map { it.title }
        assertTrue(events.any { it.startsWith("Entró a trabajar") }); assertTrue(events.any { it == "Ya no entra al programa" })
        // No se puede dejar el negocio sin administrador que entre.
        val adminId = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }.id
        assertFailsWith<RuleException> { r.saveEmployee(EmployeeDraft(adminId, "Bladimir Sánchez", usesApp = false)) }
    }

    @Test
    fun permisosDeRecursosHumanos(): Unit = runBlocking {
        val r = repo()
        r.admin()
        val cajera = r.saveUser(null, "Ana Pérez", "1111", Roles.CASHIER, true)
        val ana = r.user(cajera)
        // Una cajera no ve salarios ni da préstamos; sí puede pedir sus propias vacaciones.
        assertNotNull(OpRules.deny(Op.SaveEmployee(draft("X")), ana))
        assertNotNull(OpRules.deny(Op.GiveAdvance(cajera, 100, 1, "", false, loan = true), ana))
        assertEquals(null, OpRules.deny(Op.SaveLeave(cajera, Hr.VACATION, "2026-12-22", "2026-12-31", 7, request = true), ana))
        assertNotNull(OpRules.deny(Op.SaveLeave(cajera + 1, Hr.VACATION, "2026-12-22", "2026-12-31", 7, request = true), ana))
        assertNotNull(OpRules.deny(Op.DecideLeave(1, true), ana))
        // Con "Recursos Humanos" registra empleados, pero sin "Salarios" no manda salarios ni da entrada al programa.
        r.setUserPermissions(cajera, setOf(Permission.SELL, Permission.HR_STAFF))
        val ana2 = r.user(cajera)
        assertEquals(null, OpRules.deny(Op.SaveEmployee(draft("X").copy(pay = null)), ana2))
        assertNotNull(OpRules.deny(Op.SaveEmployee(draft("X")), ana2))
        assertNotNull(OpRules.deny(Op.SaveEmployee(draft("X").copy(pay = null, usesApp = true), access = true), ana2))
        // Editar la ficha de alguien que ya usa el programa, sin tocar su entrada, sí puede.
        assertEquals(null, OpRules.deny(Op.SaveEmployee(draft("X").copy(id = 1, pay = null, usesApp = true)), ana2))
        // "Usuarios y permisos" lo puede todo, como antes.
        r.setUserPermissions(cajera, setOf(Permission.USERS))
        assertEquals(null, OpRules.deny(Op.PayPayroll(0, 1, "[]", false), r.user(cajera)))
        // Al recibir un pedido de otro, la nube lo pone a nombre de quien lo pide.
        r.setUserPermissions(cajera, setOf(Permission.SELL))
        val stamped = OpRules.stamp(Op.SaveLeave(99, Hr.PERSONAL, "2026-12-19", "2026-12-19", 1, request = true), r.user(cajera), "d") as Op.SaveLeave
        assertEquals(cajera, stamped.userId)
    }

    @Test
    fun prestamoEnCuotasEnLaNomina(): Unit = runBlocking {
        val r = repo()
        r.admin()
        val carla = r.saveEmployee(draft("Carla Ruiz"))
        // RD$ 9,000 en 6 cuotas: RD$ 1,500 cada quincena.
        r.giveLoan(carla, 900_000, 6, "Inscripción del niño", false)
        val loan = r.db.payrollQueries.advances().executeAsList().single()
        assertEquals(Hr.LOAN, loan.kind)
        assertEquals(150_000, Hr.installmentOf(loan.amount, loan.installments))
        assertEquals("Préstamo (cuota 1 de 6)", Hr.partLabel(loan))
        // La quincena de hoy (el préstamo es de hoy) y la siguiente.
        val (fa, fb) = com.vitrinapos.data.Attendance.fortnight(Time.now())
        val from = Time.startOfDay(fa); val to = Time.startOfDay(fb.plus(DatePeriod(days = 1)))
        val line = r.payrollDraft(from, to).single { it.userId == carla }
        assertEquals(1_600_000, line.salary)
        assertEquals(150_000, line.advances)
        assertEquals("Préstamo (cuota 1 de 6)", line.partLabels[loan.id])
        r.payPayroll(from, to, listOf(line), false)
        val after = r.db.payrollQueries.advanceById(loan.id).executeAsOne()
        assertEquals(150_000, after.paidBack)
        assertEquals("Préstamo (cuota 2 de 6)", Hr.partLabel(after))
        assertEquals(5, Hr.leftInstallments(after))
        // El volante lo nombra así.
        val slip = Hr.payslip(line, from, to, PayrollRates(), r.user(carla), paid = true)
        assertTrue(slip.deductions.any { it.first == "Préstamo (cuota 1 de 6)" && it.second == 150_000L })
        assertEquals("Pagado por Banreservas ••4410", slip.paidHow)
        assertEquals(Hr.periodLabel(from, to), slip.period)
        assertEquals("2da quincena de noviembre 2026", Hr.periodLabel(Time.startOfDay(LocalDate(2026, 11, 16)), Time.startOfDay(LocalDate(2026, 12, 1))))
        // Lo salda antes: entra al banco y ya no se descuenta.
        val bank = r.saveBankAccount(null, Banks.BANK, "Banreservas", Banks.SAVINGS, "4410", 0, true, true)
        assertFailsWith<RuleException> { r.repayAdvance(loan.id, 800_000, false, null) }
        r.repayAdvance(loan.id, 750_000, false, PayFrom(bank))
        assertEquals(loan.amount, r.db.payrollQueries.advanceById(loan.id).executeAsOne().paidBack)
        assertTrue(r.db.bankQueries.movesOfAccount(bank, 50).executeAsList().any { it.amount == 750_000L && it.kind == Banks.INCOME })
        val next = r.payrollDraft(to, Payroll.periodEnd(to)).single { it.userId == carla }
        assertEquals(0, next.advances)
        assertTrue(r.db.hrQueries.eventsOf(carla).executeAsList().any { it.kind == Hr.EV_REPAY })
    }

    @Test
    fun vacacionesPorLeyYPedidos(): Unit = runBlocking {
        val r = repo()
        r.admin()
        val now = Time.now()
        val today = Time.local(now).date
        // 5 años y 2 meses: 18 días; 2 años: 14; 8 meses: todavía no.
        assertEquals(18, Payroll.vacationDays(Time.startOfDay(today.plus(DatePeriod(years = -5, months = -2))), now))
        assertEquals(14, Payroll.vacationDays(Time.startOfDay(today.plus(DatePeriod(years = -2))), now))
        assertEquals(0, Payroll.vacationDays(Time.startOfDay(today.plus(DatePeriod(months = -8))), now))
        val carla = r.saveEmployee(draft("Carla Ruiz", hired = today.plus(DatePeriod(years = -5, months = -2))))
        val nuevo = r.saveEmployee(draft("Luis Méndez", hired = today.plus(DatePeriod(months = -8))))
        // Dar 10 días de vacaciones (aprobadas): le quedan 8 de 18 y hoy sale "Vacaciones".
        r.saveLeave(carla, Hr.VACATION, today, today.plus(DatePeriod(days = 11)), 10, false, "", request = false)
        val bal = Hr.vacationBalance(r.user(carla).hiredAt, r.db.payrollQueries.leaves().executeAsList().filter { it.userId == carla })
        assertEquals(18, bal.entitled); assertEquals(10, bal.taken); assertEquals(8, bal.left)
        assertEquals("Vacaciones", Hr.status(r.user(carla), r.db.payrollQueries.leaves().executeAsList()).label)
        // Más de lo que le queda: no.
        assertFailsWith<RuleException> { r.saveLeave(carla, Hr.VACATION, today.plus(DatePeriod(days = 20)), today.plus(DatePeriod(days = 31)), 9, false, "", request = false) }
        // Quien no cumple el año no tiene vacaciones todavía.
        assertFailsWith<RuleException> { r.saveLeave(nuevo, Hr.VACATION, today.plus(DatePeriod(days = 3)), today.plus(DatePeriod(days = 4)), 2, false, "", request = false) }
        // Un pedido (desde su sesión) queda por aprobar y no cuenta hasta aprobarlo.
        val id = r.saveLeave(carla, Hr.VACATION, today.plus(DatePeriod(days = 30)), today.plus(DatePeriod(days = 33)), 4, false, "", request = true)
        assertEquals(Hr.REQUESTED, r.db.payrollQueries.leaveById(id).executeAsOne().status)
        assertEquals(8, Hr.vacationBalance(r.user(carla).hiredAt, r.db.payrollQueries.leaves().executeAsList().filter { it.userId == carla }).left)
        r.decideLeave(id, true)
        assertEquals(4, Hr.vacationBalance(r.user(carla).hiredAt, r.db.payrollQueries.leaves().executeAsList().filter { it.userId == carla }).left)
        assertFailsWith<RuleException> { r.decideLeave(id, false) }
        // Una licencia médica aprobada: en la asistencia esos días no son falta.
        r.saveLeave(nuevo, Hr.SICK, today, today.plus(DatePeriod(days = 2)), 3, false, "Certificado", request = false)
        assertTrue(r.vacationDays()[nuevo]!!.contains(today.toString()))
        assertEquals("Licencia médica", Hr.status(r.user(nuevo), r.db.payrollQueries.leaves().executeAsList()).label)
        // Las vacaciones de siempre (las de antes de Recursos Humanos) se leen igual.
        assertEquals(2, r.db.payrollQueries.vacations().executeAsList().size)
    }

    @Test
    fun horasExtrasAumentoYNominaSemanal(): Unit = runBlocking {
        val r = repo()
        r.admin()
        val rates = PayrollRates()
        // Horas extras al 35 %: RD$ 32,000 al mes ÷ 23.83 ÷ 8 × 1.35 × 6 h.
        assertEquals(Math.round(3_200_000 / 23.83 / 8 * 1.35 * 6), Hr.overtimePay(3_200_000, 360, rates))
        val carla = r.saveEmployee(draft("Carla Ruiz"))
        r.saveOvertime(carla, LocalDate(2026, 12, 3), 360, "Inventario")
        val from = Time.startOfDay(LocalDate(2026, 12, 1)); val to = Time.startOfDay(LocalDate(2026, 12, 16))
        val line = r.payrollDraft(from, to).single { it.userId == carla }
        assertEquals(360, line.overtimeMin)
        assertEquals(Hr.overtimePay(3_200_000, 360, rates), line.overtime)
        // El volante: salario de la quincena, 6 h extras, AFP 2.87 % y SFS 3.04 %.
        val slip = Hr.payslip(line, from, to, rates, r.user(carla), paid = false)
        assertEquals("Salario (quincena)" to 1_600_000L, slip.income[0])
        assertEquals("Horas extras (6 h)", slip.income[1].first)
        assertEquals("AFP (2.87 %)" to Math.round((1_600_000 + line.overtime) * 0.0287), slip.deductions[0])
        assertEquals("SFS (3.04 %)" to Math.round((1_600_000 + line.overtime) * 0.0304), slip.deductions[1])
        assertEquals(line.gross - line.afp - line.sfs - line.isr, slip.net)
        assertEquals("1ra quincena de diciembre 2026", slip.period)
        // Aumento: cambia el salario y queda en el historial.
        r.giveRaise(carla, 3_500_000, LocalDate(2026, 12, 1), "Buen trabajo")
        assertEquals(3_500_000, r.user(carla).salary)
        val ev = r.db.hrQueries.eventsOf(carla).executeAsList().first { it.kind == Hr.EV_RAISE }
        assertEquals(3_500_000, ev.amount); assertTrue(ev.detail.contains("antes"))
        // Nómina semanal: solo quien cobra semanal, con 12/52 de su salario y el ISR de 52 semanas.
        val pedro = r.saveEmployee(draft("Pedro Gómez", salary = 1_800_000, freq = Hr.WEEKLY, job = "Delivery"))
        val (mon, sun) = Hr.week(Time.startOfDay(LocalDate(2026, 12, 10)))
        assertEquals(LocalDate(2026, 12, 7), mon); assertEquals(LocalDate(2026, 12, 13), sun)
        val wf = Time.startOfDay(mon); val wt = Time.startOfDay(sun.plus(DatePeriod(days = 1)))
        assertTrue(Hr.isWeekly(wf, wt))
        val week = r.payrollDraft(wf, wt)
        assertEquals(listOf(pedro), week.map { it.userId })
        assertEquals(Math.round(1_800_000 * 12 / 52.0), week.single().salary)
        assertEquals("Semana del 7 al 13 de diciembre 2026", Hr.periodLabel(wf, wt))
        assertEquals("Salario (semana)", Hr.payslip(week.single(), wf, wt, rates, r.user(pedro), false).income[0].first)
        // Y no sale en la nómina de la quincena.
        assertFalse(r.payrollDraft(from, to).any { it.userId == pedro })
        r.payPayroll(wf, wt, week, false)
        assertNotNull(r.paidPayroll(wf, wt))
        // Las horas de una semana ya pagada no se quitan ni se anotan.
        assertFailsWith<RuleException> { r.saveOvertime(pedro, LocalDate(2026, 12, 8), 60, "") }
    }

    /** La "nube" y la red hacia ella. */
    private class Red(val cloud: Repository) : RemoteGateway {
        @Volatile var down = false
        override suspend fun execute(op: Op, opId: String): JsonElement {
            if (down) throw OfflineException("Sin internet")
            return try { cloud.applyLocalOnce(op, "equipo", "equipo", opId = opId).first } catch (e: RuleException) { throw HttpStatusException(422, e.message ?: "") }
        }
        override suspend fun uploadImage(name: String, file: File) { file.copyTo(File(cloud.imagesDir, name), overwrite = true) }
        override suspend fun downloadImage(name: String): ByteArray? = cloud.imageFile(name)?.readBytes()
    }

    private fun pull(cloud: Repository, device: Repository) {
        val since = device.metaGet("lastSeq")?.toLongOrNull() ?: 0
        val page = cloud.changesPage(since, 1_000_000, false)
        device.applyRemoteChanges(page.changes.map { Triple(it.t, it.k, it.row) })
        device.metaPut("lastSeq", page.last.toString())
    }

    @Test
    fun todoViajaALosOtrosEquipos(): Unit = runBlocking {
        val cloud = repo("nube")
        cloud.admin()
        val d = dir("caja")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        val caja = Repository(ServerLikePlatform(d))
        val red = Red(cloud)
        caja.remote = red
        pull(cloud, caja)
        caja.currentUser.value = caja.db.appUserQueries.selectAll().executeAsList().first()
        // Desde la caja: un empleado nuevo sin entrada, su préstamo, un permiso, horas extras y un documento.
        val pedro = caja.saveEmployee(draft("Pedro Gómez Lara", job = "Delivery").copy(birthday = "1996-03-14", email = "pedro@correo.com"))
        caja.giveLoan(pedro, 600_000, 4, "", false)
        val today = Time.local(Time.now()).date
        caja.saveLeave(pedro, Hr.PERSONAL, today, today, 1, true, "Diligencia", request = false)
        caja.saveOvertime(pedro, today, 90, "")
        val tmp = File.createTempFile("cedula", ".pdf").apply { writeText("%PDF-1.4 cédula") }
        val file = caja.importHrFile(tmp, pdf = true)!!
        caja.saveHrDoc(pedro, Hr.DOC_ID, "Cédula (2 lados)", file)
        pull(cloud, caja)
        // La nube lo tiene todo y la caja recibió las filas (con las columnas nuevas).
        val p = caja.user(pedro)
        assertEquals(0L, p.usesApp); assertEquals("1996-03-14", p.birthday); assertEquals("pedro@correo.com", p.email); assertEquals("Humano", p.ars)
        assertEquals(Hr.LOAN, caja.db.payrollQueries.advances().executeAsList().single().kind)
        val leave = caja.db.payrollQueries.leaves().executeAsList().single()
        assertEquals(Hr.PERSONAL, leave.kind); assertEquals(Hr.APPROVED, leave.status); assertEquals(1L, leave.halfDay)
        assertEquals(90L, caja.db.hrQueries.overtimeOf(pedro).executeAsList().single().minutes)
        assertEquals("Cédula (2 lados)", caja.db.hrQueries.docsOf(pedro).executeAsList().single().name)
        assertTrue(caja.db.hrQueries.eventsOf(pedro).executeAsList().size >= 3)
        // El documento se baja de la nube solo al verlo.
        File(caja.imagesDir, file).delete()
        assertNotNull(caja.hrFile(file))
        // Las tablas nuevas están en la sincronización.
        listOf("hrEvent", "hrDoc", "hrOvertime").forEach { assertNotNull(RowCodec.tables[it], it) }
        assertTrue(RowCodec.tables["appUser"]!!.cols.any { it.first == "usesApp" })
        // Sin internet, Recursos Humanos pide conexión (como la nómina).
        red.down = true
        assertFailsWith<OfflineException> { caja.saveOvertime(pedro, today, 30, "") }
    }
}
