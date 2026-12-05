package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Attendance
import com.vitrinapos.data.Bonus
import com.vitrinapos.data.Gov
import com.vitrinapos.data.Op
import com.vitrinapos.data.PayrollRates
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Severances
import com.vitrinapos.data.Time
import com.vitrinapos.data.WorkSchedule
import com.vitrinapos.data.accountingMonth
import com.vitrinapos.data.holdings
import com.vitrinapos.data.journal
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.severancePdf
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

/** Lo de la TSS y la DGII de la nómina (sin contarlo doble) y la liquidación de un empleado. */
class PrestacionesShots {
    private fun setup(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            r.saveSettings(r.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", requireCash = false, taxId = "131234567"))
            r.saveUser(null, "Bladimir Rodríguez", "2468", Roles.ADMIN, true)
            suspend fun emp(n: String, pin: String, job: String, hired: LocalDate, salary: Long): Long {
                val id = r.saveUser(null, n, pin, Roles.SELLER, true)
                r.setUserProfile(Op.SetUserProfile(id, jobTitle = job, hiredAt = Time.startOfDay(hired), cedula = "001-0000000-0"))
                r.setUserWork(id, WorkSchedule(), false, 0.0, salary, Bonus.FORTNIGHTLY)
                return id
            }
            val pedro = emp("Pedro López", "8642", "Ayudante", LocalDate(2022, 3, 1), 2_200_000)
            emp("María Pérez", "1357", "Cajera", LocalDate(2024, 6, 1), 2_200_000)
            emp("Carlos Méndez", "3141", "Encargado", LocalDate(2019, 2, 1), 6_000_000)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
            r.giveAdvance(pedro, 600_000, 2, "Avance", false)
            // La quincena anterior, pagada.
            val (from, to) = prev()
            r.payPayroll(from, to, r.payrollDraft(from, to), false)
        }
        return g
    }

    /** La quincena anterior a la de hoy. */
    private fun prev(): Pair<Long, Long> {
        val (a, _) = Attendance.fortnight(Time.now())
        val (pa, pb) = Attendance.fortnight(Time.startOfDay(a) - 86_400_000L)
        return Time.startOfDay(pa) to Time.startOfDay(pb.plus(DatePeriod(days = 1)))
    }

    @Test
    fun calculoDeLaLiquidacion() {
        // El ejemplo de la maqueta: entró el 1/3/2022, desahucio el 20/11/2026, sin trabajar el preaviso.
        val sv = Severances.compute(1, "Pedro López", "", "Ayudante", Severances.DISMISS, Time.startOfDay(LocalDate(2022, 3, 1)), LocalDate(2026, 11, 20), false,
            2_200_000, 2_200_000, 4, 23_466_667, "", LocalDate(2026, 11, 16), 0, listOf(7L to 300_000), PayrollRates())
        assertEquals(4, sv.years); assertEquals(8, sv.months)
        assertEquals(92_321, sv.daily)                       // 22,000 ÷ 23.83
        assertEquals(28, sv.noticeDays); assertEquals(2_584_988, sv.notice)
        assertEquals(97, sv.cesantiaDays); assertEquals(8_955_137, sv.cesantia)   // 21 × 4 + 13 por los 8 meses
        assertEquals(10, sv.vacPending); assertEquals(9, sv.vacProp)              // 14 − 4 tomados + 9 por los 8 meses
        assertEquals(1_955_556, sv.bonus)                    // 234,666.67 ÷ 12
        assertEquals(5, sv.salaryDays); assertEquals(366_667, sv.salary)
        assertEquals(Math.round((366_667 + sv.vacation) * 0.0287), sv.afp)
        assertEquals(300_000, sv.advances)
        assertEquals(sv.gross - sv.afp - sv.sfs - sv.isr - 300_000, sv.net)
        // Renuncia: sin preaviso ni cesantía. Trabajó el preaviso: no se paga.
        val renuncia = Severances.compute(1, "P", "", "", Severances.RESIGN, Time.startOfDay(LocalDate(2022, 3, 1)), LocalDate(2026, 11, 20), false,
            2_200_000, 2_200_000, 0, null, "", null, 0, emptyList(), PayrollRates())
        assertEquals(0, renuncia.notice); assertEquals(0, renuncia.cesantia); assertEquals(0, renuncia.bonus)
        assertEquals(0, Severances.compute(1, "P", "", "", Severances.DISMISS, Time.startOfDay(LocalDate(2022, 3, 1)), LocalDate(2026, 11, 20), true,
            2_200_000, 2_200_000, 0, null, "", null, 0, emptyList(), PayrollRates()).notice)
        // Escalas.
        assertEquals(listOf(0, 7, 14, 28), listOf(2, 4, 8, 30).map { Severances.noticeDays(it) })
        assertEquals(6, Severances.cesantia(0, 4).first); assertEquals(13, Severances.cesantia(0, 9).first)
        assertEquals(21 * 2, Severances.cesantia(2, 1).first); assertEquals(23 * 6 + 6, Severances.cesantia(6, 4).first)
        assertEquals(listOf(0, 6, 9, 12), listOf(4, 5, 8, 11).map { Severances.vacProportional(it) })
    }

    @Test
    fun tssYLiquidacion() = runBlocking {
        val g = setup("prestaciones")
        val r = g.repo
        val (from, _) = prev()
        val period = Gov.period(from)
        val lines = com.vitrinapos.data.Payroll.decodeLines(r.db.payrollQueries.payrollsAll().executeAsList().single().lines)
        var dues = r.govDues().filter { it.period == period }
        val tss = dues.first { it.kind == Gov.TSS }
        assertEquals(lines.sumOf { it.afp + it.sfs + it.afpPat + it.sfsPat + it.srl }, tss.owed)
        assertEquals(lines.sumOf { it.afp + it.sfs }, tss.employee)
        assertEquals(lines.sumOf { it.isr }, dues.first { it.kind == Gov.IR3 }.owed)
        assertTrue(dues.first { it.kind == Gov.IR3 }.owed > 0, "Carlos paga ISR")
        val month = Time.local(from).date
        val before = r.accountingMonth(month.year, month.monthNumber).totalExpenses
        // Pagar la TSS desde el banco con recargo: se rebaja lo que se debe y solo el recargo es gasto.
        r.payGovernment(tss, tss.left, 50_000, "2026-11-0051230", Gov.BANK, from + 20L * 86_400_000L)
        dues = r.govDues().filter { it.period == period }
        assertEquals(0, dues.first { it.kind == Gov.TSS }.left)
        val paidMonth = Time.local(from + 20L * 86_400_000L).date
        val m = r.accountingMonth(paidMonth.year, paidMonth.monthNumber)
        assertEquals(50_000, m.expenses.filter { it.source == com.vitrinapos.data.Accounting.GOV }.sumOf { it.amount })
        if (paidMonth == month) assertEquals(before + 50_000, m.totalExpenses)
        val j = r.journal(paidMonth.year, paidMonth.monthNumber)
        assertEquals(j.sumOf { it.debit }, j.sumOf { it.credit })
        assertEquals(dues.sumOf { it.left }, r.holdings().payable)
        // Mucho más de lo que se debe, no.
        val info = dues.first { it.kind == Gov.INFOTEP }
        assertFailsWith<RuleException> { r.payGovernment(info, info.owed * 5 + 2_000_000, 0, "", Gov.BANK, Time.now()) }
        // Anular el pago: vuelve a deberse.
        r.voidGovPayment(r.db.payrollQueries.govPayments().executeAsList().first().id)
        assertEquals(tss.owed, r.govDues().first { it.period == period && it.kind == Gov.TSS }.left)

        // Liquidar a Pedro (desahucio, hoy): preaviso, cesantía, vacaciones, regalía, salario pendiente y el avance.
        val pedro = r.db.appUserQueries.selectAll().executeAsList().first { it.name == "Pedro López" }
        val today = Time.local(Time.now()).date
        val sv = r.severanceDraft(pedro.id, Severances.DISMISS, today, false)
        assertEquals(28, sv.noticeDays)
        assertTrue(sv.cesantiaDays >= 84)
        assertEquals(2_200_000, sv.monthly)
        assertEquals(600_000, sv.advances, "el avance es de esta quincena: no se ha descontado nada")
        val fortnightStart = Attendance.fortnight(Time.now()).first
        assertEquals(fortnightStart.toString(), sv.salaryFrom)
        assertTrue(sv.bonus > 0)
        r.paySeverance(sv, Gov.OTHER)
        assertEquals(0L, r.db.appUserQueries.selectById(pedro.id).executeAsOne().active)
        assertEquals(600_000, r.db.payrollQueries.advances().executeAsList().first { it.userId == pedro.id }.paidBack)
        assertFailsWith<RuleException> { r.paySeverance(sv, Gov.OTHER) }
        // Ya no sale en la nómina; su TSS queda por pagar; el gasto entra a Contabilidad y el diario cuadra.
        val (a, b) = Attendance.fortnight(Time.now())
        assertTrue(r.payrollDraft(Time.startOfDay(a), Time.startOfDay(b.plus(DatePeriod(days = 1)))).none { it.userId == pedro.id })
        assertTrue(r.govDues().any { it.period == Gov.period(Time.now()) && it.kind == Gov.TSS && it.owed == sv.afp + sv.sfs + sv.afpPat + sv.sfsPat + sv.srl })
        val now = r.accountingMonth(today.year, today.monthNumber)
        assertEquals(sv.gross + sv.employer, now.expenses.first { it.text == "Liquidación de Pedro López" }.amount)
        val j2 = r.journal(today.year, today.monthNumber)
        assertEquals(j2.sumOf { it.debit }, j2.sumOf { it.credit })
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = setup("prestaciones-shots")
        val pedro = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.name == "Pedro López" }.id
        // Octubre ya pagado (para ver los dos estados).
        runBlocking {
            val tss = g.repo.govDues().first { it.kind == Gov.TSS }
            g.repo.payGovernment(tss, tss.left, 0, "2026-11-0045871", Gov.BANK, Time.now())
        }
        com.vitrinapos.ui.screens.SeverancePreview.reason = Severances.DISMISS
        val shots = listOf<Triple<String, Pair<Int, Int>, (AppState) -> Unit>>(
            Triple("tss-pc", 1440 to 900) { com.vitrinapos.ui.screens.AccountingPreview.tab = 2; it.open(Screen.Accounting) },
            Triple("tss-cel", 412 to 1100) { com.vitrinapos.ui.screens.AccountingPreview.tab = 2; it.open(Screen.Accounting) },
            Triple("liquidar-pc", 1440 to 1000) { it.open(Screen.Severance(pedro)) },
            Triple("liquidar-cel", 412 to 1900) { it.open(Screen.Severance(pedro)) },
            Triple("ficha-liquidar-cel", 412 to 1500) { it.open(Screen.UserDetail(pedro)) },
        )
        for ((name, size, act) in shots) {
            val (w, h) = size
            ImageComposeScene(w * 2, h * 2, Density(2f)) {
                App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }; act(app) }
            }.use { sc ->
                var t = 0L
                repeat(60) { sc.render(t); t += 50_000_000L; Thread.sleep(40) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        // El recibo de descargo, como imagen.
        runBlocking {
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
            val app = AppState(g, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN } }
            val sv = g.repo.severanceDraft(pedro, Severances.DISMISS, Time.local(Time.now()).date, false)
            val pages = g.platform.openPdf(app.severancePdf(sv, null))!!
            g.platform.writePng(pages.render(0, 1300), File(dir, "recibo-descargo.png"))
            pages.close()
        }
    }
}
