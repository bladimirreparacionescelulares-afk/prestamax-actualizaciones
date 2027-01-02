package com.vitrinapos.server

import com.vitrinapos.data.Attendance
import com.vitrinapos.data.EmployeeDraft
import com.vitrinapos.data.Op
import com.vitrinapos.data.Ponchador
import com.vitrinapos.data.Time
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.Change
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.LoginRequest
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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Modo ponchador en la nube: el ponchador marca sin nadie que haya entrado (solo si está encendido como ponchador), la foto
 * es obligatoria, el carnet reimpreso deja de servir, las fotos se borran a los 90 días y el celular personal de un
 * empleado nunca recibe las fotos, los PIN de ponchar ni la llave de los carnets.
 */
class PonchadorNubeTest {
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
            header("X-Forwarded-For", "10.0.0.1")
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    @Test
    fun elPonchadorMarcaSinUsuarioConFotoYCarnet() = testApplication {
        val c = api()
        val cred: DeviceCredentials = c.postJson("/v1/cuentas", SignupRequest("ponchador@colmado.com", "Mostrador2026", "Bladimir", "Colmado La Esquina", "COLMADO", "1234", "Caja 1", "Windows")).body()
        val t: TokenResponse = c.postJson("/v1/sesion/ficha", TokenRequest(cred.deviceId, cred.deviceSecret)).body()
        val repo = server.tenants.repo(cred.businessId)
        val admin = repo.db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        suspend fun op(o: Op, user: String? = u.token, token: String = t.token) = c.postJson("/v1/operaciones", OpRequest(Secure.token(8), o), token, user)

        // La tableta de la pared: otro equipo del negocio.
        val tab: DeviceCredentials = c.postJson("/v1/sesion/equipo", LoginRequest("ponchador@colmado.com", "Mostrador2026", "Tableta entrada")).body()
        val tt: TokenResponse = c.postJson("/v1/sesion/ficha", TokenRequest(tab.deviceId, tab.deviceSecret)).body()
        val tu: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), tt.token).body()

        // Pedro no usa el programa: le ponen su PIN de ponchar y le imprimen el carnet.
        val pedro = op(Op.SaveEmployee(EmployeeDraft(null, "Pedro Gómez", jobTitle = "Delivery"))).body<ApiResponse>().result!!.jsonPrimitive.content.toLong()
        assertEquals(HttpStatusCode.OK, op(Op.SetPunchPin(pedro, "4821")).status)
        val dup = op(Op.SetPunchPin(admin.id, "4821"))
        assertEquals(HttpStatusCode.UnprocessableEntity, dup.status, dup.bodyAsText())
        val carnet1 = op(Op.PrintCarnet(pedro)).body<ApiResponse>().result!!.jsonPrimitive.content

        val now = Time.now()
        // Antes de encender el ponchador, la tableta no puede marcar.
        assertEquals(HttpStatusCode.Forbidden, op(Op.KioskPunch(pedro, Attendance.IN, now, Ponchador.PIN, photo = "pc_${now}_1.jpg"), user = null, token = tt.token).status)
        // La enciende el administrador desde la tableta (el equipo lo pone la nube, no lo que diga el equipo).
        val on = op(Op.SetPonchador("cualquier-otro", "Entrada principal", true, photo = true), user = tu.token, token = tt.token)
        assertEquals(HttpStatusCode.OK, on.status, on.bodyAsText())
        assertEquals("Entrada principal", Ponchador.stationName(repo.currentSettings(), tab.deviceId))
        assertEquals(null, Ponchador.stationName(repo.currentSettings(), "cualquier-otro"))

        // Sin nadie que haya entrado: sin foto no se anota.
        val noPhoto = op(Op.KioskPunch(pedro, Attendance.IN, now, Ponchador.PIN), user = null, token = tt.token)
        assertEquals(HttpStatusCode.UnprocessableEntity, noPhoto.status, noPhoto.bodyAsText())
        // Con la foto (subida como las demás fotos): se anota con la hora del ponchador.
        val photo = "pc_${now}_1234.jpg"
        File(repo.imagesDir, photo).writeBytes(byteArrayOf(1, 2, 3))
        val ok = op(Op.KioskPunch(pedro, Attendance.IN, now - 30_000L, Ponchador.PIN, photo = photo, station = "Entrada principal", device = "mentira"), user = null, token = tt.token)
        assertEquals(HttpStatusCode.OK, ok.status, ok.bodyAsText())
        val row = repo.db.timeClockQueries.lastOf(pedro).executeAsOne()
        assertEquals(now - 30_000L, row.at); assertEquals(photo, row.photo); assertEquals(tab.deviceId, row.device); assertEquals("Entrada principal", row.station)
        // La caja (que no es ponchador) no puede marcar por otro sin usuario.
        assertEquals(HttpStatusCode.Forbidden, op(Op.KioskPunch(pedro, Attendance.OUT, now, Ponchador.PIN, photo = photo), user = null).status)
        // Con el carnet viejo (reimpreso) no; con el nuevo sí.
        val carnet2 = op(Op.PrintCarnet(pedro)).body<ApiResponse>().result!!.jsonPrimitive.content
        val old = op(Op.KioskPunch(pedro, Attendance.OUT, now + 90_000L, Ponchador.QR, qr = carnet1, photo = photo), user = null, token = tt.token)
        assertEquals(HttpStatusCode.UnprocessableEntity, old.status, old.bodyAsText())
        assertEquals(HttpStatusCode.OK, op(Op.KioskPunch(pedro, Attendance.OUT, now + 90_000L, Ponchador.QR, qr = carnet2, photo = photo), user = null, token = tt.token).status)
        assertEquals(Attendance.OUT, repo.db.timeClockQueries.lastOf(pedro).executeAsOne().kind)

        // Anular la marca: solo Recursos Humanos (con su usuario), con motivo.
        val outId = repo.db.timeClockQueries.lastOf(pedro).executeAsOne().id
        assertEquals(HttpStatusCode.Unauthorized, op(Op.VoidPunch(outId, "No es él"), user = null).status)
        assertEquals(HttpStatusCode.OK, op(Op.VoidPunch(outId, "No es él")).status)
        assertEquals(1L, repo.db.timeClockQueries.byId(outId).executeAsOne().voided)

        // Las fotos de más de 90 días se borran (la tarea de cada noche).
        assertEquals(0, server.purgePunchPhotosAll(now))
        assertEquals(2, server.purgePunchPhotosAll(now + 91L * 86_400_000L))
        assertTrue(!File(repo.imagesDir, photo).exists())
        assertEquals("", repo.db.timeClockQueries.byId(row.id).executeAsOne().photo)
    }

    @Test
    fun elCelularPersonalNoRecibeFotosNiPines() {
        val changes = listOf(
            Change("timeClock", "1", buildJsonObject { put("id", 1); put("userId", 3); put("photo", "pc_1_1.jpg"); put("station", "Entrada") }),
            Change("timeClock", "2", buildJsonObject { put("id", 2); put("userId", 2); put("photo", "pc_2_2.jpg") }),
            Change("appUser", "2", buildJsonObject { put("id", 2); put("name", "Pedro"); put("pinHash", "h2"); put("punchPin", "p2\$20000\$aa\$bb") }),
            Change("setting", "punchKey", buildJsonObject { put("key", "punchKey"); put("content", "secreta") }),
            Change("setting", "businessName", buildJsonObject { put("key", "businessName"); put("content", "Colmado") }),
            Change("auditLog", "9", buildJsonObject { put("id", 9); put("action", "Anuló una marca"); put("detail", "Pedro · entrada") }),
        )
        val out = MemberPrivacy.filter(changes, me = 3)
        // Su propia marca sin la foto; la de otro, nada.
        val mine = out.single { it.t == "timeClock" }.row!!
        assertEquals(JsonPrimitive(""), mine["photo"]); assertEquals("Entrada", mine["station"]!!.jsonPrimitive.content)
        // El PIN de ponchar de otro no llega (con él podría ponchar por él).
        assertEquals("", out.single { it.t == "appUser" }.row!!["punchPin"]!!.jsonPrimitive.content)
        // La llave de los carnets tampoco; lo demás de la configuración sí.
        assertEquals(listOf("businessName"), out.filter { it.t == "setting" }.map { it.k })
        assertEquals(0, out.count { it.t == "auditLog" })
    }
}
