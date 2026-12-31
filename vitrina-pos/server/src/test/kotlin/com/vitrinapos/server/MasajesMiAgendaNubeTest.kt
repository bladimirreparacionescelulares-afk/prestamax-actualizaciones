package com.vitrinapos.server

import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.Op
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SpaNotes
import com.vitrinapos.data.Time
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.Crypto
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.OpRequest
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.net.TokenRequest
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.net.UserLoginRequest
import com.vitrinapos.net.UserTokenResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Masajes (96) en la nube: la nota de la sesión se guarda y "Solo mi agenda" se revisa aquí (no lo que diga el equipo): la
 * terapeuta solo marca Llegó, En cabina o Terminar en sus citas y anota sus notas; no agenda ni toca las de las demás.
 */
class MasajesMiAgendaNubeTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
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
            header("X-Forwarded-For", "10.0.0.8")
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private class Session(val biz: Long, val token: String, val user: String)

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)
    private suspend fun HttpClient.id(s: Session, op: Op): Long = op(s, op).let { r ->
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText()); r.body<ApiResponse>().result.jsonPrimitive.long
    }

    @Test
    fun laTerapeutaSoloMarcaYAnotaLasSuyas() = testApplication {
        val c = api()
        val cred: DeviceCredentials = c.postJson("/v1/cuentas", SignupRequest("spa@miagenda.com", "Mostrador2026", "Ana", "Spa Armonía", "SPA", "1234", "Tableta", "Windows")).body()
        val t: TokenResponse = c.postJson("/v1/sesion/ficha", TokenRequest(cred.deviceId, cred.deviceSecret)).body()
        val repo = server.tenants.repo(cred.businessId)
        val admin = repo.db.appUserQueries.selectAll().executeAsList().single()
        val ua: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        val owner = Session(cred.businessId, t.token, ua.token)
        // Rosa: "Solo mi agenda", unida a su ficha en la lista de terapeutas.
        val rosa = c.id(owner, Op.SaveUser(null, "Rosa Díaz", Crypto.pinHash("5678"), Roles.SELLER, true))
        assertEquals(HttpStatusCode.OK, c.op(owner, Op.SetUserPermissions(rosa, Permissions.encode(setOf(Permission.SPA_OWN)))).status)
        assertEquals(HttpStatusCode.OK, c.op(owner, Op.SaveSettings(mapOf("spaTherapists" to "Rosa:20:::u$rosa;Carlos:25", "spaRooms" to "Cabina 1,Cabina 2",
            "spaOpen" to "", "spaClose" to ""))).status)
        val at = Time.addDays(Time.startOfDay(), 1) + 10 * 3_600_000L
        val mine = c.id(owner, Op.SaveAppointment(null, null, "Laura Méndez", "", null, "Relajante 60 min", null, "Rosa", "Cabina 1", at, 60))
        val other = c.id(owner, Op.SaveAppointment(null, null, "María Gómez", "", null, "Relajante 60 min", null, "Carlos", "Cabina 2", at, 60))
        val ur: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(rosa, "5678"), t.token).body()
        val me = Session(cred.businessId, t.token, ur.token)

        // Sus citas: Llegó, En cabina, Terminar y la nota.
        assertEquals(HttpStatusCode.OK, c.op(me, Op.SetAppointmentStatus(mine, AppointmentStatus.ARRIVED)).status)
        assertEquals(HttpStatusCode.OK, c.op(me, Op.SetAppointmentStatus(mine, AppointmentStatus.IN_ROOM)).status)
        assertEquals(HttpStatusCode.OK, c.op(me, Op.SetAppointmentStatus(mine, AppointmentStatus.DONE)).status)
        val note = c.id(me, Op.SaveSpaNote(mine, listOf("Espalda", "Cuello"), SpaNotes.MEDIUM, "Lavanda", "Repetir en 2 semanas."))
        val saved = assertNotNull(repo.db.spaNoteQueries.byId(note).executeAsOneOrNull())
        assertEquals("Espalda,Cuello", saved.zones)
        assertEquals("Rosa Díaz", saved.userName)
        assertEquals("Rosa", saved.therapist)

        // Las de otra terapeuta no, aunque el equipo lo pida; ni agendar, ni cancelar.
        val r1 = c.op(me, Op.SetAppointmentStatus(other, AppointmentStatus.ARRIVED))
        assertEquals(HttpStatusCode.Forbidden, r1.status)
        assertTrue("otra terapeuta" in r1.bodyAsText())
        assertEquals(HttpStatusCode.Forbidden, c.op(me, Op.SaveSpaNote(other, listOf("Pies"))).status)
        assertEquals(HttpStatusCode.Forbidden, c.op(me, Op.SaveAppointment(null, null, "Otra", "", null, "Relajante 60 min", null, "Rosa", "Cabina 1", at + 3 * 3_600_000L, 60)).status)
        assertEquals(HttpStatusCode.Forbidden, c.op(me, Op.SetAppointmentStatus(other, AppointmentStatus.CANCELLED)).status)
        assertTrue(repo.db.agendaQueries.byId(other).executeAsOne().status !in setOf(AppointmentStatus.ARRIVED, AppointmentStatus.CANCELLED))
    }
}
