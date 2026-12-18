package com.vitrinapos

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.Areas
import com.vitrinapos.data.Attendance
import com.vitrinapos.data.Bonus
import com.vitrinapos.data.EmployeeDraft
import com.vitrinapos.data.EmployeePay
import com.vitrinapos.data.Hr
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.WorkSchedule
import com.vitrinapos.data.giveLoan
import com.vitrinapos.data.repayAdvance
import com.vitrinapos.data.saveEmployee
import com.vitrinapos.data.saveHrDoc
import com.vitrinapos.data.saveLeave
import com.vitrinapos.data.saveOvertime
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.ui.screens.EmployeesPreview
import com.vitrinapos.ui.screens.HrPreview
import com.vitrinapos.ui.screens.PayrollPreview
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/** Capturas de Recursos Humanos con los datos de la maqueta (Repuestos Sánchez): con -Dscreenshots=<carpeta>. */
class HrShots {
    class Sample(val g: AppGraph, val carla: Long, val pedro: Long)

    companion object {
    /** El negocio de la maqueta (también para las capturas de la guía). */
    fun sample(): Sample {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("rrhh-shots").toString())
        val g = AppGraph(DesktopPlatform())
        val r = g.repo
        val td = Time.local(Time.now()).date
        fun ago(years: Int, months: Int = 0) = Time.startOfDay(td.plus(DatePeriod(years = -years, months = -months)))
        fun day(d: Int) = LocalDate(td.year, td.monthNumber, d)
        var carla = 0L; var pedro = 0L
        runBlocking {
            r.saveSettings(r.settings.value.copy(businessName = "Repuestos Sánchez", onboarded = true, currencySymbol = "RD$", requireCash = false, taxId = "131234567"))
            val colmado = r.saveArea(null, "Colmado", Areas.palette[0])
            val ferre = r.saveArea(null, "Ferretería", Areas.palette[1])
            r.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
            fun pay(salary: Long, freq: String = Bonus.FORTNIGHTLY, transfer: Boolean = false) =
                EmployeePay(salary, 0.0, freq, if (transfer) Hr.TRANSFER else Hr.CASH, if (transfer) "Banreservas" else "", if (transfer) "9600123344410" else "", "00112345678", "01234567", "Popular", "Humano")
            val ana = r.saveEmployee(EmployeeDraft(null, "Ana Pérez", "809-555-0101", "1995-${td.monthNumber.toString().padStart(2, '0')}-27", "", "Cajera", colmado, Time.startOfDay(LocalDate(2023, 3, 6)),
                pay = pay(2_200_000), usesApp = true, role = Roles.CASHIER), "1357")
            r.saveEmployee(EmployeeDraft(null, "Luis Méndez", "809-555-0102", "1990-${td.monthNumber.toString().padStart(2, '0')}-14", "", "Vendedor", ferre, ago(2, 1),
                pay = pay(2_400_000), usesApp = true, role = Roles.SELLER), "8642")
            carla = r.saveEmployee(EmployeeDraft(null, "Carla Ruiz", "809-555-0103", "1988-02-11", "carla@correo.com", "Encargada", colmado, ago(5, 2),
                emergencyName = "Rosa Ruiz", emergencyPhone = "829-555-0101", pay = pay(3_200_000, transfer = true)))
            pedro = r.saveEmployee(EmployeeDraft(null, "Pedro Gómez", "809-555-0145", "", "", "Delivery", colmado, ago(0, 8), pay = pay(1_800_000)))
            val rosa = r.saveEmployee(EmployeeDraft(null, "Rosa Martínez", "", "", "", "Limpieza", null, ago(1, 1), pay = pay(1_500_000)))
            // Rosa no trabaja hoy (su horario): sale "Libre hoy".
            val off = (1..7).filter { it != td.dayOfWeek.ordinal + 1 }.toSet()
            r.setUserWork(rosa, WorkSchedule(off, 8 * 60, 17 * 60), false, 0.0, 1_500_000, Bonus.FORTNIGHTLY)
            val jose = r.saveEmployee(EmployeeDraft(null, "José Torres", "", "", "", "Almacén", ferre, ago(3), pay = pay(2_000_000)))
            // Carla de vacaciones (5 al 17), José con licencia médica (3 al 12), Luis con un permiso personal.
            r.saveLeave(carla, Hr.VACATION, day(5), day(17), 10, false, "", request = false)
            r.saveLeave(jose, Hr.SICK, day(3), day(12), 9, false, "Certificado del Dr. Peña", request = false)
            val luis = r.db.appUserQueries.selectAll().executeAsList().first { it.name == "Luis Méndez" }.id
            r.saveLeave(luis, Hr.PERSONAL, day(14), day(14), 1, false, "", request = false)
            // Pedidos por aprobar.
            r.saveLeave(ana, Hr.VACATION, day(22), day(31), 8, false, "", request = true)
            r.saveLeave(pedro, Hr.PERSONAL, day(19), day(19), 1, true, "", request = true)
            // El préstamo de Carla: RD$ 9,000 en 6 cuotas, ya pagó una.
            r.giveLoan(carla, 900_000, 6, "Inscripción del colegio", false)
            val loan = r.db.payrollQueries.advances().executeAsList().first { it.userId == carla }
            r.repayAdvance(loan.id, 150_000, false, null)
            r.saveOvertime(carla, td.plus(DatePeriod(days = -1)).let { if (it.monthNumber != td.monthNumber) td else it }, 360, "Inventario")
            r.saveHrDoc(carla, Hr.DOC_ID, "Cédula (2 lados)", "hd_cedula.jpg")
            r.saveHrDoc(carla, Hr.DOC_CONTRACT, "Contrato firmado", "hd_contrato.pdf")
            r.saveHrDoc(carla, Hr.DOC_SICK, "Licencia médica 03/12", "hd_licencia.jpg")
            r.giveRaise(carla, 3_200_000, td.plus(DatePeriod(months = -7)), "")
            // La nómina de esta quincena, pagada (la cuota 2 de 6 del préstamo de Carla).
            val (a, b) = Attendance.fortnight(Time.now())
            val from = Time.startOfDay(a); val to = Time.startOfDay(b.plus(DatePeriod(days = 1)))
            r.payPayroll(from, to, r.payrollDraft(from, to), false)
        }
        return Sample(g, carla, pedro)
    }

    private suspend fun com.vitrinapos.data.Repository.giveRaise(id: Long, salary: Long, day: LocalDate, note: String) {
        // El salario ya es ese: solo el aumento de hace unos meses para el historial (como lo haría la pantalla).
        db.hrQueries.eventInsert(id, Hr.EV_RAISE, "Aumento a RD$32,000.00", "antes RD$28,000.00", salary, day.toString(), "Bladimir Sánchez", Time.startOfDay(day))
    }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val s = sample()
        val g = s.g
        val shots = listOf<Triple<String, Pair<Int, Int>, (AppState) -> Unit>>(
            Triple("rrhh-empleados-pc", 1440 to 760) { EmployeesPreview.tab = 0; it.open(Screen.Employees) },
            Triple("rrhh-empleados-cel", 412 to 1200) { EmployeesPreview.tab = 0; it.open(Screen.Employees) },
            Triple("rrhh-nuevo-cel", 412 to 1180) {
                HrPreview.prefill = EmployeeDraft(null, "Pedro Gómez Lara", "809-555-0145", "1996-03-14", "", "Delivery",
                    g.repo.areas.value.firstOrNull()?.id, Time.startOfDay(LocalDate(2026, 4, 2)), emergencyName = "Rosa", emergencyPhone = "829-555-0101",
                    pay = EmployeePay(1_800_000, 0.0, Bonus.FORTNIGHTLY, Hr.TRANSFER, "Banreservas", "9600123344410", "001-1234567-8", "01234567", "Popular", "Humano"))
                it.open(Screen.EmployeeForm())
            },
            Triple("rrhh-ficha-cel", 412 to 1240) { it.open(Screen.EmployeeFile(s.carla)) },
            Triple("rrhh-volante-cel", 412 to 1000) { EmployeesPreview.tab = 4; PayrollPreview.openUser = s.carla; it.open(Screen.Employees) },
            Triple("rrhh-prestamo-cel", 412 to 1000) { HrPreview.dialog = "prestamo"; HrPreview.amount = "9000"; it.open(Screen.EmployeeFile(s.carla)) },
            Triple("rrhh-permisos-pc", 1440 to 760) { EmployeesPreview.tab = 2; it.open(Screen.Employees) },
            Triple("rrhh-permisos-cel", 412 to 1100) { EmployeesPreview.tab = 2; it.open(Screen.Employees) },
            Triple("rrhh-prestamos-pc", 1440 to 760) { EmployeesPreview.tab = 5; it.open(Screen.Employees) },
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
