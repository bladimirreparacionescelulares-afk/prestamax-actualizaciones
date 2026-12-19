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
import com.vitrinapos.data.Severance
import com.vitrinapos.data.Severances
import com.vitrinapos.data.Signature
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
            // Cobra mensual (en la segunda quincena).
            val luis = emp("Luis Peña", "5791", "Chofer", LocalDate(2023, 5, 2), 3_000_000)
            r.setUserWork(luis, WorkSchedule(), false, 0.0, 3_000_000, Bonus.MONTHLY)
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

    /** Una firma de prueba (como si se hiciera con el dedo). */
    private fun fakeSignature(seed: Int): String {
        val a = (0..60).map { i -> Signature.Pt(20f + i * 9f, 120f + 45f * kotlin.math.sin(i / (4.0 + seed)).toFloat() - i * 0.6f) }
        val b = (0..25).map { i -> Signature.Pt(120f + i * 14f, 175f - i * 1.5f) }
        return Signature.encode(listOf(a, b), 600f)
    }

    @Test
    fun firmas() {
        val sig = fakeSignature(1)
        assertTrue(sig.startsWith("S1;")); assertTrue(Signature.valid(sig))
        assertEquals(2, Signature.decode(sig).size)
        // Un toque suelto no es firma.
        assertTrue(!Signature.valid(Signature.encode(listOf(listOf(Signature.Pt(10f, 10f), Signature.Pt(11f, 11f))), 600f)))
        // Acomodada dentro de un cuadro, sin salirse.
        val fit = Signature.fit(sig, 100f, 50f, 180f, 52f).flatten()
        assertTrue(fit.all { it.x in 99.9f..280.1f && it.y in 49.9f..102.1f })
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
    fun tssYLiquidacion(): Unit = runBlocking {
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
        // La TSS del mes puede traer ya la nómina de la primera quincena (después del día 15): se compara lo que suma la liquidación.
        val tssBefore = r.govDues().firstOrNull { it.period == Gov.period(Time.now()) && it.kind == Gov.TSS }?.owed ?: 0L
        r.paySeverance(sv, Gov.OTHER)
        assertEquals(0L, r.db.appUserQueries.selectById(pedro.id).executeAsOne().active)
        assertEquals(600_000, r.db.payrollQueries.advances().executeAsList().first { it.userId == pedro.id }.paidBack)
        assertFailsWith<RuleException> { r.paySeverance(sv, Gov.OTHER) }
        // Ya no sale en la nómina; su TSS queda por pagar; el gasto entra a Contabilidad y el diario cuadra.
        val (a, b) = Attendance.fortnight(Time.now())
        assertTrue(r.payrollDraft(Time.startOfDay(a), Time.startOfDay(b.plus(DatePeriod(days = 1)))).none { it.userId == pedro.id })
        assertEquals(sv.afp + sv.sfs + sv.afpPat + sv.sfsPat + sv.srl, (r.govDues().firstOrNull { it.period == Gov.period(Time.now()) && it.kind == Gov.TSS }?.owed ?: 0L) - tssBefore)
        val now = r.accountingMonth(today.year, today.monthNumber)
        assertEquals(sv.gross + sv.employer, now.expenses.first { it.text == "Liquidación de Pedro López" }.amount)
        val j2 = r.journal(today.year, today.monthNumber)
        assertEquals(j2.sumOf { it.debit }, j2.sumOf { it.credit })
        // Firmas: el empleado y quien firma por el negocio; un garabato vacío no se guarda.
        val row = r.severanceOf(pedro.id)!!
        assertFailsWith<RuleException> { r.signSeverance(row.id, Signature.EMPLOYEE, Signature.encode(listOf(listOf(Signature.Pt(1f, 1f), Signature.Pt(2f, 2f))), 600f), "") }
        r.signSeverance(row.id, Signature.EMPLOYEE, fakeSignature(1), "")
        r.signSeverance(row.id, Signature.BUSINESS, fakeSignature(2), "Bladimir Rodríguez")
        val signed = r.severanceOf(pedro.id)!!
        assertTrue(signed.empSignAt != null && signed.bizSignAt != null)
        assertEquals("Bladimir Rodríguez", signed.bizSigner)
        assertFailsWith<RuleException> { r.signSeverance(row.id, "OTRO", fakeSignature(1), "") }
        // Quien cobra mensual: su promedio es su salario del mes (no el doble).
        val luis = r.db.appUserQueries.selectAll().executeAsList().first { it.name == "Luis Peña" }
        assertEquals(3_000_000, r.severanceDraft(luis.id, Severances.RESIGN, today, false).monthly)
        // Lo que ya estaba pagado antes de Vitrina: se quita de lo que se debe sin tocar el diario.
        val ir3 = r.govDues().first { it.period == period && it.kind == Gov.IR3 }
        r.payGovernment(ir3, ir3.left, 0, "", Gov.PRIOR, Time.now())
        assertEquals(0, r.govDues().first { it.period == period && it.kind == Gov.IR3 }.left)
        assertTrue(r.journal(today.year, today.monthNumber).none { it.detail.startsWith("Pago IR-3") })
        // Si lo vuelven a contratar (otra fecha de entrada), la liquidación vieja ya no es la de ahora.
        r.saveUser(pedro.id, pedro.name, null, pedro.role, true)
        r.setUserProfile(Op.SetUserProfile(pedro.id, jobTitle = "Ayudante", hiredAt = Time.startOfDay(today.plus(DatePeriod(days = 1))), cedula = "001-0000000-0"))
        assertEquals(null, r.severanceOf(pedro.id))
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
        val before = listOf<Triple<String, Pair<Int, Int>, (AppState) -> Unit>>(
            Triple("tss-pc", 1440 to 900) { com.vitrinapos.ui.screens.AccountingPreview.tab = 2; it.open(Screen.Accounting) },
            Triple("tss-cel", 412 to 1100) { com.vitrinapos.ui.screens.AccountingPreview.tab = 2; it.open(Screen.Accounting) },
            Triple("liquidar-pc", 1440 to 1000) { it.open(Screen.Severance(pedro)) },
            Triple("liquidar-cel", 412 to 1900) { it.open(Screen.Severance(pedro)) },
            Triple("ficha-liquidar-cel", 412 to 1500) { it.open(Screen.UserDetail(pedro)) },
        )
        shoot(g, dir, before)
        // Pagada y firmada por el empleado: las firmas y la ventana para firmar.
        runBlocking {
            g.repo.currentUser.value = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
            g.repo.paySeverance(g.repo.severanceDraft(pedro, Severances.DISMISS, Time.local(Time.now()).date, false), Gov.OTHER)
            g.repo.signSeverance(g.repo.severanceOf(pedro)!!.id, Signature.EMPLOYEE, fakeSignature(1), "")
        }
        shoot(g, dir, listOf(
            Triple("firmas-cel", 412 to 1500) { com.vitrinapos.ui.screens.SeverancePreview.signing = null; it.open(Screen.Severance(pedro)) },
            Triple("firmar-cel", 915 to 412) { com.vitrinapos.ui.screens.SeverancePreview.signing = Signature.BUSINESS; it.open(Screen.Severance(pedro)) },
            Triple("firmar-pc", 1280 to 800) { com.vitrinapos.ui.screens.SeverancePreview.signing = Signature.EMPLOYEE; it.open(Screen.Severance(pedro)) },
        ))
        com.vitrinapos.ui.screens.SeverancePreview.signing = null
        runBlocking { g.repo.signSeverance(g.repo.severanceOf(pedro)!!.id, Signature.BUSINESS, fakeSignature(2), "Bladimir Rodríguez") }
        shoot(g, dir, listOf(Triple("firmas-pc", 1440 to 1000) { it.open(Screen.Severance(pedro)) }))
        // El recibo de descargo firmado, como imagen.
        runBlocking {
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
            val app = AppState(g, scope).also { it.repo.currentUser.value = it.repo.db.appUserQueries.selectAll().executeAsList().first { u -> u.role == Roles.ADMIN } }
            val row = g.repo.severanceOf(pedro)!!
            val pages = g.platform.openPdf(app.severancePdf(Severance.decode(row.detail)!!, row))!!
            g.platform.writePng(pages.render(0, 1300), File(dir, "recibo-descargo.png"))
            pages.close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun shoot(g: AppGraph, dir: File, shots: List<Triple<String, Pair<Int, Int>, (AppState) -> Unit>>) {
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
