package com.vitrinapos

import com.vitrinapos.data.Attendance
import com.vitrinapos.data.Bonus
import com.vitrinapos.data.EmployeeDraft
import com.vitrinapos.data.EmployeePay
import com.vitrinapos.data.Hr
import com.vitrinapos.data.HrPrivacy
import com.vitrinapos.data.Op
import com.vitrinapos.data.Payroll
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.giveLoan
import com.vitrinapos.data.saveEmployee
import com.vitrinapos.net.ApiRequest
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.Crypto
import com.vitrinapos.net.HrSync
import com.vitrinapos.net.MiniHttpClient
import com.vitrinapos.net.NET_LEVEL
import com.vitrinapos.net.NET_LEVEL_HR_LOCAL
import com.vitrinapos.net.PairRequest
import com.vitrinapos.net.SyncClient
import com.vitrinapos.net.SyncServer
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.json.Json
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Nómina y cédulas en la red del local, sin nube (nivel 44): el equipo conectado abre en el principal la sesión de quien entra
 * con su PIN, y el principal le manda lo privado según ella (el mismo filtro que la nube). Sin sesión, vencida, con un PIN
 * malo o desde un equipo de antes, llega escondido. El principal sigue con todo.
 */
class PrivacidadRedLocalTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()

    private fun Repository.user(id: Long) = db.appUserQueries.selectById(id).executeAsOne()

    private class Shop(val r: Repository, val admin: Long, val luisa: Long, val rosa: Long, val pedro: Long)

    private suspend fun shop(): Shop {
        val r = Repository(ServerLikePlatform(dir("principal")))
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

    /** Un equipo conectado al principal (la caja), unido con el código. */
    private class Caja(val r: Repository, val net: SyncClient, val key: ByteArray)

    private fun caja(server: SyncServer, port: Int, level: String? = null): Caja {
        val d = dir("caja")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "client"); level?.let { metaPut("principal.level", it) }; close() }
        val p = Repository(ServerLikePlatform(d))
        val pair = SyncClient.pair("127.0.0.1", port, server.pairCode.value.code, PairRequest(p.deviceId, "Caja 2", "Prueba"))
        p.metaPut("epoch", pair.epoch)
        val key = Crypto.unhex(pair.keyHex)
        val net = SyncClient(p, "127.0.0.1", port, key)
        p.remote = net
        return Caja(p, net, key)
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Un pedido como lo manda un equipo de antes del nivel 44 (sin decir su nivel ni sesión). */
    private fun oldCall(port: Int, c: Caja, req: ApiRequest): ApiResponse {
        val body = Crypto.seal(c.key, json.encodeToString(ApiRequest.serializer(), req).toByteArray())
        val raw = MiniHttpClient.post("127.0.0.1", port, "/api", body, mapOf("X-Device" to c.r.deviceId))
        return json.decodeFromString(ApiResponse.serializer(), String(Crypto.open(c.key, raw)))
    }

    private fun <T> withPrincipal(s: Shop, block: suspend (SyncServer, Int) -> T): T = runBlocking {
        val port = java.net.ServerSocket(0).use { it.localPort }
        val server = SyncServer(s.r, { "Caja 1" }, "Prueba", port)
        server.start()
        try { block(server, port) } finally { server.stop() }
    }

    @Test
    fun cadaPermisoRecibeLoSuyoYAlSalirSeEsconde(): Unit = runBlocking {
        val s = shop()
        val main = s.r
        withPrincipal(s) { server, port ->
            val c = caja(server, port)
            val phone = c.r
            fun pedro() = phone.user(s.pedro)
            try {
                // Sin nadie en la caja: llega todo sin lo privado (como en la nube).
                c.net.pull()
                assertTrue(HrSync.active(phone))
                assertEquals(HrPrivacy.NONE, HrSync.held(phone))
                assertEquals(0L, pedro().salary); assertEquals("", pedro().cedula); assertEquals("", pedro().email)
                assertEquals("Pedro Gómez Lara", pedro().name); assertEquals("809-555-0145", pedro().phone)
                assertEquals(HrPrivacy.NO_NAME, phone.db.payrollQueries.advances().executeAsList().single().userName)
                // El PIN de todos sí llega (para entrar en la caja).
                assertTrue(phone.checkPin(phone.user(s.admin), "2468"))

                // Luisa (cajera) entra con su PIN: se abre su sesión, pero no ve más.
                phone.currentUser.value = phone.user(s.luisa)
                assertTrue(c.net.loginUser(s.luisa, "1357"))
                assertFalse(HrSync.needsCatchUp(phone))
                main.saveEmployee(EmployeeDraft(s.pedro, "Pedro Gómez Lara", "809-555-0145", "1996-03-14", "pedro@correo.com", "Delivery",
                    hiredAt = Time.startOfDay(LocalDate(2022, 5, 2)), emergencyName = "Marta Lara", emergencyPhone = "809-555-0199",
                    pay = EmployeePay(3_500_000, 0.0, Bonus.FORTNIGHTLY, Hr.TRANSFER, "Banreservas", "9600123344410", "001-1234567-8", "01234567", "Popular", "Humano")))
                c.net.pull()
                assertEquals(0L, pedro().salary); assertEquals("", pedro().cedula)

                // Entra el administrador: con su sesión se piden de nuevo, completas, las tablas de Recursos Humanos.
                phone.currentUser.value = phone.user(s.admin)
                c.net.closeSession(keep = s.admin)
                assertTrue(c.net.loginUser(s.admin, "2468"))
                assertTrue(HrSync.needsCatchUp(phone))
                assertTrue(c.net.catchUpHr() > 0)
                assertEquals(3_500_000L, pedro().salary)
                assertEquals("001-1234567-8", pedro().cedula); assertEquals("9600123344410", pedro().bankAccount); assertEquals("pedro@correo.com", pedro().email)
                assertEquals("Pedro Gómez Lara", phone.db.payrollQueries.advances().executeAsList().single().userName)
                assertTrue(Payroll.decodeLines(phone.db.payrollQueries.payrollsAll().executeAsList().single().lines).any { it.userId == s.pedro })
                assertEquals(HrPrivacy.FULL, HrSync.held(phone))
                // Lo que cambia mientras está llega completo.
                main.saveEmployee(EmployeeDraft(s.pedro, "Pedro Gómez Lara", "809-555-0145", "1996-03-14", "pedro@correo.com", "Delivery",
                    hiredAt = Time.startOfDay(LocalDate(2022, 5, 2)), emergencyName = "Marta Lara", emergencyPhone = "809-555-0199",
                    pay = EmployeePay(3_600_000, 0.0, Bonus.FORTNIGHTLY, Hr.TRANSFER, "Banreservas", "9600123344410", "001-1234567-8", "01234567", "Popular", "Humano")))
                c.net.pull()
                assertEquals(3_600_000L, pedro().salary)

                // Sale ("Cambiar de usuario"): la sesión se cierra en el principal y se esconde de la copia.
                phone.currentUser.value = null
                c.net.closeSession()
                assertEquals("", main.metaGet("hrSession.${phone.deviceId}").orEmpty())
                assertTrue(c.net.hideHr() > 0)
                assertEquals(0L, pedro().salary); assertEquals("", pedro().cedula); assertEquals("", pedro().email)
                assertEquals(HrPrivacy.NONE, HrSync.held(phone))

                // Rosa (Recursos Humanos sin salarios): la ficha sí, el salario y la cédula no.
                phone.currentUser.value = phone.user(s.rosa)
                assertTrue(c.net.loginUser(s.rosa, "8642"))
                assertTrue(c.net.catchUpHr() > 0)
                assertEquals(HrPrivacy.STAFF, HrSync.held(phone))
                assertEquals("pedro@correo.com", pedro().email); assertEquals("Marta Lara", pedro().emergencyName)
                assertEquals(0L, pedro().salary); assertEquals("", pedro().cedula)

                // El principal mismo sigue con todo.
                assertEquals(3_600_000L, main.user(s.pedro).salary); assertEquals("001-1234567-8", main.user(s.pedro).cedula)
            } finally { c.net.stop() }
        }
    }

    @Test
    fun conPinMaloNoSeAbreYSeBloqueaComoAlEntrar(): Unit = runBlocking {
        val s = shop()
        val main = s.r
        withPrincipal(s) { server, port ->
            val c = caja(server, port)
            try {
                c.net.pull()
                c.r.currentUser.value = c.r.user(s.admin)
                assertFalse(c.net.loginUser(s.admin, "0000"))
                assertTrue(main.metaGet("pin.fail.u${s.admin}").orEmpty().startsWith("1:"), "el principal cuenta el intento fallido")
                c.net.pull()
                assertEquals(0L, c.r.user(s.pedro).salary)
                // Con cinco intentos malos queda bloqueado: ni con el PIN correcto entra un rato.
                repeat(4) { assertFalse(c.net.loginUser(s.admin, "1111")) }
                assertFalse(c.net.loginUser(s.admin, "2468"))
                // Un usuario que no existe tampoco.
                assertFalse(c.net.loginUser(9_999, "2468"))
                assertEquals("", main.metaGet("hrSession.${c.r.deviceId}").orEmpty())
            } finally { c.net.stop() }
        }
    }

    @Test
    fun laSesionVenceSolaALasOchoHoras(): Unit = runBlocking {
        val s = shop()
        val main = s.r
        withPrincipal(s) { server, port ->
            val c = caja(server, port)
            fun pedro() = c.r.user(s.pedro)
            try {
                c.net.pull()
                c.r.currentUser.value = c.r.user(s.admin)
                assertTrue(c.net.loginUser(s.admin, "2468"))
                c.net.catchUpHr()
                assertEquals(3_200_000L, pedro().salary)
                // La sesión guardada en el principal: solo su huella, el usuario y cuándo vence (8 horas).
                val (hash, user, exp) = main.metaGet("hrSession.${c.r.deviceId}")!!.split(':')
                assertEquals(64, hash.length); assertEquals(s.admin.toString(), user)
                assertTrue(exp.toLong() - Time.now() in (SyncServer.SESSION_TTL - 60_000)..SyncServer.SESSION_TTL)
                assertFalse(main.metaGet("hrSession.${c.r.deviceId}")!!.contains("2468"))
                // Pasaron las 8 horas: lo que cambia llega escondido aunque el equipo siga con la misma sesión.
                main.metaPut("hrSession.${c.r.deviceId}", "$hash:$user:${Time.now() - 1}")
                main.saveEmployee(EmployeeDraft(s.pedro, "Pedro Gómez Lara", "809-555-0145",
                    pay = EmployeePay(3_900_000, 0.0, Bonus.FORTNIGHTLY, Hr.TRANSFER, "Banreservas", "9600123344410", "001-1234567-8")))
                c.net.pull()
                assertEquals(0L, pedro().salary)
                assertEquals(HrPrivacy.NONE, HrSync.held(c.r))
                // Una ficha hecha con lo escondido no sale: hay que volver a entrar con el PIN.
                val edit = EmployeeDraft(s.pedro, "Pedro Gómez Lara", "809-555-0145", pay = EmployeePay(pedro().salary, cedula = pedro().cedula))
                assertEquals(HrPrivacy.WAIT_TEXT_LOCAL, assertFailsWith<RuleException> { c.r.saveEmployee(edit) }.message)
                assertEquals(3_900_000L, main.user(s.pedro).salary)
                // Vuelve a entrar con su PIN: se abre otra sesión y llega completo otra vez.
                assertTrue(c.net.loginUser(s.admin, "2468"))
                assertTrue(c.net.catchUpHr() > 0)
                assertEquals(3_900_000L, pedro().salary)
            } finally { c.net.stop() }
        }
    }

    @Test
    fun unEquipoDeAntesLoRecibeEscondidoYNoBorraLaFicha(): Unit = runBlocking {
        val s = shop()
        val main = s.r
        withPrincipal(s) { server, port ->
            val c = caja(server, port)
            try {
                // Un equipo de antes no abre sesión ni dice su nivel: todo llega sin lo privado, aunque esté el administrador.
                val page = oldCall(port, c, ApiRequest("changes", since = 0, user = "Bladimir Sánchez", userId = s.admin))
                assertEquals(HrPrivacy.NONE, page.privacy)
                assertEquals(NET_LEVEL, page.level)
                val pedro = page.changes.last { it.t == "appUser" && it.row?.get("id")?.toString() == s.pedro.toString() }.row!!
                assertEquals("0", pedro["salary"].toString()); assertEquals("\"\"", pedro["cedula"].toString())
                // Y no puede mandar un salario hecho con lo escondido (lo borraría en el principal).
                val u = main.user(s.pedro)
                val work = Op.SetUserWork(s.pedro, u.schedule, u.clockRequired == 1L, u.salesPct, salary = 0)
                val denied = oldCall(port, c, ApiRequest("op", opId = "viejo-1", op = work, user = "Bladimir Sánchez", userId = s.admin))
                assertFalse(denied.ok); assertEquals(403, denied.code); assertEquals(SyncServer.OLD_DEVICE_HR_TEXT, denied.error)
                assertEquals(3_200_000L, main.user(s.pedro).salary)
                // Lo demás sí lo hace (un cambio sin el salario).
                val ok = oldCall(port, c, ApiRequest("op", opId = "viejo-2", op = work.copy(salary = null), user = "Bladimir Sánchez", userId = s.admin))
                assertTrue(ok.ok, ok.error)
                // Un equipo al día con el administrador sí lo manda.
                c.net.pull()
                c.r.currentUser.value = c.r.user(s.admin)
                c.net.execute(work.copy(salary = 3_300_000), "nuevo-1")
                assertEquals(3_300_000L, main.user(s.pedro).salary)
            } finally { c.net.stop() }
        }
    }

    @Test
    fun conUnPrincipalDeAntesSigueComoHoy(): Unit = runBlocking {
        val s = shop()
        withPrincipal(s) { server, port ->
            // El equipo sabe que el principal es de antes del nivel 44: no manda el PIN.
            val c = caja(server, port, level = (NET_LEVEL_HR_LOCAL - 1).toString())
            try {
                assertFalse(c.net.loginUser(s.admin, "2468"))
                assertEquals("", s.r.metaGet("hrSession.${c.r.deviceId}").orEmpty())
            } finally { c.net.stop() }
        }
        // Lo que manda un principal de antes (sin decir con qué nivel) se guarda completo y no enciende nada.
        val d = dir("caja-vieja")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "client"); close() }
        val phone = Repository(ServerLikePlatform(d))
        val page = s.r.changesPage(0, 1_000_000, false)
        phone.applyRemoteChanges(HrSync.incoming(phone, ApiResponse(changes = page.changes, last = page.last)).map { Triple(it.t, it.k, it.row) })
        assertFalse(HrSync.active(phone))
        assertEquals(3_200_000L, phone.user(s.pedro).salary)
        assertEquals(0, HrSync.wipe(phone, kotlinx.coroutines.sync.Mutex()))
    }
}
