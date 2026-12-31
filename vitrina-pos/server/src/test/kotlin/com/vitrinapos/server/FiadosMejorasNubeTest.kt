package com.vitrinapos.server

import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payments
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Time
import com.vitrinapos.data.WhatsAppAuto
import com.vitrinapos.data.fiadoConfNow
import com.vitrinapos.data.fiadoRowSync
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
import com.vitrinapos.net.WaReplyReq
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.parameters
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
import kotlin.test.assertTrue

/**
 * Fiados de equipos, mejoras (90) en la nube: "Pagar todo hoy" con el descuento en la página del cliente (se anota como el
 * saldar de la tienda), el recibo de los pagos en línea, el estado de cuenta, los pagos de más por devolver, los mensajes que
 * mandan los clientes por WhatsApp (y responderles), la fila de reintentos cuando Meta está ocupado y el resumen del dueño.
 */
class FiadosMejorasNubeTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private val mailer = LogMailer()
    private val token = "EAAGm0PX4ZCpsBAKZBZCtokenDePruebaMuySecreto1234567890"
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
            header("X-Forwarded-For", "10.0.0.9")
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

    /** Un negocio con fiados, enlaces de pago de práctica y un fiado de María (8 cuotas al 10 %). */
    private suspend fun HttpClient.setup(email: String, optIn: Boolean = true, early: Boolean = true): Triple<Session, com.vitrinapos.data.Repository, Long> {
        val s = business(email)
        val repo = server.tenants.repo(s.biz)
        server.control.addExtraModule(s.biz, Modules.FIADOS, 0)
        repo.applyLocal(Op.SaveSettings(mapOf("requireCash" to "false", Fiados.MOD_KEY to "true", "phone" to "(809) 555-0100")))
        repo.applyLocal(Op.SaveSettings(mapOf(Fiados.CFG_KEY to Fiados.encode(repo.fiadoConfNow().cfg.copy(earlyDiscount = early, earlyPct = 50)))))
        val pid = repo.applyLocal(Op.SaveProduct(ProductDraft(null, "Galaxy A15 128 GB", "A15", null, null, 1_500_000, 2_250_000, 0.0, 1.0, "und", true, true, null, "")
            .copy(serialized = true), "Dueño")).toString().toLong()
        repo.applyLocal(Op.AddUnits(pid, listOf("356789012345678"), "Dueño"))
        val today = Time.local(Time.now()).date
        val made = op(s, Op.SaveFiado(Op.FiadoClient(null, "María Pérez", "809-555-0142", "maria@correo.do", "001-1234567-8", waOptIn = optIn), pid, "356789012345678",
            2_250_000, 450_000, PaymentMethods.CASH, rate = 10.0, count = 8, freq = Fiados.WEEKLY, freqDay = 5, first = Fiados.firstDue(today, Fiados.WEEKLY, 5).toString(),
            lateFee = 5_000, graceDays = 1))
        assertEquals(HttpStatusCode.OK, made.status, made.bodyAsText())
        assertEquals(HttpStatusCode.OK, postJson("/v1/taller/enlace", mapOf<String, String>(), s.token, s.user).status)
        repo.applyLocal(Op.SaveSettings(mapOf("payPractice" to "true", "payLink" to "true", "payLinkProvider" to Payments.PRACTICE)))
        return Triple(s, repo, repo.db.fiadoQueries.listAll().executeAsList().single().id)
    }

    private fun pub(s: Session, repo: com.vitrinapos.data.Repository, id: Long): Pair<String, String> {
        val f = repo.db.fiadoQueries.byId(id).executeAsOne()
        return Fiados.path(s.biz, repo.currentSettings().repairKey, f.number).removePrefix("/fiado/").split('/').let { it[0] to it[1] }
    }

    /** Paga un enlace con el cobro de práctica (aprobado). */
    private suspend fun HttpClient.payLink(url: String) {
        val linkCode = url.substringAfterLast("/p/")
        val page = get("/v1/enlace/$linkCode/pagar").bodyAsText()
        val order = Regex("/v1/pago/e\\.$linkCode/([A-Z0-9]+)/practica").find(page)!!.groupValues[1]
        submitForm("/v1/pago/e.$linkCode/$order/practica", parameters { append("r", "ok") })
    }

    private fun metaOk(bodies: MutableList<String> = mutableListOf()) {
        var n = 0
        meta = { m, u, b ->
            when {
                m == "GET" && "fields=display_phone_number" in u -> 200 to """{"display_phone_number":"+1 809-555-0100","verified_name":"Bladi Tech Celular","id":"109876543210"}"""
                m == "POST" && u.endsWith("/messages") -> { n++; bodies += b.orEmpty(); 200 to """{"messaging_product":"whatsapp","messages":[{"id":"wamid.M$n"}]}""" }
                else -> 404 to """{"error":{"message":"no","code":100}}"""
            }
        }
    }

    private suspend fun HttpClient.connect(s: Session, repo: com.vitrinapos.data.Repository) {
        val r = postJson("/v1/whatsapp/cuenta", WaAccountReq("109876543210", "201234567890123", token, ""), s.token, s.user)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val p = repo.waConfNow()
        repo.applyLocal(Op.SaveSettings(mapOf(WhatsAppAuto.SETTING to WhatsAppAuto.encode(p.copy(templates = WhatsAppAuto.Tpl.entries.associate {
            it.key to WhatsAppAuto.TplState(true, WhatsAppAuto.APPROVED) })))))
    }

    @Test
    fun pagarTodoHoyConElDescuentoYSuRecibo() = testApplication {
        val c = api()
        val (s, repo, id) = c.setup("todo@celulares.com", optIn = false)
        val (pubId, code) = pub(s, repo, id)
        val v = c.get("/v1/fiado/$pubId/$code") { header("X-Forwarded-For", "10.7.7.1") }.body<PubFiado>()
        assertTrue(v.canPayAll)
        val row = repo.fiadoRowSync(repo.db.fiadoQueries.byId(id).executeAsOne())
        val disc = Fiados.earlyDiscount(row, repo.fiadoConfNow().cfg)
        assertTrue(disc > 0)
        assertEquals(row.owed, v.allOwed); assertEquals(disc, v.allDiscount); assertEquals(row.owed - disc, v.allTotal)
        // El enlace por todo, con el descuento en su desglose.
        val pay: PubFiadoPay = c.post("/v1/fiado/$pubId/$code/pagar?todo=1") { header("X-Forwarded-For", "10.7.7.2") }.body()
        val link = repo.db.payLinkQueries.byCode(pay.url.substringAfterLast("/p/")).executeAsOne()
        assertEquals(row.owed - disc, link.amount)
        assertTrue(link.detail.contains("${Fiados.DISCOUNT_REASON}|-$disc"), link.detail)
        val mails = mailer.sent.size
        c.payLink(pay.url)
        // Se anota como el saldar de la tienda: saldado, con la rebaja del interés (devolución de la venta) y el abono.
        val f = repo.db.fiadoQueries.byId(id).executeAsOne()
        assertEquals(Fiados.PAID, f.status)
        val ret = repo.db.inventoryQueries.returnsBySale(f.saleId!!).executeAsList().single()
        assertTrue(ret.reason.startsWith(Fiados.DISCOUNT_REASON)); assertEquals(disc, ret.total)
        // El recibo del pago en línea sale por correo, como en la tienda.
        assertEquals(mails + 1, mailer.sent.size)
        assertTrue(mailer.sent.last().let { it.first == "maria@correo.do" && it.second.endsWith("Recibo de tu cuota") }, mailer.sent.last().toString())
        // El estado de cuenta en la página: el inicial, el pago y el descuento.
        val st = c.get("/v1/fiado/$pubId/$code/estado") { header("X-Forwarded-For", "10.7.7.3") }.body<PubStatement>()
        assertEquals("Inicial", st.lines.first().detail); assertEquals(450_000, st.lines.first().amount)
        assertTrue(st.lines.any { it.detail == Fiados.DISCOUNT_REASON && it.amount == -disc }, st.lines.toString())
        assertEquals(0, st.owed)
    }

    @Test
    fun sinDescuentoNoHayPagarTodo() = testApplication {
        val c = api()
        val (s, repo, id) = c.setup("sin@celulares.com", early = false)
        val (pubId, code) = pub(s, repo, id)
        assertFalse(c.get("/v1/fiado/$pubId/$code") { header("X-Forwarded-For", "10.7.8.1") }.body<PubFiado>().canPayAll)
        assertEquals(HttpStatusCode.Conflict, c.post("/v1/fiado/$pubId/$code/pagar?todo=1") { header("X-Forwarded-For", "10.7.8.2") }.status)
    }

    @Test
    fun pagoDeMasYSuDevolucion() = testApplication {
        val c = api()
        val (s, repo, id) = c.setup("demas@celulares.com", optIn = false)
        val (pubId, code) = pub(s, repo, id)
        // El cliente abre "Pagar mi cuota" y, mientras tanto, la paga toda en la tienda.
        val pay: PubFiadoPay = c.post("/v1/fiado/$pubId/$code/pagar") { header("X-Forwarded-For", "10.7.9.1") }.body()
        val owed = repo.fiadoRowSync(repo.db.fiadoQueries.byId(id).executeAsOne()).owed
        assertEquals(HttpStatusCode.OK, c.op(s, Op.CollectFiado(id, owed - 10_000, 0, PaymentMethods.CASH)).status)
        c.payLink(pay.url)
        val p = repo.db.fiadoQueries.overpaysPending().executeAsList().single()
        assertTrue(p.overpay > 0)
        // "Devolver" (a la tarjeta): sale de "Tarjetas por depositar" y se quita el aviso.
        val r = c.op(s, Op.RefundFiadoOverpay(p.id, PaymentMethods.CARD))
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        assertTrue(repo.db.fiadoQueries.overpaysPending().executeAsList().isEmpty())
        assertNotNull(repo.db.fiadoQueries.payById(p.id).executeAsOne().overpayBackAt)
    }

    @Test
    fun mensajesDeClientesYResponder() = testApplication {
        val c = api()
        metaOk()
        val (s, repo, id) = c.setup("mensajes@celulares.com")
        c.connect(s, repo)
        suspend fun hook(body: String): HttpResponse = c.post("/v1/whatsapp/webhook/${s.biz}") { contentType(ContentType.Application.Json); setBody(body) }
        val msg = """{"entry":[{"changes":[{"field":"messages","value":{"messages":[{"from":"18095550142","id":"wamid.IN9","timestamp":"1","type":"text","text":{"body":"¿Puedo pagar el viernes?"}}]}}]}]}"""
        assertEquals(HttpStatusCode.OK, hook(msg).status)
        val m = repo.db.fiadoQueries.msgsAll().executeAsList().single()
        assertEquals("¿Puedo pagar el viernes?", m.text); assertEquals(id, m.fiadoId); assertNotNull(m.clientId); assertEquals(Fiados.MSG_NEW, m.status)
        // Una foto también queda (con su aviso); "BAJA" no se guarda aquí.
        hook("""{"entry":[{"changes":[{"field":"messages","value":{"messages":[{"from":"18095550142","id":"wamid.IN10","timestamp":"1","type":"image","image":{"id":"1"}}]}}]}]}""")
        hook("""{"entry":[{"changes":[{"field":"messages","value":{"messages":[{"from":"18095550142","id":"wamid.IN11","timestamp":"1","type":"text","text":{"body":"BAJA"}}]}}]}]}""")
        assertEquals(2, repo.db.fiadoQueries.msgsAll().executeAsList().size)
        // Responder dentro de las 24 horas: texto libre por la API; queda respondido y en los mensajes del fiado.
        // La confirmación de "BAJA" sale de fondo y puede llegar en cualquier momento (también después de esto): se espera a la
        // fila y se busca la respuesta por su texto, no "el único que salió".
        server.background.drain()
        synchronized(calls) { calls.clear() }
        val r = c.postJson("/v1/whatsapp/responder", WaReplyReq(m.id, "Sí, el viernes te esperamos"), s.token, s.user)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val sent = synchronized(calls) { calls.toList() }.filter { it[0] == "POST" && it[1].orEmpty().endsWith("/messages") }
            .map { Json.parseToJsonElement(it[2]!!).jsonObject }
            .single { "te esperamos" in it["text"]?.jsonObject?.get("body")?.jsonPrimitive?.content.orEmpty() }
        assertEquals("Sí, el viernes te esperamos", sent["text"]!!.jsonObject["body"]!!.jsonPrimitive.content)
        assertEquals(Fiados.MSG_ANSWERED, repo.db.fiadoQueries.msgById(m.id).executeAsOne().status)
        assertTrue(Fiados.messages(repo.db.fiadoQueries.byId(id).executeAsOne().events).any { it.text.startsWith("Le respondió") })
        // Pasadas 24 horas, ya no (se responde desde el WhatsApp del negocio).
        server.whatsapp.clock = { System.currentTimeMillis() + 25 * 3_600_000L }
        assertEquals(HttpStatusCode.Conflict, c.postJson("/v1/whatsapp/responder", WaReplyReq(m.id, "Hola"), s.token, s.user).status)
    }

    @Test
    fun cuandoMetaEstaOcupadoSeVuelveAProbar() = testApplication {
        val c = api()
        val bodies = mutableListOf<String>()
        metaOk(bodies)
        val (s, repo, id) = c.setup("ocupado@celulares.com")
        c.connect(s, repo)
        // Meta ocupado (429): el recibo y "Recordar" quedan en la fila (no van a mano).
        meta = { _, _, _ -> 429 to """{"error":{"message":"Too many","code":130429}}""" }
        val cuota = com.vitrinapos.data.Debts.decode(repo.db.fiadoQueries.byId(id).executeAsOne().cuotas)[0].amount
        assertEquals(HttpStatusCode.OK, c.op(s, Op.CollectFiado(id, cuota, 0, PaymentMethods.CASH)).status)
        server.background.drain() // el recibo sale en la fila de fondo (el equipo no espera)
        val rr: WaRemindReply = c.postJson("/v1/whatsapp/recordar", WaRemindReq(listOf(id)), s.token, s.user).body()
        assertTrue(rr.results.single().queued); assertFalse(rr.results.single().sent)
        assertEquals(listOf(WhatsAppAuto.Tpl.RECEIPT.key, WhatsAppAuto.Tpl.REMINDER.key), server.whatsapp.pending(repo).map { it.tpl })
        assertEquals(s.biz.toString(), server.control.setting(WhatsAppCloud.RETRY_BIZ))
        val t0 = System.currentTimeMillis()
        // Antes de los 5 minutos no se prueba; después, sigue ocupado: la espera crece.
        assertEquals(0, server.whatsapp.runRetries(t0 + 60_000))
        assertEquals(0, server.whatsapp.runRetries(t0 + 6 * 60_000))
        assertTrue(server.whatsapp.pending(repo).all { it.tries == 1 })
        // Meta contesta: salen los dos y la fila queda vacía.
        metaOk(bodies)
        assertEquals(2, server.whatsapp.runRetries(t0 + 30 * 60_000))
        assertTrue(server.whatsapp.pending(repo).isEmpty())
        assertEquals("", server.control.setting(WhatsAppCloud.RETRY_BIZ).orEmpty())
        val names = bodies.map { Json.parseToJsonElement(it).jsonObject["template"]!!.jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(listOf("vitrina_recibo_pago", "vitrina_recordatorio_cuota"), names)
        // Si sigue ocupado todas las veces (unas 4 horas), se deja y queda anotado para mandarlo a mano.
        meta = { _, _, _ -> 503 to "" }
        c.postJson("/v1/whatsapp/recordar", WaRemindReq(listOf(id)), s.token, s.user)
        var t = System.currentTimeMillis()
        repeat(6) { t += 125 * 60_000L; server.whatsapp.runRetries(t) }
        assertTrue(server.whatsapp.pending(repo).isEmpty())
        assertTrue(Fiados.messages(repo.db.fiadoQueries.byId(id).executeAsOne().events).any { "Meta siguió ocupado" in it.text })
    }

    @Test
    fun elResumenDelDuenoCadaManana() = testApplication {
        val c = api()
        val bodies = mutableListOf<String>()
        metaOk(bodies)
        val (s, repo, id) = c.setup("resumen@celulares.com")
        c.connect(s, repo)
        // Apagado de entrada: no sale nada.
        assertTrue(server.fiados.daily(s.biz, repo).isEmpty())
        repo.applyLocal(Op.SaveSettings(mapOf(Fiados.CFG_KEY to Fiados.encode(repo.fiadoConfNow().cfg.copy(dailySummary = true, summaryWhatsApp = true, summaryPhone = "8095559999")))))
        // Una cuota que vence hoy.
        val f = repo.db.fiadoQueries.byId(id).executeAsOne()
        val today = Time.local(Time.now()).date
        val cuotas = com.vitrinapos.data.Debts.decode(f.cuotas).mapIndexed { i, q -> q.copy(due = today.plus(DatePeriod(days = 7 * i))) }
        repo.db.fiadoQueries.setPlan(f.freq, f.freqDay, com.vitrinapos.data.Debts.encode(cuotas), f.planFrom, f.planAt, 0, f.events, Time.now(), id)
        val before = mailer.sent.size
        assertEquals(listOf("correo", "whatsapp"), server.fiados.daily(s.biz, repo))
        // Por correo, al correo de la cuenta del dueño.
        val mail = mailer.sent[before]
        assertEquals("resumen@celulares.com", mail.first); assertTrue(mail.second.endsWith("Resumen de fiados"))
        // Por WhatsApp, con la plantilla "Resumen diario" a su número.
        val sent = Json.parseToJsonElement(bodies.last()).jsonObject
        assertEquals("18095559999", sent["to"]!!.jsonPrimitive.content)
        val tpl = sent["template"]!!.jsonObject
        assertEquals("vitrina_resumen_diario", tpl["name"]!!.jsonPrimitive.content)
        val params = tpl["components"]!!.jsonArray[0].jsonObject["parameters"]!!.jsonArray.map { it.jsonObject["text"]!!.jsonPrimitive.content }
        assertEquals(7, params.size); assertTrue(params[2].startsWith("1 por RD$"), params.toString())
        // A la hora del negocio, una sola vez al día.
        fun at(h: Int) = java.time.ZonedDateTime.of(java.time.LocalDate.parse(today.toString()), java.time.LocalTime.of(h, 10), Tenants.ZONE).toInstant().toEpochMilli()
        val n = bodies.size
        server.fiados.runHourly(at(9))
        assertNotNull(server.control.setting(FiadoCloud.summaryKey(s.biz)))
        val n2 = bodies.size
        assertTrue(n2 > n)
        server.fiados.runHourly(at(10))
        assertEquals(n2, bodies.size)
    }
}
