package com.vitrinapos.server

import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.BookingStatus
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.Op
import com.vitrinapos.data.Payments
import com.vitrinapos.data.SpaNoShows
import com.vitrinapos.data.Time
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.ErrorBody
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Masajes (94): clientes que faltan en la página de reservas. La nube cuenta las faltas del teléfono al reservar y aplica la
 * regla de la página de masajes: apagada, todo igual que antes; "Pedirle depósito siempre" le pide el depósito aunque la
 * página no lo pida; "No dejarlo reservar en línea" responde 403 (la página muestra WhatsApp y Llamar); "Solo avisarme"
 * reserva normal. Perdonar las faltas desde un equipo las deja de contar.
 */
class ReservasFaltasNubeTest {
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

    private suspend fun HttpClient.business(email: String): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Bladimir", "Spa Armonía", "SPA", "1234", "Caja 1", "Android")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)

    private val hour = 3_600_000L
    private fun tomorrowAt(h: Int) = Time.addDays(Time.startOfDay(), 1) + h * hour

    private class Spa(val s: Session, val masaje: Long, val misses: List<Long>)

    /** El Spa Armonía con su página de masajes (sin depósito) y Carmen, que faltó dos veces este mes. */
    private suspend fun HttpClient.spa(email: String, cobros: Boolean): Spa {
        val s = business(email)
        val repo = server.tenants.repo(s.biz)
        assertEquals(HttpStatusCode.OK, op(s, Op.SaveSettings(mapOf("spaOpen" to "09:00", "spaClose" to "19:00", "spaBuffer" to "0",
            "spaTherapists" to "Ana:30;Rosa:30", "spaRooms" to "Cabina 1,Cabina 2") +
            (if (cobros) mapOf("payPractice" to "true", "payDeposit" to "true", "payDepositProvider" to Payments.PRACTICE) else emptyMap()))).status)
        val conf = Bookings.conf(repo.currentSettings(), BookingKind.SPA).copy(on = true, slug = "spa-armonia", days = "1,2,3,4,5,6,7", open = "09:00", close = "19:00",
            minHours = 0, maxDays = 30, step = 60, deposit = false, depositPct = 20)
        assertEquals(HttpStatusCode.OK, op(s, Op.SaveSettings(mapOf("bookingSpa" to Bookings.encode(conf)))).status)
        val masaje = op(s, Op.SaveProduct(com.vitrinapos.data.ProductDraft(null, "Masaje relajante 60 min", "", null, null, 0, 180_000, 0.0, 0.0, "servicio",
            true, false, null, "", isService = true, bookSpa = true), "")).body<ApiResponse>().result.jsonPrimitive.long
        val misses = listOf(-20, -6).map { d ->
            val at = Time.addDays(Time.startOfDay(), d) + 10 * hour
            val id = op(s, Op.SaveAppointment(null, null, "Carmen Díaz", "809-555-0142", masaje, "Masaje relajante 60 min", null, "Ana", "", at, 60))
                .body<ApiResponse>().result.jsonPrimitive.long
            assertEquals(HttpStatusCode.OK, op(s, Op.SetAppointmentStatus(id, AppointmentStatus.NO_SHOW)).status)
            id
        }
        return Spa(s, masaje, misses)
    }

    private suspend fun HttpClient.rule(spa: Spa, on: Boolean, action: String = SpaNoShows.DEPOSIT, min: Int = 2) {
        val repo = server.tenants.repo(spa.s.biz)
        val c = Bookings.conf(repo.currentSettings(), BookingKind.SPA).copy(noShowOn = on, noShowMin = min, noShowDo = action)
        assertEquals(HttpStatusCode.OK, op(spa.s, Op.SaveSettings(mapOf("bookingSpa" to Bookings.encode(c)))).status)
    }

    private var ip = 20
    private suspend fun HttpClient.book(spa: Spa, phone: String, h: Int): HttpResponse {
        val tok = Reservas(server).token("spa-armonia", System.currentTimeMillis() - 10_000)
        return postJson("/v1/reservas/spa-armonia", PubBookingReq(BookingKind.SPA, tomorrowAt(h), listOf(spa.masaje), "Carmen", phone, token = tok), ip = "10.0.0.${ip++}")
    }

    @Test
    fun apagadaEsIgualQueAntes() = testApplication {
        val c = api()
        val spa = c.spa("faltas1@armonia.com", cobros = true)
        val info: PubInfo = c.get("/v1/reservas/spa-armonia/datos").body()
        assertNull(info.deposit, "la página no pide depósito")
        val r = c.book(spa, "8095550142", 10)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val b: PubBooking = r.body()
        assertEquals(0, b.deposit); assertEquals(BookingStatus.CONFIRMED, b.status)
    }

    @Test
    fun pedirleDepositoSiempre() = testApplication {
        val c = api()
        val spa = c.spa("faltas2@armonia.com", cobros = true)
        c.rule(spa, on = true, action = SpaNoShows.DEPOSIT)
        // Carmen: la reserva espera el depósito de la página (20 % de RD$1,800), aunque la página no lo pida.
        val r = c.book(spa, "+1 809-555-0142", 10)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val b: PubBooking = r.body()
        assertEquals(BookingStatus.HOLD, b.status); assertEquals(36_000, b.deposit)
        assertFalse(r.bodyAsText().contains("falta", ignoreCase = true), "el cliente no ve la palabra faltas")
        // Otro teléfono: normal.
        val o: PubBooking = c.book(spa, "8095550177", 12).body()
        assertEquals(0, o.deposit); assertEquals(BookingStatus.CONFIRMED, o.status)
    }

    @Test
    fun sinCobrosEnLineaLePideQueLlame() = testApplication {
        val c = api()
        val spa = c.spa("faltas3@armonia.com", cobros = false)
        c.rule(spa, on = true, action = SpaNoShows.DEPOSIT)
        val r = c.book(spa, "8095550142", 10)
        assertEquals(HttpStatusCode.Forbidden, r.status)
        assertEquals(SpaNoShows.BLOCK_TEXT, r.body<ErrorBody>().error)
    }

    @Test
    fun noDejarloReservarEnLineaYPerdonar() = testApplication {
        val c = api()
        val spa = c.spa("faltas4@armonia.com", cobros = true)
        c.rule(spa, on = true, action = SpaNoShows.BLOCK)
        val r = c.book(spa, "809 555 0142", 10)
        assertEquals(HttpStatusCode.Forbidden, r.status)
        assertEquals(SpaNoShows.BLOCK_TEXT, r.body<ErrorBody>().error)
        assertFalse(r.bodyAsText().contains("falta", ignoreCase = true))
        // Desde un equipo se perdonan las faltas (la operación pasa por las reglas de la nube): ya puede reservar.
        val f = c.op(spa.s, Op.ForgiveNoShows(null, spa.misses))
        assertEquals(HttpStatusCode.OK, f.status, f.bodyAsText())
        val ok = c.book(spa, "8095550142", 11)
        assertEquals(HttpStatusCode.OK, ok.status, ok.bodyAsText())
        assertEquals(0, ok.body<PubBooking>().deposit)
    }

    @Test
    fun soloAvisarmeReservaNormal() = testApplication {
        val c = api()
        val spa = c.spa("faltas5@armonia.com", cobros = true)
        c.rule(spa, on = true, action = SpaNoShows.WARN)
        val r = c.book(spa, "8095550142", 10)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val b: PubBooking = r.body()
        assertEquals(0, b.deposit); assertEquals(BookingStatus.CONFIRMED, b.status)
        // En la agenda sale "Faltó 2 veces" en su cita nueva.
        val repo = server.tenants.repo(spa.s.biz)
        val appt = repo.db.agendaQueries.byId(repo.bookingByCode(b.code)!!.appointmentId!!).executeAsOne()
        assertEquals(mapOf(appt.id to 2), SpaNoShows.agendaCounts(repo, listOf(appt)))
        // Con el número en 3 no llega: ni aviso ni regla.
        c.rule(spa, on = true, action = SpaNoShows.BLOCK, min = 3)
        assertEquals(HttpStatusCode.OK, c.book(spa, "8095550142", 12).status)
    }
}
