package com.vitrinapos

import com.vitrinapos.data.Attendance
import com.vitrinapos.data.Bonus
import com.vitrinapos.data.EmployeeDraft
import com.vitrinapos.data.EmployeePay
import com.vitrinapos.data.Hr
import com.vitrinapos.data.HrPrivacy
import com.vitrinapos.data.Payroll
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Op
import com.vitrinapos.data.RemoteGateway
import com.vitrinapos.data.Repository
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.giveLoan
import com.vitrinapos.data.saveEmployee
import com.vitrinapos.db.AppUser
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.HrSync
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Nómina y cédulas en un equipo compartido (la caja): llegan solo mientras está alguien que puede verlas. Al salir se
 * esconden de la copia del equipo; al entrar Recursos Humanos se piden de nuevo completas; y entrar con el PIN sin
 * conexión sigue funcionando con la copia escondida.
 */
class PrivacidadEquiposTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private fun Repository.user(id: Long) = db.appUserQueries.selectById(id).executeAsOne()

    private class Shop(val r: Repository, val admin: Long, val luisa: Long, val rosa: Long, val pedro: Long)

    private suspend fun shop(): Shop {
        val r = Repository(ServerLikePlatform(dir("nube")))
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, requireCash = false, currencySymbol = "RD$"))
        val admin = r.saveUser(null, "Bladimir Sánchez", "2468", Roles.ADMIN, true)
        r.currentUser.value = r.user(admin)
        val luisa = r.saveUser(null, "Luisa Cajera", "1357", Roles.CASHIER, true)
        val rosa = r.saveUser(null, "Rosa Recursos", "8642", Roles.SELLER, true)
        r.setUserPermissions(rosa, setOf(Permission.SELL, Permission.HR_STAFF))
        val pedro = r.saveEmployee(EmployeeDraft(null, "Pedro Gómez Lara", "809-555-0145", "1996-03-14", "pedro@correo.com", "Delivery",
            hiredAt = Time.startOfDay(LocalDate(2022, 5, 2)), emergencyName = "Marta Lara", emergencyPhone = "809-555-0199",
            pay = EmployeePay(3_200_000, 0.0, Bonus.FORTNIGHTLY, Hr.TRANSFER, "Banreservas", "9600123344410", "001-1234567-8", "01234567", "Popular", "Humano")))
        r.openCashSession(2_000_000)
        r.giveLoan(pedro, 900_000, 6, "Inscripción del niño", true)
        val (fa, fb) = Attendance.fortnight(Time.now())
        val from = Time.startOfDay(fa); val to = Time.startOfDay(fb.plus(DatePeriod(days = 1)))
        r.payPayroll(from, to, r.payrollDraft(from, to), false)
        return Shop(r, admin, luisa, rosa, pedro)
    }

    /** Lo que contesta la nube a un equipo compartido con la sesión de [user] (null: sin sesión). */
    private fun serve(main: Repository, since: Long, user: AppUser?, tables: List<String>? = null): ApiResponse {
        val page = main.changesPage(since, 1_000_000, false, tables)
        val level = HrPrivacy.level(user, main.db.appUserQueries.selectAll().executeAsList())
        val f = HrPrivacy.filter(page.changes, level)
        return ApiResponse(changes = f.changes, last = page.last, privacy = level, redacted = f.altered)
    }

    private fun pull(main: Repository, phone: Repository, user: AppUser?) {
        val since = phone.metaGet("lastSeq")?.toLongOrNull() ?: 0
        val resp = serve(main, since, user)
        phone.applyRemoteChanges(HrSync.incoming(phone, resp).map { Triple(it.t, it.k, it.row) })
        phone.metaPut("lastSeq", resp.last.toString())
    }

    private fun caja(): Repository {
        val d = dir("caja")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "cloud"); close() }
        return Repository(ServerLikePlatform(d))
    }

    private fun cashNotes(r: Repository) = r.driver.executeQuery(null, "SELECT note FROM cashMove ORDER BY id", { c ->
        val out = ArrayList<String>(); while (c.next().value) out += c.getString(0)!!; app.cash.sqldelight.db.QueryResult.Value(out)
    }, 0).value

    @Test
    fun laCajaSinRecursosHumanosNoGuardaSalariosNiCedulas(): Unit = runBlocking {
        val s = shop()
        val main = s.r
        val phone = caja()
        val lock = Mutex()
        // Luisa (cajera) trabaja en la caja: la nube manda todo sin lo privado.
        pull(main, phone, main.user(s.luisa))
        phone.currentUser.value = phone.user(s.luisa)
        assertTrue(HrSync.active(phone))
        assertEquals(HrPrivacy.NONE, HrSync.held(phone))
        fun pedro() = phone.user(s.pedro)
        assertEquals(0L, pedro().salary)
        assertEquals("", pedro().cedula); assertEquals("", pedro().bankAccount); assertEquals("", pedro().nss)
        assertEquals("", pedro().birthday); assertEquals("", pedro().email); assertEquals("", pedro().emergencyName)
        // Lo que no es privado sí: nombre, teléfono y cargo.
        assertEquals("Pedro Gómez Lara", pedro().name); assertEquals("809-555-0145", pedro().phone); assertEquals("Delivery", pedro().jobTitle)
        // La nómina llega con una sola línea con los totales (la contabilidad cuadra igual).
        val full = main.db.payrollQueries.payrollsAll().executeAsList().single()
        val p = phone.db.payrollQueries.payrollsAll().executeAsList().single()
        assertEquals(full.gross, p.gross); assertEquals(full.net, p.net)
        val line = Payroll.decodeLines(p.lines).single()
        assertEquals(0L, line.userId); assertEquals(Payroll.decodeLines(full.lines).sumOf { it.afp }, line.afp)
        assertEquals(Payroll.decodeLines(full.lines).sumOf { it.gross }, line.gross)
        // El préstamo, sin el nombre; el historial no llega; en la caja, "Pago a empleados".
        assertEquals(listOf(HrPrivacy.NO_NAME), phone.db.payrollQueries.advances().executeAsList().map { it.userName })
        assertEquals(0, phone.db.hrQueries.eventsOf(s.pedro).executeAsList().size)
        assertTrue(cashNotes(main).any { it.startsWith("Préstamo a ") || it.startsWith("Avance a ") }, cashNotes(main).toString())
        assertFalse(cashNotes(phone).any { it.contains("Pedro") }, cashNotes(phone).toString())
        // Entrar con el PIN sin conexión sigue funcionando (el PIN de todos sí llega al equipo compartido).
        assertTrue(phone.checkPin(phone.user(s.admin), "2468"))
        assertTrue(phone.checkPin(phone.user(s.luisa), "1357"))

        // Una espera de cambios que salió con la sesión del administrador llega completa mientras Luisa está: se guarda escondida.
        main.saveEmployee(EmployeeDraft(s.pedro, "Pedro Gómez Lara", "809-555-0145", "1996-03-14", "pedro@correo.com", "Delivery",
            hiredAt = Time.startOfDay(LocalDate(2022, 5, 2)), emergencyName = "Marta Lara", emergencyPhone = "809-555-0199", pay = EmployeePay(3_500_000, 0.0, Bonus.FORTNIGHTLY, Hr.TRANSFER, "Banreservas", "9600123344410", "001-1234567-8", "01234567", "Popular", "Humano")))
        pull(main, phone, main.user(s.admin))
        assertEquals(0L, pedro().salary)
        assertEquals("", pedro().cedula)

        // Entra el administrador: mientras la caja no tenga de nuevo lo privado, no se guarda una ficha hecha con lo escondido
        // (borraría en la nube el salario y la cédula); se pide lo que falta.
        phone.currentUser.value = phone.user(s.admin)
        assertTrue(HrSync.needsCatchUp(phone))
        var asked = false
        var sent = 0
        phone.remote = object : RemoteGateway {
            override suspend fun execute(op: Op, opId: String): JsonElement { sent++; return JsonPrimitive(1) }
            override suspend fun uploadImage(name: String, file: java.io.File) {}
            override fun refreshHr() { asked = true }
        }
        val edit = EmployeeDraft(s.pedro, "Pedro Gómez Lara", "809-555-0145", pay = EmployeePay(pedro().salary, cedula = pedro().cedula))
        assertEquals(HrPrivacy.WAIT_TEXT, assertFailsWith<RuleException> { phone.saveEmployee(edit) }.message)
        assertTrue(asked); assertEquals(0, sent)
        // Lo que no lleva lo escondido sí sale (un empleado nuevo).
        phone.saveEmployee(EmployeeDraft(null, "Ramón Díaz", "809-555-0111", pay = EmployeePay(2_000_000)))
        assertEquals(1, sent)
        phone.remote = null
        assertTrue(HrSync.catchUp(phone, lock) { tables, from -> serve(main, from, main.user(s.admin), tables) } > 0)
        assertEquals(3_500_000L, pedro().salary)
        assertEquals("001-1234567-8", pedro().cedula); assertEquals("9600123344410", pedro().bankAccount); assertEquals("pedro@correo.com", pedro().email)
        assertEquals(s.pedro, Payroll.decodeLines(phone.db.payrollQueries.payrollsAll().executeAsList().single().lines).single { it.userId == s.pedro }.userId)
        assertEquals("Pedro Gómez Lara", phone.db.payrollQueries.advances().executeAsList().single().userName)
        assertTrue(phone.db.hrQueries.eventsOf(s.pedro).executeAsList().any { it.kind == Hr.EV_RAISE })
        assertEquals(HrPrivacy.FULL, HrSync.held(phone))
        assertFalse(HrSync.needsCatchUp(phone))
        // Las notas de la caja no se piden de nuevo (son muchas): quedan como "Pago a empleados".
        assertFalse(cashNotes(phone).any { it.contains("Pedro") })

        // Sale el administrador ("Cambiar de usuario"): se esconde de la copia.
        phone.currentUser.value = null
        assertTrue(HrSync.wipe(phone, lock) > 0)
        assertEquals(0L, pedro().salary); assertEquals("", pedro().cedula); assertEquals("", pedro().email)
        assertEquals(0L, Payroll.decodeLines(phone.db.payrollQueries.payrollsAll().executeAsList().single().lines).single().userId)
        assertEquals(0, phone.db.hrQueries.eventsOf(s.pedro).executeAsList().size)
        assertEquals(HrPrivacy.NONE, HrSync.held(phone))
        // Otra vez sin nadie: no hay nada que esconder.
        assertEquals(0, HrSync.wipe(phone, lock))
        // Y el PIN sigue sirviendo sin conexión.
        assertTrue(phone.checkPin(phone.user(s.admin), "2468"))

        // Rosa (Recursos Humanos sin salarios): la ficha sí, el salario y la cédula no.
        phone.currentUser.value = phone.user(s.rosa)
        assertTrue(HrSync.catchUp(phone, lock) { tables, from -> serve(main, from, main.user(s.rosa), tables) } > 0)
        assertEquals(HrPrivacy.STAFF, HrSync.held(phone))
        assertEquals("pedro@correo.com", pedro().email); assertEquals("1996-03-14", pedro().birthday); assertEquals("Marta Lara", pedro().emergencyName)
        assertEquals(0L, pedro().salary); assertEquals("", pedro().cedula)
        assertTrue(phone.db.hrQueries.eventsOf(s.pedro).executeAsList().none { it.kind == Hr.EV_RAISE || it.amount != 0L })
        // Luisa vuelve: lo de la ficha también se esconde.
        phone.currentUser.value = phone.user(s.luisa)
        assertTrue(HrSync.wipe(phone, lock) > 0)
        assertEquals("", pedro().email); assertEquals("", pedro().birthday)
    }

    @Test
    fun unNegocioSinUsuariosLoRecibeTodo(): Unit = runBlocking {
        val r = Repository(ServerLikePlatform(dir("solo")))
        r.saveSettings(r.currentSettings().copy(taxRate = 0.0, requireCash = false))
        val pedro = r.saveEmployee(EmployeeDraft(null, "Pedro Gómez Lara", "809-555-0145",
            pay = EmployeePay(3_200_000, 0.0, Bonus.FORTNIGHTLY, Hr.CASH, cedula = "001-1234567-8")))
        assertEquals(HrPrivacy.FULL, HrPrivacy.level(null, r.db.appUserQueries.selectAll().executeAsList()))
        val phone = caja()
        pull(r, phone, null)
        assertEquals(3_200_000L, phone.user(pedro).salary)
        assertEquals(0, HrSync.wipe(phone, Mutex()))
        assertEquals("001-1234567-8", phone.user(pedro).cedula)
    }

    @Test
    fun unServidorDeAntesNoEnciendeNada(): Unit = runBlocking {
        val s = shop()
        val phone = caja()
        val page = s.r.changesPage(0, 1_000_000, false)
        phone.applyRemoteChanges(HrSync.incoming(phone, ApiResponse(changes = page.changes, last = page.last)).map { Triple(it.t, it.k, it.row) })
        assertFalse(HrSync.active(phone))
        phone.currentUser.value = null
        assertEquals(0, HrSync.wipe(phone, Mutex()))
        assertEquals(3_200_000L, phone.user(s.pedro).salary)
    }
}
