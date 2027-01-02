package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Attendance
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.WorkSchedule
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

/** Empleados fase 1: ponchar, horario, asistencia (tardanzas, almuerzo, faltas, correcciones) y comisiones. */
class EmployeeShots {
    private fun at(d: LocalDate, h: Int, m: Int) = Time.startOfDay(d) + (h * 60 + m) * 60_000L

    private fun setup(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        runBlocking {
            r.saveSettings(r.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", requireCash = false))
            val admin = r.saveUser(null, "Bladimir Rodríguez", "2468", Roles.ADMIN, true)
            val maria = r.saveUser(null, "María Pérez", "1357", Roles.SELLER, true)
            val pedro = r.saveUser(null, "Pedro López", "8642", Roles.TECH, true)
            val ana = r.saveUser(null, "Ana Rosario", "9753", Roles.SELLER, true)
            r.setUserProfile(Op.SetUserProfile(maria, jobTitle = "Cajera"))
            r.setUserProfile(Op.SetUserProfile(pedro, jobTitle = "Ayudante"))
            r.setUserProfile(Op.SetUserProfile(ana, jobTitle = "Cajera"))
            val week = WorkSchedule(setOf(1, 2, 3, 4, 5, 6, 7), 8 * 60, 17 * 60, 60, 10)
            r.setUserWork(maria, week, false, 2.0)
            r.setUserWork(pedro, week, true, 0.0)
            r.setUserWork(ana, week.copy(start = 9 * 60, end = 18 * 60), false, 1.5)
            // Días anteriores de la quincena: María puntual, Pedro un día tarde y uno sin ponchar la salida.
            val now = Time.now()
            val today = Time.local(now).date
            val (from, _) = Attendance.fortnight(now)
            var d = from
            var i = 0
            while (d < today) {
                r.applyLocal(Op.ClockPunch(maria, Attendance.IN, at(d, 7, 55))); r.applyLocal(Op.ClockPunch(maria, Attendance.LUNCH, at(d, 12, 0)))
                r.applyLocal(Op.ClockPunch(maria, Attendance.BACK, at(d, 13, 0))); r.applyLocal(Op.ClockPunch(maria, Attendance.OUT, at(d, 18, 20)))
                when (i % 4) {
                    1 -> { r.applyLocal(Op.ClockPunch(pedro, Attendance.IN, at(d, 8, 12))); r.applyLocal(Op.ClockPunch(pedro, Attendance.OUT, at(d, 17, 0))) }
                    2 -> {}
                    3 -> r.applyLocal(Op.ClockPunch(pedro, Attendance.IN, at(d, 7, 58)))
                    else -> { r.applyLocal(Op.ClockPunch(pedro, Attendance.IN, at(d, 7, 59))); r.applyLocal(Op.ClockPunch(pedro, Attendance.OUT, at(d, 17, 3))) }
                }
                r.applyLocal(Op.ClockPunch(ana, Attendance.IN, at(d, 9, if (i % 3 == 0) 20 else 0))); r.applyLocal(Op.ClockPunch(ana, Attendance.OUT, at(d, 18, 0)))
                d = d.plus(DatePeriod(days = 1)); i++
            }
            // Hoy: María entró hace un rato.
            r.applyLocal(Op.ClockPunch(maria, Attendance.IN, now - (3 * 60 + 12) * 60_000L))
            // Ventas de María y Ana (para la comisión).
            r.currentUser.value = r.db.appUserQueries.selectById(maria).executeAsOne()
            val pid = r.saveProduct(ProductDraft(null, "Arroz Selecto 5 lb", "", null, null, 20000, 24500, 500.0, 0.0, "und", true, true, null, ""))
            val p = r.productById(pid)!!
            r.recordSale(listOf(CartLine.of(p, 20.0)), null, 0, PaymentMethods.CASH, 490000, null)
            r.currentUser.value = r.db.appUserQueries.selectById(ana).executeAsOne()
            r.recordSale(listOf(CartLine.of(p, 8.0)), null, 0, PaymentMethods.CASH, 196000, null)
            r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        }
        return g
    }

    @Test
    fun asistenciaYComisiones() = runBlocking {
        val g = setup("empleados")
        val r = g.repo
        val us = r.db.appUserQueries.selectAll().executeAsList()
        val maria = us.first { it.name == "María Pérez" }
        val pedro = us.first { it.name == "Pedro López" }
        val s = WorkSchedule.parse(maria.schedule)
        assertEquals(setOf(1, 2, 3, 4, 5, 6, 7), s.days); assertEquals(480, s.start); assertEquals(60, s.lunch)

        // Un día de prueba: entra 8:15 (tarde, la tolerancia es 10), almuerza una hora, sale 17:30: 8 h 15 trabajadas sobre 8 h de jornada = 15 min extra (no 30: llegó tarde).
        val d = LocalDate(2026, 3, 2)
        val e = listOf(
            Attendance.IN to at(d, 8, 15), Attendance.LUNCH to at(d, 12, 0), Attendance.BACK to at(d, 13, 0), Attendance.OUT to at(d, 17, 30),
        ).mapIndexed { i, (k, t) -> com.vitrinapos.db.TimeClock(i.toLong(), 1, "X", k, t, d.toString(), "", "", "", 0, t, "", "", "", "", "", "", null) }
        val day = Attendance.days(e, s, d, d, at(d, 20, 0)).single()
        assertEquals(15, day.late); assertEquals(15, day.extra); assertEquals(8 * 60 + 15, day.worked)
        // Sin la salida: "no ponchó la salida" y no suma horas de más.
        val open = Attendance.days(e.take(1), s, d, d, at(d.plus(DatePeriod(days = 1)), 9, 0)).single()
        assertTrue(open.missingOut); assertEquals(0, open.worked)
        // Un día que le tocaba y no vino: falta.
        assertTrue(Attendance.days(emptyList(), s, d, d, at(d.plus(DatePeriod(days = 1)), 9, 0)).single().absent)

        // No se puede entrar dos veces ni volver sin haber salido a almorzar.
        assertFailsWith<RuleException> { r.applyLocal(Op.ClockPunch(maria.id, Attendance.IN, Time.now())) }
        assertFailsWith<RuleException> { r.applyLocal(Op.ClockPunch(maria.id, Attendance.BACK, Time.now())) }
        // Horario sin días o con la salida antes de la entrada: no.
        assertFailsWith<RuleException> { r.setUserWork(pedro.id, WorkSchedule(setOf(1), 17 * 60, 8 * 60), false, 0.0) }
        assertFailsWith<RuleException> { r.setUserWork(pedro.id, WorkSchedule(), true, 0.0) }

        // Corregir un día: entrada y salida con almuerzo; queda quién y por qué.
        val fixDay = LocalDate(2026, 3, 3)
        r.clockFix(pedro.id, fixDay.toString(), at(fixDay, 8, 0), at(fixDay, 17, 0), 60, "Olvidó ponchar la salida")
        val fixed = Attendance.days(r.clockEntries(Time.startOfDay(fixDay), Time.startOfDay(fixDay.plus(DatePeriod(days = 1)))).filter { it.userId == pedro.id },
            WorkSchedule.parse(pedro.schedule), fixDay, fixDay, Time.now()).single()
        assertEquals(8 * 60, fixed.worked); assertEquals("Bladimir Rodríguez", fixed.fixedBy)
        assertFailsWith<RuleException> { r.clockFix(pedro.id, fixDay.toString(), at(fixDay, 8, 0), at(fixDay, 17, 0), 0, " ") }

        // Turno de noche: la salida después de medianoche cuenta en el día en que entró.
        val night = LocalDate(2026, 3, 4)
        val boss = us.first { it.name == "Bladimir Rodríguez" }
        r.applyLocal(Op.ClockPunch(boss.id, Attendance.IN, at(night, 22, 0)))
        r.applyLocal(Op.ClockPunch(boss.id, Attendance.OUT, at(night.plus(DatePeriod(days = 1)), 2, 0)))
        val nightEntries = r.clockEntries(Time.startOfDay(night), Time.startOfDay(night.plus(DatePeriod(days = 2)))).filter { it.userId == boss.id }
        assertTrue(nightEntries.all { it.day == night.toString() })
        assertEquals(4 * 60, Attendance.days(nightEntries, WorkSchedule(), night, night, Time.now()).single().worked)
        // Extra: sin ponchar el almuerzo se da por tomado; en su día libre, todo es extra.
        val sch = WorkSchedule(setOf(1, 2, 3, 4, 5), 8 * 60, 17 * 60, 60, 10)
        fun tc(k: String, ms: Long) = com.vitrinapos.db.TimeClock(0, 1, "x", k, ms, Attendance.dayOf(ms), "", "", "", 0, ms, "", "", "", "", "", "", null)
        val mon = LocalDate(2026, 3, 2); val sun = LocalDate(2026, 3, 8)
        assertEquals(30, Attendance.days(listOf(tc(Attendance.IN, at(mon, 8, 0)), tc(Attendance.OUT, at(mon, 17, 30))), sch, mon, mon, Time.now()).single().extra)
        assertEquals(180, Attendance.days(listOf(tc(Attendance.IN, at(sun, 9, 0)), tc(Attendance.OUT, at(sun, 12, 0))), sch, sun, sun, Time.now()).single().extra)

        // Comisiones: 2 % de lo que vendió María y 1.5 % de Ana (sin el ITBIS); se marca como pagada.
        val (a, b) = Attendance.fortnight(Time.now())
        val from = Time.startOfDay(a); val to = Time.startOfDay(b.plus(DatePeriod(days = 1)))
        val rows = r.commissions(from, to)
        val m = rows.first { it.name == "María Pérez" }
        assertEquals(415254, m.sold); assertEquals(8305, m.salesCommission)
        assertEquals(2492, rows.first { it.name == "Ana Rosario" }.salesCommission)
        r.markCommissionPaid(m, from, to)
        assertTrue(r.commissions(from, to).first { it.name == "María Pérez" }.paidAt != null)

        // El lavador "Pedro" de Configuración es el usuario Pedro López.
        assertEquals("Pedro", r.crewName(pedro, listOf("Pedro", "Luis")))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = setup("empleados-shots")
        val us = g.repo.db.appUserQueries.selectAll().executeAsList()
        val maria = us.first { it.name == "María Pérez" }
        val pedro = us.first { it.name == "Pedro López" }
        val shots = listOf<Triple<String, Pair<Int, Int>, (AppState) -> Unit>>(
            Triple("emp-asistencia-pc", 1440 to 900) { com.vitrinapos.ui.screens.EmployeesPreview.tab = 1; it.open(Screen.Employees) },
            Triple("emp-comisiones-pc", 1440 to 900) { com.vitrinapos.ui.screens.EmployeesPreview.tab = 3; it.open(Screen.Employees) },
            Triple("emp-asistencia-cel", 412 to 1300) { com.vitrinapos.ui.screens.EmployeesPreview.tab = 1; it.open(Screen.Employees) },
            Triple("emp-dias-cel", 412 to 1100) { it.open(Screen.EmployeeAttendance(pedro.id)) },
            Triple("emp-ficha-cel", 412 to 1500) { it.open(Screen.UserDetail(pedro.id)) },
        )
        for ((name, size, act) in shots) {
            val (w, h) = size
            ImageComposeScene(w * 2, h * 2, Density(2f)) {
                App(g) { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }; act(app) }
            }.use { sc ->
                var t = 0L
                repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
                File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
        // Inicio de María (su turno) y la pantalla de entrada con "Ponchar".
        for ((name, act) in listOf<Pair<String, (AppState) -> Unit>>(
            "emp-inicio-cel" to { app -> app.repo.currentUser.value = app.repo.db.appUserQueries.selectById(maria.id).executeAsOne() },
            "emp-ponchar-cel" to { app -> com.vitrinapos.ui.screens.EmployeesPreview.punch = true; app.repo.currentUser.value = null },
        )) ImageComposeScene(412 * 2, 880 * 2, Density(2f)) { App(g) { act(it) } }.use { sc ->
            var t = 0L
            repeat(50) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(30) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }
}
