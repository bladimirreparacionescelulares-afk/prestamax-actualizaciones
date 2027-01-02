package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Bonus
import com.vitrinapos.data.Op
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.WorkSchedule
import com.vitrinapos.data.accountingMonth
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Regalía pascual: proporcional desde que entró, tope de 5 salarios mínimos, pago y su gasto en Contabilidad. */
class BonusShots {
    private fun setup(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        val year = Time.local(Time.now()).date.year
        runBlocking {
            r.saveSettings(r.settings.value.copy(businessName = "Colmado La Esquina", onboarded = true, currencySymbol = "RD$", requireCash = false, taxId = "131234567"))
            r.saveUser(null, "Bladimir Rodríguez", "2468", Roles.ADMIN, true)
            fun day(y: Int, m: Int, d: Int) = Time.startOfDay(LocalDate(y, m, d))
            suspend fun emp(n: String, pin: String, job: String, hired: Long, salary: Long): Long {
                val id = r.saveUser(null, n, pin, Roles.SELLER, true)
                r.setUserProfile(Op.SetUserProfile(id, jobTitle = job, hiredAt = hired, cedula = "00123456789"))
                if (salary > 0) r.setUserWork(id, WorkSchedule(), false, 0.0, salary, Bonus.FORTNIGHTLY)
                return id
            }
            emp("María Pérez", "1357", "Cajera", day(year - 1, 3, 15), 2_200_000)
            emp("Pedro López", "8642", "Ayudante", day(year, 2, 10), 1_800_000)
            emp("Ana Rosario", "9753", "Cajera", day(year, 6, 1), 2_000_000)
            emp("Luis Taveras", "3141", "Lavador", day(year - 1, 1, 3), 0)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.ADMIN }
        }
        return g
    }

    @Test
    fun calculoYPago() = runBlocking {
        val g = setup("regalia")
        val r = g.repo
        val year = Time.local(Time.now()).date.year
        // Meses: desde que entró hasta el 31 de diciembre (con un decimal).
        if (year == 2026) {
            assertEquals(10.7, Bonus.months(Time.startOfDay(LocalDate(2026, 2, 10)), 2026))
            assertEquals(7.0, Bonus.months(Time.startOfDay(LocalDate(2026, 6, 1)), 2026))
        }
        assertEquals(12.0, Bonus.months(Time.startOfDay(LocalDate(year - 1, 5, 5)), year))
        assertEquals(12.0, Bonus.months(0, year))
        // Tope de 5 salarios mínimos.
        assertEquals(100_000L to true, Bonus.amount(30_000_000, 0, 20_000))
        assertEquals(25_000L to false, Bonus.amount(300_000, 0, 0))

        val rows = r.bonuses(year)
        val maria = rows.first { it.name == "María Pérez" }
        assertEquals(12.0, maria.months); assertEquals(26_400_000, maria.yearSalary); assertEquals(2_200_000, maria.amount)
        assertTrue(rows.first { it.name == "Luis Taveras" }.missingSalary)
        assertTrue(rows.none { it.name == "Bladimir Rodríguez" }, "el dueño sin salario no sale")
        // Un equipo de antes (sin salario en la operación) no borra el salario.
        r.applyLocal(Op.SetUserWork(maria.userId, "", false, 2.0))
        assertEquals(2_200_000, r.db.appUserQueries.selectById(maria.userId).executeAsOne().salary)

        // Pagarla: queda pagada y entra a Contabilidad como "Nómina y comisiones".
        r.payBonus(maria, year, maria.amount)
        val again = r.bonuses(year).first { it.name == "María Pérez" }
        assertTrue(again.paidAt != null); assertEquals(2_200_000, again.paidAmount)
        val now = Time.local(Time.now()).date
        val m = r.accountingMonth(now.year, now.monthNumber)
        assertTrue(m.expenses.any { it.text == "Regalía pascual María Pérez" && it.amount == 2_200_000L && it.category == "Nómina y comisiones" })
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val g = setup("regalia-shots")
        val year = Time.local(Time.now()).date.year
        runBlocking { g.repo.bonuses(year).first { it.name == "María Pérez" }.let { g.repo.payBonus(it, year, it.amount) } }
        val pedro = g.repo.db.appUserQueries.selectAll().executeAsList().first { it.name == "Pedro López" }.id
        val shots = listOf<Triple<String, Pair<Int, Int>, (AppState) -> Unit>>(
            Triple("regalia-pc", 1440 to 900) { com.vitrinapos.ui.screens.EmployeesPreview.tab = 6; it.open(Screen.Employees) },
            Triple("regalia-cel", 412 to 1300) { com.vitrinapos.ui.screens.EmployeesPreview.tab = 6; it.open(Screen.Employees) },
            Triple("regalia-dialogo-cel", 412 to 880) { com.vitrinapos.ui.screens.EmployeesPreview.tab = 6; com.vitrinapos.ui.screens.EmployeesPreview.bonusOpen = pedro; it.open(Screen.Employees) },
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
        com.vitrinapos.ui.screens.EmployeesPreview.bonusOpen = null
    }
}
