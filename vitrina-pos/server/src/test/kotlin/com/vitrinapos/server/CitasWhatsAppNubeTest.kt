package com.vitrinapos.server

import com.vitrinapos.data.ApptReminders
import com.vitrinapos.data.AppointmentStatus
import com.vitrinapos.data.Op
import com.vitrinapos.data.Time
import com.vitrinapos.data.WhatsAppAuto
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.OpRequest
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.net.TokenRequest
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.net.UserLoginRequest
import com.vitrinapos.net.UserTokenResponse
import com.vitrinapos.net.WaAccountReq
import com.vitrinapos.net.WaApptReply
import com.vitrinapos.net.WaStatus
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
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

/**
 * Masajes: el recordatorio automático de la cita por WhatsApp (con un Meta de mentira en [WhatsAppCloud.http]): las dos
 * plantillas nuevas (con sus botones), que cada recordatorio salga una sola vez (aunque se revise otra vez o se reinicie), solo
 * a quien aceptó y no dijo BAJA, nunca para una cita cancelada; las respuestas "Sí, confirmo" y "Necesito cambiarla" por el
 * webhook; "Cita agendada" al agendar; cómo van en la lista "Mañana"; y la fila cuando Meta está ocupado.
 */
class CitasWhatsAppNubeTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer

    private val token = "EAAGm0PX4ZCpsBAKZBZCtokenDePruebaMuySecreto1234567890"
    private val secret = "secreto-de-la-app-123"

    /** Lo que se le pidió a Meta (método, dirección, cuerpo). */
    private val calls = mutableListOf<List<String?>>()
    private var meta: (String, String, String?) -> Pair<Int, String> = { _, _, _ -> 200 to "{}" }

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        server.whatsapp.http = { m, u, b, _ -> synchronized(calls) { calls += listOf(m, u, b) }; meta(m, u, b) }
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

    private suspend fun HttpClient.business(email: String): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Ana", "Spa Armonía", "SPA", "1234", "Caja 1", "Windows")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)

    /** Meta de mentira: el número existe, los mensajes salen con su wamid, las plantillas se crean y están aprobadas. */
    /** Cada mensaje con su wamid (como Meta, nunca se repite en la prueba). */
    private var n = 0

    private fun metaOk() {
        meta = { m, u, _ ->
            when {
                m == "GET" && "fields=display_phone_number" in u -> 200 to """{"display_phone_number":"+1 809-555-0100","verified_name":"Spa Armonía","id":"109876543210"}"""
                m == "POST" && u.endsWith("/messages") -> { n++; 200 to """{"messaging_product":"whatsapp","messages":[{"id":"wamid.CITA$n"}]}""" }
                m == "POST" && u.endsWith("/message_templates") -> 200 to """{"id":"55","status":"PENDING","category":"UTILITY"}"""
                m == "GET" && "/message_templates" in u -> 200 to """{"data":[""" + WhatsAppAuto.Tpl.entries.joinToString(",") { """{"name":"${it.metaName}","status":"APPROVED","language":"es","id":"1"}""" } + "]}"
                else -> 404 to """{"error":{"message":"no","code":100}}"""
            }
        }
    }

    /** La hora (del negocio) de un día relativo a hoy. */
    private fun at(days: Int, h: Int, min: Int = 0): Long = Time.addDays(Time.startOfDay(), days) + h * 3_600_000L + min * 60_000L

    /** Un spa con WhatsApp automático conectado, Laura (que aceptó avisos) y su cita de mañana a las 10:00 a. m. con Ana. */
    private suspend fun HttpClient.setup(email: String, optIn: Boolean = true, approve: Boolean = true): Triple<Session, com.vitrinapos.data.Repository, Long> {
        val s = business(email)
        val repo = server.tenants.repo(s.biz)
        server.control.addExtraModule(s.biz, Modules.SPA, 0)
        repo.applyLocal(Op.SaveSettings(mapOf("modSpa" to "true", "spaOpen" to "08:00", "spaClose" to "20:00", "spaTherapists" to "Ana:30;Carlos:30")))
        // Los recordatorios vienen apagados: el negocio los enciende.
        repo.applyLocal(Op.SaveSettings(mapOf(ApptReminders.SETTING to ApptReminders.encode(ApptReminders.Config(on = true)))))
        val laura = repo.applyLocal(Op.SaveClient(null, "Laura Méndez", "809-555-0142", "", "", "", "", waOptIn = optIn)).toString().toLong()
        val id = repo.applyLocal(Op.SaveAppointment(null, laura, "Laura Méndez", "809-555-0142", null, "Relajante 60 min", null, "Ana", "Cabina 2", at(1, 10), 60))
            .toString().toLong()
        val r = postJson("/v1/whatsapp/cuenta", WaAccountReq("109876543210", "201234567890123", token, secret), s.token, s.user)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        if (approve) {
            val p = repo.waConfNow()
            repo.applyLocal(Op.SaveSettings(mapOf(WhatsAppAuto.SETTING to WhatsAppAuto.encode(p.copy(templates = WhatsAppAuto.Tpl.entries.associate {
                it.key to WhatsAppAuto.TplState(true, WhatsAppAuto.APPROVED) })))))
        }
        return Triple(s, repo, id)
    }

    private fun sentMessages(): List<JsonObject> = synchronized(calls) { calls.filter { it[0] == "POST" && it[1]!!.endsWith("/109876543210/messages") }.map { Json.parseToJsonElement(it[2]!!).jsonObject } }
    private fun templates(name: String) = sentMessages().filter { it["template"]?.jsonObject?.get("name")?.jsonPrimitive?.content == name }

    private suspend fun HttpClient.hook(s: Session, body: String): HttpResponse = post("/v1/whatsapp/webhook/${s.biz}") {
        contentType(ContentType.Application.Json); setBody(body); header("X-Hub-Signature-256", "sha256=" + WhatsAppCloud.hmac256(secret, body.toByteArray()))
    }

    private fun button(from: String, text: String, payload: String?, context: String? = null) =
        """{"entry":[{"changes":[{"field":"messages","value":{"messages":[{"from":"$from","id":"wamid.IN${Secure.digits(6)}","timestamp":"${System.currentTimeMillis() / 1000}",""" +
            (context?.let { """"context":{"from":"18095550100","id":"$it"},""" } ?: "") +
            """"type":"button","button":{"text":"$text"${payload?.let { ""","payload":"$it"""" } ?: ""}}}]}}]}]}"""

    @Test
    fun lasPlantillasNuevasConSusBotones() = testApplication {
        val c = api()
        metaOk()
        val (s, repo, _) = c.setup("plantillas@spa.com", approve = false)
        // Con masajes: "Crear las plantillas" crea también las dos de las citas (UTILIDAD, español), la del recordatorio con dos botones.
        calls.clear()
        val made: WaStatus = c.postJson("/v1/whatsapp/plantillas/crear", "{}", s.token, s.user).body()
        val creates = calls.filter { it[0] == "POST" && it[1]!!.endsWith("/message_templates") }.map { Json.parseToJsonElement(it[2]!!).jsonObject }
        // Solo las que le aplican (la regla única): un spa no recibe en su Meta las de cuotas, recibo, resumen ni "Equipo listo".
        assertEquals(setOf("vitrina_recordatorio_cita", "vitrina_cita_agendada"), creates.map { it["name"]!!.jsonPrimitive.content }.toSet())
        val cita = creates.single { it["name"]!!.jsonPrimitive.content == "vitrina_recordatorio_cita" }
        assertEquals("UTILITY", cita["category"]!!.jsonPrimitive.content); assertEquals("es", cita["language"]!!.jsonPrimitive.content)
        val comps = cita["components"]!!.jsonArray.map { it.jsonObject }
        assertTrue("¿Nos confirmas?" in comps[0]["text"]!!.jsonPrimitive.content)
        assertEquals(5, comps[0]["example"]!!.jsonObject["body_text"]!!.jsonArray[0].jsonArray.size)
        val buttons = comps.single { it["type"]!!.jsonPrimitive.content == "BUTTONS" }["buttons"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("Sí, confirmo", "Necesito cambiarla"), buttons.map { it["text"]!!.jsonPrimitive.content })
        assertTrue(buttons.all { it["type"]!!.jsonPrimitive.content == "QUICK_REPLY" })
        val agendada = creates.single { it["name"]!!.jsonPrimitive.content == "vitrina_cita_agendada" }
        assertEquals(1, agendada["components"]!!.jsonArray.size, "sin botones")
        // "Ver cómo van": salen aprobadas (y encendidas) en la pantalla.
        assertTrue(made.templates.first { it.key == "cita" }.let { it.on && it.status == WhatsAppAuto.APPROVED }, made.templates.toString())
        assertTrue(made.templates.any { it.key == "agendada" })
        assertTrue(WhatsAppAuto.ready(repo.waConfNow(), WhatsAppAuto.Tpl.APPT_REMINDER))
    }

    @Test
    fun saleUnaSolaVezPorCitaYPorTipo() = testApplication {
        val c = api()
        metaOk()
        val (s, repo, id) = c.setup("una-vez@spa.com")
        // Antes de las 6:00 p. m. de hoy no le toca nada.
        assertEquals(0, server.citas.runOne(s.biz, repo, at(0, 17, 50)))
        // A las 6:10 p. m.: el recordatorio de un día antes, con sus variables y lo que lleva cada botón.
        assertEquals(1, server.citas.runOne(s.biz, repo, at(0, 18, 10)))
        val m = templates("vitrina_recordatorio_cita").single()
        assertEquals("18095550142", m["to"]!!.jsonPrimitive.content)
        val comps = m["template"]!!.jsonObject["components"]!!.jsonArray.map { it.jsonObject }
        val params = comps[0]["parameters"]!!.jsonArray.map { it.jsonObject["text"]!!.jsonPrimitive.content }
        assertEquals("Laura", params[0]); assertEquals("Spa Armonía", params[1])
        assertTrue(params[2].startsWith("mañana ") && params[2].endsWith("10:00 a. m."), params[2])
        assertEquals("Relajante 60 min con Ana", params[3]); assertEquals("Te esperamos.", params[4], "sin enlace de Maps")
        val payloads = comps.drop(1).map { it["parameters"]!!.jsonArray[0].jsonObject["payload"]!!.jsonPrimitive.content }
        assertEquals(ApptReminders.payloads(id), payloads)
        assertNotNull(repo.db.agendaQueries.byId(id).executeAsOne().remindedAt, "queda avisada en todos los equipos")
        // Otra revisión (o el servidor que se reinicia): no se repite.
        assertEquals(0, server.citas.runOne(s.biz, repo, at(0, 18, 25)))
        assertEquals(0, CitasWhatsApp(server).runOne(s.biz, repo, at(0, 19, 40)))
        assertEquals(1, templates("vitrina_recordatorio_cita").size)
        // El mismo día, 2 horas antes: el segundo (una vez).
        assertEquals(0, server.citas.runOne(s.biz, repo, at(1, 7, 50)))
        assertEquals(1, server.citas.runOne(s.biz, repo, at(1, 8, 5)))
        assertEquals(0, server.citas.runOne(s.biz, repo, at(1, 8, 20)))
        assertEquals(2, templates("vitrina_recordatorio_cita").size)
        assertTrue(templates("vitrina_recordatorio_cita").last()["template"]!!.jsonObject["components"]!!.jsonArray[0].jsonObject["parameters"]!!.jsonArray[2]
            .jsonObject["text"]!!.jsonPrimitive.content.startsWith("hoy, "))
        // Si la cita se mueve a pasado mañana, le vuelven a tocar.
        val a = repo.db.agendaQueries.byId(id).executeAsOne()
        repo.applyLocal(Op.SaveAppointment(id, a.clientId, a.clientName, a.phone, null, a.service, null, a.therapist, a.room, at(2, 11), 60))
        assertEquals(1, server.citas.runOne(s.biz, repo, at(1, 18, 5)))
        // La revisión de todos los negocios (cada 15 minutos) también llega a este.
        val n = templates("vitrina_recordatorio_cita").size
        assertEquals(0, server.citas.runAll(at(1, 18, 20)))
        assertEquals(n, templates("vitrina_recordatorio_cita").size)
    }

    @Test
    fun soloConPermisoSinBajaYNuncaCancelada() = testApplication {
        val c = api()
        metaOk()
        val (s, repo, id) = c.setup("permiso@spa.com", optIn = false)
        // Sin el permiso del cliente: nada (se manda a mano).
        assertEquals(0, server.citas.runOne(s.biz, repo, at(0, 18, 10)))
        assertTrue(sentMessages().isEmpty())
        // Una reserva de la página (sin ficha) con el teléfono de un cliente que aceptó: sí.
        repo.applyLocal(Op.SaveClient(null, "Pedro Rosario", "809-555-0177", "", "", "", "", waOptIn = true))
        val web = repo.applyLocal(Op.SaveAppointment(null, null, "Pedro Rosario", "8095550177", null, "Piedras calientes 90 min", null, "Carlos", "", at(1, 11), 90))
            .toString().toLong()
        assertEquals(1, server.citas.runOne(s.biz, repo, at(0, 18, 10)))
        assertEquals("18095550177", sentMessages().single()["to"]!!.jsonPrimitive.content)
        // Apagado en "Recordatorios de citas": nada.
        repo.applyLocal(Op.SaveSettings(mapOf(ApptReminders.SETTING to ApptReminders.encode(ApptReminders.Config(on = false)))))
        val other = repo.applyLocal(Op.SaveAppointment(null, null, "Pedro Rosario", "8095550177", null, "Facial 60 min", null, "Carlos", "", at(1, 15), 60)).toString().toLong()
        assertEquals(0, server.citas.runOne(s.biz, repo, at(1, 13, 5)))
        repo.applyLocal(Op.SaveSettings(mapOf(ApptReminders.SETTING to ApptReminders.encode(ApptReminders.Config(on = true)))))
        // Cancelada: nunca.
        repo.applyLocal(Op.SetAppointmentStatus(other, AppointmentStatus.CANCELLED))
        assertEquals(0, server.citas.runOne(s.biz, repo, at(1, 13, 5)))
        // "BAJA": deja de recibirlos.
        assertEquals(HttpStatusCode.OK, c.hook(s, """{"entry":[{"changes":[{"field":"messages","value":{"messages":[{"from":"18095550177","id":"wamid.IN1","timestamp":"1","type":"text","text":{"body":"BAJA"}}]}}]}]}""").status)
        server.background.drain()
        val n = sentMessages().size
        assertEquals(0, server.citas.runOne(s.biz, repo, at(1, 9, 5)), "el mismo día, ya sin permiso")
        assertEquals(n, sentMessages().size)
        assertNull(repo.db.agendaQueries.byId(id).executeAsOne().remindedAt)
        assertNotNull(repo.db.agendaQueries.byId(web).executeAsOne().remindedAt)
    }

    @Test
    fun lasRespuestasConfirmarYCambiar() = testApplication {
        val c = api()
        metaOk()
        val (s, repo, id) = c.setup("respuestas@spa.com")
        assertEquals(1, server.citas.runOne(s.biz, repo, at(0, 18, 10)))
        // "Sí, confirmo": la cita queda Confirmada, con la hora en que confirmó, y se le contesta.
        calls.clear()
        assertEquals(HttpStatusCode.OK, c.hook(s, button("18095550142", "Sí, confirmo", "cita-si:$id")).status)
        server.background.drain()
        val a = repo.db.agendaQueries.byId(id).executeAsOne()
        assertEquals(AppointmentStatus.CONFIRMED, a.status); assertNotNull(a.waConfirmedAt)
        val thanks = sentMessages().single()
        assertEquals("text", thanks["type"]!!.jsonPrimitive.content)
        assertTrue(thanks["text"]!!.jsonObject["body"]!!.jsonPrimitive.content.startsWith("¡Gracias, Laura! Te esperamos"), thanks.toString())
        assertTrue(repo.db.fiadoQueries.msgsAll().executeAsList().isEmpty(), "no va a Mensajes de clientes")
        // Ya confirmó: el mismo día no se le vuelve a preguntar.
        assertEquals(0, server.citas.runOne(s.biz, repo, at(1, 8, 5)))
        // "Necesito cambiarla" (sin lo que llevaba el botón: por su texto y el mensaje al que responde): el aviso de la agenda.
        calls.clear()
        assertEquals(HttpStatusCode.OK, c.hook(s, button("18095550142", "Necesito cambiarla", null, context = "wamid.CITA1")).status)
        server.background.drain()
        assertNotNull(repo.db.agendaQueries.byId(id).executeAsOne().waChangeAt)
        assertEquals(ApptReminders.CHANGE_REPLY, sentMessages().single()["text"]!!.jsonObject["body"]!!.jsonPrimitive.content)
        assertEquals(listOf(id), repo.db.agendaQueries.wantsChange(Time.startOfDay()).executeAsList().map { it.id })
        // Otro número no puede responder por esa cita.
        c.hook(s, button("18095559999", "Sí, confirmo", "cita-si:$id"))
        // Un equipo no puede decir que el cliente confirmó; sí quitar el aviso (✕).
        assertEquals(HttpStatusCode.Forbidden, c.op(s, Op.SetAppointmentWa(id, Op.SetAppointmentWa.CONFIRM, 1)).status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SetAppointmentWa(id, Op.SetAppointmentWa.CLEAR)).status)
        assertNull(repo.db.agendaQueries.byId(id).executeAsOne().waChangeAt)
        // Pide cambiarla otra vez y el negocio la mueve: el aviso se quita solo.
        c.hook(s, button("18095550142", "Necesito cambiarla", "cita-cambiar:$id"))
        assertNotNull(repo.db.agendaQueries.byId(id).executeAsOne().waChangeAt)
        val b = repo.db.agendaQueries.byId(id).executeAsOne()
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveAppointment(id, b.clientId, b.clientName, b.phone, null, b.service, null, b.therapist, b.room, at(1, 15), 60)).status)
        assertNull(repo.db.agendaQueries.byId(id).executeAsOne().waChangeAt)
        // Cómo van, para la lista "Mañana" (con el "leído" que avisa Meta).
        c.hook(s, """{"entry":[{"changes":[{"field":"messages","value":{"statuses":[{"id":"wamid.CITA1","status":"read","timestamp":"1","recipient_id":"18095550142"}]}}]}]}""")
        val r: WaApptReply = c.get("/v1/whatsapp/citas?desde=${at(1, 0)}&hasta=${at(2, 0)}") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.body()
        val first = r.sends.first { it.id == id && it.kind == ApptReminders.BEFORE }
        assertEquals("read", first.status)
    }

    @Test
    fun citaAgendadaYMetaOcupado() = testApplication {
        val c = api()
        metaOk()
        val (s, repo, first) = c.setup("agendada@spa.com")
        // (La cita de mañana no cuenta aquí: sus recordatorios dependen de la hora en que corra la prueba.)
        repo.applyLocal(Op.SetAppointmentStatus(first, AppointmentStatus.CANCELLED))
        // Apagado de entrada: al agendar no sale nada.
        val laura = repo.db.clientQueries.selectAll().executeAsList().single { it.name == "Laura Méndez" }
        val r0 = c.op(s, Op.SaveAppointment(null, laura.id, laura.name, laura.phone, null, "Facial 60 min", null, "Carlos", "", at(3, 9), 60))
        assertEquals(HttpStatusCode.OK, r0.status, r0.bodyAsText())
        server.background.drain()
        assertTrue(templates("vitrina_cita_agendada").isEmpty())
        // Encendido: sale enseguida al agendar desde un equipo (una vez).
        repo.applyLocal(Op.SaveSettings(mapOf(ApptReminders.SETTING to ApptReminders.encode(ApptReminders.Config(on = true, onBooking = true, bookingSince = System.currentTimeMillis())))))
        val r1 = c.op(s, Op.SaveAppointment(null, laura.id, laura.name, laura.phone, null, "Facial 60 min", null, "Carlos", "", at(4, 9), 60))
        val id1 = r1.body<ApiResponse>().result.jsonPrimitive.long
        server.background.drain()
        val sent = templates("vitrina_cita_agendada").single()
        assertEquals(1, sent["template"]!!.jsonObject["components"]!!.jsonArray.size, "sin botones")
        // La revisión de cada 15 minutos no la repite, ni le manda a la que se agendó antes de encenderlo.
        assertEquals(0, server.citas.runOne(s.biz, repo, System.currentTimeMillis() + 60_000L))
        assertEquals(1, templates("vitrina_cita_agendada").size)
        // Meta ocupado: queda en la fila y sale solo después.
        meta = { _, _, _ -> 429 to """{"error":{"message":"Too many","code":130429}}""" }
        val t = System.currentTimeMillis()
        server.whatsapp.clock = { t }
        val r2 = c.op(s, Op.SaveAppointment(null, laura.id, laura.name, laura.phone, null, "Facial 60 min", null, "Carlos", "", at(5, 9), 60))
        val id2 = r2.body<ApiResponse>().result.jsonPrimitive.long
        server.background.drain()
        assertEquals(1, server.whatsapp.pending(repo).count { it.citaId == id2 })
        metaOk()
        assertEquals(1, server.whatsapp.retryOne(s.biz, repo, t + 6 * 60_000L))
        assertTrue(server.whatsapp.pending(repo).isEmpty())
        val list: WaApptReply = c.get("/v1/whatsapp/citas?desde=${at(4, 0)}&hasta=${at(6, 0)}") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.body()
        assertEquals(setOf(id1, id2), list.sends.filter { it.kind == ApptReminders.BOOKED }.map { it.id }.toSet())
        assertTrue(list.sends.all { it.status == "sent" }, list.toString())
        assertFalse(list.sends.any { it.kind != ApptReminders.BOOKED })
    }
}
