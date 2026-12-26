package com.vitrinapos

import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Attendance
import com.vitrinapos.data.Bonus
import com.vitrinapos.data.CashMoveType
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.WorkSchedule
import com.vitrinapos.data.accountingMonth
import com.vitrinapos.data.holdings
import com.vitrinapos.data.journal
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import java.nio.file.Files
import kotlin.system.measureTimeMillis
import kotlin.test.Test
import kotlin.test.assertTrue

/** Carga de lo nuevo (1.59–1.64): un año de ponchados de 30 empleados, 100 mil ventas y miles de gastos. Imprime los tiempos. */
class HrLoadTest {
    private val big = System.getProperty("carga") == "grande"
    private fun log(s: String) = println("[carga-rh] $s")

    @Test
    fun empleadosYContabilidad(): Unit = runBlocking {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("carga-rh").toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        val now = Time.now()
        val nEmp = 30; val nSales = if (big) 100_000 else 20_000; val days = if (big) 365 else 120
        r.saveUser(null, "Dueño", "2468", Roles.ADMIN, true)
        val ids = (1..nEmp).map { i ->
            val id = r.saveUser(null, "Empleado $i", (1000 + i).toString(), Roles.SELLER, true)
            r.setUserProfile(Op.SetUserProfile(id, jobTitle = "Cajero", hiredAt = now - 400L * 86_400_000))
            r.setUserWork(id, WorkSchedule(setOf(1, 2, 3, 4, 5, 6, 7), 480, 1020), false, 2.0, 2_000_000, Bonus.FORTNIGHTLY)
            id
        }
        r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
        val t0 = measureTimeMillis {
            r.db.transaction {
                r.db.cashSessionQueries.open(now - days * 86_400_000L, 0, r.deviceId, "Dueño")
                val sid = r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOne().id
                for (s in 1..nSales) {
                    val at = now - (s % days) * 86_400_000L
                    r.db.saleQueries.insert(s.toLong(), null, "Consumidor final", 20_000, 0, 3_051, 20_000, 10_000, 1, PaymentMethods.CASH, 20_000, 0, null, at, r.deviceId, null, "Empleado ${s % nEmp + 1}")
                }
                for (d in 0 until days) {
                    val day = Time.addDays(Time.startOfDay(now), -d)
                    for ((k, id) in ids.withIndex()) {
                        for ((kind, min) in listOf(Attendance.IN to 475 + k % 20, Attendance.LUNCH to 720, Attendance.BACK to 780, Attendance.OUT to 1030)) {
                            val at = day + min * 60_000L
                            if (at < now) r.db.timeClockQueries.insert(id, "Empleado", kind, at, Attendance.dayOf(at), "", "", "", at)
                        }
                    }
                    for (e in 0 until 15) r.db.cashSessionQueries.insertMove(sid, CashMoveType.EXPENSE, 50_000, "Gasto $e", "Dueño", day + 36_000_000L)
                }
            }
        }
        log("datos: $nEmp empleados, $days días de ponchados, $nSales ventas en $t0 ms")
        val d = Time.local(now).date
        val (fa, fb) = Attendance.fortnight(now)
        val from = Time.startOfDay(fa); val to = Time.startOfDay(fb.plus(DatePeriod(days = 1)))
        fun time(label: String, block: suspend () -> Unit): Long { var ms = 0L; runBlocking { block() }; ms = measureTimeMillis { runBlocking { block() } }; log("$label: $ms ms"); return ms }
        val results = mapOf(
            "contabilidad del mes" to time("contabilidad del mes") { r.accountingMonth(d.year, d.monthNumber) },
            "libro diario del mes" to time("libro diario del mes") { r.journal(d.year, d.monthNumber) },
            "lo que tienes hoy" to time("lo que tienes hoy") { r.holdings() },
            "comisiones de la quincena" to time("comisiones de la quincena") { r.commissions(from, to) },
            "nómina (borrador)" to time("nómina (borrador)") { r.payrollDraft(from, to) },
            "regalía del año" to time("regalía del año") { r.bonuses(d.year) },
            "ponchados de la quincena" to time("ponchados de la quincena") { r.clockEntries(from, to) },
        )
        assertTrue(results.values.all { it < 20_000 }, "algo tardó demasiado: $results")
    }
}
