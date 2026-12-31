package com.vitrinapos.server

import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.BookingStatus
import com.vitrinapos.data.Op
import com.vitrinapos.data.Time
import com.vitrinapos.data.VehicleType
import com.vitrinapos.data.WashStatus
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
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Reservas en línea: la página pública del lavadero y de masajes, con sus límites. */
class ReservasTest {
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

    private suspend fun HttpClient.business(email: String, name: String, type: String): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Bladimir", name, type, "1234", "Caja 1", "Android")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)

    /** Mañana a esa hora (para no depender de la hora en que corre la prueba). */
    private fun tomorrowAt(h: Int, m: Int = 0) = Time.addDays(Time.startOfDay(), 1) + (h * 60 + m) * 60_000L
    private fun tomorrow() = Time.local(Time.addDays(Time.startOfDay(), 1)).date.toString()

    private val everyDay = mapOf("bookingOn" to "true", "bookingDays" to "1,2,3,4,5,6,7", "bookingOpen" to "08:00", "bookingClose" to "18:00",
        "bookingMinHours" to "0", "bookingStep" to "30")

    private fun req(svc: List<Long>, at: Long, phone: String, name: String = "María Pérez", token: String, kind: String = BookingKind.WASH, therapist: String = "", website: String = "") =
        PubBookingReq(kind, at, svc, name, phone, "a 123-456", VehicleType.YIPETA.name, therapist, "", website, token)

    @Test
    fun lavadero() = testApplication {
        val c = api()
        val s = c.business("lavadero@bladi.com", "Lavadero Bladi", "CARWASH")
        assertTrue(Modules.CARWASH in server.entitlements(s.biz).modules)
        val repo = server.tenants.repo(s.biz)
        repo.seedWashServices()
        val services = repo.bookableServices(BookingKind.WASH)
        val completo = services.first { it.name == "Lavado completo" }.id
        val encerado = services.first { it.name == "Encerado" }.id

        // Antes de encender las reservas, el enlace no existe.
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/reservas/lavadero-bladi/datos").status)
        // Un enlace con espacios o acentos no se acepta; uno bueno sí.
        assertEquals(HttpStatusCode.UnprocessableEntity, c.op(s, Op.SaveSettings(everyDay + ("bookingSlug" to "Lavadero Bladí"))).status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(everyDay + ("bookingSlug" to "lavadero-bladi"))).status)
        // Otro negocio no puede usar el mismo enlace.
        val other = c.business("otro@lavado.com", "Otro Lavado", "CARWASH")
        assertEquals(HttpStatusCode.Conflict, c.op(other, Op.SaveSettings(everyDay + ("bookingSlug" to "lavadero-bladi"))).status)

        // La página y sus datos.
        val page = c.get("/reservas/lavadero-bladi")
        assertEquals(HttpStatusCode.OK, page.status)
        assertTrue("app.js" in page.bodyAsText() && page.headers["Content-Security-Policy"]!!.contains("script-src 'self'"))
        assertEquals(HttpStatusCode.OK, c.get("/reservas-app/app.js").status)
        // En su propio dominio: reservas.…/<enlace>.
        assertEquals(HttpStatusCode.OK, c.get("/lavadero-bladi") { header("Host", "reservas.facturaprord.online") }.status)
        assertEquals(HttpStatusCode.NotFound, c.get("/lavadero-bladi").status)
        val info: PubInfo = c.get("/v1/reservas/lavadero-bladi/datos").body()
        assertEquals("Lavadero Bladi", info.name)
        assertEquals(listOf(BookingKind.WASH), info.kinds.map { it.kind })
        val svc = info.kinds.single().services.first { it.id == completo }
        assertTrue(svc.prices.getValue("YIPETA") > svc.prices.getValue("MOTO"))

        // Las horas de mañana: de 8:00 a 5:30, cada 30 minutos.
        val slots: List<PubSlot> = c.get("/v1/reservas/lavadero-bladi/horas?tipo=WASH&dia=${tomorrow()}&servicios=$completo").body()
        assertEquals(20, slots.size)
        assertTrue(slots.all { it.free })

        // Contra robots: la ficha recién dada (menos de 3 s) o el campo escondido lleno no reservan.
        val fresh = info.token
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/reservas/lavadero-bladi", req(listOf(completo), tomorrowAt(10), "8095550199", token = fresh)).status)
        val tok = Reservas(server).token("lavadero-bladi", System.currentTimeMillis() - 10_000)
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/reservas/lavadero-bladi", req(listOf(completo), tomorrowAt(10), "8095550199", token = tok, website = "spam")).status)

        // Reserva: precio de yipeta (no el que diga la página), confirmada sola.
        val r1 = c.postJson("/v1/reservas/lavadero-bladi", req(listOf(completo, encerado), tomorrowAt(10), "809-555-0199", token = tok))
        assertEquals(HttpStatusCode.OK, r1.status, r1.bodyAsText())
        val b1: PubBooking = r1.body()
        assertTrue(Regex("^R-[0-9A-Z]{4}$").matches(b1.code))
        assertEquals(BookingStatus.CONFIRMED, b1.status)
        assertEquals(60_000L + 45_000L, b1.total)
        assertEquals("A123456", b1.plate)

        // Con 2 bahías se recibe 1 vehículo con reserva por hora (la otra bahía queda para los que llegan sin reserva).
        val full = c.postJson("/v1/reservas/lavadero-bladi", req(listOf(completo), tomorrowAt(10, 30), "8095550111", "Carlos", tok), ip = "10.0.0.2")
        assertEquals(HttpStatusCode.UnprocessableEntity, full.status)
        assertTrue("llenó" in full.bodyAsText())
        val after: List<PubSlot> = c.get("/v1/reservas/lavadero-bladi/horas?tipo=WASH&dia=${tomorrow()}").body()
        assertTrue(after.filter { Time.local(it.startAt).hour == 10 }.none { it.free })
        // Una hora que no está en el horario tampoco.
        assertEquals(HttpStatusCode.UnprocessableEntity, c.postJson("/v1/reservas/lavadero-bladi", req(listOf(completo), tomorrowAt(10, 10), "8095550122", token = tok), ip = "10.0.0.3").status)

        // El mismo teléfono: hasta 2 reservas vivas en un día.
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/reservas/lavadero-bladi", req(listOf(completo), tomorrowAt(11), "8095550199", token = tok), ip = "10.0.0.4").status)
        val third = c.postJson("/v1/reservas/lavadero-bladi", req(listOf(completo), tomorrowAt(12), "8095550199", token = tok), ip = "10.0.0.5")
        assertEquals(HttpStatusCode.UnprocessableEntity, third.status)
        assertTrue("Ya tienes 2" in third.bodyAsText())

        // El enlace del cliente: con la clave equivocada no se ve.
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/reservas/lavadero-bladi/r/${b1.code}?k=mala").status)
        val seen: PubBooking = c.get("/v1/reservas/lavadero-bladi/r/${b1.code}?k=${b1.secret}").body()
        assertEquals(b1.code, seen.code)
        assertTrue(c.get("/v1/reservas/lavadero-bladi/r/${b1.code}/qr.svg?k=${b1.secret}").bodyAsText().startsWith("<svg"))

        // Cambiar la hora (a una libre) y cancelar.
        val moved = c.postJson("/v1/reservas/lavadero-bladi/r/${b1.code}/cambiar?k=${b1.secret}", PubMove(tomorrowAt(14)))
        assertEquals(HttpStatusCode.OK, moved.status, moved.bodyAsText())
        assertEquals(tomorrowAt(14), moved.body<PubBooking>().startAt)
        val gone: PubBooking = c.postJson("/v1/reservas/lavadero-bladi/r/${b1.code}/cancelar?k=${b1.secret}", "").body()
        assertEquals(BookingStatus.CANCELLED, gone.status)
        assertEquals("Cliente", repo.bookingByCode(b1.code)!!.cancelledBy)
        assertEquals(HttpStatusCode.UnprocessableEntity, c.postJson("/v1/reservas/lavadero-bladi/r/${b1.code}/cancelar?k=${b1.secret}", "").status)

        // El cliente llega: se escanea su reserva y entra a la cola con su turno.
        val b2 = repo.bookings().first().first { it.status == BookingStatus.CONFIRMED }
        val arrive = c.op(s, Op.ArriveBooking(b2.id))
        assertEquals(HttpStatusCode.OK, arrive.status, arrive.bodyAsText())
        val ticketId = arrive.body<ApiResponse>().result.jsonPrimitive.long
        val ticket = repo.washById(ticketId)!!
        assertEquals(b2.code, ticket.reservation)
        assertEquals(WashStatus.QUEUE, ticket.status)
        assertEquals(BookingStatus.ARRIVED, repo.bookingById(b2.id)!!.status)
        // Su enlace ahora muestra el turno en vivo.
        val live: PubBooking = c.get("/v1/reservas/lavadero-bladi/r/${b2.code}?k=${b2.secret}").body()
        assertEquals("L-001", live.live!!.turn)

        // Pantalla de turnos para la TV: solo con su clave, con la placa tapada y sin nombres.
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/reservas/lavadero-bladi/pantalla?k=").status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("washScreenKey" to "clave-de-la-tele-2026"))).status)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/reservas/lavadero-bladi/pantalla?k=mala").status)
        val tvText = c.get("/v1/reservas/lavadero-bladi/pantalla?k=clave-de-la-tele-2026").bodyAsText()
        val tv: PubScreen = json.decodeFromString(PubScreen.serializer(), tvText)
        assertEquals(listOf("L-001"), tv.next.map { it.turn })
        assertEquals("A12•••6", tv.next.single().plate)
        assertTrue("María" !in tvText && "A123456" !in tvText)
        assertEquals(HttpStatusCode.OK, c.get("/reservas/lavadero-bladi/pantalla?k=clave-de-la-tele-2026").status)
        // Seguimiento en vivo del ticket (el QR del ticket impreso).
        val tk: PubTicket = c.get("/v1/reservas/lavadero-bladi/t/${ticket.code}").body()
        assertEquals("L-001", tk.turn)
        assertEquals(0, tk.step)
        repo.setWashStatus(ticket.id, WashStatus.WASHING, 1, "Pedro")
        val tk2: PubTicket = c.get("/v1/reservas/lavadero-bladi/t/${ticket.code}").body()
        assertEquals(1, tk2.step)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/reservas/lavadero-bladi/t/L999-XXXX").status)
        assertEquals(HttpStatusCode.OK, c.get("/reservas/lavadero-bladi/t/${ticket.code}").status)

        // Carnet del socio: con su clave muestra su plan; sin ella, nada.
        val now0 = System.currentTimeMillis()
        repo.db.washMemberQueries.insert(1, "Carlos Gómez", "8095550111", 1, "Club Oro", 1, "L554433", 4, now0 + 10L * 86_400_000L, null, now0, now0)
        val mid = repo.db.washMemberQueries.lastId().executeAsOne()
        repo.db.washMemberQueries.setCard("S-7K3P", "clave-del-socio-1", now0, mid)
        val card: PubCard = c.get("/v1/reservas/lavadero-bladi/s/S-7K3P?k=clave-del-socio-1").body()
        assertEquals("Club Oro", card.plan)
        assertEquals(listOf("L554433"), card.plates)
        assertEquals(4, card.washes)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/reservas/lavadero-bladi/s/S-7K3P?k=mala").status)
        val qr = c.get("/v1/reservas/lavadero-bladi/s/S-7K3P/qr.svg?k=clave-del-socio-1")
        assertEquals(HttpStatusCode.OK, qr.status)
        assertTrue(qr.bodyAsText().startsWith("<svg"))
        assertEquals(HttpStatusCode.OK, c.get("/reservas/lavadero-bladi/s/S-7K3P?k=clave-del-socio-1").status)

        // Si el negocio apaga las reservas, la página ya no recibe (pero el cliente sigue viendo la suya).
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("bookingOn" to "false"))).status)
        assertEquals(HttpStatusCode.Gone, c.get("/v1/reservas/lavadero-bladi/datos").status)
        assertEquals(HttpStatusCode.OK, c.get("/v1/reservas/lavadero-bladi/r/${b2.code}?k=${b2.secret}").status)
    }

    @Test
    fun masajes() = testApplication {
        val c = api()
        val s = c.business("spa@armonia.com", "Spa Armonía", "SPA")
        val repo = server.tenants.repo(s.biz)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(everyDay + mapOf(
            "bookingSlug" to "spa-armonia", "bookingConfirm" to "true", "spaOpen" to "09:00", "spaClose" to "19:00", "spaBuffer" to "0",
            "spaTherapists" to "Yanelis:30;Carla:30", "spaRooms" to "Cabina 1,Cabina 2",
        ))).status)
        val p = c.op(s, Op.SaveProduct(com.vitrinapos.data.ProductDraft(null, "Masaje relajante 60 min", "", null, null, 0, 180_000, 0.0, 0.0, "servicio",
            true, false, null, "", isService = true, bookSpa = true), "")).body<ApiResponse>().result.jsonPrimitive.long
        val info: PubInfo = c.get("/v1/reservas/spa-armonia/datos").body()
        assertEquals(listOf("Yanelis", "Carla"), info.kinds.single().therapists)
        val tok = Reservas(server).token("spa-armonia", System.currentTimeMillis() - 10_000)

        // Dos personas a las 11 (una con cada terapeuta); la tercera ya no cabe.
        val a = c.postJson("/v1/reservas/spa-armonia", req(listOf(p), tomorrowAt(11), "8496219017", "Yanelis R.", tok, BookingKind.SPA, therapist = "Yanelis"))
        assertEquals(HttpStatusCode.OK, a.status, a.bodyAsText())
        val ba: PubBooking = a.body()
        assertEquals(BookingStatus.NEW, ba.status)
        assertEquals("Yanelis", ba.therapist)
        val bb: PubBooking = c.postJson("/v1/reservas/spa-armonia", req(listOf(p), tomorrowAt(11), "8496219018", "Ana", tok, BookingKind.SPA), ip = "10.0.0.7").body()
        assertEquals("Carla", bb.therapist)
        assertEquals(HttpStatusCode.UnprocessableEntity,
            c.postJson("/v1/reservas/spa-armonia", req(listOf(p), tomorrowAt(11, 30), "8496219019", "Rosa", tok, BookingKind.SPA), ip = "10.0.0.8").status)
        val slots: List<PubSlot> = c.get("/v1/reservas/spa-armonia/horas?tipo=SPA&dia=${tomorrow()}&servicios=$p").body()
        assertTrue(slots.first { it.startAt == tomorrowAt(11) }.free.not())
        assertTrue(slots.first { it.startAt == tomorrowAt(12) }.free)
        // Las citas quedan en la agenda, pendientes de confirmar.
        val appt = repo.db.agendaQueries.byId(repo.bookingByCode(ba.code)!!.appointmentId!!).executeAsOne()
        assertEquals("Yanelis", appt.therapist)
        assertEquals(com.vitrinapos.data.AppointmentStatus.PENDING, appt.status)
        // El negocio la confirma desde la app; si el cliente la cancela, la cita también se cancela.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SetBookingStatus(repo.bookingByCode(ba.code)!!.id, BookingStatus.CONFIRMED)).status)
        assertEquals(com.vitrinapos.data.AppointmentStatus.CONFIRMED, repo.db.agendaQueries.byId(appt.id).executeAsOne().status)
        c.postJson("/v1/reservas/spa-armonia/r/${ba.code}/cancelar?k=${ba.secret}", "")
        assertEquals(com.vitrinapos.data.AppointmentStatus.CANCELLED, repo.db.agendaQueries.byId(appt.id).executeAsOne().status)
        assertNotNull(repo.bookingByCode(bb.code))
    }

    /**
     * Masajes (92): la página no ofrece las horas bloqueadas en la agenda ni a quien está de vacaciones (un permiso aprobado en
     * Recursos Humanos): la nube cuenta con la misma función que la agenda.
     */
    @Test
    fun masajesSinHorasBloqueadasNiVacaciones() = testApplication {
        val c = api()
        val s = c.business("spa2@armonia.com", "Spa Armonía", "SPA")
        val repo = server.tenants.repo(s.biz)
        // Yanelis está unida a su ficha de empleado (77) y tiene un permiso aprobado mañana; Carla tiene de 2 a 4 bloqueado.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(everyDay + mapOf(
            "bookingSlug" to "spa-armonia", "spaOpen" to "09:00", "spaClose" to "19:00", "spaBuffer" to "0",
            "spaTherapists" to "Yanelis:30:::u77;Carla:30", "spaRooms" to "Cabina 1,Cabina 2",
        ))).status)
        val p = c.op(s, Op.SaveProduct(com.vitrinapos.data.ProductDraft(null, "Masaje relajante 60 min", "", null, null, 0, 180_000, 0.0, 0.0, "servicio",
            true, false, null, "", isService = true, bookSpa = true), "")).body<ApiResponse>().result.jsonPrimitive.long
        repo.db.payrollQueries.leaveInsert(77, tomorrow(), tomorrow(), 1, "Nota privada", System.currentTimeMillis(), com.vitrinapos.data.Hr.VACATION,
            com.vitrinapos.data.Hr.APPROVED, 0, "Ana", "Ana", System.currentTimeMillis())
        val block = c.op(s, Op.SaveSpaBlock("Carla", tomorrowAt(14), tomorrowAt(16), "Médico"))
        assertEquals(HttpStatusCode.OK, block.status, block.bodyAsText())
        suspend fun free(con: String): Map<Int, Boolean> = c.get("/v1/reservas/spa-armonia/horas?tipo=SPA&dia=${tomorrow()}&servicios=$p&con=$con")
            .body<List<PubSlot>>().associate { Time.local(it.startAt).hour * 60 + Time.local(it.startAt).minute to it.free }
        // Con Yanelis: nada ese día. Con Carla: todo menos de 1:30 a 3:30 (la cita de 60 min se cruzaría con lo bloqueado).
        assertTrue(free("Yanelis").values.none { it })
        val carla = free("Carla")
        assertTrue(carla[13 * 60]!!); assertFalse(carla[13 * 60 + 30]!!); assertFalse(carla[15 * 60 + 30]!!); assertTrue(carla[16 * 60]!!)
        // Sin elegir: a las 2 tampoco hay nadie (Yanelis de vacaciones y Carla bloqueada); a las 11 sí (Carla).
        val any = free("")
        assertFalse(any[14 * 60]!!); assertTrue(any[11 * 60]!!)
        val tok = Reservas(server).token("spa-armonia", System.currentTimeMillis() - 10_000)
        assertEquals(HttpStatusCode.UnprocessableEntity,
            c.postJson("/v1/reservas/spa-armonia", req(listOf(p), tomorrowAt(14), "8496219020", "Rosa", tok, BookingKind.SPA), ip = "10.0.0.9").status)
        val ok: PubBooking = c.postJson("/v1/reservas/spa-armonia", req(listOf(p), tomorrowAt(11), "8496219021", "Ana", tok, BookingKind.SPA), ip = "10.0.0.10").body()
        assertEquals("Carla", ok.therapist)
        // Se quita lo bloqueado y a las 2 vuelve a haber.
        val id = block.body<ApiResponse>().result.jsonPrimitive.long
        assertEquals(HttpStatusCode.OK, c.op(s, Op.RemoveSpaBlock(id)).status)
        assertTrue(free("Carla")[14 * 60]!!)
    }

    /** Un equipo de antes (1.111.1) que guarda los terapeutas por la nube no les quita su ficha de empleado; uno nuevo sí puede. */
    @Test
    fun masajesUnEquipoDeAntesNoQuitaLaFicha() = testApplication {
        val c = api()
        val s = c.business("spa3@armonia.com", "Spa Armonía", "SPA")
        val repo = server.tenants.repo(s.biz)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("spaTherapists" to "Yanelis:30:::u77;Carla:30"))).status)
        // El de antes cambia la comisión de Yanelis: manda la lista sin ":u77".
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("spaTherapists" to "Yanelis:35;Carla:30"))).status)
        assertEquals("Yanelis:35:::u77;Carla:30", repo.currentSettings().spaTherapists)
        // Uno nuevo que se la quita a propósito (marca "u" sin número): se quita.
        val nuevo = com.vitrinapos.data.Therapists.markUnlinked(repo.currentSettings().spaTherapists, "Yanelis:35;Carla:30")
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("spaTherapists" to nuevo))).status)
        assertEquals("Yanelis:35;Carla:30", repo.currentSettings().spaTherapists)
    }

    /** Un negocio con lavadero y masajes: dos páginas, cada una con lo suyo y sin ver lo del otro. */
    @Test
    fun lavaderoYMasajesSeparados() = testApplication {
        val c = api()
        val s = c.business("bladi@tech.com", "Bladitech", "CARWASH")
        val repo = server.tenants.repo(s.biz)
        repo.seedWashServices()
        // Masajes encendido también (su plan los trae: Lavadero Pro + spa en la prueba).
        server.control.addExtraModule(s.biz, Modules.SPA, 0)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(everyDay + mapOf("modSpa" to "true", "bookingSlug" to "bladitech",
            "spaTherapists" to "Bladimir Rodríguez:30;José Reyes:30"))).status)
        fun svc(name: String, price: Long, spa: Boolean? = null) = com.vitrinapos.data.ProductDraft(null, name, "", null, null, 0, price, 0.0, 0.0, "servicio",
            true, false, null, "", isService = true, bookSpa = spa)
        val masaje = c.op(s, Op.SaveProduct(svc("Masaje relajante", 180_000, true), "")).body<ApiResponse>().result.jsonPrimitive.long
        c.op(s, Op.SaveProduct(svc("Lavado de KIA K5", 90_000), ""))
        c.op(s, Op.SaveProduct(svc("Revisión Sistema de Cámaras", 250_000), ""))

        // La página del lavadero (el enlace de antes): solo lavados, con su nombre, su color y su horario.
        val wash: PubInfo = c.get("/v1/reservas/bladitech/datos").body()
        assertEquals(BookingKind.WASH, wash.kind)
        assertEquals(listOf(BookingKind.WASH), wash.kinds.map { it.kind })
        assertEquals("azul", wash.color)
        assertTrue(wash.kinds.single().services.none { it.name == "Masaje relajante" })
        // La de masajes: su propio enlace (sale solo al separar), solo lo marcado; nada del lavadero ni del taller.
        val spa: PubInfo = c.get("/v1/reservas/bladitech-spa/datos").body()
        assertEquals(BookingKind.SPA, spa.kind)
        assertEquals(listOf("Masaje relajante"), spa.kinds.single().services.map { it.name })
        assertEquals("rosa", spa.color)
        assertEquals(listOf("Bladimir Rodríguez", "José Reyes"), spa.kinds.single().therapists)
        assertEquals(HttpStatusCode.OK, c.get("/bladitech-spa") { header("Host", "reservas.facturaprord.online") }.status)

        // Cada página con su nombre y su horario.
        val spaConf = com.vitrinapos.data.Bookings.conf(repo.currentSettings(), BookingKind.SPA)
        val washConf = com.vitrinapos.data.Bookings.conf(repo.currentSettings(), BookingKind.WASH)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf(
            "bookingSpa" to com.vitrinapos.data.Bookings.encode(spaConf.copy(name = "Bladi Spa", open = "10:00", close = "20:00", days = "2,3,4,5,6,7", color = "morado")),
            "bookingWash" to com.vitrinapos.data.Bookings.encode(washConf.copy(name = "Bladi Car Wash", days = "1,2,3,4,5,6")),
        ))).status)
        val spa2: PubInfo = c.get("/v1/reservas/bladitech-spa/datos").body()
        val wash2: PubInfo = c.get("/v1/reservas/bladitech/datos").body()
        assertEquals("Bladi Spa", spa2.name); assertEquals("Bladi Car Wash", wash2.name)
        assertTrue(spa2.hours.startsWith("Mar a Dom") && "10" in spa2.hours, spa2.hours)
        assertTrue(wash2.hours.startsWith("Lun a Sáb"), wash2.hours)
        assertEquals("morado", spa2.color)

        // Desde la página de masajes no se puede reservar un lavado (ni pedir sus horas).
        val tokSpa = Reservas(server).token("bladitech-spa", System.currentTimeMillis() - 10_000)
        val lavado = repo.bookableServices(BookingKind.WASH).first().id
        val bad = c.postJson("/v1/reservas/bladitech-spa", req(listOf(lavado), tomorrowAt(15), "8095550101", token = tokSpa, kind = BookingKind.WASH))
        assertEquals(HttpStatusCode.BadRequest, bad.status)
        assertEquals(HttpStatusCode.BadRequest, c.get("/v1/reservas/bladitech-spa/horas?tipo=WASH&dia=${tomorrow()}").status)
        // Un servicio que no está marcado tampoco entra por la de masajes.
        val kia = repo.db.productQueries.selectActive().executeAsList().first { it.name == "Lavado de KIA K5" }.id
        assertEquals(HttpStatusCode.UnprocessableEntity,
            c.postJson("/v1/reservas/bladitech-spa", req(listOf(kia), tomorrowAt(15), "8095550102", token = tokSpa, kind = BookingKind.SPA), ip = "10.0.1.2").status)
        // El masaje sí, a una hora de su horario (de 10 a 8), y su enlace se ve con lo de masajes.
        val day = (1..7).map { Time.addDays(Time.startOfDay(), it) }.first { Time.local(it).date.dayOfWeek.ordinal != 0 }
        val ok = c.postJson("/v1/reservas/bladitech-spa", req(listOf(masaje), day + 15 * 3_600_000L, "8095550103", token = tokSpa, kind = BookingKind.SPA), ip = "10.0.1.3")
        assertEquals(HttpStatusCode.OK, ok.status, ok.bodyAsText())
        val b: PubBooking = ok.body()
        assertEquals("Bladi Spa", b.business); assertEquals("bladitech-spa", b.slug)
        // El enlace de la reserva funciona con los dos enlaces del negocio (los que ya se mandaron siguen sirviendo).
        val viaOld: PubBooking = c.get("/v1/reservas/bladitech/r/${b.code}?k=${b.secret}").body()
        assertEquals(b.code, viaOld.code); assertEquals("Bladi Spa", viaOld.business); assertEquals("bladitech-spa", viaOld.slug)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/reservas/bladitech/r/${b.code}/cancelar?k=${b.secret}", "").status)

        // Masajes apagada: su página deja de recibir; la del lavadero sigue.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("bookingSpa" to com.vitrinapos.data.Bookings.encode(spaConf.copy(on = false))))).status)
        assertEquals(HttpStatusCode.Gone, c.get("/v1/reservas/bladitech-spa/datos").status)
        assertEquals(HttpStatusCode.OK, c.get("/v1/reservas/bladitech/datos").status)
    }

    /**
     * La pantalla de turnos (TV), el seguimiento del ticket y el carnet del socio van con el enlace de la página del lavadero;
     * los enlaces de antes (con el enlace del negocio, ya impresos o puestos en la TV) siguen abriendo lo mismo.
     */
    @Test
    fun lasCosasDelLavaderoConElEnlaceDeSuPagina() = testApplication {
        val c = api()
        val s = c.business("tv@bladi.com", "Bladitech", "CARWASH")
        val repo = server.tenants.repo(s.biz)
        repo.seedWashServices()
        server.control.addExtraModule(s.biz, Modules.SPA, 0)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(everyDay + mapOf("modSpa" to "true", "bookingSlug" to "bladitech",
            "washScreenKey" to "clave-de-la-tele-2026"))).status)
        // La página del lavadero cambia su enlace y su nombre; el del negocio ("bladitech") se queda.
        val wash = com.vitrinapos.data.Bookings.conf(repo.currentSettings(), BookingKind.WASH)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("bookingWash" to
            com.vitrinapos.data.Bookings.encode(wash.copy(slug = "bladi-car-wash", name = "Bladi Car Wash"))))).status)
        val st = repo.currentSettings()
        assertEquals("bladi-car-wash", com.vitrinapos.data.Bookings.washSlug(st))
        assertEquals("bladitech", st.bookingSlug)
        assertEquals(s.biz, server.control.bookingBusiness("bladi-car-wash"))
        assertEquals(s.biz, server.control.bookingBusiness("bladitech"))

        // Un turno en la cola y un socio con su carnet.
        val completo = repo.bookableServices(BookingKind.WASH).first { it.name == "Lavado completo" }
        val price = com.vitrinapos.data.WashPrices.parse(completo.washPrices)!!.priceFor(VehicleType.CARRO, completo.price)
        val ticket = repo.washById(repo.saveWashTicket(null, "A123456", VehicleType.CARRO, "", "", null, "María", "",
            listOf(com.vitrinapos.data.WashItem(completo.id, completo.name, price, 20))))!!
        val now0 = System.currentTimeMillis()
        repo.db.washMemberQueries.insert(1, "Carlos Gómez", "8095550111", 1, "Club Oro", 1, "L554433", 4, now0 + 10L * 86_400_000L, null, now0, now0)
        repo.db.washMemberQueries.setCard("S-7K3P", "clave-del-socio-1", now0, repo.db.washMemberQueries.lastId().executeAsOne())

        for (slug in listOf("bladi-car-wash", "bladitech")) {
            // TV: lo mismo con los dos enlaces, con el nombre de la página del lavadero.
            val tv: PubScreen = c.get("/v1/reservas/$slug/pantalla?k=clave-de-la-tele-2026").body()
            assertEquals("Bladi Car Wash", tv.name, slug)
            assertEquals(listOf(com.vitrinapos.data.Washes.turn(ticket.number)), tv.next.map { it.turn }, slug)
            assertEquals(HttpStatusCode.NotFound, c.get("/v1/reservas/$slug/pantalla?k=mala").status)
            assertEquals(HttpStatusCode.OK, c.get("/$slug/pantalla?k=clave-de-la-tele-2026") { header("Host", "reservas.facturaprord.online") }.status)
            // Seguimiento del ticket.
            val tk: PubTicket = c.get("/v1/reservas/$slug/t/${ticket.code}").body()
            assertEquals(com.vitrinapos.data.Washes.turn(ticket.number), tk.turn, slug)
            assertEquals("Bladi Car Wash", tk.business, slug)
            assertEquals(HttpStatusCode.OK, c.get("/reservas/$slug/t/${ticket.code}").status)
            // Carnet del socio: su QR lleva siempre el enlace de la página del lavadero.
            val card: PubCard = c.get("/v1/reservas/$slug/s/S-7K3P?k=clave-del-socio-1").body()
            assertEquals("Club Oro", card.plan, slug)
            assertEquals("Bladi Car Wash", card.business, slug)
            val qr = c.get("/v1/reservas/$slug/s/S-7K3P/qr.svg?k=clave-del-socio-1").bodyAsText()
            assertEquals(Reservas.qrSvg("https://localhost/reservas/bladi-car-wash/s/S-7K3P?k=clave-del-socio-1"), qr, slug)
            assertEquals(HttpStatusCode.NotFound, c.get("/v1/reservas/$slug/s/S-7K3P?k=mala").status)
        }
        // Un enlace que no es del negocio, no.
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/reservas/otro-lavado/t/${ticket.code}").status)
    }

    /** Los enlaces de las páginas son únicos: ni entre negocios ni entre el lavadero y masajes del mismo negocio. */
    @Test
    fun enlacesUnicos() = testApplication {
        val c = api()
        val a = c.business("a@lavado.com", "Lavado A", "CARWASH")
        server.control.addExtraModule(a.biz, Modules.SPA, 0)
        assertEquals(HttpStatusCode.OK, c.op(a, Op.SaveSettings(everyDay + mapOf("modSpa" to "true", "bookingSlug" to "lavado-a"))).status)
        val b = c.business("b@lavado.com", "Lavado B", "CARWASH")
        val repoB = server.tenants.repo(b.biz)
        val confB = com.vitrinapos.data.Bookings.conf(repoB.currentSettings(), BookingKind.WASH)
        // El enlace de masajes del otro negocio (aunque solo salió al separar) no se puede usar.
        assertEquals(BookingKind.SPA, com.vitrinapos.data.Bookings.kindOfSlug(server.tenants.repo(a.biz).currentSettings(), "lavado-a-spa"))
        assertEquals(HttpStatusCode.Conflict, c.op(b, Op.SaveSettings(mapOf("bookingWash" to com.vitrinapos.data.Bookings.encode(confB.copy(on = true, slug = "lavado-a-spa"))))).status)
        assertEquals(HttpStatusCode.UnprocessableEntity, c.op(b, Op.SaveSettings(mapOf("bookingWash" to com.vitrinapos.data.Bookings.encode(confB.copy(on = true, slug = "ab"))))).status)
        // El mismo enlace para las dos páginas del negocio, tampoco.
        val repoA = server.tenants.repo(a.biz)
        val spaA = com.vitrinapos.data.Bookings.conf(repoA.currentSettings(), BookingKind.SPA)
        assertEquals(HttpStatusCode.UnprocessableEntity, c.op(a, Op.SaveSettings(mapOf("bookingSpa" to com.vitrinapos.data.Bookings.encode(spaA.copy(slug = "lavado-a"))))).status)
        // Uno libre, sí; y el viejo se suelta.
        assertEquals(HttpStatusCode.OK, c.op(a, Op.SaveSettings(mapOf("bookingSpa" to com.vitrinapos.data.Bookings.encode(spaA.copy(slug = "spa-a"))))).status)
        assertEquals(a.biz, server.control.bookingBusiness("spa-a"))
        assertNull(server.control.bookingBusiness("lavado-a-spa"))
        assertEquals(a.biz, server.control.bookingBusiness("lavado-a"))
        // Si el enlace que le tocaría a masajes al separar ya es de otro negocio, se le pone otro libre (y se guarda).
        val cc = c.business("c@spa.com", "Centro C", "CARWASH")
        assertEquals(HttpStatusCode.OK, c.op(cc, Op.SaveSettings(everyDay + mapOf("bookingSlug" to "centro-c"))).status)
        assertEquals(HttpStatusCode.OK, c.op(b, Op.SaveSettings(mapOf("bookingWash" to com.vitrinapos.data.Bookings.encode(confB.copy(on = true, slug = "centro-c-spa"))))).status)
        server.control.addExtraModule(cc.biz, Modules.SPA, 0)
        assertEquals(HttpStatusCode.OK, c.op(cc, Op.SaveSettings(mapOf("modSpa" to "true"))).status)
        val spaC = com.vitrinapos.data.Bookings.conf(server.tenants.repo(cc.biz).currentSettings(), BookingKind.SPA).slug
        assertEquals("centro-c-spa-2", spaC)
        assertEquals(cc.biz, server.control.bookingBusiness("centro-c-spa-2"))
        assertEquals(b.biz, server.control.bookingBusiness("centro-c-spa"))
    }

    /** Protección y "Cómo llegar" de cada página: el límite por teléfono cuenta solo las reservas de esa página. */
    @Test
    fun proteccionYMapsPorPagina() = testApplication {
        val c = api()
        val s = c.business("maps@tech.com", "Bladitech", "CARWASH")
        val repo = server.tenants.repo(s.biz)
        repo.seedWashServices()
        server.control.addExtraModule(s.biz, Modules.SPA, 0)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(everyDay + mapOf("modSpa" to "true", "bookingSlug" to "bladitech", "bookingPerPhone" to "2",
            "bookingMapsUrl" to "https://maps.app.goo.gl/local-1", "spaTherapists" to "Bladimir Rodríguez:30;José Reyes:30"))).status)
        val masaje = c.op(s, Op.SaveProduct(com.vitrinapos.data.ProductDraft(null, "Masaje relajante", "", null, null, 0, 180_000, 0.0, 0.0, "servicio",
            true, false, null, "", isService = true, bookSpa = true), "")).body<ApiResponse>().result.jsonPrimitive.long
        // Al actualizar (nada guardado en las páginas): las dos muestran el enlace del negocio.
        assertEquals("https://maps.app.goo.gl/local-1", c.get("/v1/reservas/bladitech/datos").body<PubInfo>().maps)
        assertEquals("https://maps.app.goo.gl/local-1", c.get("/v1/reservas/bladitech-spa/datos").body<PubInfo>().maps)

        // Masajes en otro local, con 1 reserva por teléfono; el lavadero borra su enlace.
        val B = com.vitrinapos.data.Bookings
        val st = repo.currentSettings()
        val spaConf = B.conf(st, BookingKind.SPA).copy(perPhone = 1, mapsUrl = "https://maps.app.goo.gl/spa-local-2", deposit = false, confirm = false)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("bookingSpa" to B.encode(spaConf),
            "bookingWash" to B.encode(B.conf(st, BookingKind.WASH).copy(mapsUrl = "", deposit = false, confirm = false))))).status)
        assertEquals("", c.get("/v1/reservas/bladitech/datos").body<PubInfo>().maps)
        assertEquals("https://maps.app.goo.gl/spa-local-2", c.get("/v1/reservas/bladitech-spa/datos").body<PubInfo>().maps)

        // El mismo teléfono: 1 en masajes (la suya) y 2 en el lavadero (la del negocio), contadas aparte.
        val tokSpa = Reservas(server).token("bladitech-spa", System.currentTimeMillis() - 10_000)
        val tokWash = Reservas(server).token("bladitech", System.currentTimeMillis() - 10_000)
        val lavado = repo.bookableServices(BookingKind.WASH).first().id
        val phone = "8095550177"
        val spa1 = c.postJson("/v1/reservas/bladitech-spa", req(listOf(masaje), tomorrowAt(10), phone, token = tokSpa, kind = BookingKind.SPA), ip = "10.0.3.1")
        assertEquals(HttpStatusCode.OK, spa1.status, spa1.bodyAsText())
        val spa2 = c.postJson("/v1/reservas/bladitech-spa", req(listOf(masaje), tomorrowAt(13), phone, token = tokSpa, kind = BookingKind.SPA), ip = "10.0.3.2")
        assertEquals(HttpStatusCode.UnprocessableEntity, spa2.status); assertTrue("Ya tienes 1 reserva ese día" in spa2.bodyAsText(), spa2.bodyAsText())
        for ((i, h) in listOf(9, 11).withIndex()) {
            val w = c.postJson("/v1/reservas/bladitech", req(listOf(lavado), tomorrowAt(h), phone, token = tokWash), ip = "10.0.3.${3 + i}")
            assertEquals(HttpStatusCode.OK, w.status, w.bodyAsText())
        }
        val w3 = c.postJson("/v1/reservas/bladitech", req(listOf(lavado), tomorrowAt(15), phone, token = tokWash), ip = "10.0.3.9")
        assertEquals(HttpStatusCode.UnprocessableEntity, w3.status); assertTrue("Ya tienes 2 reservas" in w3.bodyAsText(), w3.bodyAsText())

        // Un equipo de antes guarda la página de masajes (sin conocer perPhone ni mapsUrl): no se borran.
        val viejo = B.encode(B.conf(repo.currentSettings(), BookingKind.SPA).copy(name = "Bladi Spa"))
            .replace(Regex(",\"perPhone\":\\d+"), "").replace(Regex(",\"mapsUrl\":(null|\"[^\"]*\")"), "")
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("bookingSpa" to viejo))).status)
        val info: PubInfo = c.get("/v1/reservas/bladitech-spa/datos").body()
        assertEquals("Bladi Spa", info.name); assertEquals("https://maps.app.goo.gl/spa-local-2", info.maps)
        assertEquals(1, B.perPhone(repo.currentSettings(), BookingKind.SPA))
    }
}
