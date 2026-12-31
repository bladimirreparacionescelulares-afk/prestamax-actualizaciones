package com.vitrinapos.server

import com.vitrinapos.data.Bonus
import com.vitrinapos.data.EmployeeDraft
import com.vitrinapos.data.EmployeePay
import com.vitrinapos.data.Hr
import com.vitrinapos.data.Op
import com.vitrinapos.data.Payroll
import com.vitrinapos.data.Time
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.Change
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.InviteRequest
import com.vitrinapos.net.OpRequest
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.net.TokenRequest
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.net.UserLoginRequest
import com.vitrinapos.net.UserTokenResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Recursos Humanos en la nube: un empleado sin entrada al programa no puede entrar ni recibir una invitación, al pagar la
 * nómina le llega su volante por correo y el celular personal de otro empleado no recibe sus datos privados.
 */
class RecursosHumanosNubeTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private val mailer = LogMailer()

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), mailer)
    }

    @AfterTest
    fun tearDown() {
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }

    private val json = Json(Op.json) { explicitNulls = false }

    private fun ApplicationTestBuilder.api(): HttpClient {
        application { vitrinaApi(server) }
        return createClient { install(ContentNegotiation) { json(json) } }
    }

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null, user: String? = null): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body)
            header("X-Forwarded-For", "10.0.0.1")
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    @Test
    fun empleadosSinEntradaYVolantesPorCorreo() = testApplication {
        val c = api()
        val cred: DeviceCredentials = c.postJson("/v1/cuentas", SignupRequest("rrhh@colmado.com", "Mostrador2026", "Bladimir", "Repuestos Sánchez", "COLMADO", "1234", "Caja 1", "Windows")).body()
        val t: TokenResponse = c.postJson("/v1/sesion/ficha", TokenRequest(cred.deviceId, cred.deviceSecret)).body()
        val repo = server.tenants.repo(cred.businessId)
        val admin = repo.db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        suspend fun op(o: Op) = c.postJson("/v1/operaciones", OpRequest(Secure.token(8), o), t.token, u.token)

        // Nuevo empleado sin entrada al programa, con su correo.
        val draft = EmployeeDraft(null, "Pedro Gómez Lara", "809-555-0145", "1996-03-14", "pedro@correo.com", "Delivery", hiredAt = Time.startOfDay(LocalDate(2025, 4, 2)),
            pay = EmployeePay(1_800_000, 0.0, Bonus.FORTNIGHTLY, Hr.TRANSFER, "Banreservas", "9600123344410", "001-1234567-8", "01234567", "Popular", "Humano"))
        val r = op(Op.SaveEmployee(draft))
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val pedro = r.body<ApiResponse>().result!!.jsonPrimitive.content.toLong()
        // No entra con ningún PIN ni se le puede invitar con correo.
        assertEquals(HttpStatusCode.Forbidden, c.postJson("/v1/sesion/usuario", UserLoginRequest(pedro, ""), t.token).status)
        assertEquals(HttpStatusCode.Forbidden, c.postJson("/v1/sesion/usuario", UserLoginRequest(pedro, "1234"), t.token).status)
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/miembros/invitar", InviteRequest(pedro, "pedro@correo.com"), t.token, u.token).status)
        // Dar entrada al programa a un empleado necesita su PIN.
        val sinPin = op(Op.SaveEmployee(draft.copy(id = pedro, usesApp = true), access = true))
        assertEquals(HttpStatusCode.UnprocessableEntity, sinPin.status, sinPin.bodyAsText())

        // Un préstamo y la nómina: la cuota sale en el volante y el volante le llega por correo.
        assertEquals(HttpStatusCode.OK, op(Op.GiveAdvance(pedro, 600_000, 4, "", false, loan = true)).status)
        val (a, b) = com.vitrinapos.data.Attendance.fortnight(Time.now())
        val from = Time.startOfDay(a); val to = Time.startOfDay(b.plus(DatePeriod(days = 1)))
        val lines = repo.payrollDraft(from, to)
        assertEquals("Préstamo (cuota 1 de 4)", lines.single { it.userId == pedro }.partLabels.values.single())
        val paid = op(Op.PayPayroll(from, to, Payroll.encodeLines(lines), false))
        assertEquals(HttpStatusCode.OK, paid.status, paid.bodyAsText())
        var mail: Triple<String, String, String>? = null
        repeat(50) { if (mail == null) { mail = mailer.sent.firstOrNull { it.first == "pedro@correo.com" }; if (mail == null) Thread.sleep(100) } }
        val m = mail!!
        assertTrue(m.second.contains("Tu volante de pago"), m.second)
        assertTrue(m.third.contains("Préstamo (cuota 1 de 4)"), m.third)
        assertTrue(m.third.contains("NETO A PAGAR"), m.third)
        // Queda en su historial ("volante enviado").
        repeat(30) { if (repo.db.hrQueries.eventsOf(pedro).executeAsList().none { it.kind == Hr.EV_PAYSLIP }) Thread.sleep(100) }
        assertTrue(repo.db.hrQueries.eventsOf(pedro).executeAsList().any { it.kind == Hr.EV_PAYSLIP })

        // Los cambios traen las tablas nuevas.
        val changes: ApiResponse = c.get("/v1/cambios?desde=0") { header("Authorization", "Bearer ${t.token}"); header("X-Usuario", u.token) }.body()
        assertTrue(changes.changes.any { it.t == "hrEvent" })
        assertTrue(changes.changes.any { it.t == "appUser" && it.row?.get("usesApp")?.jsonPrimitive?.content == "0" })
    }

    @Test
    fun elCelularDeOtroNoVeLoPrivado() {
        fun row(t: String, vararg kv: Pair<String, Any>) = Change(t, "1", buildJsonObject {
            kv.forEach { (k, v) -> if (v is Number) put(k, v) else put(k, v.toString()) }
        })
        val changes = listOf(
            row("appUser", "id" to 2, "name" to "Pedro", "bankAccount" to "9600123344410", "nss" to "01234567", "salary" to 1_800_000, "birthday" to "1996-03-14"),
            row("hrDoc", "id" to 1, "userId" to 2, "file" to "hd_1.pdf"),
            row("hrEvent", "id" to 1, "userId" to 2, "title" to "Aumento a RD$ 20,000"),
            row("hrOvertime", "id" to 1, "userId" to 3, "minutes" to 60),
        )
        val out = MemberPrivacy.filter(changes, me = 3)
        val user = out.single { it.t == "appUser" }.row!!
        assertEquals(JsonPrimitive(""), user["bankAccount"]); assertEquals(JsonPrimitive(""), user["nss"]); assertEquals(JsonPrimitive(""), user["birthday"])
        assertEquals(0, out.count { it.t == "hrDoc" || it.t == "hrEvent" })
        assertEquals(1, out.count { it.t == "hrOvertime" })
    }
}
