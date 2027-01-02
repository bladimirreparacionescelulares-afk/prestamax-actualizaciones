package com.vitrinapos.server

import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.BookingStatus
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.Op
import com.vitrinapos.data.Payments
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.SpaExtras
import com.vitrinapos.data.Time
import com.vitrinapos.net.ApiResponse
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Masajes: extras dentro de la cita en la página de reservas (95). "¿Le agregas algo?" con los extras del masaje; las horas
 * libres se buscan con la duración con extras y el depósito por porcentaje se calcula sobre el total con extras.
 */
class ReservasExtrasTest {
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

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null, user: String? = null, ip: String = "10.0.0.1"): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body)
            header("X-Forwarded-For", ip)
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private class Session(val biz: Long, val token: String, val user: String)

    private suspend fun HttpClient.business(email: String, name: String): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Bladimir", name, "SPA", "1234", "Caja 1", "Android")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)

    /** Mañana a esa hora (para no depender de la hora en que corre la prueba). */
    private fun tomorrowAt(h: Int, m: Int = 0) = Time.addDays(Time.startOfDay(), 1) + (h * 60 + m) * 60_000L
    private fun tomorrow() = Time.local(Time.addDays(Time.startOfDay(), 1)).date.toString()

    @Test
    fun laPaginaConExtrasHorasYDeposito() = testApplication {
        val c = api()
        val s = c.business("extras@armonia.com", "Spa Armonía")
        val repo = server.tenants.repo(s.biz)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf(
            "spaOpen" to "09:00", "spaClose" to "19:00", "spaBuffer" to "0", "spaTherapists" to "Yanelis:30", "spaRooms" to "Cabina 1,Cabina 2",
            "payPractice" to "true", "payDeposit" to "true", "payDepositProvider" to Payments.PRACTICE,
        ))).status)
        val conf = Bookings.conf(repo.currentSettings(), BookingKind.SPA).copy(on = true, slug = "spa-armonia", days = "1,2,3,4,5,6,7", open = "09:00",
            close = "19:00", minHours = 0, maxDays = 30, step = 60, confirm = false, deposit = true, depositPct = 30, depositMin = 0)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("bookingSpa" to Bookings.encode(conf)))).status)
        val p = c.op(s, Op.SaveProduct(ProductDraft(null, "Relajante 60 min", "", null, null, 0, 250_000, 0.0, 0.0, "servicio",
            true, false, null, "", isService = true, bookSpa = true), "")).body<ApiResponse>().result.jsonPrimitive.long
        // Los extras se guardan desde un equipo por la nube (con sus reglas y el módulo de masajes).
        val piedras = SpaExtras.newId()
        val quince = piedras + 1
        for (op in listOf(Op.SaveSpaExtra(piedras, "Piedras calientes", 40_000, 0, listOf(p)), Op.SaveSpaExtra(quince, "15 minutos más", 60_000, 15, listOf(p)))) {
            val r = c.op(s, op)
            assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        }
        assertEquals(HttpStatusCode.UnprocessableEntity, c.op(s, Op.SaveSpaExtra(SpaExtras.newId() + 7, "", 100, 0, listOf(p))).status)

        // La página trae los extras de cada masaje (y el archivo que los dibuja).
        val info: PubInfo = c.get("/v1/reservas/spa-armonia/datos").body()
        assertEquals(listOf(PubExtra(piedras, "Piedras calientes", 40_000, 0), PubExtra(quince, "15 minutos más", 60_000, 15)), info.kinds.single().services.single().extras)
        assertEquals(HttpStatusCode.OK, c.get("/reservas-app/extras.js").status)
        assertTrue("/reservas-app/extras.js" in c.get("/reservas/spa-armonia").bodyAsText())

        // Yanelis tiene cita a las 11: a las 10 cabe un masaje de 60 min, pero no con 15 minutos más.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveAppointment(null, null, "José Martínez", "", p, "Relajante 60 min", null, "Yanelis", "", tomorrowAt(11), 60,
            extras = emptyList())).status)
        suspend fun free(extras: String): Map<Int, Boolean> = c.get("/v1/reservas/spa-armonia/horas?tipo=SPA&dia=${tomorrow()}&servicios=$p&con=Yanelis&extras=$extras")
            .body<List<PubSlot>>().associate { Time.local(it.startAt).hour to it.free }
        assertTrue(free("")[10]!!)
        assertTrue(free("$piedras")[10]!!)
        assertFalse(free("$piedras,$quince")[10]!!)
        assertTrue(free("$piedras,$quince")[14]!!)

        // Reservar con los dos: total con extras y el depósito (30 %) sobre ese total; la cita dura 75 min y los lleva.
        val tok = Reservas(server).token("spa-armonia", System.currentTimeMillis() - 10_000)
        fun req(at: Long, phone: String, extras: List<Long>) = PubBookingReq(BookingKind.SPA, at, listOf(p), "Laura Méndez", phone, "", "", "", "", "", tok, extras)
        val r = c.postJson("/v1/reservas/spa-armonia", req(tomorrowAt(14), "8095550142", listOf(piedras, quince)))
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val b: PubBooking = r.body()
        assertEquals(BookingStatus.HOLD, b.status)
        assertEquals(350_000L, b.total)
        assertEquals(105_000L, b.deposit)
        assertEquals(listOf("Relajante 60 min" to 250_000L, "Piedras calientes" to 40_000L, "15 minutos más" to 60_000L), b.lines.map { it.name to it.price })
        val bk = repo.bookingByCode(b.code)!!
        assertEquals(75L, bk.minutes)
        val appt = repo.db.agendaQueries.byId(bk.appointmentId!!).executeAsOne()
        assertEquals(75L, appt.minutes)
        assertEquals(listOf(piedras, quince), SpaExtras.of(appt).map { it.id })
        assertEquals("+ Piedras calientes, 15 min más", SpaExtras.agendaText(appt))
        // A las 3 ya choca (la de las 2 termina a las 3:15); un extra que no existe no deja reservar.
        assertEquals(HttpStatusCode.UnprocessableEntity, c.postJson("/v1/reservas/spa-armonia", req(tomorrowAt(15), "8095550143", emptyList()), ip = "10.0.0.2").status)
        val bad = c.postJson("/v1/reservas/spa-armonia", req(tomorrowAt(16), "8095550144", listOf(123)), ip = "10.0.0.3")
        assertEquals(HttpStatusCode.UnprocessableEntity, bad.status)
        assertTrue("extras" in bad.bodyAsText(), bad.bodyAsText())
    }
}
