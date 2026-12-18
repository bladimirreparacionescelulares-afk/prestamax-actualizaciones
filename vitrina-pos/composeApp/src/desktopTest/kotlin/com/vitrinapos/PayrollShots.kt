package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Attendance
import com.vitrinapos.data.Bonus
import com.vitrinapos.data.Op
import com.vitrinapos.data.Payroll
import com.vitrinapos.data.PayrollRates
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.WorkSchedule
import com.vitrinapos.data.accountingMonth
import com.vitrinapos.data.journal
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Nómina quincenal: ISR por la escala, TSS con topes, avances en cuotas, pagarla una sola vez y su gasto en Contabilidad. */
class PayrollShots {
    private fun setup(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        val now = Time.local(Time.now()).date
        runBlocking {
            r.saveSettings(r.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", requireCash = false, taxId = "131234567"))
            r.saveUser(null, "Bladimir Rodríguez", "2468", Roles.ADMIN, true)
            suspend fun emp(n: String, pin: String, job: String, years: Int, salary: Long): Long {
                val id = r.saveUser(null, n, pin, Roles.SELLER, true)
                r.setUserProfile(Op.SetUserProfile(id, jobTitle = job, hiredAt = Time.startOfDay(LocalDate(now.year - years, 1, 10)), cedula = "00123456789"))
                r.setUserWork(id, WorkSchedule(), false, 0.0, salary, Bonus.FORTNIGHTLY)
                return id
            }
            val maria = emp("María Pérez", "1357", "Cajera", 1, 2_200_000)
            emp("Pedro López", "8642", "Ayudante", 0, 1_800_000)
            emp("Ana Rosario", "9753", "Cajera", 2, 2_000_000)
            emp("Carlos Méndez", "3141", "Encargado", 6, 6_000_000)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
            r.giveAdvance(maria, 200_000, 2, "Avance", false)
        }
        return g
    }

    private fun period(): Pair<Long, Long> {
        val (a, b) = Attendance.fortnight(Time.now())
        return Time.startOfDay(a) to Time.startOfDay(b.plus(DatePeriod(days = 1)))
    }

    @Test
    fun calculoYPago() = runBlocking {
        val r0 = PayrollRates()
        // ISR: RD$30,000 la quincena → RD$1,743.34 (escala 2026).
        val carlos = Payroll.line(1, "C", "", 3_000_000, 0, 0, 6_000_000, 0, "", 0, "", emptyMap(), r0)
        assertEquals(86_100, carlos.afp); assertEquals(91_200, carlos.sfs); assertEquals(174_334, carlos.isr)
        assertEquals(3_000_000 - 86_100 - 91_200 - 174_334, carlos.net)
        // Por debajo de la escala no paga ISR.
        assertEquals(0, Payroll.line(1, "M", "", 1_100_000, 196_000, 0, 2_200_000, 0, "", 0, "", emptyMap(), r0).isr)
        // Topes: con salario mínimo cotizable de RD$20,000, el SFS (10 salarios) se calcula hasta RD$100,000 la quincena.
        val alto = Payroll.line(1, "A", "", 20_000_000, 0, 0, 40_000_000, 0, "", 0, "", emptyMap(), r0.copy(minCotizable = 20_000))
        assertEquals(304_000, alto.sfs)
        // Horas extra: (RD$22,000 ÷ 23.83 ÷ 8) × 1.35 × 4 h.
        assertEquals(Math.round(2_200_000 / 23.83 / 8 * 1.35 * 4), Payroll.line(1, "M", "", 1_100_000, 0, 240, 2_200_000, 0, "", 0, "", emptyMap(), r0).overtime)
        // Avances: RD$2,000 en 2 cuotas → RD$1,000 y luego lo que queda.
        assertEquals(100_000, Payroll.installment(200_000, 2, 0)); assertEquals(50_000, Payroll.installment(200_000, 2, 150_000))
        // Vacaciones: 14 días al año, 18 a los 5 años.
        val now = Time.now()
        assertEquals(0, Payroll.vacationDays(now - 100L * 86_400_000, now))
        assertEquals(14, Payroll.vacationDays(now - 400L * 86_400_000, now))
        assertEquals(18, Payroll.vacationDays(now - 6 * 366L * 86_400_000, now))

        val g = setup("nomina")
        val r = g.repo
        val (from, to) = period()
        val draft = r.payrollDraft(from, to)
        val maria = draft.first { it.name == "María Pérez" }
        assertEquals(1_100_000, maria.salary); assertEquals(100_000, maria.advances)
        assertTrue(draft.none { it.name == "Bladimir Rodríguez" }, "el dueño sin salario no sale")
        // Bono en esta quincena.
        r.setPayrollAdjust(maria.userId, from, Payroll.BONUS, 50_000, "Buen trabajo")
        val withBonus = r.payrollDraft(from, to).first { it.name == "María Pérez" }
        assertEquals(1_150_000, withBonus.gross)
        // Pagar la nómina: una sola vez, descuenta el avance y entra a Contabilidad.
        val lines = r.payrollDraft(from, to)
        r.payPayroll(from, to, lines, false)
        assertFailsWith<RuleException> { r.payPayroll(from, to, lines, false) }
        assertFailsWith<RuleException> { r.setPayrollAdjust(maria.userId, from, Payroll.BONUS, 10_000, "") }
        assertEquals(100_000, r.db.payrollQueries.advances().executeAsList().first().paidBack)
        val d = Time.local(Time.now()).date
        val m = r.accountingMonth(d.year, d.monthNumber)
        val pay = m.expenses.first { it.text.startsWith("Nómina") }
        assertEquals(lines.sumOf { it.gross + it.employer }, pay.amount)
        val j = r.journal(d.year, d.monthNumber)
        assertEquals(j.sumOf { it.debit }, j.sumOf { it.credit })
        // Vacaciones registradas.
        val pedro = r.db.appUserQueries.selectAll().executeAsList().first { it.name == "Pedro López" }
        r.saveVacation(pedro.id, LocalDate(d.year, d.monthNumber, 1), LocalDate(d.year, d.monthNumber, 3), 3, "")
        assertTrue(r.vacationDays()[pedro.id]!!.contains(LocalDate(d.year, d.monthNumber, 2).toString()))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = setup("nomina-shots")
        val maria = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.name == "María Pérez" }.id
        runBlocking { g.repo.setPayrollAdjust(maria, period().first, Payroll.BONUS, 100_000, "Ventas de diciembre") }
        val shots = listOf<Triple<String, Pair<Int, Int>, (AppState) -> Unit>>(
            Triple("nomina-pc", 1440 to 1000) { com.vitrinapos.ui.screens.EmployeesPreview.tab = 4; it.open(Screen.Employees) },
            Triple("nomina-cel", 412 to 1500) { com.vitrinapos.ui.screens.EmployeesPreview.tab = 4; it.open(Screen.Employees) },
            Triple("nomina-volante-cel", 412 to 1000) { com.vitrinapos.ui.screens.EmployeesPreview.tab = 4; com.vitrinapos.ui.screens.PayrollPreview.openUser = maria; it.open(Screen.Employees) },
            Triple("nomina-avances-cel", 412 to 1000) { it.open(Screen.EmployeeAdvances) },
            Triple("nomina-vacaciones-cel", 412 to 1100) { it.open(Screen.EmployeeVacations) },
        )
        for ((name, size, act) in shots) {
            val (w, h) = size
            ImageComposeScene(w * 2, h * 2, Density(2f)) {
                App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }; act(app) }
            }.use { sc ->
                var t = 0L
                repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }
}
