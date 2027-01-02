package com.vitrinapos.server

import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.WhatsAppAuto
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.OpRequest
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.net.TokenRequest
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.net.UserLoginRequest
import com.vitrinapos.net.UserTokenResponse
import com.vitrinapos.net.WaAccountReq
import com.vitrinapos.net.WaRemindReply
import com.vitrinapos.net.WaRemindReq
import com.vitrinapos.net.WaStatus
import com.vitrinapos.net.WaTemplateReq
import com.vitrinapos.net.WaTestReq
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
import kotlinx.datetime.plus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
 * WhatsApp automático (Meta WhatsApp Cloud API), sin hablar con Meta (un Meta de mentira en [WhatsAppCloud.http]): la clave
 * nunca vuelve a ningún equipo y se guarda cifrada; el mensaje lleva el JSON correcto; los errores (clave mala, Meta ocupado,
 * sin WhatsApp); el webhook (verificar, firma, entregado y leído, "BAJA"); y los recordatorios y recibos de los fiados salen
 * por WhatsApp solo a quien aceptó, con la plantilla aprobada y encendida (los demás, como antes).
 */
class WhatsAppNubeTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private val mailer = LogMailer()

    private val token = "EAAGm0PX4ZCpsBAKZBZCtokenDePruebaMuySecreto1234567890"
    private val secret = "secreto-de-la-app-123"

    /** Lo que se le pidió a Meta (método, dirección, cuerpo, clave) y lo que contesta. */
    private val calls = mutableListOf<List<String?>>()
    private var meta: (String, String, String?) -> Pair<Int, String> = { _, _, _ -> 200 to "{}" }

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), mailer)
        server.whatsapp.http = { m, u, b, t -> synchronized(calls) { calls += listOf(m, u, b, t) }; meta(m, u, b) }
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
            header("X-Forwarded-For", "10.0.0.7")
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private class Session(val biz: Long, val token: String, val user: String)

    private suspend fun HttpClient.business(email: String): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Bladimir", "Bladi Tech Celular", "PHONES", "1234", "Caja 1", "Windows")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)

    private suspend fun HttpClient.status(s: Session): WaStatus =
        get("/v1/whatsapp") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.body()

    /** Meta de mentira: el número existe, los mensajes salen con su wamid y las plantillas se crean. */
    private fun metaOk(numbers: MutableList<String> = mutableListOf()) {
        var n = 0
        meta = { m, u, b ->
            when {
                m == "GET" && "fields=display_phone_number" in u -> 200 to """{"display_phone_number":"+1 809-555-0100","verified_name":"Bladi Tech Celular","id":"109876543210"}"""
                m == "POST" && u.endsWith("/messages") -> { n++; numbers += b.orEmpty(); 200 to """{"messaging_product":"whatsapp","contacts":[{"input":"x","wa_id":"x"}],"messages":[{"id":"wamid.PRUEBA$n"}]}""" }
                m == "POST" && u.endsWith("/message_templates") -> 200 to """{"id":"55","status":"PENDING","category":"UTILITY"}"""
                m == "GET" && "/message_templates" in u -> 200 to """{"data":[""" + WhatsAppAuto.Tpl.entries.joinToString(",") { """{"name":"${it.metaName}","status":"APPROVED","language":"es","id":"1"}""" } + "]}"
                else -> 404 to """{"error":{"message":"no","code":100}}"""
            }
        }
    }

    /** Un negocio con fiados, un equipo y un fiado de María (con o sin el permiso de WhatsApp) cuya cuota vence mañana. */
    private suspend fun HttpClient.setup(email: String, optIn: Boolean, serial: String = "356789012345678"): Triple<Session, com.vitrinapos.data.Repository, Long> {
        val s = business(email)
        val repo = server.tenants.repo(s.biz)
        server.control.addExtraModule(s.biz, Modules.FIADOS, 0)
        repo.applyLocal(Op.SaveSettings(mapOf("requireCash" to "false", Fiados.MOD_KEY to "true", "phone" to "(809) 555-0100")))
        val pid = repo.applyLocal(Op.SaveProduct(ProductDraft(null, "Galaxy A15 128 GB", "A15", null, null, 1_500_000, 2_250_000, 0.0, 1.0, "und", true, true, null, "")
            .copy(serialized = true), "Dueño")).toString().toLong()
        repo.applyLocal(Op.AddUnits(pid, listOf(serial), "Dueño"))
        val today = Time.local(Time.now()).date
        val made = op(s, Op.SaveFiado(Op.FiadoClient(null, "María Pérez", "809-555-0142", "maria@correo.do", "001-1234567-8", waOptIn = optIn), pid, serial, 2_250_000, 450_000,
            PaymentMethods.CASH, rate = 10.0, count = 16, freq = Fiados.WEEKLY, freqDay = 5, first = Fiados.firstDue(today, Fiados.WEEKLY, 5).toString(), lateFee = 5_000, graceDays = 1))
        assertEquals(HttpStatusCode.OK, made.status, made.bodyAsText())
        val f = repo.db.fiadoQueries.listAll().executeAsList().single()
        val tomorrow = today.plus(DatePeriod(days = 1))
        val cuotas = com.vitrinapos.data.Debts.decode(f.cuotas).mapIndexed { i, q -> q.copy(due = tomorrow.plus(DatePeriod(days = 7 * i))) }
        repo.db.fiadoQueries.setPlan(f.freq, f.freqDay, com.vitrinapos.data.Debts.encode(cuotas), f.planFrom, f.planAt, 0, f.events, Time.now(), f.id)
        return Triple(s, repo, f.id)
    }

    private suspend fun HttpClient.connect(s: Session) {
        val r = postJson("/v1/whatsapp/cuenta", WaAccountReq("109876543210", "201234567890123", token, secret), s.token, s.user)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        assertFalse(token in r.bodyAsText() || secret in r.bodyAsText(), "la clave no vuelve")
    }

    private fun approveAll(repo: com.vitrinapos.data.Repository) {
        val p = repo.waConfNow()
        repo.applyLocal(Op.SaveSettings(mapOf(WhatsAppAuto.SETTING to WhatsAppAuto.encode(p.copy(templates = WhatsAppAuto.Tpl.entries.associate {
            it.key to WhatsAppAuto.TplState(true, WhatsAppAuto.APPROVED) })))))
    }

    private fun events(repo: com.vitrinapos.data.Repository, id: Long) = Fiados.messages(repo.db.fiadoQueries.byId(id).executeAsOne().events).map { it.text }

    @Test
    fun laClaveNuncaVuelveYSeGuardaCifrada() = testApplication {
        val c = api()
        metaOk()
        val (s, repo, _) = c.setup("clave@celulares.com", optIn = false)
        // Sin conectar: todo apagado.
        val st0 = c.status(s)
        assertFalse(st0.on); assertEquals(5, st0.templates.size); assertTrue(st0.templates.all { it.status == WhatsAppAuto.NONE && !it.on })
        // Datos malos: no se guarda nada.
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/whatsapp/cuenta", WaAccountReq("abc", "201234567890123", token), s.token, s.user).status)
        meta = { _, _, _ -> 401 to """{"error":{"message":"Invalid OAuth access token","type":"OAuthException","code":190}}""" }
        val bad = c.postJson("/v1/whatsapp/cuenta", WaAccountReq("109876543210", "201234567890123", token), s.token, s.user)
        assertEquals(HttpStatusCode.UnprocessableEntity, bad.status)
        assertTrue("clave de acceso no sirve" in bad.bodyAsText(), bad.bodyAsText())
        assertNull(server.whatsapp.creds(repo))
        metaOk()
        c.connect(s)
        val st = c.status(s)
        assertTrue(st.on); assertEquals("+1 809-555-0100", st.number); assertEquals("Bladi Tech Celular", st.name)
        assertTrue(st.tokenSaved); assertTrue(st.appSecretSaved)
        assertEquals("109876543210", st.phoneNumberId); assertTrue(st.verifyToken.startsWith("vitrina-")); assertTrue(st.webhookUrl.endsWith("/v1/whatsapp/webhook/${s.biz}"))
        // Ningún endpoint la devuelve: ni el estado, ni la configuración que baja a los equipos.
        val raw = c.get("/v1/whatsapp") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.bodyAsText()
        assertFalse(token in raw || secret in raw)
        val changes = c.get("/v1/cambios?desde=0") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.bodyAsText()
        assertFalse(token in changes || secret in changes, "no baja a los equipos")
        assertTrue(repo.db.settingQueries.selectAll().executeAsList().none { token in it.content || secret in it.content })
        // Cifrada en la base del negocio (y se abre con la llave maestra).
        val stored = repo.metaGet(WhatsAppCloud.KEY)!!
        assertFalse(token in stored); assertFalse(token in String(java.util.Base64.getDecoder().decode(stored), Charsets.ISO_8859_1))
        assertEquals(token, server.whatsapp.creds(repo)!!.token)
        // Cambiar solo el precio por mensaje: la clave queda la misma y no se le pregunta a Meta.
        calls.clear()
        val rate: WaStatus = c.postJson("/v1/whatsapp/cuenta", WaAccountReq("109876543210", "201234567890123", rate = 0.02), s.token, s.user).body()
        assertEquals(0.02, rate.rate); assertTrue(calls.isEmpty()); assertEquals(token, server.whatsapp.creds(repo)!!.token)
        // Un equipo no puede poner "conectado" por su cuenta.
        c.op(s, Op.SaveSettings(mapOf(WhatsAppAuto.SETTING to WhatsAppAuto.encode(WhatsAppAuto.Public(on = true, number = "falso")))))
        assertEquals("+1 809-555-0100", repo.waConfNow().number)
        // Solo quien maneja la configuración.
        val cashierId = repo.applyLocal(Op.SaveUser(null, "Ana Cajera", com.vitrinapos.net.Crypto.pinHash("2468"), Roles.CASHIER, true)).toString().toLong()
        val cashier: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(cashierId, "2468"), s.token).body()
        assertEquals(HttpStatusCode.Forbidden, c.get("/v1/whatsapp") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", cashier.token) }.status)
        // Quitar: se borra la clave.
        c.postJson("/v1/whatsapp/quitar", "{}", s.token, s.user)
        assertNull(server.whatsapp.creds(repo)); assertFalse(repo.waConfNow().on)
    }

    @Test
    fun elMensajeLlevaElJsonCorrectoYSoloAQuienAcepto() = testApplication {
        val c = api()
        val bodies = mutableListOf<String>()
        metaOk(bodies)
        val (s, repo, id) = c.setup("json@celulares.com", optIn = true)
        c.connect(s)
        // Conectado pero con las plantillas sin aprobar: "Recordar" va a mano.
        val r0: WaRemindReply = c.postJson("/v1/whatsapp/recordar", WaRemindReq(listOf(id)), s.token, s.user).body()
        assertFalse(r0.results.single().sent); assertTrue("aprobó" in r0.results.single().reason || "apagado" in r0.results.single().reason, r0.results.single().reason)
        // Crear las plantillas en Meta: UTILIDAD, en español, con su ejemplo; después quedan aprobadas.
        calls.clear()
        val made: WaStatus = c.postJson("/v1/whatsapp/plantillas/crear", "{}", s.token, s.user).body()
        val creates = calls.filter { it[0] == "POST" && it[1]!!.endsWith("/201234567890123/message_templates") }
        assertEquals(5, creates.size)
        val t1 = Json.parseToJsonElement(creates.first()[2]!!).jsonObject
        assertEquals("UTILITY", t1["category"]!!.jsonPrimitive.content); assertEquals("es", t1["language"]!!.jsonPrimitive.content)
        assertEquals("vitrina_recordatorio_cuota", t1["name"]!!.jsonPrimitive.content)
        val comp = t1["components"]!!.jsonArray[0].jsonObject
        assertEquals("BODY", comp["type"]!!.jsonPrimitive.content); assertTrue("{{1}}" in comp["text"]!!.jsonPrimitive.content)
        assertEquals(5, comp["example"]!!.jsonObject["body_text"]!!.jsonArray[0].jsonArray.size)
        assertTrue(calls.all { it[3] == token }, "con la clave del negocio")
        assertTrue(made.templates.filter { it.key != "listo" }.all { it.on && it.status == WhatsAppAuto.APPROVED }, made.templates.toString())
        assertEquals(repo.currentSettings().modTaller, made.templates.first { it.key == "listo" }.on, "la del taller, solo con el Taller")
        // "Recordar": sale solo, con la plantilla, el idioma y sus variables.
        val r1: WaRemindReply = c.postJson("/v1/whatsapp/recordar", WaRemindReq(listOf(id)), s.token, s.user).body()
        assertTrue(r1.results.single().sent, r1.toString())
        val sent = calls.last { it[1]!!.endsWith("/109876543210/messages") }
        assertTrue(sent[1]!!.startsWith("https://graph.facebook.com/v21.0/"))
        val m = Json.parseToJsonElement(sent[2]!!).jsonObject
        assertEquals("whatsapp", m["messaging_product"]!!.jsonPrimitive.content)
        assertEquals("18095550142", m["to"]!!.jsonPrimitive.content)
        assertEquals("template", m["type"]!!.jsonPrimitive.content)
        val tpl = m["template"]!!.jsonObject
        assertEquals("vitrina_recordatorio_cuota", tpl["name"]!!.jsonPrimitive.content)
        assertEquals("es", tpl["language"]!!.jsonObject["code"]!!.jsonPrimitive.content)
        val params = tpl["components"]!!.jsonArray[0].jsonObject["parameters"]!!.jsonArray.map { it.jsonObject["text"]!!.jsonPrimitive.content }
        assertEquals("María", params[0]); assertEquals("Galaxy A15 128 GB", params[2]); assertTrue(params[3].startsWith("mañana, "), params[3])
        assertTrue(params[1].startsWith("RD$")); assertTrue(params[4].contains("/fiado/") || params[4] == WhatsAppAuto.NO_LINK)
        // Queda en el fiado y en el registro (sin el texto), y cuenta para "Este mes".
        assertTrue(events(repo, id).any { it == WhatsAppAuto.logText(WhatsAppAuto.Tpl.REMINDER, "enviado") }, events(repo, id).toString())
        assertEquals("recordatorio" to "sent", server.control.waSends(s.biz).first())
        val st = c.status(s)
        assertEquals(1, st.month); assertEquals("US$0.01", st.cost)
        // Apagar la plantilla: va a mano.
        c.postJson("/v1/whatsapp/plantilla", WaTemplateReq("recordatorio", false), s.token, s.user)
        assertFalse(c.postJson("/v1/whatsapp/recordar", WaRemindReq(listOf(id)), s.token, s.user).body<WaRemindReply>().results.single().sent)
        // Sin el permiso del cliente: nunca.
        c.postJson("/v1/whatsapp/plantilla", WaTemplateReq("recordatorio", true), s.token, s.user)
        val client = repo.db.clientQueries.selectAll().executeAsList().single { it.name == "María Pérez" }
        assertEquals(1L, client.waOptIn); assertNotNull(client.waOptAt)
        c.op(s, Op.SaveClient(client.id, client.name, client.phone, client.email, client.docId, client.address, client.notes, waOptIn = false))
        val r2: WaRemindReply = c.postJson("/v1/whatsapp/recordar", WaRemindReq(listOf(id)), s.token, s.user).body()
        assertFalse(r2.results.single().sent); assertEquals("No aceptó recibir avisos por WhatsApp", r2.results.single().reason)
        // "Probar: mandarme un mensaje": la plantilla de muestra de Meta.
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/whatsapp/probar", WaTestReq("809-555-0100"), s.token, s.user).status)
        val hello = Json.parseToJsonElement(calls.last()[2]!!).jsonObject["template"]!!.jsonObject
        assertEquals("hello_world", hello["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun losErroresDeMeta() = testApplication {
        val c = api()
        metaOk()
        val (s, repo, id) = c.setup("errores@celulares.com", optIn = true)
        c.connect(s)
        approveAll(repo)
        // El cliente no tiene WhatsApp: va a mano (y el recordatorio del día sale por correo igual).
        meta = { _, _, _ -> 400 to """{"error":{"message":"Message undeliverable","code":131026}}""" }
        val r1: WaRemindReply = c.postJson("/v1/whatsapp/recordar", WaRemindReq(listOf(id)), s.token, s.user).body()
        assertFalse(r1.results.single().sent); assertTrue("No tiene WhatsApp" in r1.results.single().reason)
        val before = mailer.sent.size
        assertEquals(1, server.fiados.runAll())
        assertEquals(before + 1, mailer.sent.size)
        // Meta ocupado (429): no queda anotado y la hora siguiente se vuelve a probar (el correo no se repite).
        val today = Time.local(Time.now()).date
        fun at(h: Int) = java.time.ZonedDateTime.of(java.time.LocalDate.parse(today.toString()), java.time.LocalTime.of(h, 10), Tenants.ZONE).toInstant().toEpochMilli()
        val f = repo.db.fiadoQueries.byId(id).executeAsOne()
        repo.db.fiadoQueries.setPlan(f.freq, f.freqDay, f.cuotas, f.planFrom, f.planAt, 0, "", Time.now(), id)
        meta = { _, _, _ -> 429 to """{"error":{"message":"Too many","code":130429}}""" }
        assertEquals(1, server.fiados.runHourly(at(9)), "el correo sí")
        assertNull(server.control.setting(FiadoCloud.doneKey(s.biz)), "se vuelve a probar")
        metaOk()
        assertEquals(1, server.fiados.runHourly(at(10)), "ahora el WhatsApp")
        assertNotNull(server.control.setting(FiadoCloud.doneKey(s.biz)))
        assertEquals(1, events(repo, id).count { it.contains("WhatsApp automático · enviado") })
        assertEquals(0, server.fiados.runHourly(at(11)))
        // La clave dejó de servir: "Revisar la conexión" y no se manda nada más hasta cambiarla.
        meta = { _, _, _ -> 401 to """{"error":{"message":"Error validating access token","type":"OAuthException","code":190}}""" }
        assertFalse(c.postJson("/v1/whatsapp/recordar", WaRemindReq(listOf(id)), s.token, s.user).body<WaRemindReply>().results.single().sent)
        assertEquals(WhatsAppAuto.CHECK_TOKEN, repo.waConfNow().check)
        calls.clear()
        val r3: WaRemindReply = c.postJson("/v1/whatsapp/recordar", WaRemindReq(listOf(id)), s.token, s.user).body()
        assertEquals(WhatsAppAuto.CHECK_TOKEN, r3.results.single().reason); assertTrue(calls.isEmpty())
        // Al conectar de nuevo con una clave buena, se quita el aviso.
        metaOk()
        c.connect(s)
        assertEquals("", repo.waConfNow().check)
    }

    @Test
    fun elWebhookVerificaFirmaEstadosYBaja() = testApplication {
        val c = api()
        metaOk()
        val (s, repo, id) = c.setup("webhook@celulares.com", optIn = true)
        c.connect(s)
        approveAll(repo)
        val vt = c.status(s).verifyToken
        // Verificar (GET): con la clave de verificación del negocio contesta el "challenge".
        val ok = c.get("/v1/whatsapp/webhook/${s.biz}?hub.mode=subscribe&hub.verify_token=$vt&hub.challenge=12345")
        assertEquals(HttpStatusCode.OK, ok.status); assertEquals("12345", ok.bodyAsText())
        assertEquals(HttpStatusCode.Forbidden, c.get("/v1/whatsapp/webhook/${s.biz}?hub.mode=subscribe&hub.verify_token=otra&hub.challenge=12345").status)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/whatsapp/webhook/999999?hub.mode=subscribe&hub.verify_token=$vt&hub.challenge=1").status)
        // Un recordatorio que sale.
        assertTrue(c.postJson("/v1/whatsapp/recordar", WaRemindReq(listOf(id)), s.token, s.user).body<WaRemindReply>().results.single().sent)
        suspend fun hook(body: String, sig: String? = "sha256=" + WhatsAppCloud.hmac256(secret, body.toByteArray())): HttpResponse = c.post("/v1/whatsapp/webhook/${s.biz}") {
            contentType(ContentType.Application.Json); setBody(body); sig?.let { header("X-Hub-Signature-256", it) }
        }
        fun st(status: String) = """{"object":"whatsapp_business_account","entry":[{"id":"201234567890123","changes":[{"field":"messages","value":{"messaging_product":"whatsapp",
            "metadata":{"phone_number_id":"109876543210"},"statuses":[{"id":"wamid.PRUEBA1","status":"$status","timestamp":"1","recipient_id":"18095550142"}]}}]}]}"""
        // Sin firma o con la firma mala (hay clave secreta de la app): no se cree.
        assertEquals(HttpStatusCode.Unauthorized, hook(st("delivered"), null).status)
        assertEquals(HttpStatusCode.Unauthorized, hook(st("delivered"), "sha256=" + WhatsAppCloud.hmac256("otra", st("delivered").toByteArray())).status)
        assertEquals("sent", server.control.waSends(s.biz).first().second)
        // Entregado: queda en el envío y en los mensajes del fiado.
        assertEquals(HttpStatusCode.OK, hook(st("delivered")).status)
        assertEquals("delivered", server.control.waSends(s.biz).first().second)
        assertTrue(events(repo, id).any { it == WhatsAppAuto.logText(WhatsAppAuto.Tpl.REMINDER, "entregado") }, events(repo, id).toString())
        // Leído; y un "entregado" que llega tarde no lo baja.
        hook(st("read")); hook(st("delivered"))
        assertEquals("read", server.control.waSends(s.biz).first().second)
        assertEquals(1, events(repo, id).count { "entregado" in it || "leído" in it }, "una sola línea por mensaje")
        // Una plantilla que Meta pausa.
        hook("""{"entry":[{"changes":[{"field":"message_template_status_update","value":{"event":"PAUSED","message_template_name":"vitrina_recibo_pago","message_template_language":"es"}}]}]}""")
        assertEquals(WhatsAppAuto.PAUSED, repo.waConfNow().tpl(WhatsAppAuto.Tpl.RECEIPT).status)
        // "BAJA": deja de recibir, queda en el fiado y se le confirma.
        calls.clear()
        val baja = """{"entry":[{"changes":[{"field":"messages","value":{"messages":[{"from":"18095550142","id":"wamid.IN1","timestamp":"1","type":"text","text":{"body":" Baja. "}}]}}]}]}"""
        assertEquals(HttpStatusCode.OK, hook(baja).status)
        assertEquals(0L, repo.db.clientQueries.selectAll().executeAsList().single { it.name == "María Pérez" }.waOptIn)
        assertTrue(events(repo, id).any { it.startsWith("Pidió no recibir más avisos") })
        server.background.drain() // la confirmación sale de fondo (Meta no espera su propio envío)
        assertEquals("text", Json.parseToJsonElement(calls.single()[2]!!).jsonObject["type"]!!.jsonPrimitive.content)
        assertFalse(c.postJson("/v1/whatsapp/recordar", WaRemindReq(listOf(id)), s.token, s.user).body<WaRemindReply>().results.single().sent)
        // Las palabras de la baja.
        assertTrue(WhatsAppAuto.isOptOut("STOP")); assertTrue(WhatsAppAuto.isOptOut("no más")); assertFalse(WhatsAppAuto.isOptOut("ya pagué"))
    }

    @Test
    fun losRecordatoriosYElReciboDelDia() = testApplication {
        val c = api()
        val bodies = mutableListOf<String>()
        metaOk(bodies)
        val (s, repo, id) = c.setup("dia@celulares.com", optIn = true)
        // Sin conectar: solo el correo, como antes.
        assertEquals(1, server.fiados.runAll())
        assertTrue(bodies.isEmpty())
        val f = repo.db.fiadoQueries.byId(id).executeAsOne()
        repo.db.fiadoQueries.setPlan(f.freq, f.freqDay, f.cuotas, f.planFrom, f.planAt, 0, "", Time.now(), id)
        c.connect(s)
        // Conectado, plantilla en revisión: solo el correo.
        val p = repo.waConfNow()
        repo.applyLocal(Op.SaveSettings(mapOf(WhatsAppAuto.SETTING to WhatsAppAuto.encode(p.copy(templates = mapOf("recordatorio" to WhatsAppAuto.TplState(true, WhatsAppAuto.PENDING)))))))
        assertEquals(1, server.fiados.runAll())
        assertTrue(bodies.isEmpty())
        repo.db.fiadoQueries.setPlan(f.freq, f.freqDay, f.cuotas, f.planFrom, f.planAt, 0, "", Time.now(), id)
        // Aprobada: WhatsApp y correo (cada uno una vez).
        approveAll(repo)
        assertEquals(2, server.fiados.runAll())
        assertEquals(1, bodies.size)
        assertTrue(events(repo, id).any { it.startsWith("[antes] WhatsApp automático · enviado") }, events(repo, id).toString())
        assertEquals(0, server.fiados.runAll())
        // El recibo al cobrar desde un equipo: por WhatsApp automático y por correo.
        val cuota = com.vitrinapos.data.Debts.decode(repo.db.fiadoQueries.byId(id).executeAsOne().cuotas)[0].amount
        val r = c.op(s, Op.CollectFiado(id, cuota, 0, PaymentMethods.CASH))
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        server.background.drain() // el recibo sale en la fila de fondo (el equipo no espera)
        val receipt = Json.parseToJsonElement(bodies.last()).jsonObject["template"]!!.jsonObject
        assertEquals("vitrina_recibo_pago", receipt["name"]!!.jsonPrimitive.content)
        assertTrue(receipt["components"]!!.jsonArray[0].jsonObject["parameters"]!!.jsonArray[3].jsonObject["text"]!!.jsonPrimitive.content.startsWith("Te falta RD$"))
        assertTrue(mailer.sent.last().second.endsWith("Recibo de tu cuota"))
        // Otro cliente sin el permiso: solo el correo.
        val (s2, repo2, id2) = c.setup("dia2@celulares.com", optIn = false, serial = "356789012345699")
        c.connect(s2); approveAll(repo2)
        val n = bodies.size
        assertEquals(1, server.fiados.runAll())
        assertEquals(n, bodies.size)
        assertTrue(events(repo2, id2).none { "WhatsApp automático" in it })
    }
}
